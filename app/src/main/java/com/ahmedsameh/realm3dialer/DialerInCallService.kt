package com.ahmedsameh.realm3dialer

import android.content.Intent
import android.telecom.Call
import android.telecom.InCallService

/**
 * Surfaces calls (SIM and placed through this app) in [InCallActivity].
 * Answer/end actions go through the telecom [Call] held in [CallSession].
 */
class DialerInCallService : InCallService() {

    override fun onCreate() {
        super.onCreate()
        CallSession.bind(this)
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        CallSession.bind(this)
        CallSession.setCurrentCall(call)
        val intent = Intent(this, InCallActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        try {
            startActivity(intent)
        } catch (_: RuntimeException) {
            // Background-start restrictions can defer the UI; the call itself
            // is still tracked in CallSession and shows on next Activity start.
        }
    }

    override fun onCallRemoved(call: Call) {
        if (CallSession.currentCall === call) {
            CallSession.stopRecording()
            CallSession.setCurrentCall(null)
        }
        super.onCallRemoved(call)
    }
}
