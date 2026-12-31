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
import kotlinx.coroutines.withTimeout

private const val TAG = "HinglishTtsService"
private const val TTS_MODEL = "gemini-3.1-flash-tts-preview"
private const val CHUNK_TIMEOUT_MS = 45_000L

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
     * Does NOT translate or rewrite any words in [chunkText].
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
            appendLine("Read the exact text below aloud verbatim, word for word.")
            appendLine("Do NOT translate, do NOT rewrite, do NOT summarize, and do NOT add any intro, outro, or commentary.")
            appendLine("Speak with a natural, warm, clean Indian Hinglish male voice — authentic Hindi and English pronunciation as written, smooth pauses, zero robotic cadence.")
            appendLine("Delivery style: ${style.instruction}.")
            appendLine()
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
     * Synthesizes full text by splitting into clean paragraph chunks and merging into one WAV.
     */
    suspend fun synthesizeFullText(
        text: String,
        voice: VoiceProfile,
        style: DeliveryStyle,
        onProgress: (currentPart: Int, totalParts: Int) -> Unit,
    ): ByteArray {
        val chunks = TextUtils.splitIntoChunks(text, maxChars = 700)
        if (chunks.isEmpty()) {
            throw IllegalArgumentException("Please paste or enter some text first.")
        }

        val audioChunks = mutableListOf<PcmAudio>()
        chunks.forEachIndexed { index, chunk ->
            onProgress(index + 1, chunks.size)
            audioChunks.add(synthesizeChunk(chunk, voice, style))
        }

        return WavUtils.mergeChunksToWav(audioChunks, pauseMs = 180)
    }
}
