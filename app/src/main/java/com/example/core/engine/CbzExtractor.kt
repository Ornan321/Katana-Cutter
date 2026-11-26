package com.example.core.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.charset.Charset
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * Extracteur d'archives CBZ/ZIP thread-safe avec protection Zip-Slip,
 * gestion multi-encodages (UTF-8 / CP437 / ISO-8859-1 / Windows-1252 / Shift_JIS),
 * normalisation des chemins Windows (`\`, `.\`), détection par signature binaire et tri naturel.
 */
object CbzExtractor {

    private const val MAX_NESTED_DEPTH = 2

    private val CHARSET_CANDIDATES: List<Charset> by lazy {
        listOfNotNull(
            Charsets.UTF_8,
            runCatching { Charset.forName("windows-1252") }.getOrNull(),
            Charsets.ISO_8859_1,
            runCatching { Charset.forName("IBM437") }.getOrNull(),
            runCatching { Charset.forName("Shift_JIS") }.getOrNull()
        ).distinct()
    }

    fun extractFromUri(
        context: Context,
        cbzUri: Uri,
        targetDir: File,
        onLog: ((String) -> Unit)? = null
    ): List<File> {
        if (!targetDir.exists()) targetDir.mkdirs()
        val tempArchive = File(targetDir, "_source_${UUID.randomUUID().toString().take(8)}.cbz")
        return try {
            val stream = context.contentResolver.openInputStream(cbzUri)
                ?: throw IllegalStateException("Impossible d'ouvrir l'archive CBZ : $cbzUri")
            stream.use { input ->
                FileOutputStream(tempArchive).use { output ->
                    input.copyTo(output)
                }
            }
            if (!tempArchive.exists() || tempArchive.length() == 0L) {
                throw IllegalStateException("L'archive CBZ sélectionnée est vide ou illisible.")
            }
            extractFromFile(tempArchive, targetDir, onLog)
        } finally {
            if (tempArchive.exists()) {
                tempArchive.delete()
            }
        }
    }

    fun extractFromFile(
        cbzFile: File,
        targetDir: File,
        onLog: ((String) -> Unit)? = null
    ): List<File> {
        return extractFromFileInternal(cbzFile, targetDir, depth = 0, onLog = onLog)
    }

    private fun extractFromFileInternal(
        cbzFile: File,
        targetDir: File,
        depth: Int,
        onLog: ((String) -> Unit)?
    ): List<File> {
        if (!cbzFile.exists() || cbzFile.length() <= 0L) {
            throw IllegalArgumentException("Archive CBZ introuvable ou vide : ${cbzFile.name}")
        }
        if (!targetDir.exists()) targetDir.mkdirs()

        // Vérification préalable du format réel de l'archive (éviter les échecs silencieux sur RAR/7z/PDF renommés)
        when (FileValidator.detectArchiveSignature(cbzFile)) {
            FileValidator.ArchiveSignature.RAR -> {
                throw IllegalStateException(
                    "L'archive '${cbzFile.name}' est au format RAR (.cbr) renommé en .cbz. Convertissez-la en vrai CBZ/ZIP."
                )
            }
            FileValidator.ArchiveSignature.SEVEN_ZIP -> {
                throw IllegalStateException(
                    "L'archive '${cbzFile.name}' est au format 7-Zip (.7z) renommé en .cbz. Convertissez-la en vrai CBZ/ZIP."
                )
            }
            FileValidator.ArchiveSignature.PDF -> {
                throw IllegalStateException(
                    "Le fichier '${cbzFile.name}' est un document PDF renommé en .cbz."
                )
            }
            else -> Unit
        }

        // 1. Lecture prioritaire via ZipFile (Central Directory + support multi-encodages)
        var lastError: Exception? = null
        for (charset in CHARSET_CANDIDATES) {
            try {
                val extracted = extractWithZipFile(cbzFile, targetDir, charset, depth, onLog)
                if (extracted.isNotEmpty()) {
                    return extracted
                }
                // Si l'archive est un ZIP valide avec 0 images, inutile de retenter d'autres encodages
                return emptyList()
            } catch (malformed: IllegalArgumentException) {
                lastError = malformed
                // Nom d'entrée incompatible avec cet encodage -> essayer le charset suivant
            } catch (zipErr: ZipException) {
                lastError = zipErr
                // Sur JDK/Android, un nom d'entrée non-UTF8 dans le CEN lève ZipException("invalid CEN header")
                // -> retenter avec l'encodage suivant
            } catch (err: Exception) {
                lastError = err
                break
            }
        }

        // 2. Repli via ZipInputStream si le Central Directory est endommagé
        onLog?.invoke("Repli en lecture séquentielle ZIP pour '${cbzFile.name}'...")
        var streamResult: List<File> = emptyList()
        var streamError: Exception? = null
        for (charset in listOf(Charsets.UTF_8, Charsets.ISO_8859_1)) {
            try {
                streamResult = cbzFile.inputStream().use { extractFromStream(it, targetDir, onLog, charset) }
                streamError = null
                break
            } catch (err: IllegalArgumentException) {
                streamError = err
            } catch (err: ZipException) {
                streamError = err
            } catch (err: Exception) {
                streamError = err
                break
            }
        }
        if (streamError != null) {
            throw IllegalStateException(
                "Impossible d'extraire '${cbzFile.name}' : ${lastError?.message ?: streamError.message}",
                streamError
            )
        }
        if (streamResult.isEmpty() && lastError != null) {
            throw IllegalStateException(
                "Archive CBZ invalide ou corrompue '${cbzFile.name}' : ${lastError.message}",
                lastError
            )
        }
        return streamResult
    }

    private fun extractWithZipFile(
        cbzFile: File,
        targetDir: File,
        charset: Charset,
        depth: Int,
        onLog: ((String) -> Unit)?
    ): List<File> {
        val targetCanonical = targetDir.canonicalPath
        val extractedEntries = mutableListOf<Pair<String, File>>()
        val nestedArchives = mutableListOf<Pair<String, File>>()
        val buffer = ByteArray(16384)
        var totalEntriesCount = 0
        val skippedSamples = mutableListOf<String>()

        ZipFile(cbzFile, charset).use { zipFile ->
            val entries = zipFile.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                totalEntriesCount++
                val cleanPath = normalizeArchiveEntryPath(entry.name)
                if (cleanPath.isEmpty() || entry.isDirectory) continue

                val fileNameOnly = cleanPath.substringAfterLast('/')
                if (isIgnoredSystemOrHiddenPath(cleanPath, fileNameOnly)) {
                    continue
                }

                // Vérification Zip-Slip stricte
                val outFile = File(targetDir, cleanPath)
                val outCanonical = outFile.canonicalPath
                if (!outCanonical.startsWith(targetCanonical + File.separator) && outCanonical != targetCanonical) {
                    onLog?.invoke("Entrée ignorée (chemin non sécurisé) : ${entry.name}")
                    continue
                }

                try {
                    if (FileValidator.isSupportedImageName(fileNameOnly)) {
                        writeZipEntry(zipFile, entry, outFile, buffer)
                        if (outFile.exists() && outFile.length() > 0L) {
                            extractedEntries.add(cleanPath to outFile)
                        }
                    } else if (!FileValidator.isKnownMetadataName(fileNameOnly)) {
                        // Cas des images sans extension ou avec extension inhabituelle : détection par en-tête binaire
                        val head = ByteArray(16)
                        val headLen = zipFile.getInputStream(entry).use { it.read(head) }
                        if (headLen > 0 && FileValidator.hasSupportedImageMagicBytes(head, headLen)) {
                            writeZipEntry(zipFile, entry, outFile, buffer)
                            if (outFile.exists() && outFile.length() > 0L && FileValidator.isValidImageFile(outFile)) {
                                extractedEntries.add(cleanPath to outFile)
                            } else {
                                outFile.delete()
                            }
                        } else if (depth < MAX_NESTED_DEPTH && FileValidator.isSupportedArchiveName(fileNameOnly)) {
                            writeZipEntry(zipFile, entry, outFile, buffer)
                            if (outFile.exists() && outFile.length() > 0L) {
                                nestedArchives.add(cleanPath to outFile)
                            }
                        } else if (skippedSamples.size < 5) {
                            skippedSamples.add(cleanPath)
                        }
                    }
                } catch (entryErr: Exception) {
                    if (outFile.exists()) outFile.delete()
                    onLog?.invoke("Entrée corrompue ignorée ($cleanPath) : ${entryErr.message}")
                }
            }
        }

        // Si aucune image directe mais des sous-archives CBZ/ZIP existent (ex: tome contenant des chapitres)
        if (extractedEntries.isEmpty() && nestedArchives.isNotEmpty() && depth < MAX_NESTED_DEPTH) {
            val sortedNested = NaturalSort.sortBy(nestedArchives) { it.first }
            for ((nestedIdx, pair) in sortedNested.withIndex()) {
                val (nestedName, nestedFile) = pair
                val nestedDirName = String.format(java.util.Locale.US, "_nested_%04d_%s", nestedIdx, nestedFile.nameWithoutExtension)
                val nestedDir = File(targetDir, nestedDirName)
                try {
                    val subImages = extractFromFileInternal(nestedFile, nestedDir, depth + 1, onLog)
                    for (subFile in subImages) {
                        val rel = subFile.relativeToOrNull(nestedDir)?.path?.replace('\\', '/') ?: subFile.name
                        extractedEntries.add("$nestedName/$rel" to subFile)
                    }
                } catch (e: Exception) {
                    onLog?.invoke("Sous-archive ignorée ($nestedName) : ${e.message}")
                } finally {
                    nestedFile.delete()
                }
            }
        }

        if (extractedEntries.isEmpty()) {
            val detail = if (skippedSamples.isNotEmpty()) {
                "Entrées ignorées : ${skippedSamples.joinToString(", ")}"
            } else {
                "Total entrées lues : $totalEntriesCount"
            }
            onLog?.invoke("Aucune image compatible trouvée dans '${cbzFile.name}' ($detail).")
        }

        return NaturalSort.sortBy(extractedEntries) { it.first }.map { it.second }
    }

    private fun writeZipEntry(zipFile: ZipFile, entry: ZipEntry, outFile: File, buffer: ByteArray) {
        outFile.parentFile?.mkdirs()
        zipFile.getInputStream(entry).use { input ->
            FileOutputStream(outFile).use { fos ->
                var len = input.read(buffer)
                while (len > 0) {
                    fos.write(buffer, 0, len)
                    len = input.read(buffer)
                }
            }
        }
    }

    fun extractFromStream(
        inputStream: InputStream,
        targetDir: File,
        onLog: ((String) -> Unit)? = null,
        charset: Charset = Charsets.UTF_8
    ): List<File> {
        if (!targetDir.exists()) targetDir.mkdirs()
        val targetCanonical = targetDir.canonicalPath
        val extractedEntries = mutableListOf<Pair<String, File>>()
        val buffer = ByteArray(16384)

        ZipInputStream(inputStream.buffered(), charset).use { zis ->
            var entry: ZipEntry? = zis.nextEntry
            while (entry != null) {
                val cleanPath = normalizeArchiveEntryPath(entry.name)
                if (cleanPath.isNotEmpty() && !entry.isDirectory) {
                    val fileNameOnly = cleanPath.substringAfterLast('/')
                    if (!isIgnoredSystemOrHiddenPath(cleanPath, fileNameOnly)) {
                        val outFile = File(targetDir, cleanPath)
                        val outCanonical = outFile.canonicalPath
                        if (!outCanonical.startsWith(targetCanonical + File.separator) && outCanonical != targetCanonical) {
                            onLog?.invoke("Entrée ignorée (chemin non sécurisé) : ${entry.name}")
                        } else if (FileValidator.isSupportedImageName(fileNameOnly)) {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos ->
                                var len = zis.read(buffer)
                                while (len > 0) {
                                    fos.write(buffer, 0, len)
                                    len = zis.read(buffer)
                                }
                            }
                            if (outFile.exists() && outFile.length() > 0L) {
                                extractedEntries.add(cleanPath to outFile)
                            }
                        } else if (!FileValidator.isKnownMetadataName(fileNameOnly)) {
                            // Vérification par magic bytes pour fichiers images sans extension
                            val firstChunkLen = zis.read(buffer)
                            if (firstChunkLen > 0 && FileValidator.hasSupportedImageMagicBytes(buffer, firstChunkLen)) {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos ->
                                    fos.write(buffer, 0, firstChunkLen)
                                    var len = zis.read(buffer)
                                    while (len > 0) {
                                        fos.write(buffer, 0, len)
                                        len = zis.read(buffer)
                                    }
                                }
                                if (outFile.exists() && outFile.length() > 0L && FileValidator.isValidImageFile(outFile)) {
                                    extractedEntries.add(cleanPath to outFile)
                                } else {
                                    outFile.delete()
                                }
                            }
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        return NaturalSort.sortBy(extractedEntries) { it.first }.map { it.second }
    }

    /**
     * Extrait uniquement la première page valide d'un CBZ sous forme de miniature JPEG en cache.
     * Utilise ZipFile pour trier les noms avant de décompresser une seule entrée.
     */
    fun extractCoverThumbnail(
        context: Context,
        cbzUri: Uri,
        cacheThumbFile: File,
        maxWidth: Int = 280,
        maxHeight: Int = 400
    ): File? {
        cacheThumbFile.parentFile?.mkdirs()
        val tempArchive = File(cacheThumbFile.parentFile, "_thumb_src_${UUID.randomUUID().toString().take(8)}.cbz")
        return try {
            val stream = context.contentResolver.openInputStream(cbzUri) ?: return null
            stream.use { input ->
                FileOutputStream(tempArchive).use { fos ->
                    input.copyTo(fos)
                }
            }
            if (!tempArchive.exists() || tempArchive.length() <= 0L) return null

            var rawBytes: ByteArray? = null
            for (charset in CHARSET_CANDIDATES) {
                val found = runCatching {
                    ZipFile(tempArchive, charset).use { zipFile ->
                        val candidates = mutableListOf<Pair<String, ZipEntry>>()
                        val unknownCandidates = mutableListOf<Pair<String, ZipEntry>>()
                        val entries = zipFile.entries()
                        while (entries.hasMoreElements()) {
                            val entry = entries.nextElement()
                            val cleanPath = normalizeArchiveEntryPath(entry.name)
                            if (cleanPath.isEmpty() || entry.isDirectory) continue
                            val fileNameOnly = cleanPath.substringAfterLast('/')
                            if (isIgnoredSystemOrHiddenPath(cleanPath, fileNameOnly)) continue
                            if (FileValidator.isSupportedImageName(fileNameOnly)) {
                                candidates.add(cleanPath to entry)
                            } else if (!FileValidator.isKnownMetadataName(fileNameOnly) &&
                                !FileValidator.isSupportedArchiveName(fileNameOnly)
                            ) {
                                unknownCandidates.add(cleanPath to entry)
                            }
                        }
                        var firstEntry = NaturalSort.sortBy(candidates) { it.first }.firstOrNull()?.second
                        if (firstEntry == null && unknownCandidates.isNotEmpty()) {
                            val sortedUnknown = NaturalSort.sortBy(unknownCandidates) { it.first }
                            val head = ByteArray(16)
                            for ((_, entry) in sortedUnknown.take(5)) {
                                val headLen = zipFile.getInputStream(entry).use { it.read(head) }
                                if (headLen > 0 && FileValidator.hasSupportedImageMagicBytes(head, headLen)) {
                                    firstEntry = entry
                                    break
                                }
                            }
                        }
                        if (firstEntry == null) return@use null
                        val baos = ByteArrayOutputStream()
                        val buf = ByteArray(16384)
                        zipFile.getInputStream(firstEntry).use { entryStream ->
                            var r = entryStream.read(buf)
                            while (r > 0) {
                                baos.write(buf, 0, r)
                                r = entryStream.read(buf)
                            }
                        }
                        baos.toByteArray()
                    }
                }
                if (found.isSuccess) {
                    rawBytes = found.getOrNull()
                    break
                } else {
                    val err = found.exceptionOrNull()
                    if (err !is IllegalArgumentException && err !is ZipException) {
                        break
                    }
                }
            }

            if (rawBytes == null || rawBytes.isEmpty()) return null

            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
            if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null

            val sampleSize = computeInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, maxWidth, maxHeight)
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts) ?: return null

            FileOutputStream(cacheThumbFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 82, fos)
            }
            bmp.recycle()
            cacheThumbFile
        } catch (_: Exception) {
            null
        } finally {
            if (tempArchive.exists()) {
                tempArchive.delete()
            }
        }
    }

    internal fun normalizeArchiveEntryPath(rawName: String): String {
        var path = rawName.replace('\\', '/').trim()
        while (path.startsWith("./")) {
            path = path.removePrefix("./")
        }
        path = path.trimStart('/')
        return path
    }

    internal fun isIgnoredSystemOrHiddenPath(cleanPath: String, fileNameOnly: String): Boolean {
        if (fileNameOnly.isEmpty()) return true
        val segments = cleanPath.split('/')
        if (segments.any { seg ->
                seg.equals("__MACOSX", ignoreCase = true) ||
                    seg == "." ||
                    seg == ".." ||
                    seg.startsWith(".")
            }
        ) {
            return true
        }
        val lowerName = fileNameOnly.lowercase(java.util.Locale.ROOT)
        return lowerName == "thumbs.db" || lowerName == "desktop.ini"
    }

    private fun computeInSampleSize(srcW: Int, srcH: Int, reqW: Int, reqH: Int): Int {
        var inSampleSize = 1
        if (srcH > reqH || srcW > reqW) {
            val halfH = srcH / 2
            val halfW = srcW / 2
            while ((halfH / inSampleSize) >= reqH && (halfW / inSampleSize) >= reqW) {
                inSampleSize *= 2
            }
        }
        return inSampleSize.coerceAtLeast(1)
    }
}
