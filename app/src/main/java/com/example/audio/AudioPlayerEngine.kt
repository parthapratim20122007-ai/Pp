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
import java.util.ArrayDeque

private const val TAG = "AudioPlayerEngine"

data class PlayerState(
    val isPlaying: Boolean = false,
    val isPrepared: Boolean = false,
    val isBufferingNext: Boolean = false,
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

private data class QueuedChunk(
    val file: File,
    val durationMs: Long,
    val peaks: List<Float>,
)

class AudioPlayerEngine(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var mediaPlayer: MediaPlayer? = null
    private var progressJob: Job? = null
    private var focusRequest: AudioFocusRequest? = null

    private val chunkQueue = ArrayDeque<QueuedChunk>()
    private var isProgressiveMode = false
    private var queueCompleted = true
    private var waitingForNextChunk = false
    private var completedChunksDurationMs = 0L
    private var currentChunkDurationMs = 0L
    private var onPlaybackError: ((String) -> Unit)? = null
    private var onAllChunksFinished: (() -> Unit)? = null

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

    fun beginProgressiveSession(
        title: String,
        voiceName: String,
        speed: Float,
        onError: ((String) -> Unit)? = null,
        onFinished: (() -> Unit)? = null,
    ) {
        releaseMediaPlayer()
        chunkQueue.clear()
        isProgressiveMode = true
        queueCompleted = false
        waitingForNextChunk = true
        completedChunksDurationMs = 0L
        currentChunkDurationMs = 0L
        onPlaybackError = onError
        onAllChunksFinished = onFinished

        _state.value = PlayerState(
            isPlaying = false,
            isPrepared = false,
            isBufferingNext = true,
            positionMs = 0L,
            durationMs = 0L,
            speed = speed,
            activeTitle = title,
            activeVoiceName = voiceName,
            isPreview = false,
            waveformPeaks = emptyList(),
        )
    }

    fun enqueueProgressiveChunk(
        file: File,
        durationMs: Long,
        peaks: List<Float>,
    ) {
        if (!isProgressiveMode) return
        val item = QueuedChunk(file = file, durationMs = durationMs.coerceAtLeast(0L), peaks = peaks)
        chunkQueue.addLast(item)

        _state.update { current ->
            val updatedPeaks = if (current.waveformPeaks.isEmpty()) peaks else current.waveformPeaks
            current.copy(
                durationMs = current.durationMs + item.durationMs,
                waveformPeaks = updatedPeaks,
            )
        }

        if (waitingForNextChunk) {
            playNextQueuedChunk()
        }
    }

    fun markProgressiveComplete(
        finalFile: File?,
        clipId: Long?,
        finalPeaks: List<Float>?,
        finalDurationMs: Long,
    ) {
        queueCompleted = true
        _state.update { current ->
            current.copy(
                activeFilePath = finalFile?.absolutePath ?: current.activeFilePath,
                activeClipId = clipId ?: current.activeClipId,
                waveformPeaks = finalPeaks?.takeIf { it.isNotEmpty() } ?: current.waveformPeaks,
                durationMs = finalDurationMs.coerceAtLeast(current.durationMs),
                isBufferingNext = if (waitingForNextChunk && chunkQueue.isEmpty()) false else current.isBufferingNext,
            )
        }
        if (waitingForNextChunk && chunkQueue.isEmpty()) {
            waitingForNextChunk = false
            onAllChunksFinished?.invoke()
        }
    }

    private fun playNextQueuedChunk() {
        val next = chunkQueue.pollFirst() ?: run {
            waitingForNextChunk = true
            stopProgressTicker()
            if (queueCompleted) {
                waitingForNextChunk = false
                abandonAudioFocus()
                _state.update {
                    it.copy(
                        isPlaying = false,
                        isBufferingNext = false,
                        positionMs = it.durationMs,
                    )
                }
                onAllChunksFinished?.invoke()
            } else {
                _state.update { it.copy(isPlaying = false, isBufferingNext = true) }
            }
            return
        }

        waitingForNextChunk = false
        currentChunkDurationMs = next.durationMs
        prepareAndStart(
            file = next.file,
            isChunk = true,
            fallbackDurationMs = next.durationMs,
        )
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
        onFinished: (() -> Unit)? = null,
    ) {
        if (!file.exists() || file.length() == 0L) {
            onError?.invoke("Audio file missing or empty.")
            return
        }

        releaseMediaPlayer()
        chunkQueue.clear()
        isProgressiveMode = false
        queueCompleted = true
        waitingForNextChunk = false
        completedChunksDurationMs = 0L
        currentChunkDurationMs = 0L
        onPlaybackError = onError
        onAllChunksFinished = onFinished

        _state.update {
            it.copy(
                isPrepared = false,
                isPlaying = false,
                isBufferingNext = false,
                positionMs = 0L,
                durationMs = 0L,
                speed = speed,
                activeFilePath = file.absolutePath,
                activeClipId = clipId,
                activeTitle = title,
                activeVoiceName = voiceName,
                isPreview = isPreview,
                waveformPeaks = waveformPeaks,
            )
        }

        prepareAndStart(file = file, isChunk = false, fallbackDurationMs = 0L)
    }

    private fun prepareAndStart(
        file: File,
        isChunk: Boolean,
        fallbackDurationMs: Long,
    ) {
        releaseMediaPlayerOnly()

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
                val chunkMs = mp.duration.toLong().coerceAtLeast(fallbackDurationMs)
                if (isChunk) {
                    currentChunkDurationMs = chunkMs
                } else {
                    _state.update { it.copy(durationMs = chunkMs) }
                }

                _state.update {
                    it.copy(
                        isPrepared = true,
                        isPlaying = true,
                        isBufferingNext = false,
                    )
                }
                requestAudioFocus(attrs)
                applyPlaybackSpeed(mp, _state.value.speed)
                mp.start()
                startProgressTicker()
            }
            player.setOnCompletionListener {
                stopProgressTicker()
                if (isChunk && isProgressiveMode) {
                    completedChunksDurationMs += currentChunkDurationMs
                    playNextQueuedChunk()
                } else {
                    abandonAudioFocus()
                    _state.update {
                        it.copy(
                            isPlaying = false,
                            isBufferingNext = false,
                            positionMs = it.durationMs,
                        )
                    }
                    onAllChunksFinished?.invoke()
                }
            }
            player.setOnErrorListener { _, what, extra ->
                Log.e(TAG, "MediaPlayer error what=$what extra=$extra")
                stopProgressTicker()
                abandonAudioFocus()
                _state.update {
                    it.copy(
                        isPlaying = false,
                        isBufferingNext = false,
                        isPrepared = false,
                    )
                }
                onPlaybackError?.invoke("Playback error ($what). Try again.")
                true
            }
            player.prepareAsync()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to prepare audio file: ${file.absolutePath}", e)
            releaseMediaPlayerOnly()
            onPlaybackError?.invoke(e.localizedMessage ?: "Unable to play audio.")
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
            if (!isProgressiveMode && _state.value.positionMs >= _state.value.durationMs - 150L && _state.value.durationMs > 0L) {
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
        val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(0L)
        val combined = if (isProgressiveMode) completedChunksDurationMs + pos else pos
        _state.update {
            it.copy(
                isPlaying = false,
                positionMs = combined.coerceIn(0L, it.durationMs),
            )
        }
    }

    fun seekTo(positionMs: Long) {
        val mp = mediaPlayer ?: return
        if (!_state.value.isPrepared) return
        if (isProgressiveMode) {
            // Seeking inside the active chunk
            val localTarget = (positionMs - completedChunksDurationMs).coerceIn(0L, currentChunkDurationMs)
            runCatching {
                mp.seekTo(localTarget.toInt())
                _state.update { it.copy(positionMs = (completedChunksDurationMs + localTarget).coerceIn(0L, it.durationMs)) }
            }
        } else {
            val clamped = positionMs.coerceIn(0L, _state.value.durationMs)
            runCatching {
                mp.seekTo(clamped.toInt())
                _state.update { it.copy(positionMs = clamped) }
            }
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
        chunkQueue.clear()
        isProgressiveMode = false
        queueCompleted = true
        waitingForNextChunk = false
        completedChunksDurationMs = 0L
        currentChunkDurationMs = 0L
        _state.value = PlayerState(speed = _state.value.speed)
    }

    fun release() {
        releaseMediaPlayer()
        chunkQueue.clear()
        scope.cancel()
    }

    private fun applyPlaybackSpeed(mp: MediaPlayer, speed: Float) {
        runCatching {
            val params = PlaybackParams().apply {
                this.speed = speed
                this.pitch = 1.0f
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
                    val localPos = runCatching { mp.currentPosition.toLong() }.getOrDefault(0L)
                    val combined = if (isProgressiveMode) completedChunksDurationMs + localPos else localPos
                    _state.update { it.copy(positionMs = combined.coerceIn(0L, it.durationMs)) }
                }
                delay(80L)
            }
        }
    }

    private fun stopProgressTicker() {
        progressJob?.cancel()
        progressJob = null
    }

    private fun releaseMediaPlayerOnly() {
        stopProgressTicker()
        runCatching { mediaPlayer?.stop() }
        runCatching { mediaPlayer?.reset() }
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null
    }

    private fun releaseMediaPlayer() {
        releaseMediaPlayerOnly()
        abandonAudioFocus()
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
