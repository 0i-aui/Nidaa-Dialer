package com.ahmedsameh.realm3dialer

import android.app.Activity
import android.os.Bundle
import android.telecom.Call
import android.telecom.VideoProfile
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView

/** Minimal incoming/outgoing call screen driven by [CallSession]. */
class InCallActivity : Activity() {

    private lateinit var callerText: TextView
    private lateinit var stateText: TextView
    private lateinit var proximityText: TextView
    private lateinit var recordingText: TextView
    private lateinit var answerButton: Button
    private lateinit var endButton: Button
    private lateinit var recordingButton: Button

    private val sessionListener: () -> Unit = {
        runOnUiThread { refresh() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_incall)
        CallSession.bind(this)

        callerText = findViewById(R.id.caller_text)
        stateText = findViewById(R.id.call_state_text)
        proximityText = findViewById(R.id.call_proximity_text)
        recordingText = findViewById(R.id.call_recording_text)
        answerButton = findViewById(R.id.answer_button)
        endButton = findViewById(R.id.end_button)
        recordingButton = findViewById(R.id.toggle_recording_button)

        answerButton.setOnClickListener {
            try {
                CallSession.currentCall?.answer(VideoProfile.STATE_AUDIO_ONLY)
            } catch (_: RuntimeException) {
            }
            refresh()
        }
        endButton.setOnClickListener {
            try {
                CallSession.currentCall?.disconnect()
            } catch (_: RuntimeException) {
            }
            refresh()
        }
        recordingButton.setOnClickListener {
            if (CallSession.isRecording()) {
                CallSession.stopRecording()
            } else {
                CallSession.startRecording()
            }
            refresh()
        }
        refresh()
    }

    override fun onResume() {
        super.onResume()
        CallSession.listener = sessionListener
        refresh()
    }

    override fun onDestroy() {
        if (CallSession.listener === sessionListener) {
            CallSession.listener = null
        }
        super.onDestroy()
    }

    /** FLAG_KEEP_SCREEN_ON only while the in-call UI is shown and the user
     *  enabled "الشاشة تفضل شغالة أثناء المكالمة" (Pachat seq 274). */
    private fun applyKeepScreenOn(prefs: DialPrefs) {
        if (prefs.disableProximityScreenOff) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun refresh() {
        val call = CallSession.currentCall
        if (call == null) {
            if (!isFinishing) finish()
            return
        }
        val details = call.details
        val number = details?.handle?.schemeSpecificPart ?: "رقم مخفي أو غير معروف"
        callerText.text = number
        val direction = when (details?.callDirection) {
            Call.Details.DIRECTION_INCOMING -> "مكالمة واردة"
            Call.Details.DIRECTION_OUTGOING -> "مكالمة صادرة"
            else -> "مكالمة"
        }
        stateText.text = "$direction — ${stateName(call.state)}"

        val prefs = CallSession.prefs(this)
        applyKeepScreenOn(prefs)
        proximityText.text = if (prefs.disableProximityScreenOff) {
            "الحساس ملغي بأمرك: الشاشة تبقى شغالة (FLAG_KEEP_SCREEN_ON في واجهة المكالمة) ولم يتم أخذ قفل الحساس."
        } else {
            "وضع الحساس المعتاد مفعّل: الشاشة قد تطفئ أثناء المكالمة."
        }

        val recording = CallSession.recorderStatus()
        recordingText.text = buildString {
            append(recording?.detail ?: "حالة التسجيل التجريبي غير متاحة.")
            recording?.filePath?.let { append("\nالمسار: $it") }
        }
        recordingButton.text = "حالة التسجيل (غير متاح في هذه النسخة)"
        answerButton.isEnabled = call.state == Call.STATE_RINGING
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
        else -> "حالة $state"
    }
}
