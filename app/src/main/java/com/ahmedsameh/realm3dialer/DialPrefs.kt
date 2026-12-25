package com.ahmedsameh.realm3dialer

import android.content.Context

/** Local, on-device preferences only. Nothing here is ever uploaded. */
class DialPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    /**
     * When true, proximity screen-off for calls is deliberately disabled:
     * the app must not take PROXIMITY_SCREEN_OFF_WAKE_LOCK and the screen
     * stays on during a call.
     */
    var disableProximityScreenOff: Boolean
        get() = prefs.getBoolean(KEY_DISABLE_PROXIMITY, false)
        set(value) {
            prefs.edit().putBoolean(KEY_DISABLE_PROXIMITY, value).apply()
        }

    /**
     * Legacy experimental-recording preference. Recording has no UI and
     * no code in this revision (Pachat seq 288); MainActivity clears this
     * on launch and nothing reads it to start a recording.
     */
    var experimentalRecordingEnabled: Boolean
        get() = prefs.getBoolean(KEY_RECORDING, false)
        set(value) {
            prefs.edit().putBoolean(KEY_RECORDING, value).apply()
        }

    private companion object {
        const val PREFS_NAME = "dialer_prefs"
        const val KEY_DISABLE_PROXIMITY = "disable_proximity_screen_off"
        const val KEY_RECORDING = "experimental_recording_enabled"
    }
}
