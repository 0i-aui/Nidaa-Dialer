package com.ahmedsameh.realm3dialer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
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
 * Multi-engine call recorder tailored for Realme 3 (Android 10 / Realme UI 1.0 / MediaTek MT6771):
 * - MediaRecorder AAC (.m4a), AMR_WB 16 kHz (.3gp), AMR_NB 8 kHz (.3gp)
 * - AudioRecord raw PCM WAV (.wav) with optional dual-track VOICE_DOWNLINK+MIC mixing,
 *   120 Hz high-pass filter, adaptive software AGC (boosts quiet remote speech up to ~4.8x),
 *   and soft-limiter clipping protection
 * - Zero interference with Telecom's MODE_IN_CALL cellular audio routing
 * - Real-time RMS level meter (0f..1f) and peak amplitude tracking
 * - Built-in compatibility prober to detect which AudioSource delivers non-zero audio
 */
object CallRecorder {

    enum class SourceMode(val key: String, val label: String, val detail: String) {
        AUTO(
            "AUTO",
            "تلقائي ذكي — Realme 3 (موصى به)",
            "يجرّب VOICE_CALL (AAC / AMR_WB / AMR_NB / PCM) أولًا، ثم محركات PCM قليلة العزل مع تعزيز تلقائي للصوت."
        ),
        MR_VOICE_CALL_AMR(
            "MR_VOICE_CALL_AMR",
            "MediaTek VOICE_CALL • 3GP (AMR)",
            "أكثر صيغة توافقًا مع شرائح MediaTek (8kHz AMR_NB / 16kHz AMR_WB) إن سمح النظام."
        ),
        MR_VOICE_CALL_AAC(
            "MR_VOICE_CALL_AAC",
            "VOICE_CALL • M4A (AAC 16kHz)",
            "جودة عالية مباشرة من خط المكالمة إذا كان النظام يسمح بالوصول إليه."
        ),
        PCM_VOICE_CALL(
            "PCM_VOICE_CALL",
            "AudioRecord VOICE_CALL • WAV",
            "التقاط خام PCM مباشر للطرفين بتردد 16kHz أو 8kHz مع مؤشر مستوى صوت فوري."
        ),
        PCM_DUAL_MIX(
            "PCM_DUAL_MIX",
            "دمج مزدوج DOWNLINK + MIC • WAV",
            "يدمج قناة صوت الطرف الآخر مع الميكروفون برمجيًا (يعمل إن سمح النظام بـ DOWNLINK)."
        ),
        PCM_VOICE_RECOGNITION(
            "PCM_VOICE_RECOGNITION",
            "PCM تعرّف صوتي + تعزيز AGC • WAV",
            "الأفضل مع المكبر: عزل صدى منخفض + تضخيم ذكي يرفع صوت الطرف الآخر بوضوح."
        ),
        PCM_UNPROCESSED(
            "PCM_UNPROCESSED",
            "PCM خام بدون عزل + تعزيز AGC • WAV",
            "يلغي معالجة إلغاء الصدى لالتقاط صوت السماعة/المكبر بأكبر قدر ممكن من التفاصيل."
        ),
        PCM_CAMCORDER(
            "PCM_CAMCORDER",
            "PCM ميكروفون واسع + تعزيز AGC • WAV",
            "يلتقط الصوت المحيط بشكل أوسع ومناسب مع تشغيل المكبر."
        ),
        MR_VOICE_RECOGNITION(
            "MR_VOICE_RECOGNITION",
            "MediaRecorder تعرّف صوتي • M4A",
            "تسجيل مضغوط بحجم صغير باستخدام مصدر VOICE_RECOGNITION."
        ),
        MR_MIC(
            "MR_MIC",
            "الميكروفون الأساسي • M4A",
            "تسجيل مباشر من الميكروفون العادي (حجم صغير)."
        );

        companion object {
            fun fromKey(key: String?): SourceMode = when (key) {
                "VOICE_CALL" -> MR_VOICE_CALL_AMR
                "VOICE_RECOGNITION" -> PCM_VOICE_RECOGNITION
                "CAMCORDER" -> PCM_CAMCORDER
                "MIC" -> MR_MIC
                "VOICE_COMMUNICATION" -> MR_VOICE_RECOGNITION
                else -> values().firstOrNull { it.key == key } ?: AUTO
            }
        }
    }

    data class RecordingFile(
        val file: File?,
        val uri: Uri?,
        val name: String,
        val lastModifiedMillis: Long,
        val sizeBytes: Long
    ) {
        val key: String get() = uri?.toString() ?: file?.absolutePath.orEmpty()
    }

    private sealed class EngineSpec(
        val label: String,
        val ext: String,
        val mimeType: String,
        val isDirectCallLine: Boolean
    ) {
        class MediaRec(
            label: String,
            val audioSource: Int,
            val outputFormat: Int,
            val audioEncoder: Int,
            val sampleRate: Int,
            val bitRate: Int,
            ext: String,
            mimeType: String,
            isDirectCallLine: Boolean
        ) : EngineSpec(label, ext, mimeType, isDirectCallLine)

        class PcmWav(
            label: String,
            val primarySource: Int,
            val secondarySource: Int?,
            val sampleRate: Int,
            val enableAgc: Boolean,
            isDirectCallLine: Boolean
        ) : EngineSpec(label, "wav", "audio/wav", isDirectCallLine)
    }

    @Volatile var isRecording: Boolean = false
        private set
    @Volatile var isPaused: Boolean = false
        private set
    @Volatile var startElapsedMillis: Long = 0L
        private set
    @Volatile var pausedAccumulatedMillis: Long = 0L
        private set
    @Volatile var pausedAtElapsedMillis: Long = 0L
        private set
    @Volatile var lastError: String? = null
        private set
    @Volatile var activeSourceLabel: String? = null
        private set
    @Volatile var activeFormatLabel: String? = null
        private set
    @Volatile var isDirectCallSource: Boolean = false
        private set
    @Volatile var peakAmplitude: Int = 0
        private set
    @Volatile var lastLiveLevel: Float = 0f
        private set

    private var recorder: MediaRecorder? = null
    private var pcmRecorder: AudioPcmRecorder? = null
    private var activeFile: File? = null
    private var activeUri: Uri? = null
    private var activeDescriptor: ParcelFileDescriptor? = null
    private var recordingContext: Context? = null

    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun recordingsDir(context: Context): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir
        return File(base, "Recordings").apply { if (!exists()) mkdirs() }
    }

    fun selectedFolderUri(context: Context): Uri? =
        DialPrefs(context).recordingsTreeUri?.let(Uri::parse)

    fun selectedFolderLabel(context: Context): String =
        if (selectedFolderUri(context) == null) "مجلد التطبيق (افتراضي)" else "مجلد مخصص اختاره المستخدم"

    fun mimeTypeFor(fileName: String): String = when {
        fileName.endsWith(".wav", ignoreCase = true) -> "audio/wav"
        fileName.endsWith(".3gp", ignoreCase = true) -> "audio/3gpp"
        else -> "audio/mp4"
    }

    private fun candidatesFor(mode: SourceMode): List<EngineSpec> {
        val mrVoiceCallAac = EngineSpec.MediaRec(
            label = "صوت المكالمة (AAC)",
            audioSource = MediaRecorder.AudioSource.VOICE_CALL,
            outputFormat = MediaRecorder.OutputFormat.MPEG_4,
            audioEncoder = MediaRecorder.AudioEncoder.AAC,
            sampleRate = 16_000,
            bitRate = 64_000,
            ext = "m4a",
            mimeType = "audio/mp4",
            isDirectCallLine = true
        )
        val mrVoiceCallAmrWb = EngineSpec.MediaRec(
            label = "صوت المكالمة (AMR-WB)",
            audioSource = MediaRecorder.AudioSource.VOICE_CALL,
            outputFormat = MediaRecorder.OutputFormat.AMR_WB,
            audioEncoder = MediaRecorder.AudioEncoder.AMR_WB,
            sampleRate = 16_000,
            bitRate = 23_850,
            ext = "3gp",
            mimeType = "audio/3gpp",
            isDirectCallLine = true
        )
        val mrVoiceCallAmrNb = EngineSpec.MediaRec(
            label = "صوت المكالمة (AMR-NB)",
            audioSource = MediaRecorder.AudioSource.VOICE_CALL,
            outputFormat = MediaRecorder.OutputFormat.AMR_NB,
            audioEncoder = MediaRecorder.AudioEncoder.AMR_NB,
            sampleRate = 8_000,
            bitRate = 12_200,
            ext = "3gp",
            mimeType = "audio/3gpp",
            isDirectCallLine = true
        )
        val pcmVoiceCall16k = EngineSpec.PcmWav(
            label = "PCM صوت المكالمة",
            primarySource = MediaRecorder.AudioSource.VOICE_CALL,
            secondarySource = null,
            sampleRate = 16_000,
            enableAgc = false,
            isDirectCallLine = true
        )
        val pcmVoiceCall8k = EngineSpec.PcmWav(
            label = "PCM صوت المكالمة 8k",
            primarySource = MediaRecorder.AudioSource.VOICE_CALL,
            secondarySource = null,
            sampleRate = 8_000,
            enableAgc = false,
            isDirectCallLine = true
        )
        val pcmDualMix = EngineSpec.PcmWav(
            label = "دمج مزدوج (DOWNLINK+MIC)",
            primarySource = MediaRecorder.AudioSource.VOICE_DOWNLINK,
            secondarySource = MediaRecorder.AudioSource.MIC,
            sampleRate = 16_000,
            enableAgc = true,
            isDirectCallLine = true
        )
        val pcmVoiceRec = EngineSpec.PcmWav(
            label = "تعرّف صوتي + AGC",
            primarySource = MediaRecorder.AudioSource.VOICE_RECOGNITION,
            secondarySource = null,
            sampleRate = 16_000,
            enableAgc = true,
            isDirectCallLine = false
        )
        val pcmUnprocessed = EngineSpec.PcmWav(
            label = "خام بدون عزل + AGC",
            primarySource = MediaRecorder.AudioSource.UNPROCESSED,
            secondarySource = null,
            sampleRate = 16_000,
            enableAgc = true,
            isDirectCallLine = false
        )
        val pcmCamcorder = EngineSpec.PcmWav(
            label = "ميكروفون واسع + AGC",
            primarySource = MediaRecorder.AudioSource.CAMCORDER,
            secondarySource = null,
            sampleRate = 16_000,
            enableAgc = true,
            isDirectCallLine = false
        )
        val mrVoiceRec = EngineSpec.MediaRec(
            label = "تعرّف صوتي (AAC)",
            audioSource = MediaRecorder.AudioSource.VOICE_RECOGNITION,
            outputFormat = MediaRecorder.OutputFormat.MPEG_4,
            audioEncoder = MediaRecorder.AudioEncoder.AAC,
            sampleRate = 44_100,
            bitRate = 96_000,
            ext = "m4a",
            mimeType = "audio/mp4",
            isDirectCallLine = false
        )
        val mrMic = EngineSpec.MediaRec(
            label = "الميكروفون (AAC)",
            audioSource = MediaRecorder.AudioSource.MIC,
            outputFormat = MediaRecorder.OutputFormat.MPEG_4,
            audioEncoder = MediaRecorder.AudioEncoder.AAC,
            sampleRate = 44_100,
            bitRate = 96_000,
            ext = "m4a",
            mimeType = "audio/mp4",
            isDirectCallLine = false
        )

        return when (mode) {
            // Smart Realme 3 / MediaTek cascade: try direct line formats first, then
            // low-AEC PCM+AGC engines so acoustic/speakerphone capture captures both sides loudly.
            SourceMode.AUTO -> listOf(
                mrVoiceCallAac,
                mrVoiceCallAmrWb,
                mrVoiceCallAmrNb,
                pcmVoiceCall16k,
                pcmVoiceCall8k,
                pcmVoiceRec,
                pcmUnprocessed,
                pcmCamcorder,
                mrVoiceRec,
                mrMic
            )
            SourceMode.MR_VOICE_CALL_AMR -> listOf(mrVoiceCallAmrWb, mrVoiceCallAmrNb, pcmVoiceCall8k, pcmVoiceRec)
            SourceMode.MR_VOICE_CALL_AAC -> listOf(mrVoiceCallAac, mrVoiceCallAmrWb, pcmVoiceRec)
            SourceMode.PCM_VOICE_CALL -> listOf(pcmVoiceCall16k, pcmVoiceCall8k, pcmVoiceRec)
            SourceMode.PCM_DUAL_MIX -> listOf(pcmDualMix, pcmVoiceCall16k, pcmVoiceRec)
            SourceMode.PCM_VOICE_RECOGNITION -> listOf(pcmVoiceRec, pcmUnprocessed, pcmCamcorder, mrVoiceRec)
            SourceMode.PCM_UNPROCESSED -> listOf(pcmUnprocessed, pcmVoiceRec, pcmCamcorder, mrMic)
            SourceMode.PCM_CAMCORDER -> listOf(pcmCamcorder, pcmVoiceRec, mrMic)
            SourceMode.MR_VOICE_RECOGNITION -> listOf(mrVoiceRec, pcmVoiceRec, mrMic)
            SourceMode.MR_MIC -> listOf(mrMic, pcmVoiceRec)
        }
    }

    @Synchronized
    fun start(context: Context, number: String?, overrideMode: SourceMode? = null): Boolean {
        if (isRecording) return true
        lastError = null
        if (!hasPermission(context)) {
            lastError = "يلزم منح صلاحية الميكروفون لتسجيل المكالمة."
            return false
        }

        val prefs = DialPrefs(context)
        val mode = overrideMode ?: SourceMode.fromKey(prefs.recordingSourceMode)
        val now = System.currentTimeMillis()
        val customUri = selectedFolderUri(context)
        val candidates = candidatesFor(mode)

        for (spec in candidates) {
            val fileName = buildFileName(number, now, spec.ext)
            var outputFile: File? = null
            var outputUri: Uri? = null
            var descriptor: ParcelFileDescriptor? = null
            try {
                if (customUri != null) {
                    val tree = DocumentFile.fromTreeUri(context, customUri)
                        ?: throw IllegalStateException("المجلد المحدد غير متاح. أعد اختياره أو ارجع لمجلد التطبيق.")
                    val document = tree.createFile(spec.mimeType, fileName)
                        ?: throw IllegalStateException("تعذر إنشاء ملف التسجيل في المجلد المخصص.")
                    outputUri = document.uri
                    descriptor = context.contentResolver.openFileDescriptor(outputUri, "rw")
                        ?: context.contentResolver.openFileDescriptor(outputUri, "w")
                        ?: throw IllegalStateException("تعذر فتح ملف التسجيل.")
                } else {
                    outputFile = File(recordingsDir(context), fileName)
                }

                val started = when (spec) {
                    is EngineSpec.MediaRec -> {
                        val mr = createMediaRecorder(spec, outputFile, descriptor)
                        if (mr != null) {
                            recorder = mr
                            true
                        } else false
                    }
                    is EngineSpec.PcmWav -> {
                        val pcm = AudioPcmRecorder(
                            context = context.applicationContext,
                            primarySource = spec.primarySource,
                            secondarySource = spec.secondarySource,
                            sampleRate = spec.sampleRate,
                            enableAgc = spec.enableAgc,
                            targetFile = outputFile,
                            targetUri = outputUri,
                            targetDescriptor = descriptor
                        )
                        if (pcm.start()) {
                            pcmRecorder = pcm
                            true
                        } else false
                    }
                }

                if (started) {
                    activeFile = outputFile
                    activeUri = outputUri
                    activeDescriptor = descriptor
                    recordingContext = context.applicationContext
                    isRecording = true
                    isPaused = false
                    startElapsedMillis = SystemClock.elapsedRealtime()
                    pausedAccumulatedMillis = 0L
                    pausedAtElapsedMillis = 0L
                    activeSourceLabel = spec.label
                    activeFormatLabel = spec.ext.uppercase(Locale.US)
                    isDirectCallSource = spec.isDirectCallLine
                    peakAmplitude = 0
                    lastLiveLevel = 0f
                    CallSession.logDiagnostic(
                        "recorder started mode=${mode.key} engine=${spec.label} ext=${spec.ext}"
                    )
                    return true
                }
                runCatching { descriptor?.close() }
                outputFile?.takeIf { it.exists() }?.delete()
                outputUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
            } catch (e: Exception) {
                runCatching { descriptor?.close() }
                outputFile?.takeIf { it.exists() }?.delete()
                outputUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
                if (customUri != null && e is IllegalStateException) {
                    lastError = e.message
                    return false
                }
            }
        }
        lastError = "تعذّر بدء التسجيل على هذا الجهاز. جرّب تغيير محرك التسجيل من الإعدادات."
        CallSession.logDiagnostic("recorder failed all engines mode=${mode.key}")
        return false
    }

    @Synchronized
    fun pause() {
        if (!isRecording || isPaused) return
        val mr = recorder
        val pcm = pcmRecorder
        try {
            if (mr != null) mr.pause()
            pcm?.setPaused(true)
            isPaused = true
            pausedAtElapsedMillis = SystemClock.elapsedRealtime()
            lastLiveLevel = 0f
            CallSession.logDiagnostic("recorder paused")
        } catch (_: RuntimeException) {
        }
    }

    @Synchronized
    fun resume() {
        if (!isRecording || !isPaused) return
        val mr = recorder
        val pcm = pcmRecorder
        try {
            if (mr != null) mr.resume()
            pcm?.setPaused(false)
            if (pausedAtElapsedMillis > 0L) {
                pausedAccumulatedMillis +=
                    (SystemClock.elapsedRealtime() - pausedAtElapsedMillis).coerceAtLeast(0L)
            }
            pausedAtElapsedMillis = 0L
            isPaused = false
            CallSession.logDiagnostic("recorder resumed")
        } catch (_: RuntimeException) {
        }
    }

    /** Samples live capture level (0f..1f) safely for the in-call visual meter & silence check. */
    @Synchronized
    fun sampleLiveLevel(): Float {
        if (!isRecording || isPaused) {
            lastLiveLevel = 0f
            return 0f
        }
        val pcm = pcmRecorder
        if (pcm != null) {
            val pk = pcm.peakAmplitude
            if (pk > peakAmplitude) peakAmplitude = pk
            lastLiveLevel = pcm.liveLevel
            return lastLiveLevel
        }
        val mr = recorder ?: return 0f
        return try {
            val amp = mr.maxAmplitude
            if (amp > peakAmplitude) peakAmplitude = amp
            val level = (amp / 14000f).coerceIn(0f, 1f)
            lastLiveLevel = level
            level
        } catch (_: RuntimeException) {
            0f
        }
    }

    fun clearError() { lastError = null }

    private fun createMediaRecorder(
        spec: EngineSpec.MediaRec,
        file: File?,
        descriptor: ParcelFileDescriptor?
    ): MediaRecorder? {
        @Suppress("DEPRECATION") val mr = MediaRecorder()
        return try {
            mr.setAudioSource(spec.audioSource)
            mr.setOutputFormat(spec.outputFormat)
            mr.setAudioEncoder(spec.audioEncoder)
            mr.setAudioEncodingBitRate(spec.bitRate)
            mr.setAudioSamplingRate(spec.sampleRate)
            mr.setAudioChannels(1)
            if (descriptor != null) {
                mr.setOutputFile(descriptor.fileDescriptor)
            } else {
                mr.setOutputFile(file!!.absolutePath)
            }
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
        val pcm = pcmRecorder
        val file = activeFile
        val descriptor = activeDescriptor
        val uri = activeUri
        val wasRecording = isRecording
        val finalPeak = maxOf(peakAmplitude, pcm?.peakAmplitude ?: 0)
        val wasDirect = isDirectCallSource

        recorder = null
        pcmRecorder = null
        activeFile = null
        activeUri = null
        activeDescriptor = null
        isRecording = false
        isPaused = false
        startElapsedMillis = 0L
        pausedAccumulatedMillis = 0L
        pausedAtElapsedMillis = 0L
        activeSourceLabel = null
        activeFormatLabel = null
        isDirectCallSource = false
        peakAmplitude = 0
        lastLiveLevel = 0f

        var stopFailed = false
        if (mr != null) {
            try {
                mr.stop()
            } catch (_: RuntimeException) {
                stopFailed = true
                if (file != null && file.exists() && file.length() < 1024L) {
                    file.delete()
                }
                if (uri != null) {
                    runCatching { recordingContext?.contentResolver?.delete(uri, null, null) }
                }
            } finally {
                runCatching { mr.reset() }
                runCatching { mr.release() }
            }
        }
        if (pcm != null) {
            val wroteData = pcm.stop()
            if (!wroteData) {
                stopFailed = true
                if (file != null && file.exists()) file.delete()
                if (uri != null) {
                    runCatching { recordingContext?.contentResolver?.delete(uri, null, null) }
                }
            }
        }
        runCatching { descriptor?.close() }
        if (file != null && file.exists() && file.length() <= 44L) {
            file.delete()
        }
        recordingContext = null

        if (stopFailed) {
            lastError = if (uri != null) {
                "تعذّر إنهاء ملف التسجيل في المجلد المخصص."
            } else {
                "كان التسجيل قصيرًا جدًا أو تعذّر حفظ الملف."
            }
        } else if (wasRecording && finalPeak == 0) {
            lastError = if (wasDirect) {
                "نظام الجهاز كتم قناة VOICE_CALL (صامت). غيّر المحرك لـ «تعرّف صوتي + AGC» مع تفعيل المكبر."
            } else {
                "الملف المسجّل صامت؛ تأكد من عدم كتم الميكروفون."
            }
        }
        if (wasRecording) {
            CallSession.logDiagnostic("recorder stopped failed=$stopFailed peak=$finalPeak direct=$wasDirect")
        }
        return if (file != null && file.exists() && file.length() > 44L) file else null
    }

    /**
     * Runs a fast diagnostic sweep across Android AudioRecord sources so the user
     * can see which source actually opens and captures real signal on this exact Realme 3 build.
     * Should be run on a background thread (and NOT while already recording).
     */
    fun runCompatibilityProbe(context: Context): String {
        if (!hasPermission(context)) return "يلزم منح صلاحية الميكروفون أولًا."
        if (isRecording) return "أوقف التسجيل الحالي قبل تشغيل الفاحص."
        val tests = listOf(
            Triple("VOICE_CALL (16kHz)", MediaRecorder.AudioSource.VOICE_CALL, 16_000),
            Triple("VOICE_CALL (8kHz)", MediaRecorder.AudioSource.VOICE_CALL, 8_000),
            Triple("VOICE_DOWNLINK (16kHz)", MediaRecorder.AudioSource.VOICE_DOWNLINK, 16_000),
            Triple("VOICE_UPLINK (16kHz)", MediaRecorder.AudioSource.VOICE_UPLINK, 16_000),
            Triple("VOICE_RECOGNITION (16kHz)", MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000),
            Triple("UNPROCESSED (16kHz)", MediaRecorder.AudioSource.UNPROCESSED, 16_000),
            Triple("CAMCORDER (16kHz)", MediaRecorder.AudioSource.CAMCORDER, 16_000),
            Triple("MIC (16kHz)", MediaRecorder.AudioSource.MIC, 16_000)
        )
        return buildString {
            appendLine("نتيجة فحص مصادر الصوت على جهازك:")
            appendLine("(لأدق نتيجة شغّل الفحص أثناء مكالمة فعلية)")
            appendLine()
            for ((label, src, sr) in tests) {
                val res = AudioPcmRecorder.probeSource(src, sr, durationMs = 280L)
                val status = when {
                    !res.opened -> "✗ محظور / غير متاح"
                    res.peak == 0 -> "⚠ فتح لكنه صامت (peak=0)"
                    else -> "✓ يلتقط صوتًا (peak=${res.peak}, rms=${res.rms})"
                }
                appendLine("• $label: $status")
            }
            val helperEnabled = RecorderAccessibilityService.isEnabled(context)
            val helperBound = RecorderAccessibilityService.isConnected
            appendLine()
            appendLine(
                "مساعد التوافق: " + when {
                    helperBound -> "مفعّل ومتصل ✓"
                    helperEnabled -> "مفعّل لكن أوقفه النظام ⚠"
                    else -> "غير مفعّل"
                }
            )
        }
    }

    fun elapsedMillis(): Long {
        if (!isRecording || startElapsedMillis <= 0L) return 0L
        val now = if (isPaused && pausedAtElapsedMillis > 0L) {
            pausedAtElapsedMillis
        } else {
            SystemClock.elapsedRealtime()
        }
        return (now - startElapsedMillis - pausedAccumulatedMillis).coerceAtLeast(0L)
    }

    private fun isSupportedExtension(name: String?): Boolean {
        if (name == null) return false
        return name.endsWith(".m4a", true) ||
            name.endsWith(".3gp", true) ||
            name.endsWith(".wav", true)
    }

    fun listRecordings(context: Context): List<RecordingFile> {
        val customUri = selectedFolderUri(context)
        if (customUri != null) {
            val tree = DocumentFile.fromTreeUri(context, customUri) ?: return emptyList()
            return tree.listFiles()
                .filter { it.isFile && isSupportedExtension(it.name) && it.length() > 44L }
                .sortedByDescending { it.lastModified() }
                .map {
                    RecordingFile(
                        file = null,
                        uri = it.uri,
                        name = it.name ?: "recording.m4a",
                        lastModifiedMillis = it.lastModified(),
                        sizeBytes = it.length()
                    )
                }
        }
        return recordingsDir(context)
            .listFiles { f -> f.isFile && isSupportedExtension(f.name) && f.length() > 44L }
            ?.sortedByDescending { f -> f.lastModified() }
            ?.map { RecordingFile(it, null, it.name, it.lastModified(), it.length()) }
            ?: emptyList()
    }

    fun readDurationMillis(context: Context, recording: RecordingFile): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            if (recording.uri != null) retriever.setDataSource(context, recording.uri)
            else retriever.setDataSource(recording.file!!.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L) ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    internal fun extractNumberFromFileName(fileName: String): String? {
        val stem = fileName
            .removeSuffix(".m4a").removeSuffix(".M4A")
            .removeSuffix(".3gp").removeSuffix(".3GP")
            .removeSuffix(".wav").removeSuffix(".WAV")
        if (!stem.startsWith("call_")) return null
        val parts = stem.split('_', limit = 4)
        if (parts.size < 4) return null
        return parts[3].takeIf { it.isNotBlank() && it != "unknown" }
    }

    internal fun buildFileName(number: String?, timestampMillis: Long): String =
        buildFileName(number, timestampMillis, "m4a")

    internal fun buildFileName(number: String?, timestampMillis: Long, extension: String): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(timestampMillis))
        val safeDigits = number?.filter { it.isDigit() || it == '+' }?.take(20)?.takeIf { it.isNotEmpty() } ?: "unknown"
        return "call_${stamp}_${safeDigits}.$extension"
    }

    internal fun formatFileSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        return String.format(Locale.US, "%.1f MB", kb / 1024.0)
    }
}
