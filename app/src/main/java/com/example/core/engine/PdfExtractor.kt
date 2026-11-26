package com.example.core.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Extracteur PDF natif Android basé sur android.graphics.pdf.PdfRenderer.
 * Remplace PyMuPDF (fitz) pour Android tout en préservant :
 * - Rendu haute définition (~200 DPI avec plafond mémoire sécurisé)
 * - Filtrage des pages blanches ou uniformes (isBlankOrUniform identique à core/pdf.py)
 * - Extraction de couverture et comptage de pages.
 */
object PdfExtractor {

    private const val TARGET_DPI = 200f
    private const val PDF_BASE_DPI = 72f
    private const val MAX_RENDER_DIM_PX = 3200

    fun getPageCount(context: Context, pdfUri: Uri): Int {
        return try {
            context.contentResolver.openFileDescriptor(pdfUri, "r")?.use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    renderer.pageCount
                }
            } ?: 0
        } catch (_: Throwable) {
            0
        }
    }

    fun extractFromUri(
        context: Context,
        pdfUri: Uri,
        targetDir: File,
        onPageProgress: ((currentPage: Int, totalPages: Int) -> Unit)? = null
    ): List<File> {
        val pfd = context.contentResolver.openFileDescriptor(pdfUri, "r")
            ?: throw IllegalStateException("Impossible d'ouvrir le document PDF : $pdfUri")
        return pfd.use { extractFromDescriptor(it, targetDir, onPageProgress = onPageProgress) }
    }

    fun extractFromFile(
        pdfFile: File,
        targetDir: File,
        onPageProgress: ((currentPage: Int, totalPages: Int) -> Unit)? = null
    ): List<File> {
        if (!pdfFile.exists()) {
            throw IllegalArgumentException("Document PDF introuvable : ${pdfFile.name}")
        }
        val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
        return pfd.use { extractFromDescriptor(it, targetDir, onPageProgress = onPageProgress) }
    }

    /**
     * Extrait une plage de pages PDF de façon progressive et reprend sans ré-extraire
     * les fichiers déjà présents sur disque.
     */
    fun extractRangeFromUri(
        context: Context,
        pdfUri: Uri,
        targetDir: File,
        startPageIndex: Int = 0,
        maxPagesToScan: Int = Int.MAX_VALUE,
        onPageExtracted: ((pageIndex: Int, totalPages: Int, file: File) -> Unit)? = null,
        onPageProgress: ((currentPage: Int, totalPages: Int) -> Unit)? = null
    ): List<File> {
        val pfd = context.contentResolver.openFileDescriptor(pdfUri, "r")
            ?: throw IllegalStateException("Impossible d'ouvrir le document PDF : $pdfUri")
        return pfd.use {
            extractFromDescriptor(
                pfd = it,
                targetDir = targetDir,
                startPageIndex = startPageIndex,
                maxPagesToScan = maxPagesToScan,
                onPageExtracted = onPageExtracted,
                onPageProgress = onPageProgress
            )
        }
    }

    fun extractFromDescriptor(
        pfd: ParcelFileDescriptor,
        targetDir: File,
        startPageIndex: Int = 0,
        maxPagesToScan: Int = Int.MAX_VALUE,
        onPageExtracted: ((pageIndex: Int, totalPages: Int, file: File) -> Unit)? = null,
        onPageProgress: ((currentPage: Int, totalPages: Int) -> Unit)? = null
    ): List<File> {
        if (!targetDir.exists()) targetDir.mkdirs()
        val extractedFiles = mutableListOf<File>()

        PdfRenderer(pfd).use { renderer ->
            val totalPages = renderer.pageCount
            val safeStart = startPageIndex.coerceIn(0, totalPages)
            val safeEnd = if (maxPagesToScan == Int.MAX_VALUE) {
                totalPages
            } else {
                min(totalPages, safeStart + maxPagesToScan.coerceAtLeast(0))
            }

            for (pageIndex in safeStart until safeEnd) {
                onPageProgress?.invoke(pageIndex + 1, totalPages)
                val outName = String.format(Locale.US, "page_%04d_rendered.png", pageIndex + 1)
                val outFile = File(targetDir, outName)

                // Si déjà extrait sur disque (ex: par l'aperçu progressif du Studio), le réutiliser directement
                if (outFile.exists() && outFile.length() > 0L) {
                    extractedFiles.add(outFile)
                    onPageExtracted?.invoke(pageIndex, totalPages, outFile)
                    continue
                }

                renderer.openPage(pageIndex).use { page ->
                    val scale = TARGET_DPI / PDF_BASE_DPI
                    var targetW = (page.width * scale).roundToInt().coerceAtLeast(1)
                    var targetH = (page.height * scale).roundToInt().coerceAtLeast(1)

                    // Plafond de sécurité mémoire sur appareils mobiles
                    val maxAxis = maxOf(targetW, targetH)
                    if (maxAxis > MAX_RENDER_DIM_PX) {
                        val ratio = MAX_RENDER_DIM_PX.toFloat() / maxAxis.toFloat()
                        targetW = (targetW * ratio).roundToInt().coerceAtLeast(1)
                        targetH = (targetH * ratio).roundToInt().coerceAtLeast(1)
                    }

                    val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                    try {
                        val canvas = Canvas(bitmap)
                        canvas.drawColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                        if (!isBlankOrUniform(bitmap)) {
                            FileOutputStream(outFile).use { fos ->
                                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                            }
                            if (outFile.exists() && outFile.length() > 0L) {
                                extractedFiles.add(outFile)
                                onPageExtracted?.invoke(pageIndex, totalPages, outFile)
                            }
                        }
                    } finally {
                        if (!bitmap.isRecycled) bitmap.recycle()
                    }
                }
            }
        }
        return extractedFiles
    }

    fun extractCoverThumbnail(
        context: Context,
        pdfUri: Uri,
        cacheThumbFile: File,
        maxDim: Int = 360
    ): File? {
        return try {
            val pfd = context.contentResolver.openFileDescriptor(pdfUri, "r") ?: return null
            pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    if (renderer.pageCount <= 0) return null
                    renderer.openPage(0).use { page ->
                        val ratio = min(
                            maxDim.toFloat() / page.width.coerceAtLeast(1),
                            maxDim.toFloat() / page.height.coerceAtLeast(1)
                        ).coerceAtMost(2.5f)
                        val w = (page.width * ratio).roundToInt().coerceAtLeast(64)
                        val h = (page.height * ratio).roundToInt().coerceAtLeast(64)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        try {
                            Canvas(bmp).drawColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            cacheThumbFile.parentFile?.mkdirs()
                            FileOutputStream(cacheThumbFile).use { fos ->
                                bmp.compress(Bitmap.CompressFormat.JPEG, 82, fos)
                            }
                        } finally {
                            if (!bmp.isRecycled) bmp.recycle()
                        }
                    }
                }
            }
            cacheThumbFile
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Vérification rapide sur vignette filtrée 32x32 (moyennage bilinéaire préservant les traits fins) :
     * retourne true si tous les blocs sont quasi-blancs (>= 252) ou si l'écart-type < 1.0.
     */
    internal fun isBlankOrUniform(bitmap: Bitmap): Boolean {
        if (bitmap.width <= 0 || bitmap.height <= 0) return true
        val thumbSize = 32
        val thumb = Bitmap.createScaledBitmap(bitmap, thumbSize, thumbSize, true)
        return try {
            val pixelCount = thumbSize * thumbSize
            val pixels = IntArray(pixelCount)
            thumb.getPixels(pixels, 0, thumbSize, 0, 0, thumbSize, thumbSize)
            var allNearWhite = true
            val channels = DoubleArray(pixelCount * 3)
            var sum = 0.0
            for (i in pixels.indices) {
                val p = pixels[i]
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                if (r < 252 || g < 252 || b < 252) {
                    allNearWhite = false
                }
                channels[i * 3] = r.toDouble()
                channels[i * 3 + 1] = g.toDouble()
                channels[i * 3 + 2] = b.toDouble()
                sum += r + g + b
            }
            if (allNearWhite) return true
            val mean = sum / channels.size
            var varianceSum = 0.0
            for (v in channels) {
                val diff = v - mean
                varianceSum += diff * diff
            }
            val std = sqrt(varianceSum / channels.size)
            std < 1.0
        } finally {
            if (thumb !== bitmap && !thumb.isRecycled) {
                thumb.recycle()
            }
        }
    }
}
