package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history_entries ORDER BY createdAtMillis DESC LIMIT 100")
    fun observeHistory(): Flow<List<HistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: HistoryEntity): Long

    @Query("DELETE FROM history_entries WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM history_entries")
    suspend fun clearAll()
}

@Dao
interface ProjectDao {
    @Query("SELECT * FROM saved_projects ORDER BY updatedAtMillis DESC")
    fun observeProjects(): Flow<List<SavedProjectEntity>>

    @Query("SELECT * FROM saved_projects WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): SavedProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(project: SavedProjectEntity): Long

    @Query("DELETE FROM saved_projects WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface ProfileDao {
    @Query("SELECT * FROM cutting_profiles ORDER BY isBuiltIn DESC, displayName ASC")
    fun observeProfiles(): Flow<List<ProfileEntity>>

    @Query("SELECT * FROM cutting_profiles WHERE name = :name LIMIT 1")
    suspend fun getByName(name: String): ProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: ProfileEntity)

    @Query("DELETE FROM cutting_profiles WHERE name = :name AND isBuiltIn = 0")
    suspend fun deleteCustom(name: String)
}
