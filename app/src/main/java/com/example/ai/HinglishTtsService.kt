package com.example.ai

import android.util.Log
import com.example.audio.PcmAudio
import com.example.audio.WavUtils
import com.example.model.DeliveryStyle
import com.example.model.TextUtils
import com.example.model.VoiceProfile
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout

private const val TAG = "HinglishTtsService"
private const val TTS_MODEL = "gemini-3.1-flash-tts-preview"
private const val CHUNK_TIMEOUT_MS = 35_000L

class HinglishTtsService {
    private val modelCache = mutableMapOf<String, GenerativeModel>()

    @OptIn(PublicPreviewAPI::class)
    private fun getModelForVoice(voice: VoiceProfile): GenerativeModel {
        return modelCache.getOrPut(voice.apiVoiceName) {
            Firebase.ai.generativeModel(
                modelName = TTS_MODEL,
                generationConfig = generationConfig {
                    responseModalities = listOf(ResponseModality.AUDIO)
                    speechConfig = SpeechConfig(voice = Voice(voice.apiVoiceName))
                }
            )
        }
    }

    /**
     * Synthesizes a single text chunk verbatim using a natural Hinglish male voice.
     * Concise prompt minimizes token overhead for faster time-to-first-audio.
     */
    suspend fun synthesizeChunk(
        chunkText: String,
        voice: VoiceProfile,
        style: DeliveryStyle,
    ): PcmAudio {
        val cleaned = TextUtils.prepareForSpeech(chunkText)
        if (cleaned.isBlank()) {
            throw IllegalArgumentException("Text chunk is empty.")
        }

        val prompt = buildString {
            append("Read verbatim without translating or adding words. Natural Indian Hinglish male voice, ")
            append(style.instruction)
            append(":\n\n")
            append(cleaned)
        }

        val model = getModelForVoice(voice)

        try {
            val response = withTimeout(CHUNK_TIMEOUT_MS) {
                model.generateContent(prompt)
            }

            val audioPart = response.candidates
                .asSequence()
                .flatMap { it.content.parts.asSequence() }
                .filterIsInstance<InlineDataPart>()
                .firstOrNull { part ->
                    part.inlineData.isNotEmpty() && part.mimeType.startsWith("audio/", ignoreCase = true)
                }
                ?: response.candidates
                    .asSequence()
                    .flatMap { it.content.parts.asSequence() }
                    .filterIsInstance<InlineDataPart>()
                    .firstOrNull { it.inlineData.isNotEmpty() }

            if (audioPart == null) {
                val returnedText = runCatching { response.text }.getOrNull()
                Log.e(TAG, "No audio InlineDataPart returned by $TTS_MODEL. text=${returnedText?.take(120)}")
                throw IllegalStateException("Voice service did not return audio. Please try again.")
            }

            return WavUtils.toPcmAudio(audioPart.inlineData, audioPart.mimeType)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "TTS request timed out after ${CHUNK_TIMEOUT_MS}ms", e)
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "TTS synthesis failed for voice=${voice.apiVoiceName}", e)
            throw e
        }
    }

    /**
     * Progressive synthesis for fast time-to-first-audio:
     * - Emits the small opening chunk immediately as soon as it returns.
     * - Pre-fetches up to 2 upcoming chunks in parallel while earlier audio plays.
     * - Returns the final merged WAV bytes of all chunks for offline Library replay & sharing.
     */
    suspend fun synthesizeProgressive(
        text: String,
        voice: VoiceProfile,
        style: DeliveryStyle,
        onChunkReady: suspend (index: Int, total: Int, pcm: PcmAudio) -> Unit,
    ): ByteArray = coroutineScope {
        val chunks = if (text.trim().length <= 1400) {
            listOf(text.trim())
        } else {
            TextUtils.splitIntoProgressiveChunks(text, firstChunkMax = 1000, restChunkMax = 1200)
        }
        if (chunks.isEmpty()) {
            throw IllegalArgumentException("Please paste or enter some text first.")
        }

        // Launch bounded parallel requests (2 at a time) so Part 2 is ready while Part 1 speaks.
        val semaphore = Semaphore(2)
        val deferredChunks = chunks.map { chunk ->
            async {
                semaphore.withPermit {
                    synthesizeChunk(chunk, voice, style)
                }
            }
        }

        val orderedAudio = mutableListOf<PcmAudio>()
        for (i in deferredChunks.indices) {
            val pcm = deferredChunks[i].await()
            orderedAudio.add(pcm)
            onChunkReady(i, chunks.size, pcm)
        }

        WavUtils.mergeChunksToWav(orderedAudio, pauseMs = 150)
    }
}
