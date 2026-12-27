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
        set(value) {
            prefs.edit().putBoolean(KEY_DISABLE_PROXIMITY, value).apply()
        }

    /**
     * Last SIM / call-capable account the user picked on the dialpad.
     * Stored as "componentFlattened|accountId"; null means system default.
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

    /**
     * Preferred call recording engine/source profile:
     * AUTO, MR_VOICE_CALL_AMR, MR_VOICE_CALL_AAC, PCM_VOICE_CALL,
     * PCM_DUAL_MIX, PCM_UNPROCESSED, PCM_VOICE_RECOGNITION, PCM_CAMCORDER,
     * MR_VOICE_RECOGNITION, MR_MIC.
     */
    var recordingSourceMode: String
        get() = prefs.getString(KEY_RECORDING_SOURCE_MODE, "AUTO") ?: "AUTO"
        set(value) {
            prefs.edit().putString(KEY_RECORDING_SOURCE_MODE, value).apply()
        }

    /**
     * When true and recording uses an acoustic/microphone source (not direct
     * VOICE_CALL downlink), switches earpiece calls to speakerphone and restores
     * the previous route when recording stops.
     */
    var speakerAssistOnRecord: Boolean
        get() = prefs.getBoolean(KEY_SPEAKER_ASSIST, false)
        set(value) {
            prefs.edit().putBoolean(KEY_SPEAKER_ASSIST, value).apply()
        }

    /**
     * When true alongside [speakerAssistOnRecord], raises STREAM_VOICE_CALL
     * volume to ~90% during speaker-assisted recording and restores it on stop
     * so the microphone picks up the remote party clearly.
     */
    var boostSpeakerVolumeOnRecord: Boolean
        get() = prefs.getBoolean(KEY_BOOST_SPEAKER_VOL, true)
        set(value) {
            prefs.edit().putBoolean(KEY_BOOST_SPEAKER_VOL, value).apply()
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
        const val KEY_RECORDINGS_TREE_URI = "recordings_tree_uri"
    }
}
