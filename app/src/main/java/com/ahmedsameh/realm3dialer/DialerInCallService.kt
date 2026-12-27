package com.ahmedsameh.realm3dialer

import android.content.Intent
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService

/**
 * Surfaces calls (SIM and placed through this app) in [InCallActivity]
 * and in the call notification. Answer/end/mute/route actions go through
 * the telecom [Call]s held in [CallSession].
 *
 * IN_CALL_SERVICE_RINGING is deliberately not declared: the system keeps
 * ringing duty, this service owns the UI and notification only.
 */
class DialerInCallService : InCallService() {

    override fun onCreate() {
        super.onCreate()
        CallSession.attachService(this)
    }

    override fun onDestroy() {
        CallSession.detachService(this)
        super.onDestroy()
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        CallSession.attachService(this)
        CallSession.onCallAdded(call)
        val intent = Intent(this, InCallActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        try {
            startActivity(intent)
        } catch (_: RuntimeException) {
            // Background-start restrictions can defer the activity; the
            // full-screen-intent notification is the lock-screen path and
            // the call itself is tracked in CallSession.
        }
    }

    override fun onCallRemoved(call: Call) {
        CallSession.onCallRemoved(call)
        super.onCallRemoved(call)
    }

    override fun onCallAudioStateChanged(audioState: CallAudioState?) {
        super.onCallAudioStateChanged(audioState)
        CallSession.onAudioStateChanged(audioState)
    }
}
