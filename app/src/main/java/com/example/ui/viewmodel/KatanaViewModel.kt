package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.KatanaCutterApp
import com.example.core.models.AppNotification
import com.example.core.models.CutMode
import com.example.core.models.CutterSettings
import com.example.core.models.CuttingProfile
import com.example.core.models.ExtractedPage
import com.example.core.models.HardwareStats
import com.example.core.models.HistoryRecord
import com.example.core.models.LogEntry
import com.example.core.models.NotificationLevel
import com.example.core.models.ProcessingProgress
import com.example.core.models.ProjectChapterItem
import com.example.core.models.SavedProject
import com.example.core.models.SliceItem
import com.example.core.models.TaskPhase
import com.example.workers.CuttingJobManifest
import com.example.workers.KatanaCuttingWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

enum class ViewerMode {
    SOURCE,
    RESULT
}

enum class StageLayoutMode {
    FOCUS,
    CONTINUOUS
}

data class GlobalSliceEntry(
    val chapterIndex: Int,
    val sliceIndexInChapter: Int,
    val chapterTitle: String,
    val slice: SliceItem
)

data class KatanaUiState(
    val items: List<ProjectChapterItem> = emptyList(),
    val activeItemIndex: Int = 0,
    val activePageIndex: Int = 0,
    val slicesByChapter: Map<Int, List<SliceItem>> = emptyMap(),
    val activeSliceIndex: Int = 0,
    val viewMode: ViewerMode = ViewerMode.SOURCE,
    val stageLayoutMode: StageLayoutMode = StageLayoutMode.FOCUS,
    val zoomScale: Float = 1f,
    val isFullscreen: Boolean = false,
    val isImporting: Boolean = false,
    val isManualEditorOpen: Boolean = false,
    val isPreviewingPage: Boolean = false,
    val extractingItemIds: Set<String> = emptySet(),
    val manualCutsByPageKey: Map<String, List<Int>> = emptyMap(),
    val settings: CutterSettings = CutterSettings(),
    val progress: ProcessingProgress = ProcessingProgress(),
    val hardwareStats: HardwareStats = HardwareStats(),
    val logs: List<LogEntry> = emptyList(),
    val notifications: List<AppNotification> = emptyList(),
    val unreadNotifications: Int = 0,
    val history: List<HistoryRecord> = emptyList(),
    val savedProjects: List<SavedProject> = emptyList(),
    val profiles: List<CuttingProfile> = emptyList(),
    val updateStatusMessage: String? = null,
    val isCheckingUpdates: Boolean = false
) {
    val activeItem: ProjectChapterItem? get() = items.getOrNull(activeItemIndex)
    val activePages: List<ExtractedPage> get() = activeItem?.pages.orEmpty()
    val activePage: ExtractedPage?
        get() {
            val pages = activePages
            if (pages.isEmpty()) return null
            return pages.getOrNull(activePageIndex.coerceIn(0, pages.lastIndex))
        }
    val activePageKey: String?
        get() {
            val item = activeItem ?: return null
            val page = activePage ?: return null
            return "${item.id}:${page.pageIndex}"
        }
    val activePageManualCuts: List<Int>
        get() = activePageKey?.let { manualCutsByPageKey[it] }.orEmpty()
    val activeCutMode: CutMode get() = settings.resolvedCutMode()
    val isExtractingActiveItem: Boolean
        get() = activeItem?.id?.let { it in extractingItemIds } == true
    val activeChapterSlices: List<SliceItem> get() = slicesByChapter[activeItemIndex].orEmpty()
    val activeSlice: SliceItem? get() = activeChapterSlices.getOrNull(activeSliceIndex)

    val allResultSlices: List<GlobalSliceEntry>
        get() = slicesByChapter.entries
            .sortedBy { it.key }
            .flatMap { (chapIdx, list) ->
                val title = items.getOrNull(chapIdx)?.displayName ?: "Chapitre ${chapIdx + 1}"
                list.mapIndexed { sliceIdx, slice ->
                    GlobalSliceEntry(
                        chapterIndex = chapIdx,
                        sliceIndexInChapter = sliceIdx,
                        chapterTitle = title,
                        slice = slice
                    )
                }
            }

    val totalResultSlicesCount: Int
        get() = allResultSlices.size

    val globalResultIndex: Int
        get() = allResultSlices.indexOfFirst {
            it.chapterIndex == activeItemIndex && it.sliceIndexInChapter == activeSliceIndex
        }

    val globalResultPosition: Int
        get() = if (globalResultIndex >= 0) globalResultIndex + 1 else 0

    val hasPrevResultSlice: Boolean
        get() = globalResultIndex > 0

    val hasNextResultSlice: Boolean
        get() = globalResultIndex >= 0 && globalResultIndex < allResultSlices.lastIndex
}

private data class WorkspaceState(
    val items: List<ProjectChapterItem> = emptyList(),
    val activeItemIndex: Int = 0,
    val activePageIndex: Int = 0,
    val activeSliceIndex: Int = 0,
    val viewMode: ViewerMode = ViewerMode.SOURCE,
    val stageLayoutMode: StageLayoutMode = StageLayoutMode.FOCUS,
    val zoomScale: Float = 1f,
    val isFullscreen: Boolean = false,
    val isImporting: Boolean = false,
    val isManualEditorOpen: Boolean = false,
    val isPreviewingPage: Boolean = false,
    val extractingItemIds: Set<String> = emptySet(),
    val manualCutsByPageKey: Map<String, List<Int>> = emptyMap(),
    val activeWorkId: UUID? = null,
    val updateStatusMessage: String? = null,
    val isCheckingUpdates: Boolean = false
)

class KatanaViewModel(application: Application) : AndroidViewModel(application) {

    sealed interface PendingSafExportAction {
        data object FullCut : PendingSafExportAction
        data class SinglePageCut(val manualCutsOverride: List<Int>? = null) : PendingSafExportAction
    }

    private val _exportFolderPickerRequests = Channel<Unit>(Channel.BUFFERED)
    val exportFolderPickerRequests = _exportFolderPickerRequests.receiveAsFlow()

    private val container = (application as KatanaCutterApp).container
    private val repository = container.repository
    private val hardwareMonitor = container.hardwareMonitor
    private val updaterService = container.updaterService
    private val workManager = WorkManager.getInstance(application)
    private val json = Json { ignoreUnknownKeys = true }
    private var activeWorkObserverJob: Job? = null
    private val extractionJobs = mutableMapOf<String, Job>()
    private var pendingSafExportAction: PendingSafExportAction? = null

    private val workspaceState = MutableStateFlow(WorkspaceState())

    private val coreStreams = combine(
        workspaceState,
        repository.settingsFlow,
        repository.progress,
        repository.slicesByChapter,
        hardwareMonitor.observeStats(1800L)
    ) { ws, settings, progress, slicesMap, hw ->
        CoreSnapshot(ws, settings, progress, slicesMap, hw)
    }

    private val recordStreams = combine(
        repository.logger.logs,
        repository.notifications,
        repository.unreadNotificationCount,
        repository.historyFlow,
        repository.projectsFlow,
        repository.profilesFlow
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        RecordSnapshot(
            logs = arr[0] as List<LogEntry>,
            notifications = arr[1] as List<AppNotification>,
            unreadCount = arr[2] as Int,
            history = arr[3] as List<HistoryRecord>,
            savedProjects = arr[4] as List<SavedProject>,
            profiles = arr[5] as List<CuttingProfile>
        )
    }

    val uiState: StateFlow<KatanaUiState> = combine(coreStreams, recordStreams) { core, rec ->
        val safeItemIdx = core.ws.activeItemIndex.coerceIn(0, (core.ws.items.size - 1).coerceAtLeast(0))
        val activePagesSize = core.ws.items.getOrNull(safeItemIdx)?.pages?.size ?: 0
        val safePageIdx = core.ws.activePageIndex.coerceIn(0, (activePagesSize - 1).coerceAtLeast(0))
        KatanaUiState(
            items = core.ws.items,
            activeItemIndex = safeItemIdx,
            activePageIndex = safePageIdx,
            slicesByChapter = core.slicesMap,
            activeSliceIndex = core.ws.activeSliceIndex,
            viewMode = core.ws.viewMode,
            stageLayoutMode = core.ws.stageLayoutMode,
            zoomScale = core.ws.zoomScale,
            isFullscreen = core.ws.isFullscreen,
            isImporting = core.ws.isImporting,
            isManualEditorOpen = core.ws.isManualEditorOpen,
            isPreviewingPage = core.ws.isPreviewingPage,
            extractingItemIds = core.ws.extractingItemIds,
            manualCutsByPageKey = core.ws.manualCutsByPageKey,
            settings = core.settings,
            progress = core.progress,
            hardwareStats = core.hw,
            logs = rec.logs,
            notifications = rec.notifications,
            unreadNotifications = rec.unreadCount,
            history = rec.history,
            savedProjects = rec.savedProjects,
            profiles = rec.profiles,
            updateStatusMessage = core.ws.updateStatusMessage,
            isCheckingUpdates = core.ws.isCheckingUpdates
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = KatanaUiState()
    )

    private data class CoreSnapshot(
        val ws: WorkspaceState,
        val settings: CutterSettings,
        val progress: ProcessingProgress,
        val slicesMap: Map<Int, List<SliceItem>>,
        val hw: HardwareStats
    )

    private data class RecordSnapshot(
        val logs: List<LogEntry>,
        val notifications: List<AppNotification>,
        val unreadCount: Int,
        val history: List<HistoryRecord>,
        val savedProjects: List<SavedProject>,
        val profiles: List<CuttingProfile>
    )

    fun importSelectedUris(uris: List<Uri>, append: Boolean = false) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            workspaceState.update { it.copy(isImporting = true) }
            val imported = repository.inspectSelectedUris(uris)
            if (imported.isEmpty()) {
                repository.emitNotification(
                    NotificationLevel.WARNING,
                    "Importation",
                    "Aucun fichier compatible (CBZ, PDF ou image) trouvé."
                )
            } else {
                val existing = if (append) workspaceState.value.items else emptyList()
                val existingUris = existing.mapTo(HashSet()) { it.uriString }
                val newItems = imported.filter { it.uriString !in existingUris }
                val finalItems = if (append) existing + newItems else imported

                if (!append) {
                    cancelAndCleanRemovedWorkspaces(existing, finalItems)
                }

                if (append && newItems.isEmpty()) {
                    repository.emitNotification(
                        NotificationLevel.INFO,
                        "File d'attente",
                        "Les fichiers sélectionnés sont déjà présents dans la file."
                    )
                } else {
                    repository.clearAllSlices()
                    repository.resetProgressToReady()
                    val targetIdx = if (append && existing.isNotEmpty()) existing.size else 0
                    workspaceState.update {
                        it.copy(
                            items = finalItems,
                            activeItemIndex = targetIdx.coerceIn(0, (finalItems.size - 1).coerceAtLeast(0)),
                            activePageIndex = 0,
                            activeSliceIndex = 0,
                            viewMode = ViewerMode.SOURCE,
                            stageLayoutMode = StageLayoutMode.FOCUS,
                            zoomScale = 1f,
                            isImporting = false,
                            manualCutsByPageKey = if (append) it.manualCutsByPageKey else emptyMap()
                        )
                    }
                    scheduleBackgroundPageExtraction(if (append) newItems else finalItems)
                    val countAdded = if (append) newItems.size else finalItems.size
                    val totalPagesLoaded = (if (append) newItems else finalItems).sumOf { it.pages.size }
                    repository.logger.import("[IMPORT] $countAdded fichier(s) chargé(s), $totalPagesLoaded page(s) prête(s) (Total file : ${finalItems.size}).")
                    repository.emitNotification(
                        NotificationLevel.SUCCESS,
                        "Importation",
                        if (append && existing.isNotEmpty()) {
                            "$countAdded fichier(s) ajouté(s) à la file (Total : ${finalItems.size})."
                        } else {
                            "$countAdded fichier(s) chargé(s) avec succès."
                        }
                    )
                }
            }
            workspaceState.update { it.copy(isImporting = false) }
        }
    }

    fun importFolderTree(treeUri: Uri, append: Boolean = false) {
        viewModelScope.launch {
            workspaceState.update { it.copy(isImporting = true) }
            val imported = repository.inspectFolderContainers(treeUri)
            if (imported.isEmpty()) {
                repository.logger.warning("[ATTENTION] Aucun fichier .cbz, .zip ou .pdf trouvé dans ce dossier.")
                repository.emitNotification(
                    NotificationLevel.WARNING,
                    "Importation Dossier",
                    "Aucun fichier CBZ, ZIP ou PDF trouvé dans le dossier sélectionné."
                )
            } else {
                val existing = if (append) workspaceState.value.items else emptyList()
                val existingUris = existing.mapTo(HashSet()) { it.uriString }
                val newItems = imported.filter { it.uriString !in existingUris }
                val finalItems = if (append) existing + newItems else imported

                if (!append) {
                    cancelAndCleanRemovedWorkspaces(existing, finalItems)
                }

                if (append && newItems.isEmpty()) {
                    repository.emitNotification(
                        NotificationLevel.INFO,
                        "File d'attente",
                        "Tous les chapitres de ce dossier sont déjà dans la file."
                    )
                } else {
                    repository.clearAllSlices()
                    repository.resetProgressToReady()
                    val targetIdx = if (append && existing.isNotEmpty()) existing.size else 0
                    workspaceState.update {
                        it.copy(
                            items = finalItems,
                            activeItemIndex = targetIdx.coerceIn(0, (finalItems.size - 1).coerceAtLeast(0)),
                            activePageIndex = 0,
                            activeSliceIndex = 0,
                            viewMode = ViewerMode.SOURCE,
                            stageLayoutMode = StageLayoutMode.FOCUS,
                            zoomScale = 1f,
                            isImporting = false,
                            manualCutsByPageKey = if (append) it.manualCutsByPageKey else emptyMap()
                        )
                    }
                    scheduleBackgroundPageExtraction(if (append) newItems else finalItems)
                    val countAdded = if (append) newItems.size else finalItems.size
                    repository.logger.import("[DOSSIER] $countAdded fichier(s) (CBZ/PDF) chargé(s) (Total file : ${finalItems.size}).")
                    repository.emitNotification(
                        NotificationLevel.SUCCESS,
                        "Importation Dossier",
                        "$countAdded fichier(s) (CBZ/PDF) chargé(s) avec succès."
                    )
                }
            }
            workspaceState.update { it.copy(isImporting = false) }
        }
    }

    private fun cancelAndCleanRemovedWorkspaces(oldItems: List<ProjectChapterItem>, keptItems: List<ProjectChapterItem>) {
        val keptIds = keptItems.mapTo(HashSet()) { it.id }
        for (old in oldItems) {
            if (old.id !in keptIds) {
                extractionJobs.remove(old.id)?.cancel()
                container.tempManager.cleanupItemWorkspace(old.id)
            }
        }
    }

    private fun scheduleBackgroundPageExtraction(itemsToCheck: List<ProjectChapterItem>) {
        for (item in itemsToCheck) {
            val needsExtraction = !item.extractionCompleted ||
                item.pages.isEmpty() ||
                item.pages.any { !File(it.filePath).let { f -> f.exists() && f.length() > 0L } }
            if (!needsExtraction) continue
            if (extractionJobs[item.id]?.isActive == true) continue

            workspaceState.update { it.copy(extractingItemIds = it.extractingItemIds + item.id) }
            val job = viewModelScope.launch {
                try {
                    repository.ensureItemPagesExtracted(item) { extractedPages, completed ->
                        workspaceState.update { ws ->
                            val updatedItems = ws.items.map { existing ->
                                if (existing.id != item.id) {
                                    existing
                                } else {
                                    val first = extractedPages.firstOrNull()
                                    existing.copy(
                                        pages = extractedPages,
                                        extractionCompleted = completed,
                                        pageCount = maxOf(existing.pageCount, extractedPages.size).coerceAtLeast(1),
                                        thumbnailPath = existing.thumbnailPath?.takeIf { File(it).exists() } ?: first?.filePath,
                                        width = if (existing.width > 0) existing.width else first?.width ?: 0,
                                        height = if (existing.height > 0) existing.height else first?.height ?: 0
                                    )
                                }
                            }
                            ws.copy(
                                items = updatedItems,
                                extractingItemIds = if (completed) ws.extractingItemIds - item.id else ws.extractingItemIds
                            )
                        }
                    }
                } finally {
                    workspaceState.update { it.copy(extractingItemIds = it.extractingItemIds - item.id) }
                    extractionJobs.remove(item.id)
                }
            }
            extractionJobs[item.id] = job
        }
    }

    fun removeItemAt(index: Int) {
        val current = workspaceState.value.items
        if (index !in current.indices) return
        val removed = current[index]
        extractionJobs.remove(removed.id)?.cancel()
        container.tempManager.cleanupItemWorkspace(removed.id)
        val updated = current.toMutableList().apply { removeAt(index) }
        repository.clearAllSlices()
        workspaceState.update { ws ->
            val filteredCuts = ws.manualCutsByPageKey.filterKeys { !it.startsWith("${removed.id}:") }
            ws.copy(
                items = updated,
                activeItemIndex = ws.activeItemIndex.coerceIn(0, (updated.size - 1).coerceAtLeast(0)),
                activePageIndex = 0,
                activeSliceIndex = 0,
                viewMode = ViewerMode.SOURCE,
                stageLayoutMode = StageLayoutMode.FOCUS,
                manualCutsByPageKey = filteredCuts
            )
        }
    }

    fun moveItem(fromIndex: Int, toIndex: Int) {
        val current = workspaceState.value.items
        if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) return
        val updated = current.toMutableList()
        val moved = updated.removeAt(fromIndex)
        updated.add(toIndex, moved)
        repository.clearAllSlices()
        workspaceState.update { ws ->
            val nextActive = when (ws.activeItemIndex) {
                fromIndex -> toIndex
                in (minOf(fromIndex, toIndex)..maxOf(fromIndex, toIndex)) -> {
                    if (fromIndex < toIndex) ws.activeItemIndex - 1 else ws.activeItemIndex + 1
                }
                else -> ws.activeItemIndex
            }
            ws.copy(
                items = updated,
                activeItemIndex = nextActive.coerceIn(0, updated.lastIndex),
                activeSliceIndex = 0,
                viewMode = ViewerMode.SOURCE,
                stageLayoutMode = StageLayoutMode.FOCUS
            )
        }
    }

    fun clearAllItems() {
        if (workspaceState.value.items.isEmpty()) return
        extractionJobs.values.forEach { it.cancel() }
        extractionJobs.clear()
        container.tempManager.cleanupAllWorkspaces()
        repository.clearAllSlices()
        repository.resetProgressToReady()
        workspaceState.update {
            it.copy(
                items = emptyList(),
                activeItemIndex = 0,
                activePageIndex = 0,
                activeSliceIndex = 0,
                viewMode = ViewerMode.SOURCE,
                stageLayoutMode = StageLayoutMode.FOCUS,
                zoomScale = 1f,
                isManualEditorOpen = false,
                extractingItemIds = emptySet(),
                manualCutsByPageKey = emptyMap()
            )
        }
        repository.logger.info("[FILE] File d'attente vidée.")
    }

    fun selectChapter(index: Int, initialPageIndex: Int = 0) {
        val items = workspaceState.value.items
        if (index !in items.indices) return
        val targetItem = items[index]
        val hasSlicesForChapter = !uiState.value.slicesByChapter[index].isNullOrEmpty()
        val safePage = if (targetItem.pages.isEmpty()) {
            0
        } else {
            initialPageIndex.coerceIn(0, targetItem.pages.lastIndex)
        }
        workspaceState.update {
            it.copy(
                activeItemIndex = index,
                activePageIndex = safePage,
                activeSliceIndex = 0,
                viewMode = if (it.viewMode == ViewerMode.RESULT && hasSlicesForChapter) ViewerMode.RESULT else ViewerMode.SOURCE,
                zoomScale = 1f
            )
        }
        scheduleBackgroundPageExtraction(listOf(targetItem))
    }

    fun navigateChapter(delta: Int) {
        val size = workspaceState.value.items.size
        if (size == 0) return
        val next = workspaceState.value.activeItemIndex + delta
        if (next in 0 until size) {
            selectChapter(next)
        }
    }

    fun selectPage(pageIndex: Int) {
        val activeItem = uiState.value.activeItem ?: return
        val pages = activeItem.pages
        if (pages.isEmpty()) return
        val clamped = pageIndex.coerceIn(0, pages.lastIndex)
        workspaceState.update {
            it.copy(
                activePageIndex = clamped,
                viewMode = ViewerMode.SOURCE,
                zoomScale = 1f
            )
        }
    }

    fun navigatePage(delta: Int) {
        val state = uiState.value
        val activeItem = state.activeItem ?: return
        val pages = activeItem.pages
        if (pages.isEmpty()) {
            navigateChapter(delta)
            return
        }
        val next = state.activePageIndex + delta
        when {
            next in pages.indices -> selectPage(next)
            delta > 0 && state.activeItemIndex < state.items.lastIndex -> selectChapter(state.activeItemIndex + 1, 0)
            delta < 0 && state.activeItemIndex > 0 -> {
                val prevPages = state.items[state.activeItemIndex - 1].pages
                selectChapter(state.activeItemIndex - 1, (prevPages.size - 1).coerceAtLeast(0))
            }
        }
    }

    fun selectSlice(index: Int) {
        val slices = uiState.value.activeChapterSlices
        if (index !in slices.indices) return
        workspaceState.update {
            it.copy(
                activeSliceIndex = index,
                viewMode = ViewerMode.RESULT,
                zoomScale = 1f
            )
        }
    }

    fun selectGlobalResultSlice(chapterIndex: Int, sliceIndexInChapter: Int) {
        val chapterSlices = uiState.value.slicesByChapter[chapterIndex].orEmpty()
        if (sliceIndexInChapter !in chapterSlices.indices) return
        workspaceState.update {
            it.copy(
                activeItemIndex = chapterIndex,
                activePageIndex = 0,
                activeSliceIndex = sliceIndexInChapter,
                viewMode = ViewerMode.RESULT,
                zoomScale = 1f
            )
        }
    }

    fun jumpToFirstAvailableResultSlice() {
        val first = uiState.value.allResultSlices.firstOrNull() ?: return
        selectGlobalResultSlice(first.chapterIndex, first.sliceIndexInChapter)
    }

    fun navigateSlice(delta: Int) {
        val state = uiState.value
        val allEntries = state.allResultSlices
        if (allEntries.isEmpty()) return

        val currentGlobal = state.globalResultIndex
        if (currentGlobal < 0) {
            val target = if (delta >= 0) allEntries.first() else allEntries.last()
            selectGlobalResultSlice(target.chapterIndex, target.sliceIndexInChapter)
            return
        }
        val targetIndex = (currentGlobal + delta).coerceIn(0, allEntries.lastIndex)
        if (targetIndex == currentGlobal) return
        val target = allEntries[targetIndex]
        selectGlobalResultSlice(target.chapterIndex, target.sliceIndexInChapter)
    }

    fun switchToSourceView() {
        val state = uiState.value
        val allEntries = state.allResultSlices
        if (state.viewMode == ViewerMode.SOURCE && allEntries.isNotEmpty()) {
            if (state.activeChapterSlices.isNotEmpty()) {
                workspaceState.update { it.copy(viewMode = ViewerMode.RESULT, zoomScale = 1f) }
            } else {
                val first = allEntries.first()
                selectGlobalResultSlice(first.chapterIndex, first.sliceIndexInChapter)
            }
        } else {
            workspaceState.update { it.copy(viewMode = ViewerMode.SOURCE, zoomScale = 1f) }
        }
    }

    fun toggleStageLayoutMode() {
        val state = uiState.value
        val hasAnySlices = state.totalResultSlicesCount > 0
        workspaceState.update { ws ->
            val nextLayout = if (ws.stageLayoutMode == StageLayoutMode.FOCUS) {
                StageLayoutMode.CONTINUOUS
            } else {
                StageLayoutMode.FOCUS
            }
            val shouldSwitchToResult = nextLayout == StageLayoutMode.CONTINUOUS && hasAnySlices
            ws.copy(
                stageLayoutMode = nextLayout,
                viewMode = if (shouldSwitchToResult) ViewerMode.RESULT else ws.viewMode,
                zoomScale = 1f
            )
        }
    }

    fun setCutMode(mode: CutMode) {
        viewModelScope.launch {
            repository.updateSettings { current ->
                current.copy(
                    cutMode = mode,
                    intelligentSplit = (mode == CutMode.INTELLIGENT)
                )
            }
            repository.logger.config("[CONFIG] Mode de découpe : ${mode.displayLabel}")
        }
    }

    fun openManualCutEditor() {
        val state = uiState.value
        val activePage = state.activePage
        if (activePage == null) {
            state.activeItem?.let { scheduleBackgroundPageExtraction(listOf(it)) }
            repository.emitNotification(
                NotificationLevel.INFO,
                "Éditeur manuel",
                "Extraction des pages en cours, veuillez patienter un instant."
            )
            return
        }
        workspaceState.update { it.copy(isManualEditorOpen = true) }
    }

    fun closeManualCutEditor() {
        workspaceState.update { it.copy(isManualEditorOpen = false) }
    }

    fun saveManualCutsForActivePage(cutsY: List<Int>, autoPreview: Boolean = true) {
        val state = uiState.value
        val item = state.activeItem ?: return
        val page = state.activePage ?: return
        val normalizedCuts = cutsY.filter { it > 0 }.distinct().sorted()
        val key = "${item.id}:${page.pageIndex}"

        workspaceState.update { ws ->
            val nextMap = if (normalizedCuts.isEmpty()) {
                ws.manualCutsByPageKey - key
            } else {
                ws.manualCutsByPageKey + (key to normalizedCuts)
            }
            ws.copy(
                manualCutsByPageKey = nextMap,
                isManualEditorOpen = false
            )
        }

        repository.logger.config(
            "[MANUEL] ${normalizedCuts.size} ligne(s) de coupe validée(s) sur ${item.displayName} (page ${page.pageIndex + 1})."
        )
        viewModelScope.launch {
            if (normalizedCuts.isNotEmpty()) {
                repository.updateSettings { current ->
                    current.copy(
                        cutMode = CutMode.MANUAL,
                        intelligentSplit = false
                    )
                }
            }
            if (autoPreview) {
                executeSinglePageCutAndExport(
                    overrideManualCuts = normalizedCuts,
                    explicitTreeUriString = null,
                    skipSafPrompt = false
                )
            }
        }
    }

    fun previewCutForActivePage(overrideManualCuts: List<Int>? = null) {
        viewModelScope.launch {
            executeSinglePageCutAndExport(
                overrideManualCuts = overrideManualCuts,
                explicitTreeUriString = null,
                skipSafPrompt = false
            )
        }
    }

    private suspend fun executeSinglePageCutAndExport(
        overrideManualCuts: List<Int>?,
        explicitTreeUriString: String?,
        skipSafPrompt: Boolean
    ) {
        val state = uiState.value
        val item = state.activeItem ?: return
        val page = state.activePage
        if (page == null) {
            repository.emitNotification(
                NotificationLevel.WARNING,
                "Aperçu découpe",
                "Aucune page prête à découper pour ce fichier."
            )
            return
        }
        val activeIdx = state.activeItemIndex
        val pageKey = "${item.id}:${page.pageIndex}"
        val manualCuts = overrideManualCuts ?: state.manualCutsByPageKey[pageKey]
        val liveSettings = repository.settingsFlow.first()

        val resolvedTreeUri = explicitTreeUriString ?: liveSettings.defaultExportTreeUri
        val canWriteSaf = repository.isSafTreeWritable(resolvedTreeUri)

        if (!canWriteSaf && !skipSafPrompt) {
            pendingSafExportAction = PendingSafExportAction.SinglePageCut(manualCuts)
            repository.emitNotification(
                NotificationLevel.INFO,
                "Dossier de sortie requis",
                "Choisissez une fois le dossier où enregistrer automatiquement vos découpes."
            )
            _exportFolderPickerRequests.trySend(Unit)
            return
        }

        workspaceState.update { it.copy(isPreviewingPage = true) }
        try {
            val exportResult = repository.cutAndAutoExportSinglePage(
                item = item,
                page = page,
                settings = liveSettings,
                manualCutsY = manualCuts,
                destinationTreeUri = if (canWriteSaf) resolvedTreeUri else null,
                destinationLocalDir = null
            )

            if (exportResult.permissionLost && !skipSafPrompt) {
                pendingSafExportAction = PendingSafExportAction.SinglePageCut(manualCuts)
                repository.emitNotification(
                    NotificationLevel.WARNING,
                    "Permission dossier expirée",
                    "Veuillez sélectionner à nouveau le dossier d'enregistrement."
                )
                _exportFolderPickerRequests.trySend(Unit)
                return
            }

            if (exportResult.slices.isNotEmpty()) {
                repository.setChapterSlices(activeIdx, exportResult.slices)
                workspaceState.update {
                    it.copy(
                        activeSliceIndex = 0,
                        viewMode = ViewerMode.RESULT,
                        zoomScale = 1f
                    )
                }
                val destDisplay = exportResult.exportedDestinationDisplay
                if (destDisplay != null) {
                    repository.logger.process(
                        "[EXPORT AUTO] Page ${page.pageIndex + 1} (${liveSettings.resolvedCutMode().displayLabel}) : ${exportResult.slices.size} tranche(s) enregistrée(s) dans '$destDisplay'."
                    )
                    repository.emitNotification(
                        NotificationLevel.SUCCESS,
                        "Enregistrement automatique",
                        "${exportResult.slices.size} tranche(s) enregistrée(s) dans '$destDisplay'."
                    )
                } else {
                    repository.logger.process(
                        "[APERÇU] Page ${page.pageIndex + 1} (${liveSettings.resolvedCutMode().displayLabel}) : ${exportResult.slices.size} section(s) générée(s) en aperçu local."
                    )
                    repository.emitNotification(
                        NotificationLevel.WARNING,
                        "Aperçu sans enregistrement",
                        "Aucun dossier sélectionné : aperçu affiché mais non enregistré."
                    )
                }
            } else {
                repository.emitNotification(
                    NotificationLevel.ERROR,
                    "Enregistrement découpe",
                    exportResult.errorMessage ?: "Impossible de générer ou enregistrer la découpe pour cette page."
                )
            }
        } finally {
            workspaceState.update { it.copy(isPreviewingPage = false) }
        }
    }

    fun requestStartFullCut() {
        val items = workspaceState.value.items
        if (items.isEmpty()) {
            repository.emitNotification(
                NotificationLevel.ERROR,
                "Découpage",
                "Aucun fichier à découper. Importez d'abord des images, CBZ ou PDF."
            )
            return
        }
        if (repository.progress.value.isRunning) {
            repository.emitNotification(
                NotificationLevel.WARNING,
                "Découpage",
                "Un découpage est déjà en cours."
            )
            return
        }

        viewModelScope.launch {
            val liveSettings = repository.settingsFlow.first()
            val savedUri = liveSettings.defaultExportTreeUri
            if (savedUri != null && repository.isSafTreeWritable(savedUri)) {
                startCuttingWithSafTree(Uri.parse(savedUri))
            } else {
                pendingSafExportAction = PendingSafExportAction.FullCut
                _exportFolderPickerRequests.trySend(Unit)
            }
        }
    }

    fun onExportFolderSelectedForPendingAction(treeUri: Uri) {
        val pending = pendingSafExportAction
        pendingSafExportAction = null

        viewModelScope.launch {
            repository.takePersistableReadWritePermission(treeUri)
            val displayName = repository.getTreeDisplayName(treeUri)
            val treeUriStr = treeUri.toString()
            repository.updateSettings { current ->
                current.copy(
                    defaultExportTreeUri = treeUriStr,
                    defaultExportDisplayName = displayName
                )
            }
            repository.logger.config("[EXPORT] Dossier de sortie mémorisé automatiquement : '$displayName'.")

            when (pending) {
                is PendingSafExportAction.SinglePageCut -> {
                    executeSinglePageCutAndExport(
                        overrideManualCuts = pending.manualCutsOverride,
                        explicitTreeUriString = treeUriStr,
                        skipSafPrompt = true
                    )
                }
                PendingSafExportAction.FullCut, null -> {
                    startCuttingWithSafTree(treeUri)
                }
            }
        }
    }

    fun onExportFolderPickerCancelled() {
        val pending = pendingSafExportAction
        pendingSafExportAction = null
        when (pending) {
            is PendingSafExportAction.SinglePageCut -> {
                viewModelScope.launch {
                    executeSinglePageCutAndExport(
                        overrideManualCuts = pending.manualCutsOverride,
                        explicitTreeUriString = null,
                        skipSafPrompt = true
                    )
                }
            }
            PendingSafExportAction.FullCut -> {
                repository.emitNotification(
                    NotificationLevel.WARNING,
                    "Découpage annulé",
                    "Sélectionnez un dossier pour enregistrer les images découpées."
                )
            }
            null -> Unit
        }
    }

    fun zoomIn() {
        workspaceState.update { it.copy(zoomScale = (it.zoomScale + 0.25f).coerceAtMost(3.5f)) }
    }

    fun zoomOut() {
        workspaceState.update { it.copy(zoomScale = (it.zoomScale - 0.25f).coerceAtLeast(0.5f)) }
    }

    fun setZoom(scale: Float) {
        workspaceState.update { it.copy(zoomScale = scale.coerceIn(0.5f, 3.5f)) }
    }

    fun resetZoom() {
        workspaceState.update { it.copy(zoomScale = 1f) }
    }

    fun toggleFullscreen() {
        workspaceState.update { it.copy(isFullscreen = !it.isFullscreen) }
    }

    fun toggleTheme() {
        viewModelScope.launch {
            repository.updateSettings { current -> current.copy(darkTheme = !current.darkTheme) }
        }
    }

    fun toggleGroupingFromHeader() {
        viewModelScope.launch {
            val updated = repository.updateSettings { current ->
                current.copy(enableGrouping = !current.enableGrouping)
            }
            val txt = if (updated.enableGrouping) "ACTIVÉ (assemblage continu)" else "DÉSACTIVÉ (découpe page par page)"
            repository.logger.config("[CONFIG] Regroupement avant découpe : $txt")
        }
    }

    fun toggleExportCbz() {
        viewModelScope.launch {
            val updated = repository.updateSettings { current ->
                current.copy(exportAsCbz = !current.exportAsCbz)
            }
            val txt = if (updated.exportAsCbz) "Archive CBZ par chapitre" else "Sous-dossiers par chapitre"
            repository.logger.config("[CONFIG] Format d'organisation : $txt")
        }
    }

    fun startCuttingWithSafTree(treeUri: Uri) {
        val items = workspaceState.value.items
        if (items.isEmpty()) {
            repository.emitNotification(
                NotificationLevel.ERROR,
                "Découpage",
                "Aucun fichier à découper. Importez d'abord des images, CBZ ou PDF."
            )
            return
        }
        if (repository.progress.value.isRunning) {
            repository.emitNotification(
                NotificationLevel.WARNING,
                "Découpage",
                "Un découpage est déjà en cours."
            )
            return
        }

        repository.takePersistableReadWritePermission(treeUri)
        val treeUriString = treeUri.toString()
        val displayName = repository.getTreeDisplayName(treeUri)
        repository.updateProgress(
            ProcessingProgress(
                isRunning = true,
                phase = TaskPhase.EXTRACTING,
                progressPercent = 0,
                statusText = "DÉMARRAGE...",
                totalImages = items.size
            )
        )

        val manualCutsSnapshot = workspaceState.value.manualCutsByPageKey
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val liveSettings = repository.settingsFlow.first()
                if (liveSettings.defaultExportTreeUri != treeUriString) {
                    repository.updateSettings { current ->
                        current.copy(
                            defaultExportTreeUri = treeUriString,
                            defaultExportDisplayName = displayName
                        )
                    }
                    repository.logger.config("[EXPORT] Dossier de sortie mémorisé automatiquement : '$displayName'.")
                }

                val manifestDir = File(getApplication<Application>().cacheDir, "manifests").apply { mkdirs() }
                val manifestFile = File(manifestDir, "job_${UUID.randomUUID()}.json")
                val manifest = CuttingJobManifest(
                    items = items,
                    destinationTreeUri = treeUriString,
                    manualCutsByPageKey = manualCutsSnapshot
                )
                manifestFile.writeText(json.encodeToString(manifest))

                val request = OneTimeWorkRequestBuilder<KatanaCuttingWorker>()
                    .setInputData(workDataOf(KatanaCuttingWorker.KEY_MANIFEST_PATH to manifestFile.absolutePath))
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .build()

                workspaceState.update { it.copy(activeWorkId = request.id) }
                workManager.enqueueUniqueWork(
                    "katana_cutting_job",
                    ExistingWorkPolicy.REPLACE,
                    request
                )
                activeWorkObserverJob?.cancel()
                activeWorkObserverJob = viewModelScope.launch {
                    workManager.getWorkInfoByIdFlow(request.id).collect { info ->
                        if (info != null && info.state.isFinished) {
                            if (info.state == WorkInfo.State.SUCCEEDED) {
                                val slicesMap = repository.slicesByChapter.value
                                val currentIdx = workspaceState.value.activeItemIndex.coerceIn(
                                    0,
                                    (workspaceState.value.items.size - 1).coerceAtLeast(0)
                                )
                                val targetChapterIdx = if (!slicesMap[currentIdx].isNullOrEmpty()) {
                                    currentIdx
                                } else {
                                    slicesMap.entries.firstOrNull { it.value.isNotEmpty() }?.key ?: currentIdx
                                }
                                if (!slicesMap[targetChapterIdx].isNullOrEmpty()) {
                                    workspaceState.update {
                                        it.copy(
                                            activeItemIndex = targetChapterIdx,
                                            activeSliceIndex = 0,
                                            viewMode = ViewerMode.RESULT,
                                            zoomScale = 1f
                                        )
                                    }
                                }
                            } else {
                                val currentProgress = repository.progress.value
                                if (currentProgress.isRunning) {
                                    val phase = if (info.state == WorkInfo.State.CANCELLED) {
                                        TaskPhase.CANCELLED
                                    } else {
                                        TaskPhase.ERROR
                                    }
                                    repository.updateProgress(
                                        currentProgress.copy(
                                            isRunning = false,
                                            phase = phase,
                                            statusText = phase.label
                                        )
                                    )
                                }
                            }
                            activeWorkObserverJob?.cancel()
                        }
                    }
                }
            } catch (e: Exception) {
                repository.updateProgress(
                    ProcessingProgress(
                        isRunning = false,
                        phase = TaskPhase.ERROR,
                        statusText = "ERREUR"
                    )
                )
                repository.emitNotification(
                    NotificationLevel.ERROR,
                    "Découpage",
                    "Impossible de démarrer le traitement : ${e.message}"
                )
            }
        }
    }

    fun cancelCutting() {
        workManager.cancelUniqueWork("katana_cutting_job")
        workspaceState.value.activeWorkId?.let { id ->
            workManager.cancelWorkById(id)
        }
        workManager.cancelAllWork()
    }

    fun saveSettings(settings: CutterSettings) {
        viewModelScope.launch {
            val mode = settings.resolvedCutMode()
            val normalized = settings.copy(
                cutMode = mode,
                intelligentSplit = (mode == CutMode.INTELLIGENT)
            )
            repository.saveSettings(normalized)
            repository.logger.config("[CONFIG] Paramètres utilisateur enregistrés avec succès.")
            repository.emitNotification(
                NotificationLevel.SUCCESS,
                "Configuration",
                "Paramètres enregistrés avec succès."
            )
        }
    }

    fun resetSettings() {
        viewModelScope.launch {
            repository.resetSettings()
            repository.logger.config("[CONFIG] Paramètres réinitialisés aux valeurs d'usine.")
            repository.emitNotification(
                NotificationLevel.INFO,
                "Configuration",
                "Paramètres réinitialisés aux valeurs par défaut."
            )
        }
    }

    fun setDefaultExportFolder(treeUri: Uri) {
        repository.takePersistableReadWritePermission(treeUri)
        val displayName = repository.getTreeDisplayName(treeUri)
        viewModelScope.launch {
            repository.updateSettings { current ->
                current.copy(
                    defaultExportTreeUri = treeUri.toString(),
                    defaultExportDisplayName = displayName
                )
            }
            repository.emitNotification(
                NotificationLevel.SUCCESS,
                "Dossier par défaut",
                "Export par défaut défini sur '$displayName'."
            )
        }
    }

    fun clearDefaultExportFolder() {
        viewModelScope.launch {
            repository.updateSettings { current ->
                current.copy(
                    defaultExportTreeUri = null,
                    defaultExportDisplayName = null
                )
            }
        }
    }

    fun applyProfile(profile: CuttingProfile) {
        viewModelScope.launch {
            val mode = profile.settings.resolvedCutMode()
            repository.updateSettings { current ->
                profile.settings.copy(
                    cutMode = mode,
                    intelligentSplit = (mode == CutMode.INTELLIGENT),
                    darkTheme = current.darkTheme,
                    defaultExportTreeUri = current.defaultExportTreeUri,
                    defaultExportDisplayName = current.defaultExportDisplayName
                )
            }
            repository.logger.config("[PROFIL] Profil '${profile.displayName}' appliqué.")
            repository.emitNotification(
                NotificationLevel.INFO,
                "Profil appliqué",
                "Configuration '${profile.displayName}' activée."
            )
        }
    }

    fun saveCustomProfile(displayName: String) {
        if (displayName.isBlank()) return
        viewModelScope.launch {
            repository.saveProfile(displayName, displayName, uiState.value.settings)
            repository.emitNotification(
                NotificationLevel.SUCCESS,
                "Profil sauvegardé",
                "Le profil '$displayName' a été enregistré."
            )
        }
    }

    fun deleteCustomProfile(name: String) {
        viewModelScope.launch {
            repository.deleteCustomProfile(name)
        }
    }

    fun saveCurrentProject(projectName: String) {
        val items = workspaceState.value.items
        if (items.isEmpty()) {
            repository.emitNotification(
                NotificationLevel.WARNING,
                "Projet",
                "Importez au moins un fichier avant de sauvegarder le projet."
            )
            return
        }
        viewModelScope.launch {
            val totalSlices = uiState.value.slicesByChapter.values.sumOf { it.size }
            repository.saveProject(
                name = projectName.ifBlank { items.first().displayName.substringBeforeLast('.') },
                items = items,
                totalSlices = totalSlices,
                lastExportUri = uiState.value.settings.defaultExportTreeUri
            )
            repository.emitNotification(
                NotificationLevel.SUCCESS,
                "Projet sauvegardé",
                "Projet '$projectName' enregistré localement (${items.size} fichier(s))."
            )
        }
    }

    fun loadSavedProject(project: SavedProject) {
        if (project.items.isEmpty()) return
        extractionJobs.values.forEach { it.cancel() }
        extractionJobs.clear()
        repository.clearAllSlices()
        repository.resetProgressToReady()
        workspaceState.update {
            it.copy(
                items = project.items,
                activeItemIndex = 0,
                activePageIndex = 0,
                activeSliceIndex = 0,
                viewMode = ViewerMode.SOURCE,
                zoomScale = 1f,
                manualCutsByPageKey = emptyMap()
            )
        }
        scheduleBackgroundPageExtraction(project.items)
        repository.logger.import("[PROJET] Projet '${project.name}' chargé (${project.items.size} fichier(s)).")
        repository.emitNotification(
            NotificationLevel.INFO,
            "Projet chargé",
            "'${project.name}' restauré dans l'atelier."
        )
    }

    fun deleteSavedProject(id: Long) {
        viewModelScope.launch {
            repository.deleteSavedProject(id)
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            repository.clearHistory()
            repository.emitNotification(NotificationLevel.INFO, "Historique", "Historique effacé.")
        }
    }

    fun deleteHistoryEntry(id: Long) {
        viewModelScope.launch {
            repository.deleteHistoryItem(id)
        }
    }

    fun markNotificationsRead() {
        repository.markNotificationsRead()
    }

    fun clearNotifications() {
        repository.clearNotifications()
    }

    fun clearLogs() {
        repository.logger.clearLogs()
    }

    fun checkForUpdates() {
        viewModelScope.launch {
            workspaceState.update { it.copy(isCheckingUpdates = true, updateStatusMessage = null) }
            val result = updaterService.checkForUpdates()
            val message = result.fold(
                onSuccess = { info ->
                    if (info != null) {
                        "Nouvelle version v${info.version} disponible !"
                    } else {
                        "Vous utilisez déjà la dernière version (v2.8.0)."
                    }
                },
                onFailure = {
                    "Impossible de joindre le serveur de mise à jour."
                }
            )
            workspaceState.update {
                it.copy(isCheckingUpdates = false, updateStatusMessage = message)
            }
        }
    }

    fun dismissUpdateMessage() {
        workspaceState.update { it.copy(updateStatusMessage = null) }
    }

    override fun onCleared() {
        extractionJobs.values.forEach { it.cancel() }
        extractionJobs.clear()
        super.onCleared()
    }

    companion object {
        fun factory(application: Application): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                    return KatanaViewModel(application) as T
                }
            }
    }
}
