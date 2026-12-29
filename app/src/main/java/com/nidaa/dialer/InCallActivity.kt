package com.nidaa.dialer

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
    private lateinit var topBar: LinearLayout
    private lateinit var directionPill: LinearLayout
    private lateinit var directionIcon: ImageView
    private lateinit var directionText: TextView
    private lateinit var minimizeButton: LinearLayout
    private lateinit var recordingPill: LinearLayout
    private lateinit var recordingStatusText: TextView
    private lateinit var speakerHintBanner: LinearLayout
    private lateinit var speakerHintText: TextView
    private lateinit var avatarRippleOuter: View
    private lateinit var avatarRippleInner: View
    private lateinit var avatarHalo: View
    private lateinit var avatarBox: FrameLayout
    private lateinit var avatarImage: ImageView
    private lateinit var avatarInitial: TextView
    private lateinit var callerText: TextView
    private lateinit var numberText: TextView
    private lateinit var statePill: LinearLayout
    private lateinit var stateDot: View
    private lateinit var stateText: TextView
    private lateinit var simBadge: TextView
    private lateinit var durationText: TextView
    private lateinit var secondCallPill: LinearLayout
    private lateinit var secondCallText: TextView
    private lateinit var mergeButton: LinearLayout
    private lateinit var quickReplyButton: LinearLayout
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
    private var lastStatePillKey: Int? = null
    private var lastBgMode: Int? = null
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
        runOnUiThread { refresh() }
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
        UiKit.syncTheme(this)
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
        timerHandler.post(timerRunnable)
    }

    override fun onResume() {
        super.onResume()
        CallSession.listener = sessionListener
        refresh()
        timerHandler.removeCallbacks(timerRunnable)
        timerHandler.post(timerRunnable)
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
        if (::avatarRippleOuter.isInitialized) UiMotion.stopPulse(avatarRippleOuter, 0f)
        if (::avatarRippleInner.isInitialized) UiMotion.stopPulse(avatarRippleInner, 0f)
        if (::avatarHalo.isInitialized) UiMotion.stopPulse(avatarHalo)
        if (::avatarBox.isInitialized) UiMotion.stopPulse(avatarBox)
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
            setPadding(dp(16), 0, dp(16), 0)
            background = ambientBackground(ringing = false, dialing = false)
        }
        UiKit.applySystemBarPadding(
            rootView,
            applyTop = true,
            applyBottom = true,
            extraTopDp = 8,
            extraBottomDp = 12
        )

        // Scrollable middle stage so the bottom End/Answer dock can NEVER be clipped
        // on compact screens (e.g. 720x1520) or enlarged font scales.
        val middleScroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val contentColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(2), 0, dp(4))
        }
        middleScroll.addView(
            contentColumn,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        rootView.addView(
            middleScroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        // Top bar: call direction pill + minimize shortcut (keeps call running in notification shade)
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(4))
        }
        directionPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = UiKit.rounded(
                this@InCallActivity,
                color(R.color.surface_elevated),
                99f,
                color(R.color.stroke_subtle),
                1f
            )
        }
        directionIcon = ImageView(this)
        directionPill.addView(
            directionIcon,
            LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(6) }
        )
        directionText = TextView(this).apply {
            text = "مكالمة"
            textSize = 12.5f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            setTextColor(color(R.color.on_surface))
        }
        directionPill.addView(directionText)
        topBar.addView(
            directionPill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        topBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        minimizeButton = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            setPadding(dp(12), 0, dp(12), 0)
            background = UiKit.rippleRect(
                this@InCallActivity,
                color(R.color.surface_elevated),
                99f,
                color(R.color.neutral_ripple),
                color(R.color.stroke_subtle),
                1f
            )
            isClickable = true
            isFocusable = true
            contentDescription = "تصغير شاشة المكالمة ومتابعتها من شريط الإشعارات"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                CallSession.refreshNotifications()
                moveTaskToBack(true)
            }
            addView(
                ImageView(this@InCallActivity).apply {
                    setImageDrawable(
                        UiKit.tintedIcon(
                            this@InCallActivity,
                            R.drawable.ic_chevron_down,
                            color(R.color.on_surface_variant),
                            18
                        )
                    )
                },
                LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(4) }
            )
            addView(TextView(this@InCallActivity).apply {
                text = "تصغير"
                textSize = 12f
                typeface = UiKit.arabic(this@InCallActivity, bold = true)
                setTextColor(color(R.color.on_surface_variant))
            })
        }
        topBar.addView(
            minimizeButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(48)
            )
        )
        contentColumn.addView(
            topBar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        )

        // Live recording pill (single-line, clean, top)
        recordingPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            background = UiKit.rounded(
                this@InCallActivity,
                color(R.color.call_red_container),
                18f,
                color(R.color.call_red),
                1f
            )
            setPadding(dp(14), dp(6), dp(14), dp(6))
            visibility = View.GONE
        }
        recordingStatusText = TextView(this).apply {
            textSize = 12.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            setTextColor(color(R.color.call_red))
        }
        recordingPill.addView(recordingStatusText)
        contentColumn.addView(
            recordingPill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(6)
            }
        )

        // Honest Android 10 acoustic-recording hint with one-tap speakerphone toggle
        speakerHintBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.rounded(
                this@InCallActivity,
                color(R.color.warning_container),
                16f,
                color(R.color.warning_amber),
                1f
            )
            setPadding(dp(12), dp(4), dp(6), dp(4))
            visibility = View.GONE
        }
        speakerHintText = TextView(this).apply {
            text = "ميكروفون فقط — فعّل المكبر لسماع الطرف الآخر"
            textSize = 11.5f
            maxLines = 2
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            setTextColor(color(R.color.warning_amber))
        }
        speakerHintBanner.addView(
            speakerHintText,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        )
        val enableSpeakerBtn = TextView(this).apply {
            text = "تشغيل المكبر"
            textSize = 12f
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(12), 0, dp(12), 0)
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            setTextColor(color(R.color.on_call_action))
            background = UiKit.rippleRect(
                this@InCallActivity,
                color(R.color.warning_amber),
                14f,
                0x33FFFFFF
            )
            isClickable = true
            isFocusable = true
            contentDescription = "تشغيل مكبر الصوت لتحسين تسجيل الطرف الآخر"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                CallSession.setAudioRoute(CallAudioState.ROUTE_SPEAKER)
            }
        }
        speakerHintBanner.addView(
            enableSpeakerBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(48)
            )
        )
        contentColumn.addView(
            speakerHintBanner,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        )

        contentColumn.addView(View(this), LinearLayout.LayoutParams(1, 0, 0.35f))

        // Pulsing dual ripple rings + halo + circular avatar (balanced for 720x1520 screens)
        val avatarStage = FrameLayout(this)
        val stageSize = dp(148)
        val rippleSize = dp(142)
        val haloSize = dp(116)
        val avSize = dp(94)
        avatarRippleOuter = View(this).apply {
            background = UiKit.oval(this@InCallActivity, color(R.color.accent_container))
            alpha = 0f
        }
        avatarStage.addView(avatarRippleOuter, FrameLayout.LayoutParams(rippleSize, rippleSize, Gravity.CENTER))

        avatarRippleInner = View(this).apply {
            background = UiKit.oval(this@InCallActivity, color(R.color.accent_container))
            alpha = 0f
        }
        avatarStage.addView(avatarRippleInner, FrameLayout.LayoutParams(rippleSize, rippleSize, Gravity.CENTER))

        avatarHalo = View(this).apply {
            background = UiKit.oval(this@InCallActivity, color(R.color.accent_container))
            alpha = 0.52f
        }
        avatarStage.addView(avatarHalo, FrameLayout.LayoutParams(haloSize, haloSize, Gravity.CENTER))

        avatarBox = FrameLayout(this).apply {
            elevation = dp(4).toFloat()
        }
        avatarInitial = TextView(this).apply {
            textSize = 38f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.on_call_action))
            background = UiKit.avatarGradient(this@InCallActivity, "متصل")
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
        contentColumn.addView(avatarStage, LinearLayout.LayoutParams(stageSize, stageSize))

        callerText = TextView(this).apply {
            textSize = 26f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(color(R.color.on_surface))
        }
        contentColumn.addView(callerText, topMarginParams(6))

        numberText = TextView(this).apply {
            textSize = 15f
            typeface = UiKit.numeric(this@InCallActivity, bold = false)
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_LTR
            setTextColor(color(R.color.on_surface_variant))
        }
        contentColumn.addView(numberText, topMarginParams(2))

        // Rounded status pill with live state dot
        statePill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(5), dp(14), dp(5))
            background = UiKit.rounded(
                this@InCallActivity,
                color(R.color.accent_container),
                99f
            )
        }
        stateDot = View(this).apply {
            background = UiKit.oval(this@InCallActivity, color(R.color.accent))
        }
        statePill.addView(
            stateDot,
            LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(7) }
        )
        stateText = TextView(this).apply {
            textSize = 13.5f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.accent))
        }
        statePill.addView(stateText)
        contentColumn.addView(
            statePill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )

        simBadge = TextView(this).apply {
            textSize = 11.5f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            setTextColor(color(R.color.on_surface_variant))
            background = UiKit.rounded(
                this@InCallActivity,
                color(R.color.surface_elevated),
                12f,
                color(R.color.stroke_subtle),
                1f
            )
            setPadding(dp(12), dp(3), dp(12), dp(3))
            visibility = View.GONE
        }
        contentColumn.addView(
            simBadge,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )

        durationText = TextView(this).apply {
            textSize = 24f
            typeface = UiKit.numeric(this@InCallActivity, bold = true)
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_LTR
            setTextColor(color(R.color.on_surface))
            contentDescription = "مدة المكالمة"
        }
        contentColumn.addView(durationText, topMarginParams(6))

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
        contentColumn.addView(
            secondCallPill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )

        // Conference merge button (shown only when active + held & mergeable)
        mergeButton = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            background = UiKit.rippleRect(
                this@InCallActivity,
                color(R.color.call_green_container),
                24f,
                color(R.color.call_green)
            )
            setPadding(dp(18), dp(8), dp(18), dp(8))
            visibility = View.GONE
            contentDescription = "دمج المكالمتين في مؤتمر"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                CallSession.mergeCalls()
                refresh()
            }
            addView(
                ImageView(this@InCallActivity).apply {
                    setImageDrawable(
                        UiKit.tintedIcon(this@InCallActivity, R.drawable.ic_merge, color(R.color.call_green), 20)
                    )
                },
                LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(6) }
            )
            addView(TextView(this@InCallActivity).apply {
                text = "دمج المكالمتين"
                textSize = 13.5f
                typeface = UiKit.arabic(this@InCallActivity, bold = true)
                setTextColor(color(R.color.call_green))
            })
        }
        contentColumn.addView(
            mergeButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(48)
            ).apply { topMargin = dp(6) }
        )

        contentColumn.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        // DTMF keypad
        dtmfPanel = buildDtmfPanel().apply { visibility = View.GONE }
        contentColumn.addView(
            dtmfPanel,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        )

        // Keep-screen-on chip (48dp touch height)
        keepScreenChip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(16), dp(6), dp(16), dp(6))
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
            textSize = 12.5f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
        }
        keepScreenChip.addView(keepScreenLabel)
        contentColumn.addView(
            keepScreenChip,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(48)
            ).apply { bottomMargin = dp(10) }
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
                row.addView(
                    tile.root,
                    LinearLayout.LayoutParams(dp(84), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(6)
                        marginEnd = dp(6)
                    }
                )
            }
            controlsGrid.addView(
                row,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            )
        }
        addTileRow(listOf(muteTile, keypadTile, speakerTile))
        addTileRow(listOf(recordTile, holdTile, bluetoothTile))
        contentColumn.addView(
            controlsGrid,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        )

        // Pinned floating bottom action dock — ALWAYS visible above system navigation bar
        val bottomDock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_HORIZONTAL
            background = UiKit.rounded(
                this@InCallActivity,
                color(R.color.incall_dock_bg),
                26f,
                color(R.color.incall_dock_stroke),
                1f
            )
            elevation = dp(4).toFloat()
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        // Quick-reply reject-with-message chip during ringing
        quickReplyButton = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            background = UiKit.rippleRect(
                this@InCallActivity,
                color(R.color.incall_tile),
                24f,
                color(R.color.accent_ripple),
                color(R.color.stroke_subtle),
                1f
            )
            setPadding(dp(18), dp(8), dp(18), dp(8))
            visibility = View.GONE
            contentDescription = "رفض مع رسالة سريعة"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                showQuickReplyDialog()
            }
            addView(
                ImageView(this@InCallActivity).apply {
                    setImageDrawable(
                        UiKit.tintedIcon(this@InCallActivity, R.drawable.ic_message, color(R.color.accent), 18)
                    )
                },
                LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) }
            )
            addView(TextView(this@InCallActivity).apply {
                text = "رفض مع رسالة"
                textSize = 13.5f
                typeface = UiKit.arabic(this@InCallActivity, bold = true)
                setTextColor(color(R.color.on_surface))
            })
        }
        bottomDock.addView(
            quickReplyButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(48)
            ).apply { bottomMargin = dp(8) }
        )

        // Upgraded swipe-to-answer pill
        swipeView = SwipeToAnswerView(this).apply {
            rightToAnswer = CallSession.prefs(this@InCallActivity).swipeRightToAnswer
            onAnswer = { CallSession.answer() }
            onReject = { CallSession.rejectOrEnd() }
        }
        bottomDock.addView(
            swipeView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(68)
            ).apply { bottomMargin = dp(10) }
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
            LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginEnd = dp(8) }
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
                endButton.isEnabled = false
                endButtonLabel.text = "جارٍ الإنهاء…"
                CallSession.rejectOrEnd()
                if (!CallSession.hasActiveCalls && !isFinishing) {
                    finish()
                } else {
                    endButton.isEnabled = true
                    endButtonLabel.text = "إنهاء"
                }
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
            LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginStart = dp(8) }
        )
        bottomDock.addView(
            actionRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        rootView.addView(
            bottomDock,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )
        return rootView
    }

    private fun buildControlTile(label: String, iconRes: Int, onClick: () -> Unit): ControlTile {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        val circle = ImageButton(this).apply {
            val size = dp(56)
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
            textSize = 12f
            typeface = UiKit.arabic(this@InCallActivity, bold = false)
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setTextColor(color(R.color.on_surface_variant))
        }
        root.addView(circle, LinearLayout.LayoutParams(dp(56), dp(56)))
        root.addView(
            labelView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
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
                    LinearLayout.LayoutParams(0, dp(46), 1f).apply {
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

    private fun ambientBackground(ringing: Boolean, dialing: Boolean): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(
            color(
                when {
                    ringing -> R.color.incall_bg_ringing
                    dialing -> R.color.incall_bg_dialing
                    else -> R.color.incall_bg_top
                }
            ),
            color(R.color.incall_bg_bottom)
        )
    )

    // ------------------------------------------------------------------
    // State rendering (async lookup + lock-screen privacy strictly preserved)
    // ------------------------------------------------------------------

    private fun refresh() {
        if (!::callerText.isInitialized) return
        val call = CallSession.currentCall
        if (call == null ||
            call.state == Call.STATE_DISCONNECTED ||
            call.state == Call.STATE_DISCONNECTING
        ) {
            if (!isFinishing) finish()
            return
        }
        endButton.isEnabled = true
        endButtonLabel.text = "إنهاء"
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
            keyguardLocked -> "متصل"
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

        // Avatar & cached photo
        val photo = if (keyguardLocked) null else identity.photoUri
        if (photo != lastPhotoUri) {
            lastPhotoUri = photo
            UiKit.loadPhoto(this, photo, avatarImage, avatarInitial)
        }
        if (keyguardLocked) {
            avatarImage.visibility = View.GONE
            avatarInitial.visibility = View.VISIBLE
            avatarInitial.background = UiKit.avatarGradient(this, "متصل")
            avatarInitial.text = "؟"
        } else {
            val seed = displayName ?: number ?: "متصل"
            avatarInitial.background = UiKit.avatarGradient(this, seed)
            avatarInitial.text = UiKit.avatarInitial(displayName)
        }

        // State + SIM badge
        val simLabel = if (keyguardLocked) null else TelecomHelper.accountLabel(this, details?.accountHandle)
        refreshStateText(call)
        if (!simLabel.isNullOrBlank()) {
            simBadge.text = simLabel
            simBadge.visibility = View.VISIBLE
        } else {
            simBadge.visibility = View.GONE
        }

        // Waiting / second call pill & conference merge
        val others = CallSession.allCalls().filter { it !== call }
        if (others.isEmpty()) {
            secondCallPill.visibility = View.GONE
            mergeButton.visibility = View.GONE
        } else {
            secondCallPill.visibility = View.VISIBLE
            secondCallText.text = if (keyguardLocked) {
                "مكالمة أخرى (${others.size}) • اضغط للتبديل"
            } else {
                val summary = others.joinToString("، ") { other ->
                    val otherNumber = other.details?.handle?.schemeSpecificPart ?: "رقم مخفي"
                    "$otherNumber (${stateName(other.state, (other.details?.connectTimeMillis ?: 0L) > 0L)})"
                }
                "$summary • اضغط للتبديل"
            }
            mergeButton.visibility = if (CallSession.canMergeCalls()) View.VISIBLE else View.GONE
        }

        val ringing = call.state == Call.STATE_RINGING
        val holding = call.state == Call.STATE_HOLDING
        val dialing = call.state == Call.STATE_DIALING || call.state == Call.STATE_CONNECTING
        val bgMode = when {
            ringing -> 1
            dialing -> 2
            else -> 0
        }
        if (lastBgMode != bgMode) {
            lastBgMode = bgMode
            rootView.background = ambientBackground(ringing = ringing, dialing = dialing)
        }
        swipeView.rightToAnswer = CallSession.prefs(this).swipeRightToAnswer
        quickReplyButton.visibility = if (ringing) View.VISIBLE else View.GONE
        answerButton.visibility = if (ringing) View.VISIBLE else View.GONE
        swipeView.visibility = if (ringing) View.VISIBLE else View.GONE
        endButtonLabel.text = if (ringing) "رفض" else "إنهاء"
        endButton.contentDescription = if (ringing) "رفض المكالمة" else "إنهاء المكالمة"
        val endParams = endButton.layoutParams as LinearLayout.LayoutParams
        endParams.marginStart = if (ringing) dp(8) else 0
        endButton.layoutParams = endParams

        // Update top direction pill
        val dirIconRes = when {
            ringing || call.details?.callDirection == Call.Details.DIRECTION_INCOMING ->
                R.drawable.ic_call_incoming
            call.details?.callDirection == Call.Details.DIRECTION_OUTGOING ->
                R.drawable.ic_call_outgoing
            else -> R.drawable.ic_phone
        }
        val dirTint = color(
            when {
                ringing -> R.color.call_green_dark
                holding -> R.color.warning_amber
                dialing -> R.color.accent
                else -> R.color.call_green_dark
            }
        )
        directionIcon.setImageDrawable(UiKit.tintedIcon(this, dirIconRes, dirTint, 16))
        directionText.setTextColor(dirTint)
        directionText.text = when {
            ringing -> "مكالمة واردة"
            holding -> "مكالمة معلّقة"
            dialing -> "مكالمة صادرة"
            call.details?.callDirection == Call.Details.DIRECTION_INCOMING -> "مكالمة واردة"
            call.details?.callDirection == Call.Details.DIRECTION_OUTGOING -> "مكالمة صادرة"
            else -> "مكالمة نشطة"
        }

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

        if (ringing || dialing) {
            val haloColor = color(if (ringing) R.color.call_green_container else R.color.accent_container)
            val rippleColor = color(if (ringing) R.color.call_green else R.color.accent)
            avatarHalo.background = UiKit.oval(this, haloColor)
            avatarRippleOuter.background = UiKit.oval(this, rippleColor)
            avatarRippleInner.background = UiKit.oval(this, rippleColor)
            UiMotion.startRippleRing(
                avatarRippleOuter,
                startScale = 0.72f,
                endScale = 1.24f,
                peakAlpha = if (ringing) 0.34f else 0.24f,
                durationMs = if (ringing) 1500L else 1900L,
                startDelayMs = 0L
            )
            UiMotion.startRippleRing(
                avatarRippleInner,
                startScale = 0.72f,
                endScale = 1.24f,
                peakAlpha = if (ringing) 0.30f else 0.20f,
                durationMs = if (ringing) 1500L else 1900L,
                startDelayMs = if (ringing) 750L else 950L
            )
            UiMotion.startPulse(avatarHalo)
            UiMotion.startPulse(avatarBox, maxScale = 1.05f, minAlpha = 0.96f, maxAlpha = 1f)
        } else {
            UiMotion.stopPulse(avatarRippleOuter, 0f)
            UiMotion.stopPulse(avatarRippleInner, 0f)
            UiMotion.stopPulse(avatarHalo, 0.38f)
            UiMotion.stopPulse(avatarBox, 1f)
        }

        val audio = CallSession.audioState
        styleTile(muteTile, audio?.isMuted == true, "كتم")
        styleTile(speakerTile, audio?.route == CallAudioState.ROUTE_SPEAKER, "مكبر")
        styleTile(keypadTile, dtmfVisible, "لوحة")

        val btSupported = audio?.supportedRouteMask?.and(CallAudioState.ROUTE_BLUETOOTH) != 0
        bluetoothTile.root.visibility = if (btSupported) View.VISIBLE else View.GONE
        styleTile(bluetoothTile, audio?.route == CallAudioState.ROUTE_BLUETOOTH, "بلوتوث")

        val canHold = runCatching { details?.can(Call.Details.CAPABILITY_HOLD) == true }.getOrDefault(false)
        holdTile.root.visibility = if (canHold) View.VISIBLE else View.GONE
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
        keepScreenLabel.text = if (keepScreenOn) "الشاشة مضاءة" else "حساس القرب مفعّل"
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

    private fun showQuickReplyDialog() {
        val options = QuickReplyHelper.defaultReplies.toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle("رفض مع رسالة سريعة")
            .setItems(options) { _, which ->
                CallSession.rejectWithMessage(CallSession.currentCall, options[which])
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun updateDuration(call: Call) {
        if (!::durationText.isInitialized) return
        if (::recordingPill.isInitialized) {
            val onSpeaker = CallSession.audioState?.route == CallAudioState.ROUTE_SPEAKER
            if (CallRecorder.isRecording) {
                val amp = CallRecorder.sampleAmplitude(this)
                val recTime = CallDuration.format(CallRecorder.elapsedMillis())
                when {
                    CallRecorder.mutedWarning -> {
                        recordingStatusText.text = "⚠ التسجيل مكتوم • $recTime"
                        recordingStatusText.setTextColor(color(R.color.warning_amber))
                        recordingPill.background = UiKit.rounded(
                            this,
                            color(R.color.warning_container),
                            18f,
                            color(R.color.warning_amber),
                            1f
                        )
                    }
                    CallRecorder.silenceWarning -> {
                        recordingStatusText.text = "⚠ لا يُلتقط صوت (صفر) • $recTime"
                        recordingStatusText.setTextColor(color(R.color.warning_amber))
                        recordingPill.background = UiKit.rounded(
                            this,
                            color(R.color.warning_container),
                            18f,
                            color(R.color.warning_amber),
                            1f
                        )
                    }
                    CallRecorder.downlinkSilentWarning -> {
                        recordingStatusText.text = "⚠ صوت الطرف الآخر صامت • $recTime"
                        recordingStatusText.setTextColor(color(R.color.warning_amber))
                        recordingPill.background = UiKit.rounded(
                            this,
                            color(R.color.warning_container),
                            18f,
                            color(R.color.warning_amber),
                            1f
                        )
                    }
                    else -> {
                        val levelDot = if (amp > 0) "●" else "○"
                        val src = CallRecorder.activeSourceLabel?.let { " • $it" } ?: ""
                        recordingStatusText.text = "$levelDot تسجيل  $recTime$src"
                        recordingStatusText.setTextColor(color(R.color.call_red))
                        recordingPill.background = UiKit.rounded(
                            this,
                            color(R.color.call_red_container),
                            18f,
                            color(R.color.call_red),
                            1f
                        )
                    }
                }
                recordingStatusText.maxLines = 1
                recordingPill.visibility = View.VISIBLE
                if (::speakerHintBanner.isInitialized) {
                    val showSpeakerHint = !onSpeaker &&
                        (CallRecorder.isMicOnlyFallback || CallRecorder.downlinkSilentWarning)
                    speakerHintBanner.visibility = if (showSpeakerHint) View.VISIBLE else View.GONE
                    if (showSpeakerHint) {
                        speakerHintText.text = if (CallRecorder.downlinkSilentWarning) {
                            "خط المكالمة صامت — فعّل المكبر لالتقاط الطرف الآخر"
                        } else {
                            "ميكروفون فقط — فعّل المكبر لسماع الطرف الآخر"
                        }
                    }
                }
            } else if (!CallRecorder.lastError.isNullOrEmpty()) {
                val warn = CallRecorder.silenceWarning || CallRecorder.downlinkSilentWarning ||
                    CallRecorder.mutedWarning
                recordingStatusText.maxLines = 2
                recordingStatusText.text = CallRecorder.lastError
                recordingStatusText.setTextColor(
                    color(if (warn) R.color.warning_amber else R.color.on_surface_variant)
                )
                recordingPill.background = UiKit.rounded(
                    this,
                    color(if (warn) R.color.warning_container else R.color.surface_variant),
                    18f,
                    color(if (warn) R.color.warning_amber else R.color.stroke_subtle),
                    1f
                )
                recordingPill.visibility = View.VISIBLE
                if (::speakerHintBanner.isInitialized) speakerHintBanner.visibility = View.GONE
            } else {
                recordingPill.visibility = View.GONE
                if (::speakerHintBanner.isInitialized) speakerHintBanner.visibility = View.GONE
            }
        }
        refreshStateText(call)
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

    private fun stateName(state: Int, hasConnectTime: Boolean = false): String =
        CallStatusLabel.label(state, hasConnectTime)

    private fun stateTextOf(call: Call): String {
        val hasConnectTime = (call.details?.connectTimeMillis ?: 0L) > 0L
        return if (call.state == Call.STATE_RINGING) {
            "يرن الآن…"
        } else {
            CallStatusLabel.label(call.state, hasConnectTime)
        }
    }

    private fun refreshStateText(call: Call) {
        if (!::stateText.isInitialized) return
        val newStateText = stateTextOf(call)
        val hasConnectTime = (call.details?.connectTimeMillis ?: 0L) > 0L
        val pillKey: Int
        val pillBgRes: Int
        val pillFgRes: Int
        when {
            call.state == Call.STATE_RINGING ||
                call.state == Call.STATE_ACTIVE ||
                hasConnectTime -> {
                pillKey = 1
                pillBgRes = R.color.call_green_container
                pillFgRes = R.color.call_green_dark
            }
            call.state == Call.STATE_HOLDING -> {
                pillKey = 2
                pillBgRes = R.color.warning_container
                pillFgRes = R.color.warning_amber
            }
            else -> {
                pillKey = 3
                pillBgRes = R.color.accent_container
                pillFgRes = R.color.accent
            }
        }
        if (lastStatePillKey != pillKey) {
            lastStatePillKey = pillKey
            if (::statePill.isInitialized) {
                statePill.background = UiKit.rounded(this, color(pillBgRes), 99f)
            }
            if (::stateDot.isInitialized) {
                stateDot.background = UiKit.oval(this, color(pillFgRes))
            }
            stateText.setTextColor(color(pillFgRes))
        }
        if (newStateText != lastStateText) {
            val first = lastStateText == null
            lastStateText = newStateText
            if (first) stateText.text = newStateText
            else UiMotion.fadeSwap(stateText) { stateText.text = newStateText }
        }
    }

    private fun dp(value: Int): Int = UiKit.dp(this, value)
    private fun color(resId: Int): Int = UiKit.themedColor(this, resId)

    private fun topMarginParams(marginDp: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(marginDp) }

    private companion object {
        const val REQUEST_RECORD_AUDIO = 4301
    }
}
