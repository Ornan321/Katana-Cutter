package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.core.models.CutterSettings
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Database(
    entities = [HistoryEntity::class, SavedProjectEntity::class, ProfileEntity::class],
    version = 1,
    exportSchema = false
)
abstract class KatanaDatabase : RoomDatabase() {
    abstract fun historyDao(): HistoryDao
    abstract fun projectDao(): ProjectDao
    abstract fun profileDao(): ProfileDao

    companion object {
        @Volatile
        private var INSTANCE: KatanaDatabase? = null

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun getInstance(context: Context): KatanaDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    KatanaDatabase::class.java,
                    "katana_cutter.db"
                ).build().also { INSTANCE = it }
            }
        }

        suspend fun ensureDefaultProfiles(dao: ProfileDao) {
            val defaults = listOf(
                Triple(
                    "default",
                    "Défaut (Équilibré)",
                    CutterSettings()
                ),
                Triple(
                    "manga",
                    "Manga (Statique 3000px + Rogner)",
                    CutterSettings(
                        intelligentSplit = false,
                        maxCutHeight = 3000,
                        marginCrop = true,
                        sensitivity = 40
                    )
                ),
                Triple(
                    "webtoon",
                    "Webtoon (Smart 2200px)",
                    CutterSettings(
                        intelligentSplit = true,
                        maxCutHeight = 2200,
                        marginCrop = false,
                        sensitivity = 50
                    )
                )
            )
            for ((name, display, settings) in defaults) {
                if (dao.getByName(name) == null) {
                    dao.upsert(
                        ProfileEntity(
                            name = name,
                            displayName = display,
                            isBuiltIn = true,
                            settingsJson = json.encodeToString(settings)
                        )
                    )
                }
            }
        }
    }
}
