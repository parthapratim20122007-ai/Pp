package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "saved_clips")
data class SavedClip(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val sourceText: String,
    val voiceId: String,
    val styleId: String,
    val wordCount: Int,
    val durationMs: Long,
    val audioFilePath: String?,
    val isPinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)
