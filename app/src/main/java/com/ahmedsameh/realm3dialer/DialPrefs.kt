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
     * Last SIM / call-capable account the user picked on the dialpad
     * (Ahmed, Pachat seq 360: a saved default, switchable any time before
     * dialing — never a prompt before every call). Stored as
     * "componentFlattened|accountId"; null means "let the system choose".
     * Only the account key is stored, never a phone number.
     */
    var selectedSimKey: String?
        get() = prefs.getString(KEY_SELECTED_SIM, null)
        set(value) {
            prefs.edit().putString(KEY_SELECTED_SIM, value).apply()
        }

    /**
     * When true, recording starts automatically once a call becomes active
     * (only if RECORD_AUDIO is already granted, always with a visible
     * in-call indicator). Off by default.
     */
    var autoRecordCalls: Boolean
        get() = prefs.getBoolean(KEY_AUTO_RECORD, false)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_RECORD, value).apply()
        }

    /** Persisted Storage Access Framework tree URI for recordings, or null for app storage. */
    var recordingsTreeUri: String?
        get() = prefs.getString(KEY_RECORDINGS_TREE_URI, null)
        set(value) {
            prefs.edit().apply {
                if (value == null) remove(KEY_RECORDINGS_TREE_URI)
                else putString(KEY_RECORDINGS_TREE_URI, value)
            }.apply()
        }

    private companion object {
        const val PREFS_NAME = "dialer_prefs"
        const val KEY_DISABLE_PROXIMITY = "disable_proximity_screen_off"
        const val KEY_SELECTED_SIM = "selected_sim_key"
        const val KEY_AUTO_RECORD = "auto_record_calls"
        const val KEY_RECORDINGS_TREE_URI = "recordings_tree_uri"
    }
}
