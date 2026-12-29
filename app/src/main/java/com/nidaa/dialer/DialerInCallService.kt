package com.nidaa.dialer

import android.app.Notification
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService

/**
 * Surfaces calls (SIM and placed through this app) in [InCallActivity]
 * and in the persistent foreground call notification. Answer, reject,
 * silence, mute, speaker, and end actions all go through the telecom
 * [Call]s held in [CallSession].
 *
 * IN_CALL_SERVICE_RINGING is deliberately not declared: the system keeps
 * ringing duty, this service owns the UI and foreground notification only.
 */
class DialerInCallService : InCallService() {

    private var isForeground = false

    override fun onCreate() {
        super.onCreate()
        CallSession.attachService(this)
    }

    override fun onDestroy() {
        demoteForeground()
        // v1.4.0: release any recorder audio-mode override with
        // MODE_NORMAL on service destroy (never restore a previous mode,
        // never set MODE_IN_CALL). detachService also stops an active
        // recording, which releases again idempotently.
        CallRecorder.releaseModeOverride()
        CallSession.detachService(this)
        super.onDestroy()
    }

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        CallSession.attachService(this)
        CallSession.onCallAdded(call)
        val isRinging = call.state == Call.STATE_RINGING
        val isLocked = getSystemService(android.app.KeyguardManager::class.java)
            ?.isKeyguardLocked == true
        val headsUpOnly = DialPrefs(this).incomingHeadsUpOnly
        if (!CallDisplayPolicy.shouldLaunchFullScreen(isRinging, headsUpOnly, isLocked)) {
            CallSession.logDiagnostic("incoming call shown as heads-up banner (gaming mode)")
            return
        }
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
        if (!CallSession.hasActiveCalls) {
            demoteForeground()
        }
        super.onCallRemoved(call)
    }

    override fun onCallAudioStateChanged(audioState: CallAudioState?) {
        super.onCallAudioStateChanged(audioState)
        CallSession.onAudioStateChanged(audioState)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the app from Recents must never drop an ongoing call or
        // hide its notification controls.
        CallSession.bind(this)
        CallSession.refreshNotifications()
        super.onTaskRemoved(rootIntent)
    }

    /** Promotes this service to foreground with the phoneCall type while a call is live. */
    fun promoteForeground(
        notification: Notification,
        notificationId: Int = CallNotification.FOREGROUND_NOTIFICATION_ID
    ): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    notificationId,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
                )
            } else {
                startForeground(notificationId, notification)
            }
            isForeground = true
            true
        } catch (e: RuntimeException) {
            CallSession.logDiagnostic("startForeground failed: " + e.javaClass.simpleName)
            false
        }
    }

    /** Removes the foreground notification once all calls have ended. */
    fun demoteForeground() {
        if (!isForeground) return
        isForeground = false
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: RuntimeException) {
        }
    }
}
