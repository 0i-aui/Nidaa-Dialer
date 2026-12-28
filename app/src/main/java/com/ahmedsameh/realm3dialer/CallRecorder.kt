package com.ahmedsameh.realm3dialer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Visible, on-device recorder.
 * - Default storage is PRIVATE internal app storage (`context.filesDir/Recordings`),
 *   not readable by other apps on non-rooted devices.
 * - Legacy files previously written to `getExternalFilesDir/Music/Recordings`
 *   remain readable and are flagged with `isLegacyExternal = true` so nothing
 *   is silently lost while new recordings stay private.
 * - Tracks live `maxAmplitude` so sustained silence raises an honest warning
 *   both in the call screen and as a notification (no fake success states).
 */
object CallRecorder {
    data class RecordingFile(
        val file: File?,
        val uri: Uri?,
        val name: String,
        val lastModifiedMillis: Long,
        val sizeBytes: Long,
        val isLegacyExternal: Boolean = false
    ) {
        val key: String get() = uri?.toString() ?: file?.absolutePath.orEmpty()
    }

    @Volatile var isRecording: Boolean = false
        private set
    @Volatile var startElapsedMillis: Long = 0L
        private set
    @Volatile var lastError: String? = null
        private set
    @Volatile var activeSourceLabel: String? = null
        private set
    @Volatile var lastPeakAmplitude: Int = 0
        private set
    @Volatile var silenceWarning: Boolean = false
        private set

    private var recorder: MediaRecorder? = null
    private var activeFile: File? = null
    private var activeUri: Uri? = null
    private var activeDescriptor: ParcelFileDescriptor? = null
    private var recordingContext: Context? = null
    private var audioManager: AudioManager? = null
    private var previousAudioMode: Int? = null
    private var capturedNonZeroAudio: Boolean = false
    private var silenceAlertPosted: Boolean = false

    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /** Private internal directory — inaccessible to other apps. */
    fun recordingsDir(context: Context): File =
        File(context.filesDir, "Recordings").apply { if (!exists()) mkdirs() }

    /** Legacy external directory checked read-only so older recordings stay reachable. */
    fun legacyExternalRecordingsDir(context: Context): File? {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: return null
        val dir = File(base, "Recordings")
        return if (dir.exists() && dir.isDirectory) dir else null
    }

    fun selectedFolderUri(context: Context): Uri? =
        DialPrefs(context).recordingsTreeUri?.let(Uri::parse)

    fun selectedFolderLabel(context: Context): String =
        if (selectedFolderUri(context) == null) {
            "التخزين الداخلي الخاص (افتراضي ومحمـي)"
        } else {
            "مجلد مخصص (غير مشفّر — انتبه للخصوصية)"
        }

    @Synchronized
    fun start(context: Context, number: String?): Boolean {
        if (isRecording) return true
        lastError = null
        silenceWarning = false
        lastPeakAmplitude = 0
        capturedNonZeroAudio = false
        silenceAlertPosted = false

        if (!hasPermission(context)) {
            val msg = "يلزم منح صلاحية الميكروفون لتسجيل المكالمة."
            lastError = msg
            CallNotification.postRecordingAlert(context, "تعذّر بدء التسجيل", msg)
            return false
        }

        val name = buildFileName(number, System.currentTimeMillis())
        val customUri = selectedFolderUri(context)
        val manager = context.getSystemService(AudioManager::class.java)
        try {
            audioManager = manager
            previousAudioMode = manager?.mode
            runCatching { manager?.mode = AudioManager.MODE_IN_COMMUNICATION }
            val sources = listOf(
                MediaRecorder.AudioSource.VOICE_RECOGNITION to "Voice recognition (software)",
                MediaRecorder.AudioSource.VOICE_COMMUNICATION to "Voice communication (software)",
                MediaRecorder.AudioSource.MIC to "الميكروفون"
            )
            for ((source, label) in sources) {
                var outputFile: File? = null
                var outputUri: Uri? = null
                var descriptor: ParcelFileDescriptor? = null
                try {
                    if (customUri != null) {
                        val tree = DocumentFile.fromTreeUri(context, customUri)
                            ?: throw IllegalStateException("المجلد المحدد غير متاح")
                        val document = tree.createFile("audio/mp4", name)
                            ?: throw IllegalStateException("تعذر إنشاء ملف التسجيل")
                        outputUri = document.uri
                        descriptor = context.contentResolver.openFileDescriptor(outputUri, "w")
                            ?: throw IllegalStateException("تعذر فتح ملف التسجيل")
                    } else {
                        outputFile = File(recordingsDir(context), name)
                    }
                    val candidate = createRecorder(source, outputFile, descriptor)
                    if (candidate != null) {
                        recorder = candidate
                        activeFile = outputFile
                        activeUri = outputUri
                        activeDescriptor = descriptor
                        recordingContext = context.applicationContext
                        isRecording = true
                        startElapsedMillis = SystemClock.elapsedRealtime()
                        activeSourceLabel = label
                        CallSession.logDiagnostic("recorder started source=$source internal=${customUri == null}")
                        return true
                    }
                    descriptor?.close()
                    outputFile?.takeIf { it.exists() }?.delete()
                    outputUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
                } catch (_: Exception) {
                    descriptor?.close()
                    outputFile?.takeIf { it.exists() }?.delete()
                    outputUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
                }
            }
            throw IllegalStateException("تعذّر بدء التسجيل على هذا الجهاز")
        } catch (e: Exception) {
            restoreAudioMode()
            val msg = e.message ?: "تعذّر بدء تسجيل المكالمة على هذا الجهاز."
            lastError = msg
            CallSession.logDiagnostic("recorder start failed: ${e.javaClass.simpleName}")
            CallNotification.postRecordingAlert(context, "فشل تسجيل المكالمة", msg)
            return false
        }
    }

    /**
     * Polls live peak amplitude from MediaRecorder. If audio stays completely
     * silent for >= 4 seconds, surfaces an honest warning in UI + notification.
     */
    @Synchronized
    fun sampleAmplitude(context: Context): Int {
        val mr = recorder ?: return 0
        if (!isRecording) return 0
        val amp = try {
            mr.maxAmplitude.coerceAtLeast(0)
        } catch (_: Exception) {
            0
        }
        lastPeakAmplitude = amp
        val prevWarning = silenceWarning
        if (amp > 0) {
            capturedNonZeroAudio = true
            silenceWarning = false
        } else if (!capturedNonZeroAudio && elapsedMillis() >= SILENCE_WARN_MILLIS) {
            silenceWarning = true
            if (!silenceAlertPosted) {
                silenceAlertPosted = true
                CallNotification.postRecordingAlert(
                    context,
                    "تحذير: لا يُلتقط صوت",
                    "مستوى الصوت في التسجيل صفر — قد لا يُسجَّل صوت الطرف الآخر على هذا الجهاز."
                )
            }
        }
        if (silenceWarning != prevWarning) {
            CallSession.refreshNotifications()
        }
        return amp
    }

    fun clearError() {
        lastError = null
        silenceWarning = false
    }

    private fun createRecorder(source: Int, file: File?, descriptor: ParcelFileDescriptor?): MediaRecorder? {
        @Suppress("DEPRECATION") val mr = MediaRecorder()
        return try {
            mr.setAudioSource(source)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioEncodingBitRate(128_000)
            mr.setAudioSamplingRate(44_100)
            mr.setAudioChannels(1)
            if (descriptor != null) mr.setOutputFile(descriptor.fileDescriptor)
            else mr.setOutputFile(file!!.absolutePath)
            mr.prepare()
            mr.start()
            mr
        } catch (_: Exception) {
            runCatching { mr.reset() }
            runCatching { mr.release() }
            null
        }
    }

    @Synchronized
    fun stop(): File? {
        val mr = recorder
        val file = activeFile
        val descriptor = activeDescriptor
        val uri = activeUri
        val ctx = recordingContext
        val hadAudio = capturedNonZeroAudio
        val elapsed = elapsedMillis()

        recorder = null
        activeFile = null
        activeUri = null
        activeDescriptor = null
        val wasRecording = isRecording
        isRecording = false
        startElapsedMillis = 0L
        activeSourceLabel = null
        lastPeakAmplitude = 0
        var stopFailed = false

        if (mr != null) {
            try {
                mr.stop()
            } catch (_: RuntimeException) {
                stopFailed = true
                if (file != null && file.exists() && file.length() < 1024L) file.delete()
                if (uri != null) {
                    runCatching { ctx?.contentResolver?.delete(uri, null, null) }
                }
            } finally {
                runCatching { mr.reset() }
                runCatching { mr.release() }
            }
        }
        descriptor?.close()
        if (file != null && file.exists() && file.length() == 0L) {
            file.delete()
        }
        restoreAudioMode()
        recordingContext = null

        if (stopFailed) {
            val msg = "تعذّر إنهاء ملف التسجيل؛ قد يكون الملف غير صالح."
            lastError = msg
            ctx?.let { CallNotification.postRecordingAlert(it, "خطأ في حفظ التسجيل", msg) }
        } else if (wasRecording && !hadAudio && elapsed >= SILENCE_WARN_MILLIS) {
            val msg = "تنبيه: تم الحفظ لكن التسجيل صامت تمامًا (صوت صفر). اختبر الملف."
            lastError = msg
            silenceWarning = true
            ctx?.let { CallNotification.postRecordingAlert(it, "التسجيل صامت تمامًا", msg) }
        }
        if (wasRecording) {
            CallSession.logDiagnostic("recorder stopped hadAudio=$hadAudio stopFailed=$stopFailed")
        }
        return if (file != null && file.exists() && file.length() > 0L) file else null
    }

    @Synchronized
    private fun restoreAudioMode() {
        val manager = audioManager
        val mode = previousAudioMode
        if (manager != null && mode != null) {
            runCatching { manager.mode = mode }
        }
        audioManager = null
        previousAudioMode = null
    }

    fun elapsedMillis(): Long = if (isRecording && startElapsedMillis > 0L) {
        (SystemClock.elapsedRealtime() - startElapsedMillis).coerceAtLeast(0L)
    } else 0L

    fun listRecordings(context: Context): List<RecordingFile> {
        val results = mutableListOf<RecordingFile>()
        val customUri = selectedFolderUri(context)
        if (customUri != null) {
            runCatching {
                val tree = DocumentFile.fromTreeUri(context, customUri)
                if (tree != null) {
                    tree.listFiles()
                        .filter { it.isFile && it.name?.endsWith(".m4a", true) == true && it.length() > 0L }
                        .forEach {
                            results.add(
                                RecordingFile(null, it.uri, it.name ?: "recording.m4a", it.lastModified(), it.length(), false)
                            )
                        }
                }
            }
        }
        recordingsDir(context)
            .listFiles { f -> f.isFile && f.name.endsWith(".m4a", true) && f.length() > 0L }
            ?.forEach {
                results.add(RecordingFile(it, null, it.name, it.lastModified(), it.length(), false))
            }
        legacyExternalRecordingsDir(context)
            ?.listFiles { f -> f.isFile && f.name.endsWith(".m4a", true) && f.length() > 0L }
            ?.forEach {
                results.add(RecordingFile(it, null, it.name, it.lastModified(), it.length(), true))
            }
        return results.sortedByDescending { it.lastModifiedMillis }
    }

    fun readDurationMillis(context: Context, recording: RecordingFile): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            if (recording.uri != null) retriever.setDataSource(context, recording.uri)
            else retriever.setDataSource(recording.file!!.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    internal fun extractNumberFromFileName(fileName: String): String? {
        val stem = fileName.removeSuffix(".m4a").removeSuffix(".M4A")
        if (!stem.startsWith("call_")) return null
        val parts = stem.split('_', limit = 4)
        if (parts.size < 4) return null
        return parts[3].takeIf { it.isNotBlank() && it != "unknown" }
    }

    internal fun buildFileName(number: String?, timestampMillis: Long): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(timestampMillis))
        val safeDigits = number?.filter { it.isDigit() || it == '+' }?.take(20)?.takeIf { it.isNotEmpty() } ?: "unknown"
        return "call_${stamp}_${safeDigits}.m4a"
    }

    internal fun formatFileSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        return String.format(Locale.US, "%.1f MB", kb / 1024.0)
    }

    private const val SILENCE_WARN_MILLIS = 4000L
}
