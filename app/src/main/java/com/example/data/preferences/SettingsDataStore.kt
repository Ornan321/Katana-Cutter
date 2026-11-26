package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.models.AppFontStyle
import com.example.core.models.CutMode
import com.example.core.models.CutterSettings
import com.example.core.models.DoublePageSplitMode
import com.example.core.models.NumberingStyle
import com.example.core.models.OutputFormat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.katanaSettingsStore: DataStore<Preferences> by preferencesDataStore(name = "katana_settings")

class SettingsDataStore(private val context: Context) {

    private object Keys {
        val MAX_CUT_HEIGHT = intPreferencesKey("max_cut_height")
        val IMAGE_QUALITY = intPreferencesKey("image_quality")
        val OUTPUT_FORMAT = stringPreferencesKey("output_format")
        val NUMBERING_STYLE = stringPreferencesKey("numbering_style")
        val FONT_FAMILY = stringPreferencesKey("font_family")
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val MAX_THREADS = intPreferencesKey("max_threads")
        val AUTO_CLEAN_TEMP = booleanPreferencesKey("auto_clean_temp")
        val DEFAULT_EXPORT_TREE_URI = stringPreferencesKey("default_export_tree_uri")
        val DEFAULT_EXPORT_DISPLAY_NAME = stringPreferencesKey("default_export_display_name")
        val INTELLIGENT_SPLIT = booleanPreferencesKey("intelligent_split")
        val CUT_MODE = stringPreferencesKey("cut_mode")
        val SENSITIVITY = intPreferencesKey("sensitivity")
        val MARGIN_CROP = booleanPreferencesKey("margin_crop")
        val ENABLE_GROUPING = booleanPreferencesKey("enable_grouping")
        val EXPORT_AS_CBZ = booleanPreferencesKey("export_as_cbz")
        val CBZ_IN_CHAPTER_SUBFOLDER = booleanPreferencesKey("cbz_in_chapter_subfolder")
        val EXPORT_IN_GLOBAL_FOLDER = booleanPreferencesKey("export_in_global_folder")
        val DOUBLE_PAGE_SPLIT_MODE = stringPreferencesKey("double_page_split_mode")
    }

    private fun mapPrefsToSettings(prefs: Preferences): CutterSettings {
        val legacyIntelligent = prefs[Keys.INTELLIGENT_SPLIT] ?: true
        val storedCutMode = prefs[Keys.CUT_MODE]?.let { CutMode.fromId(it) }
            ?: if (legacyIntelligent) CutMode.INTELLIGENT else CutMode.AUTO

        return CutterSettings(
            maxCutHeight = (prefs[Keys.MAX_CUT_HEIGHT] ?: 2200).coerceIn(100, 10000),
            imageQuality = (prefs[Keys.IMAGE_QUALITY] ?: 90).coerceIn(1, 100),
            outputFormat = OutputFormat.fromString(prefs[Keys.OUTPUT_FORMAT]),
            numberingStyle = NumberingStyle.fromId(prefs[Keys.NUMBERING_STYLE]),
            fontFamily = AppFontStyle.fromId(prefs[Keys.FONT_FAMILY]),
            darkTheme = prefs[Keys.DARK_THEME] ?: true,
            maxThreads = (prefs[Keys.MAX_THREADS] ?: 4).coerceIn(1, 4),
            autoCleanTemp = prefs[Keys.AUTO_CLEAN_TEMP] ?: true,
            defaultExportTreeUri = prefs[Keys.DEFAULT_EXPORT_TREE_URI],
            defaultExportDisplayName = prefs[Keys.DEFAULT_EXPORT_DISPLAY_NAME],
            intelligentSplit = storedCutMode == CutMode.INTELLIGENT,
            cutMode = storedCutMode,
            sensitivity = (prefs[Keys.SENSITIVITY] ?: 50).coerceIn(10, 100),
            marginCrop = prefs[Keys.MARGIN_CROP] ?: false,
            enableGrouping = prefs[Keys.ENABLE_GROUPING] ?: true,
            exportAsCbz = prefs[Keys.EXPORT_AS_CBZ] ?: false,
            cbzInChapterSubfolder = prefs[Keys.CBZ_IN_CHAPTER_SUBFOLDER] ?: false,
            exportInGlobalFolder = prefs[Keys.EXPORT_IN_GLOBAL_FOLDER] ?: false,
            doublePageSplitMode = DoublePageSplitMode.fromId(prefs[Keys.DOUBLE_PAGE_SPLIT_MODE])
        )
    }

    private fun writeSettingsToPrefs(prefs: androidx.datastore.preferences.core.MutablePreferences, settings: CutterSettings) {
        val resolvedMode = settings.resolvedCutMode()
        prefs[Keys.MAX_CUT_HEIGHT] = settings.maxCutHeight.coerceIn(100, 10000)
        prefs[Keys.IMAGE_QUALITY] = settings.imageQuality.coerceIn(1, 100)
        prefs[Keys.OUTPUT_FORMAT] = settings.outputFormat.label
        prefs[Keys.NUMBERING_STYLE] = settings.numberingStyle.id
        prefs[Keys.FONT_FAMILY] = settings.fontFamily.id
        prefs[Keys.DARK_THEME] = settings.darkTheme
        prefs[Keys.MAX_THREADS] = settings.maxThreads.coerceIn(1, 4)
        prefs[Keys.AUTO_CLEAN_TEMP] = settings.autoCleanTemp
        if (settings.defaultExportTreeUri != null) {
            prefs[Keys.DEFAULT_EXPORT_TREE_URI] = settings.defaultExportTreeUri
        } else {
            prefs.remove(Keys.DEFAULT_EXPORT_TREE_URI)
        }
        if (settings.defaultExportDisplayName != null) {
            prefs[Keys.DEFAULT_EXPORT_DISPLAY_NAME] = settings.defaultExportDisplayName
        } else {
            prefs.remove(Keys.DEFAULT_EXPORT_DISPLAY_NAME)
        }
        prefs[Keys.INTELLIGENT_SPLIT] = (resolvedMode == CutMode.INTELLIGENT)
        prefs[Keys.CUT_MODE] = resolvedMode.id
        prefs[Keys.SENSITIVITY] = settings.sensitivity.coerceIn(10, 100)
        prefs[Keys.MARGIN_CROP] = settings.marginCrop
        prefs[Keys.ENABLE_GROUPING] = settings.enableGrouping
        prefs[Keys.EXPORT_AS_CBZ] = settings.exportAsCbz
        prefs[Keys.CBZ_IN_CHAPTER_SUBFOLDER] = settings.cbzInChapterSubfolder
        prefs[Keys.EXPORT_IN_GLOBAL_FOLDER] = settings.exportInGlobalFolder
        prefs[Keys.DOUBLE_PAGE_SPLIT_MODE] = settings.doublePageSplitMode.id
    }

    val settingsFlow: Flow<CutterSettings> = context.katanaSettingsStore.data.map(::mapPrefsToSettings)

    suspend fun saveSettings(settings: CutterSettings) {
        context.katanaSettingsStore.edit { prefs ->
            writeSettingsToPrefs(prefs, settings)
        }
    }

    suspend fun updateSettings(transform: (CutterSettings) -> CutterSettings): CutterSettings {
        var result = CutterSettings()
        context.katanaSettingsStore.edit { prefs ->
            val current = mapPrefsToSettings(prefs)
            result = transform(current)
            writeSettingsToPrefs(prefs, result)
        }
        return result
    }

    suspend fun resetSettings(): CutterSettings {
        val defaults = CutterSettings()
        saveSettings(defaults)
        return defaults
    }
}
