package com.example.core.engine

import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import com.example.core.models.SourceKind
import java.io.File
import java.io.FileInputStream
import java.util.Locale

/**
 * Validation et utilitaires fichiers fidèles à utils/constants.py, utils/helpers.py et core/validator.py
 */
object FileValidator {

    val SUPPORTED_IMAGE_EXTENSIONS = setOf(
        "png", "jpg", "jpeg", "jfif", "webp", "bmp", "tiff", "tif", "gif", "heic", "heif", "avif"
    )
    val NON_IMAGE_METADATA_EXTENSIONS = setOf(
        "xml", "txt", "json", "html", "htm", "nfo", "ini", "db", "sfv", "md5", "sha1", "url", "css", "js", "ds_store"
    )
    val SUPPORTED_ARCHIVE_EXTENSIONS = setOf("cbz", "zip")
    val SUPPORTED_PDF_EXTENSIONS = setOf("pdf")
    val SUPPORTED_CONTAINER_EXTENSIONS = SUPPORTED_ARCHIVE_EXTENSIONS + SUPPORTED_PDF_EXTENSIONS

    const val APP_VERSION = "2.8.0"
    const val DEFAULT_CUT_HEIGHT = 2200
    const val DEFAULT_IMAGE_QUALITY = 90
    const val MAX_GROUP_PIXELS_HIGH = 16_000_000L
    const val MAX_GROUP_PIXELS_LOW = 8_000_000L

    enum class ArchiveSignature {
        ZIP,
        RAR,
        SEVEN_ZIP,
        PDF,
        UNKNOWN
    }

    fun getExtension(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        val dotIdx = base.lastIndexOf('.')
        if (dotIdx <= 0 || dotIdx == base.length - 1) return ""
        return base.substring(dotIdx + 1).trim().lowercase(Locale.ROOT)
    }

    fun isSupportedImageName(name: String): Boolean =
        getExtension(name) in SUPPORTED_IMAGE_EXTENSIONS

    fun isKnownMetadataName(name: String): Boolean {
        val base = name.substringAfterLast('/').substringAfterLast('\\').lowercase(Locale.ROOT)
        if (base == "thumbs.db" || base == "desktop.ini" || base == ".ds_store") return true
        return getExtension(base) in NON_IMAGE_METADATA_EXTENSIONS
    }

    fun isSupportedArchiveName(name: String): Boolean =
        getExtension(name) in SUPPORTED_ARCHIVE_EXTENSIONS

    fun isSupportedPdfName(name: String): Boolean =
        getExtension(name) in SUPPORTED_PDF_EXTENSIONS

    fun detectSourceKind(name: String, mimeType: String? = null): SourceKind? {
        val ext = getExtension(name)
        val mime = mimeType?.lowercase(Locale.ROOT)
        return when {
            ext in SUPPORTED_ARCHIVE_EXTENSIONS ||
                mime?.contains("zip") == true ||
                mime?.contains("comicbook") == true ||
                mime?.contains("cbz") == true -> SourceKind.CBZ
            ext in SUPPORTED_PDF_EXTENSIONS || mime == "application/pdf" -> SourceKind.PDF
            ext in SUPPORTED_IMAGE_EXTENSIONS || mime?.startsWith("image/") == true -> SourceKind.IMAGE
            else -> null
        }
    }

    fun extensionFromMimeType(mimeType: String?): String? = when (mimeType?.lowercase(Locale.ROOT)) {
        "image/jpeg", "image/jpg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/bmp" -> "bmp"
        "image/heic" -> "heic"
        "image/heif" -> "heif"
        "image/avif" -> "avif"
        "image/tiff" -> "tiff"
        else -> null
    }

    fun hasSupportedImageMagicBytes(header: ByteArray, length: Int = header.size): Boolean {
        if (length < 4) return false
        // JPEG: FF D8 FF
        if (header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte() && header[2] == 0xFF.toByte()) {
            return true
        }
        // PNG: 89 50 4E 47
        if (header[0] == 0x89.toByte() && header[1] == 0x50.toByte() && header[2] == 0x4E.toByte() && header[3] == 0x47.toByte()) {
            return true
        }
        // GIF: GIF8
        if (header[0] == 'G'.code.toByte() && header[1] == 'I'.code.toByte() && header[2] == 'F'.code.toByte() && header[3] == '8'.code.toByte()) {
            return true
        }
        // BMP: BM
        if (header[0] == 'B'.code.toByte() && header[1] == 'M'.code.toByte()) {
            return true
        }
        // WEBP: RIFF....WEBP
        if (length >= 12 &&
            header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() && header[9] == 'E'.code.toByte() &&
            header[10] == 'B'.code.toByte() && header[11] == 'P'.code.toByte()
        ) {
            return true
        }
        // TIFF: II*\0 or MM\0*
        if ((header[0] == 0x49.toByte() && header[1] == 0x49.toByte() && header[2] == 0x2A.toByte() && header[3] == 0x00.toByte()) ||
            (header[0] == 0x4D.toByte() && header[1] == 0x4D.toByte() && header[2] == 0x00.toByte() && header[3] == 0x2A.toByte())
        ) {
            return true
        }
        // ISO BMFF (AVIF / HEIC / HEIF): ....ftyp + compatible brand
        if (length >= 12 &&
            header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
            header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte()
        ) {
            val brand = String(header, 8, 4, Charsets.US_ASCII).lowercase(Locale.ROOT)
            if (brand in setOf("avif", "avis", "heic", "heix", "hevc", "hevx", "mif1", "msf1")) {
                return true
            }
        }
        return false
    }

    fun detectArchiveSignature(file: File): ArchiveSignature {
        if (!file.exists() || !file.isFile || file.length() < 4L) return ArchiveSignature.UNKNOWN
        return try {
            val buf = ByteArray(16)
            val read = FileInputStream(file).use { it.read(buf) }
            detectArchiveSignature(buf, read)
        } catch (_: Exception) {
            ArchiveSignature.UNKNOWN
        }
    }

    fun detectArchiveSignature(buf: ByteArray, read: Int = buf.size): ArchiveSignature {
        if (read < 4) return ArchiveSignature.UNKNOWN
        return when {
            // ZIP: PK\x03\x04, PK\x05\x06, PK\x07\x08
            buf[0] == 0x50.toByte() && buf[1] == 0x4B.toByte() &&
                ((buf[2] == 0x03.toByte() && buf[3] == 0x04.toByte()) ||
                    (buf[2] == 0x05.toByte() && buf[3] == 0x06.toByte()) ||
                    (buf[2] == 0x07.toByte() && buf[3] == 0x08.toByte())) -> ArchiveSignature.ZIP
            // RAR: Rar!
            buf[0] == 0x52.toByte() && buf[1] == 0x61.toByte() && buf[2] == 0x72.toByte() && buf[3] == 0x21.toByte() ->
                ArchiveSignature.RAR
            // 7z: 37 7A BC AF 27 1C
            read >= 6 && buf[0] == 0x37.toByte() && buf[1] == 0x7A.toByte() &&
                buf[2] == 0xBC.toByte() && buf[3] == 0xAF.toByte() &&
                buf[4] == 0x27.toByte() && buf[5] == 0x1C.toByte() -> ArchiveSignature.SEVEN_ZIP
            // PDF: %PDF-
            read >= 5 && buf[0] == 0x25.toByte() && buf[1] == 0x50.toByte() &&
                buf[2] == 0x44.toByte() && buf[3] == 0x46.toByte() && buf[4] == 0x2D.toByte() ->
                ArchiveSignature.PDF
            else -> ArchiveSignature.UNKNOWN
        }
    }

    fun isValidImageFile(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return false
        if (isKnownMetadataName(file.name)) return false
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            opts.outWidth > 0 && opts.outHeight > 0
        } catch (_: Exception) {
            false
        }
    }

    fun readImageDimensions(file: File): Pair<Int, Int>? {
        return try {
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

            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90,
                ExifInterface.ORIENTATION_ROTATE_270,
                ExifInterface.ORIENTATION_TRANSPOSE,
                ExifInterface.ORIENTATION_TRANSVERSE -> opts.outHeight to opts.outWidth
                else -> opts.outWidth to opts.outHeight
            }
        } catch (_: Exception) {
            null
        }
    }

    fun getSafeFilename(name: String): String =
        name.replace(Regex("[\\\\/*?:\"<>|]"), "").trim().replace(" ", "_")

    fun getSafeFolderName(name: String): String =
        name.replace(Regex("[\\\\/*?:\"<>|]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')

    fun formatBytes(sizeInBytes: Long): String {
        var value = sizeInBytes.toDouble()
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var idx = 0
        while (value >= 1024.0 && idx < units.lastIndex) {
            value /= 1024.0
            idx++
        }
        return String.format(Locale.US, "%.2f %s", value, units[idx])
    }
}
