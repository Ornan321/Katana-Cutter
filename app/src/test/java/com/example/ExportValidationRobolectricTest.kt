package com.example

import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import androidx.documentfile.provider.DocumentFile
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.engine.CbzExtractor
import com.example.core.engine.ImageExporter
import com.example.core.engine.ImageGrouper
import com.example.core.engine.ImageProcessor
import com.example.core.models.CutMode
import com.example.core.models.CutterSettings
import com.example.core.models.DoublePageSplitMode
import com.example.core.models.ExtractedPage
import com.example.core.models.NumberingStyle
import com.example.core.models.OutputFormat
import com.example.core.models.ProjectChapterItem
import com.example.core.models.SourceKind
import com.example.core.models.TaskPhase
import com.example.data.local.KatanaDatabase
import com.example.data.preferences.SettingsDataStore
import com.example.data.repository.KatanaRepository
import com.example.data.services.KatanaLogger
import com.example.data.services.TempManager
import com.example.workers.KatanaBatchExporter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExportValidationRobolectricTest {

    private lateinit var context: Context
    private lateinit var tempRoot: File
    private lateinit var db: KatanaDatabase
    private lateinit var tempManager: TempManager
    private lateinit var logger: KatanaLogger
    private lateinit var repository: KatanaRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempRoot = File(context.cacheDir, "export_validation_${System.nanoTime()}").apply { mkdirs() }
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

    // -------------------------------------------------------------------------
    // Helpers de génération d'images réelles & archives CBZ
    // -------------------------------------------------------------------------

    private fun createTexturedBitmap(
        width: Int,
        height: Int,
        transparentTopBandHeight: Int = 0
    ): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        if (transparentTopBandHeight > 0) {
            bmp.eraseColor(Color.TRANSPARENT)
        } else {
            bmp.eraseColor(Color.WHITE)
        }
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val startY = transparentTopBandHeight.coerceIn(0, height)
        var y = startY
        var row = 0
        while (y < height) {
            val nextY = (y + 12).coerceAtMost(height)
            var x = 0
            var col = 0
            while (x < width) {
                val nextX = (x + 12).coerceAtMost(width)
                val r = ((row * 37 + col * 19) % 210) + 20
                val g = ((row * 17 + col * 43) % 210) + 20
                val b = ((row * 53 + col * 29) % 210) + 20
                paint.color = Color.argb(255, r, g, b)
                canvas.drawRect(x.toFloat(), y.toFloat(), nextX.toFloat(), nextY.toFloat(), paint)
                col++
                x += 12
            }
            // Traits fins diagonaux pour solliciter la quantification JPEG/WEBP
            paint.color = Color.BLACK
            paint.strokeWidth = 1.5f
            canvas.drawLine(0f, y.toFloat(), width.toFloat(), nextY.toFloat(), paint)
            row++
            y += 12
        }
        bmp.setHasAlpha(transparentTopBandHeight > 0)
        return bmp
    }

    private fun savePngFile(target: File, bitmap: Bitmap): File {
        target.parentFile?.mkdirs()
        FileOutputStream(target).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        return target
    }

    private fun encodePngBytes(bitmap: Bitmap): ByteArray {
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, baos)
        return baos.toByteArray()
    }

    private fun createCbzArchive(targetCbz: File, pages: List<Pair<String, Bitmap>>): File {
        targetCbz.parentFile?.mkdirs()
        ZipOutputStream(FileOutputStream(targetCbz)).use { zos ->
            for ((name, bmp) in pages) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(encodePngBytes(bmp))
                zos.closeEntry()
            }
        }
        return targetCbz
    }

    private fun readHeader(file: File, count: Int = 16): ByteArray =
        file.inputStream().use { input ->
            val buf = ByteArray(count)
            val read = input.read(buf)
            if (read <= 0) ByteArray(0) else buf.copyOf(read)
        }

    // -------------------------------------------------------------------------
    // Test 1 : Exportation JPG (en-tête JPEG, fond blanc sur alpha, qualité)
    // -------------------------------------------------------------------------
    @Test
    fun `test 01 jpg export writes real jpeg signature flattens alpha to white and reflects quality`() {
        val src = createTexturedBitmap(width = 360, height = 640, transparentTopBandHeight = 160)
        val previewHigh = File(tempRoot, "preview_jpg_95")
        val exportHigh = File(tempRoot, "export_jpg_95")
        val previewLow = File(tempRoot, "preview_jpg_45")
        val exportLow = File(tempRoot, "export_jpg_45")

        val slice95 = ImageExporter.saveSlice(
            context = context,
            bitmap = src,
            index = 1,
            format = OutputFormat.JPG,
            quality = 95,
            numberingStyle = NumberingStyle.THREE,
            previewCacheDir = previewHigh,
            targetLocalDir = exportHigh
        )
        val slice45 = ImageExporter.saveSlice(
            context = context,
            bitmap = src,
            index = 1,
            format = OutputFormat.JPG,
            quality = 45,
            numberingStyle = NumberingStyle.THREE,
            previewCacheDir = previewLow,
            targetLocalDir = exportLow
        )
        src.recycle()

        val file95 = File(requireNotNull(slice95.exportedUriString))
        val file45 = File(requireNotNull(slice45.exportedUriString))

        assertTrue("001.jpg doit exister", file95.exists())
        assertTrue("Signature JPEG invalide (FF D8 FF attendu)", ImageExporter.verifyImageFileSignature(file95, OutputFormat.JPG))
        assertTrue("Signature JPEG Q45 invalide", ImageExporter.verifyImageFileSignature(file45, OutputFormat.JPG))
        assertTrue("La qualité 95 (${file95.length()}B) doit produire un fichier plus volumineux que la qualité 45 (${file45.length()}B)", file95.length() > file45.length())

        val decoded = BitmapFactory.decodeFile(file95.absolutePath)
        assertNotNull("Le JPEG exporté doit être décodable", decoded)
        assertEquals(360, decoded!!.width)
        assertEquals(640, decoded.height)

        // Vérifier que la zone transparente du haut a été aplatie sur fond BLANC (et non noir)
        val topLeftPixel = decoded.getPixel(20, 20)
        assertTrue("R doit être proche de 255, lu=${Color.red(topLeftPixel)}", Color.red(topLeftPixel) >= 248)
        assertTrue("G doit être proche de 255, lu=${Color.green(topLeftPixel)}", Color.green(topLeftPixel) >= 248)
        assertTrue("B doit être proche de 255, lu=${Color.blue(topLeftPixel)}", Color.blue(topLeftPixel) >= 248)
        decoded.recycle()
    }

    // -------------------------------------------------------------------------
    // Test 2 : Exportation PNG avec conservation de la transparence (unitaire & groupé)
    // -------------------------------------------------------------------------
    @Test
    fun `test 02 png export writes real png signature and preserves alpha transparency single and grouped`() = runTest {
        val p1Bmp = createTexturedBitmap(width = 240, height = 360, transparentTopBandHeight = 120)
        val p2Bmp = createTexturedBitmap(width = 240, height = 360, transparentTopBandHeight = 80)

        val workDir = File(tempRoot, "png_sources").apply { mkdirs() }
        val p1File = savePngFile(File(workDir, "001.png"), p1Bmp)
        val p2File = savePngFile(File(workDir, "002.png"), p2Bmp)

        // 2a. Export PNG page unique via ImageProcessor
        val singlePreview = File(tempRoot, "png_single_prev")
        val singleExport = File(tempRoot, "png_single_out")
        val singleSlices = ImageProcessor(
            CutterSettings(
                maxCutHeight = 500,
                outputFormat = OutputFormat.PNG,
                cutMode = CutMode.AUTO,
                intelligentSplit = false,
                marginCrop = false
            )
        ).processSingleImageFile(
            context = context,
            imageFile = p1File,
            previewCacheDir = singlePreview,
            startIndex = 1,
            targetLocalDir = singleExport
        )
        assertEquals(1, singleSlices.size)
        val singleOutFile = File(requireNotNull(singleSlices.first().exportedUriString))
        assertTrue(ImageExporter.verifyImageFileSignature(singleOutFile, OutputFormat.PNG))

        val decodedSingle = BitmapFactory.decodeFile(
            singleOutFile.absolutePath,
            BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        )!!
        assertEquals("Alpha transparent en haut doit rester à 0", 0, Color.alpha(decodedSingle.getPixel(30, 30)))
        assertEquals("Zone opaque en bas doit rester à 255", 255, Color.alpha(decodedSingle.getPixel(30, 240)))
        decodedSingle.recycle()

        // 2b. Export PNG groupé (stitchGroup + KatanaBatchExporter)
        val stitched = ImageGrouper.stitchGroup(listOf(p1File, p2File), preserveTransparency = true)!!
        assertEquals(0, Color.alpha(stitched.getPixel(30, 30)))
        assertEquals(255, Color.alpha(stitched.getPixel(30, 240)))
        assertEquals(0, Color.alpha(stitched.getPixel(30, 360 + 20)))
        stitched.recycle()

        val cbzInput = createCbzArchive(
            File(tempRoot, "Chapitre_Alpha.cbz"),
            listOf("001.png" to p1Bmp, "002.png" to p2Bmp)
        )
        p1Bmp.recycle()
        p2Bmp.recycle()

        val items = repository.inspectSelectedUris(listOf(Uri.fromFile(cbzInput)))
        val exportRoot = File(tempRoot, "png_grouped_batch_out")
        val batchOutcome = KatanaBatchExporter.runJob(
            context = context,
            repository = repository,
            items = items,
            destinationTreeUri = null,
            destinationLocalDir = exportRoot.absolutePath,
            settingsOverride = CutterSettings(
                maxCutHeight = 400,
                outputFormat = OutputFormat.PNG,
                enableGrouping = true,
                cutMode = CutMode.AUTO,
                intelligentSplit = false,
                marginCrop = false,
                exportAsCbz = false
            )
        )
        assertTrue(batchOutcome is KatanaBatchExporter.BatchOutcome.Success)
        val outFiles = File(exportRoot, "Chapitre_Alpha").listFiles()!!.sortedBy { it.name }
        assertTrue(outFiles.isNotEmpty())
        val firstBatchPng = outFiles.first()
        assertTrue(ImageExporter.verifyImageFileSignature(firstBatchPng, OutputFormat.PNG))
        val decodedGrouped = BitmapFactory.decodeFile(
            firstBatchPng.absolutePath,
            BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        )!!
        assertEquals("Le regroupement PNG ne doit pas aplatir la transparence", 0, Color.alpha(decodedGrouped.getPixel(30, 30)))
        assertEquals(255, Color.alpha(decodedGrouped.getPixel(30, 240)))
        decodedGrouped.recycle()
    }

    // -------------------------------------------------------------------------
    // Test 3 : Exportation WEBP (signature RIFF WEBP, qualité, décodage)
    // -------------------------------------------------------------------------
    @Test
    fun `test 03 webp export writes real riff webp signature honors quality and decodes`() {
        val src = createTexturedBitmap(width = 360, height = 640, transparentTopBandHeight = 0)
        val slice95 = ImageExporter.saveSlice(
            context = context,
            bitmap = src,
            index = 1,
            format = OutputFormat.WEBP,
            quality = 95,
            numberingStyle = NumberingStyle.THREE,
            previewCacheDir = File(tempRoot, "prev_webp_95"),
            targetLocalDir = File(tempRoot, "out_webp_95")
        )
        val slice40 = ImageExporter.saveSlice(
            context = context,
            bitmap = src,
            index = 1,
            format = OutputFormat.WEBP,
            quality = 40,
            numberingStyle = NumberingStyle.THREE,
            previewCacheDir = File(tempRoot, "prev_webp_40"),
            targetLocalDir = File(tempRoot, "out_webp_40")
        )
        src.recycle()

        val file95 = File(requireNotNull(slice95.exportedUriString))
        val file40 = File(requireNotNull(slice40.exportedUriString))

        assertTrue("Signature RIFF....WEBP attendue", ImageExporter.verifyImageFileSignature(file95, OutputFormat.WEBP))
        assertTrue(ImageExporter.verifyImageFileSignature(file40, OutputFormat.WEBP))
        val header = readHeader(file95, 12)
        assertEquals("RIFF", String(header.copyOfRange(0, 4), Charsets.US_ASCII))
        assertEquals("WEBP", String(header.copyOfRange(8, 12), Charsets.US_ASCII))
        assertTrue("WEBP Q95 (${file95.length()}B) > WEBP Q40 (${file40.length()}B)", file95.length() > file40.length())

        val decoded = BitmapFactory.decodeFile(file95.absolutePath)
        assertNotNull(decoded)
        assertEquals(360, decoded!!.width)
        assertEquals(640, decoded.height)
        decoded.recycle()
    }

    // -------------------------------------------------------------------------
    // Test 4 : Cohérence extension/encodage + séparation stricte cache/export
    // -------------------------------------------------------------------------
    @Test
    fun `test 04 preview cache paths are isolated from exports and extensions always match actual encoding`() = runTest {
        val alphaSrc = createTexturedBitmap(width = 240, height = 400, transparentTopBandHeight = 80)
        val opaqueSrc = createTexturedBitmap(width = 240, height = 400, transparentTopBandHeight = 0)
        val sharedExportDir = File(tempRoot, "final_exports")
        val previewDir = File(tempRoot, "studio_preview_cache")

        for ((fmt, bmp) in listOf(
            OutputFormat.JPG to opaqueSrc,
            OutputFormat.PNG to alphaSrc,
            OutputFormat.WEBP to alphaSrc,
            OutputFormat.WEBP to opaqueSrc
        )) {
            val slice = ImageExporter.saveSlice(
                context = context,
                bitmap = bmp,
                index = 1,
                format = fmt,
                quality = 90,
                numberingStyle = NumberingStyle.THREE,
                previewCacheDir = previewDir,
                targetLocalDir = sharedExportDir
            )
            val cacheFile = File(slice.localCachePath)
            val exportFile = File(requireNotNull(slice.exportedUriString))

            assertNotEquals("Le chemin d'aperçu et d'export doivent être distincts", cacheFile.canonicalPath, exportFile.canonicalPath)
            assertEquals(previewDir.canonicalPath, cacheFile.parentFile?.canonicalPath)
            assertEquals(sharedExportDir.canonicalPath, exportFile.parentFile?.canonicalPath)
            assertTrue("Le nom du cache doit commencer par preview_", cacheFile.name.startsWith("preview_"))

            val actualCacheFmt = OutputFormat.entries.first { it.extension.equals(cacheFile.extension, ignoreCase = true) }
            assertTrue(
                "Le cache ${cacheFile.name} doit avoir l'en-tête binaire réel de ${actualCacheFmt.label}",
                ImageExporter.verifyImageFileSignature(cacheFile, actualCacheFmt)
            )
            assertTrue(
                "L'export ${exportFile.name} doit avoir l'en-tête binaire réel de ${fmt.label}",
                ImageExporter.verifyImageFileSignature(exportFile, fmt)
            )
        }

        // Vérifier aussi que le mode aperçu seul de KatanaRepository n'écrit aucune pseudo-exportation
        val srcFile = savePngFile(File(tempRoot, "preview_only_src.png"), alphaSrc)
        val items = repository.inspectSelectedUris(listOf(Uri.fromFile(srcFile)))
        val previewOnlyResult = repository.cutAndAutoExportSinglePage(
            item = items.first(),
            page = items.first().pages.first(),
            settings = CutterSettings(maxCutHeight = 500, outputFormat = OutputFormat.WEBP, cutMode = CutMode.AUTO, intelligentSplit = false),
            manualCutsY = null,
            destinationTreeUri = null,
            destinationLocalDir = null
        )
        assertEquals(1, previewOnlyResult.slices.size)
        assertNull("En aperçu seul, aucune URI exportée ne doit être renseignée", previewOnlyResult.slices.first().exportedUriString)
        assertNull(previewOnlyResult.exportedDestinationDisplay)
        val previewCacheFile = File(previewOnlyResult.slices.first().localCachePath)
        val actualCacheFmt = OutputFormat.entries.first { it.extension.equals(previewCacheFile.extension, ignoreCase = true) }
        assertTrue(ImageExporter.verifyImageFileSignature(previewCacheFile, actualCacheFmt))

        alphaSrc.recycle()
        opaqueSrc.recycle()
    }

    // -------------------------------------------------------------------------
    // Test 5 : Numérotation continue globale multi-chapitres vs CBZ indépendant
    // -------------------------------------------------------------------------
    @Test
    fun `test 05 continuous numbering progresses across chapters in global and folder modes while cbz stays per-archive`() = runTest {
        val ch1Bmp = createTexturedBitmap(width = 240, height = 900)
        val ch2Bmp = createTexturedBitmap(width = 240, height = 600)
        val ch1Cbz = createCbzArchive(File(tempRoot, "Chapitre_01.cbz"), listOf("001.png" to ch1Bmp))
        val ch2Cbz = createCbzArchive(File(tempRoot, "Chapitre_02.cbz"), listOf("001.png" to ch2Bmp))
        ch1Bmp.recycle()
        ch2Bmp.recycle()

        val items = repository.inspectSelectedUris(listOf(Uri.fromFile(ch1Cbz), Uri.fromFile(ch2Cbz)))
        assertEquals(2, items.size)

        // 5a. Dossier global continu -> 001.jpg .. 005.jpg dans un dossier unique
        val globalOutRoot = File(tempRoot, "out_global_continuous")
        val globalOutcome = KatanaBatchExporter.runJob(
            context = context,
            repository = repository,
            items = items,
            destinationTreeUri = null,
            destinationLocalDir = globalOutRoot.absolutePath,
            settingsOverride = CutterSettings(
                maxCutHeight = 300,
                outputFormat = OutputFormat.JPG,
                numberingStyle = NumberingStyle.THREE,
                cutMode = CutMode.AUTO,
                intelligentSplit = false,
                marginCrop = false,
                enableGrouping = false,
                exportAsCbz = false,
                exportInGlobalFolder = true
            )
        )
        assertTrue(globalOutcome is KatanaBatchExporter.BatchOutcome.Success)
        val globalSubdirs = globalOutRoot.listFiles()!!.filter { it.isDirectory }
        assertEquals("Doit créer un seul dossier global pour tout le projet", 1, globalSubdirs.size)
        val globalFiles = globalSubdirs.first().listFiles()!!.sortedBy { it.name }
        assertEquals(listOf("001.jpg", "002.jpg", "003.jpg", "004.jpg", "005.jpg"), globalFiles.map { it.name })

        // 5b. Sous-dossiers par chapitre avec numérotation globale continue (ne repart pas à 001 au chap 2)
        val folderOutRoot = File(tempRoot, "out_chapter_folders_continuous")
        val folderOutcome = KatanaBatchExporter.runJob(
            context = context,
            repository = repository,
            items = items,
            destinationTreeUri = null,
            destinationLocalDir = folderOutRoot.absolutePath,
            settingsOverride = CutterSettings(
                maxCutHeight = 300,
                outputFormat = OutputFormat.PNG,
                numberingStyle = NumberingStyle.THREE,
                cutMode = CutMode.AUTO,
                intelligentSplit = false,
                marginCrop = false,
                enableGrouping = false,
                exportAsCbz = false,
                exportInGlobalFolder = false
            )
        )
        assertTrue(folderOutcome is KatanaBatchExporter.BatchOutcome.Success)
        val ch1Files = File(folderOutRoot, "Chapitre_01").listFiles()!!.sortedBy { it.name }
        val ch2Files = File(folderOutRoot, "Chapitre_02").listFiles()!!.sortedBy { it.name }
        assertEquals(listOf("001.png", "002.png", "003.png"), ch1Files.map { it.name })
        assertEquals(listOf("004.png", "005.png"), ch2Files.map { it.name })

        // 5c. Mode CBZ -> chaque archive CBZ repart à 001 indépendamment
        val cbzOutRoot = File(tempRoot, "out_cbz_independent")
        val cbzOutcome = KatanaBatchExporter.runJob(
            context = context,
            repository = repository,
            items = items,
            destinationTreeUri = null,
            destinationLocalDir = cbzOutRoot.absolutePath,
            settingsOverride = CutterSettings(
                maxCutHeight = 300,
                outputFormat = OutputFormat.JPG,
                numberingStyle = NumberingStyle.THREE,
                cutMode = CutMode.AUTO,
                intelligentSplit = false,
                marginCrop = false,
                enableGrouping = false,
                exportAsCbz = true,
                cbzInChapterSubfolder = false
            )
        )
        assertTrue(cbzOutcome is KatanaBatchExporter.BatchOutcome.Success)
        ZipFile(File(cbzOutRoot, "Chapitre_01.cbz")).use { zf ->
            assertEquals(listOf("001.jpg", "002.jpg", "003.jpg"), zf.entries().asSequence().map { it.name }.toList())
        }
        ZipFile(File(cbzOutRoot, "Chapitre_02.cbz")).use { zf ->
            assertEquals(listOf("001.jpg", "002.jpg"), zf.entries().asSequence().map { it.name }.toList())
        }
    }

    // -------------------------------------------------------------------------
    // Test 6 : Exportation multi-chapitres, dossiers numérotés & remplacement propre sans doublons
    // -------------------------------------------------------------------------
    @Test
    fun `test 06 multi-chapter export avoids overwriting existing runs and replaces files cleanly without duplicates`() = runTest {
        val b = createTexturedBitmap(width = 240, height = 400)
        val c1 = createCbzArchive(File(tempRoot, "Tome_01.cbz"), listOf("001.png" to b))
        val c2 = createCbzArchive(File(tempRoot, "Tome_02.cbz"), listOf("001.png" to b))
        val items = repository.inspectSelectedUris(listOf(Uri.fromFile(c1), Uri.fromFile(c2)))

        val exportRoot = File(tempRoot, "multi_run_out")
        val settings = CutterSettings(
            maxCutHeight = 500,
            outputFormat = OutputFormat.JPG,
            cutMode = CutMode.AUTO,
            intelligentSplit = false,
            marginCrop = false,
            exportAsCbz = false,
            exportInGlobalFolder = false
        )

        // Exécution 1 et 2 sur le même dossier cible -> création de (2) sans écraser l'existant
        assertTrue(KatanaBatchExporter.runJob(context, repository, items, null, exportRoot.absolutePath, settingsOverride = settings) is KatanaBatchExporter.BatchOutcome.Success)
        assertTrue(KatanaBatchExporter.runJob(context, repository, items, null, exportRoot.absolutePath, settingsOverride = settings) is KatanaBatchExporter.BatchOutcome.Success)

        val dirNames = exportRoot.listFiles()!!.filter { it.isDirectory }.map { it.name }.sorted()
        assertEquals(listOf("Tome_01", "Tome_01 (2)", "Tome_02", "Tome_02 (2)"), dirNames)

        // Vérifier le remplacement propre sur un dossier contenant un fichier corrompu préexistant 001.png
        val replaceTarget = File(tempRoot, "replace_existing_dir").apply { mkdirs() }
        val staleFile = File(replaceTarget, "001.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val previewDir = File(tempRoot, "replace_preview")

        ImageExporter.saveSlice(
            context = context,
            bitmap = b,
            index = 1,
            format = OutputFormat.PNG,
            quality = 100,
            numberingStyle = NumberingStyle.THREE,
            previewCacheDir = previewDir,
            targetLocalDir = replaceTarget
        )
        b.recycle()

        val filesInTarget = replaceTarget.listFiles()!!.map { it.name }
        assertEquals(listOf("001.png"), filesInTarget)
        assertTrue("Le fichier 001.png doit avoir été remplacé par un vrai PNG", ImageExporter.verifyImageFileSignature(staleFile, OutputFormat.PNG))
        assertFalse("Aucun fichier temporaire .katana_tmp_* ne doit subsister", replaceTarget.listFiles()!!.any { it.name.startsWith(".katana_tmp_") })
    }

    // -------------------------------------------------------------------------
    // Test 7 : Exportation CBZ complète & lecture/décodage ZipFile de chaque page
    // -------------------------------------------------------------------------
    @Test
    fun `test 07 cbz export builds valid readable zip with natural order beyond page 10 and valid webp entries`() = runTest {
        val pageBmp = createTexturedBitmap(width = 240, height = 1000)
        val cbzIn = createCbzArchive(
            File(tempRoot, "LongChapter.cbz"),
            listOf("01.png" to pageBmp, "02.png" to pageBmp, "03.png" to pageBmp)
        )
        pageBmp.recycle()

        val items = repository.inspectSelectedUris(listOf(Uri.fromFile(cbzIn)))
        val outRoot = File(tempRoot, "cbz_integrity_out")

        val outcome = KatanaBatchExporter.runJob(
            context = context,
            repository = repository,
            items = items,
            destinationTreeUri = null,
            destinationLocalDir = outRoot.absolutePath,
            settingsOverride = CutterSettings(
                maxCutHeight = 250,
                outputFormat = OutputFormat.WEBP,
                imageQuality = 88,
                numberingStyle = NumberingStyle.THREE,
                cutMode = CutMode.AUTO,
                intelligentSplit = false,
                marginCrop = false,
                enableGrouping = false,
                maxThreads = 3,
                exportAsCbz = true
            )
        )
        assertTrue(outcome is KatanaBatchExporter.BatchOutcome.Success)
        val exportedCbz = File(outRoot, "LongChapter.cbz")
        assertTrue(exportedCbz.exists() && exportedCbz.length() > 100L)

        // 3 pages * 4 tranches (1000 / 250) = 12 entrées ordonnées 001.webp .. 012.webp
        val expectedNames = (1..12).map { String.format(java.util.Locale.US, "%03d.webp", it) }
        ZipFile(exportedCbz).use { zip ->
            val actualNames = zip.entries().asSequence().map { it.name }.toList()
            assertEquals(expectedNames, actualNames)
            for (name in actualNames) {
                val entry = zip.getEntry(name)!!
                val bytes = zip.getInputStream(entry).readBytes()
                assertTrue("Signature WEBP invalide pour $name", ImageExporter.hasExpectedSignature(bytes, bytes.size, OutputFormat.WEBP))
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                assertNotNull("Entrée CBZ $name non décodable", bmp)
                assertEquals(240, bmp!!.width)
                assertTrue(bmp.height > 0)
                bmp.recycle()
            }
        }

        val reExtracted = CbzExtractor.extractFromFile(exportedCbz, File(tempRoot, "cbz_reextracted"))
        assertEquals(expectedNames, reExtracted.map { it.name })
    }

    // -------------------------------------------------------------------------
    // Test 8 : Réouverture et validation des dimensions de toutes les images exportées
    // -------------------------------------------------------------------------
    @Test
    fun `test 08 reopening every exported slice file verifies exact dimensions and total height`() = runTest {
        val b1 = createTexturedBitmap(width = 300, height = 740)
        val b2 = createTexturedBitmap(width = 300, height = 560)
        val img1 = savePngFile(File(tempRoot, "img_a.png"), b1)
        val img2 = savePngFile(File(tempRoot, "img_b.png"), b2)
        b1.recycle()
        b2.recycle()

        val items = repository.inspectSelectedUris(listOf(Uri.fromFile(img1), Uri.fromFile(img2)))
        for (format in OutputFormat.entries) {
            val outDir = File(tempRoot, "dim_verify_${format.extension}")
            val outcome = KatanaBatchExporter.runJob(
                context = context,
                repository = repository,
                items = items,
                destinationTreeUri = null,
                destinationLocalDir = outDir.absolutePath,
                settingsOverride = CutterSettings(
                    maxCutHeight = 350,
                    outputFormat = format,
                    imageQuality = 90,
                    cutMode = CutMode.AUTO,
                    intelligentSplit = false,
                    marginCrop = false,
                    enableGrouping = false,
                    exportAsCbz = false,
                    exportInGlobalFolder = true
                )
            )
            assertTrue(outcome is KatanaBatchExporter.BatchOutcome.Success)
            val allSlices = repository.slicesByChapter.value.values.flatten()
            assertTrue(allSlices.isNotEmpty())
            var sumHeight = 0
            for (slice in allSlices) {
                val exportedFile = File(requireNotNull(slice.exportedUriString))
                assertTrue(exportedFile.exists() && exportedFile.length() > 0L)
                assertTrue(ImageExporter.verifyImageFileSignature(exportedFile, format))
                val bmp = BitmapFactory.decodeFile(exportedFile.absolutePath)
                assertNotNull(bmp)
                assertEquals(300, bmp!!.width)
                assertEquals(slice.width, bmp.width)
                assertEquals(slice.height, bmp.height)
                sumHeight += bmp.height
                bmp.recycle()
            }
            assertEquals(740 + 560, sumHeight)
        }
    }

    // -------------------------------------------------------------------------
    // Test 9 : Annulation en cours d'exportation (arrêt immédiat, nettoyage, pas de faux Succès)
    // -------------------------------------------------------------------------
    @Test
    fun `test 09 cancellation mid-export stops cleanly cleans temp and cbz and never logs success`() = runTest {
        val pageBmp = createTexturedBitmap(width = 240, height = 800)
        val c1 = createCbzArchive(File(tempRoot, "Cancel_Ch1.cbz"), listOf("001.png" to pageBmp, "002.png" to pageBmp))
        val c2 = createCbzArchive(File(tempRoot, "Cancel_Ch2.cbz"), listOf("001.png" to pageBmp, "002.png" to pageBmp))
        pageBmp.recycle()

        val items = repository.inspectSelectedUris(listOf(Uri.fromFile(c1), Uri.fromFile(c2)))
        val outDir = File(tempRoot, "cancel_out")

        var cancelledFlag = false
        var milestonesSeen = 0
        val outcome = KatanaBatchExporter.runJob(
            context = context,
            repository = repository,
            items = items,
            destinationTreeUri = null,
            destinationLocalDir = outDir.absolutePath,
            settingsOverride = CutterSettings(
                maxCutHeight = 300,
                outputFormat = OutputFormat.JPG,
                cutMode = CutMode.AUTO,
                intelligentSplit = false,
                marginCrop = false,
                enableGrouping = false,
                maxThreads = 1,
                exportAsCbz = true,
                autoCleanTemp = true
            ),
            isCancelled = { cancelledFlag },
            onMilestone = { _, _, _ ->
                milestonesSeen++
                if (milestonesSeen >= 1) {
                    cancelledFlag = true
                }
            }
        )

        assertTrue("Doit retourner BatchOutcome.Cancelled, reçu $outcome", outcome is KatanaBatchExporter.BatchOutcome.Cancelled)
        assertEquals(TaskPhase.CANCELLED, repository.progress.value.phase)
        assertFalse(repository.progress.value.isRunning)

        // Aucune archive CBZ finalisée ou corrompue pour le chapitre interrompu ni aucun fichier temporaire
        val remainingExportFiles = outDir.walkTopDown().filter { it.isFile }.toList()
        assertTrue("Aucun fichier CBZ partiel ne doit exister après annulation : $remainingExportFiles", remainingExportFiles.isEmpty())

        val leftoverSessions = tempManager.baseDir.listFiles()
            ?.filter { it.name.startsWith("item_") || it.name.startsWith("cbz_") || it.name.startsWith("session_") }
            .orEmpty()
        assertTrue("Les sessions temporaires doivent être nettoyées : $leftoverSessions", leftoverSessions.isEmpty())

        val history = db.historyDao().observeHistory().first()
        assertTrue("Aucune entrée Succès ne doit être enregistrée après annulation", history.none { it.status == "Succès" })
    }

    // -------------------------------------------------------------------------
    // Test 10 : Gestion des erreurs SAF (dossier non inscriptible, flux refusé, createFile null)
    // -------------------------------------------------------------------------
    @Test
    fun `test 10 saf write failures report explicit errors clean 0-byte entries and never report success`() = runTest {
        FailingSafRegistry.reset()
        val providerInfo = android.content.pm.ProviderInfo().apply {
            authority = FailingSafRegistry.AUTHORITY
            exported = false
        }
        Robolectric.buildContentProvider(FailingSafContentProvider::class.java).create(providerInfo)

        val prevFactory = ImageExporter.treeDocumentFactory
        ImageExporter.treeDocumentFactory = { _, uri -> FailingSafRegistry.resolveTree(uri) }
        try {
            val bmp = createTexturedBitmap(width = 200, height = 400)
            val imgFile = savePngFile(File(tempRoot, "saf_src.png"), bmp)
            bmp.recycle()
            val items = repository.inspectSelectedUris(listOf(Uri.fromFile(imgFile)))

            val batchSettings = CutterSettings(
                maxCutHeight = 500,
                outputFormat = OutputFormat.JPG,
                cutMode = CutMode.AUTO,
                intelligentSplit = false,
                marginCrop = false,
                exportAsCbz = false
            )

            // 10a. Dossier SAF sans droit d'écriture (canWrite == false)
            val readOnlyOutcome = KatanaBatchExporter.runJob(
                context = context,
                repository = repository,
                items = items,
                destinationTreeUri = FailingSafRegistry.URI_READ_ONLY,
                destinationLocalDir = null,
                settingsOverride = batchSettings
            )
            assertTrue("Un dossier SAF en lecture seule doit échouer, reçu $readOnlyOutcome", readOnlyOutcome is KatanaBatchExporter.BatchOutcome.Failure)

            // 10b. openOutputStream échoue (IOException/FileNotFoundException) -> fichier 0 octet supprimé, dossier vide supprimé, aucun Succès
            val failStreamOutcome = KatanaBatchExporter.runJob(
                context = context,
                repository = repository,
                items = items,
                destinationTreeUri = FailingSafRegistry.URI_FAIL_STREAM,
                destinationLocalDir = null,
                settingsOverride = batchSettings
            )
            assertTrue("Une erreur de flux SAF doit retourner Failure, reçu $failStreamOutcome", failStreamOutcome is KatanaBatchExporter.BatchOutcome.Failure)
            val streamErrReason = (failStreamOutcome as KatanaBatchExporter.BatchOutcome.Failure).reason
            assertTrue("Raison attendue liée à SAF, lu : $streamErrReason", streamErrReason.contains("SAF", ignoreCase = true))
            assertEquals(TaskPhase.ERROR, repository.progress.value.phase)
            assertEquals("Aucun fichier SAF orphelin de 0 octet ne doit rester après échec", 0, FailingSafRegistry.activeFileCount())
            assertEquals("Aucun sous-dossier vide orphelin ne doit rester après échec SAF", 0, FailingSafRegistry.activeSubdirCount())
            assertTrue("Les fichiers SAF créés avant erreur doivent avoir été supprimés", FailingSafRegistry.deletedIds.isNotEmpty())

            // 10c. createFile retourne null sur cutAndAutoExportSinglePage -> SinglePageExportResult en erreur sans Succès
            val singleResult = repository.cutAndAutoExportSinglePage(
                item = items.first(),
                page = items.first().pages.first(),
                settings = batchSettings,
                manualCutsY = null,
                destinationTreeUri = FailingSafRegistry.URI_FAIL_CREATE,
                destinationLocalDir = null
            )
            assertTrue(singleResult.slices.isEmpty())
            assertNotNull("Un message d'erreur explicite doit être retourné", singleResult.errorMessage)
            assertNull(singleResult.exportedDestinationDisplay)
            assertEquals(0, FailingSafRegistry.activeFileCount())
            assertEquals(0, FailingSafRegistry.activeSubdirCount())

            // 10d. Écriture SAF tronquée (taille rapportée > 0 mais != taille attendue) -> erreur explicite et fichier partiel supprimé
            val truncatedOutcome = KatanaBatchExporter.runJob(
                context = context,
                repository = repository,
                items = items,
                destinationTreeUri = FailingSafRegistry.URI_TRUNCATED_WRITE,
                destinationLocalDir = null,
                settingsOverride = batchSettings
            )
            assertTrue("Une écriture SAF tronquée doit échouer, reçu $truncatedOutcome", truncatedOutcome is KatanaBatchExporter.BatchOutcome.Failure)
            val truncReason = (truncatedOutcome as KatanaBatchExporter.BatchOutcome.Failure).reason
            assertTrue("Raison attendue liée à SAF, lu : $truncReason", truncReason.contains("SAF", ignoreCase = true))
            assertEquals("Aucun fichier SAF tronqué ne doit subsister", 0, FailingSafRegistry.activeFileCount())
            assertEquals("Aucun sous-dossier vide ne doit subsister après troncature SAF", 0, FailingSafRegistry.activeSubdirCount())

            val history = db.historyDao().observeHistory().first()
            assertTrue("Aucune entrée Succès ne doit exister après erreurs SAF", history.none { it.status == "Succès" })
        } finally {
            ImageExporter.treeDocumentFactory = prevFactory
        }
    }

    // -------------------------------------------------------------------------
    // Test 11 : Double-page transparente préservée (pas de JPEG intermédiaire) & WEBP alpha
    // -------------------------------------------------------------------------
    @Test
    fun `test 11 double page split and webp export preserve alpha transparency and preview encoding matches`() = runTest {
        // Double page large (500x300) avec bande haute transparente (alpha=0)
        val doubleSpread = createTexturedBitmap(width = 500, height = 300, transparentTopBandHeight = 90)
        val spreadFile = savePngFile(File(tempRoot, "spread_alpha.png"), doubleSpread)
        doubleSpread.recycle()

        val spreadItems = repository.inspectSelectedUris(listOf(Uri.fromFile(spreadFile)))
        val outPngDir = File(tempRoot, "out_split_png")
        val pngOutcome = KatanaBatchExporter.runJob(
            context = context,
            repository = repository,
            items = spreadItems,
            destinationTreeUri = null,
            destinationLocalDir = outPngDir.absolutePath,
            settingsOverride = CutterSettings(
                maxCutHeight = 500,
                outputFormat = OutputFormat.PNG,
                cutMode = CutMode.AUTO,
                intelligentSplit = false,
                marginCrop = false,
                enableGrouping = false,
                doublePageSplitMode = DoublePageSplitMode.RTL,
                exportAsCbz = false
            )
        )
        assertTrue(pngOutcome is KatanaBatchExporter.BatchOutcome.Success)
        val splitSlices = repository.slicesByChapter.value.values.flatten()
        assertEquals("Une double page séparée doit produire 2 tranches", 2, splitSlices.size)
        for (slice in splitSlices) {
            val exportedFile = File(requireNotNull(slice.exportedUriString))
            assertTrue(ImageExporter.verifyImageFileSignature(exportedFile, OutputFormat.PNG))
            val decoded = BitmapFactory.decodeFile(
                exportedFile.absolutePath,
                BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            )!!
            assertEquals(250, decoded.width)
            assertEquals(300, decoded.height)
            assertEquals("La bande transparente de la double page doit être conservée", 0, Color.alpha(decoded.getPixel(30, 30)))
            assertEquals(255, Color.alpha(decoded.getPixel(30, 200)))
            decoded.recycle()
        }

        // WEBP avec transparence -> signature RIFF WEBP, décodable, alpha intact, aperçu en PNG réel
        val alphaBmp = createTexturedBitmap(width = 240, height = 320, transparentTopBandHeight = 80)
        val webpAlphaSlice = ImageExporter.saveSlice(
            context = context,
            bitmap = alphaBmp,
            index = 1,
            format = OutputFormat.WEBP,
            quality = 90,
            numberingStyle = NumberingStyle.THREE,
            previewCacheDir = File(tempRoot, "prev_webp_alpha"),
            targetLocalDir = File(tempRoot, "out_webp_alpha")
        )
        alphaBmp.recycle()

        val webpFile = File(requireNotNull(webpAlphaSlice.exportedUriString))
        val webpCacheFile = File(webpAlphaSlice.localCachePath)
        assertTrue(ImageExporter.verifyImageFileSignature(webpFile, OutputFormat.WEBP))
        assertEquals("webp", webpFile.extension)
        assertEquals("png", webpCacheFile.extension)
        assertTrue(ImageExporter.verifyImageFileSignature(webpCacheFile, OutputFormat.PNG))
        val decodedWebp = BitmapFactory.decodeFile(
            webpFile.absolutePath,
            BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        )!!
        assertEquals(0, Color.alpha(decodedWebp.getPixel(20, 20)))
        assertEquals(255, Color.alpha(decodedWebp.getPixel(20, 220)))
        decodedWebp.recycle()
    }

    // -------------------------------------------------------------------------
    // Test 12 : Stitch parallèle hasAlpha (opaque -> aperçu JPG, marges mixtes PNG -> transparent)
    // -------------------------------------------------------------------------
    @Test
    fun `test 12 parallel stitched export propagates hasAlpha accurately for webp previews and mixed-width png padding`() = runTest {
        val narrowOpaque = createTexturedBitmap(width = 200, height = 400, transparentTopBandHeight = 0)
        val widerOpaque = createTexturedBitmap(width = 240, height = 400, transparentTopBandHeight = 0)
        val p1 = savePngFile(File(tempRoot, "mix_1.png"), narrowOpaque)
        val p2 = savePngFile(File(tempRoot, "mix_2.png"), widerOpaque)
        narrowOpaque.recycle()
        widerOpaque.recycle()

        // 12a. Opaque uniquement en parallèle -> stitchGroup hasAlpha=false -> aperçu WEBP utilise .jpg réel
        val opaqueStitched = ImageGrouper.stitchGroup(listOf(p2, p2), preserveTransparency = true)!!
        assertFalse("Pages opaques de même largeur => hasAlpha doit être false", opaqueStitched.hasAlpha())
        val parallelSlices = ImageProcessor(
            CutterSettings(
                maxCutHeight = 350,
                outputFormat = OutputFormat.WEBP,
                cutMode = CutMode.AUTO,
                intelligentSplit = false,
                marginCrop = false,
                maxThreads = 2
            )
        ).processSingleBitmapParallel(
            context = context,
            sourceBitmap = opaqueStitched,
            previewCacheDir = File(tempRoot, "prev_parallel_opaque"),
            startIndex = 1,
            targetLocalDir = File(tempRoot, "out_parallel_opaque")
        )
        opaqueStitched.recycle()
        assertEquals(3, parallelSlices.size)
        for (slice in parallelSlices) {
            val cache = File(slice.localCachePath)
            assertEquals("Aperçu WEBP opaque doit utiliser .jpg", "jpg", cache.extension)
            assertTrue(ImageExporter.verifyImageFileSignature(cache, OutputFormat.JPG))
        }

        // 12b. Largeurs mixtes avec preserveTransparency=true -> marges latérales transparentes préservées
        val mixedStitched = ImageGrouper.stitchGroup(listOf(p1, p2), preserveTransparency = true)!!
        assertTrue("Pages centrées de largeurs différentes => marges transparentes => hasAlpha doit être true", mixedStitched.hasAlpha())
        assertEquals(0, Color.alpha(mixedStitched.getPixel(2, 100)))
        assertEquals(255, Color.alpha(mixedStitched.getPixel(120, 100)))
        mixedStitched.recycle()
    }

    // -------------------------------------------------------------------------
    // Test 13 : Annulation en cours d'export dossier (nettoyage des tranches partielles)
    // -------------------------------------------------------------------------
    @Test
    fun `test 13 cancellation mid-chapter in folder mode removes partial slices and empty folder`() = runTest {
        val pageBmp = createTexturedBitmap(width = 240, height = 600)
        val ch1 = createCbzArchive(
            File(tempRoot, "FolderCancel_Ch1.cbz"),
            listOf("001.png" to pageBmp, "002.png" to pageBmp, "003.png" to pageBmp, "004.png" to pageBmp)
        )
        pageBmp.recycle()

        val items = repository.inspectSelectedUris(listOf(Uri.fromFile(ch1)))
        val outDir = File(tempRoot, "cancel_folder_out")

        var cancelled = false
        val outcome = KatanaBatchExporter.runJob(
            context = context,
            repository = repository,
            items = items,
            destinationTreeUri = null,
            destinationLocalDir = outDir.absolutePath,
            settingsOverride = CutterSettings(
                maxCutHeight = 300,
                outputFormat = OutputFormat.JPG,
                cutMode = CutMode.AUTO,
                intelligentSplit = false,
                marginCrop = false,
                enableGrouping = false,
                maxThreads = 1,
                exportAsCbz = false,
                autoCleanTemp = true
            ),
            isCancelled = { cancelled },
            onMilestone = { _, _, slicesNow ->
                if (slicesNow >= 2) {
                    cancelled = true
                }
            }
        )

        assertTrue("Doit retourner Cancelled, reçu $outcome", outcome is KatanaBatchExporter.BatchOutcome.Cancelled)
        val leftoverFiles = outDir.walkTopDown().filter { it.isFile }.toList()
        assertTrue("Aucune tranche partielle ne doit subsister après annulation en mode dossier : $leftoverFiles", leftoverFiles.isEmpty())
        val leftoverDirs = outDir.listFiles()?.filter { it.isDirectory }.orEmpty()
        assertTrue("Aucun sous-dossier de chapitre vide/partiel ne doit subsister : $leftoverDirs", leftoverDirs.isEmpty())
    }
}

private object FailingSafRegistry {
    const val AUTHORITY = "com.katana.test.saf"
    const val ROOT_READ_ONLY = "root_readonly"
    const val ROOT_FAIL_STREAM = "root_fail_stream"
    const val ROOT_FAIL_CREATE = "root_fail_create"
    const val ROOT_TRUNCATED_WRITE = "root_truncated_write"

    const val URI_READ_ONLY = "content://$AUTHORITY/tree/$ROOT_READ_ONLY"
    const val URI_FAIL_STREAM = "content://$AUTHORITY/tree/$ROOT_FAIL_STREAM"
    const val URI_FAIL_CREATE = "content://$AUTHORITY/tree/$ROOT_FAIL_CREATE"
    const val URI_TRUNCATED_WRITE = "content://$AUTHORITY/tree/$ROOT_TRUNCATED_WRITE"

    data class Node(
        val id: String,
        val parentId: String?,
        val name: String,
        val isDirectory: Boolean,
        val writable: Boolean,
        val rejectFileCreate: Boolean,
        val simulateTruncatedLength: Long? = null
    )

    val nodes = linkedMapOf<String, Node>()
    val deletedIds = mutableListOf<String>()

    fun reset() {
        nodes.clear()
        deletedIds.clear()
        nodes[ROOT_READ_ONLY] = Node(ROOT_READ_ONLY, null, "ReadOnlySaf", isDirectory = true, writable = false, rejectFileCreate = true)
        nodes[ROOT_FAIL_STREAM] = Node(ROOT_FAIL_STREAM, null, "FailStreamSaf", isDirectory = true, writable = true, rejectFileCreate = false)
        nodes[ROOT_FAIL_CREATE] = Node(ROOT_FAIL_CREATE, null, "FailCreateSaf", isDirectory = true, writable = true, rejectFileCreate = true)
        nodes[ROOT_TRUNCATED_WRITE] = Node(ROOT_TRUNCATED_WRITE, null, "TruncSaf", isDirectory = true, writable = true, rejectFileCreate = false, simulateTruncatedLength = 12L)
    }

    fun resolveTree(uri: Uri): DocumentFile? {
        val id = uri.lastPathSegment ?: return null
        return if (nodes.containsKey(id)) FakeSafDocumentFile(null, id) else null
    }

    fun activeFileCount(): Int = nodes.values.count { !it.isDirectory }
    fun activeSubdirCount(): Int = nodes.values.count { it.isDirectory && it.parentId != null }
}

private class FakeSafDocumentFile(
    parent: DocumentFile?,
    private val docId: String
) : androidx.documentfile.provider.TestDocumentFileBridge(parent) {

    private val node: FailingSafRegistry.Node?
        get() = FailingSafRegistry.nodes[docId]

    override fun createFile(mimeType: String, displayName: String): DocumentFile? {
        val current = node ?: return null
        if (!current.writable || current.rejectFileCreate) return null
        val newId = "doc_${UUID.randomUUID()}"
        FailingSafRegistry.nodes[newId] = FailingSafRegistry.Node(
            id = newId,
            parentId = docId,
            name = displayName,
            isDirectory = false,
            writable = true,
            rejectFileCreate = false,
            simulateTruncatedLength = current.simulateTruncatedLength
        )
        return FakeSafDocumentFile(this, newId)
    }

    override fun createDirectory(displayName: String): DocumentFile? {
        val current = node ?: return null
        if (!current.writable) return null
        val newId = "dir_${UUID.randomUUID()}"
        FailingSafRegistry.nodes[newId] = FailingSafRegistry.Node(
            id = newId,
            parentId = docId,
            name = displayName,
            isDirectory = true,
            writable = true,
            rejectFileCreate = current.rejectFileCreate,
            simulateTruncatedLength = current.simulateTruncatedLength
        )
        return FakeSafDocumentFile(this, newId)
    }

    override fun getUri(): Uri = Uri.parse("content://${FailingSafRegistry.AUTHORITY}/doc/$docId")

    override fun getName(): String? = node?.name

    override fun getType(): String? = node?.let { if (it.isDirectory) DocumentsContract.Document.MIME_TYPE_DIR else "image/jpeg" }

    override fun isDirectory(): Boolean = node?.isDirectory == true

    override fun isFile(): Boolean = node?.isDirectory == false

    override fun isVirtual(): Boolean = false

    override fun lastModified(): Long = 0L

    override fun length(): Long = node?.simulateTruncatedLength ?: 0L

    override fun canRead(): Boolean = exists()

    override fun canWrite(): Boolean = node?.writable == true

    override fun delete(): Boolean {
        if (!FailingSafRegistry.nodes.containsKey(docId)) return false
        FailingSafRegistry.deletedIds.add(docId)
        FailingSafRegistry.nodes.remove(docId)
        val orphans = FailingSafRegistry.nodes.values.filter { it.parentId == docId }.map { it.id }
        orphans.forEach { FailingSafRegistry.nodes.remove(it) }
        return true
    }

    override fun exists(): Boolean = FailingSafRegistry.nodes.containsKey(docId)

    override fun listFiles(): Array<DocumentFile> =
        FailingSafRegistry.nodes.values
            .filter { it.parentId == docId }
            .map { FakeSafDocumentFile(this, it.id) }
            .toTypedArray()

    override fun renameTo(displayName: String): Boolean = false
}

class FailingSafContentProvider : android.content.ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: android.content.ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: android.content.ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val id = uri.lastPathSegment
        val node = id?.let { FailingSafRegistry.nodes[it] }
        if (node?.simulateTruncatedLength != null) {
            val tmp = File.createTempFile("trunc_saf_", ".bin")
            return ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_WRITE).also {
                tmp.delete()
            }
        }
        throw FileNotFoundException("SAF simulated write error on $uri (mode=$mode)")
    }
}
