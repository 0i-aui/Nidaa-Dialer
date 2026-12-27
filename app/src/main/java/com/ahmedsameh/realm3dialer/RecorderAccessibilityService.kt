package com.ahmedsameh.realm3dialer

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent

/**
 * Optional compatibility helper for Android 10 / Realme UI 1.0 call recording.
 *
 * Never inspects window text, contacts, or call content.
 * Tracks [isConnected] separately from [isEnabled] because Realme UI 1.0's
 * aggressive Phone Manager can silently kill a bound service while Settings
 * still shows it as toggled ON.
 */
class RecorderAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        isConnected = true
        CallSession.logDiagnostic("accessibility helper connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        isConnected = false
        CallSession.logDiagnostic("accessibility helper unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isConnected = false
        super.onDestroy()
    }

    companion object {
        @Volatile
        var isConnected: Boolean = false
            private set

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
    }
}
