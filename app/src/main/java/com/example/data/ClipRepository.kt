package com.example.data

import android.content.Context
import android.util.Log
import com.example.model.DeliveryStyle
import com.example.model.TextUtils
import com.example.model.VoiceProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "ClipRepository"
private const val AUDIO_DIR = "audio_clips"

class ClipRepository(
    private val context: Context,
    private val dao: SavedClipDao,
) {
    val allClips: Flow<List<SavedClip>> = dao.observeAll()

    private val audioDir: File
        get() = File(context.filesDir, AUDIO_DIR).apply { if (!exists()) mkdirs() }

    suspend fun saveAudioFile(clipId: Long, wavBytes: ByteArray): File = withContext(Dispatchers.IO) {
        val file = File(audioDir, "clip_${clipId}.wav")
        file.writeBytes(wavBytes)
        file
    }

    suspend fun createClip(
        sourceText: String,
        voice: VoiceProfile,
        style: DeliveryStyle,
        durationMs: Long = 0L,
        audioFilePath: String? = null,
    ): Long {
        val clip = SavedClip(
            title = TextUtils.deriveTitle(sourceText),
            sourceText = sourceText,
            voiceId = voice.id,
            styleId = style.id,
            wordCount = TextUtils.countWords(sourceText),
            durationMs = durationMs,
            audioFilePath = audioFilePath,
        )
        return dao.insert(clip)
    }

    suspend fun attachAudio(clipId: Long, file: File, durationMs: Long) {
        dao.updateAudio(clipId, file.absolutePath, durationMs)
    }

    suspend fun togglePin(clip: SavedClip) {
        dao.setPinned(clip.id, !clip.isPinned)
    }

    suspend fun deleteClip(clip: SavedClip) {
        withContext(Dispatchers.IO) {
            clip.audioFilePath?.let { path ->
                runCatching {
                    val f = File(path)
                    if (f.exists()) f.delete()
                }.onFailure {
                    Log.w(TAG, "Failed to delete audio file at $path", it)
                }
            }
        }
        dao.deleteById(clip.id)
    }
}
