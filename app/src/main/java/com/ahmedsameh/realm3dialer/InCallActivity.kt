package com.ahmedsameh.realm3dialer

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telecom.Call
import android.telecom.CallAudioState
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * Redesigned full-bleed in-call screen with ambient gradient backdrop,
 * pulsing avatar halo, async lock-screen-safe contact lookup, 2×3
 * circular icon-tile controls, 48dp keep-screen-on chip, haptic DTMF,
 * and upgraded SwipeToAnswerView.
 */
class InCallActivity : Activity() {

    private lateinit var rootView: LinearLayout
    private lateinit var recordingPill: LinearLayout
    private lateinit var recordingDot: View
    private lateinit var recordingStatusText: TextView
    private lateinit var recordingMeterTrack: FrameLayout
    private lateinit var recordingMeterFill: View
    private lateinit var recordingSilenceText: TextView
    private lateinit var speakerAssistChip: LinearLayout
    private lateinit var avatarHalo: View
    private lateinit var avatarBox: FrameLayout
    private lateinit var avatarImage: ImageView
    private lateinit var avatarInitial: TextView
    private lateinit var callerText: TextView
    private lateinit var numberText: TextView
    private lateinit var stateText: TextView
    private lateinit var simBadge: TextView
    private lateinit var durationText: TextView
    private lateinit var secondCallPill: LinearLayout
    private lateinit var secondCallText: TextView
    private lateinit var swipeView: SwipeToAnswerView
    private lateinit var answerButton: LinearLayout
    private lateinit var endButton: LinearLayout
    private lateinit var endButtonIcon: ImageView
    private lateinit var endButtonLabel: TextView
    private lateinit var controlsGrid: LinearLayout
    private lateinit var dtmfPanel: LinearLayout
    private lateinit var keepScreenChip: LinearLayout
    private lateinit var keepScreenLabel: TextView
    private lateinit var keepScreenIcon: ImageView

    private lateinit var muteTile: ControlTile
    private lateinit var keypadTile: ControlTile
    private lateinit var speakerTile: ControlTile
    private lateinit var recordTile: ControlTile
    private lateinit var holdTile: ControlTile
    private lateinit var bluetoothTile: ControlTile

    private var dtmfVisible = false
    private var dtmfWasVisible = false
    private var lastStateText: String? = null
    private var lastRingingBg: Boolean? = null
    private var identityNumber: String? = null
    private var identity: CallerIdentity = CallerIdentity(null, null)
    private var lastPhotoUri: Uri? = null
    private var lookupGen = 0

    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val timerHandler = Handler(Looper.getMainLooper())
    private var dtmfStopRunnable: Runnable? = null
    private val timerRunnable = object : Runnable {
        override fun run() {
            updateDuration()
            timerHandler.postDelayed(this, 500L)
        }
    }

    private val sessionListener: () -> Unit = {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) refresh()
        }
    }

    private var identityHiddenByScreenOff = false
    private val lockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    identityHiddenByScreenOff = true
                    lookupGen++
                    identity = CallerIdentity(null, null)
                    identityNumber = null
                    lastPhotoUri = null
                }
                Intent.ACTION_USER_PRESENT -> {
                    identityHiddenByScreenOff = false
                }
            }
            refresh()
        }
    }

    private data class ControlTile(
        val root: LinearLayout,
        val circle: ImageButton,
        val label: TextView,
        val iconRes: Int
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        UiKit.enableEdgeToEdge(window)
        CallSession.bind(this)
        val ui = buildUi()
        setContentView(ui)
        UiMotion.enterPanel(ui, true)
        registerReceiver(
            lockReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
        )
        refresh()
    }

    override fun onResume() {
        super.onResume()
        CallSession.listener = sessionListener
        timerHandler.removeCallbacks(timerRunnable)
        timerHandler.post(timerRunnable)
        refresh()
    }

    override fun onPause() {
        timerHandler.removeCallbacks(timerRunnable)
        if (CallSession.listener === sessionListener) {
            CallSession.listener = null
        }
        super.onPause()
    }

    override fun onDestroy() {
        try { unregisterReceiver(lockReceiver) } catch (_: RuntimeException) {}
        timerHandler.removeCallbacks(timerRunnable)
        dtmfStopRunnable?.let { timerHandler.removeCallbacks(it) }
        if (::avatarHalo.isInitialized) UiMotion.stopPulse(avatarHalo, restoreAlpha = 0.45f)
        if (::recordingDot.isInitialized) UiMotion.stopPulse(recordingDot)
        if (CallSession.listener === sessionListener) {
            CallSession.listener = null
        }
        bgExecutor.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (dtmfVisible) {
            dtmfVisible = false
            refresh()
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    // ------------------------------------------------------------------
    // UI construction
    // ------------------------------------------------------------------

    private fun buildUi(): View {
        rootView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            background = ambientBackground(ringing = false)
        }
        UiKit.applySystemBarPadding(
            rootView,
            applyTop = true,
            applyBottom = true,
            extraTopDp = 12,
            extraBottomDp = 12
        )

        // Live recording pill + tap-to-dismiss error
        recordingPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            background = UiKit.rounded(
                this@InCallActivity,
                color(R.color.call_red_container),
                20f,
                color(R.color.call_red),
                1f
            )
            setPadding(dp(14), dp(7), dp(14), dp(7))
            visibility = View.GONE
            setOnClickListener {
                if (!CallRecorder.isRecording && !CallRecorder.lastError.isNullOrEmpty()) {
                    CallRecorder.clearError()
                    refresh()
                }
            }
        }
        recordingDot = View(this).apply {
            background = UiKit.oval(this@InCallActivity, color(R.color.call_red))
        }
        recordingPill.addView(
            recordingDot,
            LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(8) }
        )
        recordingStatusText = TextView(this).apply {
            textSize = 13f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            setTextColor(color(R.color.call_red))
        }
        recordingPill.addView(recordingStatusText)
        rootView.addView(
            recordingPill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        )

        // Live real-time audio level meter bar so user can confirm capture during the call
        recordingMeterTrack = FrameLayout(this).apply {
            background = UiKit.rounded(
                this@InCallActivity,
                color(R.color.surface_variant),
                6f
            )
            visibility = View.GONE
            contentDescription = "مؤشر مستوى صوت التسجيل"
        }
        recordingMeterFill = View(this).apply {
            background = UiKit.rounded(
                this@InCallActivity,
                color(R.color.call_green),
                6f
            )
        }
        recordingMeterTrack.addView(
            recordingMeterFill,
            FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START)
        )
        rootView.addView(
            recordingMeterTrack,
            LinearLayout.LayoutParams(dp(180), dp(6)).apply { bottomMargin = dp(4) }
        )

        // Silence warning shown if recording runs > 3s with zero peak signal
        recordingSilenceText = TextView(this).apply {
            textSize = 11.5f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.warning_amber))
            visibility = View.GONE
        }
        rootView.addView(
            recordingSilenceText,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        )

        // One-tap speakerphone helper when recording via mic/software source on earpiece
        speakerAssistChip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            background = UiKit.rippleRect(
                this@InCallActivity,
                color(R.color.warning_container),
                24f,
                color(R.color.accent_ripple),
                color(R.color.warning_amber),
                1f
            )
            setPadding(dp(14), dp(6), dp(14), dp(6))
            visibility = View.GONE
            contentDescription = "تفعيل المكبر لتحسين تسجيل صوت الطرف الآخر"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                CallSession.enableSpeakerForRecording()
                refresh()
            }
        }
        speakerAssistChip.addView(
            ImageView(this).apply {
                setImageDrawable(
                    UiKit.tintedIcon(this@InCallActivity, R.drawable.ic_speaker, color(R.color.warning_amber), 18)
                )
            },
            LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) }
        )
        speakerAssistChip.addView(TextView(this).apply {
            text = "فعّل المكبر لسماع صوت الطرف الآخر بالتسجيل"
            textSize = 12f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            setTextColor(color(R.color.warning_amber))
        })
        rootView.addView(
            speakerAssistChip,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        )

        rootView.addView(View(this), LinearLayout.LayoutParams(1, 0, 0.35f))

        // Pulsing halo + circular avatar
        val avatarStage = FrameLayout(this)
        val haloSize = dp(148)
        val avSize = dp(108)
        avatarHalo = View(this).apply {
            background = UiKit.oval(this@InCallActivity, color(R.color.accent_container))
            alpha = 0.45f
        }
        avatarStage.addView(avatarHalo, FrameLayout.LayoutParams(haloSize, haloSize, Gravity.CENTER))

        avatarBox = FrameLayout(this)
        avatarInitial = TextView(this).apply {
            textSize = 44f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.on_call_action))
            background = UiKit.avatarGradient(this@InCallActivity, "نداء")
        }
        avatarImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            contentDescription = "صورة المتصل"
            background = UiKit.oval(this@InCallActivity, color(R.color.surface_variant))
            clipToOutline = true
        }
        avatarBox.addView(avatarInitial, FrameLayout.LayoutParams(avSize, avSize))
        avatarBox.addView(avatarImage, FrameLayout.LayoutParams(avSize, avSize))
        avatarStage.addView(avatarBox, FrameLayout.LayoutParams(avSize, avSize, Gravity.CENTER))
        rootView.addView(avatarStage, LinearLayout.LayoutParams(haloSize, haloSize))

        callerText = TextView(this).apply {
            textSize = 28f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(color(R.color.on_surface))
        }
        rootView.addView(callerText, topMarginParams(18))

        numberText = TextView(this).apply {
            textSize = 15.5f
            typeface = UiKit.numeric(this@InCallActivity, bold = false)
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_LTR
            setTextColor(color(R.color.on_surface_variant))
        }
        rootView.addView(numberText, topMarginParams(4))

        stateText = TextView(this).apply {
            textSize = 15.5f
            typeface = UiKit.arabic(this@InCallActivity, bold = false)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.on_surface_variant))
        }
        rootView.addView(stateText, topMarginParams(8))

        simBadge = TextView(this).apply {
            textSize = 12f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            setTextColor(color(R.color.accent))
            background = UiKit.rounded(this@InCallActivity, color(R.color.accent_container), 12f)
            setPadding(dp(12), dp(3), dp(12), dp(3))
            visibility = View.GONE
        }
        rootView.addView(
            simBadge,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )

        durationText = TextView(this).apply {
            textSize = 21f
            typeface = UiKit.numeric(this@InCallActivity, bold = true)
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_LTR
            setTextColor(color(R.color.on_surface))
            contentDescription = "مدة المكالمة"
        }
        rootView.addView(durationText, topMarginParams(8))

        // Waiting / second call pill
        secondCallPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            background = UiKit.rippleRect(
                this@InCallActivity,
                color(R.color.accent_container),
                24f,
                color(R.color.accent_ripple)
            )
            setPadding(dp(16), dp(8), dp(16), dp(8))
            visibility = View.GONE
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                CallSession.swapCalls()
            }
        }
        secondCallText = TextView(this).apply {
            textSize = 13.5f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            setTextColor(color(R.color.accent))
        }
        secondCallPill.addView(secondCallText)
        rootView.addView(
            secondCallPill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )

        rootView.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        // DTMF keypad
        dtmfPanel = buildDtmfPanel().apply { visibility = View.GONE }
        rootView.addView(
            dtmfPanel,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        )

        // Keep-screen-on chip (48dp touch height)
        keepScreenChip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            isClickable = true
            isFocusable = true
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                val prefs = CallSession.prefs(this@InCallActivity)
                prefs.disableProximityScreenOff = !prefs.disableProximityScreenOff
                CallSession.applyProximityForCurrentCall(this@InCallActivity)
                refresh()
            }
        }
        keepScreenIcon = ImageView(this)
        keepScreenChip.addView(
            keepScreenIcon,
            LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) }
        )
        keepScreenLabel = TextView(this).apply {
            textSize = 13f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
        }
        keepScreenChip.addView(keepScreenLabel)
        rootView.addView(
            keepScreenChip,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(48)
            ).apply { bottomMargin = dp(12) }
        )

        // 2x3 circular icon-tile control grid
        controlsGrid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
        }
        muteTile = buildControlTile("كتم", R.drawable.ic_mic_off) {
            CallSession.setMuted(CallSession.audioState?.isMuted != true)
        }
        keypadTile = buildControlTile("لوحة", R.drawable.ic_tab_keypad) {
            dtmfVisible = !dtmfVisible
            refresh()
        }
        speakerTile = buildControlTile("مكبر", R.drawable.ic_speaker) {
            val route = CallSession.audioState?.route
            CallSession.setAudioRoute(
                if (route == CallAudioState.ROUTE_SPEAKER) CallAudioState.ROUTE_EARPIECE
                else CallAudioState.ROUTE_SPEAKER
            )
        }
        recordTile = buildControlTile("تسجيل", R.drawable.ic_record) {
            onRecordTapped()
        }
        holdTile = buildControlTile("انتظار", R.drawable.ic_pause) {
            CallSession.toggleHold()
        }
        bluetoothTile = buildControlTile("بلوتوث", R.drawable.ic_bluetooth) {
            val route = CallSession.audioState?.route
            CallSession.setAudioRoute(
                if (route == CallAudioState.ROUTE_BLUETOOTH) CallAudioState.ROUTE_EARPIECE
                else CallAudioState.ROUTE_BLUETOOTH
            )
        }
        fun addTileRow(tiles: List<ControlTile>) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                gravity = Gravity.CENTER
            }
            tiles.forEach { tile ->
                row.addView(tile.root, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            controlsGrid.addView(
                row,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            )
        }
        addTileRow(listOf(muteTile, keypadTile, speakerTile))
        addTileRow(listOf(recordTile, holdTile, bluetoothTile))
        rootView.addView(
            controlsGrid,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        )

        // Upgraded swipe-to-answer pill
        swipeView = SwipeToAnswerView(this).apply {
            onAnswer = { CallSession.answer() }
            onReject = { CallSession.rejectOrEnd() }
        }
        rootView.addView(
            swipeView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(74)
            ).apply { bottomMargin = dp(14) }
        )

        // Accessible Answer / Reject / End buttons
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
        }
        answerButton = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            elevation = dp(4).toFloat()
            background = UiKit.gradientRippleRect(
                this@InCallActivity,
                color(R.color.call_green),
                color(R.color.call_green_dark),
                32f,
                0x44FFFFFF
            )
            contentDescription = "رد على المكالمة"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                CallSession.answer()
            }
            addView(
                ImageView(this@InCallActivity).apply {
                    setImageDrawable(
                        UiKit.tintedIcon(this@InCallActivity, R.drawable.ic_phone, color(R.color.on_call_action), 22)
                    )
                },
                LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) }
            )
            addView(TextView(this@InCallActivity).apply {
                text = "رد"
                textSize = 18f
                typeface = UiKit.arabic(this@InCallActivity, bold = true)
                setTextColor(color(R.color.on_call_action))
            })
        }
        actionRow.addView(
            answerButton,
            LinearLayout.LayoutParams(0, dp(64), 1f).apply { marginEnd = dp(8) }
        )

        endButton = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            elevation = dp(4).toFloat()
            background = UiKit.gradientRippleRect(
                this@InCallActivity,
                color(R.color.call_red),
                color(R.color.call_red_dark),
                32f,
                0x44FFFFFF
            )
            contentDescription = "إنهاء المكالمة"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                CallSession.rejectOrEnd()
            }
        }
        endButtonIcon = ImageView(this).apply {
            setImageDrawable(
                UiKit.tintedIcon(this@InCallActivity, R.drawable.ic_call_end, color(R.color.on_call_action), 22)
            )
        }
        endButtonLabel = TextView(this).apply {
            text = "إنهاء"
            textSize = 18f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            setTextColor(color(R.color.on_call_action))
        }
        endButton.addView(endButtonIcon, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) })
        endButton.addView(endButtonLabel)
        actionRow.addView(
            endButton,
            LinearLayout.LayoutParams(0, dp(64), 1f).apply { marginStart = dp(8) }
        )
        rootView.addView(actionRow)
        return rootView
    }

    private fun buildControlTile(label: String, iconRes: Int, onClick: () -> Unit): ControlTile {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
        val circle = ImageButton(this).apply {
            val size = dp(60)
            minimumWidth = size
            minimumHeight = size
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = label
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                onClick()
            }
        }
        val labelView = TextView(this).apply {
            text = label
            textSize = 12.5f
            typeface = UiKit.arabic(this@InCallActivity, bold = false)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.on_surface_variant))
        }
        root.addView(circle, LinearLayout.LayoutParams(dp(60), dp(60)))
        root.addView(
            labelView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )
        return ControlTile(root, circle, labelView, iconRes)
    }

    private fun buildDtmfPanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            background = UiKit.rounded(
                this@InCallActivity,
                color(R.color.surface_elevated),
                24f,
                color(R.color.stroke_subtle),
                1f
            )
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        listOf("123", "456", "789", "*0#").forEach { rowDigits ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
            }
            rowDigits.forEach { digit ->
                val key = TextView(this).apply {
                    text = digit.toString()
                    textSize = 22f
                    typeface = UiKit.numeric(this@InCallActivity, bold = true)
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = true
                    background = UiKit.rippleRect(
                        this@InCallActivity,
                        color(R.color.surface_variant),
                        22f,
                        color(R.color.accent_ripple)
                    )
                    setTextColor(color(R.color.on_surface))
                    UiMotion.pressFeedback(this)
                    contentDescription = "رقم $digit"
                    setOnClickListener {
                        UiKit.tapHaptic(it)
                        val call = CallSession.currentCall ?: return@setOnClickListener
                        dtmfStopRunnable?.let { r -> timerHandler.removeCallbacks(r) }
                        runCatching { call.stopDtmfTone() }
                        try {
                            call.playDtmfTone(digit)
                            val stopTask = Runnable { runCatching { call.stopDtmfTone() } }
                            dtmfStopRunnable = stopTask
                            timerHandler.postDelayed(stopTask, 150L)
                        } catch (_: RuntimeException) {
                        }
                    }
                }
                row.addView(
                    key,
                    LinearLayout.LayoutParams(0, dp(52), 1f).apply {
                        marginStart = dp(4)
                        marginEnd = dp(4)
                        topMargin = dp(3)
                        bottomMargin = dp(3)
                    }
                )
            }
            panel.addView(row)
        }
        return panel
    }

    private fun ambientBackground(ringing: Boolean): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(
            color(if (ringing) R.color.incall_bg_ringing else R.color.incall_bg_top),
            color(R.color.incall_bg_bottom)
        )
    )

    // ------------------------------------------------------------------
    // State rendering (async lookup + lock-screen privacy strictly preserved)
    // ------------------------------------------------------------------

    private fun refresh() {
        if (!::callerText.isInitialized) return
        val call = CallSession.currentCall
        if (call == null) {
            if (!isFinishing) finish()
            return
        }
        val details = call.details
        val number = details?.handle?.schemeSpecificPart
        val keyguardLocked = identityHiddenByScreenOff ||
            getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

        // Async lookup off the main thread, strictly skipped when locked
        if (!keyguardLocked && number != identityNumber) {
            identityNumber = number
            identity = CallerIdentity(null, null)
            val gen = ++lookupGen
            bgExecutor.execute {
                val found = ContactLookup.lookup(this, number)
                runOnUiThread {
                    if (isFinishing || isDestroyed || gen != lookupGen) return@runOnUiThread
                    val stillLocked = identityHiddenByScreenOff ||
                        getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
                    if (stillLocked) return@runOnUiThread
                    identity = found
                    refresh()
                }
            }
        }

        val displayName = if (keyguardLocked) {
            null
        } else {
            identity.displayName ?: details?.callerDisplayName?.takeIf { it.isNotBlank() }
        }
        val callerIsNumber = !keyguardLocked && displayName == null && number != null
        callerText.text = when {
            keyguardLocked -> "نداء"
            else -> displayName ?: number ?: "رقم مخفي أو غير معروف"
        }
        callerText.typeface = if (callerIsNumber) UiKit.numeric(this, bold = true)
        else UiKit.arabic(this, bold = true)
        callerText.layoutDirection =
            if (callerIsNumber) View.LAYOUT_DIRECTION_LTR else View.LAYOUT_DIRECTION_RTL
        callerText.textDirection =
            if (callerIsNumber) View.TEXT_DIRECTION_LTR else View.TEXT_DIRECTION_RTL

        numberText.text = if (!keyguardLocked && displayName != null) number.orEmpty() else ""
        numberText.visibility = if (numberText.text.isNullOrEmpty()) View.GONE else View.VISIBLE

        // Avatar & cached photo (reuses existing GradientDrawable)
        val photo = if (keyguardLocked) null else identity.photoUri
        if (photo != lastPhotoUri) {
            lastPhotoUri = photo
            UiKit.loadPhoto(this, photo, avatarImage, avatarInitial)
        }
        if (keyguardLocked) {
            avatarImage.visibility = View.GONE
            avatarInitial.visibility = View.VISIBLE
            UiKit.applyAvatarGradient(avatarInitial, "نداء")
            avatarInitial.text = "؟"
        } else {
            val seed = displayName ?: number ?: "نداء"
            UiKit.applyAvatarGradient(avatarInitial, seed)
            avatarInitial.text = UiKit.avatarInitial(displayName)
        }

        // State + SIM badge
        val simLabel = if (keyguardLocked) null else TelecomHelper.accountLabel(this, details?.accountHandle)
        val direction = when (details?.callDirection) {
            Call.Details.DIRECTION_INCOMING -> "مكالمة واردة"
            Call.Details.DIRECTION_OUTGOING -> "مكالمة صادرة"
            else -> "مكالمة"
        }
        val newStateText = "$direction • ${stateName(call.state)}"
        if (newStateText != lastStateText) {
            val first = lastStateText == null
            lastStateText = newStateText
            if (first) stateText.text = newStateText
            else UiMotion.fadeSwap(stateText) { stateText.text = newStateText }
        }
        if (!simLabel.isNullOrBlank()) {
            simBadge.text = simLabel
            simBadge.visibility = View.VISIBLE
        } else {
            simBadge.visibility = View.GONE
        }

        // Waiting / second call pill
        val others = CallSession.allCalls().filter { it !== call }
        if (others.isEmpty()) {
            secondCallPill.visibility = View.GONE
        } else {
            secondCallPill.visibility = View.VISIBLE
            secondCallText.text = if (keyguardLocked) {
                "مكالمة أخرى (${others.size}) • اضغط للتبديل"
            } else {
                val summary = others.joinToString("، ") { other ->
                    val otherNumber = other.details?.handle?.schemeSpecificPart ?: "رقم مخفي"
                    "$otherNumber (${stateName(other.state)})"
                }
                "$summary • اضغط للتبديل"
            }
        }

        val ringing = call.state == Call.STATE_RINGING
        if (lastRingingBg != ringing) {
            lastRingingBg = ringing
            rootView.background = ambientBackground(ringing)
        }
        answerButton.visibility = if (ringing) View.VISIBLE else View.GONE
        swipeView.visibility = if (ringing) View.VISIBLE else View.GONE
        endButtonLabel.text = if (ringing) "رفض" else "إنهاء"
        endButton.contentDescription = if (ringing) "رفض المكالمة" else "إنهاء المكالمة"
        val endParams = endButton.layoutParams as LinearLayout.LayoutParams
        endParams.marginStart = if (ringing) dp(8) else 0
        endButton.layoutParams = endParams

        val inCall = call.state == Call.STATE_ACTIVE ||
            call.state == Call.STATE_HOLDING ||
            call.state == Call.STATE_DIALING ||
            call.state == Call.STATE_CONNECTING
        controlsGrid.visibility = if (inCall) View.VISIBLE else View.GONE
        dtmfPanel.visibility = if (inCall && dtmfVisible) View.VISIBLE else View.GONE
        if (dtmfPanel.visibility == View.VISIBLE && !dtmfWasVisible) {
            UiMotion.enterPanel(dtmfPanel, true)
        }
        dtmfWasVisible = dtmfPanel.visibility == View.VISIBLE

        if (call.state == Call.STATE_RINGING ||
            call.state == Call.STATE_DIALING ||
            call.state == Call.STATE_CONNECTING
        ) {
            avatarHalo.background = UiKit.oval(
                this,
                color(if (ringing) R.color.call_green_container else R.color.accent_container)
            )
            UiMotion.startPulse(avatarHalo, maxScale = 1.18f, minAlpha = 0.25f, maxAlpha = 0.75f)
        } else {
            UiMotion.stopPulse(avatarHalo, restoreAlpha = 0.30f)
        }

        val audio = CallSession.audioState
        styleTile(muteTile, audio?.isMuted == true, "كتم")
        styleTile(speakerTile, audio?.route == CallAudioState.ROUTE_SPEAKER, "مكبر")
        styleTile(keypadTile, dtmfVisible, "لوحة")

        val btSupported = audio?.supportedRouteMask?.and(CallAudioState.ROUTE_BLUETOOTH) != 0
        bluetoothTile.root.visibility = if (btSupported) View.VISIBLE else View.INVISIBLE
        styleTile(bluetoothTile, audio?.route == CallAudioState.ROUTE_BLUETOOTH, "بلوتوث")

        val canHold = runCatching { details?.can(Call.Details.CAPABILITY_HOLD) == true }.getOrDefault(false)
        holdTile.root.visibility = if (canHold) View.VISIBLE else View.INVISIBLE
        holdTile.label.text = if (call.state == Call.STATE_HOLDING) "استئناف" else "انتظار"
        styleTile(holdTile, call.state == Call.STATE_HOLDING, holdTile.label.text.toString())

        val canRecord = call.state == Call.STATE_ACTIVE || call.state == Call.STATE_HOLDING
        recordTile.circle.isEnabled = canRecord
        recordTile.root.alpha = if (canRecord) 1f else 0.42f
        val recording = CallRecorder.isRecording
        recordTile.label.text = if (recording) "إيقاف" else "تسجيل"
        styleTile(
            recordTile,
            recording,
            if (recording) "إيقاف التسجيل" else "تسجيل المكالمة",
            activeBg = color(R.color.call_red),
            activeTint = color(R.color.on_call_action)
        )

        val keepScreenOn = CallSession.prefs(this).disableProximityScreenOff
        keepScreenChip.visibility = if (inCall) View.VISIBLE else View.GONE
        keepScreenLabel.text = if (keepScreenOn) "الشاشة مضاءة دائمًا (حساس القرب معطّل)" else "حساس القرب مفعّل"
        val chipTint = color(if (keepScreenOn) R.color.accent else R.color.on_surface_variant)
        keepScreenLabel.setTextColor(chipTint)
        keepScreenIcon.setImageDrawable(UiKit.tintedIcon(this, R.drawable.ic_screen_on, chipTint, 18))
        keepScreenChip.background = UiKit.rippleRect(
            this,
            color(if (keepScreenOn) R.color.accent_container else R.color.incall_tile),
            24f,
            color(R.color.accent_ripple),
            color(if (keepScreenOn) R.color.accent else R.color.stroke_subtle),
            1f
        )
        keepScreenChip.contentDescription = keepScreenLabel.text

        applyKeepScreenOn()
        updateDuration(call)
    }

    private fun styleTile(
        tile: ControlTile,
        active: Boolean,
        label: String,
        activeBg: Int = color(R.color.incall_tile_active),
        activeTint: Int = color(R.color.on_call_action)
    ) {
        val bg = if (active) activeBg else color(R.color.incall_tile)
        val tint = if (active) activeTint else color(R.color.on_surface)
        val stroke = if (active) null else color(R.color.stroke_subtle)
        tile.circle.background = UiKit.rippleOval(
            this,
            bg,
            if (active) 0x44FFFFFF else color(R.color.accent_ripple),
            stroke,
            1f
        )
        tile.circle.elevation = dp(if (active) 4 else 1).toFloat()
        tile.circle.setImageDrawable(UiKit.tintedIcon(this, tile.iconRes, tint, 24))
        tile.circle.contentDescription = label + if (active) "، مفعّل" else "، غير مفعّل"
        tile.label.typeface = UiKit.arabic(this, bold = active)
        tile.label.setTextColor(
            if (active) activeBg else color(R.color.on_surface_variant)
        )
    }

    private fun onRecordTapped() {
        if (CallRecorder.isRecording) {
            CallSession.toggleRecording(this)
            refresh()
            return
        }
        if (!CallRecorder.hasPermission(this)) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_RECORD_AUDIO)
            return
        }
        CallSession.toggleRecording(this)
        refresh()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_RECORD_AUDIO) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                val call = CallSession.currentCall
                if (call?.state == Call.STATE_ACTIVE || call?.state == Call.STATE_HOLDING) {
                    CallSession.toggleRecording(this)
                }
            }
            refresh()
        }
    }

    private fun applyKeepScreenOn() {
        if (CallSession.prefs(this).disableProximityScreenOff) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun updateDuration() {
        val call = CallSession.currentCall ?: return
        updateDuration(call)
    }

    private fun updateDuration(call: Call) {
        if (!::durationText.isInitialized) return
        if (::recordingPill.isInitialized) {
            if (CallRecorder.isRecording) {
                val level = if (!CallRecorder.isPaused) CallRecorder.sampleLiveLevel() else 0f
                val elapsedRec = CallRecorder.elapsedMillis()
                val recTime = CallDuration.format(elapsedRec)
                val fmt = CallRecorder.activeFormatLabel?.let { " [$it]" } ?: ""
                val src = CallRecorder.activeSourceLabel?.let { " • $it" } ?: ""
                if (CallRecorder.isPaused) {
                    recordingDot.background = UiKit.oval(this, color(R.color.warning_amber))
                    UiMotion.stopPulse(recordingDot)
                    recordingStatusText.text = "متوقف مؤقتًا  $recTime$src$fmt"
                    recordingStatusText.setTextColor(color(R.color.warning_amber))
                    recordingPill.background = UiKit.rounded(
                        this, color(R.color.warning_container), 20f, color(R.color.warning_amber), 1f
                    )
                    recordingMeterFill.background = UiKit.rounded(this, color(R.color.warning_amber), 6f)
                } else {
                    recordingDot.background = UiKit.oval(this, color(R.color.call_red))
                    UiMotion.startPulse(recordingDot, maxScale = 1.3f, minAlpha = 0.35f, maxAlpha = 1f)
                    recordingStatusText.text = "جاري التسجيل  $recTime$src$fmt"
                    recordingStatusText.setTextColor(color(R.color.call_red))
                    recordingPill.background = UiKit.rounded(
                        this, color(R.color.call_red_container), 20f, color(R.color.call_red), 1f
                    )
                    val meterColor = if (level > 0.08f) color(R.color.call_green) else color(R.color.call_red)
                    recordingMeterFill.background = UiKit.rounded(this, meterColor, 6f)
                }
                recordingDot.visibility = View.VISIBLE
                recordingPill.visibility = View.VISIBLE

                // Update live level bar width smoothly
                recordingMeterTrack.visibility = View.VISIBLE
                val trackWidth = recordingMeterTrack.width.takeIf { it > 0 } ?: dp(180)
                val fillWidth = (trackWidth * level.coerceIn(0f, 1f)).toInt()
                    .coerceAtLeast(if (!CallRecorder.isPaused && level > 0.01f) dp(6) else 0)
                val fillParams = recordingMeterFill.layoutParams
                if (fillParams.width != fillWidth) {
                    fillParams.width = fillWidth
                    recordingMeterFill.layoutParams = fillParams
                }

                // Silence alert if recording active > 3s with zero peak amplitude
                val isSilent = !CallRecorder.isPaused &&
                    elapsedRec > 3_000L &&
                    CallRecorder.peakAmplitude == 0
                if (isSilent) {
                    recordingSilenceText.text = if (CallRecorder.isDirectCallSource) {
                        "لا توجد إشارة صوت — جرّب «تعرّف صوتي + AGC» مع المكبر"
                    } else {
                        "لا توجد إشارة صوت — فعّل المكبر أو ارفع الصوت"
                    }
                    recordingSilenceText.visibility = View.VISIBLE
                } else {
                    recordingSilenceText.visibility = View.GONE
                }

                // Offer one-tap speaker assist when recording via mic/software source on earpiece or silent direct source
                val route = CallSession.audioState?.route
                val showAssist = !CallRecorder.isPaused &&
                    (!CallRecorder.isDirectCallSource || isSilent) &&
                    (route == null || route == CallAudioState.ROUTE_EARPIECE)
                speakerAssistChip.visibility = if (showAssist) View.VISIBLE else View.GONE
            } else if (!CallRecorder.lastError.isNullOrEmpty()) {
                UiMotion.stopPulse(recordingDot)
                recordingDot.visibility = View.GONE
                recordingStatusText.text = "${CallRecorder.lastError}  (اضغط للإغلاق)"
                recordingStatusText.setTextColor(color(R.color.on_surface_variant))
                recordingPill.background = UiKit.rounded(
                    this, color(R.color.surface_elevated), 20f, color(R.color.stroke_subtle), 1f
                )
                recordingPill.visibility = View.VISIBLE
                recordingMeterTrack.visibility = View.GONE
                recordingSilenceText.visibility = View.GONE
                speakerAssistChip.visibility = View.GONE
            } else {
                UiMotion.stopPulse(recordingDot)
                recordingPill.visibility = View.GONE
                recordingMeterTrack.visibility = View.GONE
                recordingSilenceText.visibility = View.GONE
                speakerAssistChip.visibility = View.GONE
            }
        }
        val connectTime = call.details?.connectTimeMillis ?: 0L
        if (connectTime <= 0L || call.state == Call.STATE_RINGING) {
            durationText.text = ""
            return
        }
        val elapsed = CallDuration.elapsedMillis(
            connectTime,
            System.currentTimeMillis(),
            SystemClock.elapsedRealtime()
        )
        durationText.text = CallDuration.format(elapsed)
    }

    private fun stateName(state: Int): String = when (state) {
        Call.STATE_NEW -> "جديدة"
        Call.STATE_RINGING -> "مكالمة واردة…"
        Call.STATE_DIALING -> "جارٍ الاتصال…"
        Call.STATE_ACTIVE -> "نشطة"
        Call.STATE_HOLDING -> "في الانتظار"
        Call.STATE_DISCONNECTING -> "جارٍ الإنهاء"
        Call.STATE_DISCONNECTED -> "انتهت"
        Call.STATE_CONNECTING -> "جارٍ التوصيل…"
        Call.STATE_SELECT_PHONE_ACCOUNT -> "اختيار الشريحة"
        else -> "حالة $state"
    }

    private fun dp(value: Int): Int = UiKit.dp(this, value)
    private fun color(resId: Int): Int = getColor(resId)

    private fun topMarginParams(marginDp: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(marginDp) }

    private companion object {
        const val REQUEST_RECORD_AUDIO = 4301
    }
}
