package com.example.core.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Rect
import androidx.exifinterface.media.ExifInterface
import com.example.core.models.DoublePageSplitMode
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Moteur géométrique & détection intelligente de coupe.
 * Portage exact de core/cutter.py (KatanaCutter) et core/image_utils.py (ImageHelper).
 */
object KatanaCutterEngine {

    data class SliceRange(val index: Int, val startY: Int, val height: Int)

    data class ImageTile(
        val startY: Int,
        val height: Int,
        val bitmap: Bitmap
    )

    /**
     * Calcule les coordonnées Y de découpage standard selon la règle de rééquilibrage exacte :
     * H = hauteur totale, M = hauteur maximale choisie.
     * N = ceil(H / M), reste = H - (N - 1) * M.
     * Cas 1 : reste >= M -> découpage uniforme conservé.
     * Cas 2 : reste < M -> rééquilibrage des 2 derniers morceaux à hauteur égale.
     */
    fun calculateStandardCuts(height: Int, maxHeight: Int): List<Int> {
        if (height <= 0) return emptyList()
        val safeMax = max(100, maxHeight)
        if (height <= safeMax) return listOf(height)

        val n = ceil(height.toDouble() / safeMax.toDouble()).toInt()
        val reste = height - (n - 1) * safeMax

        if (reste >= safeMax) {
            return (0 until n).map { (it + 1) * safeMax }
        }

        val cuts = mutableListOf<Int>()
        for (i in 1 until (n - 1)) {
            cuts.add(i * safeMax)
        }

        val lastTwoStart = (n - 2) * safeMax
        val lastTwoHeight = height - lastTwoStart
        val h1 = lastTwoHeight / 2
        cuts.add(lastTwoStart + h1)
        cuts.add(height)
        return cuts
    }

    /**
     * Détection Intelligente de Coupe (Smart Splitting) fidèle à ImageHelper.detect_smart_cuts.
     * Analyse chaque ligne de pixels en luminance pour trouver les gouttières uniformes (écart-type minimal)
     * et applique le rééquilibrage lorsque remaining < 2 * maxHeight.
     */
    fun detectSmartCuts(bitmap: Bitmap, maxHeight: Int, sensitivity: Int = 50): List<Int> {
        val width = bitmap.width
        val height = bitmap.height
        if (height <= 0 || width <= 0) return emptyList()
        val safeMax = max(100, maxHeight)
        if (height <= safeMax) return listOf(height)

        val rowStds = computeRowGrayscaleStds(bitmap)
        return detectSmartCutsFromRowStds(rowStds, maxHeight, sensitivity)
    }

    /**
     * Calcule les coupes intelligentes directement à partir du profil de variance par ligne [rowStds],
     * permettant de fonctionner aussi bien sur un Bitmap complet que sur un décodage par bandes (BitmapRegionDecoder).
     */
    fun detectSmartCutsFromRowStds(rowStds: DoubleArray, maxHeight: Int, sensitivity: Int = 50): List<Int> {
        val height = rowStds.size
        if (height <= 0) return emptyList()
        val safeMax = max(100, maxHeight)
        if (height <= safeMax) return listOf(height)

        val threshold = sensitivity.toDouble() * 0.15

        val cuts = mutableListOf<Int>()
        var currentY = 0

        while (currentY < height) {
            val remaining = height - currentY

            if (remaining <= safeMax) {
                cuts.add(height)
                break
            }

            // Cas rééquilibrage : reste entre safeMax et 2 * safeMax
            if (remaining < 2 * safeMax) {
                val idealCut = currentY + remaining / 2
                val minAllowed = max(currentY + 100, height - safeMax)
                val maxAllowed = min(height - 100, currentY + safeMax)

                if (minAllowed > maxAllowed) {
                    cuts.add(idealCut)
                    cuts.add(height)
                    break
                }

                var bestCutY = idealCut
                var bestScore = Double.POSITIVE_INFINITY
                var runStart = -1
                var runStdSum = 0.0

                fun finalizeRebalanceRun(rStart: Int, rEnd: Int, stdSum: Double) {
                    val runLen = rEnd - rStart + 1
                    val avgStd = stdSum / runLen.toDouble()
                    val midY = (rStart + rEnd) / 2
                    val dist = abs(midY - idealCut).toDouble()
                    val widthBonus = if (runLen >= 3) 0.0 else 2.5
                    val score = avgStd + widthBonus + (dist / safeMax.toDouble()) * (threshold * 0.5)
                    if (score < bestScore) {
                        bestScore = score
                        bestCutY = midY
                    }
                }

                for (y in minAllowed..maxAllowed) {
                    val std = rowStds[y]
                    if (std < threshold) {
                        if (runStart == -1) {
                            runStart = y
                            runStdSum = std
                        } else {
                            runStdSum += std
                        }
                    } else if (runStart != -1) {
                        finalizeRebalanceRun(runStart, y - 1, runStdSum)
                        runStart = -1
                        runStdSum = 0.0
                    }
                }
                if (runStart != -1) {
                    finalizeRebalanceRun(runStart, maxAllowed, runStdSum)
                }

                cuts.add(bestCutY)
                cuts.add(height)
                break
            }

            // Cas normal : recherche de gouttière uniforme dans la zone [0.7 * M, M]
            val targetY = currentY + safeMax
            val searchWindowMin = max(currentY + (safeMax * 0.7).toInt(), currentY + 100)
            val searchWindowMax = min(targetY, height - 1)

            var bestCutY = targetY

            if (searchWindowMax > searchWindowMin) {
                // Regrouper les lignes uniformes (std < threshold) en plages continues
                // afin de couper au centre d'une vraie gouttière plutôt que sur un trait de 1 px ou au bord d'une bulle.
                val startRange = searchWindowMin + 1
                var bestRunScore = Double.POSITIVE_INFINITY
                var runStart = -1
                var runStdSum = 0.0

                fun finalizeRun(rStart: Int, rEnd: Int, stdSum: Double) {
                    val runLen = rEnd - rStart + 1
                    val avgStd = stdSum / runLen.toDouble()
                    val midY = (rStart + rEnd) / 2
                    val distFromTarget = (targetY - midY).toDouble() / safeMax.toDouble()
                    // Favorise les plages larges (>= 3 px), très uniformes, proches de targetY
                    val widthBonus = if (runLen >= 3) 0.0 else 2.5
                    val score = avgStd + widthBonus + distFromTarget * 0.5
                    if (score < bestRunScore) {
                        bestRunScore = score
                        bestCutY = midY
                    }
                }

                for (y in startRange..searchWindowMax) {
                    val std = rowStds[y]
                    if (std < threshold) {
                        if (runStart == -1) {
                            runStart = y
                            runStdSum = std
                        } else {
                            runStdSum += std
                        }
                    } else if (runStart != -1) {
                        finalizeRun(runStart, y - 1, runStdSum)
                        runStart = -1
                        runStdSum = 0.0
                    }
                }
                if (runStart != -1) {
                    finalizeRun(runStart, searchWindowMax, runStdSum)
                }
            }

            cuts.add(bestCutY)
            currentY = bestCutY
        }

        return cuts
    }

    /**
     * Calcule les plages verticales exactes [(startY, height)] correspondant aux coordonnées Y.
     */
    fun computeSliceRanges(totalHeight: Int, cutCoordinates: List<Int>): List<SliceRange> {
        if (totalHeight <= 0) return emptyList()
        val ranges = mutableListOf<SliceRange>()
        var lastY = 0
        var count = 0

        for (yCoord in cutCoordinates) {
            if (yCoord <= lastY) continue
            val endY = min(yCoord, totalHeight)
            val sliceHeight = endY - lastY
            if (sliceHeight > 0) {
                ranges.add(SliceRange(count, lastY, sliceHeight))
                count++
            }
            lastY = endY
            if (lastY >= totalHeight) break
        }

        if (lastY < totalHeight) {
            ranges.add(SliceRange(count, lastY, totalHeight - lastY))
        }
        return ranges
    }

    /**
     * Normalise les coordonnées Y de découpe manuelle en pixels réels de l'image :
     * filtre dans [1, totalHeight - 1], trie sans doublons, et ajoute [totalHeight].
     */
    fun normalizeManualCuts(totalHeight: Int, manualCutsY: List<Int>): List<Int> {
        if (totalHeight <= 0) return emptyList()
        if (totalHeight == 1) return listOf(1)
        val sortedUnique = manualCutsY
            .asSequence()
            .filter { it in 1 until totalHeight }
            .distinct()
            .sorted()
            .toMutableList()
        sortedUnique.add(totalHeight)
        return sortedUnique
    }

    /**
     * Calcule les sections produites par des lignes de découpe manuelle en pixels réels.
     */
    fun computeManualSliceRanges(totalHeight: Int, manualCutsY: List<Int>): List<SliceRange> {
        val cuts = normalizeManualCuts(totalHeight, manualCutsY)
        return computeSliceRanges(totalHeight, cuts)
    }

    /**
     * Convertit une ordonnée tactile/d'affichage (dans la hauteur affichée) en pixel réel de l'image,
     * indépendamment du niveau de zoom ou de l'échelle d'affichage.
     */
    fun displayYToImageY(displayY: Float, displayHeight: Float, imageHeight: Int): Int {
        if (imageHeight <= 1 || displayHeight <= 0f) return 1
        val ratio = (displayY / displayHeight).coerceIn(0f, 1f)
        return (ratio * imageHeight.toFloat()).toInt().coerceIn(1, imageHeight - 1)
    }

    /**
     * Convertit une coordonnée Y réelle de l'image vers sa position d'affichage exacte.
     */
    fun imageYToDisplayY(imageY: Int, displayHeight: Float, imageHeight: Int): Float {
        if (imageHeight <= 0 || displayHeight <= 0f) return 0f
        val clamped = imageY.coerceIn(0, imageHeight)
        return (clamped.toFloat() / imageHeight.toFloat()) * displayHeight
    }

    /**
     * Décode une image (y compris très haute résolution) en tuiles verticales sûres pour l'éditeur
     * afin d'éviter la saturation mémoire ou le dépassement de texture OpenGL.
     */
    fun decodeImageTiles(
        file: File,
        maxTileHeight: Int = 1800,
        maxDisplayWidth: Int = 2048
    ): Triple<Int, Int, List<ImageTile>>? {
        if (!file.exists() || file.length() <= 0L) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null

        val orientation = try {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        // Si orientation EXIF standard, on peut utiliser BitmapRegionDecoder en streaming sans charger toute l'image
        if (orientation == ExifInterface.ORIENTATION_NORMAL || orientation == ExifInterface.ORIENTATION_UNDEFINED) {
            val realW = opts.outWidth
            val realH = opts.outHeight
            var sampleSize = 1
            while ((realW / sampleSize) > maxDisplayWidth) {
                sampleSize *= 2
            }

            if (realH <= maxTileHeight) {
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val bmp = BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
                if (bmp != null) {
                    return Triple(realW, realH, listOf(ImageTile(0, realH, bmp)))
                }
            } else {
                val decoder = try {
                    @Suppress("DEPRECATION")
                    BitmapRegionDecoder.newInstance(file.absolutePath, false)
                } catch (_: Exception) {
                    null
                }
                if (decoder != null) {
                    try {
                        val tiles = mutableListOf<ImageTile>()
                        val regionOpts = BitmapFactory.Options().apply {
                            inSampleSize = sampleSize
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                        }
                        var y = 0
                        while (y < realH) {
                            val h = min(maxTileHeight, realH - y)
                            val rect = Rect(0, y, realW, y + h)
                            val tileBmp = decoder.decodeRegion(rect, regionOpts)
                            if (tileBmp != null) {
                                tiles.add(ImageTile(y, h, tileBmp))
                            }
                            y += h
                        }
                        if (tiles.isNotEmpty()) {
                            return Triple(realW, realH, tiles)
                        }
                    } finally {
                        decoder.recycle()
                    }
                }
            }
        }

        // Repli normalisé (orientation EXIF tournée ou format sans BitmapRegionDecoder)
        val full = decodeNormalizedBitmap(file) ?: return null
        val realW = full.width
        val realH = full.height
        return if (realH <= maxTileHeight) {
            Triple(realW, realH, listOf(ImageTile(0, realH, full)))
        } else {
            val tiles = mutableListOf<ImageTile>()
            var y = 0
            while (y < realH) {
                val h = min(maxTileHeight, realH - y)
                tiles.add(ImageTile(y, h, Bitmap.createBitmap(full, 0, y, realW, h)))
                y += h
            }
            full.recycle()
            Triple(realW, realH, tiles)
        }
    }

    /**
     * Sépare une double page horizontale (largeur > hauteur * 1.25) en deux pages simples
     * selon le sens de lecture [mode] (RTL Manga ou LTR Webtoon/Comic).
     */
    fun splitDoublePageBitmap(bitmap: Bitmap, mode: DoublePageSplitMode): List<Bitmap> {
        if (mode == DoublePageSplitMode.OFF) return listOf(bitmap)
        if (bitmap.width <= 40 || bitmap.height <= 40) return listOf(bitmap)
        if (bitmap.width <= bitmap.height * 1.25f) return listOf(bitmap)

        val midX = bitmap.width / 2
        val rightWidth = bitmap.width - midX
        if (midX < 20 || rightWidth < 20) return listOf(bitmap)

        val left = Bitmap.createBitmap(bitmap, 0, 0, midX, bitmap.height).apply {
            setHasAlpha(bitmap.hasAlpha())
        }
        val right = Bitmap.createBitmap(bitmap, midX, 0, rightWidth, bitmap.height).apply {
            setHasAlpha(bitmap.hasAlpha())
        }
        return when (mode) {
            DoublePageSplitMode.RTL -> listOf(right, left)
            DoublePageSplitMode.LTR -> listOf(left, right)
            DoublePageSplitMode.OFF -> listOf(bitmap)
        }
    }

    /**
     * Pré-traite une liste de fichiers images pour séparer les éventuelles doubles pages larges
     * avant l'assemblage continu ou le découpage, tout en préservant l'ordre exact et la transparence éventuelle.
     * Retourne la nouvelle liste de fichiers et le nombre de doubles pages séparées.
     */
    fun expandDoublePageFiles(
        files: List<File>,
        mode: DoublePageSplitMode,
        outputDir: File,
        isCancelled: () -> Boolean = { false }
    ): Pair<List<File>, Int> {
        if (mode == DoublePageSplitMode.OFF || files.isEmpty()) {
            return files to 0
        }
        if (isCancelled()) throw CancellationException("Découpage annulé")
        if (!outputDir.exists()) outputDir.mkdirs()

        val result = mutableListOf<File>()
        var splitCount = 0

        for ((idx, file) in files.withIndex()) {
            if (isCancelled()) throw CancellationException("Découpage annulé")
            val bounds = readNormalizedBounds(file)
            if (bounds == null || bounds.first <= bounds.second * 1.25f || bounds.first < 40) {
                result.add(file)
                continue
            }

            val bmp = decodeNormalizedBitmap(file)
            if (bmp == null) {
                result.add(file)
                continue
            }

            try {
                val halves = splitDoublePageBitmap(bmp, mode)
                if (halves.size <= 1) {
                    result.add(file)
                } else {
                    splitCount++
                    val base = FileValidator.getSafeFilename(file.nameWithoutExtension).ifEmpty { "page_$idx" }
                    halves.forEachIndexed { partIdx, halfBmp ->
                        try {
                            if (isCancelled()) throw CancellationException("Découpage annulé")
                            val partFile = File(
                                outputDir,
                                String.format(Locale.US, "%04d_%s_part%d.png", idx, base, partIdx + 1)
                            )
                            val compressedOk = FileOutputStream(partFile).use { fos ->
                                val ok = halfBmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                                fos.flush()
                                ok
                            }
                            if (!compressedOk || !partFile.exists() || partFile.length() <= 0L) {
                                partFile.delete()
                                throw IOException("Échec d'enregistrement de la demi-planche '${partFile.name}'.")
                            }
                            result.add(partFile)
                        } finally {
                            if (halfBmp !== bmp && !halfBmp.isRecycled) {
                                halfBmp.recycle()
                            }
                        }
                    }
                }
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
        return result to splitCount
    }

    fun readNormalizedBounds(file: File): Pair<Int, Int>? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        return when (readExifOrientation(file)) {
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_ROTATE_270,
            ExifInterface.ORIENTATION_TRANSPOSE,
            ExifInterface.ORIENTATION_TRANSVERSE -> opts.outHeight to opts.outWidth
            else -> opts.outWidth to opts.outHeight
        }
    }

    fun isNormalOrientation(file: File): Boolean {
        val orientation = readExifOrientation(file)
        return orientation == ExifInterface.ORIENTATION_NORMAL ||
            orientation == ExifInterface.ORIENTATION_UNDEFINED
    }

    fun shouldUseRegionStreaming(file: File): Boolean {
        val bounds = readNormalizedBounds(file) ?: return false
        val pixels = bounds.first.toLong() * bounds.second.toLong()
        return isNormalOrientation(file) && (pixels > 12_000_000L || bounds.second > 6_000)
    }

    private fun readExifOrientation(file: File): Int = try {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )
    } catch (_: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }

    /**
     * Calcule l'écart-type de luminance de chaque ligne horizontale de l'image
     * en lisant par bandes (batch getPixels) pour limiter les appels JNI tout en maîtrisant la RAM.
     */
    internal fun computeRowGrayscaleStds(bitmap: Bitmap): DoubleArray =
        computeRowGrayscaleStdsInternal(bitmap).first

    private fun computeRowGrayscaleStdsInternal(bitmap: Bitmap): Pair<DoubleArray, Boolean> {
        val width = bitmap.width
        val height = bitmap.height
        val stds = DoubleArray(height)
        if (width <= 0 || height <= 0) return stds to false

        val stripRows = 256.coerceAtMost(height).coerceAtLeast(1)
        val stripPixels = IntArray(width * stripRows)
        val rowLums = DoubleArray(width)
        var sawNonZeroPixel = false

        var yStart = 0
        while (yStart < height) {
            val rowsInStrip = min(stripRows, height - yStart)
            bitmap.getPixels(stripPixels, 0, width, 0, yStart, width, rowsInStrip)
            for (localY in 0 until rowsInStrip) {
                val baseOffset = localY * width
                var sum = 0.0
                for (x in 0 until width) {
                    val pixel = stripPixels[baseOffset + x]
                    if (pixel != 0) sawNonZeroPixel = true
                    val a = (pixel ushr 24) and 0xFF
                    val rRaw = (pixel ushr 16) and 0xFF
                    val gRaw = (pixel ushr 8) and 0xFF
                    val bRaw = pixel and 0xFF
                    val r: Double
                    val g: Double
                    val b: Double
                    if (a < 255) {
                        val alpha = a / 255.0
                        val inv = 1.0 - alpha
                        r = rRaw * alpha + 255.0 * inv
                        g = gRaw * alpha + 255.0 * inv
                        b = bRaw * alpha + 255.0 * inv
                    } else {
                        r = rRaw.toDouble()
                        g = gRaw.toDouble()
                        b = bRaw.toDouble()
                    }
                    val lum = 0.299 * r + 0.587 * g + 0.114 * b
                    rowLums[x] = lum
                    sum += lum
                }
                val mean = sum / width
                var varianceSum = 0.0
                for (x in 0 until width) {
                    val diff = rowLums[x] - mean
                    varianceSum += diff * diff
                }
                stds[yStart + localY] = sqrt(varianceSum / width)
            }
            yStart += rowsInStrip
        }
        return stds to sawNonZeroPixel
    }

    private fun hasAnyNonZeroPixel(bitmap: Bitmap): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return false
        val row = IntArray(w)
        val step = (h / 16).coerceAtLeast(1)
        var y = 0
        while (y < h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (p in row) {
                if (p != 0) return true
            }
            y += step
        }
        return false
    }

    /**
     * Calcule les écarts-types ligne par ligne directement depuis le fichier via BitmapRegionDecoder,
     * sans jamais charger toute l'image haute résolution en RAM.
     * Retourne Triple(width, height, rowStds) ou null si BitmapRegionDecoder n'est pas applicable.
     */
    fun computeRowGrayscaleStdsFromFile(file: File, bandHeight: Int = 1024): Triple<Int, Int, DoubleArray>? {
        if (!file.exists() || file.length() <= 0L || !isNormalOrientation(file)) return null
        val bounds = readNormalizedBounds(file) ?: return null
        val (width, height) = bounds
        if (width <= 0 || height <= 0) return null

        val decoder = try {
            @Suppress("DEPRECATION")
            BitmapRegionDecoder.newInstance(file.absolutePath, false)
        } catch (_: Exception) {
            null
        } ?: return null

        val safeBandHeight = bandHeight.coerceIn(128, 2048)
        val allStds = DoubleArray(height)
        val regionOpts = BitmapFactory.Options().apply {
            inSampleSize = 1
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var sawNonZeroAnywhere = false

        try {
            var y = 0
            while (y < height) {
                val h = min(safeBandHeight, height - y)
                val bandBmp = decoder.decodeRegion(Rect(0, y, width, y + h), regionOpts) ?: return null
                try {
                    val (bandStds, bandHasPixels) = computeRowGrayscaleStdsInternal(bandBmp)
                    if (bandHasPixels) sawNonZeroAnywhere = true
                    val copyLen = min(bandStds.size, height - y)
                    System.arraycopy(bandStds, 0, allStds, y, copyLen)
                } finally {
                    if (!bandBmp.isRecycled) bandBmp.recycle()
                }
                y += h
            }
            if (!sawNonZeroAnywhere) return null
            return Triple(width, height, allStds)
        } finally {
            decoder.recycle()
        }
    }

    /**
     * Découpe un Bitmap en tranches horizontales selon les ordonnées Y calculées.
     * Appelle [onSlice] pour chaque tranche afin de permettre un export en streaming sans accumuler toutes les tranches en RAM.
     */
    fun sliceBitmapStreaming(
        bitmap: Bitmap,
        cutCoordinates: List<Int>,
        isCancelled: () -> Boolean = { false },
        onSlice: (sliceIndex: Int, sliceBitmap: Bitmap) -> Unit
    ): Int {
        if (isCancelled()) throw CancellationException("Découpage annulé")
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return 0

        val ranges = computeSliceRanges(height, cutCoordinates)
        for (range in ranges) {
            if (isCancelled()) throw CancellationException("Découpage annulé")
            val slice = Bitmap.createBitmap(bitmap, 0, range.startY, width, range.height)
            slice.setHasAlpha(bitmap.hasAlpha())
            try {
                onSlice(range.index, slice)
            } finally {
                if (slice !== bitmap && !slice.isRecycled) {
                    slice.recycle()
                }
            }
        }
        return ranges.size
    }

    /**
     * Découpe un fichier image en tranches horizontales via BitmapRegionDecoder sans charger
     * l'image complète en mémoire. Retourne le nombre de tranches traitées, ou -1 si le décodage
     * régional n'est pas supporté (ex: rotation EXIF ou décodeur invalide) afin de permettre le repli standard.
     */
    fun sliceFileRegionStreaming(
        file: File,
        cutCoordinates: List<Int>,
        isCancelled: () -> Boolean = { false },
        onSlice: (sliceIndex: Int, sliceBitmap: Bitmap) -> Unit
    ): Int {
        if (isCancelled()) throw CancellationException("Découpage annulé")
        if (!file.exists() || file.length() <= 0L || !isNormalOrientation(file)) return -1
        val bounds = readNormalizedBounds(file) ?: return -1
        val (width, height) = bounds
        if (width <= 0 || height <= 0) return -1

        val decoder = try {
            @Suppress("DEPRECATION")
            BitmapRegionDecoder.newInstance(file.absolutePath, false)
        } catch (_: Exception) {
            null
        } ?: return -1

        val ranges = computeSliceRanges(height, cutCoordinates)
        if (ranges.isEmpty()) {
            decoder.recycle()
            return 0
        }
        val regionOpts = BitmapFactory.Options().apply {
            inSampleSize = 1
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        try {
            var verifiedDecoderPixels = false
            for (range in ranges) {
                if (isCancelled()) throw CancellationException("Découpage annulé")
                val rect = Rect(0, range.startY, width, range.startY + range.height)
                val sliceBmp = decoder.decodeRegion(rect, regionOpts) ?: return -1
                try {
                    if (!verifiedDecoderPixels) {
                        if (hasAnyNonZeroPixel(sliceBmp)) {
                            verifiedDecoderPixels = true
                        } else {
                            val midY = (height / 2).coerceIn(0, (height - 1).coerceAtLeast(0))
                            val probeRect = Rect(0, midY, width, min(height, midY + 16))
                            val probeBmp = decoder.decodeRegion(probeRect, regionOpts)
                            val probeHasPixels = probeBmp?.let { pb ->
                                try {
                                    hasAnyNonZeroPixel(pb)
                                } finally {
                                    if (!pb.isRecycled) pb.recycle()
                                }
                            } ?: false
                            if (!probeHasPixels) {
                                return -1
                            }
                            verifiedDecoderPixels = true
                        }
                    }
                    onSlice(range.index, sliceBmp)
                } finally {
                    if (!sliceBmp.isRecycled) {
                        sliceBmp.recycle()
                    }
                }
            }
            return ranges.size
        } finally {
            decoder.recycle()
        }
    }

    /**
     * Recadrage optionnel des marges uniformes (margin_crop dans CutterSettings).
     * Supprime les bandes latérales ou verticales purement uniformes en bordure de planche.
     */
    fun cropUniformMargins(bitmap: Bitmap, tolerance: Double = 4.0): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 40 || h < 40) return bitmap

        val rowStds = computeRowGrayscaleStds(bitmap)
        var top = 0
        while (top < h - 20 && rowStds[top] < tolerance) top++

        var bottom = h - 1
        while (bottom > top + 20 && rowStds[bottom] < tolerance) bottom--

        if (bottom - top < 20) return bitmap

        val colPixels = IntArray(bottom - top + 1)
        val colH = colPixels.size
        var left = 0
        while (left < w - 20) {
            bitmap.getPixels(colPixels, 0, 1, left, top, 1, colH)
            if (computePixelColumnStd(colPixels) >= tolerance) break
            left++
        }

        var right = w - 1
        while (right > left + 20) {
            bitmap.getPixels(colPixels, 0, 1, right, top, 1, colH)
            if (computePixelColumnStd(colPixels) >= tolerance) break
            right--
        }

        val newW = right - left + 1
        val newH = bottom - top + 1
        if (newW == w && newH == h) return bitmap
        if (newW < 20 || newH < 20) return bitmap

        val cropped = Bitmap.createBitmap(bitmap, left, top, newW, newH)
        cropped.setHasAlpha(bitmap.hasAlpha())
        return cropped
    }

    private fun computePixelColumnStd(pixels: IntArray): Double {
        if (pixels.isEmpty()) return 0.0
        val lums = DoubleArray(pixels.size)
        var sum = 0.0
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            val lum = 0.299 * r + 0.587 * g + 0.114 * b
            lums[i] = lum
            sum += lum
        }
        val mean = sum / pixels.size
        var v = 0.0
        for (l in lums) {
            val d = l - mean
            v += d * d
        }
        return sqrt(v / pixels.size)
    }

    /**
     * Décode et normalise un fichier image (orientation EXIF + ARGB_8888).
     */
    fun decodeNormalizedBitmap(file: File): Bitmap? {
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val orientation = try {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        return applyExifOrientation(raw, orientation)
    }

    fun decodeNormalizedBitmap(streamProvider: () -> InputStream?): Bitmap? {
        val raw = streamProvider()?.use { input ->
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeStream(input, null, opts)
        } ?: return null

        val orientation = try {
            streamProvider()?.use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        return applyExifOrientation(raw, orientation)
    }

    fun flattenAlphaOnWhite(bitmap: Bitmap): Bitmap {
        if (!bitmap.hasAlpha()) return bitmap
        val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(bitmap, 0f, 0f, null)
        out.setHasAlpha(false)
        return out
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (transformed !== bitmap) {
            bitmap.recycle()
        }
        return transformed
    }
}
