package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SavedClipDao {
    @Query("SELECT * FROM saved_clips ORDER BY isPinned DESC, createdAt DESC")
    fun observeAll(): Flow<List<SavedClip>>

    @Query("SELECT * FROM saved_clips WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): SavedClip?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(clip: SavedClip): Long

    @Query("UPDATE saved_clips SET audioFilePath = :path, durationMs = :durationMs WHERE id = :id")
    suspend fun updateAudio(id: Long, path: String, durationMs: Long)

    @Query("UPDATE saved_clips SET isPinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: Long, pinned: Boolean)

    @Query("DELETE FROM saved_clips WHERE id = :id")
    suspend fun deleteById(id: Long)
}
