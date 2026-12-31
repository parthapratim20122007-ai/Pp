package com.example.audio

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.example.model.TextUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

private const val TAG = "DeviceTtsPlayer"

data class DeviceTtsState(
    val isReady: Boolean = false,
    val isSpeaking: Boolean = false,
    val currentTitle: String = "",
    val activeVoiceLabel: String = "System Male (Free)",
    val speed: Float = 1.0f,
    val currentPart: Int = 0,
    val totalParts: Int = 0,
    val progressFraction: Float = 0f,
    val error: String? = null,
)

/**
 * Truly unlimited, zero-quota, instant on-device Hinglish reader backed by Android's
 * built-in TextToSpeech engine. Prioritizes Indian English / Hindi male voices when installed.
 */
class DeviceTtsPlayer(context: Context) {
    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var isInitialized = false
    private var pendingSpeak: (() -> Unit)? = null
    private var currentChunks: List<String> = emptyList()
    private var currentSpeechRate: Float = 1.0f
    private var onFinishedCallback: (() -> Unit)? = null
    private var activeSessionId: Long = 0L

    private val _state = MutableStateFlow(DeviceTtsState())
    val state: StateFlow<DeviceTtsState> = _state.asStateFlow()

    init {
        ensureEngine()
    }

    private fun ensureEngine() {
        if (tts != null) return
        try {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    isInitialized = true
                    val selectedLabel = configureBestIndianVoice()
                    attachListener()
                    _state.update {
                        it.copy(
                            isReady = true,
                            activeVoiceLabel = selectedLabel,
                            error = null,
                        )
                    }
                    val action = pendingSpeak
                    pendingSpeak = null
                    action?.invoke()
                } else {
                    Log.e(TAG, "TextToSpeech init failed with status=$status")
                    _state.update {
                        it.copy(
                            isReady = false,
                            isSpeaking = false,
                            error = "Phone TTS engine available nahi hai. Settings → Speech Services enable karein.",
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Unable to create TextToSpeech engine", e)
            _state.update {
                it.copy(
                    isReady = false,
                    isSpeaking = false,
                    error = "Device TTS start nahi ho paya.",
                )
            }
        }
    }

    private fun configureBestIndianVoice(): String {
        val engine = tts ?: return "System Voice"
        val indianLocale = Locale("en", "IN")
        val hindiLocale = Locale("hi", "IN")

        // Prefer installed en-IN or hi-IN male voice hints (Google TTS naming convention)
        val voices = runCatching { engine.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        val maleHints = listOf("male", "-end-", "-ene-", "-hid-", "-hie-", "-hif-", "#male")

        fun scoreVoice(v: Voice): Int {
            var score = 0
            val loc = v.locale
            if (loc.country.equals("IN", ignoreCase = true)) score += 40
            if (loc.language.equals("en", ignoreCase = true)) score += 20
            if (loc.language.equals("hi", ignoreCase = true)) score += 22
            val nameLower = v.name.lowercase(Locale.US)
            if (maleHints.any { nameLower.contains(it) }) score += 30
            if (nameLower.contains("local") || !v.isNetworkConnectionRequired) score += 10
            if (v.quality >= Voice.QUALITY_HIGH) score += 8
            return score
        }

        val best = voices
            .filter {
                it.locale.language.equals("hi", ignoreCase = true) ||
                    (it.locale.language.equals("en", ignoreCase = true) && it.locale.country.equals("IN", ignoreCase = true))
            }
            .maxByOrNull { scoreVoice(it) }

        if (best != null) {
            runCatching { engine.voice = best }
            engine.setPitch(0.92f) // Warm natural male register
            val label = if (best.locale.language.equals("hi", ignoreCase = true)) {
                "Hindi/Hinglish (Unlimited)"
            } else {
                "Indian Hinglish (Unlimited)"
            }
            return label
        }

        // Fallback to en-IN / hi-IN / device default locale
        val rEn = engine.setLanguage(indianLocale)
        if (rEn == TextToSpeech.LANG_MISSING_DATA || rEn == TextToSpeech.LANG_NOT_SUPPORTED) {
            val rHi = engine.setLanguage(hindiLocale)
            if (rHi == TextToSpeech.LANG_MISSING_DATA || rHi == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.getDefault())
            }
        }
        engine.setPitch(0.92f)
        return "System Voice (Unlimited)"
    }

    private fun attachListener() {
        val engine = tts ?: return
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                val (sid, idx) = parseUtteranceId(utteranceId) ?: return
                if (sid != activeSessionId) return
                val total = currentChunks.size.coerceAtLeast(1)
                _state.update {
                    it.copy(
                        isSpeaking = true,
                        currentPart = idx + 1,
                        totalParts = total,
                        progressFraction = idx.toFloat() / total.toFloat(),
                        error = null,
                    )
                }
            }

            override fun onDone(utteranceId: String?) {
                val (sid, idx) = parseUtteranceId(utteranceId) ?: return
                if (sid != activeSessionId) return
                val total = currentChunks.size.coerceAtLeast(1)
                val isLast = idx + 1 >= total
                _state.update {
                    it.copy(
                        isSpeaking = !isLast,
                        progressFraction = (idx + 1).toFloat() / total.toFloat(),
                    )
                }
                if (isLast) {
                    onFinishedCallback?.invoke()
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                handleUtteranceError(utteranceId)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                handleUtteranceError(utteranceId)
            }

            private fun handleUtteranceError(utteranceId: String?) {
                val (sid, _) = parseUtteranceId(utteranceId) ?: return
                if (sid != activeSessionId) return
                _state.update {
                    it.copy(
                        isSpeaking = false,
                        error = "Device voice read karte waqt error aaya.",
                    )
                }
            }
        })
    }

    private fun parseUtteranceId(id: String?): Pair<Long, Int>? {
        if (id.isNullOrBlank()) return null
        val parts = id.split(':')
        if (parts.size != 2) return null
        val sid = parts[0].toLongOrNull() ?: return null
        val idx = parts[1].toIntOrNull() ?: return null
        return sid to idx
    }

    fun speak(
        text: String,
        speed: Float = 1.0f,
        onFinished: (() -> Unit)? = null,
    ) {
        val cleaned = TextUtils.prepareForSpeech(text)
        if (cleaned.isBlank()) return

        currentSpeechRate = speed.coerceIn(0.6f, 2.5f)
        onFinishedCallback = onFinished
        currentChunks = TextUtils.splitIntoChunks(cleaned, maxChars = 1400)
        if (currentChunks.isEmpty()) return

        val title = TextUtils.deriveTitle(text)
        _state.update {
            it.copy(
                currentTitle = title,
                speed = currentSpeechRate,
                currentPart = 1,
                totalParts = currentChunks.size,
                progressFraction = 0f,
                isSpeaking = true,
                error = null,
            )
        }

        val runBlock: () -> Unit = {
            val engine = tts
            if (engine == null || !isInitialized) {
                _state.update {
                    it.copy(
                        isSpeaking = false,
                        error = "Phone TTS engine abhi ready nahi hai.",
                    )
                }
            } else {
                activeSessionId++
                val sid = activeSessionId
                engine.stop()
                engine.setSpeechRate(currentSpeechRate)
                engine.setPitch(0.92f)
                currentChunks.forEachIndexed { idx, chunk ->
                    val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                    val params = Bundle()
                    engine.speak(chunk, mode, params, "$sid:$idx")
                }
            }
        }

        if (isInitialized && tts != null) {
            runBlock()
        } else {
            pendingSpeak = runBlock
            ensureEngine()
        }
    }

    fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.6f, 2.5f)
        currentSpeechRate = clamped
        runCatching { tts?.setSpeechRate(clamped) }
        _state.update { it.copy(speed = clamped) }
    }

    fun stop() {
        activeSessionId++
        pendingSpeak = null
        runCatching { tts?.stop() }
        _state.update {
            it.copy(
                isSpeaking = false,
                progressFraction = 0f,
            )
        }
    }

    fun release() {
        activeSessionId++
        pendingSpeak = null
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        isInitialized = false
    }
}
