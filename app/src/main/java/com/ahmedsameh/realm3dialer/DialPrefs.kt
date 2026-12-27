package com.ahmedsameh.realm3dialer

import android.content.Context

/** Local, on-device preferences only. Tuned for Realme 3 (Android 10 / Realme UI 1.0). */
class DialPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    /**
     * Defaults to TRUE because this build targets Realme 3 devices with a
     * faulty proximity sensor so the screen never goes black during calls.
     */
    var disableProximityScreenOff: Boolean
        get() = prefs.getBoolean(KEY_DISABLE_PROXIMITY, true)
        set(value) { prefs.edit().putBoolean(KEY_DISABLE_PROXIMITY, value).apply() }

    /**
     * Last SIM / call-capable account the user picked on the dialpad.
     * Stored as "componentFlattened|accountId"; null means system default.
     */
    var selectedSimKey: String?
        get() = prefs.getString(KEY_SELECTED_SIM, null)
        set(value) { prefs.edit().putString(KEY_SELECTED_SIM, value).apply() }

    /**
     * When true, recording starts automatically once a call becomes active
     * (only if RECORD_AUDIO is already granted, always with a visible
     * in-call indicator). Off by default.
     */
    var autoRecordCalls: Boolean
        get() = prefs.getBoolean(KEY_AUTO_RECORD, false)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_RECORD, value).apply() }

    /** Preferred call recording engine/source profile. */
    var recordingSourceMode: String
        get() = prefs.getString(KEY_RECORDING_SOURCE_MODE, "AUTO") ?: "AUTO"
        set(value) { prefs.edit().putString(KEY_RECORDING_SOURCE_MODE, value).apply() }

    /**
     * When true and recording uses an acoustic/microphone source (not direct
     * VOICE_CALL downlink), switches earpiece calls to speakerphone and restores
     * the previous route when recording stops.
     */
    var speakerAssistOnRecord: Boolean
        get() = prefs.getBoolean(KEY_SPEAKER_ASSIST, false)
        set(value) { prefs.edit().putBoolean(KEY_SPEAKER_ASSIST, value).apply() }

    /**
     * When true alongside [speakerAssistOnRecord], raises STREAM_VOICE_CALL
     * volume to ~90% during speaker-assisted recording and restores it on stop
     * so the microphone picks up the remote party clearly.
     */
    var boostSpeakerVolumeOnRecord: Boolean
        get() = prefs.getBoolean(KEY_BOOST_SPEAKER_VOL, true)
        set(value) { prefs.edit().putBoolean(KEY_BOOST_SPEAKER_VOL, value).apply() }

    /**
     * Cube ACR Helper-style App Connector mode: uses the optional Accessibility
     * service as a lightweight call/VoIP state bridge and unlocks smart silent-line
     * fallback during active calls. Off by default until the user opts in.
     */
    var cubeHelperModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_CUBE_HELPER_MODE, false)
        set(value) { prefs.edit().putBoolean(KEY_CUBE_HELPER_MODE, value).apply() }

    /**
     * When Cube ACR-style helper mode is enabled and direct VOICE_CALL delivers
     * zero signal after 3.5 seconds, automatically restart on PCM VOICE_RECOGNITION + AGC.
     */
    var cubeAutoSwitchOnSilence: Boolean
        get() = prefs.getBoolean(KEY_CUBE_AUTO_FALLBACK, true)
        set(value) { prefs.edit().putBoolean(KEY_CUBE_AUTO_FALLBACK, value).apply() }

    /** Offline Egyptian Arabic caller name announcement via TextToSpeech. */
    var announceCallerEnabled: Boolean
        get() = prefs.getBoolean(KEY_ANNOUNCE_ENABLED, false)
        set(value) { prefs.edit().putBoolean(KEY_ANNOUNCE_ENABLED, value).apply() }

    var announceCallerUnknown: Boolean
        get() = prefs.getBoolean(KEY_ANNOUNCE_UNKNOWN, true)
        set(value) { prefs.edit().putBoolean(KEY_ANNOUNCE_UNKNOWN, value).apply() }

    var announceRespectSilent: Boolean
        get() = prefs.getBoolean(KEY_ANNOUNCE_RESPECT_SILENT, true)
        set(value) { prefs.edit().putBoolean(KEY_ANNOUNCE_RESPECT_SILENT, value).apply() }

    var announceHideOnLockScreen: Boolean
        get() = prefs.getBoolean(KEY_ANNOUNCE_HIDE_LOCKED, true)
        set(value) { prefs.edit().putBoolean(KEY_ANNOUNCE_HIDE_LOCKED, value).apply() }

    var announceRepeatCount: Int
        get() = prefs.getInt(KEY_ANNOUNCE_REPEAT, 2).coerceIn(1, 3)
        set(value) { prefs.edit().putInt(KEY_ANNOUNCE_REPEAT, value.coerceIn(1, 3)).apply() }

    /** Favorite numbers saved locally by normalized digit string. */
    var favoriteNumbers: Set<String>
        get() = prefs.getStringSet(KEY_FAVORITES, emptySet())?.toSet() ?: emptySet()
        set(value) { prefs.edit().putStringSet(KEY_FAVORITES, value).apply() }

    fun toggleFavorite(number: String): Boolean {
        val norm = T9Search.normalizeDigits(number)
        if (norm.isEmpty()) return false
        val current = favoriteNumbers.toMutableSet()
        val added = if (current.contains(norm)) {
            current.remove(norm)
            false
        } else {
            current.add(norm)
            true
        }
        favoriteNumbers = current
        return added
    }

    fun isFavorite(number: String): Boolean {
        val norm = T9Search.normalizeDigits(number)
        return norm.isNotEmpty() && favoriteNumbers.contains(norm)
    }

    /** Speed-dial slot ('1'..'9') mapped to a raw dialable phone number. */
    fun getSpeedDial(digit: Char): String? =
        prefs.getString("speed_dial_$digit", null)?.takeIf { it.isNotBlank() }

    fun setSpeedDial(digit: Char, number: String?) {
        prefs.edit().apply {
            if (number.isNullOrBlank()) remove("speed_dial_$digit")
            else putString("speed_dial_$digit", number)
        }.apply()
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
        const val KEY_RECORDING_SOURCE_MODE = "recording_source_mode"
        const val KEY_SPEAKER_ASSIST = "speaker_assist_on_record"
        const val KEY_BOOST_SPEAKER_VOL = "boost_speaker_volume_on_record"
        const val KEY_CUBE_HELPER_MODE = "cube_helper_mode_enabled"
        const val KEY_CUBE_AUTO_FALLBACK = "cube_auto_switch_on_silence"
        const val KEY_ANNOUNCE_ENABLED = "announce_caller_enabled"
        const val KEY_ANNOUNCE_UNKNOWN = "announce_caller_unknown"
        const val KEY_ANNOUNCE_RESPECT_SILENT = "announce_respect_silent"
        const val KEY_ANNOUNCE_HIDE_LOCKED = "announce_hide_on_lock"
        const val KEY_ANNOUNCE_REPEAT = "announce_repeat_count"
        const val KEY_FAVORITES = "favorite_numbers"
        const val KEY_RECORDINGS_TREE_URI = "recordings_tree_uri"
    }
}
