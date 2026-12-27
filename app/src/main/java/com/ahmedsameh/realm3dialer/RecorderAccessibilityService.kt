package com.ahmedsameh.realm3dialer

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent

/**
 * Cube ACR Helper pattern, kept inside this app.
 *
 * Cube ACR ships this as a separate "Helper" app only because Google
 * Play policy bars using an accessibility service to capture the other
 * party's call audio from the main app. This dialer is a private
 * sideload, so the service lives here instead of in a second app.
 *
 * The service itself is deliberately inert: it reads no window
 * content (canRetrieveWindowContent=false), performs no gestures,
 * and ignores every event. Its only job is to be the explicit,
 * user-enabled gate the record button checks before starting —
 * recording never starts automatically or silently, only from the
 * visible in-call button, with both parties' knowledge and the
 * on-screen indicator + timer (Ahmed's rule).
 */
class RecorderAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally ignored: no content is read, ever.
    }

    override fun onInterrupt() {
        // Nothing to interrupt; the service holds no state.
    }

    companion object {
        /** True when the user has enabled this service in Settings. */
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

        fun openSettings(context: Context) {
            try {
                context.startActivity(
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
                // Settings unavailable: the in-call dialog already
                // explained the manual path.
            }
        }
    }
}
