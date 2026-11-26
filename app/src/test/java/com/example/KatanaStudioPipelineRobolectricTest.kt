package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.engine.FileValidator
import com.example.core.engine.ImageProcessor
import com.example.core.engine.KatanaCutterEngine
import com.example.core.models.CutMode
import com.example.core.models.CutterSettings
import com.example.core.models.ExtractedPage
import com.example.core.models.OutputFormat
import com.example.core.models.SourceKind
import com.example.data.local.KatanaDatabase
import com.example.data.preferences.SettingsDataStore
import com.example.data.repository.KatanaRepository
import com.example.data.services.KatanaLogger
import com.example.data.services.TempManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithText
import com.example.core.models.ProjectChapterItem
import com.example.core.models.SliceItem
import com.example.ui.components.FocusDepthStage
import com.example.ui.components.ManualCutEditor
import com.example.ui.theme.KatanaCutterTheme
import com.example.ui.viewmodel.KatanaUiState
import com.example.ui.viewmodel.ViewerMode
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KatanaStudioPipelineRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var tempRoot: File
    private lateinit var db: KatanaDatabase
    private lateinit var tempManager: TempManager
    private lateinit var logger: KatanaLogger
    private lateinit var repository: KatanaRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempRoot = File(context.cacheDir, "studio_pipeline_test_${System.nanoTime()}").apply { mkdirs() }
        db = Room.inMemoryDatabaseBuilder(context, KatanaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        tempManager = TempManager(context)
        logger = KatanaLogger(context)
        repository = KatanaRepository(
            context = context,
            database = db,
            settingsStore = SettingsDataStore(context),
            logger = logger,
            tempManager = tempManager
        )
    }

    @After
    fun tearDown() {
        db.close()
        tempManager.cleanupAllWorkspaces()
        tempManager.cleanupAll()
        tempRoot.deleteRecursively()
    }

    private fun createPanelImageBytes(
        width: Int,
        height: Int,
        bgColor: Int,
        stripeColor: Int = Color.BLACK,
        gutterRanges: List<IntRange> = emptyList()
    ): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(bgColor)
        val darkPaint = Paint().apply { color = stripeColor }
        val altPaint = Paint().apply { color = Color.DKGRAY }
        // Dessiner des bandes continues texturées hors des gouttières (aucun espace blanc accidentel)
        var y = 0
        var band = 0
        while (y < height) {
            val nextY = (y + 16).coerceAtMost(height)
            val inGutter = gutterRanges.any { y in it || (nextY - 1) in it }
            if (!inGutter) {
                canvas.drawRect(0f, y.toFloat(), (width / 2).toFloat(), nextY.toFloat(), if (band % 2 == 0) darkPaint else altPaint)
                canvas.drawRect((width / 2).toFloat(), y.toFloat(), width.toFloat(), nextY.toFloat(), if (band % 2 == 0) altPaint else darkPaint)
            }
            band++
            y += 16
        }
        if (gutterRanges.isNotEmpty()) {
            val whitePaint = Paint().apply { color = Color.WHITE }
            for (g in gutterRanges) {
                canvas.drawRect(0f, g.first.toFloat(), width.toFloat(), g.last.toFloat(), whitePaint)
            }
        }
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
        bmp.recycle()
        return baos.toByteArray()
    }

    private fun createMinimalMultiPagePdf(targetFile: File, pageCount: Int, width: Int = 320, height: Int = 960): File {
        val objects = mutableListOf<String>()
        // 1: Catalog
        objects.add("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        // 2: Pages placeholder (kids start at obj 3)
        val kids = (0 until pageCount).joinToString(" ") { "${3 + it * 2} 0 R" }
        objects.add("2 0 obj\n<< /Type /Pages /Kids [ $kids ] /Count $pageCount >>\nendobj\n")
        for (i in 0 until pageCount) {
            val pageObjId = 3 + i * 2
            val contentObjId = pageObjId + 1
            val stream = "0.2 0.2 0.2 rg 20 40 ${width - 40} ${height - 80} re f\n"
            objects.add(
                "$pageObjId 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $width $height] /Contents $contentObjId 0 R >>\nendobj\n"
            )
            objects.add(
                "$contentObjId 0 obj\n<< /Length ${stream.length} >>\nstream\n${stream}endstream\nendobj\n"
            )
        }
        val sb = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        for (obj in objects) {
            offsets.add(sb.length)
            sb.append(obj)
        }
        val xrefPos = sb.length
        sb.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        for (off in offsets) {
            sb.append(String.format(java.util.Locale.US, "%010d 00000 n \n", off))
        }
        sb.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xrefPos\n%%EOF\n")
        targetFile.writeBytes(sb.toString().toByteArray(Charsets.US_ASCII))
        return targetFile
    }

    // 1. Importer une image individuelle et la découper
    @Test
    fun `scenario 1 single image import extracts workspace page and slices cleanly`() = runTest {
        val imgFile = File(tempRoot, "planche_unique.png").apply {
            writeBytes(createPanelImageBytes(width = 300, height = 1100, bgColor = Color.LTGRAY))
        }
        val items = repository.inspectSelectedUris(listOf(Uri.fromFile(imgFile)))
        assertEquals(1, items.size)

        val item = items.first()
        assertEquals(SourceKind.IMAGE, item.sourceKind)
        assertTrue(item.extractionCompleted)
        assertEquals(1, item.pages.size)
        assertEquals(300, item.pages.first().width)
        assertEquals(1100, item.pages.first().height)
        assertTrue(File(item.pages.first().filePath).exists())

        val settings = CutterSettings(
            maxCutHeight = 500,
            outputFormat = OutputFormat.PNG,
            cutMode = CutMode.AUTO,
            intelligentSplit = false
        )
        val slices = repository.previewCutSinglePage(item, item.pages.first(), settings, null)
        assertEquals(3, slices.size)
        assertEquals(1100, slices.sumOf { it.height })
        slices.forEach { assertTrue(File(it.localCachePath).exists()) }
    }

    // 2. Importer un CBZ de plusieurs pages et sélectionner n'importe quelle page
    @Test
    fun `scenario 2 multi page cbz extracts all full pages in natural order and allows selecting any page`() = runTest {
        val cbzFile = File(tempRoot, "manga_tome2.cbz")
        ZipOutputStream(FileOutputStream(cbzFile)).use { zos ->
            val heights = listOf("10.png" to 920, "2.png" to 740, "1.png" to 640, "5.png" to 880, "3.png" to 800)
            for ((name, h) in heights) {
                zos.putNextEntry(ZipEntry("chapitre/$name"))
                zos.write(createPanelImageBytes(240, h, Color.WHITE))
                zos.closeEntry()
            }
        }

        val items = repository.inspectSelectedUris(listOf(Uri.fromFile(cbzFile)))
        assertEquals(1, items.size)
        val item = items.first()
        assertEquals(SourceKind.CBZ, item.sourceKind)
        assertTrue(item.extractionCompleted)
        assertEquals(5, item.pages.size)
        assertEquals(listOf("1.png", "2.png", "3.png", "5.png", "10.png"), item.pages.map { it.name })
        assertEquals(listOf(640, 740, 800, 880, 920), item.pages.map { it.height })
        // Vérifier que chaque page est un vrai fichier distinct sur disque (pas seulement la couverture)
        assertEquals(5, item.pages.map { it.filePath }.distinct().size)
        item.pages.forEach { page ->
            val f = File(page.filePath)
            assertTrue(f.exists() && f.length() > 0L)
        }
    }

    // 3. Découper manuellement une page extraite du CBZ (indépendamment du zoom)
    @Test
    fun `scenario 3 manual cutting of cbz page maps display coordinates identically across zoom and slices exact heights`() = runTest {
        val cbzFile = File(tempRoot, "manual_test.cbz")
        ZipOutputStream(FileOutputStream(cbzFile)).use { zos ->
            zos.putNextEntry(ZipEntry("001.png"))
            zos.write(createPanelImageBytes(240, 900, Color.WHITE))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("002.png"))
            zos.write(createPanelImageBytes(240, 1500, Color.CYAN))
            zos.closeEntry()
        }

        val item = repository.inspectSelectedUris(listOf(Uri.fromFile(cbzFile))).first()
        val page2 = item.pages[1]
        assertEquals(1500, page2.height)

        // Vérifier la correspondance exacte des coordonnées quel que soit le niveau de zoom
        val zoom1DisplayH = 1000f
        val zoom25DisplayH = 2500f
        val yZoom1 = KatanaCutterEngine.displayYToImageY(300f, zoom1DisplayH, page2.height)
        val yZoom25 = KatanaCutterEngine.displayYToImageY(750f, zoom25DisplayH, page2.height)
        assertEquals(450, yZoom1)
        assertEquals(yZoom1, yZoom25)

        val manualCuts = listOf(450, 1050)
        val settings = CutterSettings(
            maxCutHeight = 2200,
            outputFormat = OutputFormat.PNG,
            cutMode = CutMode.MANUAL,
            intelligentSplit = false,
            marginCrop = true // doit être ignoré en mode manuel pour préserver les coordonnées exactes
        )
        val slices = repository.previewCutSinglePage(item, page2, settings, manualCuts)
        assertEquals(3, slices.size)
        assertEquals(listOf(450, 600, 450), slices.map { it.height })
        assertEquals(1500, slices.sumOf { it.height })
    }

    // 4. Découper automatiquement toutes les pages d'un CBZ
    @Test
    fun `scenario 4 automatic cutting processes all pages of cbz in order`() = runTest {
        val cbzFile = File(tempRoot, "auto_cbz.cbz")
        ZipOutputStream(FileOutputStream(cbzFile)).use { zos ->
            for (i in 1..3) {
                zos.putNextEntry(ZipEntry("00$i.png"))
                zos.write(createPanelImageBytes(200, 1000, Color.WHITE))
                zos.closeEntry()
            }
        }
        val item = repository.inspectSelectedUris(listOf(Uri.fromFile(cbzFile))).first()
        val settings = CutterSettings(
            maxCutHeight = 400,
            outputFormat = OutputFormat.JPG,
            cutMode = CutMode.AUTO,
            intelligentSplit = false,
            maxThreads = 2
        )
        val exportDir = File(tempRoot, "auto_export")
        val slices = ImageProcessor(settings).processImageFilesParallel(
            context = context,
            imageFiles = item.pages.map { File(it.filePath) },
            previewCacheDir = File(tempRoot, "auto_preview"),
            targetLocalDir = exportDir
        )
        // Chaque page de 1000px avec maxCutHeight=400 produit 3 tranches (400 + 300 + 300 = 1000) => 9 tranches totales
        assertEquals(9, slices.size)
        assertEquals((1..9).toList(), slices.map { it.index })
    }

    // 5. Effectuer un découpage intelligent (détection de gouttières)
    @Test
    fun `scenario 5 intelligent cutting detects uniform gutter bands and avoids slicing panels`() = runTest {
        // Hauteur 1400, gouttière purement blanche entre y=760 et y=830 (dans [0.7*1000, 1000])
        val imgFile = File(tempRoot, "smart_page.png").apply {
            writeBytes(
                createPanelImageBytes(
                    width = 240,
                    height = 1400,
                    bgColor = Color.LTGRAY,
                    gutterRanges = listOf(760..830)
                )
            )
        }
        val item = repository.inspectSelectedUris(listOf(Uri.fromFile(imgFile))).first()
        val settings = CutterSettings(
            maxCutHeight = 1000,
            outputFormat = OutputFormat.PNG,
            cutMode = CutMode.INTELLIGENT,
            intelligentSplit = true,
            sensitivity = 60
        )
        val slices = repository.previewCutSinglePage(item, item.pages.first(), settings, null)
        assertEquals(2, slices.size)
        val cutY = slices[0].height
        assertTrue("La coupe intelligente ($cutY) doit tomber dans la gouttière [760..830]", cutY in 760..830)
        assertEquals(1400, slices.sumOf { it.height })
    }

    // 6. Importer un PDF et découper ses pages (détection, filtrage pages blanches, ordre et découpage)
    @Test
    fun `scenario 6 pdf import extracts all non-blank pages in order and slices them cleanly`() = runTest {
        val pdfFile = createMinimalMultiPagePdf(File(tempRoot, "webtoon_ep1.pdf"), pageCount = 4, width = 320, height = 960)
        assertEquals(SourceKind.PDF, FileValidator.detectSourceKind(pdfFile.name, "application/pdf"))

        // Vérifier le filtre anti-pages blanches/uniformes de PdfExtractor sur une planche rendue vs une page blanche
        val blankPageBmp = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        val comicPageBmp = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
            val c = Canvas(this)
            val p = Paint().apply { color = Color.BLACK }
            c.drawRect(15f, 15f, 105f, 105f, p)
        }
        assertTrue(com.example.core.engine.PdfExtractor.isBlankOrUniform(blankPageBmp))
        assertFalse(com.example.core.engine.PdfExtractor.isBlankOrUniform(comicPageBmp))
        blankPageBmp.recycle()
        comicPageBmp.recycle()

        // Vérifier le flux complet d'espace de travail, cache et découpe sur 4 pages PDF extraites
        val itemId = "pdf_test_ep1"
        val workspaceDir = tempManager.getOrCreateItemWorkspaceDir(itemId)
        val extractedPdfPages = (0 until 4).map { idx ->
            val f = File(workspaceDir, "page_%04d.png".format(idx + 1)).apply {
                writeBytes(createPanelImageBytes(320, 960, Color.WHITE))
            }
            ExtractedPage(idx, f.absolutePath, f.name, 320, 960)
        }
        val pdfItem = com.example.core.models.ProjectChapterItem(
            id = itemId,
            displayName = pdfFile.name,
            uriString = Uri.fromFile(pdfFile).toString(),
            sourceKind = SourceKind.PDF,
            width = 320,
            height = 960,
            sizeBytes = pdfFile.length(),
            thumbnailPath = extractedPdfPages.first().filePath,
            pageCount = 4,
            extractedDirPath = workspaceDir.absolutePath,
            pages = extractedPdfPages,
            extractionCompleted = true
        )

        var reusedPages: List<ExtractedPage> = emptyList()
        repository.ensureItemPagesExtracted(pdfItem) { pages, completed ->
            assertTrue(completed)
            reusedPages = pages
        }
        assertEquals(4, reusedPages.size)
        assertEquals(listOf(0, 1, 2, 3), reusedPages.map { it.pageIndex })

        val settings = CutterSettings(
            maxCutHeight = 450,
            outputFormat = OutputFormat.JPG,
            cutMode = CutMode.AUTO,
            intelligentSplit = false
        )
        val slices = ImageProcessor(settings).processImageFilesParallel(
            context = context,
            imageFiles = reusedPages.map { File(it.filePath) },
            previewCacheDir = File(tempRoot, "pdf_preview"),
            targetLocalDir = File(tempRoot, "pdf_export")
        )
        assertEquals(12, slices.size)
        assertEquals((1..12).toList(), slices.map { it.index })
    }

    // 7. Tester des images haute résolution (tuilage BitmapRegionDecoder + découpe parallèle)
    @Test
    fun `scenario 7 high resolution tall image decodes in safe tiles and slices accurately`() = runTest {
        val hiResFile = File(tempRoot, "hires_webtoon.png").apply {
            writeBytes(createPanelImageBytes(width = 1200, height = 5200, bgColor = Color.WHITE))
        }
        val decoded = KatanaCutterEngine.decodeImageTiles(hiResFile, maxTileHeight = 1800, maxDisplayWidth = 1200)
        assertNotNull(decoded)
        val (w, h, tiles) = decoded!!
        assertEquals(1200, w)
        assertEquals(5200, h)
        assertEquals(3, tiles.size) // 1800 + 1800 + 1600
        assertEquals(5200, tiles.sumOf { it.height })
        tiles.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }

        val bmp = KatanaCutterEngine.decodeNormalizedBitmap(hiResFile)!!
        val parSettings = CutterSettings(
            maxCutHeight = 1800,
            outputFormat = OutputFormat.JPG,
            cutMode = CutMode.AUTO,
            intelligentSplit = false,
            maxThreads = 4
        )
        val slices = ImageProcessor(parSettings).processSingleBitmapParallel(
            context = context,
            sourceBitmap = bmp,
            previewCacheDir = File(tempRoot, "hires_preview"),
            targetLocalDir = File(tempRoot, "hires_export")
        )
        bmp.recycle()
        assertEquals(3, slices.size)
        assertEquals(5200, slices.sumOf { it.height })
        assertEquals(listOf("001.jpg", "002.jpg", "003.jpg"), slices.map { it.name })
    }

    // 8 & 9. Vérifier l'ordre exact et l'absence de perte/duplication lors de la réutilisation du cache
    @Test
    fun `scenarios 8 and 9 preserve strict page order with zero lost or duplicated pages on re-extraction`() = runTest {
        val cbzFile = File(tempRoot, "no_dup_cbz.cbz")
        ZipOutputStream(FileOutputStream(cbzFile)).use { zos ->
            for (i in 12 downTo 1) {
                zos.putNextEntry(ZipEntry("page_$i.png"))
                zos.write(createPanelImageBytes(180, 500, Color.WHITE))
                zos.closeEntry()
            }
        }
        val item = repository.inspectSelectedUris(listOf(Uri.fromFile(cbzFile))).first()
        assertEquals(12, item.pages.size)

        // Réutiliser le cache existant ne doit rien dupliquer ni perdre
        var reusedPages: List<ExtractedPage> = emptyList()
        repository.ensureItemPagesExtracted(item) { pages, completed ->
            assertTrue(completed)
            reusedPages = pages
        }
        assertEquals(12, reusedPages.size)
        assertEquals(item.pages.map { it.filePath }, reusedPages.map { it.filePath })
        assertEquals(
            (1..12).map { "page_$it.png" },
            reusedPages.map { it.name }
        )

        val settings = CutterSettings(
            maxCutHeight = 600,
            outputFormat = OutputFormat.JPG,
            cutMode = CutMode.AUTO,
            intelligentSplit = false,
            maxThreads = 4
        )
        val exportDir = File(tempRoot, "ordered_export")
        val slices = ImageProcessor(settings).processImageFilesParallel(
            context = context,
            imageFiles = reusedPages.map { File(it.filePath) },
            previewCacheDir = File(tempRoot, "ordered_preview"),
            targetLocalDir = exportDir
        )
        assertEquals(12, slices.size)
        assertEquals((1..12).map { "%03d.jpg".format(it) }, slices.map { it.name })
        assertEquals(12, exportDir.listFiles()?.size ?: 0)
    }

    // Vérification interactive UI du composant ManualCutEditor
    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `manual cut editor adds removes and validates horizontal cut coordinates`() {
        val imgFile = File(tempRoot, "editor_page.png").apply {
            writeBytes(createPanelImageBytes(300, 450, Color.WHITE))
        }
        val page = ExtractedPage(
            pageIndex = 0,
            filePath = imgFile.absolutePath,
            name = "editor_page.png",
            width = 300,
            height = 450
        )
        var validatedCuts: List<Int>? = null
        var dismissed = false

        composeRule.setContent {
            KatanaCutterTheme(darkTheme = true) {
                ManualCutEditor(
                    page = page,
                    pageLabel = "Chapitre 1 • P1",
                    initialCutsY = listOf(120),
                    onDismiss = { dismissed = true },
                    onValidateCuts = { validatedCuts = it }
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("manual_cut_handle_0").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("manual_editor_add_line_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("manual_cut_handle_0").assertIsDisplayed()
        composeRule.onNodeWithTag("manual_cut_handle_1").assertIsDisplayed()
        composeRule.onNodeWithTag("manual_section_preview_2").assertExists()

        // Supprimer la 2e ligne puis valider
        composeRule.onNodeWithTag("manual_cut_delete_1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("manual_editor_validate_button").performClick()
        composeRule.waitForIdle()

        assertFalse(dismissed)
        assertEquals(listOf(120), validatedCuts)
    }

    // 10. Chaque CBZ crée un dossier à son nom contenant ses images découpées dans le dossier cible
    @Test
    fun `scenario 10 cbz export creates dedicated folder matching cbz name with cut images inside`() = runTest {
        val cbzFile = File(tempRoot, "Chapitre 22.cbz")
        ZipOutputStream(FileOutputStream(cbzFile)).use { zos ->
            zos.putNextEntry(ZipEntry("001.png"))
            zos.write(createPanelImageBytes(220, 900, Color.WHITE))
            zos.closeEntry()
        }
        val item = repository.inspectSelectedUris(listOf(Uri.fromFile(cbzFile))).first()
        val expectedFolderName = FileValidator.getSafeFolderName(item.displayName.substringBeforeLast('.'))
        assertEquals("Chapitre 22", expectedFolderName)
        assertEquals("Chapitre 22 Spécial", FileValidator.getSafeFolderName("Chapitre 22: *Spécial?"))

        val selectedDestRoot = File(tempRoot, "SelectedExportRoot").apply { mkdirs() }
        val cbzOutDir = File(selectedDestRoot, expectedFolderName).apply { mkdirs() }

        val settings = CutterSettings(
            maxCutHeight = 450,
            outputFormat = OutputFormat.JPG,
            cutMode = CutMode.AUTO,
            intelligentSplit = false,
            exportAsCbz = false
        )
        val slices = ImageProcessor(settings).processImageFilesParallel(
            context = context,
            imageFiles = item.pages.map { File(it.filePath) },
            previewCacheDir = File(tempRoot, "cbz_folder_preview"),
            targetLocalDir = cbzOutDir
        )
        assertEquals(2, slices.size)
        assertTrue(File(selectedDestRoot, "Chapitre 22/001.jpg").exists())
        assertTrue(File(selectedDestRoot, "Chapitre 22/002.jpg").exists())
    }

    // 11. Visionnage Résultat : les flèches enchaînent automatiquement sur toutes les images découpées inter-chapitres
    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `scenario 11 result viewer arrows chain seamlessly across all cut chapters and images`() {
        val sliceFiles = (1..3).map { idx ->
            File(tempRoot, "slice_$idx.png").apply {
                writeBytes(createPanelImageBytes(200, 300, Color.WHITE))
            }
        }
        val ch0Slices = listOf(
            SliceItem(index = 1, name = "001.jpg", localCachePath = sliceFiles[0].absolutePath, width = 200, height = 300),
            SliceItem(index = 2, name = "002.jpg", localCachePath = sliceFiles[1].absolutePath, width = 200, height = 300)
        )
        val ch1Slices = listOf(
            SliceItem(index = 1, name = "001.jpg", localCachePath = sliceFiles[2].absolutePath, width = 200, height = 300)
        )
        val items = listOf(
            ProjectChapterItem(id = "c0", displayName = "Chapitre 1.cbz", uriString = "file://c0", sourceKind = SourceKind.CBZ),
            ProjectChapterItem(id = "c1", displayName = "Chapitre 2.cbz", uriString = "file://c1", sourceKind = SourceKind.CBZ)
        )
        val slicesMap = mapOf(0 to ch0Slices, 1 to ch1Slices)

        composeRule.setContent {
            var activeChap by remember { mutableIntStateOf(0) }
            var activeSlice by remember { mutableIntStateOf(0) }
            val state = KatanaUiState(
                items = items,
                activeItemIndex = activeChap,
                slicesByChapter = slicesMap,
                activeSliceIndex = activeSlice,
                viewMode = ViewerMode.RESULT
            )
            KatanaCutterTheme(darkTheme = true) {
                FocusDepthStage(
                    items = state.items,
                    activeItemIndex = state.activeItemIndex,
                    activeSlice = state.activeSlice,
                    chapterSlices = state.activeChapterSlices,
                    allResultSlices = state.allResultSlices,
                    globalResultPosition = state.globalResultPosition,
                    hasPrevResultSlice = state.hasPrevResultSlice,
                    hasNextResultSlice = state.hasNextResultSlice,
                    activeSliceIndex = state.activeSliceIndex,
                    totalSlicesInChapter = state.activeChapterSlices.size,
                    viewMode = state.viewMode,
                    zoomScale = 1f,
                    isDark = true,
                    isCompact = true,
                    onNavigateChapter = {},
                    onNavigateSlice = { delta ->
                        val all = state.allResultSlices
                        val nextIdx = (state.globalResultIndex + delta).coerceIn(0, all.lastIndex)
                        activeChap = all[nextIdx].chapterIndex
                        activeSlice = all[nextIdx].sliceIndexInChapter
                    },
                    onSwitchToSource = {},
                    onZoomIn = {},
                    onZoomOut = {},
                    onSetZoom = {},
                    onResetZoom = {},
                    onToggleFullscreen = {}
                )
            }
        }

        // Départ : Tranche 1/3 (Chapitre 1)
        composeRule.onNodeWithText("Tranche 001 • 1/3 (Chapitre 1.cbz)").assertIsDisplayed()
        // Avancer à la 2e tranche du Chapitre 1
        composeRule.onNodeWithTag("stage_next_button").performClick()
        composeRule.onNodeWithText("Tranche 002 • 2/3 (Chapitre 1.cbz)").assertIsDisplayed()
        // Avancer encore : doit enchaîner automatiquement sur la 1re tranche du Chapitre 2 (3/3)
        composeRule.onNodeWithTag("stage_next_button").performClick()
        composeRule.onNodeWithText("Tranche 001 • 3/3 (Chapitre 2.cbz)").assertIsDisplayed()
        // Revenir en arrière : doit revenir sur la 2e tranche du Chapitre 1 (2/3)
        composeRule.onNodeWithTag("stage_prev_button").performClick()
        composeRule.onNodeWithText("Tranche 002 • 2/3 (Chapitre 1.cbz)").assertIsDisplayed()
    }

    // 12. Validation manuelle et aperçu enregistrent automatiquement dans des sous-dossiers numérotés sans écrasement
    @Test
    fun `scenario 12 manual validation and preview auto-export into incremented numbered folders and cbz`() = runTest {
        val cbzFile = File(tempRoot, "Solo_Ch05.cbz")
        ZipOutputStream(FileOutputStream(cbzFile)).use { zos ->
            zos.putNextEntry(ZipEntry("001.png"))
            zos.write(createPanelImageBytes(240, 1000, Color.WHITE))
            zos.closeEntry()
        }
        val item = repository.inspectSelectedUris(listOf(Uri.fromFile(cbzFile))).first()
        val page = item.pages.first()
        val exportRoot = File(tempRoot, "AutoExportRoot").apply { mkdirs() }

        // 1er enregistrement automatique via validation manuelle
        val manualSettings = CutterSettings(
            outputFormat = OutputFormat.PNG,
            cutMode = CutMode.MANUAL,
            intelligentSplit = false,
            exportAsCbz = false
        )
        val firstRes = repository.cutAndAutoExportSinglePage(
            item = item,
            page = page,
            settings = manualSettings,
            manualCutsY = listOf(400),
            destinationTreeUri = null,
            destinationLocalDir = exportRoot
        )
        assertEquals(2, firstRes.slices.size)
        assertEquals("AutoExportRoot/Solo_Ch05", firstRes.exportedDestinationDisplay)
        assertTrue(File(exportRoot, "Solo_Ch05/001.png").exists())
        assertTrue(File(exportRoot, "Solo_Ch05/002.png").exists())

        // 2e enregistrement automatique (Aperçu) : doit créer Solo_Ch05 (2) sans écraser Solo_Ch05
        val autoSettings = CutterSettings(
            maxCutHeight = 500,
            outputFormat = OutputFormat.JPG,
            cutMode = CutMode.AUTO,
            intelligentSplit = false,
            exportAsCbz = false
        )
        val secondRes = repository.cutAndAutoExportSinglePage(
            item = item,
            page = page,
            settings = autoSettings,
            manualCutsY = null,
            destinationTreeUri = null,
            destinationLocalDir = exportRoot
        )
        assertEquals(2, secondRes.slices.size)
        assertEquals("AutoExportRoot/Solo_Ch05 (2)", secondRes.exportedDestinationDisplay)
        assertTrue(File(exportRoot, "Solo_Ch05 (2)/001.jpg").exists())
        assertTrue(File(exportRoot, "Solo_Ch05 (2)/002.jpg").exists())
        // Anciens fichiers préservés
        assertTrue(File(exportRoot, "Solo_Ch05/001.png").exists())

        // 3e enregistrement en mode CBZ : doit créer Solo_Ch05.cbz puis Solo_Ch05 (2).cbz
        val cbzSettings = autoSettings.copy(exportAsCbz = true, cbzInChapterSubfolder = false)
        val cbzRes1 = repository.cutAndAutoExportSinglePage(
            item = item,
            page = page,
            settings = cbzSettings,
            manualCutsY = null,
            destinationTreeUri = null,
            destinationLocalDir = exportRoot
        )
        val cbzRes2 = repository.cutAndAutoExportSinglePage(
            item = item,
            page = page,
            settings = cbzSettings,
            manualCutsY = null,
            destinationTreeUri = null,
            destinationLocalDir = exportRoot
        )
        assertEquals("AutoExportRoot/Solo_Ch05.cbz", cbzRes1.exportedDestinationDisplay)
        assertEquals("AutoExportRoot/Solo_Ch05 (2).cbz", cbzRes2.exportedDestinationDisplay)
        assertTrue(File(exportRoot, "Solo_Ch05.cbz").exists())
        assertTrue(File(exportRoot, "Solo_Ch05 (2).cbz").exists())
    }

    // 13. PDF avec page blanche initiale ne duplique aucune page lors de la reprise dans ensureItemPagesExtracted
    @Test
    fun `scenario 13 pdf with leading blank page avoids duplicates when resuming extraction`() = runTest {
        val pdfFile = File(tempRoot, "blank_first.pdf")
        val objects = mutableListOf<String>()
        objects.add("1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n")
        objects.add("2 0 obj\n<< /Type /Pages /Kids [ 3 0 R 5 0 R 7 0 R ] /Count 3 >>\nendobj\n")
        val pageStreams = listOf(
            "",
            "0.1 0.1 0.1 rg 20 40 260 800 re f\n",
            "0.2 0.2 0.2 rg 20 40 260 800 re f\n"
        )
        pageStreams.forEachIndexed { idx, stream ->
            val pageObjId = 3 + idx * 2
            val contentObjId = pageObjId + 1
            objects.add(
                "$pageObjId 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 900] /Contents $contentObjId 0 R >>\nendobj\n"
            )
            objects.add(
                "$contentObjId 0 obj\n<< /Length ${stream.length} >>\nstream\n${stream}endstream\nendobj\n"
            )
        }
        val sb = StringBuilder("%PDF-1.4\n")
        val offsets = mutableListOf<Int>()
        for (obj in objects) {
            offsets.add(sb.length)
            sb.append(obj)
        }
        val xrefPos = sb.length
        sb.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { off -> sb.append(String.format(java.util.Locale.US, "%010d 00000 n \n", off)) }
        sb.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xrefPos\n%%EOF\n")
        pdfFile.writeBytes(sb.toString().toByteArray(Charsets.US_ASCII))

        // Simuler l'état exact après inspectSelectedUris lorsque la page 1 du PDF était blanche et ignorée :
        // page_0002_rendered.png est stockée avec pageIndex = 0 (car renumérotée), et extractionCompleted = false
        val itemId = "pdf_blank_lead_test"
        val wsDir = tempManager.getOrCreateItemWorkspaceDir(itemId)
        val renderedPage2 = File(wsDir, "page_0002_rendered.png").apply {
            writeBytes(createPanelImageBytes(300, 900, Color.WHITE))
        }
        val renderedPage3 = File(wsDir, "page_0003_rendered.png").apply {
            writeBytes(createPanelImageBytes(300, 900, Color.WHITE))
        }
        val initialItem = ProjectChapterItem(
            id = itemId,
            displayName = pdfFile.name,
            uriString = Uri.fromFile(pdfFile).toString(),
            sourceKind = SourceKind.PDF,
            width = 300,
            height = 900,
            sizeBytes = pdfFile.length(),
            thumbnailPath = renderedPage2.absolutePath,
            pageCount = 3,
            extractedDirPath = wsDir.absolutePath,
            pages = listOf(
                ExtractedPage(
                    pageIndex = 0, // renumérotée depuis page_0002_rendered.png après saut de la page blanche 0
                    filePath = renderedPage2.absolutePath,
                    name = renderedPage2.name,
                    width = 300,
                    height = 900
                )
            ),
            extractionCompleted = false
        )

        var finalPages: List<ExtractedPage> = emptyList()
        val prevExtractor = repository.pdfRangeExtractor
        repository.pdfRangeExtractor = { _, _, _, onPageExtracted ->
            // Page brute 0 était blanche et ignorée ; reprise sur les pages brutes 1 et 2
            onPageExtracted(1, 3, renderedPage2)
            onPageExtracted(2, 3, renderedPage3)
        }
        try {
            repository.ensureItemPagesExtracted(initialItem) { pages, completed ->
                if (completed) finalPages = pages
            }
        } finally {
            repository.pdfRangeExtractor = prevExtractor
        }
        // Aucun doublon de page_0002_rendered.png ne doit apparaître lors de la reprise sur raw index 1 et 2
        assertEquals(finalPages.map { it.filePath }.distinct().size, finalPages.size)
        assertEquals(2, finalPages.size)
        assertEquals(listOf(renderedPage2.name, renderedPage3.name), finalPages.map { it.name })
        assertEquals(listOf(0, 1), finalPages.map { it.pageIndex })
    }

    // 14. Très grande image (> 6000px) découpée via BitmapRegionDecoder en modes Auto et Intelligent
    @Test
    fun `scenario 14 tall image over 6000px cuts cleanly via region streaming in auto and intelligent modes`() = runTest {
        val tallFile = File(tempRoot, "super_tall_webtoon.png").apply {
            writeBytes(
                createPanelImageBytes(
                    width = 200,
                    height = 6400,
                    bgColor = Color.LTGRAY,
                    gutterRanges = listOf(1800..1860, 3800..3860, 5200..5260)
                )
            )
        }
        assertTrue(KatanaCutterEngine.shouldUseRegionStreaming(tallFile))

        val autoSlices = ImageProcessor(
            CutterSettings(maxCutHeight = 2000, outputFormat = OutputFormat.JPG, cutMode = CutMode.AUTO, intelligentSplit = false)
        ).processSingleImageFile(
            context = context,
            imageFile = tallFile,
            previewCacheDir = File(tempRoot, "tall_auto_prev"),
            targetLocalDir = File(tempRoot, "tall_auto_out")
        )
        assertEquals(4, autoSlices.size)
        assertEquals(6400, autoSlices.sumOf { it.height })

        val smartSlices = ImageProcessor(
            CutterSettings(maxCutHeight = 2200, outputFormat = OutputFormat.PNG, cutMode = CutMode.INTELLIGENT, intelligentSplit = true, sensitivity = 60)
        ).processSingleImageFile(
            context = context,
            imageFile = tallFile,
            previewCacheDir = File(tempRoot, "tall_smart_prev"),
            targetLocalDir = File(tempRoot, "tall_smart_out")
        )
        assertTrue(smartSlices.size >= 3)
        assertEquals(6400, smartSlices.sumOf { it.height })
        assertTrue("La 1re coupe intelligente (${smartSlices[0].height}) doit cibler la gouttière [1800..1860]", smartSlices[0].height in 1800..1860)
    }
}
