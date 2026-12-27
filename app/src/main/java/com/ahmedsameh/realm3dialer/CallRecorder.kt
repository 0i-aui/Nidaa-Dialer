package com.ahmedsameh.realm3dialer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Environment
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Visible, on-device call recorder for Android 10 (API 29) / Realme 3.
 *
 * Cube ACR Helper pattern, in-app (this is a private sideload, not on
 * Google Play, so no separate helper app is needed): recording only
 * starts from the visible in-call button, only while
 * [RecorderAccessibilityService] is enabled by the user, and always
 * with the visible indicator + timer in [InCallActivity]. Never
 * automatic, never silent: both parties must know (Ahmed's rule).
 *
 * Non-system apps do not hold CAPTURE_AUDIO_OUTPUT, so VOICE_CALL
 * usually yields silence; VOICE_RECOGNITION is tried first (the
 * source Cube ACR recommends on Android 10-14), then
 * VOICE_COMMUNICATION, MIC, and VOICE_CALL last. The other party's
 * voice is NOT guaranteed on any device: it depends on the OEM audio
 * HAL, and speaker/Bluetooth routing may lose it entirely.
 */
object CallRecorder {

    data class RecordingFile(
        val file: File,
        val name: String,
        val lastModifiedMillis: Long,
        val sizeBytes: Long
    )

    @Volatile
    var isRecording: Boolean = false
        private set

    @Volatile
    var startElapsedMillis: Long = 0L
        private set

    @Volatile
    var lastError: String? = null
        private set

    @Volatile
    var activeSourceLabel: String? = null
        private set

    private var recorder: MediaRecorder? = null
    private var activeFile: File? = null
    private var audioManager: AudioManager? = null
    private var previousAudioMode: Int? = null

    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun recordingsDir(context: Context): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
            ?: context.filesDir
        return File(base, "Recordings").apply {
            if (!exists()) mkdirs()
        }
    }

    @Synchronized
    fun start(context: Context, number: String?): Boolean {
        if (isRecording) return true
        lastError = null
        if (!hasPermission(context)) {
            lastError = "يلزم منح صلاحية الميكروفون لتسجيل المكالمة."
            return false
        }

        // MODE_IN_COMMUNICATION routes the call audio path the way
        // voice-communication capture expects; restored on stop.
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        audioManager = am
        if (am != null && am.mode != AudioManager.MODE_IN_COMMUNICATION) {
            previousAudioMode = am.mode
            try { am.mode = AudioManager.MODE_IN_COMMUNICATION } catch (_: Exception) {}
        }

        val dir = recordingsDir(context)
        val outFile = File(dir, buildFileName(number, System.currentTimeMillis()))

        val sources = listOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION to "ميكروفون واضح",
            MediaRecorder.AudioSource.VOICE_COMMUNICATION to "ميكروفون المكالمة",
            MediaRecorder.AudioSource.MIC to "الميكروفون",
            MediaRecorder.AudioSource.VOICE_CALL to "خط المكالمة"
        )

        for ((source, label) in sources) {
            val candidate = createRecorder(source, outFile)
            if (candidate != null) {
                recorder = candidate
                activeFile = outFile
                isRecording = true
                startElapsedMillis = SystemClock.elapsedRealtime()
                activeSourceLabel = label
                CallSession.logDiagnostic("recorder started source=$source")
                return true
            }
            if (outFile.exists()) outFile.delete()
        }

        restoreAudioMode()
        lastError = "تعذّر بدء تسجيل المكالمة على هذا الجهاز."
        CallSession.logDiagnostic("recorder failed all audio sources")
        return false
    }

    private fun restoreAudioMode() {
        val prev = previousAudioMode
        previousAudioMode = null
        if (prev != null) {
            try { audioManager?.mode = prev } catch (_: Exception) {}
        }
        audioManager = null
    }

    fun clearError() {
        lastError = null
    }

    private fun createRecorder(audioSource: Int, outFile: File): MediaRecorder? {
        @Suppress("DEPRECATION")
        val mr = MediaRecorder()
        return try {
            mr.setAudioSource(audioSource)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioEncodingBitRate(128_000)
            mr.setAudioSamplingRate(44_100)
            mr.setAudioChannels(1)
            mr.setOutputFile(outFile.absolutePath)
            mr.prepare()
            mr.start()
            mr
        } catch (_: Exception) {
            try {
                mr.reset()
            } catch (_: Exception) {
            }
            try {
                mr.release()
            } catch (_: Exception) {
            }
            null
        }
    }

    @Synchronized
    fun stop(): File? {
        val mr = recorder
        val file = activeFile
        recorder = null
        activeFile = null
        val wasRecording = isRecording
        isRecording = false
        startElapsedMillis = 0L
        activeSourceLabel = null

        if (mr != null) {
            try {
                mr.stop()
            } catch (_: RuntimeException) {
                // Short or failed recording: drop empty/corrupt file.
                if (file != null && file.exists() && file.length() < 1024L) {
                    file.delete()
                }
            } finally {
                try {
                    mr.reset()
                } catch (_: Exception) {
                }
                try {
                    mr.release()
                } catch (_: Exception) {
                }
            }
        }

        restoreAudioMode()
        if (wasRecording) {
            CallSession.logDiagnostic("recorder stopped")
        }
        return if (file != null && file.exists() && file.length() > 0L) file else null
    }

    fun elapsedMillis(): Long =
        if (isRecording && startElapsedMillis > 0L) {
            (SystemClock.elapsedRealtime() - startElapsedMillis).coerceAtLeast(0L)
        } else {
            0L
        }

    fun listRecordings(context: Context): List<RecordingFile> {
        // MODE_IN_COMMUNICATION routes the call audio path the way
        // voice-communication capture expects; restored on stop.
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        audioManager = am
        if (am != null && am.mode != AudioManager.MODE_IN_COMMUNICATION) {
            previousAudioMode = am.mode
            try { am.mode = AudioManager.MODE_IN_COMMUNICATION } catch (_: Exception) {}
        }

        val dir = recordingsDir(context)
        val files = dir.listFiles { f ->
            f.isFile && f.name.endsWith(".m4a", ignoreCase = true) && f.length() > 0L
        } ?: return emptyList()
        return files
            .sortedByDescending { it.lastModified() }
            .map { RecordingFile(it, it.name, it.lastModified(), it.length()) }
    }

    fun readDurationMillis(file: File): Long {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(
                android.media.MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    /** Extracts the phone number (or null if unknown) from a recording filename. */
    internal fun extractNumberFromFileName(fileName: String): String? {
        val stem = fileName.removeSuffix(".m4a").removeSuffix(".M4A")
        if (!stem.startsWith("call_")) return null
        // Format: call_yyyyMMdd_HHmmss_<numberOrUnknown>
        val parts = stem.split('_', limit = 4)
        if (parts.size < 4) return null
        val raw = parts[3]
        return if (raw.isBlank() || raw == "unknown") null else raw
    }

    /** Pure filename builder kept testable without Android APIs. */
    internal fun buildFileName(number: String?, timestampMillis: Long): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
            .format(Date(timestampMillis))
        val safeDigits = number
            ?.filter { it.isDigit() || it == '+' }
            ?.take(20)
            ?.takeIf { it.isNotEmpty() }
            ?: "unknown"
        return "call_${stamp}_${safeDigits}.m4a"
    }

    internal fun formatFileSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.1f MB", mb)
    }
}
