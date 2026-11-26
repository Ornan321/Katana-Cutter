package com.example.core.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.example.core.models.DoublePageSplitMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import kotlin.io.path.createTempDirectory
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KatanaCutterEngineTest {

    @Test
    fun `calculateStandardCuts keeps single slice when height fits within maxHeight`() {
        assertEquals(listOf(1800), KatanaCutterEngine.calculateStandardCuts(1800, 2200))
        assertEquals(listOf(2200), KatanaCutterEngine.calculateStandardCuts(2200, 2200))
    }

    @Test
    fun `calculateStandardCuts splits exact multiples evenly`() {
        assertEquals(listOf(1000, 2000, 3000), KatanaCutterEngine.calculateStandardCuts(3000, 1000))
    }

    @Test
    fun `calculateStandardCuts rebalances last two slices when remainder is smaller than maxHeight`() {
        // H = 2500, M = 1000 -> N = 3, reste = 500 < 1000 -> cuts at [1000, 1750, 2500]
        val cuts = KatanaCutterEngine.calculateStandardCuts(2500, 1000)
        assertEquals(listOf(1000, 1750, 2500), cuts)
    }

    @Test
    fun `detectSmartCuts selects uniform gutter inside search window instead of textured artwork`() {
        // Image 100 x 1200, maxHeight = 500
        // Fenêtre de recherche : [350..500]
        // Rayures contrastées partout SAUF une gouttière blanche pure entre y = 410 et y = 440
        val bmp = Bitmap.createBitmap(100, 1200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        val paint = Paint()
        for (y in 0 until 1200) {
            if (y !in 410..440 && y !in 860..890) {
                for (x in 0 until 100 step 4) {
                    paint.color = if ((x + y) % 8 == 0) Color.BLACK else Color.DKGRAY
                    canvas.drawRect(x.toFloat(), y.toFloat(), (x + 2).toFloat(), (y + 1).toFloat(), paint)
                }
            }
        }

        val cuts = KatanaCutterEngine.detectSmartCuts(bmp, maxHeight = 500, sensitivity = 50)
        assertTrue("Au moins 2 coupes attendues, obtenu : $cuts", cuts.size >= 2)
        assertTrue(
            "La première coupe (${cuts[0]}) doit tomber dans la gouttière [410..440]",
            cuts[0] in 410..440
        )
        assertEquals(1200, cuts.last())
        bmp.recycle()
    }

    @Test
    fun `detectSmartCuts centers cut in wide gutter rather than hugging border or 1px line`() {
        val bmp = Bitmap.createBitmap(100, 1200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        val paint = Paint()
        for (y in 0 until 1200) {
            // Gouttière principale [400..440], plus un trait blanc isolé de 1px à y = 490
            if (y !in 400..440 && y != 490) {
                for (x in 0 until 100 step 4) {
                    paint.color = if ((x + y) % 8 == 0) Color.BLACK else Color.DKGRAY
                    canvas.drawRect(x.toFloat(), y.toFloat(), (x + 2).toFloat(), (y + 1).toFloat(), paint)
                }
            }
        }

        val cuts = KatanaCutterEngine.detectSmartCuts(bmp, maxHeight = 500, sensitivity = 50)
        assertTrue("Coupe attendue vers le centre de [400..440], obtenu ${cuts[0]}", cuts[0] in 415..425)
        bmp.recycle()
    }

    @Test
    fun `sliceBitmapStreaming preserves total pixel height without dropping rows`() {
        val bmp = Bitmap.createBitmap(120, 950, Bitmap.Config.ARGB_8888)
        val cuts = KatanaCutterEngine.calculateStandardCuts(950, 400)
        val collectedHeights = mutableListOf<Int>()

        val count = KatanaCutterEngine.sliceBitmapStreaming(bmp, cuts) { _, slice ->
            collectedHeights.add(slice.height)
            assertEquals(120, slice.width)
        }

        assertEquals(cuts.size, count)
        assertEquals(950, collectedHeights.sum())
        bmp.recycle()
    }

    @Test
    fun `cropUniformMargins removes pure uniform borders around content`() {
        val bmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        for (y in 30 until 170) {
            for (x in 25 until 175) {
                bmp.setPixel(x, y, if ((x + y) % 2 == 0) Color.BLACK else Color.BLUE)
            }
        }

        val cropped = KatanaCutterEngine.cropUniformMargins(bmp)
        assertTrue("La largeur recadrée (${cropped.width}) doit être autour de 150", cropped.width in 148..152)
        assertTrue("La hauteur recadrée (${cropped.height}) doit être autour de 140", cropped.height in 138..142)
        if (cropped !== bmp) cropped.recycle()
        bmp.recycle()
    }

    @Test
    fun `computeSliceRanges computes contiguous non-overlapping ranges covering total height`() {
        val ranges = KatanaCutterEngine.computeSliceRanges(950, listOf(400, 700, 950))
        assertEquals(3, ranges.size)
        assertEquals(KatanaCutterEngine.SliceRange(0, 0, 400), ranges[0])
        assertEquals(KatanaCutterEngine.SliceRange(1, 400, 300), ranges[1])
        assertEquals(KatanaCutterEngine.SliceRange(2, 700, 250), ranges[2])
    }

    @Test
    fun `splitDoublePageBitmap splits wide spread in RTL and LTR order and ignores portrait`() {
        val wide = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888)
        Canvas(wide).apply {
            drawColor(Color.RED)
            val paint = Paint().apply { color = Color.BLUE }
            drawRect(100f, 0f, 200f, 100f, paint)
        }

        val offResult = KatanaCutterEngine.splitDoublePageBitmap(wide, DoublePageSplitMode.OFF)
        assertEquals(1, offResult.size)

        val rtlResult = KatanaCutterEngine.splitDoublePageBitmap(wide, DoublePageSplitMode.RTL)
        assertEquals(2, rtlResult.size)
        assertEquals(100, rtlResult[0].width)
        assertEquals(Color.BLUE, rtlResult[0].getPixel(50, 50))
        assertEquals(Color.RED, rtlResult[1].getPixel(50, 50))
        rtlResult.forEach { it.recycle() }

        val ltrResult = KatanaCutterEngine.splitDoublePageBitmap(wide, DoublePageSplitMode.LTR)
        assertEquals(2, ltrResult.size)
        assertEquals(Color.RED, ltrResult[0].getPixel(50, 50))
        assertEquals(Color.BLUE, ltrResult[1].getPixel(50, 50))
        ltrResult.forEach { it.recycle() }
        wide.recycle()

        val portrait = Bitmap.createBitmap(100, 180, Bitmap.Config.ARGB_8888)
        val portraitResult = KatanaCutterEngine.splitDoublePageBitmap(portrait, DoublePageSplitMode.RTL)
        assertEquals(1, portraitResult.size)
        portrait.recycle()
    }

    @Test
    fun `expandDoublePageFiles expands only wide images while keeping order`() {
        val tempDir = createTempDirectory("katana_split_test").toFile()
        try {
            val portraitFile = File(tempDir, "001_portrait.png")
            Bitmap.createBitmap(100, 160, Bitmap.Config.ARGB_8888).let { bmp ->
                bmp.eraseColor(Color.GREEN)
                FileOutputStream(portraitFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bmp.recycle()
            }

            val spreadFile = File(tempDir, "002_spread.png")
            Bitmap.createBitmap(240, 120, Bitmap.Config.ARGB_8888).let { bmp ->
                bmp.eraseColor(Color.CYAN)
                FileOutputStream(spreadFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bmp.recycle()
            }

            val outDir = File(tempDir, "expanded")
            val (expanded, splitCount) = KatanaCutterEngine.expandDoublePageFiles(
                files = listOf(portraitFile, spreadFile),
                mode = DoublePageSplitMode.RTL,
                outputDir = outDir
            )

            assertEquals(1, splitCount)
            assertEquals(3, expanded.size)
            assertEquals(portraitFile.name, expanded[0].name)
            assertTrue(expanded[1].exists() && expanded[2].exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `region streaming smart cuts and slicing match full bitmap results identically`() {
        val tempDir = createTempDirectory("katana_region_stream_test").toFile()
        try {
            val bmp = Bitmap.createBitmap(160, 1400, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.WHITE)
            val paint = Paint()
            for (y in 0 until 1400) {
                if (y !in 740..810) {
                    for (x in 0 until 160 step 4) {
                        paint.color = if ((x + y) % 8 == 0) Color.BLACK else Color.DKGRAY
                        canvas.drawRect(x.toFloat(), y.toFloat(), (x + 2).toFloat(), (y + 1).toFloat(), paint)
                    }
                }
            }
            val file = File(tempDir, "tall_smart.png")
            FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

            val fullRowStds = KatanaCutterEngine.computeRowGrayscaleStds(bmp)
            val fullCuts = KatanaCutterEngine.detectSmartCuts(bmp, maxHeight = 900, sensitivity = 50)
            val cutsFromRowStds = KatanaCutterEngine.detectSmartCutsFromRowStds(
                fullRowStds,
                maxHeight = 900,
                sensitivity = 50
            )
            assertEquals(fullCuts, cutsFromRowStds)
            bmp.recycle()

            val stdsResult = KatanaCutterEngine.computeRowGrayscaleStdsFromFile(file, bandHeight = 300)
            if (stdsResult != null) {
                val streamCuts = KatanaCutterEngine.detectSmartCutsFromRowStds(
                    stdsResult.third,
                    maxHeight = 900,
                    sensitivity = 50
                )
                assertEquals(fullCuts, streamCuts)

                val sliceHeights = mutableListOf<Int>()
                val slicedCount = KatanaCutterEngine.sliceFileRegionStreaming(file, streamCuts) { _, sliceBmp ->
                    assertEquals(160, sliceBmp.width)
                    sliceHeights.add(sliceBmp.height)
                }
                assertEquals(streamCuts.size, slicedCount)
                assertEquals(1400, sliceHeights.sum())
            } else {
                // Robolectric stub BitmapRegionDecoder returns all-zero pixels; verify sliceFileRegionStreaming rejects cleanly
                val sliceHeights = mutableListOf<Int>()
                val slicedCount = KatanaCutterEngine.sliceFileRegionStreaming(file, fullCuts) { _, sliceBmp ->
                    sliceHeights.add(sliceBmp.height)
                }
                assertEquals(-1, slicedCount)
                assertTrue(sliceHeights.isEmpty())
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
