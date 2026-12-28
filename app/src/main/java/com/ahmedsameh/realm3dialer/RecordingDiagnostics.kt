package com.ahmedsameh.realm3dialer

import android.app.ActivityManager
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.PowerManager
import android.telecom.CallAudioState
import android.util.Log
import java.util.Locale
import java.util.UUID

/**
 * Structured recording diagnostics for the v1.4.0 Recording Lab and for
 * production recordings. Every line goes to logcat under tag [TAG] and is
 * kept in a small in-memory ring so the Lab screen and the diagnostics
 * report can show/share exactly what the audio HAL reported:
 * START / CFG / ENV / FX / HW / LVL / STOP.
 */
object RecordingDiagnostics {

    const val TAG = "NidaaRec"
    private const val MAX_LINES = 600

    private val lock = Any()
    private val storedLines = mutableListOf<String>()

    @Volatile
    var currentProfile: String? = null

    fun log(line: String) {
        synchronized(lock) {
            storedLines.add(line)
            while (storedLines.size > MAX_LINES) storedLines.removeAt(0)
        }
        Log.i(TAG, line)
    }

    fun tail(count: Int): List<String> = synchronized(lock) { storedLines.takeLast(count) }


    fun clear() {
        synchronized(lock) { storedLines.clear() }
    }

    fun allLines(): List<String> = synchronized(lock) { storedLines.toList() }

    fun shareText(): String {
        val header = "NidaaRec report\n" +
            "device=${Build.MANUFACTURER} ${Build.MODEL} API=${Build.VERSION.SDK_INT}\n" +
            "profile=${currentProfile ?: "-"}\n"
        return header + allLines().joinToString("\n")
    }

    fun modeName(mode: Int): String = when (mode) {
        AudioManager.MODE_NORMAL -> "NORMAL"
        AudioManager.MODE_RINGTONE -> "RINGTONE"
        AudioManager.MODE_IN_CALL -> "IN_CALL"
        AudioManager.MODE_IN_COMMUNICATION -> "IN_COMMUNICATION"
        else -> "UNKNOWN($mode)"
    }

    fun routeName(route: Int?): String = when (route) {
        null -> "none"
        CallAudioState.ROUTE_EARPIECE -> "EARPIECE"
        CallAudioState.ROUTE_SPEAKER -> "SPEAKER"
        CallAudioState.ROUTE_BLUETOOTH -> "BLUETOOTH"
        CallAudioState.ROUTE_WIRED_HEADSET -> "WIRED_HEADSET"
        else -> "UNKNOWN($route)"
    }

    fun sourceName(id: Int): String = when (id) {
        1 -> "MIC"
        2 -> "VOICE_UPLINK"
        3 -> "VOICE_DOWNLINK"
        4 -> "VOICE_CALL"
        6 -> "VOICE_RECOGNITION"
        7 -> "VOICE_COMMUNICATION"
        8 -> "REMOTE_SUBMIX"
        9 -> "UNPROCESSED"
        10 -> "VOICE_PERFORMANCE"
        else -> "UNKNOWN($id)"
    }

    fun channelNames(mask: Int): String = when (mask) {
        AudioFormat.CHANNEL_IN_MONO -> "MONO"
        AudioFormat.CHANNEL_IN_STEREO -> "STEREO"
        else -> "MASK($mask)"
    }

    fun effectName(type: UUID?): String = when (type) {
        AudioEffect.EFFECT_TYPE_AEC -> "AEC"
        AudioEffect.EFFECT_TYPE_NS -> "NS"
        AudioEffect.EFFECT_TYPE_AGC -> "AGC"
        null -> "null"
        else -> type.toString().take(8)
    }

    fun effectNames(types: List<UUID>?): String {
        val names = types.orEmpty().map { effectName(it) }
        return if (names.isEmpty()) "[]" else names.joinToString(",", "[", "]")
    }


    fun lvlLine(tSec: Int, rms: Float, peak: Int, zeroPct: Float, clipped: Int): String =
        String.format(Locale.US, "LVL t=%d rms=%.1f peak=%d zeroPct=%.1f clipped=%d", tSec, rms, peak, zeroPct, clipped)

    fun hwLine(unprocessedProp: String?, micIds: List<String>): String =
        "HW unprocessedProp=${unprocessedProp ?: "null"} activeMics=${micIds.size}:[${micIds.joinToString(",")}]"


    fun stopLine(modeAfterRelease: Int): String =
        "STOP modeAfterRelease=${modeName(modeAfterRelease)}($modeAfterRelease)"

    fun startLine(profile: String, src: Int, reqRate: Int, secondary: Int?): String {
        val base = "START profile=$profile src=${sourceName(src)}($src) reqRate=$reqRate"
        return if (secondary != null) "$base secondary=${sourceName(secondary)}($secondary)" else base
    }

    fun envLineValues(
        mode: Int,
        route: Int?,
        vol: Int,
        volMax: Int,
        a11yEnabled: Boolean,
        a11yConnected: Boolean,
        procImportance: Int,
        screenOn: Boolean
    ): String =
        "ENV mode=${modeName(mode)} route=${routeName(route)} vol=$vol/$volMax " +
            "a11yEnabled=$a11yEnabled a11yConnected=$a11yConnected " +
            "procImportance=$procImportance screenOn=$screenOn"

    fun cfgLine(config: AudioRecordingConfiguration?): String {
        if (config == null) return "CFG config=null"
        val fmt = config.format
        val clientFmt = config.clientFormat
        val device = config.audioDevice
        val deviceText = if (device == null) {
            "null"
        } else {
            val address = device.address.orEmpty().replace(' ', '_').replace(',', '_')
            "${device.id}/${device.type}/$address"
        }
        return "CFG clientSrc=${config.clientAudioSource} src=${config.audioSource} " +
            "clientRate=${clientFmt?.sampleRate} clientCh=${channelNames(clientFmt?.channelMask ?: 0)} " +
            "devRate=${fmt?.sampleRate} devCh=${channelNames(fmt?.channelMask ?: 0)} " +
            "device=$deviceText silenced=${config.isClientSilenced} " +
            "effects=${effectNames(config.effects?.map { it.type })} " +
            "clientEffects=${effectNames(config.clientEffects?.map { it.type })}"
    }

    fun envLine(context: Context): String {
        val am = context.getSystemService(AudioManager::class.java)
        val mode = runCatching { am?.mode ?: -1 }.getOrDefault(-1)
        val vol = runCatching { am?.getStreamVolume(AudioManager.STREAM_VOICE_CALL) ?: -1 }.getOrDefault(-1)
        val volMax = runCatching { am?.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL) ?: -1 }.getOrDefault(-1)
        val importance = runCatching {
            val info = ActivityManager.RunningAppProcessInfo()
            ActivityManager.getMyMemoryState(info)
            info.importance
        }.getOrDefault(-1)
        val screenOn = runCatching {
            context.getSystemService(PowerManager::class.java)?.isInteractive ?: false
        }.getOrDefault(false)
        return envLineValues(
            mode,
            CallSession.audioState?.route,
            vol,
            volMax,
            RecorderAccessibilityService.isEnabled(context),
            RecorderAccessibilityService.isConnected,
            importance,
            screenOn
        )
    }

    fun hwLine(context: Context, recorder: AudioRecord?): String {
        val prop = runCatching {
            context.getSystemService(AudioManager::class.java)
                ?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)
        }.getOrNull()
        val micIds = runCatching {
            recorder?.activeMicrophones?.map { it.id.toString() } ?: emptyList()
        }.getOrDefault(emptyList())
        return hwLine(prop, micIds)
    }

    fun isUnprocessedSupported(context: Context): Boolean = runCatching {
        context.getSystemService(AudioManager::class.java)
            ?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
    }.getOrDefault(false)
}
