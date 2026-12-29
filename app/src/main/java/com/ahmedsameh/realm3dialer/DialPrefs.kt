package com.ahmedsameh.realm3dialer

import android.content.Context

/** Local, on-device preferences only. Nothing here is ever uploaded. */
class DialPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    var disableProximityScreenOff: Boolean
        get() = prefs.getBoolean(KEY_DISABLE_PROXIMITY, false)
        set(value) { prefs.edit().putBoolean(KEY_DISABLE_PROXIMITY, value).apply() }

    var selectedSimKey: String?
        get() = prefs.getString(KEY_SELECTED_SIM, null)
        set(value) { prefs.edit().putString(KEY_SELECTED_SIM, value).apply() }

    /** Auto-recording behavior preserved unchanged (off by default). */
    var autoRecordCalls: Boolean
        get() = prefs.getBoolean(KEY_AUTO_RECORD, false)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_RECORD, value).apply() }

    /** Persisted SAF tree URI for recordings, or null for private internal app storage. */
    var recordingsTreeUri: String?
        get() = prefs.getString(KEY_RECORDINGS_TREE_URI, null)
        set(value) {
            prefs.edit().apply {
                if (value == null) remove(KEY_RECORDINGS_TREE_URI)
                else putString(KEY_RECORDINGS_TREE_URI, value)
            }.apply()
        }

    /** Optional biometric / device-credential lock protecting the recordings list. */
    var lockRecordings: Boolean
        get() = prefs.getBoolean(KEY_LOCK_RECORDINGS, false)
        set(value) { prefs.edit().putBoolean(KEY_LOCK_RECORDINGS, value).apply() }

    /**
     * Caller name announcer privacy mode. Strictly OFF by default to prevent
     * leaking caller identity to people nearby.
     */
    var announceCallerMode: Int
        get() = prefs.getInt(KEY_ANNOUNCE_CALLER_MODE, ANNOUNCE_OFF)
        set(value) { prefs.edit().putInt(KEY_ANNOUNCE_CALLER_MODE, value).apply() }

    /** Accent theme preset (0=Sapphire, 1=Emerald, 2=Indigo, 3=Amber). */
    var accentTheme: Int
        get() = prefs.getInt(KEY_ACCENT_THEME, THEME_SAPPHIRE)
        set(value) { prefs.edit().putInt(KEY_ACCENT_THEME, value).apply() }

    /** Built-in soft DND hint for incoming call announcer / vibrations. */
    var quietIncomingMode: Boolean
        get() = prefs.getBoolean(KEY_QUIET_INCOMING, false)
        set(value) { prefs.edit().putBoolean(KEY_QUIET_INCOMING, value).apply() }

    /** Swipe direction preference (true = right to answer, false = left to answer). */
    var swipeRightToAnswer: Boolean
        get() = prefs.getBoolean(KEY_SWIPE_RIGHT_ANSWER, true)
        set(value) { prefs.edit().putBoolean(KEY_SWIPE_RIGHT_ANSWER, value).apply() }

    /**
     * When enabled and the screen is unlocked, incoming calls arrive as a
     * heads-up banner notification (Answer / Decline) instead of forcing a
     * full-screen activity over games or videos. Locked-screen calls still
     * use full-screen intent.
     */
    var incomingHeadsUpOnly: Boolean
        get() = prefs.getBoolean(KEY_INCOMING_HEADS_UP_ONLY, false)
        set(value) { prefs.edit().putBoolean(KEY_INCOMING_HEADS_UP_ONLY, value).apply() }

    /** Opt-in flag for RecorderAccessibilityService window-package hints (strictly off by default). */
    var cubeHelperModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_CUBE_HELPER_MODE, false)
        set(value) { prefs.edit().putBoolean(KEY_CUBE_HELPER_MODE, value).apply() }

    /**
     * When recording falls back to the microphone, automatically switch the
     * call to speakerphone so the other party is picked up acoustically.
     * Off by default: it changes the call audio route and can be overheard.
     */
    var autoSpeakerOnRecord: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SPEAKER_ON_RECORD, false)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_SPEAKER_ON_RECORD, value).apply() }

    /**
     * When the dialpad opens and the clipboard holds a phone-like number,
     * show a tappable "paste" suggestion pill. On by default; the clipboard
     * is only read in the foreground while the dialpad is visible, nothing
     * is pasted automatically, and its contents are never logged or stored.
     */
    var clipboardSuggestionEnabled: Boolean
        get() = prefs.getBoolean(KEY_CLIPBOARD_SUGGESTION, true)
        set(value) { prefs.edit().putBoolean(KEY_CLIPBOARD_SUGGESTION, value).apply() }

    /** Dialpad shape: classic grid (default) or analog rotary disc. */
    var dialStyle: Int
        get() = prefs.getInt(KEY_DIAL_STYLE, DIAL_STYLE_CLASSIC)
        set(value) { prefs.edit().putInt(KEY_DIAL_STYLE, value).apply() }

    var dialStyleAnalog: Boolean
        get() = dialStyle == DIAL_STYLE_ANALOG
        set(value) { dialStyle = if (value) DIAL_STYLE_ANALOG else DIAL_STYLE_CLASSIC }

    /**
     * Synthesized keypad sounds: rotary movement clicks and one DTMF tone
     * per accepted key, in both dialpad styles. On by default; backups
     * written before this key existed import as on. The player also stays
     * completely silent whenever the system ringer mode is not normal.
     */
    var dialSoundsEnabled: Boolean
        get() = prefs.getBoolean(KEY_DIAL_SOUNDS, true)
        set(value) { prefs.edit().putBoolean(KEY_DIAL_SOUNDS, value).apply() }

    /** Cube-style 3D tactile contact cards in the Contacts tab (paired with Analog theme). */
    var contactsCubeStyle: Boolean
        get() = prefs.getBoolean(KEY_CONTACTS_CUBE_STYLE, false)
        set(value) { prefs.edit().putBoolean(KEY_CONTACTS_CUBE_STYLE, value).apply() }

    /**
     * Local recording auto-cleanup policy in days: 0 keeps recordings until
     * manually deleted; 7 / 30 / 90 prunes older files after each call ends.
     */
    var recordingRetentionDays: Int
        get() = prefs.getInt(KEY_RECORDING_RETENTION_DAYS, 0)
            .let { if (it in CallRecorder.RETENTION_OPTIONS) it else 0 }
        set(value) {
            val safe = if (value in CallRecorder.RETENTION_OPTIONS) value else 0
            prefs.edit().putInt(KEY_RECORDING_RETENTION_DAYS, safe).apply()
        }

    /** Camera torch flash alert on incoming ringing calls (off by default). */
    var flashOnIncomingCall: Boolean
        get() = prefs.getBoolean(KEY_FLASH_ON_INCOMING, false)
        set(value) { prefs.edit().putBoolean(KEY_FLASH_ON_INCOMING, value).apply() }

    /** Reads incoming notifications aloud in Egyptian Arabic via NotificationListenerService (off by default). */
    var readNotificationsEnabled: Boolean
        get() = prefs.getBoolean(KEY_READ_NOTIFICATIONS, false)
        set(value) { prefs.edit().putBoolean(KEY_READ_NOTIFICATIONS, value).apply() }

    /** Skips reading notifications aloud when ringer is silent or vibrate (unless headset connected). */
    var readNotificationsRespectSilent: Boolean
        get() = prefs.getBoolean(KEY_READ_NOTIFICATIONS_RESPECT_SILENT, true)
        set(value) { prefs.edit().putBoolean(KEY_READ_NOTIFICATIONS_RESPECT_SILENT, value).apply() }

    /** Hides notification text/content while the lock screen is active without a headset. */
    var readNotificationsHideOnLockScreen: Boolean
        get() = prefs.getBoolean(KEY_READ_NOTIFICATIONS_HIDE_LOCK, true)
        set(value) { prefs.edit().putBoolean(KEY_READ_NOTIFICATIONS_HIDE_LOCK, value).apply() }

    /** Exportable snapshot of safe non-sensitive preferences (no phone numbers). */
    fun exportMap(): Map<String, String> = mapOf(
        KEY_DISABLE_PROXIMITY to disableProximityScreenOff.toString(),
        KEY_LOCK_RECORDINGS to lockRecordings.toString(),
        KEY_ANNOUNCE_CALLER_MODE to announceCallerMode.toString(),
        KEY_ACCENT_THEME to accentTheme.toString(),
        KEY_QUIET_INCOMING to quietIncomingMode.toString(),
        KEY_SWIPE_RIGHT_ANSWER to swipeRightToAnswer.toString(),
        KEY_INCOMING_HEADS_UP_ONLY to incomingHeadsUpOnly.toString(),
        KEY_AUTO_RECORD to autoRecordCalls.toString(),
        KEY_CUBE_HELPER_MODE to cubeHelperModeEnabled.toString(),
        KEY_AUTO_SPEAKER_ON_RECORD to autoSpeakerOnRecord.toString(),
        KEY_CLIPBOARD_SUGGESTION to clipboardSuggestionEnabled.toString(),
        KEY_DIAL_STYLE to dialStyle.toString(),
        KEY_DIAL_SOUNDS to dialSoundsEnabled.toString(),
        KEY_CONTACTS_CUBE_STYLE to contactsCubeStyle.toString(),
        KEY_RECORDING_RETENTION_DAYS to recordingRetentionDays.toString(),
        KEY_FLASH_ON_INCOMING to flashOnIncomingCall.toString(),
        KEY_READ_NOTIFICATIONS to readNotificationsEnabled.toString(),
        KEY_READ_NOTIFICATIONS_RESPECT_SILENT to readNotificationsRespectSilent.toString(),
        KEY_READ_NOTIFICATIONS_HIDE_LOCK to readNotificationsHideOnLockScreen.toString()
    )

    fun importMap(values: Map<String, String>) {
        val editor = prefs.edit()
        values[KEY_DISABLE_PROXIMITY]?.toBooleanStrictOrNull()?.let {
            editor.putBoolean(KEY_DISABLE_PROXIMITY, it)
        }
        values[KEY_LOCK_RECORDINGS]?.toBooleanStrictOrNull()?.let {
            editor.putBoolean(KEY_LOCK_RECORDINGS, it)
        }
        values[KEY_ANNOUNCE_CALLER_MODE]?.toIntOrNull()?.takeIf { it in 0..2 }?.let {
            editor.putInt(KEY_ANNOUNCE_CALLER_MODE, it)
        }
        values[KEY_ACCENT_THEME]?.toIntOrNull()?.takeIf { it in 0..3 }?.let {
            editor.putInt(KEY_ACCENT_THEME, it)
        }
        values[KEY_QUIET_INCOMING]?.toBooleanStrictOrNull()?.let {
            editor.putBoolean(KEY_QUIET_INCOMING, it)
        }
        values[KEY_SWIPE_RIGHT_ANSWER]?.toBooleanStrictOrNull()?.let {
            editor.putBoolean(KEY_SWIPE_RIGHT_ANSWER, it)
        }
        values[KEY_INCOMING_HEADS_UP_ONLY]?.toBooleanStrictOrNull()?.let {
            editor.putBoolean(KEY_INCOMING_HEADS_UP_ONLY, it)
        }
        values[KEY_AUTO_RECORD]?.toBooleanStrictOrNull()?.let {
            editor.putBoolean(KEY_AUTO_RECORD, it)
        }
        values[KEY_CUBE_HELPER_MODE]?.toBooleanStrictOrNull()?.let {
            editor.putBoolean(KEY_CUBE_HELPER_MODE, it)
        }
        values[KEY_AUTO_SPEAKER_ON_RECORD]?.toBooleanStrictOrNull()?.let {
            editor.putBoolean(KEY_AUTO_SPEAKER_ON_RECORD, it)
        }
        values[KEY_CLIPBOARD_SUGGESTION]?.toBooleanStrictOrNull()?.let {
            editor.putBoolean(KEY_CLIPBOARD_SUGGESTION, it)
        }
        values[KEY_DIAL_STYLE]?.toIntOrNull()?.takeIf { it in 0..1 }?.let {
            editor.putInt(KEY_DIAL_STYLE, it)
        }
        values[KEY_DIAL_SOUNDS]?.toBooleanStrictOrNull()?.let {
            editor.putBoolean(KEY_DIAL_SOUNDS, it)
        }
        values[KEY_CONTACTS_CUBE_STYLE]?.toBooleanStrictOrNull()?.let {
            editor.putBoolean(KEY_CONTACTS_CUBE_STYLE, it)
        }
        values[KEY_RECORDING_RETENTION_DAYS]?.toIntOrNull()
            ?.takeIf { it in CallRecorder.RETENTION_OPTIONS }?.let {
                editor.putInt(KEY_RECORDING_RETENTION_DAYS, it)
            }
        values[KEY_FLASH_ON_INCOMING]?.toBooleanStrictOrNull()?.let {
            editor.putBoolean(KEY_FLASH_ON_INCOMING, it)
        }
        values[KEY_READ_NOTIFICATIONS]?.toBooleanStrictOrNull()?.let {
            editor.putBoolean(KEY_READ_NOTIFICATIONS, it)
        }
        values[KEY_READ_NOTIFICATIONS_RESPECT_SILENT]?.toBooleanStrictOrNull()?.let {
            editor.putBoolean(KEY_READ_NOTIFICATIONS_RESPECT_SILENT, it)
        }
        values[KEY_READ_NOTIFICATIONS_HIDE_LOCK]?.toBooleanStrictOrNull()?.let {
            editor.putBoolean(KEY_READ_NOTIFICATIONS_HIDE_LOCK, it)
        }
        editor.apply()
    }

    companion object {
        const val ANNOUNCE_OFF = 0
        const val ANNOUNCE_HEADSET_ONLY = 1
        const val ANNOUNCE_ALWAYS = 2

        const val DIAL_STYLE_CLASSIC = 0
        const val DIAL_STYLE_ANALOG = 1

        const val THEME_SAPPHIRE = 0
        const val THEME_EMERALD = 1
        const val THEME_INDIGO = 2
        const val THEME_AMBER = 3

        private const val PREFS_NAME = "dialer_prefs"
        private const val KEY_DISABLE_PROXIMITY = "disable_proximity_screen_off"
        private const val KEY_SELECTED_SIM = "selected_sim_key"
        private const val KEY_AUTO_RECORD = "auto_record_calls"
        private const val KEY_RECORDINGS_TREE_URI = "recordings_tree_uri"
        private const val KEY_LOCK_RECORDINGS = "lock_recordings"
        private const val KEY_ANNOUNCE_CALLER_MODE = "announce_caller_mode"
        private const val KEY_ACCENT_THEME = "accent_theme"
        private const val KEY_QUIET_INCOMING = "quiet_incoming_mode"
        private const val KEY_SWIPE_RIGHT_ANSWER = "swipe_right_to_answer"
        private const val KEY_INCOMING_HEADS_UP_ONLY = "incoming_heads_up_only"
        private const val KEY_CUBE_HELPER_MODE = "cube_helper_mode_enabled"
        private const val KEY_AUTO_SPEAKER_ON_RECORD = "auto_speaker_on_record"
        private const val KEY_CLIPBOARD_SUGGESTION = "clipboard_suggestion_enabled"
        private const val KEY_DIAL_STYLE = "dial_style"
        private const val KEY_DIAL_SOUNDS = "dial_sounds_enabled"
        private const val KEY_CONTACTS_CUBE_STYLE = "contacts_cube_style"
        private const val KEY_RECORDING_RETENTION_DAYS = "recording_retention_days"
        private const val KEY_FLASH_ON_INCOMING = "flash_on_incoming_call"
        private const val KEY_READ_NOTIFICATIONS = "read_notifications_enabled"
        private const val KEY_READ_NOTIFICATIONS_RESPECT_SILENT = "read_notifications_respect_silent"
        private const val KEY_READ_NOTIFICATIONS_HIDE_LOCK = "read_notifications_hide_lock"
    }
}
