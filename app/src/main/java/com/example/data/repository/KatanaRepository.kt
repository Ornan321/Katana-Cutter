package com.example.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import androidx.exifinterface.media.ExifInterface
import com.example.core.engine.CbzExtractor
import com.example.core.engine.FileValidator
import com.example.core.engine.NaturalSort
import com.example.core.engine.PdfExtractor
import com.example.core.models.AppNotification
import com.example.core.models.CutterSettings
import com.example.core.models.CuttingProfile
import com.example.core.models.ExtractedPage
import com.example.core.models.HistoryRecord
import com.example.core.models.NotificationLevel
import com.example.core.models.ProcessingProgress
import com.example.core.models.ProjectChapterItem
import com.example.core.models.SavedProject
import com.example.core.models.SliceItem
import com.example.core.models.SourceKind
import com.example.core.models.TaskPhase
import com.example.data.local.HistoryEntity
import com.example.data.local.KatanaDatabase
import com.example.data.local.ProfileEntity
import com.example.data.local.SavedProjectEntity
import com.example.data.preferences.SettingsDataStore
import com.example.data.services.KatanaLogger
import com.example.data.services.TempManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class KatanaRepository(
    val context: Context,
    private val database: KatanaDatabase,
    private val settingsStore: SettingsDataStore,
    val logger: KatanaLogger,
    val tempManager: TempManager
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val notifTimeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val historyDateFmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())

    internal var pdfRangeExtractor: (
        context: Context,
        pdfUri: Uri,
        targetDir: File,
        onPageExtracted: (pageIndex: Int, totalPages: Int, file: File) -> Unit
    ) -> Unit = { ctx, uri, dir, onPageExtracted ->
        PdfExtractor.extractRangeFromUri(
            context = ctx,
            pdfUri = uri,
            targetDir = dir,
            startPageIndex = 0,
            maxPagesToScan = Int.MAX_VALUE,
            onPageExtracted = onPageExtracted
        )
    }

    val settingsFlow: Flow<CutterSettings> = settingsStore.settingsFlow

    val historyFlow: Flow<List<HistoryRecord>> = database.historyDao().observeHistory().map { list ->
        list.map { e ->
            HistoryRecord(
                id = e.id,
                projectName = e.projectName,
                timestampLabel = e.timestampLabel,
                createdAtMillis = e.createdAtMillis,
                sourceSummary = e.sourceSummary,
                destinationDisplay = e.destinationDisplay,
                pagesProcessed = e.pagesProcessed,
                slicesCreated = e.slicesCreated,
                status = e.status,
                executionTimeSeconds = e.executionTimeSeconds
            )
        }
    }

    val projectsFlow: Flow<List<SavedProject>> = database.projectDao().observeProjects().map { list ->
        list.map { e ->
            val items = try {
                json.decodeFromString<List<ProjectChapterItem>>(e.itemsJson)
            } catch (_: Exception) {
                emptyList()
            }
            SavedProject(
                id = e.id,
                name = e.name,
                createdAtMillis = e.createdAtMillis,
                updatedAtMillis = e.updatedAtMillis,
                items = items,
                totalSlicesGenerated = e.totalSlicesGenerated,
                lastExportUri = e.lastExportUri
            )
        }
    }

    val profilesFlow: Flow<List<CuttingProfile>> = database.profileDao().observeProfiles().map { list ->
        list.map { e ->
            val parsedSettings = try {
                json.decodeFromString<CutterSettings>(e.settingsJson)
            } catch (_: Exception) {
                CutterSettings()
            }
            CuttingProfile(
                name = e.name,
                displayName = e.displayName,
                isBuiltIn = e.isBuiltIn,
                settings = parsedSettings
            )
        }
    }

    private val _progress = MutableStateFlow(ProcessingProgress())
    val progress: StateFlow<ProcessingProgress> = _progress.asStateFlow()

    private val _slicesByChapter = MutableStateFlow<Map<Int, List<SliceItem>>>(emptyMap())
    val slicesByChapter: StateFlow<Map<Int, List<SliceItem>>> = _slicesByChapter.asStateFlow()

    private val _notifications = MutableStateFlow<List<AppNotification>>(emptyList())
    val notifications: StateFlow<List<AppNotification>> = _notifications.asStateFlow()

    private val _unreadNotificationCount = MutableStateFlow(0)
    val unreadNotificationCount: StateFlow<Int> = _unreadNotificationCount.asStateFlow()

    suspend fun initializeDefaults() {
        KatanaDatabase.ensureDefaultProfiles(database.profileDao())
    }

    suspend fun saveSettings(settings: CutterSettings) {
        settingsStore.saveSettings(settings)
    }

    suspend fun updateSettings(transform: (CutterSettings) -> CutterSettings): CutterSettings =
        settingsStore.updateSettings(transform)

    suspend fun resetSettings(): CutterSettings = settingsStore.resetSettings()

    suspend fun saveProfile(name: String, displayName: String, settings: CutterSettings) {
        val safeKey = FileValidator.getSafeFilename(name).lowercase(Locale.ROOT).ifEmpty {
            "custom_${System.currentTimeMillis()}"
        }
        database.profileDao().upsert(
            ProfileEntity(
                name = safeKey,
                displayName = displayName.trim().ifEmpty { safeKey },
                isBuiltIn = false,
                settingsJson = json.encodeToString(settings)
            )
        )
    }

    suspend fun deleteCustomProfile(name: String) {
        database.profileDao().deleteCustom(name)
    }

    suspend fun saveProject(
        name: String,
        items: List<ProjectChapterItem>,
        totalSlices: Int,
        lastExportUri: String?
    ): Long {
        val now = System.currentTimeMillis()
        val entity = SavedProjectEntity(
            name = name.trim().ifEmpty { "Projet Katana" },
            createdAtMillis = now,
            updatedAtMillis = now,
            itemsJson = json.encodeToString(items),
            totalSlicesGenerated = totalSlices,
            lastExportUri = lastExportUri
        )
        return database.projectDao().upsert(entity)
    }

    suspend fun deleteSavedProject(id: Long) {
        database.projectDao().deleteById(id)
    }

    suspend fun addHistoryEntry(
        projectName: String,
        sourceSummary: String,
        destinationDisplay: String,
        pagesProcessed: Int,
        slicesCreated: Int,
        status: String,
        executionTimeSeconds: Double
    ) {
        val now = System.currentTimeMillis()
        database.historyDao().insert(
            HistoryEntity(
                projectName = projectName,
                timestampLabel = historyDateFmt.format(Date(now)),
                createdAtMillis = now,
                sourceSummary = sourceSummary,
                destinationDisplay = destinationDisplay,
                pagesProcessed = pagesProcessed,
                slicesCreated = slicesCreated,
                status = status,
                executionTimeSeconds = executionTimeSeconds
            )
        )
    }

    suspend fun clearHistory() {
        database.historyDao().clearAll()
    }

    suspend fun deleteHistoryItem(id: Long) {
        database.historyDao().deleteById(id)
    }

    fun updateProgress(progress: ProcessingProgress) {
        _progress.value = progress
    }

    fun setChapterSlices(chapterIndex: Int, slices: List<SliceItem>) {
        _slicesByChapter.update { current ->
            current + (chapterIndex to slices)
        }
    }

    fun clearAllSlices() {
        _slicesByChapter.value = emptyMap()
        tempManager.cleanupChapterPreviews()
    }

    fun emitNotification(level: NotificationLevel, title: String, message: String) {
        val notif = AppNotification(
            id = UUID.randomUUID().toString(),
            level = level,
            title = title,
            message = message,
            timestamp = notifTimeFmt.format(Date())
        )
        _notifications.update { (listOf(notif) + it).take(80) }
        _unreadNotificationCount.update { it + 1 }

        when (level) {
            NotificationLevel.INFO -> logger.info("$title : $message")
            NotificationLevel.SUCCESS -> logger.process("$title : $message")
            NotificationLevel.WARNING -> logger.warning("$title : $message")
            NotificationLevel.ERROR -> logger.error("$title : $message")
        }
    }

    fun markNotificationsRead() {
        _unreadNotificationCount.value = 0
    }

    fun clearNotifications() {
        _notifications.value = emptyList()
        _unreadNotificationCount.value = 0
    }

    fun takePersistableReadPermission(uri: Uri) {
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Exception) {
        }
    }

    fun takePersistableReadWritePermission(uri: Uri) {
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) {
            logger.warning("[EXPORT] Permission persistante partielle ou non requise pour ce fournisseur : ${e.message}")
        }
    }

    fun isSafTreeWritable(treeUriString: String?): Boolean {
        if (treeUriString.isNullOrBlank()) return false
        return try {
            val doc = com.example.core.engine.ImageExporter.fromTreeUri(context, Uri.parse(treeUriString))
            doc != null && doc.exists() && doc.canWrite()
        } catch (_: Exception) {
            false
        }
    }

    suspend fun inspectSelectedUris(uris: List<Uri>): List<ProjectChapterItem> = withContext(Dispatchers.IO) {
        val items = mutableListOf<ProjectChapterItem>()
        for (uri in uris) {
            takePersistableReadPermission(uri)
            val info = resolveDocumentMeta(uri)
            val kind = FileValidator.detectSourceKind(info.displayName, info.mimeType)
                ?: peekSourceKindFromUri(uri)
                ?: continue
            val itemId = UUID.randomUUID().toString()
            val workspaceItemDir = tempManager.getOrCreateItemWorkspaceDir(itemId)

            val item = when (kind) {
                SourceKind.CBZ -> {
                    val extractedFiles = try {
                        CbzExtractor.extractFromUri(context, uri, workspaceItemDir) { msg ->
                            logger.warning("[CBZ] ${info.displayName} : $msg")
                        }
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (e: Throwable) {
                        logger.error("[ERREUR CBZ] ${info.displayName} : ${e.message}")
                        emptyList()
                    }
                    val pages = mapFilesToExtractedPages(extractedFiles)
                    val first = pages.firstOrNull()
                    ProjectChapterItem(
                        id = itemId,
                        displayName = info.displayName,
                        uriString = uri.toString(),
                        sourceKind = SourceKind.CBZ,
                        width = first?.width ?: 0,
                        height = first?.height ?: 0,
                        sizeBytes = info.sizeBytes,
                        thumbnailPath = first?.filePath,
                        pageCount = pages.size.coerceAtLeast(1),
                        extractedDirPath = workspaceItemDir.absolutePath,
                        pages = pages,
                        extractionCompleted = true
                    )
                }
                SourceKind.PDF -> {
                    val totalPageCount = PdfExtractor.getPageCount(context, uri)
                    val initialScanLimit = if (totalPageCount in 1..4) totalPageCount else 2
                    val initialFiles = try {
                        if (totalPageCount == 0) {
                            emptyList()
                        } else {
                            PdfExtractor.extractRangeFromUri(
                                context = context,
                                pdfUri = uri,
                                targetDir = workspaceItemDir,
                                startPageIndex = 0,
                                maxPagesToScan = initialScanLimit
                            )
                        }
                    } catch (ce: kotlinx.coroutines.CancellationException) {
                        throw ce
                    } catch (e: Throwable) {
                        logger.error("[ERREUR PDF] ${info.displayName} : ${e.message}")
                        emptyList()
                    }
                    val initialPages = mapFilesToExtractedPages(initialFiles)
                    val first = initialPages.firstOrNull()
                    ProjectChapterItem(
                        id = itemId,
                        displayName = info.displayName,
                        uriString = uri.toString(),
                        sourceKind = SourceKind.PDF,
                        width = first?.width ?: 0,
                        height = first?.height ?: 0,
                        sizeBytes = info.sizeBytes,
                        thumbnailPath = first?.filePath,
                        pageCount = totalPageCount.coerceAtLeast(initialPages.size).coerceAtLeast(1),
                        extractedDirPath = workspaceItemDir.absolutePath,
                        pages = initialPages,
                        extractionCompleted = (totalPageCount <= initialScanLimit)
                    )
                }
                SourceKind.IMAGE -> {
                    val copied = copyImageUriToWorkspace(uri, info.displayName, workspaceItemDir)
                    val dims = copied?.let { FileValidator.readImageDimensions(it) } ?: readImageBoundsFromUri(uri)
                    val pages = if (copied != null) {
                        listOf(
                            ExtractedPage(
                                pageIndex = 0,
                                filePath = copied.absolutePath,
                                name = info.displayName,
                                width = dims?.first ?: 0,
                                height = dims?.second ?: 0
                            )
                        )
                    } else {
                        emptyList()
                    }
                    ProjectChapterItem(
                        id = itemId,
                        displayName = info.displayName,
                        uriString = uri.toString(),
                        sourceKind = SourceKind.IMAGE,
                        width = dims?.first ?: 0,
                        height = dims?.second ?: 0,
                        sizeBytes = info.sizeBytes,
                        thumbnailPath = copied?.absolutePath,
                        pageCount = 1,
                        extractedDirPath = workspaceItemDir.absolutePath,
                        pages = pages,
                        extractionCompleted = copied != null
                    )
                }
            }
            items.add(item)
        }
        NaturalSort.sortBy(items) { it.displayName }
    }

    /**
     * Extrait progressivement les pages manquantes d'un chapitre (CBZ, PDF ou Image restaurée)
     * dans son répertoire de travail sans jamais re-extraire les pages déjà présentes sur disque.
     */
    suspend fun ensureItemPagesExtracted(
        item: ProjectChapterItem,
        onPagesProgress: (pages: List<ExtractedPage>, completed: Boolean) -> Unit
    ) = withContext(Dispatchers.IO) {
        val existingValid = item.pages.filter { File(it.filePath).let { f -> f.exists() && f.length() > 0L } }
        if (item.extractionCompleted && existingValid.isNotEmpty() && existingValid.size == item.pages.size) {
            onPagesProgress(existingValid, true)
            return@withContext
        }

        val workspaceItemDir = item.extractedDirPath?.let { File(it).apply { mkdirs() } }
            ?: tempManager.getOrCreateItemWorkspaceDir(item.id)
        val uri = Uri.parse(item.uriString)

        when (item.sourceKind) {
            SourceKind.CBZ -> {
                val files = try {
                    if (existingValid.isNotEmpty() && existingValid.size == item.pages.size) {
                        existingValid.map { File(it.filePath) }
                    } else {
                        CbzExtractor.extractFromUri(context, uri, workspaceItemDir) { msg ->
                            logger.warning("[CBZ] ${item.displayName} : $msg")
                        }
                    }
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (e: Throwable) {
                    logger.error("[ERREUR CBZ] ${item.displayName} : ${e.message}")
                    emptyList()
                }
                onPagesProgress(mapFilesToExtractedPages(files), true)
            }
            SourceKind.PDF -> {
                val byRawIndex = java.util.TreeMap<Int, com.example.core.models.ExtractedPage>()
                val seenCanonicalPaths = HashSet<String>()
                val renderedNameRegex = Regex("""page_(\d+)_rendered""")
                existingValid.forEach { page ->
                    val rawIdx = renderedNameRegex.find(page.name)?.groupValues?.getOrNull(1)?.toIntOrNull()?.minus(1)
                        ?: page.pageIndex
                    val canonical = runCatching { File(page.filePath).canonicalPath }.getOrDefault(page.filePath)
                    if (seenCanonicalPaths.add(canonical)) {
                        byRawIndex[rawIdx] = page
                    }
                }

                try {
                    var lastEmittedSize = byRawIndex.size
                    pdfRangeExtractor(
                        context,
                        uri,
                        workspaceItemDir
                    ) { pageIndex, _, file ->
                        val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
                        if (!byRawIndex.containsKey(pageIndex) && seenCanonicalPaths.add(canonical)) {
                            val dims = FileValidator.readImageDimensions(file)
                            byRawIndex[pageIndex] = com.example.core.models.ExtractedPage(
                                pageIndex = pageIndex,
                                filePath = file.absolutePath,
                                name = file.name,
                                width = dims?.first ?: 0,
                                height = dims?.second ?: 0
                            )
                        }
                        if (byRawIndex.size - lastEmittedSize >= 2) {
                            lastEmittedSize = byRawIndex.size
                            val snapshot = byRawIndex.values.mapIndexed { idx, p -> p.copy(pageIndex = idx) }
                            onPagesProgress(snapshot, false)
                        }
                    }
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (e: Throwable) {
                    logger.error("[ERREUR PDF] ${item.displayName} : ${e.message}")
                }
                val finalPages = byRawIndex.values.mapIndexed { idx, p -> p.copy(pageIndex = idx) }
                onPagesProgress(finalPages, true)
            }
            SourceKind.IMAGE -> {
                val pages = if (existingValid.isNotEmpty()) {
                    existingValid
                } else {
                    val copied = copyImageUriToWorkspace(uri, item.displayName, workspaceItemDir)
                    val dims = copied?.let { FileValidator.readImageDimensions(it) }
                    if (copied != null) {
                        listOf(
                            com.example.core.models.ExtractedPage(
                                pageIndex = 0,
                                filePath = copied.absolutePath,
                                name = item.displayName,
                                width = dims?.first ?: 0,
                                height = dims?.second ?: 0
                            )
                        )
                    } else {
                        emptyList()
                    }
                }
                onPagesProgress(pages, true)
            }
        }
    }

    data class SinglePageExportResult(
        val slices: List<SliceItem>,
        val exportedDestinationDisplay: String? = null,
        val permissionLost: Boolean = false,
        val errorMessage: String? = null
    )

    /**
     * Génère un aperçu réel des tranches pour une page individuelle (Auto, Intelligent ou Manuel)
     * avant l'exportation finale.
     */
    suspend fun previewCutSinglePage(
        item: ProjectChapterItem,
        page: ExtractedPage,
        settings: CutterSettings,
        manualCutsY: List<Int>?
    ): List<SliceItem> = cutAndAutoExportSinglePage(
        item = item,
        page = page,
        settings = settings,
        manualCutsY = manualCutsY,
        destinationTreeUri = null,
        destinationLocalDir = null
    ).slices

    /**
     * Découpe une page individuelle et l'enregistre automatiquement dans le dossier cible
     * (SAF ou local) en créant systématiquement un nouveau sous-dossier numéroté.
     */
    suspend fun cutAndAutoExportSinglePage(
        item: ProjectChapterItem,
        page: ExtractedPage,
        settings: CutterSettings,
        manualCutsY: List<Int>?,
        destinationTreeUri: String?,
        destinationLocalDir: File? = null
    ): SinglePageExportResult = withContext(Dispatchers.IO) {
        val pageFile = File(page.filePath)
        if (!pageFile.exists() || pageFile.length() <= 0L) {
            return@withContext SinglePageExportResult(emptyList(), errorMessage = "Fichier source de la page introuvable.")
        }

        val safRoot = destinationTreeUri?.let { uriStr ->
            try {
                com.example.core.engine.ImageExporter.fromTreeUri(context, Uri.parse(uriStr))
            } catch (_: Exception) {
                null
            }
        }
        if (destinationTreeUri != null && (safRoot == null || !safRoot.exists() || !safRoot.canWrite())) {
            return@withContext SinglePageExportResult(
                slices = emptyList(),
                permissionLost = true,
                errorMessage = "Permission d'écriture SAF expirée ou dossier introuvable."
            )
        }

        val previewDir = tempManager.createPagePreviewDir(item.id, page.pageIndex)
        val processor = com.example.core.engine.ImageProcessor(settings)
        val explicitCuts = if (settings.resolvedCutMode() == com.example.core.models.CutMode.MANUAL) {
            manualCutsY ?: emptyList()
        } else {
            null
        }

        val hasDestination = safRoot != null || destinationLocalDir != null
        if (!hasDestination) {
            val localPreviewOnly = processor.processSingleImageFile(
                context = context,
                imageFile = pageFile,
                previewCacheDir = previewDir,
                startIndex = 1,
                targetLocalDir = null,
                explicitManualCuts = explicitCuts
            )
            return@withContext SinglePageExportResult(slices = localPreviewOnly)
        }

        val baseFolderName = FileValidator.getSafeFolderName(
            item.displayName.substringBeforeLast('.')
        ).ifEmpty { "katana_output" }
        val rootLabel = safRoot?.name ?: destinationLocalDir?.name ?: "Destination"
        val startMs = System.currentTimeMillis()
        var tempCbzDir: File? = null
        var createdSubSaf: DocumentFile? = null
        var createdSubLocal: File? = null

        try {
            if (!settings.exportAsCbz) {
                val chapterSafDir = safRoot?.let {
                    com.example.core.engine.ImageExporter.prepareUniqueSafSubdir(it, baseFolderName)
                }?.also { createdSubSaf = it }
                val chapterLocalDir = destinationLocalDir?.let {
                    com.example.core.engine.ImageExporter.prepareUniqueLocalSubdir(it, baseFolderName)
                }?.also { createdSubLocal = it }
                val actualFolderName = chapterSafDir?.name ?: chapterLocalDir?.name ?: baseFolderName
                val destDisplay = "$rootLabel/$actualFolderName"

                val slices = processor.processSingleImageFile(
                    context = context,
                    imageFile = pageFile,
                    previewCacheDir = previewDir,
                    startIndex = 1,
                    targetLocalDir = chapterLocalDir,
                    targetSafDir = chapterSafDir,
                    existingSafFiles = chapterSafDir?.let { mutableMapOf() },
                    explicitManualCuts = explicitCuts
                )
                if (slices.isEmpty()) {
                    cleanupAbortedCreatedSubdirs(createdSubLocal, createdSubSaf)
                    return@withContext SinglePageExportResult(
                        slices = emptyList(),
                        errorMessage = "Aucune tranche n'a pu être générée."
                    )
                }
                val execSec = Math.round((System.currentTimeMillis() - startMs) / 10.0) / 100.0
                addHistoryEntry(
                    projectName = item.displayName,
                    sourceSummary = "${item.sourceKind.name} (Page ${page.pageIndex + 1})",
                    destinationDisplay = destDisplay,
                    pagesProcessed = 1,
                    slicesCreated = slices.size,
                    status = "Succès",
                    executionTimeSeconds = execSec
                )
                return@withContext SinglePageExportResult(
                    slices = slices,
                    exportedDestinationDisplay = destDisplay
                )
            }

            // Export CBZ pour découpe unitaire / aperçu
            val sessionDir = tempManager.createSessionDir("page_cbz_").also { tempCbzDir = it }
            val targetSafDir: DocumentFile?
            val targetSafExisting: MutableMap<String, DocumentFile>?
            val targetLocalDir: File?
            val archiveFilename: String
            val destDisplay: String
            if (settings.cbzInChapterSubfolder) {
                val subSaf = safRoot?.let {
                    com.example.core.engine.ImageExporter.prepareUniqueSafSubdir(it, baseFolderName)
                }?.also { createdSubSaf = it }
                val subLocal = destinationLocalDir?.let {
                    com.example.core.engine.ImageExporter.prepareUniqueLocalSubdir(it, baseFolderName)
                }?.also { createdSubLocal = it }
                val actualFolder = subSaf?.name ?: subLocal?.name ?: baseFolderName
                archiveFilename = "$actualFolder.cbz"
                targetSafDir = subSaf
                targetSafExisting = subSaf?.let { mutableMapOf() }
                targetLocalDir = subLocal
                destDisplay = "$rootLabel/$actualFolder/$archiveFilename"
            } else {
                val existingLower = mutableSetOf<String>().apply {
                    safRoot?.let { addAll(com.example.core.engine.ImageExporter.collectSafExistingNamesLower(it)) }
                    destinationLocalDir?.let { addAll(com.example.core.engine.ImageExporter.collectLocalExistingNamesLower(it)) }
                }
                archiveFilename = com.example.core.engine.ImageExporter.resolveUniqueCbzFilename(existingLower, baseFolderName)
                targetSafDir = safRoot
                targetSafExisting = safRoot?.let { com.example.core.engine.ImageExporter.collectSafExistingMap(it) }
                targetLocalDir = destinationLocalDir
                destDisplay = "$rootLabel/$archiveFilename"
            }

            val tempCbzFile = File(sessionDir, archiveFilename)
            val cbzWriter = com.example.core.engine.ImageExporter.CbzArchiveWriter(
                context = context,
                archiveFilename = archiveFilename,
                tempCbzFile = tempCbzFile,
                targetLocalDir = targetLocalDir,
                targetSafDir = targetSafDir,
                existingSafFiles = targetSafExisting
            )
            return@withContext try {
                val rawSlices = processor.processSingleImageFile(
                    context = context,
                    imageFile = pageFile,
                    previewCacheDir = previewDir,
                    startIndex = 1,
                    cbzWriter = cbzWriter,
                    explicitManualCuts = explicitCuts
                )
                if (rawSlices.isEmpty()) {
                    cleanupAbortedCreatedSubdirs(createdSubLocal, createdSubSaf)
                    return@withContext SinglePageExportResult(
                        slices = emptyList(),
                        errorMessage = "Aucune tranche n'a pu être générée."
                    )
                }
                val exportedUri = cbzWriter.finishAndExport()
                val execSec = Math.round((System.currentTimeMillis() - startMs) / 10.0) / 100.0
                addHistoryEntry(
                    projectName = item.displayName,
                    sourceSummary = "${item.sourceKind.name} (Page ${page.pageIndex + 1})",
                    destinationDisplay = destDisplay,
                    pagesProcessed = 1,
                    slicesCreated = rawSlices.size,
                    status = "Succès",
                    executionTimeSeconds = execSec
                )
                val finalSlices = rawSlices.map { it.copy(exportedUriString = exportedUri) }
                SinglePageExportResult(
                    slices = finalSlices,
                    exportedDestinationDisplay = destDisplay
                )
            } finally {
                cbzWriter.close()
                tempCbzFile.delete()
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            cleanupAbortedCreatedSubdirs(createdSubLocal, createdSubSaf)
            throw ce
        } catch (err: Throwable) {
            cleanupAbortedCreatedSubdirs(createdSubLocal, createdSubSaf)
            logger.error("[EXPORT AUTO] Échec sur ${item.displayName} (page ${page.pageIndex + 1}) : ${err.message}")
            return@withContext SinglePageExportResult(
                slices = emptyList(),
                errorMessage = err.message ?: "Impossible d'enregistrer dans le dossier sélectionné."
            )
        } finally {
            tempCbzDir?.let { tempManager.cleanupDir(it) }
        }
    }

    private fun cleanupAbortedCreatedSubdirs(localDir: File?, safDir: DocumentFile?) {
        if (localDir != null && localDir.exists()) {
            runCatching { localDir.deleteRecursively() }
        }
        if (safDir != null && safDir.exists()) {
            val children = runCatching { safDir.listFiles() }.getOrNull().orEmpty()
            children.forEach { child -> runCatching { child.delete() } }
            runCatching { safDir.delete() }
        }
    }

    private fun mapFilesToExtractedPages(files: List<File>): List<com.example.core.models.ExtractedPage> =
        files.mapIndexed { idx, file ->
            val dims = FileValidator.readImageDimensions(file)
            com.example.core.models.ExtractedPage(
                pageIndex = idx,
                filePath = file.absolutePath,
                name = file.name,
                width = dims?.first ?: 0,
                height = dims?.second ?: 0
            )
        }

    private fun copyImageUriToWorkspace(
        uri: Uri,
        displayName: String,
        targetDir: File
    ): File? {
        if (!targetDir.exists()) targetDir.mkdirs()
        var safeName = FileValidator.getSafeFilename(displayName).ifEmpty { "image_001" }
        if (!FileValidator.isSupportedImageName(safeName)) {
            val ext = FileValidator.extensionFromMimeType(context.contentResolver.getType(uri))
            if (ext != null) safeName = "$safeName.$ext"
        }
        val destFile = File(targetDir, safeName)
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                java.io.FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return null
        } catch (_: Exception) {
            return null
        }
        if (!destFile.exists() || destFile.length() <= 0L) return null
        if (!FileValidator.isSupportedImageName(destFile.name)) {
            val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(destFile.absolutePath, opts)
            val ext = FileValidator.extensionFromMimeType(opts.outMimeType)
            if (ext != null) {
                val renamed = File(targetDir, "${destFile.name}.$ext")
                if (destFile.renameTo(renamed)) return renamed
            }
        }
        return destFile
    }

    suspend fun inspectFolderContainers(treeUri: Uri): List<ProjectChapterItem> = withContext(Dispatchers.IO) {
        takePersistableReadPermission(treeUri)
        val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext emptyList()
        val containerUris = mutableListOf<Uri>()
        val subDirs = mutableListOf<DocumentFile>()
        for (child in rootDoc.listFiles()) {
            val name = child.name ?: continue
            if (child.isDirectory && !name.startsWith(".")) {
                subDirs.add(child)
            } else if (child.isFile && (FileValidator.isSupportedArchiveName(name) || FileValidator.isSupportedPdfName(name))) {
                containerUris.add(child.uri)
            }
        }
        if (containerUris.isEmpty() && subDirs.isNotEmpty()) {
            for (subDir in subDirs) {
                for (subChild in subDir.listFiles()) {
                    val subName = subChild.name ?: continue
                    if (subChild.isFile && (FileValidator.isSupportedArchiveName(subName) || FileValidator.isSupportedPdfName(subName))) {
                        containerUris.add(subChild.uri)
                    }
                }
            }
        }
        inspectSelectedUris(containerUris)
    }

    fun getTreeDisplayName(treeUri: Uri): String {
        val doc = DocumentFile.fromTreeUri(context, treeUri)
        return doc?.name ?: treeUri.lastPathSegment ?: "Dossier sélectionné"
    }

    private data class DocMeta(val displayName: String, val mimeType: String?, val sizeBytes: Long)

    private fun resolveDocumentMeta(uri: Uri): DocMeta {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "fichier"
        var size = 0L
        val mime = context.contentResolver.getType(uri)
        try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) {
                        cursor.getString(nameIdx)?.let { name = it }
                    }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return DocMeta(name, mime, size)
    }

    private fun peekSourceKindFromUri(uri: Uri): SourceKind? {
        return try {
            val buf = ByteArray(16)
            val read = context.contentResolver.openInputStream(uri)?.use { it.read(buf) } ?: return null
            when (FileValidator.detectArchiveSignature(buf, read)) {
                FileValidator.ArchiveSignature.ZIP -> SourceKind.CBZ
                FileValidator.ArchiveSignature.PDF -> SourceKind.PDF
                else -> if (read > 0 && FileValidator.hasSupportedImageMagicBytes(buf, read)) SourceKind.IMAGE else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readImageBoundsFromUri(uri: Uri): Pair<Int, Int>? {
        return try {
            val dims = context.contentResolver.openInputStream(uri)?.use { stream ->
                val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeStream(stream, null, opts)
                if (opts.outWidth > 0 && opts.outHeight > 0) opts.outWidth to opts.outHeight else null
            } ?: return null

            val orientation = try {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                } ?: ExifInterface.ORIENTATION_NORMAL
            } catch (_: Exception) {
                ExifInterface.ORIENTATION_NORMAL
            }

            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90,
                ExifInterface.ORIENTATION_ROTATE_270,
                ExifInterface.ORIENTATION_TRANSPOSE,
                ExifInterface.ORIENTATION_TRANSVERSE -> dims.second to dims.first
                else -> dims
            }
        } catch (_: Exception) {
            null
        }
    }

    fun resetProgressToReady() {
        _progress.value = ProcessingProgress(isRunning = false, phase = TaskPhase.READY, statusText = "PRÊT")
    }
}
