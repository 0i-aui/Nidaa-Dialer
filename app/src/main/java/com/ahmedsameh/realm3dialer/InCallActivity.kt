package com.ahmedsameh.realm3dialer

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.telecom.Call
import android.telecom.VideoProfile
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import java.util.Locale

/** Minimal incoming/outgoing call screen driven by [CallSession]. */
class InCallActivity : Activity() {

    private lateinit var callerText: TextView
    private lateinit var stateText: TextView
    private lateinit var proximityText: TextView
    private lateinit var durationText: TextView
    private lateinit var answerButton: Button
    private lateinit var endButton: Button

    private val timerHandler = Handler(Looper.getMainLooper())
    private val timerRunnable = object : Runnable {
        override fun run() {
            updateDuration()
            timerHandler.postDelayed(this, 500L)
        }
    }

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
        durationText = findViewById(R.id.call_duration_text)
        answerButton = findViewById(R.id.answer_button)
        endButton = findViewById(R.id.end_button)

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
        refresh()
        timerHandler.post(timerRunnable)
    }

    override fun onResume() {
        super.onResume()
        CallSession.listener = sessionListener
        refresh()
    }

    override fun onDestroy() {
        timerHandler.removeCallbacks(timerRunnable)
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
            "الشاشة تفضل شغالة أثناء المكالمة (FLAG_KEEP_SCREEN_ON في واجهة المكالمة فقط)."
        } else {
            "الشاشة قد تطفئ أثناء المكالمة كالمعتاد."
        }

        updateDuration(call)
        answerButton.isEnabled = call.state == Call.STATE_RINGING
    }

    private fun updateDuration() {
        updateDuration(CallSession.currentCall ?: return)
    }

    /**
     * Call duration from Telecom's connect time; 00:00 until connected.
     * The connect timestamp is compared against both the wall clock and
     * elapsed-realtime clocks (bounded to one day) so the timer stays
     * sane whichever clock a given build reports it on.
     */
    private fun updateDuration(call: Call) {
        if (!::durationText.isInitialized) return
        val connectTimeMillis = call.details?.connectTimeMillis ?: 0L
        val elapsedMillis = when {
            connectTimeMillis <= 0L -> 0L
            else -> {
                val byWallClock = System.currentTimeMillis() - connectTimeMillis
                val byElapsedRealtime = SystemClock.elapsedRealtime() - connectTimeMillis
                when {
                    byWallClock in 0L..MAX_PLAUSIBLE_DURATION_MILLIS -> byWallClock
                    byElapsedRealtime in 0L..MAX_PLAUSIBLE_DURATION_MILLIS -> byElapsedRealtime
                    else -> 0L
                }
            }
        }
        durationText.text = formatDuration(elapsedMillis)
    }

    private fun formatDuration(elapsedMillis: Long): String {
        val totalSeconds = elapsedMillis / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    private companion object {
        const val MAX_PLAUSIBLE_DURATION_MILLIS = 24L * 60L * 60L * 1000L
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
