package com.ahmedsameh.realm3dialer

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent

/**
 * Cube ACR Helper-style App Connector for Android 10 / Realme UI 1.0.
 *
 * Strictly preserves privacy:
 * - android:canRetrieveWindowContent="false" (never reads messages, screen text, or contacts).
 * - Only inspects window package name on TYPE_WINDOW_STATE_CHANGED when the user
 *   opts into Cube Helper Mode, solely to recognize call/VoIP state transitions.
 * - When Cube Helper Mode is on and this service is connected, this app process
 *   runs as an enabled accessibility UID. Android 10's audio policy privileges
 *   such a UID for microphone capture during a call (VOICE_RECOGNITION source) —
 *   the same legitimate mechanism Cube ACR Helper relies on. This never unlocks
 *   the digital telephony line (VOICE_CALL still requires the signature-level
 *   CAPTURE_AUDIO_OUTPUT), so recordings made this way are labelled
 *   microphone-only and the other party is heard only acoustically through the
 *   earpiece/speakerphone.
 * - Tracks [isConnected] separately from [isEnabled] because Realme UI 1.0's
 *   Phone Manager can silently kill a bound service while Settings still shows it ON.
 */
class RecorderAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        isConnected = true
        CallSession.logDiagnostic("app connector connected (cubeHelper=${DialPrefs(this).cubeHelperModeEnabled})")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (!DialPrefs(this).cubeHelperModeEnabled) return
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString().orEmpty()

        val label = VOIP_PACKAGES[pkg]
        if (label != null) {
            val looksLikeCall = cls.contains("Voip", ignoreCase = true) ||
                cls.contains("Call", ignoreCase = true) ||
                cls.contains("Rtc", ignoreCase = true)
            if (looksLikeCall) {
                activeVoipApp = label
                activeVoipTimestamp = System.currentTimeMillis()
                CallSession.logDiagnostic("app connector detected VoIP call window: $label")
            }
        } else if (pkg == packageName || pkg == "com.android.launcher" || pkg.contains("launcher")) {
            // Clear stale VoIP marker when returning to launcher or our dialer
            if (System.currentTimeMillis() - activeVoipTimestamp > 15_000L) {
                activeVoipApp = null
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        isConnected = false
        activeVoipApp = null
        CallSession.logDiagnostic("app connector unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isConnected = false
        activeVoipApp = null
        super.onDestroy()
    }

    companion object {
        private val VOIP_PACKAGES = mapOf(
            "com.whatsapp" to "واتساب",
            "com.whatsapp.w4b" to "واتساب بيزنس",
            "org.telegram.messenger" to "تيليجرام",
            "com.viber.voip" to "فايبر",
            "com.facebook.orca" to "ماسنجر"
        )

        @Volatile
        var isConnected: Boolean = false
            private set

        @Volatile
        var activeVoipApp: String? = null
            private set

        @Volatile
        private var activeVoipTimestamp: Long = 0L

        fun isEnabled(context: Context): Boolean {
            val expected = ComponentName(
                context,
                RecorderAccessibilityService::class.java
            ).flattenToString()
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
        }

        /**
         * True when the user enabled Cube Helper Mode in settings and this
         * service is actually bound right now (Realme UI can kill the binding
         * while Settings still shows it on, hence [isConnected]).
         */
        fun isArmed(context: Context): Boolean =
            isConnected && DialPrefs(context).cubeHelperModeEnabled

        /**
         * True when Android's audio policy can treat this app's UID as an
         * accessibility UID for in-call capture: the service is bound
         * (which requires it to be enabled in system settings) and either
         * Cube Helper Mode is toggled on in-app or the system setting is
         * on. The AOSP exemption additionally needs the process in a
         * top / bound-foreground-service state, which the live-call
         * foreground service in DialerInCallService provides.
         */
        fun isCapturePrivileged(context: Context): Boolean =
            isConnected && (DialPrefs(context).cubeHelperModeEnabled || isEnabled(context))
    }
}
