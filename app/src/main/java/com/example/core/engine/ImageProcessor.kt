package com.example.core.engine

import android.content.Context
import android.graphics.Bitmap
import androidx.documentfile.provider.DocumentFile
import com.example.core.models.CutMode
import com.example.core.models.CutterSettings
import com.example.core.models.SliceItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File

/**
 * Orchestrateur principal du traitement d'image, de découpe (automatique, intelligente ou manuelle)
 * et d'exportation vers sous-dossiers ou archives CBZ.
 */
class ImageProcessor(private val settings: CutterSettings) {

    private fun resolveCuts(
        workingBitmap: Bitmap,
        explicitManualCuts: List<Int>?
    ): List<Int> {
        if (explicitManualCuts != null) {
            return KatanaCutterEngine.normalizeManualCuts(workingBitmap.height, explicitManualCuts)
        }
        val maxH = settings.maxCutHeight.coerceAtLeast(100)
        return when (settings.resolvedCutMode()) {
            CutMode.AUTO -> KatanaCutterEngine.calculateStandardCuts(workingBitmap.height, maxH)
            CutMode.INTELLIGENT -> KatanaCutterEngine.detectSmartCuts(workingBitmap, maxH, settings.sensitivity)
            CutMode.MANUAL -> listOf(workingBitmap.height)
        }
    }

    fun processSingleBitmap(
        context: Context,
        sourceBitmap: Bitmap,
        previewCacheDir: File,
        startIndex: Int = 1,
        targetLocalDir: File? = null,
        targetSafDir: DocumentFile? = null,
        existingSafFiles: MutableMap<String, DocumentFile>? = null,
        cbzWriter: ImageExporter.CbzArchiveWriter? = null,
        explicitManualCuts: List<Int>? = null,
        isCancelled: () -> Boolean = { false }
    ): List<SliceItem> {
        if (isCancelled()) throw CancellationException("Découpage annulé")

        val shouldCrop = settings.marginCrop && explicitManualCuts == null && settings.resolvedCutMode() != CutMode.MANUAL
        val workingBitmap = if (shouldCrop) {
            KatanaCutterEngine.cropUniformMargins(sourceBitmap)
        } else {
            sourceBitmap
        }

        try {
            val cuts = resolveCuts(workingBitmap, explicitManualCuts)

            val exported = mutableListOf<SliceItem>()
            var nextIndex = startIndex

            KatanaCutterEngine.sliceBitmapStreaming(
                bitmap = workingBitmap,
                cutCoordinates = cuts,
                isCancelled = isCancelled
            ) { _, sliceBitmap ->
                if (isCancelled()) throw CancellationException("Découpage annulé")
                val saved = ImageExporter.saveSlice(
                    context = context,
                    bitmap = sliceBitmap,
                    index = nextIndex,
                    format = settings.outputFormat,
                    quality = settings.imageQuality,
                    numberingStyle = settings.numberingStyle,
                    previewCacheDir = previewCacheDir,
                    targetLocalDir = targetLocalDir,
                    targetSafDir = targetSafDir,
                    existingSafFiles = existingSafFiles,
                    cbzWriter = cbzWriter
                )
                exported.add(saved)
                nextIndex++
            }
            return exported
        } finally {
            if (workingBitmap !== sourceBitmap && !workingBitmap.isRecycled) {
                workingBitmap.recycle()
            }
        }
    }

    /**
     * Découpe un grand Bitmap en tranches et parallélise l'encodage (JPG/PNG/WEBP)
     * sur au plus [threads] coroutines tout en garantissant l'ordre exact d'exportation.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun processSingleBitmapParallel(
        context: Context,
        sourceBitmap: Bitmap,
        previewCacheDir: File,
        startIndex: Int = 1,
        targetLocalDir: File? = null,
        targetSafDir: DocumentFile? = null,
        existingSafFiles: MutableMap<String, DocumentFile>? = null,
        cbzWriter: ImageExporter.CbzArchiveWriter? = null,
        explicitManualCuts: List<Int>? = null,
        isCancelled: () -> Boolean = { false }
    ): List<SliceItem> {
        if (isCancelled()) throw CancellationException("Découpage annulé")
        val threads = settings.maxThreads.coerceIn(1, 4)

        val shouldCrop = settings.marginCrop && explicitManualCuts == null && settings.resolvedCutMode() != CutMode.MANUAL
        val workingBitmap = if (shouldCrop) {
            KatanaCutterEngine.cropUniformMargins(sourceBitmap)
        } else {
            sourceBitmap
        }

        try {
            val cuts = resolveCuts(workingBitmap, explicitManualCuts)

            val ranges = KatanaCutterEngine.computeSliceRanges(workingBitmap.height, cuts)
            if (ranges.isEmpty()) return emptyList()

            if (threads <= 1 || ranges.size <= 1) {
                val exported = mutableListOf<SliceItem>()
                var nextIndex = startIndex
                KatanaCutterEngine.sliceBitmapStreaming(
                    bitmap = workingBitmap,
                    cutCoordinates = cuts,
                    isCancelled = isCancelled
                ) { _, sliceBitmap ->
                    if (isCancelled()) throw CancellationException("Découpage annulé")
                    val saved = ImageExporter.saveSlice(
                        context = context,
                        bitmap = sliceBitmap,
                        index = nextIndex,
                        format = settings.outputFormat,
                        quality = settings.imageQuality,
                        numberingStyle = settings.numberingStyle,
                        previewCacheDir = previewCacheDir,
                        targetLocalDir = targetLocalDir,
                        targetSafDir = targetSafDir,
                        existingSafFiles = existingSafFiles,
                        cbzWriter = cbzWriter
                    )
                    exported.add(saved)
                    nextIndex++
                }
                return exported
            }

            val exported = mutableListOf<SliceItem>()
            val encoderDispatcher = Dispatchers.Default.limitedParallelism(threads)
            val windowSize = threads.coerceAtLeast(2)
            var nextIndex = startIndex

            coroutineScope {
                val semaphore = Semaphore(threads)
                for (chunk in ranges.chunked(windowSize)) {
                    if (isCancelled()) throw CancellationException("Découpage annulé")
                    val chunkPayloads = try {
                        chunk.map { range ->
                            async(encoderDispatcher) {
                                semaphore.withPermit {
                                    if (isCancelled()) throw CancellationException("Découpage annulé")
                                    val sliceBmp = Bitmap.createBitmap(
                                        workingBitmap,
                                        0,
                                        range.startY,
                                        workingBitmap.width,
                                        range.height
                                    )
                                    sliceBmp.setHasAlpha(workingBitmap.hasAlpha())
                                    try {
                                        ImageExporter.encodeBitmapToPayload(
                                            bitmap = sliceBmp,
                                            format = settings.outputFormat,
                                            quality = settings.imageQuality
                                        )
                                    } finally {
                                        if (sliceBmp !== workingBitmap && !sliceBmp.isRecycled) {
                                            sliceBmp.recycle()
                                        }
                                    }
                                }
                            }
                        }.awaitAll()
                    } catch (_: OutOfMemoryError) {
                        System.gc()
                        chunk.map { range ->
                            if (isCancelled()) {
                                throw CancellationException("Découpage annulé")
                            }
                            val sliceBmp = Bitmap.createBitmap(
                                workingBitmap,
                                0,
                                range.startY,
                                workingBitmap.width,
                                range.height
                            )
                            sliceBmp.setHasAlpha(workingBitmap.hasAlpha())
                            try {
                                ImageExporter.encodeBitmapToPayload(
                                    bitmap = sliceBmp,
                                    format = settings.outputFormat,
                                    quality = settings.imageQuality
                                )
                            } finally {
                                if (sliceBmp !== workingBitmap && !sliceBmp.isRecycled) {
                                    sliceBmp.recycle()
                                }
                            }
                        }
                    }

                    for (payload in chunkPayloads) {
                        if (isCancelled()) throw CancellationException("Découpage annulé")
                        if (payload == null) continue
                        val saved = ImageExporter.saveEncodedSlice(
                            context = context,
                            payload = payload,
                            index = nextIndex,
                            format = settings.outputFormat,
                            numberingStyle = settings.numberingStyle,
                            previewCacheDir = previewCacheDir,
                            targetLocalDir = targetLocalDir,
                            targetSafDir = targetSafDir,
                            existingSafFiles = existingSafFiles,
                            cbzWriter = cbzWriter
                        )
                        exported.add(saved)
                        nextIndex++
                    }
                }
            }
            return exported
        } finally {
            if (workingBitmap !== sourceBitmap && !workingBitmap.isRecycled) {
                workingBitmap.recycle()
            }
        }
    }

    /**
     * Traite une liste de pages individuelles (sans regroupement continu) en parallèle borné
     * sur [threads] cœurs, puis exporte dans l'ordre strict des pages et des tranches.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun processImageFilesParallel(
        context: Context,
        imageFiles: List<File>,
        previewCacheDir: File,
        startIndex: Int = 1,
        targetLocalDir: File? = null,
        targetSafDir: DocumentFile? = null,
        existingSafFiles: MutableMap<String, DocumentFile>? = null,
        cbzWriter: ImageExporter.CbzArchiveWriter? = null,
        manualCutsByFilePath: Map<String, List<Int>> = emptyMap(),
        isCancelled: () -> Boolean = { false },
        onPageError: (File, Throwable) -> Unit = { _, _ -> },
        onPageExported: suspend (pageIndex: Int, slicesGeneratedSoFar: Int) -> Unit = { _, _ -> }
    ): List<SliceItem> {
        if (isCancelled()) throw CancellationException("Découpage annulé")
        if (imageFiles.isEmpty()) return emptyList()
        val threads = settings.maxThreads.coerceIn(1, 4)

        if (threads <= 1 || imageFiles.size <= 1) {
            val exported = mutableListOf<SliceItem>()
            var nextIndex = startIndex
            for ((idx, file) in imageFiles.withIndex()) {
                if (isCancelled()) throw CancellationException("Découpage annulé")
                try {
                    val pageManualCuts = manualCutsByFilePath[file.absolutePath]
                    val slices = processSingleImageFile(
                        context = context,
                        imageFile = file,
                        previewCacheDir = previewCacheDir,
                        startIndex = nextIndex,
                        targetLocalDir = targetLocalDir,
                        targetSafDir = targetSafDir,
                        existingSafFiles = existingSafFiles,
                        cbzWriter = cbzWriter,
                        explicitManualCuts = pageManualCuts,
                        isCancelled = isCancelled
                    )
                    exported.addAll(slices)
                    nextIndex += slices.size
                } catch (err: Throwable) {
                    if (err is CancellationException || err is InterruptedException) throw err
                    onPageError(file, err)
                }
                onPageExported(idx, exported.size)
            }
            return exported
        }

        val exported = mutableListOf<SliceItem>()
        val workerDispatcher = Dispatchers.Default.limitedParallelism(threads)
        val windowSize = threads.coerceAtLeast(2)
        var nextIndex = startIndex
        var processedIndex = 0

        coroutineScope {
            val semaphore = Semaphore(threads)
            for (chunk in imageFiles.chunked(windowSize)) {
                if (isCancelled()) throw CancellationException("Découpage annulé")
                val pageResults = chunk.map { file ->
                    val pageManualCuts = manualCutsByFilePath[file.absolutePath]
                    async(workerDispatcher) {
                        semaphore.withPermit {
                            if (isCancelled()) throw CancellationException("Découpage annulé")
                            try {
                                Result.success(encodeSingleImageFilePayloads(file, pageManualCuts, isCancelled))
                            } catch (err: Throwable) {
                                if (err is CancellationException || err is InterruptedException) throw err
                                Result.failure(err)
                            }
                        }
                    }
                }.awaitAll()

                for ((offset, result) in pageResults.withIndex()) {
                    if (isCancelled()) throw CancellationException("Découpage annulé")
                    val file = chunk[offset]
                    val pageManualCuts = manualCutsByFilePath[file.absolutePath]
                    result.fold(
                        onSuccess = { payloads ->
                            for (payload in payloads) {
                                if (isCancelled()) throw CancellationException("Découpage annulé")
                                val saved = ImageExporter.saveEncodedSlice(
                                    context = context,
                                    payload = payload,
                                    index = nextIndex,
                                    format = settings.outputFormat,
                                    numberingStyle = settings.numberingStyle,
                                    previewCacheDir = previewCacheDir,
                                    targetLocalDir = targetLocalDir,
                                    targetSafDir = targetSafDir,
                                    existingSafFiles = existingSafFiles,
                                    cbzWriter = cbzWriter
                                )
                                exported.add(saved)
                                nextIndex++
                            }
                        },
                        onFailure = { err ->
                            // Si OOM en parallèle, retenter en mode streaming séquentiel à faible empreinte mémoire
                            if (err is OutOfMemoryError) {
                                System.gc()
                                try {
                                    val fallbackSlices = processSingleImageFile(
                                        context = context,
                                        imageFile = file,
                                        previewCacheDir = previewCacheDir,
                                        startIndex = nextIndex,
                                        targetLocalDir = targetLocalDir,
                                        targetSafDir = targetSafDir,
                                        existingSafFiles = existingSafFiles,
                                        cbzWriter = cbzWriter,
                                        explicitManualCuts = pageManualCuts,
                                        isCancelled = isCancelled
                                    )
                                    exported.addAll(fallbackSlices)
                                    nextIndex += fallbackSlices.size
                                } catch (retryErr: Throwable) {
                                    if (retryErr is CancellationException || retryErr is InterruptedException) throw retryErr
                                    onPageError(file, retryErr)
                                }
                            } else {
                                onPageError(file, err)
                            }
                        }
                    )
                    onPageExported(processedIndex, exported.size)
                    processedIndex++
                }
            }
        }
        return exported
    }

    private fun resolveCutsForFileRegionStreaming(
        imageFile: File,
        explicitManualCuts: List<Int>?
    ): List<Int>? {
        val bounds = KatanaCutterEngine.readNormalizedBounds(imageFile) ?: return null
        val height = bounds.second
        if (height <= 0) return null
        if (explicitManualCuts != null) {
            return KatanaCutterEngine.normalizeManualCuts(height, explicitManualCuts)
        }
        val maxH = settings.maxCutHeight.coerceAtLeast(100)
        return when (settings.resolvedCutMode()) {
            CutMode.AUTO -> KatanaCutterEngine.calculateStandardCuts(height, maxH)
            CutMode.INTELLIGENT -> {
                if (height <= maxH) {
                    listOf(height)
                } else {
                    val stdResult = KatanaCutterEngine.computeRowGrayscaleStdsFromFile(imageFile)
                        ?: return null
                    KatanaCutterEngine.detectSmartCutsFromRowStds(stdResult.third, maxH, settings.sensitivity)
                }
            }
            CutMode.MANUAL -> listOf(height)
        }
    }

    private fun encodeSingleImageFilePayloads(
        imageFile: File,
        explicitManualCuts: List<Int>?,
        isCancelled: () -> Boolean
    ): List<ImageExporter.EncodedSlicePayload> {
        if (isCancelled()) throw CancellationException("Découpage annulé")
        val shouldCrop = settings.marginCrop && explicitManualCuts == null && settings.resolvedCutMode() != CutMode.MANUAL

        if (!shouldCrop && KatanaCutterEngine.shouldUseRegionStreaming(imageFile)) {
            val streamedCuts = resolveCutsForFileRegionStreaming(imageFile, explicitManualCuts)
            if (streamedCuts != null) {
                val payloads = mutableListOf<ImageExporter.EncodedSlicePayload>()
                val count = KatanaCutterEngine.sliceFileRegionStreaming(
                    file = imageFile,
                    cutCoordinates = streamedCuts,
                    isCancelled = isCancelled
                ) { _, sliceBitmap ->
                    if (isCancelled()) throw CancellationException("Découpage annulé")
                    payloads.add(
                        ImageExporter.encodeBitmapToPayload(
                            bitmap = sliceBitmap,
                            format = settings.outputFormat,
                            quality = settings.imageQuality
                        )
                    )
                }
                if (count >= 0) return payloads
            }
        }

        val bitmap = try {
            KatanaCutterEngine.decodeNormalizedBitmap(imageFile)
        } catch (oom: OutOfMemoryError) {
            System.gc()
            val streamedCuts = resolveCutsForFileRegionStreaming(imageFile, explicitManualCuts)
            if (streamedCuts != null) {
                val payloads = mutableListOf<ImageExporter.EncodedSlicePayload>()
                val count = KatanaCutterEngine.sliceFileRegionStreaming(
                    file = imageFile,
                    cutCoordinates = streamedCuts,
                    isCancelled = isCancelled
                ) { _, sliceBitmap ->
                    if (isCancelled()) throw CancellationException("Découpage annulé")
                    payloads.add(
                        ImageExporter.encodeBitmapToPayload(
                            bitmap = sliceBitmap,
                            format = settings.outputFormat,
                            quality = settings.imageQuality
                        )
                    )
                }
                if (count >= 0) return payloads
            }
            throw oom
        } ?: throw IllegalStateException("Impossible de décoder l'image : ${imageFile.name}")

        val workingBitmap = if (shouldCrop) {
            KatanaCutterEngine.cropUniformMargins(bitmap)
        } else {
            bitmap
        }
        try {
            val cuts = resolveCuts(workingBitmap, explicitManualCuts)
            val payloads = mutableListOf<ImageExporter.EncodedSlicePayload>()
            KatanaCutterEngine.sliceBitmapStreaming(
                bitmap = workingBitmap,
                cutCoordinates = cuts,
                isCancelled = isCancelled
            ) { _, sliceBitmap ->
                if (isCancelled()) throw CancellationException("Découpage annulé")
                payloads.add(
                    ImageExporter.encodeBitmapToPayload(
                        bitmap = sliceBitmap,
                        format = settings.outputFormat,
                        quality = settings.imageQuality
                    )
                )
            }
            return payloads
        } finally {
            if (workingBitmap !== bitmap && !workingBitmap.isRecycled) {
                workingBitmap.recycle()
            }
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun processSingleImageFileRegionStreaming(
        context: Context,
        imageFile: File,
        previewCacheDir: File,
        startIndex: Int,
        targetLocalDir: File?,
        targetSafDir: DocumentFile?,
        existingSafFiles: MutableMap<String, DocumentFile>?,
        cbzWriter: ImageExporter.CbzArchiveWriter?,
        explicitManualCuts: List<Int>?,
        isCancelled: () -> Boolean
    ): List<SliceItem>? {
        val cuts = resolveCutsForFileRegionStreaming(imageFile, explicitManualCuts) ?: return null
        val exported = mutableListOf<SliceItem>()
        var nextIndex = startIndex
        val count = KatanaCutterEngine.sliceFileRegionStreaming(
            file = imageFile,
            cutCoordinates = cuts,
            isCancelled = isCancelled
        ) { _, sliceBitmap ->
            if (isCancelled()) throw CancellationException("Découpage annulé")
            val saved = ImageExporter.saveSlice(
                context = context,
                bitmap = sliceBitmap,
                index = nextIndex,
                format = settings.outputFormat,
                quality = settings.imageQuality,
                numberingStyle = settings.numberingStyle,
                previewCacheDir = previewCacheDir,
                targetLocalDir = targetLocalDir,
                targetSafDir = targetSafDir,
                existingSafFiles = existingSafFiles,
                cbzWriter = cbzWriter
            )
            exported.add(saved)
            nextIndex++
        }
        return if (count >= 0) exported else null
    }

    fun processSingleImageFile(
        context: Context,
        imageFile: File,
        previewCacheDir: File,
        startIndex: Int = 1,
        targetLocalDir: File? = null,
        targetSafDir: DocumentFile? = null,
        existingSafFiles: MutableMap<String, DocumentFile>? = null,
        cbzWriter: ImageExporter.CbzArchiveWriter? = null,
        explicitManualCuts: List<Int>? = null,
        isCancelled: () -> Boolean = { false }
    ): List<SliceItem> {
        if (isCancelled()) throw CancellationException("Découpage annulé")
        val shouldCrop = settings.marginCrop && explicitManualCuts == null && settings.resolvedCutMode() != CutMode.MANUAL
        if (!shouldCrop && KatanaCutterEngine.shouldUseRegionStreaming(imageFile)) {
            processSingleImageFileRegionStreaming(
                context = context,
                imageFile = imageFile,
                previewCacheDir = previewCacheDir,
                startIndex = startIndex,
                targetLocalDir = targetLocalDir,
                targetSafDir = targetSafDir,
                existingSafFiles = existingSafFiles,
                cbzWriter = cbzWriter,
                explicitManualCuts = explicitManualCuts,
                isCancelled = isCancelled
            )?.let { return it }
        }

        val bitmap = try {
            KatanaCutterEngine.decodeNormalizedBitmap(imageFile)
        } catch (oom: OutOfMemoryError) {
            System.gc()
            processSingleImageFileRegionStreaming(
                context = context,
                imageFile = imageFile,
                previewCacheDir = previewCacheDir,
                startIndex = startIndex,
                targetLocalDir = targetLocalDir,
                targetSafDir = targetSafDir,
                existingSafFiles = existingSafFiles,
                cbzWriter = cbzWriter,
                explicitManualCuts = explicitManualCuts,
                isCancelled = isCancelled
            )?.let { return it }
            throw oom
        } ?: throw IllegalStateException("Impossible de décoder l'image : ${imageFile.name}")

        return try {
            processSingleBitmap(
                context = context,
                sourceBitmap = bitmap,
                previewCacheDir = previewCacheDir,
                startIndex = startIndex,
                targetLocalDir = targetLocalDir,
                targetSafDir = targetSafDir,
                existingSafFiles = existingSafFiles,
                cbzWriter = cbzWriter,
                explicitManualCuts = explicitManualCuts,
                isCancelled = isCancelled
            )
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }
}
