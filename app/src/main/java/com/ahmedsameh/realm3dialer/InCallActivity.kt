package com.ahmedsameh.realm3dialer

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telecom.Call
import android.telecom.CallAudioState
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * In-call screen, One UI-spirited (seq 363/390): avatar/initial, name or
 * number, SIM in use, state and timer, a 2x3 control grid (mute, keypad,
 * speaker, record, hold, Bluetooth), swipe to answer/reject on incoming
 * calls with accessible buttons kept, and no answer button on outgoing calls.
 * Framework Views only, so it stays light on Realme 3 / API 29.
 */
class InCallActivity : Activity() {

    private lateinit var avatarBox: android.widget.FrameLayout
    private lateinit var avatarImage: ImageView
    private lateinit var avatarInitial: TextView
    private lateinit var callerText: TextView
    private lateinit var numberText: TextView
    private lateinit var stateText: TextView
    private lateinit var durationText: TextView
    private lateinit var recordingStatusText: TextView
    private lateinit var secondCallText: TextView
    private lateinit var swipeView: SwipeToAnswerView
    private lateinit var answerButton: Button
    private lateinit var endButton: Button
    private lateinit var controlsRow: LinearLayout
    private lateinit var dtmfPanel: LinearLayout
    private lateinit var muteButton: Button
    private lateinit var speakerButton: Button
    private lateinit var bluetoothButton: Button
    private lateinit var holdButton: Button
    private lateinit var keypadButton: Button
    private lateinit var recordButton: Button
    private lateinit var keepScreenChip: Button

    private var dtmfVisible = false
    private var lastStateText: String? = null
    private var dtmfWasVisible = false
    private var identityNumber: String? = null
    private var identity: CallerIdentity = CallerIdentity(null, null)
    private var lastPhotoUri: Uri? = null
    private var hasAttemptedPhoto = false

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

    /**
     * Identity follows lock transitions, not just refresh timing
     * (Instinct, seq 436): screen-off hides and clears it immediately
     * (even before the keyguard engages), unlock reveals it again.
     */
    private var identityHiddenByScreenOff = false
    private val lockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    identityHiddenByScreenOff = true
                    identity = CallerIdentity(null, null)
                    identityNumber = null
                }
                Intent.ACTION_USER_PRESENT -> {
                    identityHiddenByScreenOff = false
                }
            }
            refresh()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
    }

    override fun onPause() {
        if (CallSession.listener === sessionListener) {
            CallSession.listener = null
        }
        super.onPause()
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(lockReceiver)
        } catch (_: RuntimeException) {
        }
        timerHandler.removeCallbacks(timerRunnable)
        if (::avatarBox.isInitialized) UiMotion.stopPulse(avatarBox)
        if (CallSession.listener === sessionListener) {
            CallSession.listener = null
        }
        super.onDestroy()
    }

    // ------------------------------------------------------------------
    // UI construction
    // ------------------------------------------------------------------

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(color(R.color.surface))
            setPadding(dp(24), dp(40), dp(24), dp(28))
        }

        root.addView(
            View(this),
            LinearLayout.LayoutParams(1, 0, 0.6f)
        )
        avatarBox = android.widget.FrameLayout(this)
        avatarInitial = TextView(this).apply {
            textSize = 44f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            background = UiMotion.gradientBackground(
                this@InCallActivity, color(R.color.primary_violet),
                color(R.color.accent), 56
            )
        }
        avatarImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            contentDescription = "صورة المتصل"
            // Circular mask for the contact photo (seq 390/432).
            background = rounded(color(R.color.surface_variant), 56)
            clipToOutline = true
        }
        avatarBox.addView(
            avatarInitial,
            android.widget.FrameLayout.LayoutParams(dp(112), dp(112))
        )
        avatarBox.addView(
            avatarImage,
            android.widget.FrameLayout.LayoutParams(dp(112), dp(112))
        )
        root.addView(
            avatarBox,
            LinearLayout.LayoutParams(dp(112), dp(112)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        )

        callerText = TextView(this).apply {
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(color(R.color.on_surface))
        }
        root.addView(callerText, topMarginParams(20))

        numberText = TextView(this).apply {
            textSize = 16f
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            textDirection = View.TEXT_DIRECTION_LTR
            setTextColor(color(R.color.on_surface_variant))
        }
        root.addView(numberText, topMarginParams(4))

        stateText = TextView(this).apply {
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(color(R.color.on_surface_variant))
        }
        root.addView(stateText, topMarginParams(10))

        durationText = TextView(this).apply {
            textSize = 18f
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            textDirection = View.TEXT_DIRECTION_LTR
            setTextColor(color(R.color.on_surface_variant))
            contentDescription = "مدة المكالمة"
        }
        root.addView(durationText, topMarginParams(2))

        recordingStatusText = TextView(this).apply {
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(color(R.color.call_red))
            visibility = View.GONE
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        root.addView(recordingStatusText, topMarginParams(6))

        secondCallText = TextView(this).apply {
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(color(R.color.accent))
            visibility = View.GONE
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { CallSession.swapCalls() }
        }
        root.addView(secondCallText, topMarginParams(8))

        root.addView(
            View(this),
            LinearLayout.LayoutParams(1, 0, 1f)
        )

        dtmfPanel = buildDtmfPanel()
        dtmfPanel.visibility = View.GONE
        root.addView(dtmfPanel)

        keepScreenChip = Button(this).apply {
            textSize = 13f
            isAllCaps = false
            includeFontPadding = false
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(16), dp(6), dp(16), dp(6))
            UiMotion.pressFeedback(this)
            setOnClickListener {
                val prefs = CallSession.prefs(this@InCallActivity)
                prefs.disableProximityScreenOff = !prefs.disableProximityScreenOff
                CallSession.applyProximityForCurrentCall(this@InCallActivity)
                refresh()
            }
        }
        root.addView(
            keepScreenChip,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(10)
            }
        )

        controlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
        }
        muteButton = controlButton("كتم") {
            val muted = CallSession.audioState?.isMuted == true
            CallSession.setMuted(!muted)
        }
        keypadButton = controlButton("لوحة الأرقام") {
            dtmfVisible = !dtmfVisible
            refresh()
        }
        speakerButton = controlButton("مكبر الصوت") {
            val route = CallSession.audioState?.route
            CallSession.setAudioRoute(
                if (route == CallAudioState.ROUTE_SPEAKER) {
                    CallAudioState.ROUTE_EARPIECE
                } else {
                    CallAudioState.ROUTE_SPEAKER
                }
            )
        }
        recordButton = controlButton("تسجيل") {
            onRecordTapped()
        }
        bluetoothButton = controlButton("بلوتوث") {
            val route = CallSession.audioState?.route
            CallSession.setAudioRoute(
                if (route == CallAudioState.ROUTE_BLUETOOTH) {
                    CallAudioState.ROUTE_EARPIECE
                } else {
                    CallAudioState.ROUTE_BLUETOOTH
                }
            )
        }
        holdButton = controlButton("انتظار") {
            CallSession.toggleHold()
        }
        fun addControlRow(buttons: List<Button>) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                gravity = Gravity.CENTER
            }
            buttons.forEach { button ->
                row.addView(
                    button,
                    LinearLayout.LayoutParams(0, dp(58), 1f).apply {
                        marginStart = dp(4)
                        marginEnd = dp(4)
                    }
                )
            }
            controlsRow.addView(
                row,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            )
        }
        addControlRow(listOf(muteButton, keypadButton, speakerButton))
        addControlRow(listOf(recordButton, holdButton, bluetoothButton))
        root.addView(
            controlsRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        )

        swipeView = SwipeToAnswerView(this).apply {
            onAnswer = { CallSession.answer() }
            onReject = { CallSession.rejectOrEnd() }
        }
        root.addView(
            swipeView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(76)
            ).apply { bottomMargin = dp(14) }
        )

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
        }
        answerButton = Button(this).apply {
            text = "رد"
            textSize = 18f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            background = UiMotion.gradientBackground(
                this@InCallActivity, color(R.color.call_green),
                color(R.color.call_green_dark), 40
            )
            setTextColor(color(R.color.on_call_action))
            UiMotion.pressFeedback(this)
            contentDescription = "رد على المكالمة"
            setOnClickListener { CallSession.answer() }
        }
        actionRow.addView(
            answerButton,
            LinearLayout.LayoutParams(0, dp(72), 1f).apply {
                marginEnd = dp(8)
            }
        )
        endButton = Button(this).apply {
            text = "إنهاء"
            textSize = 18f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            background = UiMotion.gradientBackground(
                this@InCallActivity, color(R.color.call_red),
                color(R.color.call_red_dark), 40
            )
            setTextColor(color(R.color.on_call_action))
            UiMotion.pressFeedback(this)
            contentDescription = "إنهاء المكالمة"
            setOnClickListener { CallSession.rejectOrEnd() }
        }
        actionRow.addView(
            endButton,
            LinearLayout.LayoutParams(0, dp(72), 1f).apply {
                marginStart = dp(8)
            }
        )
        root.addView(actionRow)
        return root
    }

    private fun buildDtmfPanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        listOf("123", "456", "789", "*0#").forEach { rowDigits ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
            }
            rowDigits.forEach { digit ->
                val key = Button(this).apply {
                    text = digit.toString()
                    textSize = 20f
                    isAllCaps = false
                    background = UiMotion.rippleBackground(
                        this@InCallActivity, color(R.color.surface_variant), 28,
                        color(R.color.accent_container)
                    )
                    setTextColor(color(R.color.on_surface))
                    UiMotion.pressFeedback(this)
                    contentDescription = "رقم $digit"
                    setOnClickListener {
                        val call = CallSession.currentCall ?: return@setOnClickListener
                        dtmfStopRunnable?.let { timerHandler.removeCallbacks(it) }
                        try {
                            call.stopDtmfTone()
                        } catch (_: RuntimeException) {
                        }
                        try {
                            call.playDtmfTone(digit)
                            val stopTask = Runnable {
                                try {
                                    call.stopDtmfTone()
                                } catch (_: RuntimeException) {
                                }
                            }
                            dtmfStopRunnable = stopTask
                            timerHandler.postDelayed(stopTask, 150L)
                        } catch (_: RuntimeException) {
                        }
                    }
                }
                row.addView(
                    key,
                    LinearLayout.LayoutParams(0, dp(56), 1f).apply {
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

    private fun controlButton(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 13f
            isAllCaps = false
            background = UiMotion.rippleBackground(
                this@InCallActivity, color(R.color.surface_variant), 32,
                color(R.color.accent_container)
            )
            setTextColor(color(R.color.on_surface))
            UiMotion.pressFeedback(this)
            contentDescription = label
            setOnClickListener { onClick() }
        }

    // ------------------------------------------------------------------
    // State rendering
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
        // This activity shows over the lock screen (showWhenLocked), so
        // while the keyguard is locked it must not reveal who is calling
        // to whoever is holding the phone (Instinct review, seq 429):
        // generic caller, no name/number/photo, and no contact lookup at
        // all until unlock. The notification's publicVersion alone does
        // not protect this activity sitting above it.
        val keyguardLocked = identityHiddenByScreenOff ||
            getSystemService(KeyguardManager::class.java)
                ?.isKeyguardLocked == true
        if (!keyguardLocked && number != identityNumber) {
            identityNumber = number
            identity = ContactLookup.lookup(this, number)
        }
        val displayName = if (keyguardLocked) {
            null
        } else {
            identity.displayName
                ?: details?.callerDisplayName?.takeIf { it.isNotBlank() }
        }
        callerText.text = when {
            keyguardLocked -> "Color-Dialer"
            else -> displayName ?: number ?: "رقم مخفي أو غير معروف"
        }
        // A bare number reads LTR even inside the RTL screen; a name or
        // the generic lock-screen label reads RTL (seq 432).
        val callerIsNumber = !keyguardLocked && displayName == null && number != null
        callerText.layoutDirection =
            if (callerIsNumber) View.LAYOUT_DIRECTION_LTR
            else View.LAYOUT_DIRECTION_RTL
        callerText.textDirection =
            if (callerIsNumber) View.TEXT_DIRECTION_LTR
            else View.TEXT_DIRECTION_RTL
        numberText.text =
            if (!keyguardLocked && displayName != null) number ?: "" else ""
        numberText.visibility =
            if (numberText.text.isNullOrEmpty()) View.GONE else View.VISIBLE

        val photo = if (keyguardLocked) null else identity.photoUri
        if (photo != lastPhotoUri) {
            lastPhotoUri = photo
            hasAttemptedPhoto = false
            if (photo == null) {
                avatarImage.setImageDrawable(null)
            }
        }
        if (photo != null && !hasAttemptedPhoto) {
            hasAttemptedPhoto = true
            avatarImage.setImageURI(photo)
        }
        if (photo != null && avatarImage.drawable != null) {
            avatarImage.visibility = View.VISIBLE
            avatarInitial.visibility = View.GONE
        } else {
            avatarImage.visibility = View.GONE
            avatarInitial.visibility = View.VISIBLE
            avatarInitial.text = if (keyguardLocked) {
                "؟"
            } else {
                val initial = displayName?.trim()?.take(1)?.uppercase()
                // A bare number gets a neutral mark, not its first digit.
                if (initial.isNullOrEmpty() || initial[0].isDigit()) "؟"
                else initial
            }
        }

        val simLabel = if (keyguardLocked) {
            null
        } else {
            TelecomHelper.accountLabel(this, details?.accountHandle)
        }
        val direction = when (details?.callDirection) {
            Call.Details.DIRECTION_INCOMING -> "مكالمة واردة"
            Call.Details.DIRECTION_OUTGOING -> "مكالمة صادرة"
            else -> "مكالمة"
        }
        val newStateText = buildString {
            append(direction)
            append(" — ")
            append(stateName(call.state))
            if (simLabel != null) {
                append(" • ")
                append(simLabel)
            }
        }
        if (newStateText != lastStateText) {
            val first = lastStateText == null
            lastStateText = newStateText
            if (first) {
                stateText.text = newStateText
            } else {
                UiMotion.fadeSwap(stateText) { stateText.text = newStateText }
            }
        }

        val others = CallSession.allCalls().filter { it !== call }
        if (others.isEmpty()) {
            secondCallText.visibility = View.GONE
        } else {
            secondCallText.visibility = View.VISIBLE
            secondCallText.text = if (keyguardLocked) {
                "مكالمة أخرى (${others.size})"
            } else {
                val summary = others.joinToString("، ") { other ->
                    val otherNumber = other.details?.handle?.schemeSpecificPart
                        ?: "رقم مخفي"
                    "$otherNumber (${stateName(other.state)})"
                }
                "$summary • اضغط للتبديل"
            }
        }

        val ringing = call.state == Call.STATE_RINGING
        // Answer exists only while ringing — never on outgoing/active.
        answerButton.visibility = if (ringing) View.VISIBLE else View.GONE
        swipeView.visibility = if (ringing) View.VISIBLE else View.GONE
        endButton.text = if (ringing) "رفض" else "إنهاء"
        endButton.contentDescription =
            if (ringing) "رفض المكالمة" else "إنهاء المكالمة"

        val inCall = call.state == Call.STATE_ACTIVE ||
            call.state == Call.STATE_HOLDING ||
            call.state == Call.STATE_DIALING ||
            call.state == Call.STATE_CONNECTING
        controlsRow.visibility = if (inCall) View.VISIBLE else View.GONE
        dtmfPanel.visibility =
            if (inCall && dtmfVisible) View.VISIBLE else View.GONE
        if (dtmfPanel.visibility == View.VISIBLE && !dtmfWasVisible) {
            UiMotion.enterPanel(dtmfPanel, true)
        }
        dtmfWasVisible = dtmfPanel.visibility == View.VISIBLE
        // Avatar breathes while ringing/dialing, settles once active
        // (seq 487 motion pass).
        if (call.state == Call.STATE_RINGING ||
            call.state == Call.STATE_DIALING ||
            call.state == Call.STATE_CONNECTING
        ) {
            UiMotion.startPulse(avatarBox)
        } else {
            UiMotion.stopPulse(avatarBox)
        }

        val audio = CallSession.audioState
        setToggle(muteButton, audio?.isMuted == true, "كتم")
        setToggle(
            speakerButton,
            audio?.route == CallAudioState.ROUTE_SPEAKER,
            "مكبر الصوت"
        )
        val bluetoothSupported = audio?.supportedRouteMask
            ?.and(CallAudioState.ROUTE_BLUETOOTH) != 0
        bluetoothButton.visibility =
            if (bluetoothSupported) View.VISIBLE else View.GONE
        setToggle(
            bluetoothButton,
            audio?.route == CallAudioState.ROUTE_BLUETOOTH,
            "بلوتوث"
        )
        val canHold = try {
            details?.can(Call.Details.CAPABILITY_HOLD) == true
        } catch (_: RuntimeException) {
            false
        }
        holdButton.visibility = if (canHold) View.VISIBLE else View.GONE
        holdButton.text =
            if (call.state == Call.STATE_HOLDING) "استئناف" else "انتظار"
        setToggle(keypadButton, dtmfVisible, "لوحة الأرقام")

        val canRecord = call.state == Call.STATE_ACTIVE || call.state == Call.STATE_HOLDING
        recordButton.isEnabled = canRecord
        recordButton.alpha = if (canRecord) 1f else 0.45f
        val recording = CallRecorder.isRecording
        recordButton.text = if (recording) "إيقاف التسجيل" else "تسجيل"
        setToggle(recordButton, recording, "تسجيل المكالمة")
        if (recording) {
            recordButton.setTextColor(color(R.color.call_red))
        } else {
            recordButton.setTextColor(color(R.color.on_surface))
        }

        val keepScreenOn = CallSession.prefs(this).disableProximityScreenOff
        keepScreenChip.visibility = if (inCall) View.VISIBLE else View.GONE
        keepScreenChip.text = if (keepScreenOn) {
            "الشاشة تفضل شغالة: مفعّل"
        } else {
            "حساس القرب: مفعّل"
        }
        val previousKeep = keepScreenChip.getTag(TOGGLE_TAG) as? Boolean
        if (previousKeep != keepScreenOn) {
            keepScreenChip.setTag(TOGGLE_TAG, keepScreenOn)
            keepScreenChip.background = UiMotion.rippleBackground(
                this,
                color(if (keepScreenOn) R.color.accent_container else R.color.surface_variant),
                18,
                color(R.color.accent_container)
            )
            keepScreenChip.setTextColor(
                color(if (keepScreenOn) R.color.accent else R.color.on_surface_variant)
            )
        }
        keepScreenChip.contentDescription = keepScreenChip.text

        applyKeepScreenOn()
        updateDuration(call)
    }

    private fun onRecordTapped() {
        if (CallRecorder.isRecording) {
            CallSession.toggleRecording(this)
            refresh()
            return
        }
        if (!RecorderAccessibilityService.isEnabled(this)) {
            AlertDialog.Builder(this)
                .setTitle("تفعيل مساعد التسجيل")
                .setMessage(
                    "للتسجيل لازم تفعّل خدمة «مساعد تسجيل المكالمات» من إعدادات " +
                        "إمكانية الوصول، وتمنح صلاحية الميكروفون. التسجيل يبدأ " +
                        "بضغطك فقط وبعلم الطرفين، مع مؤشر ظاهر أثناء التسجيل."
                )
                .setPositiveButton("فتح الإعدادات") { _, _ ->
                    RecorderAccessibilityService.openSettings(this)
                }
                .setNegativeButton("إلغاء", null)
                .show()
            return
        }
        if (!CallRecorder.hasPermission(this)) {
            requestPermissions(
                arrayOf(Manifest.permission.RECORD_AUDIO),
                REQUEST_RECORD_AUDIO
            )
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
                CallSession.toggleRecording(this)
            }
            refresh()
        }
    }

    private fun setToggle(button: Button, active: Boolean, label: String) {
        val previous = button.getTag(TOGGLE_TAG) as? Boolean
        button.contentDescription =
            label + if (active) "، مفعّل" else "، غير مفعّل"
        // Rebuilding a RippleDrawable on every call state refresh was
        // wasted work on the Realme 3; only restyle when it changes.
        if (previous == active) return
        button.setTag(TOGGLE_TAG, active)
        button.background = UiMotion.rippleBackground(
            this,
            color(if (active) R.color.accent_container else R.color.surface_variant),
            32,
            color(R.color.accent_container)
        )
        button.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        if (previous != null) UiMotion.pop(button)
    }

    /** FLAG_KEEP_SCREEN_ON only while this UI shows and the user opted in. */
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
        if (::recordingStatusText.isInitialized) {
            if (CallRecorder.isRecording) {
                val recTime = CallDuration.format(CallRecorder.elapsedMillis())
                val src = CallRecorder.activeSourceLabel?.let { " ($it)" } ?: ""
                recordingStatusText.text = "● جاري التسجيل • $recTime$src"
                recordingStatusText.setTextColor(color(R.color.call_red))
                recordingStatusText.visibility = View.VISIBLE
            } else if (!CallRecorder.lastError.isNullOrEmpty()) {
                recordingStatusText.text = CallRecorder.lastError
                recordingStatusText.setTextColor(color(R.color.on_surface_variant))
                recordingStatusText.visibility = View.VISIBLE
            } else {
                recordingStatusText.visibility = View.GONE
            }
        }
        val connectTime = call.details?.connectTimeMillis ?: 0L
        // Timer appears only once connected (Cue spec, seq 390).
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

    private companion object {
        const val REQUEST_RECORD_AUDIO = 4301
        const val TOGGLE_TAG = 0x544F474C // "TOGL"
    }

    private fun stateName(state: Int): String = when (state) {
        Call.STATE_NEW -> "جديدة"
        Call.STATE_RINGING -> "ترن"
        Call.STATE_DIALING -> "جارٍ الاتصال"
        Call.STATE_ACTIVE -> "نشطة"
        Call.STATE_HOLDING -> "في الانتظار"
        Call.STATE_DISCONNECTING -> "جارٍ الإنهاء"
        Call.STATE_DISCONNECTED -> "انتهت"
        Call.STATE_CONNECTING -> "جارٍ التوصيل"
        Call.STATE_SELECT_PHONE_ACCOUNT -> "اختيار الشريحة"
        else -> "حالة $state"
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun color(resId: Int): Int = getColor(resId)

    private fun rounded(fill: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fill)
        }

    private fun topMarginParams(marginDp: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(marginDp) }
}

/**
 * Swipe to answer / reject for incoming calls: drag the knob right to
 * answer, left to reject (One UI spirit). The plain رد/رفض buttons stay
 * on screen for TalkBack and switch access; this is an addition, never
 * the only path.
 */
class SwipeToAnswerView(context: Context) : View(context) {

    var onAnswer: (() -> Unit)? = null
    var onReject: (() -> Unit)? = null

    private var dragX = 0f
    private var downX = 0f
    private var dragging = false
    private var snapAnimator: ValueAnimator? = null

    // Theme colors, not fixed hex, so light/dark both read correctly.
    private val trackPaint = android.graphics.Paint().apply {
        isAntiAlias = true
        color = context.getColor(R.color.surface_variant)
    }
    private val knobPaint = android.graphics.Paint().apply {
        isAntiAlias = true
        color = context.getColor(R.color.call_green)
    }
    private val rejectPaint = android.graphics.Paint().apply {
        isAntiAlias = true
        color = context.getColor(R.color.call_red)
    }
    private val textPaint = android.graphics.Paint().apply {
        isAntiAlias = true
        color = context.getColor(R.color.on_surface_variant)
        textAlign = android.graphics.Paint.Align.CENTER
    }

    init {
        contentDescription = "اسحب يمينًا للرد أو يسارًا للرفض"
        isClickable = true
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        super.onDraw(canvas)
        val radius = height / 2f
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(),
            radius, radius, trackPaint)
        textPaint.textSize = height * 0.28f
        val baseline = height / 2f -
            (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText("رفض ⟵", width * 0.20f, baseline, textPaint)
        canvas.drawText("⟶ رد", width * 0.80f, baseline, textPaint)
        val knobRadius = radius - dp(6)
        val centerX = (width / 2f + dragX)
            .coerceIn(knobRadius + dp(6), width - knobRadius - dp(6))
        val paint = when {
            dragX < -width * 0.18f -> rejectPaint
            else -> knobPaint
        }
        canvas.drawCircle(centerX, height / 2f, knobRadius, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                snapAnimator?.cancel()
                downX = event.x
                dragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) {
                    dragX = event.x - downX
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val threshold = width * 0.32f
                when {
                    dragX > threshold -> onAnswer?.invoke()
                    dragX < -threshold -> onReject?.invoke()
                    else -> snapBack()
                }
                if (dragX > threshold || dragX < -threshold) {
                    dragX = 0f
                    invalidate()
                }
                dragging = false
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    performClick()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDetachedFromWindow() {
        snapAnimator?.cancel()
        snapAnimator = null
        super.onDetachedFromWindow()
    }

    /** Spring the knob back to the middle when the drag was too short. */
    private fun snapBack() {
        val start = dragX
        if (start == 0f || !UiMotion.animationsEnabled(context)) {
            dragX = 0f
            invalidate()
            return
        }
        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofFloat(start, 0f).apply {
            duration = 180L
            interpolator = android.view.animation.OvershootInterpolator(1.8f)
            addUpdateListener {
                dragX = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun dp(value: Int): Float =
        value * resources.displayMetrics.density
}
