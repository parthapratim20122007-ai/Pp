package com.example.audio

import android.content.Context
import android.content.Intent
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
    val activeVoiceLabel: String = "Hindi/Hinglish (Free)",
    val speed: Float = 1.0f,
    val currentPart: Int = 0,
    val totalParts: Int = 0,
    val progressFraction: Float = 0f,
    val error: String? = null,
)

/**
 * Truly unlimited, zero-quota, instant on-device Hinglish reader backed by Android's
 * built-in TextToSpeech engine. Uses hi-IN + smart Devanagari speech phonetics for
 * natural Hinglish reading (English words stay untouched), and en-IN for pure English.
 */
class DeviceTtsPlayer(context: Context) {
    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var isInitialized = false
    private var hindiVoice: Voice? = null
    private var englishIndiaVoice: Voice? = null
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
                    cacheBestVoices()
                    attachListener()
                    val defaultLabel = if (hindiVoice != null) {
                        "Hindi/Hinglish (Free)"
                    } else {
                        "System Voice (Free)"
                    }
                    _state.update {
                        it.copy(
                            isReady = true,
                            activeVoiceLabel = defaultLabel,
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

    private fun cacheBestVoices() {
        val engine = tts ?: return
        val voices = runCatching { engine.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        // Google TTS male voice IDs for hi-IN and en-IN
        val hindiMaleHints = listOf("male", "-hid-", "-hie-", "-hif-", "#male", "wavenet-b", "wavenet-c", "neural2-b", "neural2-c")
        val enMaleHints = listOf("male", "-end-", "-ene-", "#male", "wavenet-b", "wavenet-c", "neural2-b", "neural2-c")

        fun score(v: Voice, hints: List<String>): Int {
            var s = 0
            val nameLower = v.name.lowercase(Locale.US)
            if (v.locale.country.equals("IN", ignoreCase = true)) s += 30
            if (hints.any { nameLower.contains(it) }) s += 45
            if (v.quality >= Voice.QUALITY_HIGH) s += 15
            if (!v.isNetworkConnectionRequired) s += 12
            if (nameLower.contains("local")) s += 8
            return s
        }

        hindiVoice = voices
            .filter { it.locale.language.equals("hi", ignoreCase = true) }
            .maxByOrNull { score(it, hindiMaleHints) }

        englishIndiaVoice = voices
            .filter { it.locale.language.equals("en", ignoreCase = true) && it.locale.country.equals("IN", ignoreCase = true) }
            .maxByOrNull { score(it, enMaleHints) }
            ?: voices
                .filter { it.locale.language.equals("en", ignoreCase = true) }
                .maxByOrNull { score(it, enMaleHints) }
    }

    private fun applyVoiceForText(engine: TextToSpeech, isHinglish: Boolean): String {
        return if (isHinglish) {
            val hv = hindiVoice
            if (hv != null) {
                runCatching { engine.voice = hv }
            } else {
                engine.setLanguage(Locale("hi", "IN"))
            }
            engine.setPitch(0.93f) // Slightly deeper natural male register
            "Hindi/Hinglish (Unlimited)"
        } else {
            val ev = englishIndiaVoice
            if (ev != null) {
                runCatching { engine.voice = ev }
            } else {
                val res = engine.setLanguage(Locale("en", "IN"))
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    engine.setLanguage(Locale.getDefault())
                }
            }
            engine.setPitch(0.93f)
            "Indian English (Unlimited)"
        }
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

        val isHinglish = HinglishPhoneticHelper.isLikelyHinglish(cleaned)
        val spokenText = if (isHinglish) {
            HinglishPhoneticHelper.toSpokenHindiMixed(cleaned)
        } else {
            cleaned
        }

        currentSpeechRate = speed.coerceIn(0.6f, 2.5f)
        onFinishedCallback = onFinished
        currentChunks = TextUtils.splitIntoChunks(spokenText, maxChars = 1400)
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
                val label = applyVoiceForText(engine, isHinglish)
                _state.update { it.copy(activeVoiceLabel = label) }
                engine.setSpeechRate(currentSpeechRate)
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

    companion object {
        fun openVoiceSettings(context: Context) {
            val intent = Intent("com.android.settings.TTS_SETTINGS").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
        }
    }
}
