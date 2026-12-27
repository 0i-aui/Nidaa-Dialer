package com.ahmedsameh.realm3dialer

import android.content.Context
import android.os.PowerManager
import android.telecom.CallAudioState

/**
 * Pure decision helper for whether the proximity screen-off wake lock should
 * be held right now, kept separate from Android framework calls for unit tests.
 */
object ProximityPolicy {
    fun shouldEngage(
        hasActiveOrDialingCall: Boolean,
        audioRoute: Int?,
        disableProximityScreenOff: Boolean
    ): Boolean {
        if (disableProximityScreenOff) return false
        if (!hasActiveOrDialingCall) return false
        // On speaker, Bluetooth, or wired headset, keep the screen usable
        // instead of blanking it when a hand passes near the sensor.
        // A null route is not proof that the earpiece is active: Telecom can
        // deliver the call before the first audio-state callback.
        return when (audioRoute) {
            CallAudioState.ROUTE_SPEAKER,
            CallAudioState.ROUTE_BLUETOOTH,
            CallAudioState.ROUTE_WIRED_HEADSET,
            null -> false
            else -> true
        }
    }
}

/**
 * Proximity wake-lock controller:
 * - disableProximityScreenOff == true (or non-earpiece route): release any
 *   proximity wake lock so the screen stays on during the call.
 * - otherwise: hold PROXIMITY_SCREEN_OFF_WAKE_LOCK for the active call with
 *   a 3-hour safety timeout, and release with RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY
 *   when the call ends so the screen does not wake against the user's cheek.
 */
class ProximityController(context: Context) {
    private val powerManager =
        context.applicationContext.getSystemService(PowerManager::class.java)
    private var wakeLock: PowerManager.WakeLock? = null

    @Synchronized
    fun applyForActiveCall(disableProximityScreenOff: Boolean) {
        if (disableProximityScreenOff) {
            releaseLocked(waitForNoProximity = false)
            return
        }
        if (wakeLock?.isHeld == true) return
        val pm = powerManager ?: return
        try {
            if (!pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
                return
            }
            wakeLock = pm.newWakeLock(
                PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK,
                "Realme3Dialer:CallProximity"
            ).apply {
                setReferenceCounted(false)
                acquire(MAX_CALL_MILLIS)
            }
        } catch (_: RuntimeException) {
            wakeLock = null
        }
    }

    @Synchronized
    fun release(waitForNoProximity: Boolean = false) =
        releaseLocked(waitForNoProximity)

    private fun releaseLocked(waitForNoProximity: Boolean) {
        val lock = wakeLock
        wakeLock = null
        if (lock == null) return
        try {
            if (lock.isHeld) {
                if (waitForNoProximity) {
                    lock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
                } else {
                    lock.release()
                }
            }
        } catch (_: RuntimeException) {
            // Already released by the system; nothing to do.
        }
    }

    private companion object {
        const val MAX_CALL_MILLIS = 3L * 60L * 60L * 1000L
    }
}
