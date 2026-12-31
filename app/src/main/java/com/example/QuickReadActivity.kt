package com.example

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.ai.HinglishTtsService
import com.example.audio.AudioPlayerEngine
import com.example.audio.DeviceTtsPlayer
import com.example.audio.PlayerState
import com.example.audio.WavUtils
import com.example.data.ClipRepository
import com.example.data.SunoDatabase
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.model.PlaybackSpeeds
import com.example.model.TextUtils
import com.example.model.VoiceEngineMode
import com.example.ui.theme.SunoVoiceTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt
import kotlin.math.sin

private const val TAG = "QuickReadActivity"

/**
 * Entry point for ACTION_PROCESS_TEXT / ACTION_SEND.
 * - When "Display over other apps" permission is granted, immediately hands off to
 *   FloatingReaderService (true draggable overlay with Gemini scrolling freely underneath!).
 * - Otherwise shows an instant draggable translucent overlay card with a one-tap
 *   "Float Over Apps" shortcut and clear X close button.
 */
class QuickReadActivity : ComponentActivity() {
    private lateinit var playerEngine: AudioPlayerEngine
    private lateinit var deviceTtsPlayer: DeviceTtsPlayer
    private lateinit var ttsService: HinglishTtsService
    private lateinit var prefsRepository: UserPreferencesRepository
    private lateinit var clipRepository: ClipRepository

    private var activeJob: Job? = null
    private var isUsingDeviceTts by mutableStateOf(false)
    private var currentText by mutableStateOf("")
    private var currentPrefs by mutableStateOf(UserPreferences())
    private var statusMessage by mutableStateOf("Starting Hinglish voice…")
    private var errorMessage by mutableStateOf<String?>(null)
    private var isGenerating by mutableStateOf(false)
    private var noticeMessage by mutableStateOf<String?>(null)
    private var showPasteTokenDialog by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }

        configureAppCheck(this, intent)

        val incoming = extractIncomingText(intent)
        if (incoming.isNullOrBlank()) {
            finishOverlay()
            return
        }

        // If overlay permission is already granted, launch the true draggable system overlay & exit instantly!
        if (Settings.canDrawOverlays(this)) {
            val svcIntent = Intent(this, FloatingReaderService::class.java).apply {
                putExtra(EXTRA_READ_TEXT, incoming)
            }
            runCatching {
                ContextCompat.startForegroundService(this, svcIntent)
                finish()
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    @Suppress("DEPRECATION")
                    overridePendingTransition(0, 0)
                }
                return
            }.onFailure {
                Log.w(TAG, "Falling back to translucent activity overlay", it)
            }
        }

        enableEdgeToEdge()

        playerEngine = AudioPlayerEngine(this)
        deviceTtsPlayer = DeviceTtsPlayer(this)
        ttsService = HinglishTtsService()
        prefsRepository = UserPreferencesRepository(this)
        clipRepository = ClipRepository(this, SunoDatabase.getInstance(this).savedClipDao())

        setContent {
            SunoVoiceTheme(darkTheme = true) {
                val aiPlayerState by playerEngine.state.collectAsStateWithLifecycle()
                val deviceState by deviceTtsPlayer.state.collectAsStateWithLifecycle()
                var tokenInput by remember { mutableStateOf("") }

                val displayPlayerState = if (isUsingDeviceTts) {
                    PlayerState(
                        isPrepared = true,
                        isPlaying = deviceState.isSpeaking,
                        speed = deviceState.speed,
                        positionMs = (deviceState.progressFraction * 1000f).toLong(),
                        durationMs = 1000L,
                    )
                } else {
                    aiPlayerState
                }

                FloatingQuickReadOverlay(
                    text = currentText,
                    voiceLabel = if (isUsingDeviceTts) {
                        deviceState.activeVoiceLabel
                    } else {
                        "${currentPrefs.selectedVoice.displayName} • ${currentPrefs.deliveryStyle.label}"
                    },
                    statusMessage = if (isUsingDeviceTts) {
                        if (deviceState.isSpeaking) "Unlimited Free • Speaking" else "Unlimited Free • Paused"
                    } else statusMessage,
                    isGenerating = !isUsingDeviceTts && isGenerating,
                    errorMessage = if (isUsingDeviceTts) deviceState.error else errorMessage,
                    noticeMessage = noticeMessage,
                    playerState = displayPlayerState,
                    onTogglePlayPause = {
                        if (isUsingDeviceTts) {
                            if (deviceState.isSpeaking) {
                                deviceTtsPlayer.stop()
                            } else if (currentText.isNotBlank()) {
                                deviceTtsPlayer.speak(
                                    text = currentText,
                                    speed = deviceState.speed,
                                    onFinished = { runOnUiThread { finishOverlay() } },
                                )
                            }
                        } else {
                            playerEngine.togglePlayPause()
                        }
                    },
                    onCycleSpeed = { cyclePlaybackSpeed() },
                    onRetry = { startReading(currentText) },
                    onEnableTrueOverlay = { openOverlayPermissionSettings() },
                    onCopyDebugToken = if (BuildConfig.DEBUG) { { copyDebugToken() } } else null,
                    onPasteDebugToken = if (BuildConfig.DEBUG) { { showPasteTokenDialog = true } } else null,
                    onOpenFullApp = { openInFullApp() },
                    onDismiss = { finishOverlay() },
                )

                if (showPasteTokenDialog && BuildConfig.DEBUG) {
                    AlertDialog(
                        onDismissRequest = { showPasteTokenDialog = false },
                        title = { Text("Paste Registered Debug Token") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "Apna pehle se registered Firebase debug token yahan paste karein. Save karne ke baad app restart karein.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                OutlinedTextField(
                                    value = tokenInput,
                                    onValueChange = { tokenInput = it },
                                    placeholder = { Text("xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx") },
                                    singleLine = true,
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    val saved = saveCustomDebugAppCheckToken(this@QuickReadActivity, tokenInput)
                                    showPasteTokenDialog = false
                                    if (saved) {
                                        restartForNewToken()
                                    } else {
                                        noticeMessage = "Invalid token format."
                                    }
                                },
                            ) {
                                Text("Save & Restart")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showPasteTokenDialog = false }) {
                                Text("Cancel")
                            }
                        },
                    )
                }
            }
        }

        startReading(incoming)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val incoming = extractIncomingText(intent)
        if (!incoming.isNullOrBlank()) {
            if (Settings.canDrawOverlays(this)) {
                val svcIntent = Intent(this, FloatingReaderService::class.java).apply {
                    putExtra(EXTRA_READ_TEXT, incoming)
                }
                ContextCompat.startForegroundService(this, svcIntent)
                finishOverlay()
                return
            }
            startReading(incoming)
        }
    }

    private fun extractIncomingText(intent: Intent?): String? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            Intent.ACTION_SEND -> if (intent.type?.startsWith("text/") == true) intent.getStringExtra(Intent.EXTRA_TEXT) else null
            else -> null
        }?.trim()
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName"),
        )
        runCatching { startActivity(intent) }
    }

    private fun restartForNewToken() {
        val textCopy = currentText
        finishOverlay()
        val restart = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            if (textCopy.isNotBlank()) {
                action = Intent.ACTION_SEND
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, textCopy)
            }
        }
        startActivity(restart)
        Runtime.getRuntime().exit(0)
    }

    private fun startReading(text: String) {
        activeJob?.cancel()
        currentText = text
        errorMessage = null
        noticeMessage = null
        isGenerating = true
        statusMessage = "Loading fast Hinglish voice…"

        activeJob = lifecycleScope.launch {
            val prefs = runCatching { prefsRepository.preferences.first() }.getOrDefault(UserPreferences())
            currentPrefs = prefs

            if (prefs.engineMode == VoiceEngineMode.UNLIMITED_FREE) {
                isUsingDeviceTts = true
                isGenerating = false
                playerEngine.stop()
                statusMessage = "Unlimited Free • Speaking"
                deviceTtsPlayer.speak(
                    text = text,
                    speed = prefs.playbackSpeed,
                    onFinished = { runOnUiThread { finishOverlay() } },
                )
                return@launch
            }

            isUsingDeviceTts = false
            deviceTtsPlayer.stop()
            val title = TextUtils.deriveTitle(text)
            val voiceLabel = "${prefs.selectedVoice.displayName} • ${prefs.deliveryStyle.label}"

            playerEngine.beginProgressiveSession(
                title = title,
                voiceName = voiceLabel,
                speed = prefs.playbackSpeed,
                onError = { msg -> errorMessage = msg },
                onFinished = { finishOverlay() },
            )

            try {
                val overlayDir = withContext(Dispatchers.IO) {
                    File(cacheDir, "overlay_stream").apply {
                        mkdirs()
                        listFiles()?.forEach { it.delete() }
                    }
                }

                val mergedWav = ttsService.synthesizeProgressive(
                    text = text,
                    voice = prefs.selectedVoice,
                    style = prefs.deliveryStyle,
                    onChunkReady = { index, total, pcm ->
                        val chunkWav = WavUtils.wrapPcmAsWav(
                            pcmBytes = pcm.pcmBytes,
                            sampleRate = pcm.sampleRate,
                            channels = pcm.channels,
                            bitsPerSample = pcm.bitsPerSample,
                        )
                        val chunkFile = withContext(Dispatchers.IO) {
                            File(overlayDir, "ov_${index}_${System.nanoTime()}.wav").apply {
                                writeBytes(chunkWav)
                            }
                        }
                        val peaks = withContext(Dispatchers.Default) {
                            WavUtils.extractWaveformPeaks(chunkWav, barCount = 32)
                        }

                        playerEngine.enqueueProgressiveChunk(
                            file = chunkFile,
                            durationMs = pcm.durationMs,
                            peaks = peaks,
                        )

                        if (index == 0) {
                            isGenerating = false
                        }
                        statusMessage = if (total > 1 && index + 1 < total) {
                            "Part ${index + 1}/$total • Loading next…"
                        } else {
                            "Speaking • ${prefs.selectedVoice.displayName}"
                        }
                    }
                )

                val clipId = clipRepository.createClip(
                    sourceText = text,
                    voice = prefs.selectedVoice,
                    style = prefs.deliveryStyle,
                )
                val savedFile = clipRepository.saveAudioFile(clipId, mergedWav)
                val durationMs = withContext(Dispatchers.Default) {
                    WavUtils.toPcmAudio(mergedWav, "audio/wav").durationMs
                }
                clipRepository.attachAudio(clipId, savedFile, durationMs)
                playerEngine.markProgressiveComplete(
                    finalFile = savedFile,
                    clipId = clipId,
                    finalPeaks = null,
                    finalDurationMs = durationMs,
                )
                isGenerating = false
                statusMessage = "Speaking • ${prefs.selectedVoice.displayName}"
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Overlay TTS timed out", e)
                isGenerating = false
                playerEngine.stop()
                errorMessage = "Timed out. Retry tap karein."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Overlay TTS failed", e)
                isGenerating = false
                playerEngine.stop()
                errorMessage = e.localizedMessage ?: "Audio generate nahi ho paya."
            }
        }
    }

    private fun cyclePlaybackSpeed() {
        val current = if (isUsingDeviceTts) deviceTtsPlayer.state.value.speed else playerEngine.state.value.speed
        val options = PlaybackSpeeds.options
        val idx = options.indexOfFirst { it == current }
        val next = options[(idx + 1) % options.size]
        playerEngine.setSpeed(next)
        deviceTtsPlayer.setSpeed(next)
        currentPrefs = currentPrefs.copy(playbackSpeed = next)
        lifecycleScope.launch { prefsRepository.setPlaybackSpeed(next) }
    }

    private fun copyDebugToken() {
        val token = getLocalDebugAppCheckToken(this) ?: return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("App Check Debug Token", token))
        noticeMessage = "Token copied!"
    }

    private fun openInFullApp() {
        val textToPass = currentText
        finishOverlay()
        val fullIntent = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, textToPass)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(fullIntent)
    }

    private fun finishOverlay() {
        activeJob?.cancel()
        activeJob = null
        if (::playerEngine.isInitialized) {
            playerEngine.stop()
        }
        if (::deviceTtsPlayer.isInitialized) {
            deviceTtsPlayer.stop()
        }
        finish()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    override fun onDestroy() {
        activeJob?.cancel()
        if (::playerEngine.isInitialized) {
            playerEngine.release()
        }
        if (::deviceTtsPlayer.isInitialized) {
            deviceTtsPlayer.release()
        }
        super.onDestroy()
    }
}

@Composable
private fun FloatingQuickReadOverlay(
    text: String,
    voiceLabel: String,
    statusMessage: String,
    isGenerating: Boolean,
    errorMessage: String?,
    noticeMessage: String?,
    playerState: com.example.audio.PlayerState,
    onTogglePlayPause: () -> Unit,
    onCycleSpeed: () -> Unit,
    onRetry: () -> Unit,
    onEnableTrueOverlay: () -> Unit,
    onCopyDebugToken: (() -> Unit)?,
    onPasteDebugToken: (() -> Unit)?,
    onOpenFullApp: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    var visible by remember { mutableStateOf(false) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(Unit) {
        visible = true
    }

    val progress = if (playerState.durationMs > 0L) {
        (playerState.positionMs.toFloat() / playerState.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.24f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .testTag("overlay_scrim"),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(140)) + slideInVertically(
                animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
                initialOffsetY = { it / 2 },
            ),
        ) {
            Surface(
                modifier = Modifier
                    .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 22.dp)
                    .pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            offsetX += dragAmount.x
                            offsetY += dragAmount.y
                        }
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .testTag("overlay_player_card"),
                shape = RoundedCornerShape(26.dp),
                color = colorScheme.surfaceContainerHigh.copy(alpha = 0.97f),
                border = BorderStroke(1.dp, colorScheme.primary.copy(alpha = 0.45f)),
                tonalElevation = 10.dp,
                shadowElevation = 18.dp,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 10.dp, end = 6.dp, top = 12.dp, bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DragIndicator,
                                contentDescription = "Drag floating player",
                                tint = colorScheme.primary.copy(alpha = 0.65f),
                                modifier = Modifier.size(20.dp),
                            )

                            Spacer(modifier = Modifier.width(4.dp))

                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(colorScheme.primary.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isGenerating || playerState.isBufferingNext) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.5.dp,
                                        color = colorScheme.primary,
                                    )
                                } else {
                                    MiniEqualizerBars(
                                        isPlaying = playerState.isPlaying,
                                        color = colorScheme.primary,
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(10.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (errorMessage != null) "Voice Error" else TextUtils.deriveTitle(text),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = errorMessage ?: "$statusMessage • $voiceLabel",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (errorMessage != null) colorScheme.error else colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            if (errorMessage == null) {
                                FilledIconButton(
                                    onClick = onTogglePlayPause,
                                    enabled = playerState.isPrepared,
                                    shape = CircleShape,
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = colorScheme.primary,
                                        contentColor = colorScheme.onPrimary,
                                    ),
                                    modifier = Modifier
                                        .size(46.dp)
                                        .testTag("overlay_play_pause_button"),
                                ) {
                                    Icon(
                                        imageVector = if (playerState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = "Play or pause",
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                            } else {
                                IconButton(
                                    onClick = onRetry,
                                    modifier = Modifier.testTag("overlay_retry_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = "Retry",
                                        tint = colorScheme.primary,
                                    )
                                }
                            }

                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier.testTag("overlay_close_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Close overlay",
                                    tint = colorScheme.onSurface,
                                )
                            }
                        }

                        // Action chips row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 6.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = colorScheme.secondary.copy(alpha = 0.16f),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(onClick = onEnableTrueOverlay),
                            ) {
                                Text(
                                    text = noticeMessage ?: "Allow Float Over Apps",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colorScheme.secondary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (errorMessage != null && errorMessage.contains("app check", ignoreCase = true)) {
                                    if (onPasteDebugToken != null) {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = colorScheme.errorContainer,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable(onClick = onPasteDebugToken),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.ContentPaste,
                                                    contentDescription = null,
                                                    tint = colorScheme.onErrorContainer,
                                                    modifier = Modifier.size(14.dp),
                                                )
                                                Text(
                                                    text = "Paste",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colorScheme.onErrorContainer,
                                                )
                                            }
                                        }
                                    }
                                    if (onCopyDebugToken != null) {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = colorScheme.errorContainer,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable(onClick = onCopyDebugToken),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.ContentCopy,
                                                    contentDescription = null,
                                                    tint = colorScheme.onErrorContainer,
                                                    modifier = Modifier.size(14.dp),
                                                )
                                                Text(
                                                    text = "Copy",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colorScheme.onErrorContainer,
                                                )
                                            }
                                        }
                                    }
                                }

                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = colorScheme.surfaceContainerHighest,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(onClick = onCycleSpeed)
                                        .testTag("overlay_speed_button"),
                                ) {
                                    Text(
                                        text = PlaybackSpeeds.format(playerState.speed),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colorScheme.primary,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    )
                                }

                                IconButton(
                                    onClick = onOpenFullApp,
                                    modifier = Modifier.testTag("overlay_expand_app_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.OpenInNew,
                                        contentDescription = "Open SunoVoice",
                                        tint = colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }

                    if (isGenerating || playerState.isBufferingNext) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp),
                            color = colorScheme.primary,
                            trackColor = colorScheme.outlineVariant,
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp),
                            color = colorScheme.primary,
                            trackColor = colorScheme.outlineVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniEqualizerBars(
    isPlaying: Boolean,
    color: Color,
) {
    val transition = rememberInfiniteTransition(label = "eq")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "eq_phase",
    )

    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0 until 4) {
            val h = if (isPlaying) {
                (8f + 12f * ((sin(phase + i * 1.1f) + 1f) / 2f)).dp
            } else {
                (7f + (i % 2) * 5f).dp
            }
            Box(
                modifier = Modifier
                    .width(3.5.dp)
                    .height(h)
                    .clip(RoundedCornerShape(2.dp))
                    .background(color),
            )
        }
    }
}
