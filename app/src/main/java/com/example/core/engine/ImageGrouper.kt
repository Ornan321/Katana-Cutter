package com.example.core.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import kotlinx.coroutines.CancellationException
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Moteur de regroupement et d'assemblage vertical continu.
 * Portage fidèle de core/grouping.py avec gestion mémoire et limites Skia adaptées à Android.
 */
object ImageGrouper {

    const val MAX_GROUP_HEIGHT_PX = 18_000
    private const val MAX_STITCH_WIDTH_RATIO = 1.25f

    private data class MeasuredPage(val file: File, val pixels: Long, val width: Int, val height: Int)

    fun groupByNaturalSort(files: List<File>): List<File> =
        NaturalSort.sortBy(files) { it.absolutePath }

    /**
     * Scinde une liste d'images en groupes équilibrés selon un budget de pixels, un plafond de hauteur
     * et la cohérence des largeurs (évite les bandes blanches latérales faussant le découpage intelligent).
     */
    fun partitionIntoStitchedGroups(
        files: List<File>,
        maxPixelsPerGroup: Long = defaultSafePixelBudget(),
        maxHeightPerGroup: Int = MAX_GROUP_HEIGHT_PX
    ): List<List<File>> {
        val sorted = groupByNaturalSort(files)
        val validItems = mutableListOf<MeasuredPage>()
        var totalPixels = 0L

        for (file in sorted) {
            if (!FileValidator.isValidImageFile(file)) continue
            val dims = FileValidator.readImageDimensions(file) ?: continue
            val px = dims.first.toLong() * dims.second.toLong()
            validItems.add(MeasuredPage(file, px, dims.first, dims.second))
            totalPixels += px
        }

        if (validItems.isEmpty()) return emptyList()

        val safeBudget = max(1_000_000L, maxPixelsPerGroup)
        val safeMaxHeight = max(2_000, maxHeightPerGroup)

        val targetGroups = max(1, ceil(totalPixels.toDouble() / safeBudget.toDouble()).toInt())
        val targetPixelsPerGroup = totalPixels.toDouble() / targetGroups.toDouble()

        val groups = mutableListOf<MutableList<File>>()
        var currentGroup = mutableListOf<File>()
        var currentPixels = 0L
        var currentHeight = 0
        var currentMinWidth = Int.MAX_VALUE
        var currentMaxWidth = 0

        for (item in validItems) {
            val remainingGroupsNeeded = groups.size < targetGroups - 1
            val exceedsPixelBudget = currentGroup.isNotEmpty() && (currentPixels + item.pixels > safeBudget)
            val exceedsBalancedTarget = remainingGroupsNeeded &&
                currentGroup.isNotEmpty() &&
                (currentPixels + item.pixels / 2.0 > targetPixelsPerGroup)
            val exceedsHeightCap = currentGroup.isNotEmpty() && (currentHeight + item.height > safeMaxHeight)

            val candidateMinW = min(currentMinWidth, item.width).coerceAtLeast(1)
            val candidateMaxW = max(currentMaxWidth, item.width)
            val exceedsWidthRatio = currentGroup.isNotEmpty() &&
                (candidateMaxW.toFloat() / candidateMinW.toFloat() > MAX_STITCH_WIDTH_RATIO)

            if (exceedsPixelBudget || exceedsBalancedTarget || exceedsHeightCap || exceedsWidthRatio) {
                groups.add(currentGroup)
                currentGroup = mutableListOf()
                currentPixels = 0L
                currentHeight = 0
                currentMinWidth = Int.MAX_VALUE
                currentMaxWidth = 0
            }

            currentGroup.add(item.file)
            currentPixels += item.pixels
            currentHeight += item.height
            currentMinWidth = min(currentMinWidth, item.width)
            currentMaxWidth = max(currentMaxWidth, item.width)
        }

        if (currentGroup.isNotEmpty()) {
            groups.add(currentGroup)
        }

        return groups.filter { it.isNotEmpty() }
    }

    /**
     * Assemble verticalement un groupe d'images sur un Canvas continu RGB à fond blanc.
     * Chaque image source est ouverte, normalisée, dessinée (centrée si largeur mixte) puis recyclée immédiatement.
     */
    fun stitchGroup(
        files: List<File>,
        preserveTransparency: Boolean = false,
        isCancelled: () -> Boolean = { false },
        progressCallback: ((current: Int, total: Int) -> Unit)? = null
    ): Bitmap? {
        if (isCancelled()) throw CancellationException("Découpage annulé")
        val validFiles = files.filter { FileValidator.isValidImageFile(it) }
        if (validFiles.isEmpty()) return null

        var maxWidth = 0
        var totalHeight = 0
        val dimsList = mutableListOf<Pair<Int, Int>>()

        for (file in validFiles) {
            val dims = FileValidator.readImageDimensions(file)
            if (dims != null) {
                maxWidth = max(maxWidth, dims.first)
                totalHeight += dims.second
                dimsList.add(dims)
            } else {
                dimsList.add(0 to 0)
            }
        }

        if (maxWidth <= 0 || totalHeight <= 0) return null

        val canvasBitmap = Bitmap.createBitmap(maxWidth, totalHeight, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(canvasBitmap)
            if (preserveTransparency) {
                canvasBitmap.eraseColor(Color.TRANSPARENT)
            } else {
                canvas.drawColor(Color.WHITE)
            }

            var currentY = 0
            var anyAlpha = false
            var hasTransparentPadding = false
            val total = validFiles.size

            for (idx in validFiles.indices) {
                if (isCancelled()) throw CancellationException("Découpage annulé")
                val file = validFiles[idx]
                val (w, h) = dimsList[idx]
                if (w > 0 && h > 0) {
                    val decoded = KatanaCutterEngine.decodeNormalizedBitmap(file)
                    if (decoded != null) {
                        try {
                            if (decoded.hasAlpha()) anyAlpha = true
                            if (preserveTransparency && decoded.width < maxWidth) {
                                hasTransparentPadding = true
                            }
                            val xOffset = ((maxWidth - decoded.width) / 2f).coerceAtLeast(0f)
                            if (currentY + decoded.height <= totalHeight) {
                                canvas.drawBitmap(decoded, xOffset, currentY.toFloat(), null)
                                currentY += decoded.height
                            } else {
                                val availH = (totalHeight - currentY).coerceAtLeast(0)
                                if (availH > 0) {
                                    val srcRect = android.graphics.Rect(0, 0, decoded.width, availH)
                                    val dstRect = android.graphics.RectF(
                                        xOffset,
                                        currentY.toFloat(),
                                        xOffset + decoded.width,
                                        (currentY + availH).toFloat()
                                    )
                                    canvas.drawBitmap(decoded, srcRect, dstRect, null)
                                    currentY += availH
                                }
                            }
                        } finally {
                            if (!decoded.isRecycled) decoded.recycle()
                        }
                    }
                }
                progressCallback?.invoke(idx + 1, total)
            }

            if (currentY <= 0) {
                canvasBitmap.recycle()
                return null
            }

            val finalHasAlpha = preserveTransparency && (anyAlpha || hasTransparentPadding)
            canvasBitmap.setHasAlpha(finalHasAlpha)

            // Si des pages ont été ignorées ou ont changé de hauteur, recadrer au currentY réel
            if (currentY in 1 until totalHeight) {
                val trimmed = Bitmap.createBitmap(canvasBitmap, 0, 0, maxWidth, currentY)
                trimmed.setHasAlpha(finalHasAlpha)
                if (trimmed !== canvasBitmap) canvasBitmap.recycle()
                return trimmed
            }
            return canvasBitmap
        } catch (t: Throwable) {
            if (!canvasBitmap.isRecycled) canvasBitmap.recycle()
            throw t
        }
    }

    /**
     * Calcule un budget de pixels sûr selon la mémoire maximale de la JVM Android
     * afin de prévenir les OutOfMemoryError lors de l'assemblage de très longs chapitres.
     */
    fun defaultSafePixelBudget(): Long {
        val maxHeapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L)
        return when {
            maxHeapMb >= 512L -> FileValidator.MAX_GROUP_PIXELS_HIGH
            maxHeapMb >= 256L -> 12_000_000L
            else -> FileValidator.MAX_GROUP_PIXELS_LOW
        }
    }
}
