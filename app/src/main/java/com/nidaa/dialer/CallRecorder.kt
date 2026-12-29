package com.nidaa.dialer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.os.SystemClock
import android.telecom.CallAudioState
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Visible, on-device call recorder tuned for Android 10:
 * - Default storage is PRIVATE internal app storage (`context.filesDir/Recordings`).
 * - Legacy files in `getExternalFilesDir/Music/Recordings` remain readable read-only.
 * - Never calls `setMode(MODE_IN_CALL)` (v1.4.0): the Cube-recipe candidate forces
 *   `MODE_IN_COMMUNICATION` while it runs and the override is released with
 *   `MODE_NORMAL` on stop/failure/call end/service destroy — the previous mode is
 *   never "restored" by this app. PCM captures write an untouched WAV master at
 *   48 kHz which production converts to AAC-LC 96 kbps on stop (WAV kept only in
 *   the Recording Lab, or when encoding fails).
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
    /** True while the platform reports the recording client silenced, or >3 s of exact zeros. */
    @Volatile var mutedWarning: Boolean = false
        private set
    /** Muted state captured at the last stop(), for the diagnostics report. */
    @Volatile var lastRecordingMuted: Boolean = false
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
    /** True between applying our MODE_IN_COMMUNICATION override and releasing it with MODE_NORMAL. */
    private var modeOverrideApplied: Boolean = false
    /** Route we changed to SPEAKER, to restore only because we changed it. */
    private var routeChangedByRecorder: Int? = null
    private var mutedAlertPosted: Boolean = false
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
        mutedWarning = false
        mutedAlertPosted = false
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
            // v1.4.0 mode handling: never call setMode(MODE_IN_CALL) and
            // never "restore a previous mode". Candidates that need
            // MODE_IN_COMMUNICATION apply it per-candidate in
            // prepareCandidateRouteLocked and release it with MODE_NORMAL.
            // When no call is active (initialMode == NORMAL) nothing is
            // forced up front anymore; the Lab profile A measures exactly
            // that untouched-mode path.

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
                // Wait (at most 1.5 s) for onCallAudioStateChanged to
                // confirm the loudspeaker route before the microphone
                // stream opens; the previous route is restored on stop
                // only because we changed it.
                waitForSpeakerRouteLocked(context)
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
                    "rate=${pcmRecorder?.actualSampleRate ?: currentCandidate?.sampleRate} " +
                    "makeupGain=${currentCandidate?.micOnly} " +
                    "onSpeaker=$onSpeaker route=$route forceComm=${currentCandidate?.forceCommunicationMode} " +
                    "effectsOff=${pcmRecorder?.callEffectsDisabledCount ?: -1} " +
                    "internal=${selectedFolderUri(context) == null}"
            )
            announceMicOnlyIfNeeded(context, currentCandidate!!)
            startSamplerLocked(context.applicationContext, session)
            return true
        } catch (e: Exception) {
            releaseModeOverrideLocked()
            restoreRouteIfChangedLocked()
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

        var actualSourceId = attempt.primarySource
        var actualSourceLabel = attempt.label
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
                targetDescriptor = target.descriptor,
                profileLabel = "prod-${attempt.kind.name.lowercase(Locale.US)}",
                acousticMakeupGain = attempt.micOnly
            )
            if (rec.start()) {
                pcmRecorder = rec
                mediaRecorder = null
                true
            } else {
                false
            }
        } else {
            val armed = RecorderAccessibilityService.isArmed(context) ||
                RecorderAccessibilityService.isCapturePrivileged(context)
            val onSpeaker = CallSession.audioState?.route == CallAudioState.ROUTE_SPEAKER
            val mrResult = createMediaRecorder(
                requestedSource = attempt.primarySource,
                requestedRate = attempt.sampleRate,
                accessibilityArmed = armed,
                onSpeaker = onSpeaker,
                file = target.file,
                descriptor = target.descriptor
            )
            if (mrResult != null) {
                mediaRecorder = mrResult.recorder
                pcmRecorder = null
                actualSourceId = mrResult.sourceId
                actualSourceLabel = mediaRecorderSourceLabel(mrResult.sourceId, onSpeaker)
                CallSession.logDiagnostic(
                    "recorder mediarecorder opened src=${RecordingDiagnostics.sourceName(mrResult.sourceId)} " +
                        "rate=${mrResult.sampleRate} bitrate=${mrResult.bitRate} onSpeaker=$onSpeaker"
                )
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
        activeSourceLabel = actualSourceLabel
        activeSourceId = actualSourceId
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
        releaseModeOverrideLocked()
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
        mutedWarning = false
        mutedAlertPosted = false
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
        val pcm = pcmRecorder
        val elapsed = elapsedMillis()
        val silencedByPlatform = pcm?.clientSilenced == true && elapsed >= SILENCED_FAILOVER_MS
        if (!silencedByPlatform && elapsed < verifyDelayForCandidate(attempt)) return
        val peak = pcm?.peakAmplitude ?: 0
        val primaryPeak = pcm?.primaryPeakAmplitude ?: 0
        if (!silencedByPlatform && RecordingPlan.isAudible(attempt, peak, primaryPeak)) {
            candidateVerified = true
            return
        }

        CallSession.logDiagnostic(
            "recorder candidate silent idx=$candidateIndex kind=${attempt.kind} " +
                "silenced=$silencedByPlatform rate=${pcm?.actualSampleRate}; discarding"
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
                    "recorder fallback started idx=$nextIndex kind=${next.kind} " +
                        "micOnly=${next.micOnly} rate=${pcmRecorder?.actualSampleRate ?: next.sampleRate}"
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
        restoreRouteIfChangedLocked()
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
     * Applies a candidate's route/mode preparation *before* its capture
     * opens (v1.4.0): loudspeaker route is requested and confirmed via
     * CallSession.audioState within 1.5 s for [CaptureCandidate.requireSpeaker];
     * `MODE_IN_COMMUNICATION` is applied for
     * [CaptureCandidate.forceCommunicationMode]. Anything we changed is
     * undone by releasing our own override — route back only if we changed
     * it, mode with MODE_NORMAL, never by restoring a previous mode and
     * never by calling setMode(MODE_IN_CALL). Caller holds the lock.
     */
    private fun prepareCandidateRouteLocked(
        context: Context,
        attempt: RecordingPlan.CaptureCandidate
    ) {
        if (attempt.requireSpeaker) {
            waitForSpeakerRouteLocked(context)
        } else {
            restoreRouteIfChangedLocked()
        }
        if (attempt.forceCommunicationMode) {
            applyCommunicationModeLocked(context)
        } else {
            releaseModeOverrideLocked()
        }
    }

    private fun waitForSpeakerRouteLocked(context: Context) {
        val current = CallSession.audioState?.route
        if (current == CallAudioState.ROUTE_SPEAKER) return
        if (routeChangedByRecorder == null) {
            routeChangedByRecorder = current ?: CallAudioState.ROUTE_EARPIECE
        }
        CallSession.setAudioRoute(CallAudioState.ROUTE_SPEAKER)
        val deadline = SystemClock.elapsedRealtime() + 1500L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (CallSession.audioState?.route == CallAudioState.ROUTE_SPEAKER) break
            runCatching { Thread.sleep(50L) }
        }
        CallSession.logDiagnostic(
            "recorder speaker route wait done route=${CallSession.audioState?.route}"
        )
    }

    private fun restoreRouteIfChangedLocked() {
        val previous = routeChangedByRecorder ?: return
        routeChangedByRecorder = null
        CallSession.setAudioRoute(previous)
        CallSession.logDiagnostic("recorder speaker route restored to $previous")
    }

    private fun applyCommunicationModeLocked(context: Context) {
        val manager = audioManager
            ?: context.getSystemService(AudioManager::class.java)
                ?.also { audioManager = it }
        if (manager != null) {
            runCatching { manager.mode = AudioManager.MODE_IN_COMMUNICATION }
        }
        modeOverrideApplied = true
        CallSession.logDiagnostic(
            "recorder comm mode applied: mode=${manager?.mode}"
        )
    }

    /**
     * Releases only our own mode override with MODE_NORMAL (v1.4.0). The
     * previous mode is never restored and MODE_IN_CALL is never set, so no
     * MODIFY_PHONE_STATE denial can come from this path; Telecom returns
     * the audio mode to IN_CALL by itself during an active call, which the
     * Lab profile C verifies on device.
     */
    private fun releaseModeOverrideLocked() {
        if (!modeOverrideApplied) return
        val hasActiveCalls = CallSession.hasActiveCalls
        if (!shouldReleaseAudioModeNow(hasActiveCalls)) {
            // Defer MODE_NORMAL until all calls end so we never break call
            // audio routing or mute the active call on Android 10.
            CallSession.logDiagnostic("recorder comm mode release deferred (call still active)")
            return
        }
        modeOverrideApplied = false
        val manager = audioManager
        if (manager != null) {
            runCatching { manager.mode = AudioManager.MODE_NORMAL }
        }
        val after = runCatching { manager?.mode ?: -1 }.getOrDefault(-1)
        RecordingDiagnostics.log(RecordingDiagnostics.stopLine(after))
        CallSession.logDiagnostic("recorder comm mode released readback=$after")
    }

    /** Service-destroy path: release our override even without a recording. */
    @Synchronized
    fun releaseModeOverride() {
        releaseModeOverrideLocked()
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
        val prevMuted = mutedWarning

        // v1.4.0 muted detection: the platform reports our recording
        // client silenced (AudioRecordingConfiguration.isClientSilenced,
        // tracked by AudioPcmRecorder's callback), or the stream is more
        // than 3 s of exact digital zeros. Shown once per candidate; no
        // candidate/mode switching happens after the initial 2 s check.
        val pcmMuted = pcm?.isMutedBySystem() == true
        mutedWarning = pcmMuted
        if (pcmMuted && !mutedAlertPosted) {
            mutedAlertPosted = true
            RecordingDiagnostics.log(
                "SILENCED clientSilenced=${pcm?.clientSilenced} " +
                    "zeroRunSec=${String.format(Locale.US, "%.2f", pcm?.zeroRunSeconds() ?: 0f)}"
            )
            CallNotification.postRecordingAlert(
                context,
                "التسجيل مكتوم",
                "النظام يبلّغ أن عميل التسجيل مكتوم أو أن الصوت أصفار كاملة — راجع ملف التسجيل بعد الحفظ وتحقق من مسموعية الطرف الآخر."
            )
        }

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

        if (silenceWarning != prevSilence || downlinkSilentWarning != prevDownlink ||
            mutedWarning != prevMuted
        ) {
            CallSession.refreshNotifications()
        }
        return amp
    }

    fun clearError() {
        lastError = null
        silenceWarning = false
        downlinkSilentWarning = false
        mutedWarning = false
    }

    private data class StartedMediaRecorder(
        val recorder: MediaRecorder,
        val sourceId: Int,
        val sampleRate: Int,
        val bitRate: Int
    )

    private fun createMediaRecorder(
        requestedSource: Int,
        requestedRate: Int,
        accessibilityArmed: Boolean,
        onSpeaker: Boolean,
        file: File?,
        descriptor: ParcelFileDescriptor?
    ): StartedMediaRecorder? {
        val sources = mediaRecorderFallbackSources(requestedSource, accessibilityArmed, onSpeaker)
        val rates = mediaRecorderSampleRates(requestedRate)
        for (source in sources) {
            for (rate in rates) {
                val bitRate = mediaRecorderBitRateForRate(rate)
                @Suppress("DEPRECATION") val mr = MediaRecorder()
                val ok = try {
                    mr.setAudioSource(source)
                    mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    mr.setAudioEncodingBitRate(bitRate)
                    mr.setAudioSamplingRate(rate)
                    mr.setAudioChannels(1)
                    if (descriptor != null) mr.setOutputFile(descriptor.fileDescriptor)
                    else mr.setOutputFile(file!!.absolutePath)
                    mr.prepare()
                    mr.start()
                    true
                } catch (_: Exception) {
                    runCatching { mr.reset() }
                    runCatching { mr.release() }
                    false
                }
                if (ok) {
                    return StartedMediaRecorder(mr, source, rate, bitRate)
                }
            }
        }
        return null
    }

    private class PendingStopJob(
        val sessionId: Long,
        val mr: MediaRecorder?,
        val pcm: AudioPcmRecorder?,
        val file: File?,
        val uri: Uri?,
        val descriptor: ParcelFileDescriptor?,
        val ctx: Context?,
        val hadAudio: Boolean,
        val hadSilentDownlink: Boolean,
        val wasMicFallback: Boolean,
        val wasMuted: Boolean,
        val elapsed: Long,
        val wasRecording: Boolean,
        val capturedAudioManager: AudioManager?,
        val shouldReleaseMode: Boolean,
        val previousRoute: Int?
    )

    private val stopExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "NidaaRecorderStop").apply { isDaemon = true }
    }

    /**
     * Non-blocking stop for Telecom/UI threads: detaches recording state in <1ms
     * so `isRecording` flips false immediately, then tears down hardware, releases
     * audio mode override, encodes WAV->AAC, and prunes expired files off-thread.
     */
    fun stopAsync() {
        val job = synchronized(this) { detachForStopLocked() } ?: return
        stopExecutor.execute { finalizeStopJob(job) }
    }

    fun stop(): File? {
        val job = synchronized(this) { detachForStopLocked() } ?: return null
        return finalizeStopJob(job)
    }

    private fun detachForStopLocked(): PendingStopJob? {
        recordingSession++
        samplerThread?.interrupt()
        samplerThread = null
        val mr = mediaRecorder
        val pcm = pcmRecorder
        val file = activeFile
        val descriptor = activeDescriptor
        val uri = activeUri
        val ctx = recordingContext
        val wasRecording = isRecording
        if (mr == null && pcm == null && file == null && uri == null && descriptor == null && !wasRecording) {
            releaseModeOverrideLocked()
            restoreRouteIfChangedLocked()
            recordingContext = null
            return null
        }

        val hadAudio = capturedNonZeroAudio || (pcm?.peakAmplitude ?: 0) > 0
        val hadSilentDownlink = activeIsDualTrackDownlink &&
            !capturedNonZeroPrimary &&
            (pcm?.primaryPeakAmplitude ?: 0) == 0
        val wasMicFallback = isMicOnlyFallback
        val wasMuted = mutedWarning || (pcm?.isMutedBySystem() == true)
        val elapsed = elapsedMillis()
        val capturedManager = audioManager
        val shouldReleaseMode = modeOverrideApplied
        val prevRoute = routeChangedByRecorder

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
        isRecording = false
        startElapsedMillis = 0L
        activeSourceLabel = null
        activeSourceId = -1
        isMicOnlyFallback = false
        activeForceCommunicationMode = false
        activeEffectsDisabledCount = -1
        lastPeakAmplitude = 0
        if (shouldReleaseMode && shouldReleaseAudioModeNow(CallSession.hasActiveCalls)) {
            modeOverrideApplied = false
        }
        routeChangedByRecorder = null
        recordingContext = null
        lastRecordingMuted = wasMuted

        val jobSessionId = recordingSession

        return PendingStopJob(
            sessionId = jobSessionId,
            mr = mr,
            pcm = pcm,
            file = file,
            uri = uri,
            descriptor = descriptor,
            ctx = ctx,
            hadAudio = hadAudio,
            hadSilentDownlink = hadSilentDownlink,
            wasMicFallback = wasMicFallback,
            wasMuted = wasMuted,
            elapsed = elapsed,
            wasRecording = wasRecording,
            capturedAudioManager = capturedManager,
            shouldReleaseMode = shouldReleaseMode && !modeOverrideApplied,
            previousRoute = prevRoute
        )
    }

    private fun isCurrentStopSession(sessionId: Long): Boolean = synchronized(this) {
        !isRecording && recordingSession == sessionId
    }

    private fun finalizeStopJob(job: PendingStopJob): File? {
        var stopFailed = false
        var encodedFile: File? = job.file

        if (job.pcm != null) {
            val wroteData = job.pcm.stop()
            if (!wroteData) {
                stopFailed = true
                if (job.file != null && job.file.exists() && job.file.length() <= 44L) job.file.delete()
                if (job.uri != null) {
                    runCatching { job.ctx?.contentResolver?.delete(job.uri, null, null) }
                }
            } else if (job.shouldReleaseMode && job.capturedAudioManager != null &&
                !CallSession.hasActiveCalls && isCurrentStopSession(job.sessionId)
            ) {
                // Release comm-mode override BEFORE long AAC transcoding so the
                // device exits call audio mode immediately on hangup.
                runCatching { job.capturedAudioManager.mode = AudioManager.MODE_NORMAL }
                val after = runCatching { job.capturedAudioManager.mode }.getOrDefault(-1)
                RecordingDiagnostics.log(RecordingDiagnostics.stopLine(after))
                CallSession.logDiagnostic("recorder comm mode released readback=$after")
            }
            if (wroteData && job.ctx != null) {
                // v1.4.0: production PCM recordings are stored as AAC-LC
                // 96 kbps encoded from the untouched WAV master. The WAV
                // is kept only when encoding fails (honest fallback).
                encodedFile = encodePcmMasterLocked(job.ctx, job.file, job.uri, job.pcm.actualSampleRate)
            }
        }
        if (job.mr != null) {
            try {
                job.mr.stop()
            } catch (_: RuntimeException) {
                stopFailed = true
                if (job.file != null && job.file.exists() && job.file.length() < 1024L) job.file.delete()
                if (job.uri != null) {
                    runCatching { job.ctx?.contentResolver?.delete(job.uri, null, null) }
                }
            } finally {
                runCatching { job.mr.reset() }
                runCatching { job.mr.release() }
            }
        }
        runCatching { job.descriptor?.close() }
        if (job.file != null && job.file.exists() && job.file.length() == 0L) {
            job.file.delete()
        }
        if (job.pcm == null && job.shouldReleaseMode && job.capturedAudioManager != null &&
            !CallSession.hasActiveCalls && isCurrentStopSession(job.sessionId)
        ) {
            runCatching { job.capturedAudioManager.mode = AudioManager.MODE_NORMAL }
            val after = runCatching { job.capturedAudioManager.mode }.getOrDefault(-1)
            RecordingDiagnostics.log(RecordingDiagnostics.stopLine(after))
            CallSession.logDiagnostic("recorder comm mode released readback=$after")
        }
        if (job.previousRoute != null && isCurrentStopSession(job.sessionId)) {
            runCatching { CallSession.setAudioRoute(job.previousRoute) }
        }

        if (stopFailed) {
            val msg = "تعذّر إنهاء ملف التسجيل؛ قد يكون الملف غير صالح."
            synchronized(this) {
                if (recordingSession == job.sessionId) lastError = msg
            }
            job.ctx?.let { CallNotification.postRecordingAlert(it, "خطأ في حفظ التسجيل", msg) }
        } else if (job.wasRecording && !job.hadAudio && job.elapsed >= SILENCE_WARN_MILLIS) {
            val msg = "تنبيه: تم الحفظ لكن التسجيل صامت تمامًا (صوت صفر). اختبر الملف."
            synchronized(this) {
                if (recordingSession == job.sessionId) {
                    lastError = msg
                    silenceWarning = true
                }
            }
            job.ctx?.let { CallNotification.postRecordingAlert(it, "التسجيل صامت تمامًا", msg) }
        } else if (job.wasRecording && job.hadSilentDownlink && job.elapsed >= SILENCE_WARN_MILLIS) {
            val msg = "تنبيه: تم الحفظ لكن قناة صوت الطرف الآخر كانت صامتة على هذا الجهاز."
            synchronized(this) {
                if (recordingSession == job.sessionId) {
                    lastError = msg
                    downlinkSilentWarning = true
                }
            }
            job.ctx?.let { CallNotification.postRecordingAlert(it, "صوت الطرف الآخر غير مسجّل", msg) }
        }
        if (job.wasRecording) {
            CallSession.logDiagnostic(
                "recorder stopped hadAudio=${job.hadAudio} micOnly=${job.wasMicFallback} " +
                    "muted=${job.wasMuted} rate=${job.pcm?.actualSampleRate ?: -1} " +
                    "downlinkSilent=${job.hadSilentDownlink} stopFailed=$stopFailed"
            )
            if (job.ctx != null) {
                val retention = DialPrefs(job.ctx).recordingRetentionDays
                if (retention > 0) {
                    runCatching { pruneExpiredRecordings(job.ctx, retention) }
                }
            }
        }
        return if (encodedFile != null && encodedFile.exists() && encodedFile.length() > 0L) {
            encodedFile
        } else if (job.file != null && job.file.exists() && job.file.length() > 0L) {
            job.file
        } else {
            null
        }
    }

    /**
     * Encodes the finished WAV master (internal file or SAF document) to
     * AAC-LC 96 kbps for production storage and deletes the WAV on
     * success. Returns the final internal file, or null for SAF targets; on
     * any failure the WAV is kept and [sourceFile] returned.
     * Caller holds the lock (stop()).
     */
    private fun encodePcmMasterLocked(
        context: Context,
        sourceFile: File?,
        sourceUri: Uri?,
        sampleRate: Int
    ): File? {
        val fromUri = sourceUri != null
        val src: File = sourceFile?.takeIf { it.exists() && it.length() > 44L } ?: run {
            if (sourceUri == null) return sourceFile
            val tmp = File(context.cacheDir, "nidaa_enc_src_${System.currentTimeMillis()}.wav")
            try {
                context.contentResolver.openInputStream(sourceUri)?.use { input ->
                    FileOutputStream(tmp).use { out -> input.copyTo(out) }
                }
            } catch (_: Exception) {
                return sourceFile
            }
            if (!tmp.exists() || tmp.length() <= 44L) return sourceFile
            tmp
        }
        val rate = wavSampleRate(src).takeIf { it > 0 } ?: sampleRate
        val docName = if (fromUri) {
            runCatching { DocumentFile.fromSingleUri(context, sourceUri)?.name }.getOrNull()
        } else {
            null
        }
        val stem = (docName ?: src.name)
            .removeSuffix(".wav").removeSuffix(".WAV")
            .ifBlank { "recording" }
        if (fromUri) {
            val tmpDest = File(context.cacheDir, "nidaa_enc_${System.currentTimeMillis()}.m4a")
            if (!encodeWavToAac(src, tmpDest, rate)) {
                tmpDest.delete()
                if (src != sourceFile) runCatching { src.delete() }
                RecordingDiagnostics.log("ENC wav->aac FAILED keep wav uri rate=$rate")
                return sourceFile
            }
            val createdUri = runCatching {
                val treeUri = selectedFolderUri(context) ?: return@runCatching null
                val tree = DocumentFile.fromTreeUri(context, treeUri) ?: return@runCatching null
                tree.createFile("audio/mp4", "$stem.m4a")?.uri
            }.getOrNull()
            if (createdUri != null) {
                val copied = runCatching {
                    context.contentResolver.openOutputStream(createdUri, "w")?.use { out ->
                        FileInputStream(tmpDest).use { input -> input.copyTo(out) }
                    }
                    true
                }.getOrDefault(false)
                tmpDest.delete()
                if (copied) {
                    runCatching { context.contentResolver.delete(sourceUri!!, null, null) }
                    if (src != sourceFile) runCatching { src.delete() }
                    RecordingDiagnostics.log("ENC wav->aac ok uri rate=$rate")
                    return null
                }
            }
            tmpDest.delete()
            if (src != sourceFile) runCatching { src.delete() }
            RecordingDiagnostics.log("ENC wav->aac FAILED keep wav uri rate=$rate")
            return sourceFile
        }
        val destFile = File(src.parentFile, "$stem.m4a")
        return if (encodeWavToAac(src, destFile, rate)) {
            runCatching { src.delete() }
            RecordingDiagnostics.log("ENC wav->aac ok file=${destFile.name} rate=$rate")
            destFile
        } else {
            destFile.delete()
            RecordingDiagnostics.log("ENC wav->aac FAILED keep wav rate=$rate")
            sourceFile
        }
    }

    /** WAV master -> AAC-LC 96 kbps mono via MediaCodec/MediaMuxer. */
    private fun encodeWavToAac(source: File, dest: File, sampleRate: Int): Boolean {
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var input: FileInputStream? = null
        try {
            val encodeBitRate = aacEncodeBitRateForRate(sampleRate)
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, encodeBitRate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            muxer = MediaMuxer(dest.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            input = FileInputStream(source)
            var skipped = 0L
            while (skipped < 44L) {
                val n = input.skip(44L - skipped)
                if (n <= 0L) break
                skipped += n
            }
            val inBuf = ByteArray(8192)
            var read = input.read(inBuf)
            var inputDone = false
            var outputDone = false
            var trackIndex = -1
            var muxerStarted = false
            var samplesWritten = 0L
            val info = MediaCodec.BufferInfo()
            while (!outputDone) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(10_000)
                    if (inIndex >= 0) {
                        val buffer = codec.getInputBuffer(inIndex)
                        if (read < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else if (buffer != null) {
                            buffer.clear()
                            buffer.put(inBuf, 0, read)
                            val ptsUs = samplesWritten * 1_000_000L / sampleRate
                            codec.queueInputBuffer(inIndex, 0, read, ptsUs, 0)
                            samplesWritten += (read / 2).toLong()
                            read = input.read(inBuf)
                        }
                    }
                }
                val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                when (outIndex) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        trackIndex = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> {
                        if (outIndex >= 0) {
                            val outBuf = codec.getOutputBuffer(outIndex)
                            if (outBuf != null && info.size > 0 && muxerStarted) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                muxer.writeSampleData(trackIndex, outBuf, info)
                            }
                            codec.releaseOutputBuffer(outIndex, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                outputDone = true
                            }
                        }
                    }
                }
            }
            return dest.exists() && dest.length() > 0L
        } catch (_: Exception) {
            dest.delete()
            return false
        } finally {
            runCatching { input?.close() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
        }
    }

    /** Sample rate from a WAV header (bytes 24-27, little endian), 0 if unreadable. */
    internal fun wavSampleRate(file: File): Int {
        return try {
            FileInputStream(file).use { input ->
                val header = ByteArray(28)
                val read = input.read(header)
                if (read < 28) {
                    0
                } else {
                    (header[24].toInt() and 0xFF) or
                        ((header[25].toInt() and 0xFF) shl 8) or
                        ((header[26].toInt() and 0xFF) shl 16) or
                        ((header[27].toInt() and 0xFF) shl 24)
                }
            }
        } catch (_: Exception) {
            0
        }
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

    /** Supported automatic cleanup retention windows (0 = keep forever). */
    val RETENTION_OPTIONS: List<Int> = listOf(0, 7, 30, 90)

    data class StorageSummary(
        val count: Int,
        val totalBytes: Long,
        val availableBytes: Long,
        val legacyCount: Int
    )

    internal fun retentionLabel(days: Int): String = when (days) {
        7 -> "حذف تلقائي بعد 7 أيام"
        30 -> "حذف تلقائي بعد 30 يومًا"
        90 -> "حذف تلقائي بعد 90 يومًا"
        else -> "بدون حذف تلقائي"
    }

    internal fun isExpiredForRetention(
        lastModifiedMillis: Long,
        retentionDays: Int,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (retentionDays <= 0) return false
        val maxAgeMillis = retentionDays.toLong() * 24L * 60L * 60L * 1000L
        return (nowMillis - lastModifiedMillis) > maxAgeMillis
    }

    fun computeStorageSummary(
        context: Context,
        items: List<RecordingFile>
    ): StorageSummary {
        val total = items.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val legacy = items.count { it.isLegacyExternal }
        val freeBytes = runCatching {
            val stat = StatFs(recordingsDir(context).absolutePath)
            stat.availableBytes.coerceAtLeast(0L)
        }.getOrDefault(0L)
        return StorageSummary(
            count = items.size,
            totalBytes = total,
            availableBytes = freeBytes,
            legacyCount = legacy
        )
    }

    fun deleteRecording(context: Context, rec: RecordingFile): Boolean = runCatching {
        if (rec.uri != null) {
            context.contentResolver.delete(rec.uri, null, null) > 0
        } else {
            rec.file?.delete() == true
        }
    }.getOrDefault(false)

    fun pruneExpiredRecordings(
        context: Context,
        retentionDays: Int = DialPrefs(context).recordingRetentionDays,
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        if (retentionDays <= 0) return 0
        val activePath = activeFile?.absolutePath
        val activeUriStr = activeUri?.toString()
        var removed = 0
        for (rec in listRecordings(context)) {
            if (activePath != null && rec.file?.absolutePath == activePath) continue
            if (activeUriStr != null && rec.uri?.toString() == activeUriStr) continue
            if (isExpiredForRetention(rec.lastModifiedMillis, retentionDays, nowMillis)) {
                if (deleteRecording(context, rec)) removed++
            }
        }
        return removed
    }

    fun deleteRecordingsOlderThan(
        context: Context,
        days: Int,
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        if (days <= 0) return 0
        return pruneExpiredRecordings(context, days, nowMillis)
    }

    fun deleteAllRecordings(context: Context): Int {
        val activePath = activeFile?.absolutePath
        val activeUriStr = activeUri?.toString()
        var removed = 0
        for (rec in listRecordings(context)) {
            if (activePath != null && rec.file?.absolutePath == activePath) continue
            if (activeUriStr != null && rec.uri?.toString() == activeUriStr) continue
            if (deleteRecording(context, rec)) removed++
        }
        return removed
    }

    /**
     * Copies any legacy unencrypted external recordings into private internal
     * app storage (`filesDir/Recordings`) and removes each external original
     * only after verifying exact byte length. Returns count migrated.
     */
    fun migrateLegacyExternalToInternal(context: Context): Int {
        val legacyDir = legacyExternalRecordingsDir(context) ?: return 0
        val targetDir = recordingsDir(context)
        val files = legacyDir.listFiles { f ->
            f.isFile && isSupportedRecordingName(f.name) && f.length() > 0L
        } ?: return 0
        var migrated = 0
        for (src in files) {
            try {
                var dest = File(targetDir, src.name)
                if (dest.exists()) {
                    val dot = src.name.lastIndexOf('.')
                    val stem = if (dot > 0) src.name.substring(0, dot) else src.name
                    val ext = if (dot > 0) src.name.substring(dot) else ""
                    dest = File(targetDir, "${stem}_migrated_${System.currentTimeMillis()}$ext")
                }
                FileInputStream(src).use { input ->
                    FileOutputStream(dest).use { out -> input.copyTo(out) }
                }
                dest.setLastModified(src.lastModified())
                if (dest.exists() && dest.length() == src.length()) {
                    if (src.delete()) migrated++
                } else {
                    dest.delete()
                }
            } catch (_: Exception) {
                // Keep original untouched on any I/O error.
            }
        }
        return migrated
    }

    internal fun formatStorageBytes(bytes: Long): String {
        if (bytes < 1024L * 1024L * 1024L) return formatFileSize(bytes)
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }

    /**
     * Faster probe window for telephony-line sources so blocked Android 10
     * captures fail over before losing the opening seconds of the call.
     */
    internal fun verifyDelayForCandidate(attempt: RecordingPlan.CaptureCandidate): Long =
        when (attempt.kind) {
            RecordingPlan.CaptureKind.DIGITAL_LINE,
            RecordingPlan.CaptureKind.DUAL_DOWNLINK_MIC -> DIGITAL_VERIFY_DELAY_MS
            else -> RecordingPlan.VERIFY_DELAY_MS
        }

    /**
     * Only reset AudioManager to MODE_NORMAL once no call remains active,
     * preventing mid-call routing drops on Android 10 / MediaTek HALs.
     */
    internal fun shouldReleaseAudioModeNow(hasActiveCalls: Boolean): Boolean = !hasActiveCalls

    /**
     * Ordered MediaRecorder audio source calibration for Android 10:
     * prefers VOICE_RECOGNITION (no default AEC/NS that strips far-end speaker
     * voice) over plain MIC, keeping VOICE_COMMUNICATION last unless explicitly
     * requested because it mandates acoustic echo cancellation.
     */
    internal fun mediaRecorderFallbackSources(
        requestedSource: Int,
        accessibilityArmed: Boolean,
        onSpeaker: Boolean
    ): List<Int> = when (requestedSource) {
        RecordingPlan.SRC_VOICE_COMMUNICATION -> listOf(
            RecordingPlan.SRC_VOICE_COMMUNICATION,
            RecordingPlan.SRC_VOICE_RECOGNITION,
            RecordingPlan.SRC_MIC
        )
        RecordingPlan.SRC_VOICE_RECOGNITION -> listOf(
            RecordingPlan.SRC_VOICE_RECOGNITION,
            RecordingPlan.SRC_MIC,
            RecordingPlan.SRC_VOICE_COMMUNICATION
        )
        else -> if (accessibilityArmed || onSpeaker) {
            listOf(
                RecordingPlan.SRC_VOICE_RECOGNITION,
                RecordingPlan.SRC_MIC,
                RecordingPlan.SRC_VOICE_COMMUNICATION
            )
        } else {
            listOf(
                RecordingPlan.SRC_VOICE_RECOGNITION,
                requestedSource,
                RecordingPlan.SRC_VOICE_COMMUNICATION
            )
        }
    }.distinct()

    internal fun mediaRecorderSampleRates(requestedRate: Int): List<Int> =
        listOf(48_000, requestedRate, 16_000, 8_000).filter { it > 0 }.distinct()

    internal fun mediaRecorderBitRateForRate(sampleRate: Int): Int = when {
        sampleRate >= 44_100 -> 128_000
        sampleRate >= 16_000 -> 64_000
        else -> 32_000
    }

    internal fun aacEncodeBitRateForRate(sampleRate: Int): Int = when {
        sampleRate >= 24_000 -> 96_000
        sampleRate >= 16_000 -> 64_000
        else -> 32_000
    }

    internal fun mediaRecorderSourceLabel(sourceId: Int, onSpeaker: Boolean): String {
        val suffix = if (onSpeaker) " + مكبر" else ""
        return when (sourceId) {
            RecordingPlan.SRC_VOICE_RECOGNITION -> "تعرف صوتي بديل$suffix"
            RecordingPlan.SRC_VOICE_COMMUNICATION -> "ميكروفون اتصال بديل$suffix"
            else -> "ميكروفون$suffix"
        }
    }

    private const val DIGITAL_VERIFY_DELAY_MS = 1_200L
    private const val SILENCED_FAILOVER_MS = 700L
    private const val SILENCE_WARN_MILLIS = 4000L
}
