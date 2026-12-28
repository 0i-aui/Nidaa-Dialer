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
 * - Never overwrites an active cellular call's `AudioManager.MODE_IN_CALL` except for the
 *   Cube-recipe candidate (v1.3.0), which forces `MODE_IN_COMMUNICATION` while it runs and
 *   restores the previous mode on fallback/stop.
 * - Attempts candidates from [RecordingPlan] in order and *verifies actual non-zero
 *   audio* shortly after each start. A candidate that delivers digital silence — what
 *   Android 10's telephony policy hands ordinary apps for `VOICE_CALL` — is discarded and
 *   the next candidate takes over, instead of committing to a silent recording.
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
    /** True while the active candidate forced MODE_IN_COMMUNICATION (Cube recipe). */
    @Volatile var activeForceCommunicationMode: Boolean = false
        private set
    /** Platform call effects explicitly disabled on the active PCM session (-1 = none/MediaRecorder). */
    @Volatile var activeEffectsDisabledCount: Int = -1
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
    private var forcedCommRestoreMode: Int? = null
    private var capturedNonZeroAudio: Boolean = false
    private var capturedNonZeroPrimary: Boolean = false
    private var silenceAlertPosted: Boolean = false
    private var downlinkAlertPosted: Boolean = false
    private var candidateQueue: List<RecordingPlan.CaptureCandidate> = emptyList()
    private var candidateIndex: Int = -1
    private var currentCandidate: RecordingPlan.CaptureCandidate? = null
    private var candidateVerified: Boolean = false
    @Volatile private var recordingSession: Int = 0
    private var activeNumber: String? = null
    private var samplerThread: Thread? = null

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

    @Synchronized
    fun start(context: Context, number: String?): Boolean {
        if (isRecording) return true
        lastError = null
        silenceWarning = false
        downlinkSilentWarning = false
        isMicOnlyFallback = false
        activeSourceId = -1
        activeForceCommunicationMode = false
        activeEffectsDisabledCount = -1
        activeIsDualTrackDownlink = false
        lastPeakAmplitude = 0
        capturedNonZeroAudio = false
        capturedNonZeroPrimary = false
        silenceAlertPosted = false
        downlinkAlertPosted = false
        candidateVerified = false
        activeNumber = number

        if (!hasPermission(context)) {
            val msg = "يلزم منح صلاحية الميكروفون لتسجيل المكالمة."
            lastError = msg
            CallNotification.postRecordingAlert(context, "تعذّر بدء التسجيل", msg)
            return false
        }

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

            // Speakerphone-first planning (v1.2.0): when the call is on the
            // loudspeaker — or the opt-in auto-speaker option is about to put
            // it there — switch the route BEFORE choosing and opening a
            // capture candidate, and let RecordingPlan order the plain
            // microphone first with platform AEC/NS disabled. Previously the
            // route was switched only after recording had already started on
            // the earpiece path, and VOICE_CALL uplink-only audio could lock
            // in a one-sided "direct line" recording.
            val route = CallSession.audioState?.route
            val onSpeakerNow = route == CallAudioState.ROUTE_SPEAKER
            val willAutoSpeaker = DialPrefs(context).autoSpeakerOnRecord &&
                route == CallAudioState.ROUTE_EARPIECE
            if (willAutoSpeaker) {
                CallSession.setAudioRoute(CallAudioState.ROUTE_SPEAKER)
                // Give the telephony audio path a moment to settle on the
                // loudspeaker before the microphone stream opens.
                runCatching { Thread.sleep(400L) }
            }
            val onSpeaker = onSpeakerNow || willAutoSpeaker

            val armed = RecorderAccessibilityService.isArmed(context) ||
                RecorderAccessibilityService.isCapturePrivileged(context)
            candidateQueue = RecordingPlan.buildCandidates(armed, onSpeaker)
            var startedIndex = -1
            for ((index, attempt) in candidateQueue.withIndex()) {
                if (startCandidateLocked(context, attempt, number)) {
                    startedIndex = index
                    break
                }
            }
            if (startedIndex < 0) throw IllegalStateException("تعذّر بدء التسجيل على هذا الجهاز")

            candidateIndex = startedIndex
            currentCandidate = candidateQueue[startedIndex]
            candidateVerified = false
            recordingSession++
            val session = recordingSession
            CallSession.logDiagnostic(
                "recorder started idx=$startedIndex kind=${currentCandidate?.kind} " +
                    "micOnly=${currentCandidate?.micOnly} armed=$armed mode=$initialMode " +
                    "onSpeaker=$onSpeaker route=$route forceComm=${currentCandidate?.forceCommunicationMode} " +
                    "effectsOff=${pcmRecorder?.callEffectsDisabledCount ?: -1} " +
                    "internal=${selectedFolderUri(context) == null}"
            )
            announceMicOnlyIfNeeded(context, currentCandidate!!)
            startSamplerLocked(context.applicationContext, session)
            return true
        } catch (e: Exception) {
            restoreForcedCommModeLocked()
            restoreAudioMode()
            val msg = e.message ?: "تعذّر بدء تسجيل المكالمة على هذا الجهاز."
            lastError = msg
            CallSession.logDiagnostic("recorder start failed: ${e.javaClass.simpleName}")
            CallNotification.postRecordingAlert(context, "فشل تسجيل المكالمة", msg)
            return false
        }
    }

    /** Starts one candidate backend. Caller must hold the [CallRecorder] lock. */
    private fun startCandidateLocked(
        context: Context,
        attempt: RecordingPlan.CaptureCandidate,
        number: String?
    ): Boolean {
        prepareCandidateRouteLocked(context, attempt)
        val customUri = selectedFolderUri(context)
        val ext = if (attempt.usePcm) "wav" else "m4a"
        val mime = if (attempt.usePcm) "audio/wav" else "audio/mp4"
        val targetName = buildFileName(number, System.currentTimeMillis(), ext)
        val target = openOutputTarget(context, customUri, targetName, mime) ?: return false

        val started = if (attempt.usePcm) {
            val rec = AudioPcmRecorder(
                context = context.applicationContext,
                primarySource = attempt.primarySource,
                secondarySource = attempt.secondarySource,
                sampleRate = attempt.sampleRate,
                enableAgc = attempt.enableAgc,
                disableCallEffects = attempt.disableCallEffects,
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

        if (!started) {
            cleanupFailedTarget(context, target)
            return false
        }
        activeFile = target.file
        activeUri = target.uri
        activeDescriptor = target.descriptor
        recordingContext = context.applicationContext
        isRecording = true
        startElapsedMillis = SystemClock.elapsedRealtime()
        activeSourceLabel = attempt.label
        activeSourceId = attempt.primarySource
        activeIsDualTrackDownlink =
            attempt.kind == RecordingPlan.CaptureKind.DUAL_DOWNLINK_MIC
        isMicOnlyFallback = attempt.micOnly
        activeForceCommunicationMode = attempt.forceCommunicationMode
        activeEffectsDisabledCount = pcmRecorder?.callEffectsDisabledCount ?: -1
        return true
    }

    private fun announceMicOnlyIfNeeded(context: Context, attempt: RecordingPlan.CaptureCandidate) {
        if (attempt.micOnly && CallSession.audioState?.route != CallAudioState.ROUTE_SPEAKER) {
            CallNotification.postRecordingAlert(
                context,
                "تسجيل عبر الميكروفون فقط",
                "نظام Android 10 يمنع تسجيل الخط المباشر غالبًا — فعّل مكبر الصوت لالتقاط صوت الطرف الآخر. التسجيل موسوم كمكروفون فقط."
            )
        }
    }

    /**
     * Stops the current backend and deletes its output without alerts.
     * Used when a candidate proved silent and the next one takes over.
     * Caller must hold the lock; [isRecording] stays true.
     */
    private fun stopActiveQuietlyLocked() {
        val mr = mediaRecorder
        val pcm = pcmRecorder
        val file = activeFile
        val descriptor = activeDescriptor
        val uri = activeUri
        val ctx = recordingContext
        mediaRecorder = null
        pcmRecorder = null
        activeFile = null
        activeUri = null
        activeDescriptor = null
        activeIsDualTrackDownlink = false
        if (pcm != null) runCatching { pcm.stop() }
        if (mr != null) {
            runCatching { mr.stop() }
            runCatching { mr.reset() }
            runCatching { mr.release() }
        }
        runCatching { descriptor?.close() }
        restoreForcedCommModeLocked()
        file?.takeIf { it.exists() }?.delete()
        uri?.let { u -> runCatching { ctx?.contentResolver?.delete(u, null, null) } }
    }

    private fun resetCandidateFlagsLocked() {
        capturedNonZeroAudio = false
        capturedNonZeroPrimary = false
        silenceWarning = false
        downlinkSilentWarning = false
        silenceAlertPosted = false
        downlinkAlertPosted = false
        lastPeakAmplitude = 0
    }

    /**
     * Watchdog: if the current PCM candidate produced no non-zero audio
     * within [RecordingPlan.VERIFY_DELAY_MS], discard it (its file only
     * contains digital silence) and advance to the next candidate.
     * Caller must hold the lock.
     */
    private fun maybeFallbackLocked(context: Context) {
        if (!isRecording || candidateVerified) return
        val attempt = currentCandidate ?: return
        if (!attempt.usePcm) {
            candidateVerified = true
            return
        }
        if (elapsedMillis() < RecordingPlan.VERIFY_DELAY_MS) return
        val pcm = pcmRecorder
        val peak = pcm?.peakAmplitude ?: 0
        val primaryPeak = pcm?.primaryPeakAmplitude ?: 0
        if (RecordingPlan.isAudible(attempt, peak, primaryPeak)) {
            candidateVerified = true
            return
        }

        CallSession.logDiagnostic(
            "recorder candidate silent idx=$candidateIndex kind=${attempt.kind}; discarding"
        )
        stopActiveQuietlyLocked()
        var nextIndex = candidateIndex + 1
        while (nextIndex < candidateQueue.size) {
            val next = candidateQueue[nextIndex]
            if (startCandidateLocked(context, next, activeNumber)) {
                candidateIndex = nextIndex
                currentCandidate = next
                candidateVerified = false
                resetCandidateFlagsLocked()
                CallSession.logDiagnostic(
                    "recorder fallback started idx=$nextIndex kind=${next.kind} micOnly=${next.micOnly}"
                )
                announceMicOnlyIfNeeded(context, next)
                CallSession.refreshNotifications()
                return
            }
            nextIndex++
        }
        // Nothing else opens: restart the silent candidate as a last resort
        // (an open-but-quiet acoustic file beats no recording) and let the
        // silence alerts warn the user honestly.
        if (startCandidateLocked(context, attempt, activeNumber)) {
            candidateVerified = true
            currentCandidate = attempt
            resetCandidateFlagsLocked()
            return
        }
        isRecording = false
        recordingSession++
        candidateVerified = true
        val msg = "تعذّر بدء التسجيل على هذا الجهاز."
        lastError = msg
        CallNotification.postRecordingAlert(context, "فشل تسجيل المكالمة", msg)
        CallSession.refreshNotifications()
    }

    /**
     * Background level sampler + watchdog. Runs independently of any UI so
     * silence warnings and candidate verification keep working with the
     * screen off or the in-call screen hidden.
     */
    private fun startSamplerLocked(context: Context, session: Int) {
        samplerThread?.interrupt()
        val thread = Thread({
            while (recordingSession == session && isRecording) {
                try {
                    Thread.sleep(RecordingPlan.SAMPLE_INTERVAL_MS)
                } catch (_: InterruptedException) {
                    break
                }
                synchronized(this@CallRecorder) {
                    if (recordingSession == session && isRecording) {
                        sampleAmplitude(context)
                        maybeFallbackLocked(context)
                    }
                }
            }
        }, "NidaaRecorderSampler")
        samplerThread = thread
        thread.start()
    }

    /**
     * Applies a candidate's Cube-recipe route preparation *before* its
     * capture opens: loudspeaker route for [CaptureCandidate.requireSpeaker]
     * and `MODE_IN_COMMUNICATION` for [CaptureCandidate.forceCommunicationMode]
     * (the documented Cube ACR workaround for Android 10 mic capture during
     * calls). Non-Cube candidates restore the previous mode first, so a
     * failed Cube attempt never leaks the forced mode into later candidates
     * or back into the call. Caller holds the [CallRecorder] lock.
     */
    private fun prepareCandidateRouteLocked(
        context: Context,
        attempt: RecordingPlan.CaptureCandidate
    ) {
        if (!attempt.forceCommunicationMode && !attempt.requireSpeaker) {
            restoreForcedCommModeLocked()
            return
        }
        if (attempt.requireSpeaker && CallSession.audioState?.route != CallAudioState.ROUTE_SPEAKER) {
            CallSession.setAudioRoute(CallAudioState.ROUTE_SPEAKER)
            runCatching { Thread.sleep(400L) }
        }
        if (attempt.forceCommunicationMode) {
            val manager = audioManager
                ?: context.getSystemService(AudioManager::class.java)
                    ?.also { audioManager = it }
            val current = manager?.mode
            if (manager != null && current != null &&
                current != AudioManager.MODE_IN_COMMUNICATION
            ) {
                if (forcedCommRestoreMode == null) forcedCommRestoreMode = current
                runCatching { manager.mode = AudioManager.MODE_IN_COMMUNICATION }
            }
            CallSession.logDiagnostic(
                "recorder cube prep: mode=${manager?.mode} " +
                    "route=${CallSession.audioState?.route} restoreTo=$forcedCommRestoreMode"
            )
        }
    }

    /** Undoes [prepareCandidateRouteLocked]'s forced communication mode, once. */
    private fun restoreForcedCommModeLocked() {
        val restoreTo = forcedCommRestoreMode ?: return
        forcedCommRestoreMode = null
        val manager = audioManager
        if (manager != null) {
            runCatching { manager.mode = restoreTo }
        }
        CallSession.logDiagnostic("recorder cube prep undone: mode restored to $restoreTo")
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
        recordingSession++
        samplerThread?.interrupt()
        samplerThread = null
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
        currentCandidate = null
        candidateQueue = emptyList()
        candidateIndex = -1
        candidateVerified = false
        val wasRecording = isRecording
        isRecording = false
        startElapsedMillis = 0L
        activeSourceLabel = null
        activeSourceId = -1
        isMicOnlyFallback = false
        activeForceCommunicationMode = false
        activeEffectsDisabledCount = -1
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
        restoreForcedCommModeLocked()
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
        val digits = number?.filter { it.isDigit() }?.take(20)?.takeIf { it.isNotEmpty() }
        // Privacy: never embed the full phone number in the file name (it
        // leaks into shared/external folders). New recordings carry only a
        // masked suffix; older recordings keep their full-number names and
        // extractNumberFromFileName still parses them.
        val suffix = if (digits == null) "unknown" else "xxxx" + digits.takeLast(4)
        val safeExt = ext.trimStart('.').lowercase(Locale.US).ifEmpty { "m4a" }
        return "call_${stamp}_$suffix.$safeExt"
    }

    internal fun formatFileSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        return String.format(Locale.US, "%.1f MB", kb / 1024.0)
    }

    /** "••••4567" for masked names, the full number for older internal files, null when unknown. */
    internal fun recordingNumberLabel(extractedNumber: String?): String? = when {
        extractedNumber.isNullOrBlank() -> null
        extractedNumber.startsWith("xxxx") -> "••••" + extractedNumber.drop(4)
        else -> extractedNumber
    }

    /**
     * Clear display title for the recordings tab: the matched contact name
     * when one resolves, otherwise a descriptive masked label — never a
     * bare file name for app-generated recordings.
     */
    internal fun recordingDisplayTitle(recording: RecordingFile, contactName: String?): String {
        if (!contactName.isNullOrBlank()) return contactName
        val number = extractNumberFromFileName(recording.name)
        if (number != null) return "تسجيل " + (recordingNumberLabel(number) ?: number)
        val lower = recording.name.lowercase(Locale.US)
        return if (lower.endsWith(".m4a") || lower.endsWith(".wav")) {
            recording.name.dropLast(4).ifBlank { recording.name }
        } else {
            recording.name
        }
    }

    /** Where this recording lives, in user words. */
    internal fun recordingSourceLabel(recording: RecordingFile): String = when {
        recording.uri != null -> "مجلد مخصص"
        recording.isLegacyExternal -> "تخزين خارجي قديم"
        else -> "داخلي محمي"
    }

    /** Recordings-tab search over name, contact, number and source label. */
    internal fun matchesRecordingSearch(
        recording: RecordingFile,
        contactName: String?,
        query: String
    ): Boolean {
        val q = query.trim().lowercase(Locale.US)
        if (q.isEmpty()) return true
        val number = extractNumberFromFileName(recording.name)
        val haystacks = listOf(
            recording.name,
            contactName.orEmpty(),
            number.orEmpty(),
            recordingNumberLabel(number).orEmpty(),
            recordingSourceLabel(recording)
        )
        return haystacks.any { it.lowercase(Locale.US).contains(q) }
    }

    /** User-chosen base name for renaming a recording (no extension). */
    internal fun sanitizeRecordingBaseName(raw: String): String =
        raw.replace(Regex("[\\/:*?\"<>|\u0000-\u001F]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim().trim('.').trim()
            .take(60)

    /** Full file name for a rename: sanitized base + the recording's own extension. */
    internal fun recordingFileNameWithExt(baseName: String, currentName: String): String {
        val ext = if (currentName.lowercase(Locale.US).endsWith(".wav")) ".wav" else ".m4a"
        val base = sanitizeRecordingBaseName(baseName)
        return if (base.isEmpty()) currentName else base + ext
    }

    private const val SILENCE_WARN_MILLIS = 4000L
}
