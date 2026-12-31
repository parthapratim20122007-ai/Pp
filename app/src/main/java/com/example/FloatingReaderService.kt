package com.example

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.text.TextUtils as AndroidTextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.example.ai.HinglishTtsService
import com.example.audio.AudioPlayerEngine
import com.example.audio.WavUtils
import com.example.data.ClipRepository
import com.example.data.SunoDatabase
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.model.PlaybackSpeeds
import com.example.model.TextUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

private const val TAG = "FloatingReaderService"
private const val CHANNEL_ID = "sunovoice_floating_reader"
private const val NOTIFICATION_ID = 4102
const val EXTRA_READ_TEXT = "extra_read_text"
private const val ACTION_STOP_FLOATING = "com.example.ACTION_STOP_FLOATING"

/**
 * True draggable system-overlay player that floats over Gemini / other apps
 * without blocking scrolling or redirecting away. Has a clear X close button.
 */
class FloatingReaderService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var windowManager: WindowManager
    private lateinit var playerEngine: AudioPlayerEngine
    private lateinit var ttsService: HinglishTtsService
    private lateinit var prefsRepository: UserPreferencesRepository
    private lateinit var clipRepository: ClipRepository

    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var titleTextView: TextView? = null
    private var subtitleTextView: TextView? = null
    private var playPauseButton: ImageButton? = null
    private var speedButton: TextView? = null
    private var loadingSpinner: ProgressBar? = null
    private var progressBar: ProgressBar? = null

    private var activeSynthesisJob: Job? = null
    private var playerObserverJob: Job? = null
    private var currentText: String = ""
    private var currentVoiceLabel: String = ""
    private var currentStatusText: String = "Loading…"

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        playerEngine = AudioPlayerEngine(this)
        ttsService = HinglishTtsService()
        prefsRepository = UserPreferencesRepository(this)
        clipRepository = ClipRepository(this, SunoDatabase.getInstance(this).savedClipDao())
        ensureNotificationChannel()
        startForegroundSafely("SunoVoice ready…")
        observePlayerState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_FLOATING) {
            stopAndDismiss()
            return START_NOT_STICKY
        }

        val text = intent?.getStringExtra(EXTRA_READ_TEXT)?.trim()
        if (text.isNullOrEmpty()) {
            stopAndDismiss()
            return START_NOT_STICKY
        }

        if (overlayView == null) {
            showFloatingCard()
        }
        startReadingText(text)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafely(contentText: String) {
        val notification = buildNotification(contentText)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure {
            Log.w(TAG, "Unable to enter foreground mode", it)
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Floating Hinglish Reader",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Controls for the floating SunoVoice player"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val stopIntent = Intent(this, FloatingReaderService::class.java).apply {
            action = ACTION_STOP_FLOATING
        }
        val stopPending = PendingIntent.getService(
            this,
            0,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val openPending = PendingIntent.getActivity(
            this,
            1,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("SunoVoice")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending)
            .build()
    }

    private fun updateNotification(text: String) {
        runCatching {
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, buildNotification(text))
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showFloatingCard() {
        val dm = resources.displayMetrics
        val cardWidth = (dm.widthPixels - dp(28)).coerceAtMost(dp(420))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setColor(Color.parseColor("#F5141821"))
                setStroke(dp(1), Color.parseColor("#88FFB547"))
            }
            elevation = dp(14).toFloat()
        }

        // Main row
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(6), dp(8))
        }

        // Drag grip + status indicator
        val gripView = TextView(this).apply {
            text = "⋮⋮"
            setTextColor(Color.parseColor("#99FFB547"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setPadding(dp(2), 0, dp(8), 0)
        }
        row.addView(gripView)

        val spinner = ProgressBar(this).apply {
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FFB547"))
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                marginEnd = dp(10)
            }
        }
        loadingSpinner = spinner
        row.addView(spinner)

        // Text column
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(this).apply {
            text = "SunoVoice"
            setTextColor(Color.parseColor("#F5F1EB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = AndroidTextUtils.TruncateAt.END
        }
        val subTv = TextView(this).apply {
            text = "Loading Hinglish voice…"
            setTextColor(Color.parseColor("#B5BAC7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 2
            ellipsize = AndroidTextUtils.TruncateAt.END
        }
        titleTextView = titleTv
        subtitleTextView = subTv
        textCol.addView(titleTv)
        textCol.addView(subTv)
        row.addView(textCol)

        // Speed toggle pill
        val speedTv = TextView(this).apply {
            text = "1.0x"
            setTextColor(Color.parseColor("#FFB547"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#2A3042"))
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(6)
                marginEnd = dp(4)
            }
            setOnClickListener { cycleSpeed() }
        }
        speedButton = speedTv
        row.addView(speedTv)

        // Circular amber Play / Pause button
        val playBtn = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_media_pause)
            imageTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#3B2600"))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FFB547"))
            }
            contentDescription = "Play or pause"
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                marginStart = dp(4)
            }
            setOnClickListener { playerEngine.togglePlayPause() }
        }
        playPauseButton = playBtn
        row.addView(playBtn)

        // Clear X close button
        val closeBtn = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            imageTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#F5F1EB"))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = null
            contentDescription = "Close floating player"
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
            setOnClickListener { stopAndDismiss() }
        }
        row.addView(closeBtn)

        card.addView(row)

        // Bottom thin progress bar
        val pBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FFB547"))
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#2A3042"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(3),
            ).apply {
                setMargins(dp(18), 0, dp(18), dp(8))
            }
        }
        progressBar = pBar
        card.addView(pBar)

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            cardWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = (dm.heightPixels * 0.68f).toInt()
        }

        // Smooth finger drag listener on the card (taps on buttons still fire cleanly!)
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var startRawX = 0f
        var startRawY = 0f
        var startX = 0
        var startY = 0
        var dragging = false

        val dragListener = View.OnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startRawX = event.rawX
                    startRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - startRawX).toInt()
                    val dy = (event.rawY - startRawY).toInt()
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                    }
                    if (dragging) {
                        val maxX = ((dm.widthPixels - cardWidth) / 2).coerceAtLeast(0)
                        val maxY = (dm.heightPixels - dp(120)).coerceAtLeast(dp(40))
                        params.x = (startX + dx).coerceIn(-maxX, maxX)
                        params.y = (startY + dy).coerceIn(dp(36), maxY)
                        runCatching { windowManager.updateViewLayout(card, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val wasDrag = dragging
                    dragging = false
                    wasDrag
                }
                else -> false
            }
        }
        card.setOnTouchListener(dragListener)
        gripView.setOnTouchListener(dragListener)
        textCol.setOnTouchListener(dragListener)

        layoutParams = params
        overlayView = card
        runCatching {
            windowManager.addView(card, params)
        }.onFailure {
            Log.e(TAG, "Failed to add floating overlay window", it)
            stopSelf()
        }
    }

    private fun observePlayerState() {
        playerObserverJob?.cancel()
        playerObserverJob = serviceScope.launch {
            playerEngine.state.collect { st ->
                val showSpinner = !st.isPrepared || st.isBufferingNext
                loadingSpinner?.visibility = if (showSpinner) View.VISIBLE else View.GONE
                playPauseButton?.setImageResource(
                    if (st.isPlaying) android.R.drawable.ic_media_pause
                    else android.R.drawable.ic_media_play
                )
                speedButton?.text = PlaybackSpeeds.format(st.speed)
                if (st.durationMs > 0L) {
                    val pct = ((st.positionMs * 1000L) / st.durationMs).toInt().coerceIn(0, 1000)
                    progressBar?.progress = pct
                }
                if (st.isPrepared && !st.isBufferingNext) {
                    subtitleTextView?.text = "$currentStatusText • $currentVoiceLabel"
                }
            }
        }
    }

    private fun startReadingText(text: String) {
        activeSynthesisJob?.cancel()
        currentText = text
        titleTextView?.text = TextUtils.deriveTitle(text)
        subtitleTextView?.text = "Loading fast Hinglish voice…"
        subtitleTextView?.setTextColor(Color.parseColor("#B5BAC7"))
        loadingSpinner?.visibility = View.VISIBLE
        progressBar?.progress = 0

        activeSynthesisJob = serviceScope.launch {
            val prefs = runCatching { prefsRepository.preferences.first() }.getOrDefault(UserPreferences())
            currentVoiceLabel = "${prefs.selectedVoice.displayName} • ${prefs.deliveryStyle.label}"
            currentStatusText = "Loading…"
            speedButton?.text = PlaybackSpeeds.format(prefs.playbackSpeed)
            updateNotification("Speaking in ${prefs.selectedVoice.displayName}…")

            playerEngine.beginProgressiveSession(
                title = TextUtils.deriveTitle(text),
                voiceName = currentVoiceLabel,
                speed = prefs.playbackSpeed,
                onError = { msg -> showOverlayError(msg) },
                onFinished = { stopAndDismiss() },
            )

            try {
                val streamDir = withContext(Dispatchers.IO) {
                    File(cacheDir, "float_stream").apply {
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
                            File(streamDir, "fl_${index}_${System.nanoTime()}.wav").apply {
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
                        currentStatusText = if (total > 1 && index + 1 < total) {
                            "Part ${index + 1}/$total"
                        } else {
                            "Speaking"
                        }
                        subtitleTextView?.text = "$currentStatusText • $currentVoiceLabel"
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
                currentStatusText = "Speaking"
                subtitleTextView?.text = "Speaking • $currentVoiceLabel"
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Floating TTS timed out", e)
                showOverlayError("Timed out. Close & try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Floating TTS failed", e)
                showOverlayError(e.localizedMessage ?: "Audio error. Open SunoVoice.")
            }
        }
    }

    private fun showOverlayError(message: String) {
        loadingSpinner?.visibility = View.GONE
        subtitleTextView?.setTextColor(Color.parseColor("#FFB4AB"))
        subtitleTextView?.text = if (message.contains("app check", ignoreCase = true)) {
            "App Check token invalid — open SunoVoice & Paste Token."
        } else {
            message
        }
        overlayView?.setOnClickListener {
            val openApp = Intent(this, MainActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, currentText)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(openApp)
            stopAndDismiss()
        }
    }

    private fun cycleSpeed() {
        val current = playerEngine.state.value.speed
        val options = PlaybackSpeeds.options
        val idx = options.indexOfFirst { it == current }
        val next = options[(idx + 1) % options.size]
        playerEngine.setSpeed(next)
        serviceScope.launch { prefsRepository.setPlaybackSpeed(next) }
    }

    private fun stopAndDismiss() {
        activeSynthesisJob?.cancel()
        activeSynthesisJob = null
        playerEngine.stop()
        removeOverlayView()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun removeOverlayView() {
        overlayView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        overlayView = null
    }

    override fun onDestroy() {
        playerObserverJob?.cancel()
        activeSynthesisJob?.cancel()
        removeOverlayView()
        playerEngine.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics,
    ).toInt()
}
