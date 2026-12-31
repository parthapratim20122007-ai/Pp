package com.example.viewmodel

import android.app.Application
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.HinglishTtsService
import com.example.audio.AudioPlayerEngine
import com.example.audio.DeviceTtsPlayer
import com.example.audio.DeviceTtsState
import com.example.audio.PlayerState
import com.example.audio.WavUtils
import com.example.data.ClipRepository
import com.example.data.SavedClip
import com.example.data.SunoDatabase
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.model.DeliveryStyle
import com.example.model.TextUtils
import com.example.model.VoiceEngineMode
import com.example.model.VoiceProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "SunoViewModel"
private const val PREVIEW_SAMPLE_TEXT =
    "Namaste! Main aapka Hinglish voice reader hoon. Jo bhi text aap paste karoge, main use bina badle bilkul saaf awaaz mein read karunga."

enum class AppTab {
    READER, VOICES, LIBRARY
}

sealed interface SynthesisState {
    data object Idle : SynthesisState
    data class Generating(val currentPart: Int, val totalParts: Int, val isPreview: Boolean = false) : SynthesisState
    data class Error(val message: String) : SynthesisState
}

data class ReaderUiState(
    val inputText: String = "",
    val activeTab: AppTab = AppTab.READER,
    val synthesisState: SynthesisState = SynthesisState.Idle,
    val previewingVoiceId: String? = null,
    val searchQuery: String = "",
    val showPinnedOnly: Boolean = false,
    val bannerMessage: String? = null,
    val clipPendingDelete: SavedClip? = null,
)

class SunoViewModel(application: Application) : AndroidViewModel(application) {
    private val db = SunoDatabase.getInstance(application)
    private val clipRepository = ClipRepository(application, db.savedClipDao())
    private val prefsRepository = UserPreferencesRepository(application)
    private val ttsService = HinglishTtsService()
    private val playerEngine = AudioPlayerEngine(application)
    private val deviceTtsPlayer = DeviceTtsPlayer(application)

    private var activeSynthesisJob: Job? = null

    private val _uiState = MutableStateFlow(ReaderUiState())
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    val playerState: StateFlow<PlayerState> = playerEngine.state
    val deviceTtsState: StateFlow<DeviceTtsState> = deviceTtsPlayer.state

    val preferences: StateFlow<UserPreferences> = prefsRepository.preferences.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = UserPreferences(),
    )

    val savedClips: StateFlow<List<SavedClip>> = clipRepository.allClips.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList(),
    )

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(activeTab = tab) }
    }

    fun updateInputText(text: String) {
        _uiState.update {
            it.copy(
                inputText = text,
                synthesisState = if (it.synthesisState is SynthesisState.Error) SynthesisState.Idle else it.synthesisState,
            )
        }
    }

    fun loadIncomingSharedText(text: String, banner: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        _uiState.update {
            it.copy(
                inputText = cleaned,
                activeTab = AppTab.READER,
                bannerMessage = banner,
                synthesisState = SynthesisState.Idle,
            )
        }
    }

    fun clearBanner() {
        _uiState.update { it.copy(bannerMessage = null) }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(bannerMessage = message) }
    }

    fun clearInput() {
        _uiState.update {
            it.copy(
                inputText = "",
                synthesisState = SynthesisState.Idle,
            )
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun setShowPinnedOnly(pinnedOnly: Boolean) {
        _uiState.update { it.copy(showPinnedOnly = pinnedOnly) }
    }

    fun selectVoice(voice: VoiceProfile) {
        viewModelScope.launch { prefsRepository.setVoice(voice) }
    }

    fun selectStyle(style: DeliveryStyle) {
        viewModelScope.launch { prefsRepository.setStyle(style) }
    }

    fun selectEngineMode(mode: VoiceEngineMode) {
        if (mode == VoiceEngineMode.UNLIMITED_FREE) {
            activeSynthesisJob?.cancel()
            activeSynthesisJob = null
            playerEngine.stop()
        } else {
            deviceTtsPlayer.stop()
        }
        _uiState.update { it.copy(synthesisState = SynthesisState.Idle, previewingVoiceId = null) }
        viewModelScope.launch { prefsRepository.setEngineMode(mode) }
    }

    fun switchToUnlimitedAndRead() {
        viewModelScope.launch { prefsRepository.setEngineMode(VoiceEngineMode.UNLIMITED_FREE) }
        val rawText = _uiState.value.inputText.trim()
        if (rawText.isNotEmpty()) {
            activeSynthesisJob?.cancel()
            activeSynthesisJob = null
            playerEngine.stop()
            _uiState.update { it.copy(synthesisState = SynthesisState.Idle, previewingVoiceId = null) }
            deviceTtsPlayer.speak(
                text = rawText,
                speed = preferences.value.playbackSpeed,
            )
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        playerEngine.setSpeed(speed)
        deviceTtsPlayer.setSpeed(speed)
        viewModelScope.launch { prefsRepository.setPlaybackSpeed(speed) }
    }

    fun togglePlayPause() {
        playerEngine.togglePlayPause()
    }

    fun seekTo(positionMs: Long) {
        playerEngine.seekTo(positionMs)
    }

    fun skipBy(deltaMs: Long) {
        playerEngine.skipBy(deltaMs)
    }

    fun stopPlaybackAndGeneration() {
        activeSynthesisJob?.cancel()
        activeSynthesisJob = null
        playerEngine.stop()
        deviceTtsPlayer.stop()
        _uiState.update {
            it.copy(
                synthesisState = SynthesisState.Idle,
                previewingVoiceId = null,
            )
        }
    }

    fun dismissError() {
        _uiState.update {
            it.copy(
                synthesisState = SynthesisState.Idle,
                previewingVoiceId = null,
            )
        }
    }

    fun readCurrentText() {
        val rawText = _uiState.value.inputText.trim()
        if (rawText.isEmpty()) {
            _uiState.update { it.copy(bannerMessage = "Pehle koi text paste ya type karein.") }
            return
        }

        val prefs = preferences.value
        if (prefs.engineMode == VoiceEngineMode.UNLIMITED_FREE) {
            activeSynthesisJob?.cancel()
            activeSynthesisJob = null
            playerEngine.stop()
            _uiState.update { it.copy(synthesisState = SynthesisState.Idle, previewingVoiceId = null) }
            deviceTtsPlayer.speak(
                text = rawText,
                speed = prefs.playbackSpeed,
            )
            return
        }

        deviceTtsPlayer.stop()
        startProgressiveSynthesis(
            text = rawText,
            voice = prefs.selectedVoice,
            style = prefs.deliveryStyle,
            speed = prefs.playbackSpeed,
            existingClipId = null,
        )
    }

    private fun startProgressiveSynthesis(
        text: String,
        voice: VoiceProfile,
        style: DeliveryStyle,
        speed: Float,
        existingClipId: Long?,
    ) {
        activeSynthesisJob?.cancel()
        val tempChunkFiles = mutableListOf<File>()
        val title = TextUtils.deriveTitle(text)
        val voiceLabel = "${voice.displayName} • ${style.label}"

        playerEngine.beginProgressiveSession(
            title = title,
            voiceName = voiceLabel,
            speed = speed,
            onError = { msg ->
                _uiState.update { it.copy(synthesisState = SynthesisState.Error(msg)) }
            },
        )

        activeSynthesisJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    synthesisState = SynthesisState.Generating(1, 1, isPreview = false),
                    previewingVoiceId = null,
                )
            }
            try {
                val streamDir = withContext(Dispatchers.IO) {
                    File(getApplication<Application>().cacheDir, "audio_stream").apply {
                        mkdirs()
                        listFiles()?.forEach { it.delete() }
                    }
                }

                val mergedWavBytes = ttsService.synthesizeProgressive(
                    text = text,
                    voice = voice,
                    style = style,
                    onChunkReady = { index, total, pcm ->
                        val chunkWav = WavUtils.wrapPcmAsWav(
                            pcmBytes = pcm.pcmBytes,
                            sampleRate = pcm.sampleRate,
                            channels = pcm.channels,
                            bitsPerSample = pcm.bitsPerSample,
                        )
                        val chunkFile = withContext(Dispatchers.IO) {
                            File(streamDir, "part_${index}_${System.nanoTime()}.wav").apply {
                                writeBytes(chunkWav)
                            }
                        }
                        tempChunkFiles.add(chunkFile)

                        val peaks = withContext(Dispatchers.Default) {
                            WavUtils.extractWaveformPeaks(chunkWav, barCount = 46)
                        }

                        // Immediately play Part 1 while remaining parts synthesize in parallel!
                        playerEngine.enqueueProgressiveChunk(
                            file = chunkFile,
                            durationMs = pcm.durationMs,
                            peaks = peaks,
                        )

                        if (index + 1 < total) {
                            _uiState.update {
                                it.copy(
                                    synthesisState = SynthesisState.Generating(index + 2, total, isPreview = false)
                                )
                            }
                        } else {
                            _uiState.update {
                                it.copy(synthesisState = SynthesisState.Idle)
                            }
                        }
                    }
                )

                val clipId = existingClipId ?: clipRepository.createClip(
                    sourceText = text,
                    voice = voice,
                    style = style,
                )
                val savedFile = clipRepository.saveAudioFile(clipId, mergedWavBytes)
                val finalPeaks = withContext(Dispatchers.Default) {
                    WavUtils.extractWaveformPeaks(mergedWavBytes, barCount = 46)
                }
                val finalDurationMs = withContext(Dispatchers.Default) {
                    WavUtils.toPcmAudio(mergedWavBytes, "audio/wav").durationMs
                }
                clipRepository.attachAudio(clipId, savedFile, finalDurationMs)

                playerEngine.markProgressiveComplete(
                    finalFile = savedFile,
                    clipId = clipId,
                    finalPeaks = finalPeaks,
                    finalDurationMs = finalDurationMs,
                )
                _uiState.update {
                    it.copy(
                        synthesisState = SynthesisState.Idle,
                        previewingVoiceId = null,
                    )
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Synthesis timed out", e)
                playerEngine.stop()
                _uiState.update {
                    it.copy(
                        synthesisState = SynthesisState.Error(
                            "Voice generation timed out. Chhota text try karein ya Retry tap karein."
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Synthesis failed", e)
                playerEngine.stop()
                _uiState.update {
                    it.copy(
                        synthesisState = SynthesisState.Error(
                            e.localizedMessage ?: "Audio generate nahi ho paya. Connection check karke Retry karein."
                        )
                    )
                }
            }
        }
    }

    fun previewVoice(voice: VoiceProfile) {
        if (_uiState.value.previewingVoiceId == voice.id) {
            stopPlaybackAndGeneration()
            return
        }

        val prefs = preferences.value
        if (prefs.engineMode == VoiceEngineMode.UNLIMITED_FREE) {
            playerEngine.stop()
            _uiState.update { it.copy(synthesisState = SynthesisState.Idle, previewingVoiceId = voice.id) }
            deviceTtsPlayer.speak(
                text = PREVIEW_SAMPLE_TEXT,
                speed = prefs.playbackSpeed,
                onFinished = {
                    _uiState.update { it.copy(previewingVoiceId = null) }
                },
            )
            return
        }

        activeSynthesisJob?.cancel()
        playerEngine.pause()
        deviceTtsPlayer.stop()

        activeSynthesisJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    synthesisState = SynthesisState.Generating(1, 1, isPreview = true),
                    previewingVoiceId = voice.id,
                )
            }
            try {
                val pcm = ttsService.synthesizeChunk(
                    chunkText = PREVIEW_SAMPLE_TEXT,
                    voice = voice,
                    style = prefs.deliveryStyle,
                )
                val wavBytes = WavUtils.wrapPcmAsWav(pcm.pcmBytes, pcm.sampleRate, pcm.channels, pcm.bitsPerSample)
                val previewFile = withContext(Dispatchers.IO) {
                    val dir = File(getApplication<Application>().cacheDir, "audio_share").apply { mkdirs() }
                    File(dir, "preview_${voice.id}.wav").apply { writeBytes(wavBytes) }
                }
                val peaks = withContext(Dispatchers.Default) {
                    WavUtils.extractWaveformPeaks(wavBytes, barCount = 46)
                }
                _uiState.update {
                    it.copy(synthesisState = SynthesisState.Idle)
                }
                playerEngine.playFile(
                    file = previewFile,
                    title = "${voice.displayName} • Hinglish Sample",
                    voiceName = "${voice.subtitle} • ${prefs.deliveryStyle.label}",
                    speed = prefs.playbackSpeed,
                    clipId = null,
                    isPreview = true,
                    waveformPeaks = peaks,
                    onError = { msg ->
                        _uiState.update {
                            it.copy(
                                synthesisState = SynthesisState.Error(msg),
                                previewingVoiceId = null,
                            )
                        }
                    }
                )
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Preview timed out", e)
                _uiState.update {
                    it.copy(
                        synthesisState = SynthesisState.Error("Voice preview timed out. Please retry."),
                        previewingVoiceId = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Preview failed", e)
                _uiState.update {
                    it.copy(
                        synthesisState = SynthesisState.Error(
                            e.localizedMessage ?: "Preview generate nahi ho paya."
                        ),
                        previewingVoiceId = null,
                    )
                }
            }
        }
    }

    fun playSavedClip(clip: SavedClip) {
        val path = clip.audioFilePath
        val file = if (!path.isNullOrBlank()) File(path) else null
        val voice = VoiceProfile.fromId(clip.voiceId)
        val style = DeliveryStyle.fromId(clip.styleId)

        if (file != null && file.exists() && file.length() > 44L) {
            if (playerState.value.activeClipId == clip.id && playerState.value.isPrepared) {
                playerEngine.togglePlayPause()
                return
            }
            viewModelScope.launch {
                val peaks = withContext(Dispatchers.IO) {
                    runCatching { WavUtils.extractWaveformPeaks(file.readBytes(), barCount = 46) }
                        .getOrDefault(emptyList())
                }
                playerEngine.playFile(
                    file = file,
                    title = clip.title,
                    voiceName = "${voice.displayName} • ${style.label}",
                    speed = preferences.value.playbackSpeed,
                    clipId = clip.id,
                    isPreview = false,
                    waveformPeaks = peaks,
                    onError = { msg ->
                        _uiState.update { it.copy(synthesisState = SynthesisState.Error(msg)) }
                    }
                )
            }
        } else {
            startProgressiveSynthesis(
                text = clip.sourceText,
                voice = voice,
                style = style,
                speed = preferences.value.playbackSpeed,
                existingClipId = clip.id,
            )
        }
    }

    fun openClipInReader(clip: SavedClip) {
        _uiState.update {
            it.copy(
                inputText = clip.sourceText,
                activeTab = AppTab.READER,
            )
        }
    }

    fun togglePin(clip: SavedClip) {
        viewModelScope.launch { clipRepository.togglePin(clip) }
    }

    fun requestDeleteClip(clip: SavedClip) {
        _uiState.update { it.copy(clipPendingDelete = clip) }
    }

    fun cancelDeleteClip() {
        _uiState.update { it.copy(clipPendingDelete = null) }
    }

    fun confirmDeleteClip() {
        val clip = _uiState.value.clipPendingDelete ?: return
        _uiState.update { it.copy(clipPendingDelete = null) }
        if (playerState.value.activeClipId == clip.id) {
            playerEngine.stop()
        }
        viewModelScope.launch {
            clipRepository.deleteClip(clip)
        }
    }

    fun createShareAudioIntent(): Intent? {
        val path = playerState.value.activeFilePath ?: return null
        val file = File(path)
        if (!file.exists()) return null
        val context = getApplication<Application>()
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = "audio/wav"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, playerState.value.activeTitle.ifBlank { "SunoVoice Audio" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    override fun onCleared() {
        activeSynthesisJob?.cancel()
        playerEngine.release()
        deviceTtsPlayer.release()
        super.onCleared()
    }
}
