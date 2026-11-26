package com.example.core.engine

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import androidx.documentfile.provider.DocumentFile
import com.example.core.models.NumberingStyle
import com.example.core.models.OutputFormat
import com.example.core.models.SliceItem
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.Locale
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Exportation physique des tranches découpées vers disque local, dossier SAF (DocumentFile)
 * ou archive CBZ en streaming ordonné, avec vérification de signature et écriture atomique.
 */
object ImageExporter {

    internal var treeDocumentFactory: (Context, android.net.Uri) -> DocumentFile? = { ctx, uri ->
        DocumentFile.fromTreeUri(ctx, uri)
    }

    fun fromTreeUri(context: Context, treeUri: android.net.Uri): DocumentFile? =
        treeDocumentFactory(context, treeUri)

    class EncodedSlicePayload(
        val width: Int,
        val height: Int,
        val encodedBytes: ByteArray,
        val previewBytes: ByteArray,
        val previewFormat: OutputFormat = OutputFormat.JPG
    )

    class CbzArchiveWriter(
        private val context: Context,
        private val archiveFilename: String,
        private val tempCbzFile: File,
        private val targetLocalDir: File? = null,
        private val targetSafDir: DocumentFile? = null,
        private val existingSafFiles: MutableMap<String, DocumentFile>? = null
    ) : AutoCloseable {

        private val zos: ZipOutputStream
        private val writtenEntryNames = HashSet<String>()
        private var closed = false
        private var finalized = false
        var entryCount: Int = 0
            private set

        init {
            tempCbzFile.parentFile?.mkdirs()
            zos = ZipOutputStream(BufferedOutputStream(FileOutputStream(tempCbzFile), 64 * 1024)).apply {
                setLevel(Deflater.BEST_SPEED)
            }
        }

        fun writeEntry(entryFilename: String, imageBytes: ByteArray) {
            check(!closed) { "CbzArchiveWriter déjà fermé." }
            require(imageBytes.isNotEmpty()) { "Impossible d'écrire une entrée vide '$entryFilename' dans l'archive CBZ." }
            require(writtenEntryNames.add(entryFilename)) { "Entrée ZIP en double détectée : '$entryFilename'." }

            zos.putNextEntry(ZipEntry(entryFilename))
            zos.write(imageBytes)
            zos.closeEntry()
            entryCount++
        }

        /**
         * Finalise le fichier ZIP, vérifie son intégrité structurelle avec ZipFile,
         * puis le transfère de façon atomique vers la destination finale (Locale et/ou SAF).
         * Retourne l'URI ou le chemin final du fichier CBZ généré.
         */
        fun finishAndExport(): String {
            if (!closed) {
                closed = true
                zos.flush()
                zos.close()
            }

            if (entryCount <= 0 || !tempCbzFile.exists() || tempCbzFile.length() <= 0L) {
                throw IllegalStateException("L'archive CBZ '$archiveFilename' est vide ou incomplète.")
            }

            verifyZipArchiveIntegrity(tempCbzFile, entryCount)

            var exportedLocation: String = tempCbzFile.absolutePath

            if (targetLocalDir != null) {
                if (!targetLocalDir.exists()) targetLocalDir.mkdirs()
                val outFile = File(targetLocalDir, archiveFilename)
                copyFileAtomically(tempCbzFile, outFile)
                verifyZipArchiveIntegrity(outFile, entryCount)
                exportedLocation = outFile.absolutePath
            }

            if (targetSafDir != null) {
                val existing = findAndDetachExistingSafEntry(targetSafDir, existingSafFiles, archiveFilename)
                existing?.delete()

                val docFile = targetSafDir.createFile("application/octet-stream", archiveFilename)
                    ?: targetSafDir.createFile("application/vnd.comicbook+zip", archiveFilename)
                    ?: targetSafDir.createFile("application/zip", archiveFilename)
                    ?: throw IllegalStateException("Impossible de créer l'archive '$archiveFilename' dans le dossier SAF.")

                try {
                    openSafWriteStream(context, docFile, archiveFilename).use { os ->
                        FileInputStream(tempCbzFile).use { input ->
                            input.copyTo(os, bufferSize = 64 * 1024)
                        }
                        os.flush()
                    }
                    val expectedLen = tempCbzFile.length()
                    val reportedLen = runCatching { docFile.length() }.getOrDefault(-1L)
                    if ((reportedLen == 0L && expectedLen > 0L) || (reportedLen > 0L && reportedLen != expectedLen)) {
                        throw IOException("L'archive CBZ '$archiveFilename' écrite sur SAF est incomplète ($reportedLen/$expectedLen octets).")
                    }
                    existingSafFiles?.put(archiveFilename, docFile)
                    exportedLocation = docFile.uri.toString()
                } catch (err: Throwable) {
                    runCatching { docFile.delete() }
                    throw err
                }
            }

            finalized = true
            return exportedLocation
        }

        override fun close() {
            if (!closed) {
                closed = true
                try {
                    zos.close()
                } catch (_: Exception) {
                }
            }
        }

        fun discard() {
            close()
            if (!finalized && tempCbzFile.exists()) {
                tempCbzFile.delete()
            }
        }
    }

    fun formatSliceFilename(
        index: Int,
        numberingStyle: NumberingStyle = NumberingStyle.THREE,
        outputFormat: OutputFormat = OutputFormat.JPG
    ): String {
        val ext = outputFormat.extension
        val baseName = when (numberingStyle) {
            NumberingStyle.ONE -> "$index"
            NumberingStyle.TWO -> String.format(Locale.US, "%02d", index)
            NumberingStyle.THREE -> String.format(Locale.US, "%03d", index)
            NumberingStyle.PAGE_DASH -> String.format(Locale.US, "page-%03d", index)
            NumberingStyle.PAGE_UNDER -> String.format(Locale.US, "page_%03d", index)
        }
        return "$baseName.$ext"
    }

    /**
     * Nom de fichier dédié au cache d'aperçu temporaire du Studio :
     * indépendant du chemin final d'export et portant toujours l'extension réelle de son encodage.
     */
    fun formatPreviewFilename(
        index: Int,
        numberingStyle: NumberingStyle = NumberingStyle.THREE,
        previewFormat: OutputFormat
    ): String = "preview_${formatSliceFilename(index, numberingStyle, previewFormat)}"

    /**
     * Vérifie que les octets encodés possèdent réellement l'en-tête binaire du format attendu.
     */
    fun verifyEncodedSignature(bytes: ByteArray, expectedFormat: OutputFormat) {
        if (bytes.isEmpty() || !hasExpectedSignature(bytes, bytes.size, expectedFormat)) {
            throw IllegalStateException(
                "Signature binaire invalide après encodage ${expectedFormat.label} (${bytes.size} octets)."
            )
        }
    }

    fun hasExpectedSignature(header: ByteArray, length: Int, expectedFormat: OutputFormat): Boolean {
        return when (expectedFormat) {
            OutputFormat.JPG ->
                length >= 3 &&
                    header[0] == 0xFF.toByte() &&
                    header[1] == 0xD8.toByte() &&
                    header[2] == 0xFF.toByte()
            OutputFormat.PNG ->
                length >= 8 &&
                    header[0] == 0x89.toByte() &&
                    header[1] == 0x50.toByte() &&
                    header[2] == 0x4E.toByte() &&
                    header[3] == 0x47.toByte() &&
                    header[4] == 0x0D.toByte() &&
                    header[5] == 0x0A.toByte() &&
                    header[6] == 0x1A.toByte() &&
                    header[7] == 0x0A.toByte()
            OutputFormat.WEBP ->
                length >= 12 &&
                    header[0] == 'R'.code.toByte() &&
                    header[1] == 'I'.code.toByte() &&
                    header[2] == 'F'.code.toByte() &&
                    header[3] == 'F'.code.toByte() &&
                    header[8] == 'W'.code.toByte() &&
                    header[9] == 'E'.code.toByte() &&
                    header[10] == 'B'.code.toByte() &&
                    header[11] == 'P'.code.toByte()
        }
    }

    fun verifyImageFileSignature(file: File, expectedFormat: OutputFormat): Boolean {
        if (!file.exists() || !file.isFile || file.length() < 8L) return false
        val header = ByteArray(16)
        val read = FileInputStream(file).use { it.read(header) }
        return hasExpectedSignature(header, read, expectedFormat)
    }

    fun verifyZipArchiveIntegrity(zipFile: File, expectedEntryCount: Int) {
        if (!zipFile.exists() || zipFile.length() < 22L) {
            throw IllegalStateException("Archive CBZ manquante ou tronquée : ${zipFile.name}")
        }
        val sig = FileValidator.detectArchiveSignature(zipFile)
        if (sig != FileValidator.ArchiveSignature.ZIP) {
            throw IllegalStateException("L'archive '${zipFile.name}' n'a pas une signature ZIP valide.")
        }
        ZipFile(zipFile).use { zf ->
            var count = 0
            val entries = zf.entries()
            val buf = ByteArray(8192)
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (!entry.isDirectory) {
                    zf.getInputStream(entry).use { input ->
                        var totalRead = 0L
                        var r = input.read(buf)
                        while (r >= 0) {
                            totalRead += r
                            r = input.read(buf)
                        }
                        if (totalRead <= 0L) {
                            throw IllegalStateException("Entrée CBZ vide dans '${zipFile.name}' : ${entry.name}")
                        }
                    }
                    count++
                }
            }
            if (count != expectedEntryCount) {
                throw IllegalStateException(
                    "Nombre d'entrées CBZ incohérent pour '${zipFile.name}' : attendu $expectedEntryCount, lu $count."
                )
            }
        }
    }

    /**
     * Ouvre un flux d'écriture SAF de façon résiliente en gérant les fournisseurs Android
     * qui rejettent le mode explicite "w" ou "wt" par exception au lieu de null.
     */
    fun openSafWriteStream(
        context: Context,
        docFile: DocumentFile,
        displayFilename: String
    ): OutputStream {
        var lastError: Throwable? = null
        val modes = listOf("w", "wt", null)
        for (mode in modes) {
            try {
                val stream = if (mode != null) {
                    context.contentResolver.openOutputStream(docFile.uri, mode)
                } else {
                    context.contentResolver.openOutputStream(docFile.uri)
                }
                if (stream != null) return stream
            } catch (err: Exception) {
                lastError = err
            }
        }
        val detail = lastError?.message?.let { " ($it)" } ?: ""
        throw IllegalStateException("Impossible d'ouvrir le flux d'écriture SAF pour '$displayFilename'$detail.")
    }

    /**
     * Résout un nom unique insensible à la casse en ajoutant " (2)", " (3)", ...
     * si une entrée du même nom existe déjà dans le répertoire cible.
     */
    fun resolveUniqueName(
        baseName: String,
        existingNamesLower: Set<String>,
        suffix: String = ""
    ): String {
        val cleanBase = baseName.trim().ifEmpty { "katana_output" }
        val firstCandidate = "$cleanBase$suffix"
        if (firstCandidate.lowercase(Locale.ROOT) !in existingNamesLower) {
            return firstCandidate
        }
        var counter = 2
        while (counter < 10_000) {
            val candidate = "$cleanBase ($counter)$suffix"
            if (candidate.lowercase(Locale.ROOT) !in existingNamesLower) {
                return candidate
            }
            counter++
        }
        return "${cleanBase}_${System.currentTimeMillis()}$suffix"
    }

    fun collectSafExistingNamesLower(dir: DocumentFile): MutableSet<String> {
        val names = mutableSetOf<String>()
        for (child in dir.listFiles()) {
            child.name?.trim()?.lowercase(Locale.ROOT)?.let { names.add(it) }
        }
        return names
    }

    fun collectSafExistingMap(dir: DocumentFile): MutableMap<String, DocumentFile> {
        val map = mutableMapOf<String, DocumentFile>()
        for (child in dir.listFiles()) {
            val name = child.name ?: continue
            map[name] = child
        }
        return map
    }

    fun collectLocalExistingNamesLower(dir: File): MutableSet<String> {
        val names = mutableSetOf<String>()
        dir.listFiles()?.forEach { child ->
            names.add(child.name.trim().lowercase(Locale.ROOT))
        }
        return names
    }

    /**
     * Crée systématiquement un nouveau sous-dossier numéroté dans [safRoot]
     * (ex. "Chapitre 22", puis "Chapitre 22 (2)", "Chapitre 22 (3)") sans écraser l'existant.
     */
    fun prepareUniqueSafSubdir(
        safRoot: DocumentFile,
        baseFolderName: String
    ): DocumentFile {
        if (!safRoot.canWrite()) {
            throw IllegalStateException("Permission d'écriture refusée sur '${safRoot.name ?: "destination"}'.")
        }
        val existingLower = collectSafExistingNamesLower(safRoot)
        val cleanBase = FileValidator.getSafeFolderName(baseFolderName).ifEmpty { "katana_output" }
        var candidate = resolveUniqueName(cleanBase, existingLower)

        repeat(6) { attempt ->
            safRoot.createDirectory(candidate)?.let { created ->
                return created
            }
            existingLower.add(candidate.lowercase(Locale.ROOT))
            val sanitizedAlt = if (attempt == 0) {
                FileValidator.getSafeFilename(cleanBase).takeIf { it.isNotEmpty() && it != cleanBase }
            } else {
                null
            }
            candidate = if (sanitizedAlt != null && sanitizedAlt.lowercase(Locale.ROOT) !in existingLower) {
                sanitizedAlt
            } else {
                resolveUniqueName(cleanBase, existingLower)
            }
        }
        throw IllegalStateException("Impossible de créer le dossier '$cleanBase' dans '${safRoot.name ?: "destination"}'.")
    }

    /**
     * Crée systématiquement un nouveau sous-dossier numéroté dans [localRoot]
     * (ex. "Chapitre 22", puis "Chapitre 22 (2)") sans écraser l'existant.
     */
    fun prepareUniqueLocalSubdir(
        localRoot: File,
        baseFolderName: String
    ): File {
        if (!localRoot.exists()) localRoot.mkdirs()
        val existingLower = collectLocalExistingNamesLower(localRoot)
        val cleanBase = FileValidator.getSafeFolderName(baseFolderName).ifEmpty { "katana_output" }
        val uniqueName = resolveUniqueName(cleanBase, existingLower)
        return File(localRoot, uniqueName).apply { mkdirs() }
    }

    fun resolveUniqueCbzFilename(
        existingNamesLower: MutableSet<String>,
        baseFolderName: String
    ): String {
        val cleanBase = FileValidator.getSafeFolderName(baseFolderName).ifEmpty { "katana_output" }
        val uniqueFilename = resolveUniqueName(cleanBase, existingNamesLower, ".cbz")
        existingNamesLower.add(uniqueFilename.lowercase(Locale.ROOT))
        return uniqueFilename
    }

    fun mimeTypeFor(format: OutputFormat): String = when (format) {
        OutputFormat.JPG -> "image/jpeg"
        OutputFormat.PNG -> "image/png"
        OutputFormat.WEBP -> "image/webp"
    }

    fun compressBitmapToBytes(
        bitmap: Bitmap,
        format: OutputFormat,
        quality: Int
    ): ByteArray {
        val baos = ByteArrayOutputStream(64 * 1024)
        compressBitmapToStream(bitmap, baos, format, quality)
        val bytes = baos.toByteArray()
        verifyEncodedSignature(bytes, format)
        return bytes
    }

    fun compressBitmapToStream(
        bitmap: Bitmap,
        outputStream: OutputStream,
        format: OutputFormat,
        quality: Int
    ) {
        val clampedQuality = quality.coerceIn(1, 100)
        val ok = when (format) {
            OutputFormat.JPG -> {
                val flattened = KatanaCutterEngine.flattenAlphaOnWhite(bitmap)
                try {
                    flattened.compress(Bitmap.CompressFormat.JPEG, clampedQuality, outputStream)
                } finally {
                    if (flattened !== bitmap && !flattened.isRecycled) {
                        flattened.recycle()
                    }
                }
            }
            OutputFormat.PNG -> {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream)
            }
            OutputFormat.WEBP -> {
                val compressFormat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                bitmap.compress(compressFormat, clampedQuality, outputStream)
            }
        }
        outputStream.flush()
        if (!ok) {
            throw IllegalStateException("Échec de compression de l'image au format ${format.label}.")
        }
    }

    fun encodeBitmapToPayload(
        bitmap: Bitmap,
        format: OutputFormat,
        quality: Int
    ): EncodedSlicePayload {
        val encodedBytes = compressBitmapToBytes(bitmap, format, quality)

        val previewFormat = resolvePreviewFormat(format, bitmap.hasAlpha())
        val previewQuality = quality.coerceAtMost(85)
        val previewBytes = if (previewFormat == format && (format == OutputFormat.PNG || quality <= 85)) {
            encodedBytes
        } else {
            compressBitmapToBytes(bitmap, previewFormat, previewQuality)
        }

        return EncodedSlicePayload(
            width = bitmap.width,
            height = bitmap.height,
            encodedBytes = encodedBytes,
            previewBytes = previewBytes,
            previewFormat = previewFormat
        )
    }

    private fun resolvePreviewFormat(exportFormat: OutputFormat, hasAlpha: Boolean): OutputFormat =
        when (exportFormat) {
            OutputFormat.PNG -> OutputFormat.PNG
            OutputFormat.WEBP -> if (hasAlpha) OutputFormat.PNG else OutputFormat.JPG
            OutputFormat.JPG -> OutputFormat.JPG
        }

    fun saveEncodedSlice(
        context: Context,
        payload: EncodedSlicePayload,
        index: Int,
        format: OutputFormat,
        numberingStyle: NumberingStyle,
        previewCacheDir: File,
        targetLocalDir: File? = null,
        targetSafDir: DocumentFile? = null,
        existingSafFiles: MutableMap<String, DocumentFile>? = null,
        cbzWriter: CbzArchiveWriter? = null
    ): SliceItem {
        verifyEncodedSignature(payload.encodedBytes, format)
        verifyEncodedSignature(payload.previewBytes, payload.previewFormat)

        val exportFilename = formatSliceFilename(index, numberingStyle, format)
        val previewFilename = formatPreviewFilename(index, numberingStyle, payload.previewFormat)
        if (!previewCacheDir.exists()) previewCacheDir.mkdirs()

        val cacheFile = File(previewCacheDir, previewFilename)
        var exportedUri: String? = null

        if (cbzWriter != null) {
            cbzWriter.writeEntry(exportFilename, payload.encodedBytes)
            writeBytesAtomically(cacheFile, payload.previewBytes, payload.previewFormat)
            exportedUri = null
        } else {
            if (targetLocalDir != null) {
                if (!targetLocalDir.exists()) targetLocalDir.mkdirs()
                val outFile = File(targetLocalDir, exportFilename)
                writeBytesAtomically(outFile, payload.encodedBytes, format)
                exportedUri = outFile.absolutePath
            }

            if (targetSafDir != null) {
                val docFile = writeBytesToSaf(
                    context = context,
                    targetSafDir = targetSafDir,
                    existingSafFiles = existingSafFiles,
                    filename = exportFilename,
                    mimeType = mimeTypeFor(format),
                    bytes = payload.encodedBytes
                )
                exportedUri = docFile.uri.toString()
            }

            writeBytesAtomically(cacheFile, payload.previewBytes, payload.previewFormat)
        }

        return SliceItem(
            index = index,
            name = exportFilename,
            localCachePath = cacheFile.absolutePath,
            exportedUriString = exportedUri,
            width = payload.width,
            height = payload.height
        )
    }

    /**
     * Sauvegarde une tranche dans un dossier cache d'aperçu temporaire [previewCacheDir]
     * (avec extension correspondant exactement à son encodage réel)
     * ET optionnellement vers la destination finale ([targetSafDir], [targetLocalDir] ou [cbzWriter]).
     */
    fun saveSlice(
        context: Context,
        bitmap: Bitmap,
        index: Int,
        format: OutputFormat,
        quality: Int,
        numberingStyle: NumberingStyle,
        previewCacheDir: File,
        targetLocalDir: File? = null,
        targetSafDir: DocumentFile? = null,
        existingSafFiles: MutableMap<String, DocumentFile>? = null,
        cbzWriter: CbzArchiveWriter? = null
    ): SliceItem {
        val payload = encodeBitmapToPayload(bitmap, format, quality)
        return saveEncodedSlice(
            context = context,
            payload = payload,
            index = index,
            format = format,
            numberingStyle = numberingStyle,
            previewCacheDir = previewCacheDir,
            targetLocalDir = targetLocalDir,
            targetSafDir = targetSafDir,
            existingSafFiles = existingSafFiles,
            cbzWriter = cbzWriter
        )
    }

    private fun findAndDetachExistingSafEntry(
        targetSafDir: DocumentFile,
        existingSafFiles: MutableMap<String, DocumentFile>?,
        filename: String
    ): DocumentFile? {
        if (existingSafFiles != null) {
            existingSafFiles.remove(filename)?.let { return it }
            val existingCaseInsensitiveKey = existingSafFiles.keys.firstOrNull {
                it.equals(filename, ignoreCase = true)
            }
            if (existingCaseInsensitiveKey != null) {
                return existingSafFiles.remove(existingCaseInsensitiveKey)
            }
            return null
        }
        return targetSafDir.findFile(filename)
    }

    private fun writeBytesToSaf(
        context: Context,
        targetSafDir: DocumentFile,
        existingSafFiles: MutableMap<String, DocumentFile>?,
        filename: String,
        mimeType: String,
        bytes: ByteArray
    ): DocumentFile {
        val existing = findAndDetachExistingSafEntry(targetSafDir, existingSafFiles, filename)
        existing?.delete()

        val docFile = targetSafDir.createFile(mimeType, filename)
            ?: throw IllegalStateException("Impossible de créer le fichier '$filename' dans le dossier SAF.")

        try {
            openSafWriteStream(context, docFile, filename).use { os ->
                os.write(bytes)
                os.flush()
            }
            val expectedLen = bytes.size.toLong()
            val reportedLen = runCatching { docFile.length() }.getOrDefault(-1L)
            if ((reportedLen == 0L && expectedLen > 0L) || (reportedLen > 0L && reportedLen != expectedLen)) {
                throw IOException("Écriture SAF incomplète pour '$filename' ($reportedLen/$expectedLen octets écrits).")
            }
            existingSafFiles?.put(filename, docFile)
            return docFile
        } catch (err: Throwable) {
            runCatching { docFile.delete() }
            throw err
        }
    }

    private fun writeBytesAtomically(
        destFile: File,
        bytes: ByteArray,
        expectedFormat: OutputFormat? = null
    ) {
        destFile.parentFile?.mkdirs()
        val tmpFile = File(
            destFile.parentFile,
            ".katana_tmp_${UUID.randomUUID().toString().take(8)}_${destFile.name}"
        )
        try {
            FileOutputStream(tmpFile).use { fos ->
                fos.write(bytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            if (!tmpFile.exists() || tmpFile.length() != bytes.size.toLong()) {
                throw IOException("Écriture locale incomplète pour '${destFile.name}'.")
            }
            if (expectedFormat != null && !verifyImageFileSignature(tmpFile, expectedFormat)) {
                throw IOException("Signature du fichier écrit incohérente pour '${destFile.name}'.")
            }
            if (destFile.exists() && !destFile.delete()) {
                throw IOException("Impossible de remplacer le fichier existant '${destFile.name}'.")
            }
            if (!tmpFile.renameTo(destFile)) {
                FileInputStream(tmpFile).use { input ->
                    FileOutputStream(destFile).use { out ->
                        input.copyTo(out)
                        out.flush()
                    }
                }
            }
            if (!destFile.exists() || destFile.length() != bytes.size.toLong()) {
                throw IOException("Fichier final absent ou tronqué : '${destFile.name}'.")
            }
        } finally {
            if (tmpFile.exists()) {
                tmpFile.delete()
            }
        }
    }

    private fun copyFileAtomically(sourceFile: File, destFile: File) {
        destFile.parentFile?.mkdirs()
        val expectedLen = sourceFile.length()
        val tmpFile = File(
            destFile.parentFile,
            ".katana_tmp_${UUID.randomUUID().toString().take(8)}_${destFile.name}"
        )
        try {
            FileInputStream(sourceFile).use { input ->
                FileOutputStream(tmpFile).use { fos ->
                    input.copyTo(fos, bufferSize = 64 * 1024)
                    fos.flush()
                    runCatching { fos.fd.sync() }
                }
            }
            if (!tmpFile.exists() || tmpFile.length() != expectedLen) {
                throw IOException("Copie incomplète vers '${destFile.name}'.")
            }
            if (destFile.exists() && !destFile.delete()) {
                throw IOException("Impossible de remplacer le fichier existant '${destFile.name}'.")
            }
            if (!tmpFile.renameTo(destFile)) {
                FileInputStream(tmpFile).use { input ->
                    FileOutputStream(destFile).use { out ->
                        input.copyTo(out)
                        out.flush()
                    }
                }
            }
        } finally {
            if (tmpFile.exists()) {
                tmpFile.delete()
            }
        }
    }
}
