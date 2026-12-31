package com.example.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

private const val TAG = "AudioPlayerEngine"

data class PlayerState(
    val isPlaying: Boolean = false,
    val isPrepared: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1.0f,
    val activeFilePath: String? = null,
    val activeClipId: Long? = null,
    val activeTitle: String = "",
    val activeVoiceName: String = "",
    val isPreview: Boolean = false,
    val waveformPeaks: List<Float> = emptyList(),
)

class AudioPlayerEngine(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var mediaPlayer: MediaPlayer? = null
    private var progressJob: Job? = null
    private var focusRequest: AudioFocusRequest? = null

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                mediaPlayer?.setVolume(0.3f, 0.3f)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                mediaPlayer?.setVolume(1.0f, 1.0f)
            }
        }
    }

    fun playFile(
        file: File,
        title: String,
        voiceName: String,
        speed: Float,
        clipId: Long? = null,
        isPreview: Boolean = false,
        waveformPeaks: List<Float> = emptyList(),
        onError: ((String) -> Unit)? = null,
    ) {
        if (!file.exists() || file.length() == 0L) {
            onError?.invoke("Audio file missing or empty.")
            return
        }

        releaseMediaPlayer()

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val player = MediaPlayer()
        mediaPlayer = player

        try {
            player.setAudioAttributes(attrs)
            player.setDataSource(file.absolutePath)
            player.setOnPreparedListener { mp ->
                val totalMs = mp.duration.toLong().coerceAtLeast(0L)
                _state.update {
                    it.copy(
                        isPrepared = true,
                        isPlaying = true,
                        positionMs = 0L,
                        durationMs = totalMs,
                        speed = speed,
                        activeFilePath = file.absolutePath,
                        activeClipId = clipId,
                        activeTitle = title,
                        activeVoiceName = voiceName,
                        isPreview = isPreview,
                        waveformPeaks = waveformPeaks,
                    )
                }
                requestAudioFocus(attrs)
                applyPlaybackSpeed(mp, speed)
                mp.start()
                startProgressTicker()
            }
            player.setOnCompletionListener {
                stopProgressTicker()
                abandonAudioFocus()
                _state.update {
                    it.copy(
                        isPlaying = false,
                        positionMs = it.durationMs,
                    )
                }
            }
            player.setOnErrorListener { _, what, extra ->
                Log.e(TAG, "MediaPlayer error what=$what extra=$extra")
                stopProgressTicker()
                abandonAudioFocus()
                _state.update { it.copy(isPlaying = false, isPrepared = false) }
                onError?.invoke("Playback error ($what). Try generating again.")
                true
            }
            player.prepareAsync()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to prepare audio file: ${file.absolutePath}", e)
            releaseMediaPlayer()
            onError?.invoke(e.localizedMessage ?: "Unable to play audio.")
        }
    }

    fun togglePlayPause() {
        val mp = mediaPlayer ?: return
        if (!_state.value.isPrepared) return
        if (mp.isPlaying) {
            pause()
        } else {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            requestAudioFocus(attrs)
            if (_state.value.positionMs >= _state.value.durationMs - 150L && _state.value.durationMs > 0L) {
                mp.seekTo(0)
            }
            applyPlaybackSpeed(mp, _state.value.speed)
            mp.start()
            _state.update { it.copy(isPlaying = true) }
            startProgressTicker()
        }
    }

    fun pause() {
        val mp = mediaPlayer ?: return
        runCatching {
            if (mp.isPlaying) {
                mp.pause()
            }
        }
        stopProgressTicker()
        _state.update {
            it.copy(
                isPlaying = false,
                positionMs = runCatching { mp.currentPosition.toLong() }.getOrDefault(it.positionMs),
            )
        }
    }

    fun seekTo(positionMs: Long) {
        val mp = mediaPlayer ?: return
        if (!_state.value.isPrepared) return
        val clamped = positionMs.coerceIn(0L, _state.value.durationMs)
        runCatching {
            mp.seekTo(clamped.toInt())
            _state.update { it.copy(positionMs = clamped) }
        }
    }

    fun skipBy(deltaMs: Long) {
        seekTo(_state.value.positionMs + deltaMs)
    }

    fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 2.5f)
        _state.update { it.copy(speed = clamped) }
        val mp = mediaPlayer ?: return
        if (_state.value.isPrepared && mp.isPlaying) {
            applyPlaybackSpeed(mp, clamped)
        }
    }

    fun stop() {
        releaseMediaPlayer()
        _state.value = PlayerState(speed = _state.value.speed)
    }

    fun release() {
        releaseMediaPlayer()
        scope.cancel()
    }

    private fun applyPlaybackSpeed(mp: MediaPlayer, speed: Float) {
        runCatching {
            val params = PlaybackParams().apply {
                this.speed = speed
                this.pitch = 1.0f // Natural pitch preservation for clean speech
            }
            mp.playbackParams = params
        }.onFailure {
            Log.w(TAG, "Unable to set playback speed $speed", it)
        }
    }

    private fun startProgressTicker() {
        stopProgressTicker()
        progressJob = scope.launch {
            while (isActive) {
                val mp = mediaPlayer
                if (mp != null && _state.value.isPrepared) {
                    val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(_state.value.positionMs)
                    _state.update { it.copy(positionMs = pos.coerceIn(0L, it.durationMs)) }
                }
                delay(80L)
            }
        }
    }

    private fun stopProgressTicker() {
        progressJob?.cancel()
        progressJob = null
    }

    private fun releaseMediaPlayer() {
        stopProgressTicker()
        abandonAudioFocus()
        runCatching {
            mediaPlayer?.stop()
        }
        runCatching {
            mediaPlayer?.reset()
        }
        runCatching {
            mediaPlayer?.release()
        }
        mediaPlayer = null
    }

    private fun requestAudioFocus(attrs: AudioAttributes) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()
            focusRequest = req
            audioManager.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusChangeListener)
        }
    }
}
