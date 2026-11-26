package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.engine.CbzExtractor
import com.example.core.engine.FileValidator
import com.example.core.engine.ImageExporter
import com.example.core.engine.ImageGrouper
import com.example.core.engine.ImageProcessor
import com.example.core.engine.PdfExtractor
import com.example.core.models.CutterSettings
import com.example.core.models.DoublePageSplitMode
import com.example.core.models.NumberingStyle
import com.example.core.models.OutputFormat
import com.example.core.models.ProjectChapterItem
import com.example.core.models.SourceKind
import com.example.data.local.HistoryEntity
import com.example.data.local.KatanaDatabase
import com.example.data.local.ProfileEntity
import com.example.data.local.SavedProjectEntity
import com.example.data.preferences.SettingsDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CbzPdfExportAndPersistenceRobolectricTest {

    private lateinit var context: Context
    private lateinit var tempWorkDir: File
    private lateinit var db: KatanaDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempWorkDir = File(context.cacheDir, "test_work_${System.nanoTime()}").apply { mkdirs() }
        db = Room.inMemoryDatabaseBuilder(context, KatanaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
        tempWorkDir.deleteRecursively()
    }

    private fun createSolidPngBytes(width: Int, height: Int, color: Int): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(color)
        val paint = Paint().apply { this.color = Color.BLACK }
        canvas.drawRect(10f, 10f, (width - 10).toFloat(), (height - 10).toFloat(), paint)
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
        bmp.recycle()
        return baos.toByteArray()
    }

    @Test
    fun `cbz extractor extracts valid images in natural order and skips macosx and dotfiles`() {
        val cbzFile = File(tempWorkDir, "manga_ch1.cbz")
        ZipOutputStream(FileOutputStream(cbzFile)).use { zos ->
            zos.putNextEntry(ZipEntry("__MACOSX/._001.png"))
            zos.write(byteArrayOf(1, 2, 3))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry(".DS_Store"))
            zos.write(byteArrayOf(1, 2, 3))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("10.png"))
            zos.write(createSolidPngBytes(120, 200, Color.CYAN))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("2.png"))
            zos.write(createSolidPngBytes(120, 200, Color.MAGENTA))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("1.png"))
            zos.write(createSolidPngBytes(120, 200, Color.YELLOW))
            zos.closeEntry()
        }

        val outDir = File(tempWorkDir, "extracted_cbz")
        val extracted = CbzExtractor.extractFromFile(cbzFile, outDir)

        assertEquals(3, extracted.size)
        assertEquals(listOf("1.png", "2.png", "10.png"), extracted.map { it.name })
    }

    @Test
    fun `cbz extractor handles windows backslashes dot-slash prefixes jfif and extensionless images`() {
        val cbzFile = File(tempWorkDir, "windows_style.cbz")
        ZipOutputStream(FileOutputStream(cbzFile)).use { zos ->
            zos.putNextEntry(ZipEntry(".\\__MACOSX\\._ignored.png"))
            zos.write(byteArrayOf(1, 2, 3))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry(".\\1.png"))
            zos.write(createSolidPngBytes(100, 180, Color.RED))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("Chapitre 22\\2.jfif"))
            zos.write(createSolidPngBytes(100, 180, Color.GREEN))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("Chapitre 22\\003_no_ext"))
            zos.write(createSolidPngBytes(100, 180, Color.BLUE))
            zos.closeEntry()
        }

        val outDir = File(tempWorkDir, "extracted_win")
        val extracted = CbzExtractor.extractFromFile(cbzFile, outDir)

        assertEquals(3, extracted.size)
        assertEquals(listOf("1.png", "2.jfif", "003_no_ext"), extracted.map { it.name })
    }

    @Test
    fun `cbz extractor handles non-utf8 iso8859-1 entry names and extracts cover thumbnail from uri`() {
        val cbzFile = File(tempWorkDir, "accented_cp.cbz")
        ZipOutputStream(FileOutputStream(cbzFile), Charsets.ISO_8859_1).use { zos ->
            zos.putNextEntry(ZipEntry("Épisode 22/02_Début.png"))
            zos.write(createSolidPngBytes(120, 200, Color.CYAN))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("Épisode 22/01_Couverture.png"))
            zos.write(createSolidPngBytes(120, 200, Color.YELLOW))
            zos.closeEntry()
        }

        val outDir = File(tempWorkDir, "extracted_iso")
        val extracted = CbzExtractor.extractFromFile(cbzFile, outDir)
        assertEquals(2, extracted.size)
        assertEquals(listOf("01_Couverture.png", "02_Début.png"), extracted.map { it.name })

        val thumbFile = File(tempWorkDir, "thumb_cover.jpg")
        val thumbResult = CbzExtractor.extractCoverThumbnail(context, android.net.Uri.fromFile(cbzFile), thumbFile)
        assertNotNull(thumbResult)
        assertTrue(thumbFile.exists() && thumbFile.length() > 0L)
    }

    @Test
    fun `cbz extractor throws clear diagnostic error on rar renamed as cbz`() {
        val fakeCbz = File(tempWorkDir, "renamed_cbr.cbz")
        fakeCbz.writeBytes(byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00))

        var message: String? = null
        try {
            CbzExtractor.extractFromFile(fakeCbz, File(tempWorkDir, "out_rar"))
        } catch (e: IllegalStateException) {
            message = e.message
        }
        assertNotNull(message)
        assertTrue(message!!.contains("RAR"))
    }

    @Test
    fun `image grouper enforces maxHeightPerGroup cap to stay below canvas limits`() {
        val pagesDir = File(tempWorkDir, "tall_pages").apply { mkdirs() }
        val p1 = File(pagesDir, "1.png").apply { writeBytes(createSolidPngBytes(200, 1200, Color.RED)) }
        val p2 = File(pagesDir, "2.png").apply { writeBytes(createSolidPngBytes(200, 1200, Color.GREEN)) }
        val p3 = File(pagesDir, "3.png").apply { writeBytes(createSolidPngBytes(200, 1200, Color.BLUE)) }

        val groups = ImageGrouper.partitionIntoStitchedGroups(
            files = listOf(p1, p2, p3),
            maxPixelsPerGroup = 100_000_000L,
            maxHeightPerGroup = 2500
        )
        assertEquals(2, groups.size)
        assertEquals(listOf("1.png", "2.png"), groups[0].map { it.name })
        assertEquals(listOf("3.png"), groups[1].map { it.name })
    }

    @Test
    fun `image grouper preserves subfolder chapter order instead of interleaving identically named pages`() {
        val ch1 = File(tempWorkDir, "ordered/Chapitre 1").apply { mkdirs() }
        val ch2 = File(tempWorkDir, "ordered/Chapitre 2").apply { mkdirs() }
        val c1p1 = File(ch1, "001.png").apply { writeBytes(createSolidPngBytes(100, 100, Color.RED)) }
        val c1p2 = File(ch1, "002.png").apply { writeBytes(createSolidPngBytes(100, 100, Color.GREEN)) }
        val c2p1 = File(ch2, "001.png").apply { writeBytes(createSolidPngBytes(100, 100, Color.BLUE)) }
        val c2p2 = File(ch2, "002.png").apply { writeBytes(createSolidPngBytes(100, 100, Color.YELLOW)) }

        val groups = ImageGrouper.partitionIntoStitchedGroups(
            files = listOf(c2p2, c1p2, c2p1, c1p1),
            maxPixelsPerGroup = 10_000_000L
        )
        assertEquals(1, groups.size)
        assertEquals(
            listOf("Chapitre 1/001.png", "Chapitre 1/002.png", "Chapitre 2/001.png", "Chapitre 2/002.png"),
            groups[0].map { "${it.parentFile?.name}/${it.name}" }
        )
    }

    @Test
    fun `cbz extractor extracts nested cbz archives with colliding names in distinct subdirectories`() {
        val sub1Bytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("001.png"))
                zos.write(createSolidPngBytes(80, 100, Color.RED))
                zos.closeEntry()
            }
            baos.toByteArray()
        }
        val sub2Bytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("001.png"))
                zos.write(createSolidPngBytes(80, 100, Color.BLUE))
                zos.closeEntry()
            }
            baos.toByteArray()
        }
        val tomeCbz = File(tempWorkDir, "tome_nested.cbz")
        ZipOutputStream(FileOutputStream(tomeCbz)).use { zos ->
            zos.putNextEntry(ZipEntry("Tome1/ch1.cbz"))
            zos.write(sub1Bytes)
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("Tome2/ch1.cbz"))
            zos.write(sub2Bytes)
            zos.closeEntry()
        }

        val extracted = CbzExtractor.extractFromFile(tomeCbz, File(tempWorkDir, "nested_out"))
        assertEquals(2, extracted.size)
    }

    @Test
    fun `pdf blank page filter distinguishes white uniform and textured pages`() {
        val whiteBmp = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        val uniformGrayBmp = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.DKGRAY)
        }
        val panelBmp = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        panelBmp.eraseColor(Color.WHITE)
        for (y in 20 until 80) {
            for (x in 20 until 80) {
                panelBmp.setPixel(x, y, Color.BLACK)
            }
        }

        assertTrue(PdfExtractor.isBlankOrUniform(whiteBmp))
        assertTrue(PdfExtractor.isBlankOrUniform(uniformGrayBmp))
        assertFalse(PdfExtractor.isBlankOrUniform(panelBmp))

        whiteBmp.recycle()
        uniformGrayBmp.recycle()
        panelBmp.recycle()
    }

    @Test
    fun `pdf validation detects pdf extension and rejects missing file`() {
        assertEquals(SourceKind.PDF, FileValidator.detectSourceKind("Tome_01.pdf", "application/pdf"))
        val missingFile = File(tempWorkDir, "does_not_exist.pdf")
        var threw = false
        try {
            PdfExtractor.extractFromFile(missingFile, File(tempWorkDir, "pdf_out"))
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("extractFromFile doit lever IllegalArgumentException si le PDF est introuvable", threw)
    }

    @Test
    fun `image grouper stitches pages and processor exports all formats and numbering styles`() {
        val pagesDir = File(tempWorkDir, "pages").apply { mkdirs() }
        val p1 = File(pagesDir, "1.png").apply { writeBytes(createSolidPngBytes(140, 350, Color.RED)) }
        val p2 = File(pagesDir, "2.png").apply { writeBytes(createSolidPngBytes(140, 350, Color.BLUE)) }

        val groups = ImageGrouper.partitionIntoStitchedGroups(listOf(p2, p1), maxPixelsPerGroup = 1_000_000L)
        assertEquals(1, groups.size)
        assertEquals(listOf("1.png", "2.png"), groups[0].map { it.name })

        val stitched = ImageGrouper.stitchGroup(groups[0])
        assertNotNull(stitched)
        assertEquals(140, stitched!!.width)
        assertEquals(700, stitched.height)

        // Vérifier tous les styles de numérotation
        assertEquals("1.jpg", ImageExporter.formatSliceFilename(1, NumberingStyle.ONE, OutputFormat.JPG))
        assertEquals("05.png", ImageExporter.formatSliceFilename(5, NumberingStyle.TWO, OutputFormat.PNG))
        assertEquals("007.webp", ImageExporter.formatSliceFilename(7, NumberingStyle.THREE, OutputFormat.WEBP))
        assertEquals("page-003.jpg", ImageExporter.formatSliceFilename(3, NumberingStyle.PAGE_DASH, OutputFormat.JPG))
        assertEquals("page_012.png", ImageExporter.formatSliceFilename(12, NumberingStyle.PAGE_UNDER, OutputFormat.PNG))

        // Découper et exporter physiquement en PNG, JPG, WEBP
        for (format in OutputFormat.entries) {
            val previewDir = File(tempWorkDir, "preview_${format.extension}")
            val exportDir = File(tempWorkDir, "export_${format.extension}")
            val processor = ImageProcessor(
                CutterSettings(
                    maxCutHeight = 300,
                    outputFormat = format,
                    imageQuality = 90,
                    numberingStyle = NumberingStyle.THREE,
                    intelligentSplit = false
                )
            )
            val slices = processor.processSingleBitmap(
                context = context,
                sourceBitmap = stitched,
                previewCacheDir = previewDir,
                startIndex = 1,
                targetLocalDir = exportDir
            )
            assertEquals(3, slices.size)
            for (slice in slices) {
                val exportedPath = requireNotNull(slice.exportedUriString)
                val exportedFile = File(exportedPath)
                assertTrue("Fichier exporté manquant : ${exportedFile.name}", exportedFile.exists() && exportedFile.length() > 0)
            }
        }
        stitched.recycle()
    }

    @Test
    fun `room database persists projects history and profiles and datastore saves settings`() = runTest {
        // 1. Profils par défaut + profil personnalisé
        val profileDao = db.profileDao()
        KatanaDatabase.ensureDefaultProfiles(profileDao)
        val seededProfiles = profileDao.observeProfiles().first()
        assertEquals(3, seededProfiles.size)

        val customSettings = CutterSettings(maxCutHeight = 1600, outputFormat = OutputFormat.WEBP, imageQuality = 85)
        profileDao.upsert(
            ProfileEntity(
                name = "custom_test",
                displayName = "Test Webtoon",
                isBuiltIn = false,
                settingsJson = Json.encodeToString(customSettings)
            )
        )
        assertEquals(4, profileDao.observeProfiles().first().size)
        profileDao.deleteCustom("custom_test")
        assertEquals(3, profileDao.observeProfiles().first().size)

        // 2. Projets sauvegardés
        val projectDao = db.projectDao()
        val sampleItems = listOf(
            ProjectChapterItem(
                id = "chap-1",
                displayName = "Chapitre_01.cbz",
                uriString = "content://test/chapitre_01.cbz",
                sourceKind = SourceKind.CBZ,
                sizeBytes = 102400L
            )
        )
        val projId = projectDao.upsert(
            SavedProjectEntity(
                name = "Solo Leveling T1",
                createdAtMillis = 1000L,
                updatedAtMillis = 2000L,
                itemsJson = Json.encodeToString(sampleItems),
                totalSlicesGenerated = 18,
                lastExportUri = null
            )
        )
        val loadedProjects = projectDao.observeProjects().first()
        assertEquals(1, loadedProjects.size)
        assertEquals("Solo Leveling T1", loadedProjects.first().name)
        projectDao.deleteById(projId)
        assertTrue(projectDao.observeProjects().first().isEmpty())

        // 3. Historique
        val historyDao = db.historyDao()
        historyDao.insert(
            HistoryEntity(
                projectName = "Chapitre_01.cbz",
                timestampLabel = "19/11/2026 04:00",
                createdAtMillis = 5000L,
                sourceSummary = "1 fichier(s)",
                destinationDisplay = "Exports/Manga",
                pagesProcessed = 24,
                slicesCreated = 31,
                status = "Succès",
                executionTimeSeconds = 1.85
            )
        )
        assertEquals(1, historyDao.observeHistory().first().size)
        historyDao.clearAll()
        assertTrue(historyDao.observeHistory().first().isEmpty())

        // 4. DataStore (incluant options CBZ, doubles pages et threads parallèles)
        val store = SettingsDataStore(context)
        val modified = CutterSettings(
            maxCutHeight = 3000,
            imageQuality = 95,
            outputFormat = OutputFormat.PNG,
            numberingStyle = NumberingStyle.PAGE_DASH,
            darkTheme = false,
            enableGrouping = false,
            maxThreads = 4,
            exportAsCbz = true,
            cbzInChapterSubfolder = true,
            doublePageSplitMode = DoublePageSplitMode.RTL
        )
        store.saveSettings(modified)
        val reloaded = store.settingsFlow.first()
        assertEquals(3000, reloaded.maxCutHeight)
        assertEquals(OutputFormat.PNG, reloaded.outputFormat)
        assertEquals(NumberingStyle.PAGE_DASH, reloaded.numberingStyle)
        assertFalse(reloaded.darkTheme)
        assertFalse(reloaded.enableGrouping)
        assertEquals(4, reloaded.maxThreads)
        assertTrue(reloaded.exportAsCbz)
        assertTrue(reloaded.cbzInChapterSubfolder)
        assertEquals(DoublePageSplitMode.RTL, reloaded.doublePageSplitMode)

        val reset = store.resetSettings()
        assertEquals(2200, reset.maxCutHeight)
        assertTrue(reset.darkTheme)
        assertFalse(reset.exportAsCbz)
        assertEquals(DoublePageSplitMode.OFF, reset.doublePageSplitMode)
    }

    @Test
    fun `parallel bitmap and file processing matches sequential order and exports valid cbz archive`() = runTest {
        val pagesDir = File(tempWorkDir, "par_pages").apply { mkdirs() }
        val p1 = File(pagesDir, "001.png").apply { writeBytes(createSolidPngBytes(140, 520, Color.RED)) }
        val p2 = File(pagesDir, "002.png").apply { writeBytes(createSolidPngBytes(140, 520, Color.BLUE)) }
        val p3 = File(pagesDir, "003.png").apply { writeBytes(createSolidPngBytes(140, 520, Color.GREEN)) }

        val stitched = ImageGrouper.stitchGroup(listOf(p1, p2, p3))!!

        // 1. Comparer séquentiel vs parallèle sur Bitmap unique
        val seqSettings = CutterSettings(
            maxCutHeight = 350,
            outputFormat = OutputFormat.JPG,
            imageQuality = 88,
            numberingStyle = NumberingStyle.THREE,
            intelligentSplit = false,
            maxThreads = 1
        )
        val parSettings = seqSettings.copy(maxThreads = 4)

        val seqSlices = ImageProcessor(seqSettings).processSingleBitmap(
            context = context,
            sourceBitmap = stitched,
            previewCacheDir = File(tempWorkDir, "seq_preview"),
            targetLocalDir = File(tempWorkDir, "seq_export")
        )
        val parSlices = ImageProcessor(parSettings).processSingleBitmapParallel(
            context = context,
            sourceBitmap = stitched,
            previewCacheDir = File(tempWorkDir, "par_preview"),
            targetLocalDir = File(tempWorkDir, "par_export")
        )
        stitched.recycle()

        assertEquals(seqSlices.map { it.name }, parSlices.map { it.name })
        assertEquals(seqSlices.map { it.height }, parSlices.map { it.height })

        // 2. Exporter directement une liste de pages en parallèle dans une archive .cbz
        val cbzExportDir = File(tempWorkDir, "cbz_export_out")
        val tempCbzFile = File(tempWorkDir, "tmp_archive/Chapitre_01.cbz")
        val cbzWriter = ImageExporter.CbzArchiveWriter(
            context = context,
            archiveFilename = "Chapitre_01.cbz",
            tempCbzFile = tempCbzFile,
            targetLocalDir = cbzExportDir
        )
        val cbzSlices = try {
            ImageProcessor(parSettings).processImageFilesParallel(
                context = context,
                imageFiles = listOf(p1, p2, p3),
                previewCacheDir = File(tempWorkDir, "cbz_preview"),
                cbzWriter = cbzWriter
            )
        } finally {
            cbzWriter.close()
        }

        val finalCbzPath = cbzWriter.finishAndExport()
        val finalCbzFile = File(finalCbzPath)
        assertTrue("Archive CBZ non créée", finalCbzFile.exists() && finalCbzFile.length() > 0L)
        assertEquals(6, cbzSlices.size)

        ZipFile(finalCbzFile).use { zip ->
            val entries = zip.entries().asSequence().map { it.name }.toList()
            assertEquals(listOf("001.jpg", "002.jpg", "003.jpg", "004.jpg", "005.jpg", "006.jpg"), entries)
        }

        val reExtracted = CbzExtractor.extractFromFile(finalCbzFile, File(tempWorkDir, "cbz_reextract"))
        assertEquals(6, reExtracted.size)
    }

    @Test
    fun `unique numbered folders and cbz names increment cleanly case-insensitively without overwriting`() {
        val exportRoot = File(tempWorkDir, "NumberedExports").apply { mkdirs() }

        // Simuler un dossier déjà existant avec casse différente
        File(exportRoot, "chapitre 22").mkdirs()

        val dir2 = ImageExporter.prepareUniqueLocalSubdir(exportRoot, "Chapitre 22")
        val dir3 = ImageExporter.prepareUniqueLocalSubdir(exportRoot, "Chapitre 22")
        assertEquals("Chapitre 22 (2)", dir2.name)
        assertEquals("Chapitre 22 (3)", dir3.name)
        assertTrue(dir2.exists() && dir3.exists())

        // Vérifier également la création via DocumentFile.fromFile
        val rootDoc = androidx.documentfile.provider.DocumentFile.fromFile(exportRoot)
        val dir4 = ImageExporter.prepareUniqueSafSubdir(rootDoc, "Chapitre 22")
        assertEquals("Chapitre 22 (4)", dir4.name)

        // Vérifier les noms CBZ uniques
        val existingCbz = mutableSetOf("chapitre 22.cbz")
        val cbz2 = ImageExporter.resolveUniqueCbzFilename(existingCbz, "Chapitre 22")
        val cbz3 = ImageExporter.resolveUniqueCbzFilename(existingCbz, "Chapitre 22")
        assertEquals("Chapitre 22 (2).cbz", cbz2)
        assertEquals("Chapitre 22 (3).cbz", cbz3)
    }

    @Test
    fun `settings datastore atomic updateSettings preserves concurrent fields`() = runTest {
        val store = SettingsDataStore(context)
        store.resetSettings()

        store.updateSettings {
            it.copy(defaultExportTreeUri = "content://tree/manga_out", defaultExportDisplayName = "MangaOut")
        }
        store.updateSettings {
            it.copy(cutMode = com.example.core.models.CutMode.MANUAL, intelligentSplit = false)
        }

        val reloaded = store.settingsFlow.first()
        assertEquals("content://tree/manga_out", reloaded.defaultExportTreeUri)
        assertEquals("MangaOut", reloaded.defaultExportDisplayName)
        assertEquals(com.example.core.models.CutMode.MANUAL, reloaded.cutMode)
    }

    @Test
    fun `image grouper splits groups when page widths diverge significantly`() {
        val dir = File(tempWorkDir, "mixed_widths").apply { mkdirs() }
        val spreadCover = File(dir, "001_cover.png").apply { writeBytes(createSolidPngBytes(1200, 600, Color.BLACK)) }
        val strip1 = File(dir, "002_strip.png").apply { writeBytes(createSolidPngBytes(600, 1000, Color.BLACK)) }
        val strip2 = File(dir, "003_strip.png").apply { writeBytes(createSolidPngBytes(600, 1000, Color.BLACK)) }

        val groups = ImageGrouper.partitionIntoStitchedGroups(
            files = listOf(spreadCover, strip1, strip2),
            maxPixelsPerGroup = 50_000_000L
        )
        assertEquals(2, groups.size)
        assertEquals(listOf("001_cover.png"), groups[0].map { it.name })
        assertEquals(listOf("002_strip.png", "003_strip.png"), groups[1].map { it.name })
    }

    @Test
    fun `pdf blank filter preserves sparse thin line art page`() {
        val sparseLineArt = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888)
        sparseLineArt.eraseColor(Color.WHITE)
        val canvas = Canvas(sparseLineArt)
        val paint = Paint().apply {
            color = Color.BLACK
            strokeWidth = 2f
            style = Paint.Style.STROKE
        }
        // Cadre fin et bulle de texte légers sur fond blanc
        canvas.drawRect(30f, 30f, 370f, 570f, paint)
        canvas.drawOval(110f, 90f, 290f, 170f, paint)

        assertFalse("Une planche avec des traits fins ne doit pas être considérée comme blanche", PdfExtractor.isBlankOrUniform(sparseLineArt))
        sparseLineArt.recycle()
    }

    @Test
    fun `cbz extractor logs and skips single corrupt entry without aborting valid pages`() {
        val cbzFile = File(tempWorkDir, "partial_corrupt.cbz")
        val png1 = createSolidPngBytes(120, 200, Color.CYAN)
        // Charge utile mixte (~4 Ko) compressée en DEFLATE pour corrompre uniquement l'entrée 002
        val fakePayload2 = ByteArray(8192) { idx ->
            if (idx % 5 == 0) 0 else ((idx * 37 + (idx ushr 3)) and 0xFF).toByte()
        }
        val png3 = createSolidPngBytes(120, 200, Color.MAGENTA)
        ZipOutputStream(FileOutputStream(cbzFile)).use { zos ->
            zos.putNextEntry(ZipEntry("001.png"))
            zos.write(png1)
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("CORRUPT_MARKER_002.png"))
            zos.write(fakePayload2)
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("003.png"))
            zos.write(png3)
            zos.closeEntry()
        }

        // Corrompre uniquement l'intérieur du flux DEFLATE de la 2e entrée (sans toucher au répertoire central)
        val raw = cbzFile.readBytes()
        val markerBytes = "CORRUPT_MARKER_002.png".toByteArray(Charsets.US_ASCII)
        val localIdx = raw.indices.firstOrNull { start ->
            start >= 30 &&
                start + markerBytes.size < raw.size &&
                markerBytes.indices.all { j -> raw[start + j] == markerBytes[j] }
        } ?: -1
        assertTrue(localIdx >= 30)
        val extraLen = (raw[localIdx - 2].toInt() and 0xFF) or ((raw[localIdx - 1].toInt() and 0xFF) shl 8)
        val payloadFlipOffset = localIdx + markerBytes.size + extraLen + 8
        for (i in 0 until 64) {
            raw[payloadFlipOffset + i] = (raw[payloadFlipOffset + i].toInt() xor 0xFF).toByte()
        }
        cbzFile.writeBytes(raw)

        val extracted = CbzExtractor.extractFromFile(cbzFile, File(tempWorkDir, "out_partial"))
        assertEquals(listOf("001.png", "003.png"), extracted.map { it.name })
    }
}
