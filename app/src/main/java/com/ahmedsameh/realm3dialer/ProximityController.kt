package com.ahmedsameh.realm3dialer

import android.content.Context
import android.os.PowerManager

/**
 * The only proximity behavior in this MVP:
 * - disableProximityScreenOff == true: take no proximity wake lock at all,
 *   so the screen stays on during a call.
 * - otherwise: take PROXIMITY_SCREEN_OFF_WAKE_LOCK for the active call and
 *   release it as soon as the call ends (with a hard 3-hour safety timeout).
 */
class ProximityController(context: Context) {
    private val powerManager =
        context.applicationContext.getSystemService(PowerManager::class.java)
    private var wakeLock: PowerManager.WakeLock? = null

    @Synchronized
    fun applyForActiveCall(disableProximityScreenOff: Boolean) {
        if (disableProximityScreenOff) {
            releaseLocked()
            return
        }
        if (wakeLock?.isHeld == true) return
        val pm = powerManager ?: return
        wakeLock = pm.newWakeLock(
            PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
            "Realme3Dialer:CallProximity"
        ).apply {
            setReferenceCounted(false)
            acquire(MAX_CALL_MILLIS)
        }
    }

    @Synchronized
    fun release() = releaseLocked()

    private fun releaseLocked() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: RuntimeException) {
            // Already released by the system; nothing to do.
        }
        wakeLock = null
    }

    private companion object {
        const val MAX_CALL_MILLIS = 3L * 60L * 60L * 1000L
    }
}
