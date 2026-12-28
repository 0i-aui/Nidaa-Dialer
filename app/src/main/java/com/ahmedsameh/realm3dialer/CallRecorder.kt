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
import android.telecom.CallAudioState
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Visible, on-device call recorder tuned for Android 10 / Realme 3 (RMX1821):
 * - Default storage is PRIVATE internal app storage (`context.filesDir/Recordings`).
 * - Legacy files in `getExternalFilesDir/Music/Recordings` remain readable read-only.
 * - Never overwrites an active cellular call's `AudioManager.MODE_IN_CALL`.
 * - Attempts direct telephony sources first (`VOICE_CALL`, dual-track `VOICE_DOWNLINK + MIC`)
 *   at telephony-safe 16 kHz / 8 kHz rates before falling back to acoustic microphone capture
 *   (`AudioPcmRecorder` with high-pass filter + adaptive AGC, or `MediaRecorder`).
 * - Strictly honest: flags `isMicOnlyFallback` whenever direct line capture is blocked by
 *   Android 10, detects silent downlink / silent recording, and never claims both parties
 *   are recorded when only the microphone is available.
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
        val isWav: Boolean get() = name.endsWith(".wav", ignoreCase = true)
    }

    @Volatile var isRecording: Boolean = false
        private set
    @Volatile var startElapsedMillis: Long = 0L
        private set
    @Volatile var lastError: String? = null
        private set
    @Volatile var activeSourceLabel: String? = null
        private set
    @Volatile var activeSourceId: Int = -1
        private set
    @Volatile var isMicOnlyFallback: Boolean = false
        private set
    @Volatile var downlinkSilentWarning: Boolean = false
        private set
    @Volatile var lastPeakAmplitude: Int = 0
        private set
    @Volatile var silenceWarning: Boolean = false
        private set

    private var mediaRecorder: MediaRecorder? = null
    private var pcmRecorder: AudioPcmRecorder? = null
    private var activeIsDualTrackDownlink: Boolean = false
    private var activeFile: File? = null
    private var activeUri: Uri? = null
    private var activeDescriptor: ParcelFileDescriptor? = null
    private var recordingContext: Context? = null
    private var audioManager: AudioManager? = null
    private var previousAudioMode: Int? = null
    private var capturedNonZeroAudio: Boolean = false
    private var capturedNonZeroPrimary: Boolean = false
    private var silenceAlertPosted: Boolean = false
    private var downlinkAlertPosted: Boolean = false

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

    private data class OutputTarget(
        val file: File?,
        val uri: Uri?,
        val descriptor: ParcelFileDescriptor?
    )

    private data class CaptureAttempt(
        val usePcm: Boolean,
        val primarySource: Int,
        val secondarySource: Int?,
        val sampleRate: Int,
        val enableAgc: Boolean,
        val label: String,
        val micOnly: Boolean
    )

    @Synchronized
    fun start(context: Context, number: String?): Boolean {
        if (isRecording) return true
        lastError = null
        silenceWarning = false
        downlinkSilentWarning = false
        isMicOnlyFallback = false
        activeSourceId = -1
        activeIsDualTrackDownlink = false
        lastPeakAmplitude = 0
        capturedNonZeroAudio = false
        capturedNonZeroPrimary = false
        silenceAlertPosted = false
        downlinkAlertPosted = false

        if (!hasPermission(context)) {
            val msg = "يلزم منح صلاحية الميكروفون لتسجيل المكالمة."
            lastError = msg
            CallNotification.postRecordingAlert(context, "تعذّر بدء التسجيل", msg)
            return false
        }

        val timestamp = System.currentTimeMillis()
        val customUri = selectedFolderUri(context)
        val manager = context.getSystemService(AudioManager::class.java)
        val initialMode = manager?.mode
        try {
            audioManager = manager
            // Preserve MODE_IN_CALL during live cellular calls; changing it to
            // MODE_IN_COMMUNICATION breaks MediaTek telephony capture routing.
            if (initialMode == AudioManager.MODE_NORMAL) {
                previousAudioMode = initialMode
                runCatching { manager.mode = AudioManager.MODE_IN_COMMUNICATION }
            } else {
                previousAudioMode = null
            }

            val attempts = listOf(
                // 1) Direct two-way telephony capture (works if ROM/HAL allows it)
                CaptureAttempt(false, MediaRecorder.AudioSource.VOICE_CALL, null, 16_000, false, "الخط المباشر", false),
                CaptureAttempt(false, MediaRecorder.AudioSource.VOICE_CALL, null, 8_000, false, "الخط المباشر", false),
                CaptureAttempt(true, MediaRecorder.AudioSource.VOICE_CALL, null, 16_000, false, "الخط المباشر", false),
                CaptureAttempt(true, MediaRecorder.AudioSource.VOICE_CALL, null, 8_000, false, "الخط المباشر", false),
                // 2) Direct downlink + microphone dual-track mix
                CaptureAttempt(true, MediaRecorder.AudioSource.VOICE_DOWNLINK, MediaRecorder.AudioSource.MIC, 16_000, false, "خط + ميكروفون", false),
                CaptureAttempt(true, MediaRecorder.AudioSource.VOICE_DOWNLINK, MediaRecorder.AudioSource.MIC, 8_000, false, "خط + ميكروفون", false),
                // 3) Honest acoustic fallback: raw mic + high-pass filter + adaptive AGC for speakerphone
                CaptureAttempt(true, MediaRecorder.AudioSource.VOICE_RECOGNITION, null, 16_000, true, "ميكروفون معزّز", true),
                CaptureAttempt(false, MediaRecorder.AudioSource.VOICE_RECOGNITION, null, 16_000, false, "ميكروفون", true),
                CaptureAttempt(false, MediaRecorder.AudioSource.VOICE_COMMUNICATION, null, 16_000, false, "ميكروفون", true),
                CaptureAttempt(false, MediaRecorder.AudioSource.MIC, null, 16_000, false, "ميكروفون", true)
            )

            for (attempt in attempts) {
                val ext = if (attempt.usePcm) "wav" else "m4a"
                val mime = if (attempt.usePcm) "audio/wav" else "audio/mp4"
                val targetName = buildFileName(number, timestamp, ext)
                val target = openOutputTarget(context, customUri, targetName, mime) ?: continue

                val started = if (attempt.usePcm) {
                    val rec = AudioPcmRecorder(
                        context = context.applicationContext,
                        primarySource = attempt.primarySource,
                        secondarySource = attempt.secondarySource,
                        sampleRate = attempt.sampleRate,
                        enableAgc = attempt.enableAgc,
                        targetFile = target.file,
                        targetUri = target.uri,
                        targetDescriptor = target.descriptor
                    )
                    if (rec.start()) {
                        pcmRecorder = rec
                        mediaRecorder = null
                        true
                    } else {
                        false
                    }
                } else {
                    val mr = createMediaRecorder(
                        source = attempt.primarySource,
                        sampleRate = attempt.sampleRate,
                        file = target.file,
                        descriptor = target.descriptor
                    )
                    if (mr != null) {
                        mediaRecorder = mr
                        pcmRecorder = null
                        true
                    } else {
                        false
                    }
                }

                if (started) {
                    activeFile = target.file
                    activeUri = target.uri
                    activeDescriptor = target.descriptor
                    recordingContext = context.applicationContext
                    isRecording = true
                    startElapsedMillis = SystemClock.elapsedRealtime()
                    activeSourceLabel = attempt.label
                    activeSourceId = attempt.primarySource
                    activeIsDualTrackDownlink =
                        attempt.primarySource == MediaRecorder.AudioSource.VOICE_DOWNLINK &&
                            attempt.secondarySource != null
                    isMicOnlyFallback = attempt.micOnly

                    val fmt = if (attempt.usePcm) "wav" else "m4a"
                    CallSession.logDiagnostic(
                        "recorder started source=${attempt.primarySource} fmt=$fmt sr=${attempt.sampleRate} " +
                            "micOnly=${attempt.micOnly} mode=$initialMode internal=${customUri == null}"
                    )

                    if (attempt.micOnly && CallSession.audioState?.route != CallAudioState.ROUTE_SPEAKER) {
                        CallNotification.postRecordingAlert(
                            context,
                            "تسجيل عبر الميكروفون فقط",
                            "نظام Android 10 يمنع تسجيل الخط المباشر — فعّل مكبر الصوت لتسجيل صوت الطرف الآخر."
                        )
                    }
                    return true
                }
                cleanupFailedTarget(context, target)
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

    private fun openOutputTarget(
        context: Context,
        customUri: Uri?,
        fileName: String,
        mimeType: String
    ): OutputTarget? {
        return try {
            if (customUri != null) {
                val tree = DocumentFile.fromTreeUri(context, customUri)
                    ?: return null
                val document = tree.createFile(mimeType, fileName) ?: return null
                val descriptor = context.contentResolver.openFileDescriptor(document.uri, "w")
                    ?: run {
                        runCatching { context.contentResolver.delete(document.uri, null, null) }
                        return null
                    }
                OutputTarget(file = null, uri = document.uri, descriptor = descriptor)
            } else {
                OutputTarget(
                    file = File(recordingsDir(context), fileName),
                    uri = null,
                    descriptor = null
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun cleanupFailedTarget(context: Context, target: OutputTarget) {
        runCatching { target.descriptor?.close() }
        target.file?.takeIf { it.exists() }?.delete()
        target.uri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
    }

    /**
     * Polls live peak amplitude from the active recorder. Surfaces honest warnings
     * if total audio stays silent OR if dual-track VOICE_DOWNLINK returns only zeros.
     */
    @Synchronized
    fun sampleAmplitude(context: Context): Int {
        if (!isRecording) return 0
        val pcm = pcmRecorder
        val mr = mediaRecorder
        val amp = when {
            pcm != null -> (pcm.liveLevel * 32767f).toInt().coerceIn(0, 32767)
            mr != null -> try {
                mr.maxAmplitude.coerceAtLeast(0)
            } catch (_: Exception) {
                0
            }
            else -> return 0
        }
        lastPeakAmplitude = amp

        val prevSilence = silenceWarning
        val prevDownlink = downlinkSilentWarning

        if (amp > 0 || (pcm != null && pcm.peakAmplitude > 0)) {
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

        // Dual-track honesty: if VOICE_DOWNLINK reads zeros while MIC picks up voice, warn user!
        if (pcm != null && activeIsDualTrackDownlink) {
            if (pcm.primaryPeakAmplitude > 0) {
                capturedNonZeroPrimary = true
                downlinkSilentWarning = false
            } else if (!capturedNonZeroPrimary && elapsedMillis() >= SILENCE_WARN_MILLIS) {
                downlinkSilentWarning = true
                if (!downlinkAlertPosted) {
                    downlinkAlertPosted = true
                    CallNotification.postRecordingAlert(
                        context,
                        "صوت الطرف الآخر صامت",
                        "قناة خط المكالمة أعادت صمتًا على هذا الجهاز — فعّل مكبر الصوت لالتقاط الطرفين."
                    )
                }
            }
        }

        if (silenceWarning != prevSilence || downlinkSilentWarning != prevDownlink) {
            CallSession.refreshNotifications()
        }
        return amp
    }

    fun clearError() {
        lastError = null
        silenceWarning = false
        downlinkSilentWarning = false
    }

    private fun createMediaRecorder(
        source: Int,
        sampleRate: Int,
        file: File?,
        descriptor: ParcelFileDescriptor?
    ): MediaRecorder? {
        @Suppress("DEPRECATION") val mr = MediaRecorder()
        return try {
            mr.setAudioSource(source)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioEncodingBitRate(if (sampleRate <= 16_000) 64_000 else 128_000)
            mr.setAudioSamplingRate(sampleRate)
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
        val mr = mediaRecorder
        val pcm = pcmRecorder
        val file = activeFile
        val descriptor = activeDescriptor
        val uri = activeUri
        val ctx = recordingContext
        val hadAudio = capturedNonZeroAudio || (pcm?.peakAmplitude ?: 0) > 0
        val hadSilentDownlink = activeIsDualTrackDownlink &&
            !capturedNonZeroPrimary &&
            (pcm?.primaryPeakAmplitude ?: 0) == 0
        val wasMicFallback = isMicOnlyFallback
        val elapsed = elapsedMillis()

        mediaRecorder = null
        pcmRecorder = null
        activeFile = null
        activeUri = null
        activeDescriptor = null
        activeIsDualTrackDownlink = false
        val wasRecording = isRecording
        isRecording = false
        startElapsedMillis = 0L
        activeSourceLabel = null
        activeSourceId = -1
        isMicOnlyFallback = false
        lastPeakAmplitude = 0
        var stopFailed = false

        if (pcm != null) {
            val wroteData = pcm.stop()
            if (!wroteData) {
                stopFailed = true
                if (file != null && file.exists() && file.length() <= 44L) file.delete()
                if (uri != null) {
                    runCatching { ctx?.contentResolver?.delete(uri, null, null) }
                }
            }
        }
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
        runCatching { descriptor?.close() }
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
        } else if (wasRecording && hadSilentDownlink && elapsed >= SILENCE_WARN_MILLIS) {
            val msg = "تنبيه: تم الحفظ لكن قناة صوت الطرف الآخر كانت صامتة على هذا الجهاز."
            lastError = msg
            downlinkSilentWarning = true
            ctx?.let { CallNotification.postRecordingAlert(it, "صوت الطرف الآخر غير مسجّل", msg) }
        }
        if (wasRecording) {
            CallSession.logDiagnostic(
                "recorder stopped hadAudio=$hadAudio micOnly=$wasMicFallback " +
                    "downlinkSilent=$hadSilentDownlink stopFailed=$stopFailed"
            )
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

    private fun isSupportedRecordingName(name: String?): Boolean =
        name != null && (name.endsWith(".m4a", true) || name.endsWith(".wav", true))

    fun listRecordings(context: Context): List<RecordingFile> {
        val results = mutableListOf<RecordingFile>()
        val customUri = selectedFolderUri(context)
        if (customUri != null) {
            runCatching {
                val tree = DocumentFile.fromTreeUri(context, customUri)
                if (tree != null) {
                    tree.listFiles()
                        .filter { it.isFile && isSupportedRecordingName(it.name) && it.length() > 0L }
                        .forEach {
                            results.add(
                                RecordingFile(null, it.uri, it.name ?: "recording.m4a", it.lastModified(), it.length(), false)
                            )
                        }
                }
            }
        }
        recordingsDir(context)
            .listFiles { f -> f.isFile && isSupportedRecordingName(f.name) && f.length() > 0L }
            ?.forEach {
                results.add(RecordingFile(it, null, it.name, it.lastModified(), it.length(), false))
            }
        legacyExternalRecordingsDir(context)
            ?.listFiles { f -> f.isFile && isSupportedRecordingName(f.name) && f.length() > 0L }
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
        val stem = fileName
            .removeSuffix(".m4a").removeSuffix(".M4A")
            .removeSuffix(".wav").removeSuffix(".WAV")
        if (!stem.startsWith("call_")) return null
        val parts = stem.split('_', limit = 4)
        if (parts.size < 4) return null
        return parts[3].takeIf { it.isNotBlank() && it != "unknown" }
    }

    internal fun buildFileName(number: String?, timestampMillis: Long, ext: String = "m4a"): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(timestampMillis))
        val safeDigits = number?.filter { it.isDigit() || it == '+' }?.take(20)?.takeIf { it.isNotEmpty() } ?: "unknown"
        val safeExt = ext.trimStart('.').lowercase(Locale.US).ifEmpty { "m4a" }
        return "call_${stamp}_${safeDigits}.$safeExt"
    }

    internal fun formatFileSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        return String.format(Locale.US, "%.1f MB", kb / 1024.0)
    }

    private const val SILENCE_WARN_MILLIS = 4000L
}
