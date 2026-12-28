package com.ahmedsameh.realm3dialer

import android.app.KeyguardManager
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.telecom.Call
import java.util.Locale

/**
 * Privacy-first on-device caller name announcer using Android TextToSpeech.
 * - Strictly OFF by default (`ANNOUNCE_OFF`).
 * - `ANNOUNCE_HEADSET_ONLY`: speaks only when a wired, USB, or Bluetooth
 *   headset is connected, preventing caller identity leaks to bystanders.
 * - `ANNOUNCE_ALWAYS`: requires explicit opt-in after privacy warning.
 * - Skipped when Quiet Incoming mode is enabled.
 */
object CallerAnnouncer {

    private var tts: TextToSpeech? = null
    private var ready = false
    private var pendingPhrase: String? = null

    fun hasPrivateHeadset(context: Context): Boolean {
        val am = context.getSystemService(AudioManager::class.java) ?: return false
        return try {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { device ->
                when (device.type) {
                    AudioDeviceInfo.TYPE_WIRED_HEADSET,
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    AudioDeviceInfo.TYPE_USB_HEADSET,
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> true
                    else -> false
                }
            }
        } catch (_: Exception) {
            false
        }
    }

    fun shouldAnnounce(
        mode: Int,
        quietIncoming: Boolean,
        headsetConnected: Boolean,
        keyguardLocked: Boolean
    ): Boolean {
        if (quietIncoming) return false
        return when (mode) {
            DialPrefs.ANNOUNCE_OFF -> false
            DialPrefs.ANNOUNCE_HEADSET_ONLY -> headsetConnected
            DialPrefs.ANNOUNCE_ALWAYS -> !keyguardLocked || headsetConnected
            else -> false
        }
    }

    fun announceIfAllowed(context: Context, call: Call) {
        val appCtx = context.applicationContext
        val prefs = DialPrefs(appCtx)
        val headset = hasPrivateHeadset(appCtx)
        val locked = appCtx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        if (!shouldAnnounce(prefs.announceCallerMode, prefs.quietIncomingMode, headset, locked)) {
            return
        }
        UiKit.ioExecutor.execute {
            if (call.state != Call.STATE_RINGING) return@execute
            val stillHeadset = hasPrivateHeadset(appCtx)
            val stillLocked = appCtx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
            if (!shouldAnnounce(prefs.announceCallerMode, prefs.quietIncomingMode, stillHeadset, stillLocked)) {
                return@execute
            }
            val number = call.details?.handle?.schemeSpecificPart
            val name = ContactLookup.lookup(appCtx, number).displayName
                ?: call.details?.callerDisplayName?.takeIf { it.isNotBlank() }
            if (call.state != Call.STATE_RINGING) return@execute
            val phrase = when {
                name != null -> "مكالمة من $name"
                !number.isNullOrBlank() -> "مكالمة من رقم ${number.toCharArray().joinToString(" ")}"
                else -> "مكالمة واردة من رقم غير معروف"
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (call.state == Call.STATE_RINGING) {
                    speak(appCtx, phrase)
                }
            }
        }
    }

    private fun speak(appContext: Context, phrase: String) {
        val current = tts
        if (current != null && ready) {
            runCatching { current.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, "caller_announce") }
            return
        }
        pendingPhrase = phrase
        if (current != null) return
        tts = TextToSpeech(appContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) {
                val arabic = Locale("ar")
                val res = tts?.setLanguage(arabic)
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.language = Locale.getDefault()
                }
                pendingPhrase?.let { pending ->
                    pendingPhrase = null
                    runCatching {
                        tts?.speak(pending, TextToSpeech.QUEUE_FLUSH, null, "caller_announce")
                    }
                }
            } else {
                pendingPhrase = null
            }
        }
    }

    fun stop() {
        pendingPhrase = null
        runCatching { tts?.stop() }
    }
}
