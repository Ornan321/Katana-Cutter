package com.example.workers

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.core.engine.CbzExtractor
import com.example.core.engine.FileValidator
import com.example.core.engine.ImageExporter
import com.example.core.engine.ImageGrouper
import com.example.core.engine.ImageProcessor
import com.example.core.engine.KatanaCutterEngine
import com.example.core.engine.PdfExtractor
import com.example.core.models.CutMode
import com.example.core.models.CutterSettings
import com.example.core.models.DoublePageSplitMode
import com.example.core.models.NotificationLevel
import com.example.core.models.OutputFormat
import com.example.core.models.ProcessingProgress
import com.example.core.models.ProjectChapterItem
import com.example.core.models.SliceItem
import com.example.core.models.SourceKind
import com.example.core.models.TaskPhase
import com.example.data.repository.KatanaRepository
import com.example.data.services.KatanaLogger
import com.example.data.services.TempManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Orchestrateur de découpage et d'exportation par lot (images, CBZ, PDF),
 * partagé par [KatanaCuttingWorker] et testable directement en JVM/Robolectric.
 */
object KatanaBatchExporter {

    sealed class BatchOutcome {
        data class Success(val totalSlices: Int, val processedImages: Int) : BatchOutcome()
        data class Cancelled(val processedImages: Int, val slicesBeforeCancel: Int) : BatchOutcome()
        data class Failure(val reason: String) : BatchOutcome()
    }

    private data class ExportTargets(
        val chapterSafDir: DocumentFile?,
        val existingSafFiles: MutableMap<String, DocumentFile>?,
        val chapterLocalDir: File?,
        val destDisplay: String,
        val createdNewSafSubdir: Boolean,
        val createdNewLocalSubdir: Boolean
    )

    private data class CbzExportTarget(
        val safDir: DocumentFile?,
        val safExisting: MutableMap<String, DocumentFile>?,
        val localDir: File?,
        val archiveFilename: String,
        val destDisplay: String,
        val createdNewSafSubdir: Boolean,
        val createdNewLocalSubdir: Boolean
    )

    suspend fun runJob(
        context: Context,
        repository: KatanaRepository,
        items: List<ProjectChapterItem>,
        destinationTreeUri: String?,
        destinationLocalDir: String?,
        manualCutsByPageKey: Map<String, List<Int>> = emptyMap(),
        settingsOverride: CutterSettings? = null,
        isCancelled: () -> Boolean = { false },
        onMilestone: suspend (statusLabel: String, progressPercent: Int, totalSlicesNow: Int) -> Unit = { _, _, _ -> }
    ): BatchOutcome {
        val logger = repository.logger
        val tempManager = repository.tempManager

        if (items.isEmpty()) {
            repository.emitNotification(NotificationLevel.ERROR, "Découpage", "Aucun fichier à découper.")
            return BatchOutcome.Failure("Aucun fichier à découper.")
        }

        val settings = settingsOverride ?: repository.settingsFlow.first()
        val effectiveThreads = settings.maxThreads.coerceIn(1, 4)
        val processor = ImageProcessor(settings.copy(maxThreads = effectiveThreads))

        val safRoot: DocumentFile? = destinationTreeUri?.let { uriStr ->
            try {
                ImageExporter.fromTreeUri(context, Uri.parse(uriStr))
            } catch (_: Exception) {
                null
            }
        }
        val localRoot: File? = destinationLocalDir?.let { File(it).apply { mkdirs() } }
        val destinationLabel = safRoot?.name ?: localRoot?.name ?: "Stockage interne"

        if (safRoot == null && localRoot == null) {
            repository.emitNotification(NotificationLevel.ERROR, "Exportation", "Dossier de destination inaccessible.")
            return BatchOutcome.Failure("Dossier de destination inaccessible.")
        }

        if (safRoot != null && (!safRoot.exists() || !safRoot.canWrite())) {
            val msg = "Permission d'écriture refusée sur le dossier '$destinationLabel'."
            repository.emitNotification(NotificationLevel.ERROR, "Exportation", msg)
            repository.updateProgress(ProcessingProgress(isRunning = false, phase = TaskPhase.ERROR, statusText = "ERREUR"))
            return BatchOutcome.Failure(msg)
        }

        val resolvedCutMode = settings.resolvedCutMode()
        val modeLabel = when (resolvedCutMode) {
            CutMode.AUTO -> "Automatique (Statique)"
            CutMode.INTELLIGENT -> "Intelligente (sensibilité: ${settings.sensitivity})"
            CutMode.MANUAL -> "Manuelle (Lignes définies)"
        }
        val groupingLabel = if (settings.enableGrouping) "Regroupement activé" else "Regroupement désactivé"
        val exportModeLabel = when {
            settings.exportAsCbz && settings.cbzInChapterSubfolder -> "CBZ (sous-dossier par chapitre)"
            settings.exportAsCbz -> "CBZ par chapitre"
            settings.exportInGlobalFolder -> "Dossier global continu"
            else -> "Sous-dossiers par chapitre (numérotation globale)"
        }
        val doublePageLabel = if (settings.doublePageSplitMode != DoublePageSplitMode.OFF) {
            " | Doubles pages: ${settings.doublePageSplitMode.id}"
        } else {
            ""
        }

        repository.emitNotification(
            NotificationLevel.INFO,
            "Découpage démarré",
            "Mode $modeLabel | Hauteur: ${settings.maxCutHeight}px | Format: ${settings.outputFormat.label} | $exportModeLabel | ${effectiveThreads}x"
        )
        logger.config(
            "[CONFIG] Mode : $modeLabel | Hauteur max : ${settings.maxCutHeight}px | Qualité : ${settings.imageQuality}% | Format : ${settings.outputFormat.label} | $groupingLabel | Threads : $effectiveThreads | Export : $exportModeLabel$doublePageLabel"
        )
        logger.analysis("[ANALYSE] Extraction et préparation des images...")

        repository.clearAllSlices()
        repository.updateProgress(
            ProcessingProgress(
                isRunning = true,
                phase = TaskPhase.EXTRACTING,
                progressPercent = 2,
                statusText = "EXTRACTION...",
                totalImages = items.size,
                processedImages = 0
            )
        )

        val sessionDirs = mutableListOf<File>()
        val startTimeMs = System.currentTimeMillis()
        var totalGlobalImages = 0
        var processedGlobalImages = 0
        var totalSlicesGenerated = 0
        var lastExtractionError: String? = null

        val usedRootCbzNamesLower: MutableSet<String> = mutableSetOf<String>().apply {
            safRoot?.let { addAll(ImageExporter.collectSafExistingNamesLower(it)) }
            localRoot?.let { addAll(ImageExporter.collectLocalExistingNamesLower(it)) }
        }
        val rootSafExistingMap: MutableMap<String, DocumentFile>? = safRoot?.let {
            ImageExporter.collectSafExistingMap(it)
        }

        // Dossier global partagé lorsque exportInGlobalFolder == true (hors CBZ)
        var sharedGlobalLocalDir: File? = null
        var sharedGlobalSafDir: DocumentFile? = null
        var sharedGlobalSafFiles: MutableMap<String, DocumentFile>? = null
        var sharedGlobalDestDisplay: String? = null

        try {
            val extractedPerItem = mutableMapOf<Int, List<File>>()
            val manualCutsByFilePath = mutableMapOf<String, List<Int>>()

            for (index in items.indices) {
                if (isCancelled()) throw CancellationException("Annulé par l'utilisateur")
                val item = items[index]
                val sessionDir = tempManager.createSessionDir("item_${index}_")
                sessionDirs.add(sessionDir)

                val cachedValidPages = item.pages
                    .sortedBy { it.pageIndex }
                    .filter { File(it.filePath).let { f -> f.exists() && f.length() > 0L } }

                val uri = Uri.parse(item.uriString)
                val rawFiles: List<File> = try {
                    if (item.extractionCompleted && cachedValidPages.isNotEmpty() && cachedValidPages.size == item.pages.size) {
                        logger.analysis("[CACHE] Réutilisation des ${cachedValidPages.size} page(s) déjà extraites pour ${item.displayName}.")
                        cachedValidPages.forEach { page ->
                            val key = "${item.id}:${page.pageIndex}"
                            manualCutsByPageKey[key]?.let { cuts ->
                                manualCutsByFilePath[page.filePath] = cuts
                            }
                        }
                        cachedValidPages.map { File(it.filePath) }
                    } else {
                        when (item.sourceKind) {
                            SourceKind.CBZ -> {
                                logger.analysis("[CBZ] Extraction de ${item.displayName}...")
                                val extracted = CbzExtractor.extractFromUri(context, uri, sessionDir) { msg ->
                                    logger.warning(msg)
                                }
                                extracted.forEachIndexed { pageIdx, file ->
                                    manualCutsByPageKey["${item.id}:$pageIdx"]?.let { cuts ->
                                        manualCutsByFilePath[file.absolutePath] = cuts
                                    }
                                }
                                extracted
                            }
                            SourceKind.PDF -> {
                                val targetPdfDir = item.extractedDirPath?.let { File(it).apply { mkdirs() } } ?: sessionDir
                                logger.analysis("[PDF] Extraction / reprise haute définition de ${item.displayName}...")
                                val extracted = PdfExtractor.extractRangeFromUri(
                                    context = context,
                                    pdfUri = uri,
                                    targetDir = targetPdfDir,
                                    startPageIndex = 0,
                                    maxPagesToScan = Int.MAX_VALUE
                                ) { p, t ->
                                    if (isCancelled()) throw CancellationException("Annulé")
                                    repository.updateProgress(
                                        ProcessingProgress(
                                            isRunning = true,
                                            phase = TaskPhase.EXTRACTING,
                                            progressPercent = ((p.toFloat() / t.coerceAtLeast(1)) * 15f).roundToInt(),
                                            statusText = "EXTRACTION PDF ($p/$t)",
                                            totalImages = t,
                                            processedImages = p
                                        )
                                    )
                                }
                                extracted.forEachIndexed { pageIdx, file ->
                                    manualCutsByPageKey["${item.id}:$pageIdx"]?.let { cuts ->
                                        manualCutsByFilePath[file.absolutePath] = cuts
                                    }
                                }
                                extracted
                            }
                            SourceKind.IMAGE -> {
                                val copied = if (cachedValidPages.isNotEmpty()) {
                                    File(cachedValidPages.first().filePath)
                                } else {
                                    copyImageUriToSession(context, uri, item.displayName, index, sessionDir)
                                }
                                if (copied != null && FileValidator.isValidImageFile(copied)) {
                                    manualCutsByPageKey["${item.id}:0"]?.let { cuts ->
                                        manualCutsByFilePath[copied.absolutePath] = cuts
                                    }
                                    listOf(copied)
                                } else {
                                    emptyList()
                                }
                            }
                        }
                    }
                } catch (ie: InterruptedException) {
                    throw ie
                } catch (ce: CancellationException) {
                    throw ce
                } catch (itemErr: Throwable) {
                    val errMsg = itemErr.message ?: itemErr.javaClass.simpleName
                    lastExtractionError = errMsg
                    logger.error("[ERREUR] Extraction de ${item.displayName} : $errMsg")
                    emptyList()
                }

                val files = if (resolvedCutMode != CutMode.MANUAL &&
                    rawFiles.isNotEmpty() &&
                    settings.doublePageSplitMode != DoublePageSplitMode.OFF
                ) {
                    val splitDir = File(sessionDir, "_split_pages")
                    val (expanded, splitCount) = KatanaCutterEngine.expandDoublePageFiles(
                        files = rawFiles,
                        mode = settings.doublePageSplitMode,
                        outputDir = splitDir,
                        isCancelled = isCancelled
                    )
                    if (splitCount > 0) {
                        logger.analysis("[DOUBLE-PAGE] ${item.displayName} : $splitCount planche(s) double(s) séparée(s) (${settings.doublePageSplitMode.id})")
                    }
                    expanded
                } else {
                    rawFiles
                }

                extractedPerItem[index] = files
                totalGlobalImages += files.size
            }

            if (totalGlobalImages == 0) {
                val errorDetails = lastExtractionError ?: "Aucune image exploitable n'a été trouvée."
                repository.emitNotification(NotificationLevel.ERROR, "Découpage", errorDetails)
                repository.updateProgress(ProcessingProgress(isRunning = false, phase = TaskPhase.ERROR, statusText = "ERREUR"))
                return BatchOutcome.Failure(errorDetails)
            }

            logger.info("[INFO] Analyse terminée : $totalGlobalImages image(s) prête(s) (${effectiveThreads} thread(s)).")

            val allStandaloneImages = items.size > 1 && items.all { it.sourceKind == SourceKind.IMAGE }
            if (allStandaloneImages && settings.enableGrouping && resolvedCutMode != CutMode.MANUAL && !settings.exportAsCbz) {
                val allImages = items.indices.flatMap { extractedPerItem[it].orEmpty() }
                val baseFolderName = FileValidator.getSafeFolderName(
                    items.first().displayName.substringBeforeLast('.')
                ).ifEmpty { "katana_images" } + "_groupe"

                val previewCacheDir = tempManager.createChapterPreviewDir(0)
                val chapterStartMs = System.currentTimeMillis()

                val targets = ExportTargets(
                    chapterSafDir = safRoot?.let { ImageExporter.prepareUniqueSafSubdir(it, baseFolderName) },
                    existingSafFiles = safRoot?.let { mutableMapOf() },
                    chapterLocalDir = localRoot?.let { ImageExporter.prepareUniqueLocalSubdir(it, baseFolderName) },
                    destDisplay = "$destinationLabel/$baseFolderName",
                    createdNewSafSubdir = safRoot != null,
                    createdNewLocalSubdir = localRoot != null
                ).let { rawTarget ->
                    val actualName = rawTarget.chapterSafDir?.name ?: rawTarget.chapterLocalDir?.name ?: baseFolderName
                    rawTarget.copy(destDisplay = "$destinationLabel/$actualName")
                }

                val preExistingLocalNames = snapshotLocalNames(targets.chapterLocalDir)
                val preExistingSafKeys = snapshotSafKeys(targets.existingSafFiles)

                val chapterSlices = try {
                    val slices = processImageBatch(
                        context = context,
                        itemLabel = "IMG GROUPE",
                        images = allImages,
                        enableGrouping = true,
                        manualCutsByFilePath = manualCutsByFilePath,
                        settings = settings,
                        processor = processor,
                        previewCacheDir = previewCacheDir,
                        startSliceIndex = 1,
                        chapterLocalDir = targets.chapterLocalDir,
                        chapterSafDir = targets.chapterSafDir,
                        existingSafFiles = targets.existingSafFiles,
                        cbzWriter = null,
                        repository = repository,
                        logger = logger,
                        startTimeMs = startTimeMs,
                        totalGlobalImages = totalGlobalImages,
                        initialProcessedGlobal = 0,
                        initialTotalSlices = 0,
                        isCancelled = isCancelled,
                        onMilestone = { pct, slicesNow -> onMilestone("Découpe IMG ($pct%)", pct, slicesNow) }
                    )
                    if (isCancelled()) throw CancellationException("Annulé par l'utilisateur")
                    slices
                } catch (err: Throwable) {
                    cleanupAbortedChapterFolderOutputs(
                        targets = targets,
                        preExistingLocalNames = preExistingLocalNames,
                        preExistingSafKeys = preExistingSafKeys
                    )
                    throw err
                }
                totalSlicesGenerated = chapterSlices.size
                processedGlobalImages = totalGlobalImages
                repository.setChapterSlices(0, chapterSlices)
                logger.process("[TRAITEMENT] IMG GROUPE TERMINÉ ! (${chapterSlices.size} tranches générées)")

                val chapExecSec = ((System.currentTimeMillis() - chapterStartMs) / 10.0).roundToInt() / 100.0
                repository.addHistoryEntry(
                    projectName = baseFolderName,
                    sourceSummary = "Images (${allImages.size} pages)",
                    destinationDisplay = targets.destDisplay,
                    pagesProcessed = allImages.size,
                    slicesCreated = chapterSlices.size,
                    status = if (chapterSlices.isNotEmpty()) "Succès" else "Échec",
                    executionTimeSeconds = chapExecSec
                )
            } else {
                for (index in items.indices) {
                    if (isCancelled()) throw CancellationException("Annulé par l'utilisateur")
                    val item = items[index]
                    val images = extractedPerItem[index].orEmpty()
                    if (images.isEmpty()) continue

                    val itemLabel = when (item.sourceKind) {
                        SourceKind.CBZ -> String.format(Locale.US, "CBZ %02d", index + 1)
                        SourceKind.PDF -> String.format(Locale.US, "PDF %02d", index + 1)
                        SourceKind.IMAGE -> String.format(Locale.US, "IMG %02d", index + 1)
                    }

                    val baseFolderName = FileValidator.getSafeFolderName(
                        item.displayName.substringBeforeLast('.')
                    ).ifEmpty { "katana_output_${index + 1}" }

                    val previewCacheDir = tempManager.createChapterPreviewDir(index)
                    val chapterStartMs = System.currentTimeMillis()

                    val effectiveGrouping = settings.enableGrouping && resolvedCutMode != CutMode.MANUAL
                    val chapterStartSliceIndex = if (settings.exportAsCbz) 1 else (totalSlicesGenerated + 1)

                    val (chapterSlices, destDisplay) = if (!settings.exportAsCbz) {
                        val targets = if (settings.exportInGlobalFolder) {
                            if (sharedGlobalLocalDir == null && sharedGlobalSafDir == null) {
                                val globalBase = if (items.size == 1) baseFolderName else "${baseFolderName}_projet"
                                sharedGlobalSafDir = safRoot?.let { ImageExporter.prepareUniqueSafSubdir(it, globalBase) }
                                sharedGlobalLocalDir = localRoot?.let { ImageExporter.prepareUniqueLocalSubdir(it, globalBase) }
                                sharedGlobalSafFiles = sharedGlobalSafDir?.let { mutableMapOf() }
                                val actualGlobalName = sharedGlobalSafDir?.name ?: sharedGlobalLocalDir?.name ?: globalBase
                                sharedGlobalDestDisplay = "$destinationLabel/$actualGlobalName"
                            }
                            ExportTargets(
                                chapterSafDir = sharedGlobalSafDir,
                                existingSafFiles = sharedGlobalSafFiles,
                                chapterLocalDir = sharedGlobalLocalDir,
                                destDisplay = sharedGlobalDestDisplay ?: destinationLabel,
                                createdNewSafSubdir = false,
                                createdNewLocalSubdir = false
                            )
                        } else {
                            val subSaf = safRoot?.let { ImageExporter.prepareUniqueSafSubdir(it, baseFolderName) }
                            val subLocal = localRoot?.let { ImageExporter.prepareUniqueLocalSubdir(it, baseFolderName) }
                            val actualFolderName = subSaf?.name ?: subLocal?.name ?: baseFolderName
                            if (actualFolderName != baseFolderName) {
                                logger.info("[EXPORT] Nouveau dossier numéroté créé : '$actualFolderName'")
                            }
                            ExportTargets(
                                chapterSafDir = subSaf,
                                existingSafFiles = subSaf?.let { mutableMapOf() },
                                chapterLocalDir = subLocal,
                                destDisplay = "$destinationLabel/$actualFolderName",
                                createdNewSafSubdir = subSaf != null,
                                createdNewLocalSubdir = subLocal != null
                            )
                        }

                        val preExistingLocalNames = snapshotLocalNames(targets.chapterLocalDir)
                        val preExistingSafKeys = snapshotSafKeys(targets.existingSafFiles)

                        val slices = try {
                            val generatedSlices = processImageBatch(
                                context = context,
                                itemLabel = itemLabel,
                                images = images,
                                enableGrouping = effectiveGrouping,
                                manualCutsByFilePath = manualCutsByFilePath,
                                settings = settings,
                                processor = processor,
                                previewCacheDir = previewCacheDir,
                                startSliceIndex = chapterStartSliceIndex,
                                chapterLocalDir = targets.chapterLocalDir,
                                chapterSafDir = targets.chapterSafDir,
                                existingSafFiles = targets.existingSafFiles,
                                cbzWriter = null,
                                repository = repository,
                                logger = logger,
                                startTimeMs = startTimeMs,
                                totalGlobalImages = totalGlobalImages,
                                initialProcessedGlobal = processedGlobalImages,
                                initialTotalSlices = totalSlicesGenerated,
                                isCancelled = isCancelled,
                                onMilestone = { pct, slicesNow -> onMilestone("Découpe $itemLabel ($pct%)", pct, slicesNow) }
                            )
                            if (isCancelled()) throw CancellationException("Annulé par l'utilisateur")
                            generatedSlices
                        } catch (err: Throwable) {
                            cleanupAbortedChapterFolderOutputs(
                                targets = targets,
                                preExistingLocalNames = preExistingLocalNames,
                                preExistingSafKeys = preExistingSafKeys
                            )
                            throw err
                        }
                        slices to targets.destDisplay
                    } else {
                        val cbzSessionDir = tempManager.createSessionDir("cbz_${index}_")
                        sessionDirs.add(cbzSessionDir)
                        val cbzTarget = if (settings.cbzInChapterSubfolder) {
                            val subSaf = safRoot?.let { ImageExporter.prepareUniqueSafSubdir(it, baseFolderName) }
                            val subLocal = localRoot?.let { ImageExporter.prepareUniqueLocalSubdir(it, baseFolderName) }
                            val actualFolderName = subSaf?.name ?: subLocal?.name ?: baseFolderName
                            val cbzName = "$actualFolderName.cbz"
                            CbzExportTarget(
                                safDir = subSaf,
                                safExisting = subSaf?.let { mutableMapOf() },
                                localDir = subLocal,
                                archiveFilename = cbzName,
                                destDisplay = "$destinationLabel/$actualFolderName/$cbzName",
                                createdNewSafSubdir = subSaf != null,
                                createdNewLocalSubdir = subLocal != null
                            )
                        } else {
                            val cbzName = ImageExporter.resolveUniqueCbzFilename(usedRootCbzNamesLower, baseFolderName)
                            CbzExportTarget(
                                safDir = safRoot,
                                safExisting = rootSafExistingMap,
                                localDir = localRoot,
                                archiveFilename = cbzName,
                                destDisplay = "$destinationLabel/$cbzName",
                                createdNewSafSubdir = false,
                                createdNewLocalSubdir = false
                            )
                        }
                        val tempCbzFile = File(cbzSessionDir, cbzTarget.archiveFilename)
                        val cbzWriter = ImageExporter.CbzArchiveWriter(
                            context = context,
                            archiveFilename = cbzTarget.archiveFilename,
                            tempCbzFile = tempCbzFile,
                            targetLocalDir = cbzTarget.localDir,
                            targetSafDir = cbzTarget.safDir,
                            existingSafFiles = cbzTarget.safExisting
                        )

                        try {
                            val rawSlices = processImageBatch(
                                context = context,
                                itemLabel = itemLabel,
                                images = images,
                                enableGrouping = effectiveGrouping,
                                manualCutsByFilePath = manualCutsByFilePath,
                                settings = settings,
                                processor = processor,
                                previewCacheDir = previewCacheDir,
                                startSliceIndex = 1,
                                chapterLocalDir = null,
                                chapterSafDir = null,
                                existingSafFiles = null,
                                cbzWriter = cbzWriter,
                                repository = repository,
                                logger = logger,
                                startTimeMs = startTimeMs,
                                totalGlobalImages = totalGlobalImages,
                                initialProcessedGlobal = processedGlobalImages,
                                initialTotalSlices = totalSlicesGenerated,
                                isCancelled = isCancelled,
                                onMilestone = { pct, slicesNow -> onMilestone("Découpe $itemLabel ($pct%)", pct, slicesNow) }
                            )
                            if (isCancelled()) throw CancellationException("Annulé par l'utilisateur")
                            if (rawSlices.isNotEmpty()) {
                                repository.updateProgress(
                                    ProcessingProgress(
                                        isRunning = true,
                                        phase = TaskPhase.EXPORTING,
                                        progressPercent = (((processedGlobalImages + images.size).toFloat() / totalGlobalImages.toFloat()) * 100f)
                                            .roundToInt().coerceIn(0, 99),
                                        statusText = "CRÉATION CBZ $itemLabel",
                                        totalImages = totalGlobalImages,
                                        processedImages = processedGlobalImages + images.size,
                                        slicesGenerated = totalSlicesGenerated + rawSlices.size
                                    )
                                )
                                val exportedCbzUri = cbzWriter.finishAndExport()
                                logger.process("[CBZ] Archive '${cbzTarget.archiveFilename}' vérifiée et exportée (${rawSlices.size} tranches).")
                                rawSlices.map { it.copy(exportedUriString = exportedCbzUri) } to cbzTarget.destDisplay
                            } else {
                                rawSlices to cbzTarget.destDisplay
                            }
                        } catch (err: Throwable) {
                            cleanupEmptyTargetIfCreated(
                                cbzTarget.localDir,
                                cbzTarget.safDir,
                                cbzTarget.createdNewLocalSubdir,
                                cbzTarget.createdNewSafSubdir
                            )
                            throw err
                        } finally {
                            cbzWriter.close()
                            if (tempCbzFile.exists()) tempCbzFile.delete()
                        }
                    }

                    if (isCancelled()) throw CancellationException("Annulé par l'utilisateur")

                    processedGlobalImages += images.size
                    totalSlicesGenerated += chapterSlices.size

                    repository.setChapterSlices(index, chapterSlices)
                    logger.process("[TRAITEMENT] $itemLabel TERMINÉ ! (${chapterSlices.size} tranches -> '$destDisplay')")

                    val chapExecSec = ((System.currentTimeMillis() - chapterStartMs) / 10.0).roundToInt() / 100.0
                    repository.addHistoryEntry(
                        projectName = item.displayName,
                        sourceSummary = "${item.sourceKind.name} (${images.size} pages)",
                        destinationDisplay = destDisplay,
                        pagesProcessed = images.size,
                        slicesCreated = chapterSlices.size,
                        status = if (chapterSlices.isNotEmpty()) "Succès" else "Échec",
                        executionTimeSeconds = chapExecSec
                    )
                }
            }

            if (isCancelled()) throw CancellationException("Annulé par l'utilisateur")

            if (totalSlicesGenerated == 0) {
                val msg = "Aucune tranche n'a pu être générée."
                repository.emitNotification(NotificationLevel.ERROR, "Découpage", msg)
                repository.updateProgress(
                    ProcessingProgress(
                        isRunning = false,
                        phase = TaskPhase.ERROR,
                        progressPercent = 0,
                        statusText = "ERREUR",
                        totalImages = totalGlobalImages,
                        processedImages = processedGlobalImages
                    )
                )
                return BatchOutcome.Failure(msg)
            }

            val totalTimeSec = ((System.currentTimeMillis() - startTimeMs) / 10.0).roundToInt() / 100.0
            repository.updateProgress(
                ProcessingProgress(
                    isRunning = false,
                    phase = TaskPhase.COMPLETED,
                    progressPercent = 100,
                    statusText = "TRAITEMENT TERMINÉ !",
                    totalImages = totalGlobalImages,
                    processedImages = processedGlobalImages,
                    slicesGenerated = totalSlicesGenerated,
                    speedImagesPerSec = 0.0
                )
            )
            repository.emitNotification(
                NotificationLevel.SUCCESS,
                "Découpage terminé",
                "$totalSlicesGenerated tranches créées en ${totalTimeSec}s dans '$destinationLabel'."
            )

            return BatchOutcome.Success(totalSlicesGenerated, processedGlobalImages)
        } catch (_: CancellationException) {
            cleanupEmptyTargetIfCreated(
                sharedGlobalLocalDir,
                sharedGlobalSafDir,
                sharedGlobalLocalDir != null,
                sharedGlobalSafDir != null
            )
            handleCancelled(repository, logger, totalGlobalImages, processedGlobalImages, totalSlicesGenerated)
            return BatchOutcome.Cancelled(processedGlobalImages, totalSlicesGenerated)
        } catch (_: InterruptedException) {
            cleanupEmptyTargetIfCreated(
                sharedGlobalLocalDir,
                sharedGlobalSafDir,
                sharedGlobalLocalDir != null,
                sharedGlobalSafDir != null
            )
            handleCancelled(repository, logger, totalGlobalImages, processedGlobalImages, totalSlicesGenerated)
            return BatchOutcome.Cancelled(processedGlobalImages, totalSlicesGenerated)
        } catch (err: Throwable) {
            cleanupEmptyTargetIfCreated(
                sharedGlobalLocalDir,
                sharedGlobalSafDir,
                sharedGlobalLocalDir != null,
                sharedGlobalSafDir != null
            )
            val errMsg = when (err) {
                is OutOfMemoryError -> "Mémoire insuffisante pendant le découpage d'une image très grande."
                else -> err.message ?: "Erreur inattendue (${err.javaClass.simpleName})"
            }
            logger.error("Erreur globale de traitement : $errMsg")
            repository.updateProgress(
                ProcessingProgress(
                    isRunning = false,
                    phase = TaskPhase.ERROR,
                    progressPercent = 0,
                    statusText = "ERREUR",
                    totalImages = totalGlobalImages,
                    processedImages = processedGlobalImages,
                    slicesGenerated = totalSlicesGenerated
                )
            )
            repository.emitNotification(NotificationLevel.ERROR, "Échec traitement", errMsg)
            return BatchOutcome.Failure(errMsg)
        } finally {
            if (settings.autoCleanTemp) {
                sessionDirs.forEach { tempManager.cleanupDir(it) }
            }
        }
    }

    private suspend fun processImageBatch(
        context: Context,
        itemLabel: String,
        images: List<File>,
        enableGrouping: Boolean,
        manualCutsByFilePath: Map<String, List<Int>>,
        settings: CutterSettings,
        processor: ImageProcessor,
        previewCacheDir: File,
        startSliceIndex: Int,
        chapterLocalDir: File?,
        chapterSafDir: DocumentFile?,
        existingSafFiles: MutableMap<String, DocumentFile>?,
        cbzWriter: ImageExporter.CbzArchiveWriter?,
        repository: KatanaRepository,
        logger: KatanaLogger,
        startTimeMs: Long,
        totalGlobalImages: Int,
        initialProcessedGlobal: Int,
        initialTotalSlices: Int,
        isCancelled: () -> Boolean,
        onMilestone: suspend (pct: Int, totalSlicesNow: Int) -> Unit
    ): List<SliceItem> {
        val chapterSlices = mutableListOf<SliceItem>()
        var processedGlobal = initialProcessedGlobal
        var totalSlicesNow = initialTotalSlices
        var nextIndex = startSliceIndex
        val preserveTransparency = settings.outputFormat != OutputFormat.JPG

        if (images.size > 1 && enableGrouping) {
            val groups = ImageGrouper.partitionIntoStitchedGroups(images)
            logger.process("[ASSEMBLAGE] $itemLabel : ${images.size} pages réparties en ${groups.size} groupe(s) continu(s)")

            for ((gIdx, groupFiles) in groups.withIndex()) {
                if (isCancelled()) throw CancellationException("Annulé par l'utilisateur")

                if (groupFiles.size == 1) {
                    val singleFile = groupFiles[0]
                    val generated = processor.processSingleImageFile(
                        context = context,
                        imageFile = singleFile,
                        previewCacheDir = previewCacheDir,
                        startIndex = nextIndex,
                        targetLocalDir = chapterLocalDir,
                        targetSafDir = chapterSafDir,
                        existingSafFiles = existingSafFiles,
                        cbzWriter = cbzWriter,
                        explicitManualCuts = manualCutsByFilePath[singleFile.absolutePath],
                        isCancelled = isCancelled
                    )
                    chapterSlices.addAll(generated)
                    nextIndex += generated.size
                    totalSlicesNow += generated.size
                } else {
                    val groupHandledStitched = try {
                        val canvasBitmap = ImageGrouper.stitchGroup(
                            files = groupFiles,
                            preserveTransparency = preserveTransparency,
                            isCancelled = isCancelled
                        ) { pageIdx, totalInGroup ->
                            if (isCancelled()) throw CancellationException("Annulé par l'utilisateur")
                            val currentGlobal = processedGlobal + pageIdx
                            val pct = ((currentGlobal.toFloat() / totalGlobalImages.toFloat()) * 100f).roundToInt().coerceIn(0, 99)
                            val elapsedSec = ((System.currentTimeMillis() - startTimeMs) / 1000.0).coerceAtLeast(0.1)
                            val speed = ((currentGlobal / elapsedSec) * 10.0).roundToInt() / 10.0

                            repository.updateProgress(
                                ProcessingProgress(
                                    isRunning = true,
                                    phase = TaskPhase.STITCHING,
                                    progressPercent = pct,
                                    statusText = "ASSEMBLAGE $itemLabel ($pageIdx/$totalInGroup)",
                                    totalImages = totalGlobalImages,
                                    processedImages = currentGlobal,
                                    slicesGenerated = totalSlicesNow,
                                    speedImagesPerSec = speed
                                )
                            )
                        }

                        if (canvasBitmap != null) {
                            try {
                                val generated = processor.processSingleBitmapParallel(
                                    context = context,
                                    sourceBitmap = canvasBitmap,
                                    previewCacheDir = previewCacheDir,
                                    startIndex = nextIndex,
                                    targetLocalDir = chapterLocalDir,
                                    targetSafDir = chapterSafDir,
                                    existingSafFiles = existingSafFiles,
                                    cbzWriter = cbzWriter,
                                    isCancelled = isCancelled
                                )
                                chapterSlices.addAll(generated)
                                nextIndex += generated.size
                                totalSlicesNow += generated.size
                            } finally {
                                if (!canvasBitmap.isRecycled) canvasBitmap.recycle()
                            }
                            true
                        } else {
                            false
                        }
                    } catch (groupErr: Throwable) {
                        if (groupErr is CancellationException || groupErr is InterruptedException) throw groupErr
                        // Si l'erreur vient de l'écriture SAF/disque (et non du décodage/RAM assemblage), ne pas la masquer
                        if (isExportWriteError(groupErr)) throw groupErr
                        System.gc()
                        logger.warning("[ATTENTION] Assemblage limité sur le groupe ${gIdx + 1} de $itemLabel (${groupErr.message}) : repli en découpe page par page.")
                        false
                    }

                    if (!groupHandledStitched) {
                        for (singleFile in groupFiles) {
                            if (isCancelled()) throw CancellationException("Annulé par l'utilisateur")
                            val generated = processor.processSingleImageFile(
                                context = context,
                                imageFile = singleFile,
                                previewCacheDir = previewCacheDir,
                                startIndex = nextIndex,
                                targetLocalDir = chapterLocalDir,
                                targetSafDir = chapterSafDir,
                                existingSafFiles = existingSafFiles,
                                cbzWriter = cbzWriter,
                                explicitManualCuts = manualCutsByFilePath[singleFile.absolutePath],
                                isCancelled = isCancelled
                            )
                            chapterSlices.addAll(generated)
                            nextIndex += generated.size
                            totalSlicesNow += generated.size
                        }
                    }
                }

                processedGlobal += groupFiles.size
                val pct = ((processedGlobal.toFloat() / totalGlobalImages.toFloat()) * 100f).roundToInt().coerceIn(0, 99)
                val elapsedSec = ((System.currentTimeMillis() - startTimeMs) / 1000.0).coerceAtLeast(0.1)
                val speed = ((processedGlobal / elapsedSec) * 10.0).roundToInt() / 10.0

                logger.process("[DÉCOUPE] $itemLabel Groupe ${gIdx + 1}/${groups.size} découpé (${chapterSlices.size} tranches cumulées) - $pct%")
                repository.updateProgress(
                    ProcessingProgress(
                        isRunning = true,
                        phase = TaskPhase.CUTTING,
                        progressPercent = pct,
                        statusText = "DÉCOUPE $itemLabel",
                        totalImages = totalGlobalImages,
                        processedImages = processedGlobal,
                        slicesGenerated = totalSlicesNow,
                        speedImagesPerSec = speed
                    )
                )
                onMilestone(pct, totalSlicesNow)
            }
        } else {
            if (images.size > 1) {
                logger.process("[DÉCOUPE PARALLÈLE] $itemLabel : ${images.size} image(s) traitée(s) séparément")
            }
            var pageErrors = 0
            var firstError: Throwable? = null
            val generated = processor.processImageFilesParallel(
                context = context,
                imageFiles = images,
                previewCacheDir = previewCacheDir,
                startIndex = nextIndex,
                targetLocalDir = chapterLocalDir,
                targetSafDir = chapterSafDir,
                existingSafFiles = existingSafFiles,
                cbzWriter = cbzWriter,
                manualCutsByFilePath = manualCutsByFilePath,
                isCancelled = isCancelled,
                onPageError = { file, err ->
                    pageErrors++
                    if (firstError == null) firstError = err
                    logger.error("Échec sur ${file.name} : ${err.message}")
                },
                onPageExported = { pageIdx, slicesInChapter ->
                    val currentGlobal = initialProcessedGlobal + pageIdx + 1
                    val currentTotalSlices = initialTotalSlices + slicesInChapter
                    val pct = ((currentGlobal.toFloat() / totalGlobalImages.toFloat()) * 100f).roundToInt().coerceIn(0, 99)
                    val elapsedSec = ((System.currentTimeMillis() - startTimeMs) / 1000.0).coerceAtLeast(0.1)
                    val speed = ((currentGlobal / elapsedSec) * 10.0).roundToInt() / 10.0

                    repository.updateProgress(
                        ProcessingProgress(
                            isRunning = true,
                            phase = TaskPhase.CUTTING,
                            progressPercent = pct,
                            statusText = "DÉCOUPE $itemLabel",
                            totalImages = totalGlobalImages,
                            processedImages = currentGlobal,
                            slicesGenerated = currentTotalSlices,
                            speedImagesPerSec = speed
                        )
                    )
                    if (pageIdx == images.lastIndex || (pageIdx + 1) % 3 == 0) {
                        onMilestone(pct, currentTotalSlices)
                    }
                }
            )
            val capturedError = firstError
            if (pageErrors > 0 && capturedError != null) {
                throw capturedError
            }
            chapterSlices.addAll(generated)
        }
        return chapterSlices
    }

    private fun isExportWriteError(err: Throwable): Boolean {
        val msg = err.message.orEmpty()
        return err is java.io.IOException ||
            msg.contains("SAF", ignoreCase = true) ||
            msg.contains("Permission d'écriture", ignoreCase = true) ||
            msg.contains("Signature", ignoreCase = true)
    }

    private fun snapshotLocalNames(dir: File?): Set<String> =
        dir?.listFiles()?.map { it.name }?.toSet().orEmpty()

    private fun snapshotSafKeys(safMap: MutableMap<String, DocumentFile>?): Set<String> =
        safMap?.keys?.toSet().orEmpty()

    private fun cleanupAbortedChapterFolderOutputs(
        targets: ExportTargets,
        preExistingLocalNames: Set<String>,
        preExistingSafKeys: Set<String>
    ) {
        targets.chapterLocalDir?.listFiles()?.forEach { file ->
            if (file.isFile && file.name !in preExistingLocalNames) {
                runCatching { file.delete() }
            }
        }
        val safMap = targets.existingSafFiles
        if (safMap != null) {
            val newKeys = safMap.keys.filter { it !in preExistingSafKeys }
            for (key in newKeys) {
                safMap.remove(key)?.let { doc -> runCatching { doc.delete() } }
            }
        }
        cleanupEmptyTargetIfCreated(
            targets.chapterLocalDir,
            targets.chapterSafDir,
            targets.createdNewLocalSubdir,
            targets.createdNewSafSubdir
        )
    }

    private fun cleanupEmptyTargetIfCreated(
        localDir: File?,
        safDir: DocumentFile?,
        createdLocal: Boolean,
        createdSaf: Boolean
    ) {
        if (createdLocal && localDir != null && localDir.exists()) {
            val files = localDir.listFiles()
            if (files == null || files.isEmpty()) {
                localDir.delete()
            }
        }
        if (createdSaf && safDir != null && safDir.exists()) {
            val children = runCatching { safDir.listFiles() }.getOrNull()
            if (children == null || children.isEmpty()) {
                runCatching { safDir.delete() }
            }
        }
    }

    private fun copyImageUriToSession(
        context: Context,
        uri: Uri,
        displayName: String,
        index: Int,
        sessionDir: File
    ): File? {
        var safeName = FileValidator.getSafeFilename(displayName)
        if (safeName.isEmpty()) {
            safeName = String.format(Locale.US, "image_%04d", index + 1)
        }
        if (!FileValidator.isSupportedImageName(safeName)) {
            val mimeExt = FileValidator.extensionFromMimeType(context.contentResolver.getType(uri))
            if (mimeExt != null) {
                safeName = "$safeName.$mimeExt"
            }
        }
        val destFile = File(sessionDir, safeName)
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(destFile).use { output ->
                input.copyTo(output)
            }
        } ?: throw IllegalStateException("Impossible d'ouvrir l'image '$displayName'.")

        if (!destFile.exists() || destFile.length() <= 0L) return null

        if (!FileValidator.isSupportedImageName(destFile.name)) {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(destFile.absolutePath, opts)
            val detectedExt = FileValidator.extensionFromMimeType(opts.outMimeType)
            if (detectedExt != null) {
                val renamed = File(sessionDir, "${destFile.name}.$detectedExt")
                if (destFile.renameTo(renamed)) {
                    return renamed
                }
            }
        }
        return destFile
    }

    private fun handleCancelled(
        repository: KatanaRepository,
        logger: KatanaLogger,
        totalGlobalImages: Int,
        processedGlobalImages: Int,
        totalSlicesGenerated: Int
    ) {
        logger.warning("[ANNULÉ] Traitement interrompu par l'utilisateur.")
        repository.updateProgress(
            ProcessingProgress(
                isRunning = false,
                phase = TaskPhase.CANCELLED,
                progressPercent = 0,
                statusText = "ANNULÉ",
                totalImages = totalGlobalImages,
                processedImages = processedGlobalImages,
                slicesGenerated = totalSlicesGenerated
            )
        )
        repository.emitNotification(
            NotificationLevel.WARNING,
            "Traitement annulé",
            "La découpe a été interrompue."
        )
    }
}
