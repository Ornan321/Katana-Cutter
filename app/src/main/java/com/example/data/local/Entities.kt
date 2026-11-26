package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "history_entries")
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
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

@Entity(tableName = "saved_projects")
data class SavedProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val itemsJson: String,
    val totalSlicesGenerated: Int,
    val lastExportUri: String?
)

@Entity(tableName = "cutting_profiles")
data class ProfileEntity(
    @PrimaryKey val name: String,
    val displayName: String,
    val isBuiltIn: Boolean,
    val settingsJson: String
)
