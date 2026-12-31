package com.example

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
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
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.example.ai.HinglishTtsService
import com.example.audio.AudioPlayerEngine
import com.example.audio.DeviceTtsPlayer
import com.example.audio.WavUtils
import com.example.data.ClipRepository
import com.example.data.SunoDatabase
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.model.PlaybackSpeeds
import com.example.model.TextUtils
import com.example.model.VoiceEngineMode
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
import kotlin.math.sin

private const val TAG = "FloatingReaderService"
private const val CHANNEL_ID = "sunovoice_floating_reader"
private const val NOTIFICATION_ID = 4102
const val EXTRA_READ_TEXT = "extra_read_text"
const val EXTRA_SHOW_OVERLAY = "extra_show_overlay"
private const val ACTION_STOP_FLOATING = "com.example.ACTION_STOP_FLOATING"
private const val ACTION_TOGGLE_PLAY_PAUSE = "com.example.ACTION_TOGGLE_PLAY_PAUSE"

/**
 * True draggable system-overlay player that floats over Gemini / other apps
 * without blocking scrolling or redirecting away. Styled in Warm Studio Obsidian & Amber
 * with live equalizer bars, drag handle pill, and a clear X close button.
 */
class FloatingReaderService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var windowManager: WindowManager
    private lateinit var playerEngine: AudioPlayerEngine
    private lateinit var deviceTtsPlayer: DeviceTtsPlayer
    private lateinit var ttsService: HinglishTtsService
    private lateinit var prefsRepository: UserPreferencesRepository
    private lateinit var clipRepository: ClipRepository

    private var isUsingDeviceTts: Boolean = false
    private var deviceObserverJob: Job? = null

    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var statusDotView: View? = null
    private var statusBadgeTextView: TextView? = null
    private var titleTextView: TextView? = null
    private var subtitleTextView: TextView? = null
    private var playPauseButton: ImageButton? = null
    private var speedButton: TextView? = null
    private var loadingSpinner: ProgressBar? = null
    private var equalizerContainer: LinearLayout? = null
    private var equalizerBars: List<View> = emptyList()
    private var equalizerAnimator: ValueAnimator? = null
    private var progressBar: ProgressBar? = null

    private var activeSynthesisJob: Job? = null
    private var playerObserverJob: Job? = null
    private var currentText: String = ""
    private var currentVoiceLabel: String = ""
    private var currentStatusText: String = "Loading…"
    private var lastNotifText: String = ""
    private var lastNotifPlaying: Boolean? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        playerEngine = AudioPlayerEngine(this)
        deviceTtsPlayer = DeviceTtsPlayer(this)
        ttsService = HinglishTtsService()
        prefsRepository = UserPreferencesRepository(this)
        clipRepository = ClipRepository(this, SunoDatabase.getInstance(this).savedClipDao())
        ensureNotificationChannel()
        startForegroundSafely("SunoVoice ready…", isPlaying = true)
        observePlayerState()
        observeDeviceTtsState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_FLOATING -> {
                stopAndDismiss()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PLAY_PAUSE -> {
                togglePlayback()
                return START_NOT_STICKY
            }
        }

        val text = intent?.getStringExtra(EXTRA_READ_TEXT)?.trim()
        if (text.isNullOrEmpty()) {
            stopAndDismiss()
            return START_NOT_STICKY
        }

        val showOverlay = intent.getBooleanExtra(EXTRA_SHOW_OVERLAY, true)
        if (showOverlay && overlayView == null) {
            showFloatingCard()
        } else if (!showOverlay && overlayView != null) {
            removeOverlayView()
        }
        startReadingText(text)
        return START_NOT_STICKY
    }

    private fun togglePlayback() {
        if (isUsingDeviceTts) {
            if (deviceTtsPlayer.state.value.isSpeaking) {
                deviceTtsPlayer.stop()
            } else if (currentText.isNotBlank()) {
                deviceTtsPlayer.speak(
                    text = currentText,
                    speed = deviceTtsPlayer.state.value.speed,
                    onFinished = { serviceScope.launch { stopAndDismiss() } },
                )
            }
        } else {
            playerEngine.togglePlayPause()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafely(contentText: String, isPlaying: Boolean = true) {
        val notification = buildNotification(contentText, isPlaying)
        lastNotifText = contentText
        lastNotifPlaying = isPlaying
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
                "Background & Floating Reader",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Play, Pause, and Stop controls for SunoVoice playback"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(statusText: String, isPlaying: Boolean = true): Notification {
        val toggleIntent = Intent(this, FloatingReaderService::class.java).apply {
            action = ACTION_TOGGLE_PLAY_PAUSE
        }
        val togglePending = PendingIntent.getService(
            this,
            2,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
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
        val title = TextUtils.deriveTitle(currentText).ifBlank { "SunoVoice" }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(statusText)
            .setSubText("SunoVoice")
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setContentIntent(openPending)
            .addAction(
                if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (isPlaying) "Pause" else "Play",
                togglePending,
            )
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending)
            .build()
    }

    private fun updateNotification(text: String, isPlaying: Boolean = true) {
        if (text == lastNotifText && isPlaying == lastNotifPlaying) return
        lastNotifText = text
        lastNotifPlaying = isPlaying
        runCatching {
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, buildNotification(text, isPlaying))
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showFloatingCard() {
        val dm = resources.displayMetrics
        val cardWidth = (dm.widthPixels - dp(24)).coerceAtMost(dp(420))

        // Studio Obsidian vertical gradient card with warm luminous amber border
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.parseColor("#F81E2435"),
                    Color.parseColor("#F611151F"),
                ),
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(26).toFloat()
                setStroke(dp(1) + 1, Color.parseColor("#99FFB547"))
            }
            elevation = dp(18).toFloat()
        }

        // Top drag handle bar centered to clearly signal finger-drag affordance
        val handlePill = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(4).toFloat()
                setColor(Color.parseColor("#77FFB547"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(9)
                bottomMargin = dp(4)
            }
        }
        card.addView(handlePill)

        // Subtle header strip: glowing live dot + brand badge + circular close (×) button
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(10), 0)
        }

        val liveDot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FFB547"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                marginEnd = dp(6)
            }
        }
        statusDotView = liveDot

        val badgeTv = TextView(this).apply {
            text = "SUNOVOICE • LOADING"
            setTextColor(Color.parseColor("#FFD28A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
        }
        statusBadgeTextView = badgeTv

        val badgePill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#26FFB547"))
                setStroke(dp(1), Color.parseColor("#44FFB547"))
            }
            setPadding(dp(9), dp(4), dp(9), dp(4))
            addView(liveDot)
            addView(badgeTv)
        }
        headerRow.addView(badgePill)

        val headerSpacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        headerRow.addView(headerSpacer)

        val dragHint = TextView(this).apply {
            text = "Drag"
            setTextColor(Color.parseColor("#66F5F1EB"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setPadding(0, 0, dp(8), 0)
        }
        headerRow.addView(dragHint)

        // Prominent circular X close button inside a 48dp touch area
        val closeWrap = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            contentDescription = "Close floating player"
            isClickable = true
            isFocusable = true
            setOnClickListener { stopAndDismiss() }
        }
        val closeCircle = ImageView(this).apply {
            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
            imageTintList = ColorStateList.valueOf(Color.parseColor("#F5F1EB"))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#33FFFFFF"))
                setStroke(dp(1), Color.parseColor("#44FFFFFF"))
            }
            layoutParams = FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER)
        }
        closeWrap.addView(closeCircle)
        headerRow.addView(closeWrap)
        card.addView(headerRow)

        // Main player row
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(4), dp(12), dp(10))
        }

        // Studio badge housing either loading spinner or animated equalizer bars
        val eqBadge = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.parseColor("#38FFB547"),
                    Color.parseColor("#1AFFB547"),
                ),
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#66FFB547"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                marginEnd = dp(12)
            }
        }

        val spinner = ProgressBar(this).apply {
            indeterminateTintList = ColorStateList.valueOf(Color.parseColor("#FFB547"))
            layoutParams = FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER)
        }
        loadingSpinner = spinner
        eqBadge.addView(spinner)

        val eqRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }
        val bars = (0 until 4).map { idx ->
            View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(2).toFloat()
                    setColor(if (idx % 2 == 0) Color.parseColor("#FFB547") else Color.parseColor("#FFD28A"))
                }
                layoutParams = LinearLayout.LayoutParams(dp(3), dp(8 + (idx % 2) * 8)).apply {
                    marginStart = if (idx == 0) 0 else dp(3)
                }
            }.also { eqRow.addView(it) }
        }
        equalizerBars = bars
        equalizerContainer = eqRow
        eqBadge.addView(eqRow)
        row.addView(eqBadge)

        // Text column
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(this).apply {
            text = "SunoVoice"
            setTextColor(Color.parseColor("#FAF6F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = AndroidTextUtils.TruncateAt.END
        }
        val subTv = TextView(this).apply {
            text = "Loading Hinglish voice…"
            setTextColor(Color.parseColor("#B8C0D0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            maxLines = 2
            ellipsize = AndroidTextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
        }
        titleTextView = titleTv
        subtitleTextView = subTv
        textCol.addView(titleTv)
        textCol.addView(subTv)
        row.addView(textCol)

        // Styled speed pill button
        val speedTv = TextView(this).apply {
            text = "1.0x"
            setTextColor(Color.parseColor("#FFD28A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#2A3246"))
                setStroke(dp(1), Color.parseColor("#55FFB547"))
            }
            setPadding(dp(11), dp(9), dp(11), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            }
            setOnClickListener { cycleSpeed() }
        }
        speedButton = speedTv
        row.addView(speedTv)

        // Glowing gradient circular Play / Pause button
        val playBtn = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_media_pause)
            imageTintList = ColorStateList.valueOf(Color.parseColor("#2C1A00"))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.parseColor("#FFD275"),
                    Color.parseColor("#F59E0B"),
                ),
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(1), Color.parseColor("#88FFF3D6"))
            }
            elevation = dp(4).toFloat()
            contentDescription = "Play or pause"
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
            setOnClickListener {
                if (isUsingDeviceTts) {
                    if (deviceTtsPlayer.state.value.isSpeaking) {
                        deviceTtsPlayer.stop()
                    } else if (currentText.isNotBlank()) {
                        deviceTtsPlayer.speak(
                            text = currentText,
                            speed = deviceTtsPlayer.state.value.speed,
                            onFinished = { serviceScope.launch { stopAndDismiss() } },
                        )
                    }
                } else {
                    playerEngine.togglePlayPause()
                }
            }
        }
        playPauseButton = playBtn
        row.addView(playBtn)

        card.addView(row)

        // Rounded sleek bottom progress bar
        val pBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
            val trackBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(4).toFloat()
                setColor(Color.parseColor("#293145"))
            }
            val fillDraw = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    Color.parseColor("#FFB547"),
                    Color.parseColor("#FFE09E"),
                ),
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(4).toFloat()
            }
            progressDrawable = LayerDrawable(
                arrayOf(
                    trackBg,
                    ClipDrawable(fillDraw, Gravity.START, ClipDrawable.HORIZONTAL),
                )
            ).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(4),
            ).apply {
                setMargins(dp(16), 0, dp(16), dp(12))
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

        // Smooth finger drag listener on the card, header, handle & text column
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
                        val maxY = (dm.heightPixels - dp(150)).coerceAtLeast(dp(40))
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
        handlePill.setOnTouchListener(dragListener)
        headerRow.setOnTouchListener(dragListener)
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

    private fun updateEqualizerAnimation(isPlaying: Boolean) {
        if (isPlaying) {
            if (equalizerAnimator?.isRunning == true) return
            equalizerAnimator = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
                duration = 900L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { anim ->
                    val phase = anim.animatedValue as Float
                    equalizerBars.forEachIndexed { idx, bar ->
                        val heightDp = 6f + 16f * ((sin(phase + idx * 1.15f) + 1f) / 2f)
                        bar.layoutParams = (bar.layoutParams as LinearLayout.LayoutParams).apply {
                            height = dp(heightDp.toInt())
                        }
                    }
                }
                start()
            }
        } else {
            equalizerAnimator?.cancel()
            equalizerAnimator = null
            equalizerBars.forEachIndexed { idx, bar ->
                bar.layoutParams = (bar.layoutParams as LinearLayout.LayoutParams).apply {
                    height = dp(if (idx % 2 == 0) 7 else 13)
                }
            }
        }
    }

    private fun setStatusBadge(label: String, dotColorHex: String) {
        statusBadgeTextView?.text = label
        (statusDotView?.background as? GradientDrawable)?.setColor(Color.parseColor(dotColorHex))
    }

    private fun observePlayerState() {
        playerObserverJob?.cancel()
        playerObserverJob = serviceScope.launch {
            playerEngine.state.collect { st ->
                if (isUsingDeviceTts) return@collect
                val showSpinner = !st.isPrepared || st.isBufferingNext
                loadingSpinner?.visibility = if (showSpinner) View.VISIBLE else View.GONE
                equalizerContainer?.visibility = if (showSpinner) View.GONE else View.VISIBLE
                updateEqualizerAnimation(!showSpinner && st.isPlaying)

                playPauseButton?.setImageResource(
                    if (st.isPlaying) android.R.drawable.ic_media_pause
                    else android.R.drawable.ic_media_play
                )
                speedButton?.text = PlaybackSpeeds.format(st.speed)
                if (st.durationMs > 0L) {
                    val pct = ((st.positionMs * 1000L) / st.durationMs).toInt().coerceIn(0, 1000)
                    progressBar?.progress = pct
                }
                when {
                    showSpinner -> {
                        setStatusBadge("SUNOVOICE • LOADING", "#FFB547")
                        updateNotification("Loading Hinglish voice…", isPlaying = true)
                    }
                    st.isPlaying -> {
                        setStatusBadge("SUNOVOICE • PLAYING", "#4ADE80")
                        subtitleTextView?.text = "$currentStatusText • $currentVoiceLabel"
                        updateNotification("Playing • $currentVoiceLabel", isPlaying = true)
                    }
                    else -> {
                        setStatusBadge("SUNOVOICE • PAUSED", "#94A3B8")
                        subtitleTextView?.text = "Paused • $currentVoiceLabel"
                        updateNotification("Paused • Tap Play to resume", isPlaying = false)
                    }
                }
            }
        }
    }

    private fun observeDeviceTtsState() {
        deviceObserverJob?.cancel()
        deviceObserverJob = serviceScope.launch {
            deviceTtsPlayer.state.collect { dst ->
                if (!isUsingDeviceTts) return@collect
                if (dst.error != null) {
                    showOverlayError(dst.error)
                    return@collect
                }
                loadingSpinner?.visibility = View.GONE
                equalizerContainer?.visibility = View.VISIBLE
                updateEqualizerAnimation(dst.isSpeaking)
                playPauseButton?.setImageResource(
                    if (dst.isSpeaking) android.R.drawable.ic_media_pause
                    else android.R.drawable.ic_media_play
                )
                speedButton?.text = PlaybackSpeeds.format(dst.speed)
                progressBar?.progress = (dst.progressFraction * 1000f).toInt().coerceIn(0, 1000)
                if (dst.isSpeaking) {
                    setStatusBadge("SUNOVOICE • UNLIMITED", "#4ADE80")
                    val partInfo = if (dst.totalParts > 1) "Part ${dst.currentPart}/${dst.totalParts} • " else ""
                    subtitleTextView?.text = "${partInfo}${dst.activeVoiceLabel}"
                    updateNotification("${partInfo}Playing in background", isPlaying = true)
                } else {
                    setStatusBadge("SUNOVOICE • READY", "#FFB547")
                    subtitleTextView?.text = "Tap Play to read • Free Unlimited"
                    updateNotification("Paused • Tap Play to read", isPlaying = false)
                }
            }
        }
    }

    private fun startReadingText(text: String) {
        activeSynthesisJob?.cancel()
        currentText = text
        titleTextView?.text = TextUtils.deriveTitle(text)
        subtitleTextView?.text = "Starting Hinglish voice…"
        subtitleTextView?.setTextColor(Color.parseColor("#B8C0D0"))
        loadingSpinner?.visibility = View.VISIBLE
        equalizerContainer?.visibility = View.GONE
        updateEqualizerAnimation(false)
        setStatusBadge("SUNOVOICE • LOADING", "#FFB547")
        progressBar?.progress = 0
        overlayView?.setOnClickListener(null)

        activeSynthesisJob = serviceScope.launch {
            val prefs = runCatching { prefsRepository.preferences.first() }.getOrDefault(UserPreferences())
            speedButton?.text = PlaybackSpeeds.format(prefs.playbackSpeed)

            if (prefs.engineMode == VoiceEngineMode.UNLIMITED_FREE) {
                isUsingDeviceTts = true
                playerEngine.stop()
                updateNotification("Unlimited free Hinglish reading…")
                deviceTtsPlayer.speak(
                    text = text,
                    speed = prefs.playbackSpeed,
                    onFinished = {
                        serviceScope.launch { stopAndDismiss() }
                    },
                )
                return@launch
            }

            isUsingDeviceTts = false
            deviceTtsPlayer.stop()
            currentVoiceLabel = "${prefs.selectedVoice.displayName} • ${prefs.deliveryStyle.label}"
            currentStatusText = "Loading…"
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
        equalizerContainer?.visibility = View.GONE
        updateEqualizerAnimation(false)
        setStatusBadge("SUNOVOICE • TAP TO FIX", "#F87171")
        subtitleTextView?.setTextColor(Color.parseColor("#FFB4AB"))
        val isQuotaError = message.contains("quota", ignoreCase = true) ||
            message.contains("billing", ignoreCase = true) ||
            message.contains("exceeded", ignoreCase = true)
        val isAppCheckError = message.contains("app check", ignoreCase = true)
        subtitleTextView?.text = when {
            isQuotaError -> "AI quota full — tap card for Unlimited Free voice!"
            isAppCheckError -> "App Check token invalid — tap to fix or use Free voice."
            else -> message
        }
        overlayView?.setOnClickListener {
            if (isQuotaError) {
                isUsingDeviceTts = true
                overlayView?.setOnClickListener(null)
                subtitleTextView?.setTextColor(Color.parseColor("#B8C0D0"))
                serviceScope.launch { prefsRepository.setEngineMode(VoiceEngineMode.UNLIMITED_FREE) }
                deviceTtsPlayer.speak(
                    text = currentText,
                    speed = playerEngine.state.value.speed,
                    onFinished = { serviceScope.launch { stopAndDismiss() } },
                )
            } else {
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
    }

    private fun cycleSpeed() {
        val current = if (isUsingDeviceTts) deviceTtsPlayer.state.value.speed else playerEngine.state.value.speed
        val options = PlaybackSpeeds.options
        val idx = options.indexOfFirst { it == current }
        val next = options[(idx + 1) % options.size]
        playerEngine.setSpeed(next)
        deviceTtsPlayer.setSpeed(next)
        serviceScope.launch { prefsRepository.setPlaybackSpeed(next) }
    }

    private fun stopAndDismiss() {
        activeSynthesisJob?.cancel()
        activeSynthesisJob = null
        playerEngine.stop()
        deviceTtsPlayer.stop()
        removeOverlayView()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun removeOverlayView() {
        updateEqualizerAnimation(false)
        overlayView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        overlayView = null
    }

    override fun onDestroy() {
        playerObserverJob?.cancel()
        deviceObserverJob?.cancel()
        activeSynthesisJob?.cancel()
        removeOverlayView()
        playerEngine.release()
        deviceTtsPlayer.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics,
    ).toInt()
}
