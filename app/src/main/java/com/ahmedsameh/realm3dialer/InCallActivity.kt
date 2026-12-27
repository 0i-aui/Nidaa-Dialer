package com.ahmedsameh.realm3dialer

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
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
 * Full-bleed incoming & outgoing call screen tailored for Realme 3 (Android 10):
 * - Distinct atmospheric gradients for incoming (emerald), outgoing dialing (sapphire),
 *   and active calls (deep sky/slate).
 * - Double concentric animated ripple halos around a framed 118dp avatar.
 * - Incoming: utility chips (quick-reply SMS + silence ringer), upgraded SwipeToAnswerView
 *   with animated chevrons, and subtle accessible 1-tap reject/answer pills.
 * - Outgoing & Active: grounded frosted control dock containing the broken-proximity-sensor
 *   keep-screen-on toggle, 2x3 circular tiles, inline DTMF keypad with live dialed digits,
 *   unified recording status card with RMS meter, and a centered circular crimson hang-up button.
 * - Lock-screen privacy strictly preserved: no contact lookup, name, number, photo, or SIM label
 *   is shown while keyguard is locked.
 */
class InCallActivity : Activity() {

    private lateinit var rootView: LinearLayout

    // Top status header
    private lateinit var statusHeaderPill: LinearLayout
    private lateinit var statusHeaderIcon: ImageView
    private lateinit var statusHeaderText: TextView
    private lateinit var simBadge: LinearLayout
    private lateinit var simBadgeText: TextView

    // Hero identity stage
    private lateinit var avatarHaloOuter: View
    private lateinit var avatarHaloInner: View
    private lateinit var avatarRingFrame: FrameLayout
    private lateinit var avatarImage: ImageView
    private lateinit var avatarInitial: TextView
    private lateinit var callerText: TextView
    private lateinit var numberText: TextView
    private lateinit var callStatusRow: LinearLayout
    private lateinit var statusDot: View
    private lateinit var durationText: TextView
    private lateinit var secondCallPill: LinearLayout
    private lateinit var secondCallText: TextView

    // Unified recording banner (anchored above controls to prevent hero jumps)
    private lateinit var recordingCard: LinearLayout
    private lateinit var recordingHeaderRow: LinearLayout
    private lateinit var recordingDot: View
    private lateinit var recordingStatusText: TextView
    private lateinit var recordingMeterTrack: FrameLayout
    private lateinit var recordingMeterFill: View
    private lateinit var recordingSilenceText: TextView
    private lateinit var speakerAssistChip: LinearLayout

    // Incoming call controls
    private lateinit var incomingSection: LinearLayout
    private lateinit var quickReplyChip: LinearLayout
    private lateinit var silenceRingerChip: LinearLayout
    private lateinit var silenceRingerIcon: ImageView
    private lateinit var silenceRingerText: TextView
    private lateinit var swipeView: SwipeToAnswerView
    private lateinit var answerButton: LinearLayout
    private lateinit var rejectButton: LinearLayout

    // Outgoing & active call controls
    private lateinit var inCallSection: LinearLayout
    private lateinit var inCallDock: LinearLayout
    private lateinit var keepScreenChip: LinearLayout
    private lateinit var keepScreenIcon: ImageView
    private lateinit var keepScreenLabel: TextView
    private lateinit var controlsGrid: LinearLayout
    private lateinit var dtmfPanel: LinearLayout
    private lateinit var dtmfDigitsText: TextView
    private lateinit var endButtonCircle: ImageButton
    private lateinit var endButtonLabel: TextView

    private lateinit var muteTile: ControlTile
    private lateinit var keypadTile: ControlTile
    private lateinit var speakerTile: ControlTile
    private lateinit var recordTile: ControlTile
    private lateinit var holdTile: ControlTile
    private lateinit var bluetoothTile: ControlTile

    private var dtmfVisible = false
    private var dtmfWasVisible = false
    private val dtmfHistory = StringBuilder()
    private var lastHeaderText: String? = null
    private var lastBgMode: BgMode? = null
    private var lastRingMode: BgMode? = null
    private var lastCallRef: Call? = null
    private var ringerSilenced = false
    private var lastInCallVisible = false
    private var lastIncomingVisible = false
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
                    CallSession.ensureNotification(this@InCallActivity)
                }
            }
            refresh()
        }
    }

    private enum class BgMode { RINGING, DIALING, ACTIVE }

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
        stopAvatarRipples()
        if (::statusDot.isInitialized) UiMotion.stopPulse(statusDot)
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
        // Keep the call running in the notification shade and return to the
        // previous app or Home screen instead of destroying the call screen.
        minimizeToNotification()
    }

    private fun minimizeToNotification() {
        CallSession.ensureNotification(this)
        if (!moveTaskToBack(true)) {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    // ------------------------------------------------------------------
    // UI construction
    // ------------------------------------------------------------------

    private fun buildUi(): View {
        rootView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(18), dp(12), dp(18), dp(14))
            background = ambientBackground(BgMode.ACTIVE)
        }
        UiKit.applySystemBarPadding(
            rootView,
            applyTop = true,
            applyBottom = true,
            extraTopDp = 8,
            extraBottomDp = 12
        )

        rootView.addView(
            buildTopHeaderBar(),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        )

        rootView.addView(View(this), LinearLayout.LayoutParams(1, 0, 0.55f))

        rootView.addView(
            buildHeroIdentityStage(),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        rootView.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        recordingCard = buildRecordingCard()
        rootView.addView(
            recordingCard,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        )

        incomingSection = buildIncomingSection()
        rootView.addView(
            incomingSection,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        inCallSection = buildInCallSection()
        rootView.addView(
            inCallSection,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        return rootView
    }

    private fun buildTopHeaderBar(): View {
        val row = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        val minimizeBtn = ImageButton(this).apply {
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(
                UiKit.tintedIcon(this@InCallActivity, R.drawable.ic_chevron_down, color(R.color.on_surface), 22)
            )
            background = UiKit.rippleOval(
                this@InCallActivity,
                color(R.color.incall_dock_bg),
                color(R.color.accent_ripple),
                color(R.color.incall_dock_stroke),
                1f
            )
            elevation = dp(1).toFloat()
            contentDescription = "تصغير المكالمة إلى لوحة الإشعارات"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                minimizeToNotification()
            }
        }
        row.addView(
            minimizeBtn,
            FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START or Gravity.CENTER_VERTICAL)
        )

        val centerGroup = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
        }

        statusHeaderPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            background = UiKit.rounded(
                this@InCallActivity,
                color(R.color.incall_dock_bg),
                20f,
                color(R.color.incall_dock_stroke),
                1f
            )
            setPadding(dp(12), dp(6), dp(12), dp(6))
            elevation = dp(1).toFloat()
        }
        statusHeaderIcon = ImageView(this)
        statusHeaderPill.addView(
            statusHeaderIcon,
            LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(6) }
        )
        statusHeaderText = TextView(this).apply {
            textSize = 12.5f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            setTextColor(color(R.color.on_surface))
        }
        statusHeaderPill.addView(statusHeaderText)
        centerGroup.addView(statusHeaderPill)

        simBadge = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            background = UiKit.rounded(
                this@InCallActivity,
                color(R.color.accent_container),
                20f,
                color(R.color.incall_dock_stroke),
                1f
            )
            setPadding(dp(10), dp(6), dp(10), dp(6))
            visibility = View.GONE
            addView(
                ImageView(this@InCallActivity).apply {
                    setImageDrawable(
                        UiKit.tintedIcon(this@InCallActivity, R.drawable.ic_sim, color(R.color.accent), 14)
                    )
                },
                LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(5) }
            )
        }
        simBadgeText = TextView(this).apply {
            textSize = 12f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            setTextColor(color(R.color.accent))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        simBadge.addView(simBadgeText)
        centerGroup.addView(
            simBadge,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
        )

        row.addView(
            centerGroup,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        return row
    }

    private fun buildHeroIdentityStage(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        // Double concentric animated ripple halos + framed avatar
        val stageSize = dp(180)
        val outerSize = dp(170)
        val innerSize = dp(148)
        val ringSize = dp(126)
        val avSize = dp(116)

        val avatarStage = FrameLayout(this)
        avatarHaloOuter = View(this).apply {
            background = UiKit.oval(this@InCallActivity, color(R.color.accent_container))
            alpha = 0f
        }
        avatarStage.addView(avatarHaloOuter, FrameLayout.LayoutParams(outerSize, outerSize, Gravity.CENTER))

        avatarHaloInner = View(this).apply {
            background = UiKit.oval(this@InCallActivity, color(R.color.accent_container))
            alpha = 0f
        }
        avatarStage.addView(avatarHaloInner, FrameLayout.LayoutParams(innerSize, innerSize, Gravity.CENTER))

        avatarRingFrame = FrameLayout(this).apply {
            background = UiKit.oval(
                this@InCallActivity,
                color(R.color.incall_dock_bg),
                color(R.color.incall_dock_stroke),
                1.5f
            )
            elevation = dp(6).toFloat()
        }
        val avatarBox = FrameLayout(this)
        avatarInitial = TextView(this).apply {
            textSize = 46f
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
        avatarRingFrame.addView(avatarBox, FrameLayout.LayoutParams(avSize, avSize, Gravity.CENTER))
        avatarStage.addView(avatarRingFrame, FrameLayout.LayoutParams(ringSize, ringSize, Gravity.CENTER))
        col.addView(avatarStage, LinearLayout.LayoutParams(stageSize, stageSize))

        callerText = TextView(this).apply {
            textSize = 30f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(color(R.color.on_surface))
        }
        col.addView(callerText, topMarginParams(14))

        numberText = TextView(this).apply {
            textSize = 15.5f
            typeface = UiKit.numeric(this@InCallActivity, bold = false)
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_LTR
            setTextColor(color(R.color.on_surface_variant))
        }
        col.addView(numberText, topMarginParams(3))

        callStatusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            background = UiKit.rounded(
                this@InCallActivity,
                color(R.color.incall_dock_bg),
                18f,
                color(R.color.incall_dock_stroke),
                1f
            )
            setPadding(dp(14), dp(5), dp(14), dp(5))
        }
        statusDot = View(this).apply {
            background = UiKit.oval(this@InCallActivity, color(R.color.accent))
        }
        callStatusRow.addView(
            statusDot,
            LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) }
        )
        durationText = TextView(this).apply {
            textSize = 16.5f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.on_surface))
            contentDescription = "حالة أو مدة المكالمة"
        }
        callStatusRow.addView(durationText)
        col.addView(
            callStatusRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )

        // Waiting / second call swap pill
        secondCallPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            background = UiKit.rippleRect(
                this@InCallActivity,
                color(R.color.accent_container),
                24f,
                color(R.color.accent_ripple),
                color(R.color.accent),
                1f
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
            textSize = 13f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            setTextColor(color(R.color.accent))
        }
        secondCallPill.addView(secondCallText)
        col.addView(
            secondCallPill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )

        return col
    }

    private fun buildRecordingCard(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_HORIZONTAL
            background = UiKit.rounded(
                this@InCallActivity,
                color(R.color.call_red_container),
                18f,
                color(R.color.call_red),
                1f
            )
            setPadding(dp(14), dp(9), dp(14), dp(9))
            visibility = View.GONE
            setOnClickListener {
                if (!CallRecorder.isRecording && !CallRecorder.lastError.isNullOrEmpty()) {
                    CallRecorder.clearError()
                    refresh()
                }
            }
        }

        recordingHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
        }
        recordingDot = View(this).apply {
            background = UiKit.oval(this@InCallActivity, color(R.color.call_red))
        }
        recordingHeaderRow.addView(
            recordingDot,
            LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(8) }
        )
        recordingStatusText = TextView(this).apply {
            textSize = 12.5f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            setTextColor(color(R.color.call_red))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        recordingHeaderRow.addView(recordingStatusText)
        card.addView(recordingHeaderRow)

        recordingMeterTrack = FrameLayout(this).apply {
            background = UiKit.rounded(this@InCallActivity, color(R.color.surface_variant), 6f)
            visibility = View.GONE
            contentDescription = "مؤشر مستوى صوت التسجيل"
        }
        recordingMeterFill = View(this).apply {
            background = UiKit.rounded(this@InCallActivity, color(R.color.call_green), 6f)
        }
        recordingMeterTrack.addView(
            recordingMeterFill,
            FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START)
        )
        card.addView(
            recordingMeterTrack,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(6)
            ).apply { topMargin = dp(7) }
        )

        recordingSilenceText = TextView(this).apply {
            textSize = 11.5f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.warning_amber))
            visibility = View.GONE
        }
        card.addView(
            recordingSilenceText,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(5) }
        )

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
            addView(
                ImageView(this@InCallActivity).apply {
                    setImageDrawable(
                        UiKit.tintedIcon(this@InCallActivity, R.drawable.ic_speaker, color(R.color.warning_amber), 18)
                    )
                },
                LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) }
            )
            addView(TextView(this@InCallActivity).apply {
                text = "فعّل المكبر لسماع صوت الطرف الآخر بالتسجيل"
                textSize = 12f
                typeface = UiKit.arabic(this@InCallActivity, bold = true)
                setTextColor(color(R.color.warning_amber))
            })
        }
        card.addView(
            speakerAssistChip,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )

        return card
    }

    private fun buildIncomingSection(): LinearLayout {
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }

        // Utility chips row: Quick Reply SMS + Silence Ringer
        val utilRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
        }

        quickReplyChip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            background = UiKit.rippleRect(
                this@InCallActivity,
                color(R.color.incall_dock_bg),
                24f,
                color(R.color.accent_ripple),
                color(R.color.incall_dock_stroke),
                1f
            )
            setPadding(dp(16), dp(8), dp(16), dp(8))
            contentDescription = "رفض والرد برسالة سريعة"
            elevation = dp(1).toFloat()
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
                LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(7) }
            )
            addView(TextView(this@InCallActivity).apply {
                text = "رد برسالة"
                textSize = 13.5f
                typeface = UiKit.arabic(this@InCallActivity, bold = true)
                setTextColor(color(R.color.on_surface))
            })
        }
        utilRow.addView(
            quickReplyChip,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(48)
            ).apply { marginEnd = dp(10) }
        )

        silenceRingerChip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            background = UiKit.rippleRect(
                this@InCallActivity,
                color(R.color.incall_dock_bg),
                24f,
                color(R.color.accent_ripple),
                color(R.color.incall_dock_stroke),
                1f
            )
            setPadding(dp(16), dp(8), dp(16), dp(8))
            contentDescription = "إسكات الرنين"
            elevation = dp(1).toFloat()
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                if (CallSession.silenceRinger(this@InCallActivity)) {
                    ringerSilenced = true
                    updateSilenceChipUi()
                }
            }
        }
        silenceRingerIcon = ImageView(this)
        silenceRingerChip.addView(
            silenceRingerIcon,
            LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(7) }
        )
        silenceRingerText = TextView(this).apply {
            text = "إسكات الرنين"
            textSize = 13.5f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
        }
        silenceRingerChip.addView(silenceRingerText)
        updateSilenceChipUi()
        utilRow.addView(
            silenceRingerChip,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(48)
            )
        )
        section.addView(
            utilRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        )

        // Hero SwipeToAnswerView
        swipeView = SwipeToAnswerView(this).apply {
            onAnswer = { CallSession.answer() }
            onReject = { CallSession.rejectOrEnd() }
        }
        section.addView(
            swipeView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(74)
            ).apply { bottomMargin = dp(12) }
        )

        // Subtle accessible 1-tap fallback pills for TalkBack / switch / tap users
        val tapRow = LinearLayout(this).apply {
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
            background = UiKit.rippleRect(
                this@InCallActivity,
                color(R.color.call_green_container),
                24f,
                0x330EA977,
                color(R.color.call_green),
                1f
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
                        UiKit.tintedIcon(this@InCallActivity, R.drawable.ic_phone, color(R.color.call_green), 18)
                    )
                },
                LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(7) }
            )
            addView(TextView(this@InCallActivity).apply {
                text = "رد الآن"
                textSize = 14f
                typeface = UiKit.arabic(this@InCallActivity, bold = true)
                setTextColor(color(R.color.call_green))
            })
        }
        tapRow.addView(
            answerButton,
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) }
        )

        rejectButton = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            background = UiKit.rippleRect(
                this@InCallActivity,
                color(R.color.call_red_container),
                24f,
                0x33E53935,
                color(R.color.call_red),
                1f
            )
            contentDescription = "رفض المكالمة"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                CallSession.rejectOrEnd()
            }
            addView(
                ImageView(this@InCallActivity).apply {
                    setImageDrawable(
                        UiKit.tintedIcon(this@InCallActivity, R.drawable.ic_call_end, color(R.color.call_red), 18)
                    )
                },
                LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(7) }
            )
            addView(TextView(this@InCallActivity).apply {
                text = "رفض"
                textSize = 14f
                typeface = UiKit.arabic(this@InCallActivity, bold = true)
                setTextColor(color(R.color.call_red))
            })
        }
        tapRow.addView(
            rejectButton,
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(8) }
        )

        section.addView(
            tapRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        return section
    }

    private fun buildInCallSection(): LinearLayout {
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }

        // Grounded frosted control dock
        inCallDock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_HORIZONTAL
            background = UiKit.rounded(
                this@InCallActivity,
                color(R.color.incall_dock_bg),
                28f,
                color(R.color.incall_dock_stroke),
                1f
            )
            setPadding(dp(12), dp(12), dp(12), dp(14))
            elevation = dp(2).toFloat()
        }

        // Integrated keep-screen-on chip (essential for broken Realme 3 proximity sensor)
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
            LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(7) }
        )
        keepScreenLabel = TextView(this).apply {
            textSize = 12.5f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        keepScreenChip.addView(keepScreenLabel)
        inCallDock.addView(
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
        fun addTileRow(tiles: List<ControlTile>, bottomMarginDp: Int) {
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
                ).apply { bottomMargin = dp(bottomMarginDp) }
            )
        }
        addTileRow(listOf(muteTile, keypadTile, speakerTile), bottomMarginDp = 12)
        addTileRow(listOf(recordTile, holdTile, bluetoothTile), bottomMarginDp = 0)
        inCallDock.addView(
            controlsGrid,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // Inline DTMF keypad with live dialed digits strip + close button
        dtmfPanel = buildDtmfPanel().apply { visibility = View.GONE }
        inCallDock.addView(
            dtmfPanel,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        section.addView(
            inCallDock,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(18) }
        )

        // Iconic centered circular crimson hang-up button
        val hangupWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val haloFrame = FrameLayout(this).apply {
            background = UiKit.oval(this@InCallActivity, color(R.color.call_red_container))
        }
        endButtonCircle = ImageButton(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(
                UiKit.tintedIcon(this@InCallActivity, R.drawable.ic_call_end, color(R.color.on_call_action), 30)
            )
            background = UiKit.rippleOval(
                this@InCallActivity,
                color(R.color.call_red),
                0x44FFFFFF
            )
            elevation = dp(6).toFloat()
            contentDescription = "إنهاء المكالمة"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                CallSession.rejectOrEnd()
            }
        }
        haloFrame.addView(endButtonCircle, FrameLayout.LayoutParams(dp(70), dp(70), Gravity.CENTER))
        hangupWrap.addView(haloFrame, LinearLayout.LayoutParams(dp(82), dp(82)))

        endButtonLabel = TextView(this).apply {
            text = "إنهاء"
            textSize = 13f
            typeface = UiKit.arabic(this@InCallActivity, bold = true)
            setTextColor(color(R.color.call_red))
        }
        hangupWrap.addView(
            endButtonLabel,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(5) }
        )
        section.addView(hangupWrap)

        return section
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
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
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
        }

        // Top strip: live dialed DTMF digits + accessible close button
        val topStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(0), dp(4), dp(8))
        }
        dtmfDigitsText = TextView(this).apply {
            textSize = 20f
            typeface = UiKit.numeric(this@InCallActivity, bold = true)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            textDirection = View.TEXT_DIRECTION_LTR
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
            hint = "الأرقام المدخلة…"
            setHintTextColor(color(R.color.on_surface_variant))
            setTextColor(color(R.color.on_surface))
            background = UiKit.rounded(this@InCallActivity, color(R.color.surface_variant), 14f)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        topStrip.addView(
            dtmfDigitsText,
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) }
        )

        val closeBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            background = UiKit.rippleRect(
                this@InCallActivity,
                color(R.color.accent_container),
                20f,
                color(R.color.accent_ripple)
            )
            setPadding(dp(12), dp(6), dp(12), dp(6))
            contentDescription = "إخفاء لوحة الأرقام"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                dtmfVisible = false
                refresh()
            }
            addView(
                ImageView(this@InCallActivity).apply {
                    setImageDrawable(
                        UiKit.tintedIcon(this@InCallActivity, R.drawable.ic_chevron_down, color(R.color.accent), 18)
                    )
                },
                LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(4) }
            )
            addView(TextView(this@InCallActivity).apply {
                text = "إخفاء"
                textSize = 12.5f
                typeface = UiKit.arabic(this@InCallActivity, bold = true)
                setTextColor(color(R.color.accent))
            })
        }
        topStrip.addView(closeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)))
        panel.addView(topStrip)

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
                    textAlignment = View.TEXT_ALIGNMENT_CENTER
                    isClickable = true
                    isFocusable = true
                    background = UiKit.rippleRect(
                        this@InCallActivity,
                        color(R.color.incall_tile),
                        22f,
                        color(R.color.accent_ripple),
                        color(R.color.incall_dock_stroke),
                        1f
                    )
                    setTextColor(color(R.color.on_surface))
                    UiMotion.pressFeedback(this)
                    contentDescription = "رقم $digit"
                    setOnClickListener {
                        UiKit.tapHaptic(it)
                        dtmfHistory.append(digit)
                        if (dtmfHistory.length > 24) dtmfHistory.deleteCharAt(0)
                        dtmfDigitsText.text = dtmfHistory.toString()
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
                    LinearLayout.LayoutParams(0, dp(50), 1f).apply {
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

    private fun ambientBackground(mode: BgMode): GradientDrawable {
        val topRes = when (mode) {
            BgMode.RINGING -> R.color.incall_bg_ringing
            BgMode.DIALING -> R.color.incall_bg_dialing
            BgMode.ACTIVE -> R.color.incall_bg_top
        }
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(color(topRes), color(R.color.incall_bg_bottom))
        )
    }

    private fun updateSilenceChipUi() {
        val bg = color(if (ringerSilenced) R.color.warning_container else R.color.incall_dock_bg)
        val stroke = color(if (ringerSilenced) R.color.warning_amber else R.color.incall_dock_stroke)
        val tint = color(if (ringerSilenced) R.color.warning_amber else R.color.on_surface_variant)
        silenceRingerChip.background = UiKit.rippleRect(
            this, bg, 24f, color(R.color.accent_ripple), stroke, 1f
        )
        silenceRingerIcon.setImageDrawable(UiKit.tintedIcon(this, R.drawable.ic_volume_off, tint, 18))
        silenceRingerText.text = if (ringerSilenced) "تم الإسكات" else "إسكات الرنين"
        silenceRingerText.setTextColor(color(if (ringerSilenced) R.color.warning_amber else R.color.on_surface))
        silenceRingerChip.contentDescription = silenceRingerText.text
    }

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
        if (call !== lastCallRef) {
            lastCallRef = call
            ringerSilenced = CallSession.isRingerSilenced
            dtmfHistory.setLength(0)
            if (::dtmfDigitsText.isInitialized) dtmfDigitsText.text = ""
            updateSilenceChipUi()
        } else if (ringerSilenced != CallSession.isRingerSilenced) {
            ringerSilenced = CallSession.isRingerSilenced
            updateSilenceChipUi()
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

        val ringing = call.state == Call.STATE_RINGING
        val dialing = call.state == Call.STATE_DIALING || call.state == Call.STATE_CONNECTING
        val bgMode = when {
            ringing -> BgMode.RINGING
            dialing -> BgMode.DIALING
            else -> BgMode.ACTIVE
        }
        if (lastBgMode != bgMode) {
            lastBgMode = bgMode
            rootView.background = ambientBackground(bgMode)
        }

        // Top header direction/state capsule + SIM badge
        val (headerLabel, headerIconRes, headerTint) = when {
            ringing -> Triple("مكالمة واردة", R.drawable.ic_call_incoming, color(R.color.call_green))
            dialing -> Triple("مكالمة صادرة", R.drawable.ic_call_outgoing, color(R.color.accent))
            call.state == Call.STATE_HOLDING -> Triple("في الانتظار", R.drawable.ic_pause, color(R.color.warning_amber))
            call.state == Call.STATE_DISCONNECTING -> Triple("جارٍ الإنهاء", R.drawable.ic_call_end, color(R.color.call_red))
            details?.callDirection == Call.Details.DIRECTION_OUTGOING ->
                Triple("مكالمة صادرة", R.drawable.ic_call_outgoing, color(R.color.call_green))
            details?.callDirection == Call.Details.DIRECTION_INCOMING ->
                Triple("مكالمة واردة", R.drawable.ic_call_incoming, color(R.color.call_green))
            else -> Triple("مكالمة نشطة", R.drawable.ic_phone, color(R.color.call_green))
        }
        statusHeaderIcon.setImageDrawable(UiKit.tintedIcon(this, headerIconRes, headerTint, 16))
        if (headerLabel != lastHeaderText) {
            val first = lastHeaderText == null
            lastHeaderText = headerLabel
            if (first) statusHeaderText.text = headerLabel
            else UiMotion.fadeSwap(statusHeaderText) { statusHeaderText.text = headerLabel }
        }

        val simLabel = if (keyguardLocked) null else TelecomHelper.accountLabel(this, details?.accountHandle)
        if (!simLabel.isNullOrBlank()) {
            simBadgeText.text = simLabel
            simBadge.visibility = View.VISIBLE
        } else {
            simBadge.visibility = View.GONE
        }

        // Avatar double concentric ripple waves (emerald on incoming, sapphire on outgoing dialing)
        if (ringing || dialing) {
            val haloColor = color(if (ringing) R.color.call_green_container else R.color.accent_container)
            val strokeCol = color(if (ringing) R.color.call_green else R.color.accent)
            if (lastRingMode != bgMode) {
                stopAvatarRipples()
                lastRingMode = bgMode
            }
            avatarHaloOuter.background = UiKit.oval(this, haloColor)
            avatarHaloInner.background = UiKit.oval(this, haloColor)
            avatarRingFrame.background = UiKit.oval(this, color(R.color.incall_dock_bg), strokeCol, 2f)
            val cycleMs = if (ringing) 1500L else 1900L
            UiMotion.startRippleRing(
                avatarHaloOuter,
                startScale = 0.72f,
                endScale = 1.18f,
                peakAlpha = if (ringing) 0.72f else 0.58f,
                durationMs = cycleMs,
                startDelayMs = 0L
            )
            UiMotion.startRippleRing(
                avatarHaloInner,
                startScale = 0.72f,
                endScale = 1.14f,
                peakAlpha = if (ringing) 0.65f else 0.50f,
                durationMs = cycleMs,
                startDelayMs = cycleMs / 2L
            )
        } else {
            lastRingMode = null
            stopAvatarRipples()
            avatarRingFrame.background = UiKit.oval(
                this,
                color(R.color.incall_dock_bg),
                color(R.color.incall_dock_stroke),
                1.5f
            )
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

        // Toggle incoming vs outgoing/active sections with gentle transition
        val hasNumber = !number.isNullOrBlank()
        quickReplyChip.visibility = if (ringing && hasNumber) View.VISIBLE else View.GONE
        incomingSection.visibility = if (ringing) View.VISIBLE else View.GONE
        if (ringing && !lastIncomingVisible) {
            UiMotion.enterPanel(incomingSection, true)
        }
        lastIncomingVisible = ringing

        val inCall = call.state == Call.STATE_ACTIVE ||
            call.state == Call.STATE_HOLDING ||
            dialing ||
            call.state == Call.STATE_DISCONNECTING
        inCallSection.visibility = if (inCall) View.VISIBLE else View.GONE
        if (inCall && !lastInCallVisible) {
            UiMotion.enterPanel(inCallSection, false)
        }
        lastInCallVisible = inCall

        // Swap control grid and DTMF keypad smoothly inside the dock
        val showDtmf = inCall && dtmfVisible
        controlsGrid.visibility = if (showDtmf) View.GONE else View.VISIBLE
        dtmfPanel.visibility = if (showDtmf) View.VISIBLE else View.GONE
        if (showDtmf && !dtmfWasVisible) {
            UiMotion.enterPanel(dtmfPanel, true)
        }
        dtmfWasVisible = showDtmf

        // Style 2x3 control tiles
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
        recordTile.root.alpha = if (canRecord) 1f else 0.45f
        val recording = CallRecorder.isRecording
        recordTile.label.text = when {
            recording -> "إيقاف"
            !canRecord && dialing -> "عند الرد"
            else -> "تسجيل"
        }
        styleTile(
            recordTile,
            recording,
            if (recording) "إيقاف التسجيل" else "تسجيل المكالمة",
            activeBg = color(R.color.call_red),
            activeTint = color(R.color.on_call_action)
        )

        // Broken proximity sensor keep-screen-on chip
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
            color(if (keepScreenOn) R.color.accent else R.color.incall_dock_stroke),
            1f
        )
        keepScreenChip.contentDescription = keepScreenLabel.text

        endButtonLabel.text = if (dialing) "إلغاء" else "إنهاء"
        endButtonCircle.contentDescription = if (dialing) "إلغاء الاتصال" else "إنهاء المكالمة"

        applyKeepScreenOn()
        updateDuration(call)
    }

    private fun stopAvatarRipples() {
        if (::avatarHaloOuter.isInitialized) UiMotion.stopPulse(avatarHaloOuter, restoreAlpha = 0f)
        if (::avatarHaloInner.isInitialized) UiMotion.stopPulse(avatarHaloInner, restoreAlpha = 0f)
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
        val stroke = if (active) null else color(R.color.incall_dock_stroke)
        tile.circle.background = UiKit.rippleOval(
            this,
            bg,
            if (active) 0x44FFFFFF else color(R.color.accent_ripple),
            stroke,
            1f
        )
        tile.circle.elevation = dp(if (active) 4 else 0).toFloat()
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

    private fun showQuickReplyDialog() {
        val number = CallSession.currentCall?.details?.handle?.schemeSpecificPart ?: return
        val templates = arrayOf(
            "هكلمك حالًا.",
            "أنا في اجتماع، هكلمك بعدين.",
            "في الطريق، لما أوصل هكلمك.",
            "مش فاضي دلوقتي، ابعتلي رسالة لو مستعجل."
        )
        AlertDialog.Builder(this)
            .setTitle("رفض والرد برسالة")
            .setItems(templates) { _, which ->
                val text = templates[which]
                CallSession.rejectOrEnd()
                runCatching {
                    startActivity(
                        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number")).apply {
                            putExtra("sms_body", text)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    )
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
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
        updateRecordingBanner()

        val connectTime = call.details?.connectTimeMillis ?: 0L
        when {
            call.state == Call.STATE_RINGING -> {
                statusDot.background = UiKit.oval(this, color(R.color.call_green))
                UiMotion.startPulse(statusDot, maxScale = 1.35f, minAlpha = 0.3f, maxAlpha = 1f, durationMs = 700L)
                durationText.typeface = UiKit.arabic(this, bold = true)
                durationText.textDirection = View.TEXT_DIRECTION_RTL
                durationText.text = if (ringerSilenced) "الرنين صامت…" else "يرن الآن…"
                durationText.setTextColor(color(if (ringerSilenced) R.color.warning_amber else R.color.call_green))
            }
            call.state == Call.STATE_DIALING || call.state == Call.STATE_CONNECTING -> {
                statusDot.background = UiKit.oval(this, color(R.color.accent))
                UiMotion.startPulse(statusDot, maxScale = 1.35f, minAlpha = 0.3f, maxAlpha = 1f, durationMs = 850L)
                durationText.typeface = UiKit.arabic(this, bold = true)
                durationText.textDirection = View.TEXT_DIRECTION_RTL
                durationText.text = if (call.state == Call.STATE_DIALING) "جارٍ الطلب…" else "جارٍ التوصيل…"
                durationText.setTextColor(color(R.color.accent))
            }
            call.state == Call.STATE_HOLDING && connectTime > 0L -> {
                UiMotion.stopPulse(statusDot)
                statusDot.background = UiKit.oval(this, color(R.color.warning_amber))
                val elapsed = CallDuration.elapsedMillis(connectTime, System.currentTimeMillis(), SystemClock.elapsedRealtime())
                durationText.typeface = UiKit.arabic(this, bold = true)
                durationText.textDirection = View.TEXT_DIRECTION_RTL
                durationText.text = "في الانتظار • ${CallDuration.format(elapsed)}"
                durationText.setTextColor(color(R.color.warning_amber))
            }
            connectTime > 0L -> {
                UiMotion.stopPulse(statusDot)
                statusDot.background = UiKit.oval(this, color(R.color.call_green))
                val elapsed = CallDuration.elapsedMillis(connectTime, System.currentTimeMillis(), SystemClock.elapsedRealtime())
                durationText.typeface = UiKit.numeric(this, bold = true)
                durationText.textDirection = View.TEXT_DIRECTION_LTR
                durationText.text = CallDuration.format(elapsed)
                durationText.setTextColor(color(R.color.on_surface))
            }
            else -> {
                UiMotion.stopPulse(statusDot)
                statusDot.background = UiKit.oval(this, color(R.color.on_surface_variant))
                durationText.typeface = UiKit.arabic(this, bold = true)
                durationText.textDirection = View.TEXT_DIRECTION_RTL
                durationText.text = stateName(call.state)
                durationText.setTextColor(color(R.color.on_surface_variant))
            }
        }
    }

    private fun updateRecordingBanner() {
        if (!::recordingCard.isInitialized) return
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
                recordingCard.background = UiKit.rounded(
                    this, color(R.color.warning_container), 18f, color(R.color.warning_amber), 1f
                )
                recordingMeterFill.background = UiKit.rounded(this, color(R.color.warning_amber), 6f)
            } else {
                recordingDot.background = UiKit.oval(this, color(R.color.call_red))
                UiMotion.startPulse(recordingDot, maxScale = 1.3f, minAlpha = 0.35f, maxAlpha = 1f)
                recordingStatusText.text = "جاري التسجيل  $recTime$src$fmt"
                recordingStatusText.setTextColor(color(R.color.call_red))
                recordingCard.background = UiKit.rounded(
                    this, color(R.color.call_red_container), 18f, color(R.color.call_red), 1f
                )
                val meterColor = if (level > 0.08f) color(R.color.call_green) else color(R.color.call_red)
                recordingMeterFill.background = UiKit.rounded(this, meterColor, 6f)
            }
            recordingDot.visibility = View.VISIBLE
            recordingCard.visibility = View.VISIBLE

            recordingMeterTrack.visibility = View.VISIBLE
            val trackWidth = recordingMeterTrack.width.takeIf { it > 0 } ?: dp(260)
            val fillWidth = (trackWidth * level.coerceIn(0f, 1f)).toInt()
                .coerceAtLeast(if (!CallRecorder.isPaused && level > 0.01f) dp(6) else 0)
            val fillParams = recordingMeterFill.layoutParams
            if (fillParams.width != fillWidth) {
                fillParams.width = fillWidth
                recordingMeterFill.layoutParams = fillParams
            }

            // Silence alert & Cube ACR-style smart fallback if recording active > 3s with zero peak amplitude
            val isSilent = !CallRecorder.isPaused &&
                elapsedRec > 3_000L &&
                CallRecorder.peakAmplitude == 0
            if (isSilent && CallRecorder.isDirectCallSource && elapsedRec >= 3_500L) {
                val switched = CallSession.tryCubeHelperFallbackOnSilence(this)
                if (switched) {
                    recordingSilenceText.text = "مساعد التسجيل حوّل تلقائيًا إلى PCM + AGC"
                    recordingSilenceText.visibility = View.VISIBLE
                    return
                }
            }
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
            recordingCard.background = UiKit.rounded(
                this, color(R.color.incall_dock_bg), 18f, color(R.color.incall_dock_stroke), 1f
            )
            recordingCard.visibility = View.VISIBLE
            recordingMeterTrack.visibility = View.GONE
            recordingSilenceText.visibility = View.GONE
            speakerAssistChip.visibility = View.GONE
        } else {
            UiMotion.stopPulse(recordingDot)
            recordingCard.visibility = View.GONE
            recordingMeterTrack.visibility = View.GONE
            recordingSilenceText.visibility = View.GONE
            speakerAssistChip.visibility = View.GONE
        }
    }

    private fun stateName(state: Int): String = when (state) {
        Call.STATE_NEW -> "جديدة"
        Call.STATE_RINGING -> "واردة"
        Call.STATE_DIALING -> "جارٍ الطلب…"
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
