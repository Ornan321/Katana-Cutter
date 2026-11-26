package com.example.core.models

import kotlinx.serialization.Serializable

@Serializable
enum class OutputFormat(val label: String, val extension: String) {
    JPG("JPG", "jpg"),
    PNG("PNG", "png"),
    WEBP("WEBP", "webp");

    companion object {
        fun fromString(value: String?): OutputFormat = when (value?.uppercase()?.trim()) {
            "PNG" -> PNG
            "WEBP" -> WEBP
            else -> JPG
        }
    }
}

@Serializable
enum class NumberingStyle(val id: String, val displayLabel: String, val example: String) {
    THREE("001", "001, 002, 003... (Recommandé liseuses)", "001.jpg"),
    TWO("01", "01, 02, 03...", "01.jpg"),
    ONE("1", "1, 2, 3...", "1.jpg"),
    PAGE_DASH("page-001", "page-001, page-002...", "page-001.jpg"),
    PAGE_UNDER("page_001", "page_001, page_002...", "page_001.jpg");

    companion object {
        fun fromId(id: String?): NumberingStyle =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: THREE
    }
}

@Serializable
enum class AppFontStyle(val id: String, val displayName: String) {
    OTAKU_MODERN("Otaku Modern", "Otaku Manga (Acme)"),
    MANGA_SHONEN("Manga Shonen", "Manga Shonen (Bangers)"),
    MODERN_SANS("Modern Sans", "Modern Sans (Outfit)"),
    CLEAN("Clean", "Clean (Inter)"),
    SYSTEM_DEFAULT("System Default", "Système par défaut");

    companion object {
        fun fromId(id: String?): AppFontStyle =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: OTAKU_MODERN
    }
}

@Serializable
enum class DoublePageSplitMode(val id: String, val displayLabel: String) {
    OFF("OFF", "Désactivé"),
    RTL("RTL", "Manga (Droite → Gauche)"),
    LTR("LTR", "Webtoon / Comic (Gauche → Droite)");

    companion object {
        fun fromId(id: String?): DoublePageSplitMode =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: OFF
    }
}

@Serializable
enum class CutMode(val id: String, val displayLabel: String) {
    AUTO("AUTO", "Automatique"),
    INTELLIGENT("INTELLIGENT", "Intelligent"),
    MANUAL("MANUAL", "Manuel");

    companion object {
        fun fromId(id: String?): CutMode =
            entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: INTELLIGENT
    }
}

@Serializable
data class CutterSettings(
    val maxCutHeight: Int = 2200,
    val imageQuality: Int = 90,
    val outputFormat: OutputFormat = OutputFormat.JPG,
    val numberingStyle: NumberingStyle = NumberingStyle.THREE,
    val fontFamily: AppFontStyle = AppFontStyle.OTAKU_MODERN,
    val darkTheme: Boolean = true,
    val maxThreads: Int = 4,
    val autoCleanTemp: Boolean = true,
    val defaultExportTreeUri: String? = null,
    val defaultExportDisplayName: String? = null,
    val intelligentSplit: Boolean = true,
    val cutMode: CutMode? = null,
    val sensitivity: Int = 50,
    val marginCrop: Boolean = false,
    val enableGrouping: Boolean = true,
    val exportAsCbz: Boolean = false,
    val cbzInChapterSubfolder: Boolean = false,
    val exportInGlobalFolder: Boolean = false,
    val doublePageSplitMode: DoublePageSplitMode = DoublePageSplitMode.OFF
) {
    fun resolvedCutMode(): CutMode =
        cutMode ?: if (intelligentSplit) CutMode.INTELLIGENT else CutMode.AUTO
}

@Serializable
enum class SourceKind {
    IMAGE,
    CBZ,
    PDF
}

@Serializable
data class ExtractedPage(
    val pageIndex: Int,
    val filePath: String,
    val name: String,
    val width: Int = 0,
    val height: Int = 0
)

@Serializable
data class ProjectChapterItem(
    val id: String,
    val displayName: String,
    val uriString: String,
    val sourceKind: SourceKind,
    val width: Int = 0,
    val height: Int = 0,
    val sizeBytes: Long = 0L,
    val thumbnailPath: String? = null,
    val pageCount: Int = 1,
    val extractedDirPath: String? = null,
    val pages: List<ExtractedPage> = emptyList(),
    val extractionCompleted: Boolean = false
)

@Serializable
data class SavedProject(
    val id: Long = 0L,
    val name: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val items: List<ProjectChapterItem>,
    val totalSlicesGenerated: Int = 0,
    val lastExportUri: String? = null
)

data class SliceItem(
    val index: Int,
    val name: String,
    val localCachePath: String,
    val exportedUriString: String? = null,
    val width: Int = 0,
    val height: Int = 0
)

@Serializable
enum class NotificationLevel {
    INFO,
    SUCCESS,
    WARNING,
    ERROR
}

data class AppNotification(
    val id: String,
    val level: NotificationLevel,
    val title: String,
    val message: String,
    val timestamp: String
)

data class LogEntry(
    val id: Long,
    val timestamp: String,
    val level: String,
    val message: String
)

@Serializable
data class HistoryRecord(
    val id: Long = 0L,
    val projectName: String,
    val timestampLabel: String,
    val createdAtMillis: Long,
    val sourceSummary: String,
    val destinationDisplay: String,
    val pagesProcessed: Int,
    val slicesCreated: Int,
    val status: String,
    val executionTimeSeconds: Double
)

@Serializable
data class CuttingProfile(
    val name: String,
    val displayName: String,
    val isBuiltIn: Boolean,
    val settings: CutterSettings
)

enum class TaskPhase(val label: String) {
    READY("PRÊT"),
    EXTRACTING("EXTRACTION"),
    STITCHING("ASSEMBLAGE"),
    CUTTING("DÉCOUPE"),
    EXPORTING("EXPORTATION"),
    COMPLETED("TERMINÉ"),
    CANCELLED("ANNULÉ"),
    ERROR("ERREUR")
}

data class ProcessingProgress(
    val isRunning: Boolean = false,
    val phase: TaskPhase = TaskPhase.READY,
    val progressPercent: Int = 0,
    val statusText: String = "PRÊT",
    val totalImages: Int = 0,
    val processedImages: Int = 0,
    val slicesGenerated: Int = 0,
    val speedImagesPerSec: Double = 0.0
)

data class HardwareStats(
    val cpuLoadPercent: Int = 0,
    val activeThreads: Int = 1,
    val ramUsedGb: Float = 0f,
    val ramTotalGb: Float = 0f,
    val jvmHeapUsedMb: Int = 0,
    val jvmHeapMaxMb: Int = 0
)
