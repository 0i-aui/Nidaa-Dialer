package com.ahmedsameh.realm3dialer

/**
 * Pure, JVM-testable recording-candidate policy for Android 10 / Realme 3.
 *
 * Platform facts this encodes (researched for v1.3.0):
 * - Since Android 10, capturing the telephony stream itself
 *   (`VOICE_CALL` / `VOICE_DOWNLINK`) requires the signature-level
 *   `CAPTURE_AUDIO_OUTPUT` permission, which ordinary sideloaded apps cannot
 *   hold. On such devices those sources either fail to open or — worse —
 *   open successfully and deliver digital silence (or uplink-only audio).
 * - AOSP `AudioPolicyService::updateUidStates_l` exempts one case: an
 *   *enabled accessibility service* whose process is in a top /
 *   bound-foreground-service state may capture with `VOICE_RECOGNITION`
 *   (or HOTWORD) even during a call. That is exactly the mechanism
 *   Cube ACR Helper exists to provide: Cube's own Android 10–14 recipe is
 *   "App Connector on + audio source voice recognition (software) +
 *   recording clarity maximum + force in-communication mode", with
 *   "voice call (software)" as fallback, plus auto-on speakerphone.
 * - `VOICE_RECOGNITION` has effects disabled by default (CDD: no default
 *   noise suppression), while `VOICE_COMMUNICATION` mandates AEC — whose
 *   job is to *remove* the far-end signal from the capture. On MediaTek
 *   HALs an ordinary in-call mic capture is routed through the voice/AEC
 *   capture handler, which cancels far-end audio played through the
 *   loudspeaker: the other party is "practically absent" even with the
 *   speaker on. v1.2.0 tried the plain microphone first on speakerphone;
 *   on the user's Realme 3 that still produced one-sided recordings,
 *   which is why v1.3.0 puts the Cube-recipe candidate first instead.
 *
 * The plan is a short ordered candidate list. [CallRecorder] tries them in
 * order, applies each candidate's route preparation (speakerphone /
 * forced communication mode) *before* opening it, and *verifies actual
 * non-zero audio* shortly after each start; a candidate that stays silent
 * is discarded, its route preparation is undone, and the next one takes
 * over. Microphone candidates are always labelled honestly as
 * microphone-only: the other party is then picked up acoustically through
 * the earpiece/speaker, never as a digital line recording, and no claim
 * of two-sided capture is made unless a digital-line candidate proves
 * real audio.
 */
object RecordingPlan {

    // Values mirror android.media.MediaRecorder.AudioSource constants.
    const val SRC_MIC = 1
    const val SRC_VOICE_DOWNLINK = 3
    const val SRC_VOICE_CALL = 4
    const val SRC_VOICE_RECOGNITION = 6
    const val SRC_VOICE_COMMUNICATION = 7
    const val SRC_UNPROCESSED = 9

    /**
     * PCM capture rate for v1.4.0: 48 kHz mono untouched WAV master
     * (AudioPcmRecorder falls back to 16 kHz only if the HAL refuses
     * 48 kHz). The MediaRecorder last-resort candidate keeps 16 kHz.
     */
    const val SAMPLE_RATE_PCM = 48_000
    const val SAMPLE_RATE_FALLBACK = 16_000

    /** How long a PCM candidate may run before its audio must be non-zero. */
    const val VERIFY_DELAY_MS = 2_000L

    /** Sampler/watchdog tick while recording. */
    const val SAMPLE_INTERVAL_MS = 500L

    enum class CaptureKind { DIGITAL_LINE, DUAL_DOWNLINK_MIC, MIC_A11Y, CUBE_RECOGNITION, MIC }

    data class CaptureCandidate(
        val kind: CaptureKind,
        val primarySource: Int,
        val secondarySource: Int?,
        val usePcm: Boolean,
        val sampleRate: Int,
        val enableAgc: Boolean,
        val label: String,
        /** True when only the microphone is captured (other side acoustic only). */
        val micOnly: Boolean,
        /**
         * True for microphone captures: disable the platform AEC/NS/AGC
         * effects on this session so far-end speakerphone audio is not
         * cancelled as "echo" of the near-end voice. Since v1.4.0 this is
         * gated on [android.media.AudioRecordingConfiguration.getEffects]:
         * only effects the active configuration lists are created/disabled,
         * and an empty list is logged as the possible device ceiling.
         */
        val disableCallEffects: Boolean = false,
        /**
         * Cube recipe step: switch the audio manager to
         * `MODE_IN_COMMUNICATION` before opening this candidate. The
         * override is released with `MODE_NORMAL` on stop/failure/call
         * end (v1.4.0) — the previous mode is never restored and
         * `MODE_IN_CALL` is never set by this app.
         */
        val forceCommunicationMode: Boolean = false,
        /**
         * Cube recipe step: ensure the loudspeaker route before opening
         * this candidate. Applied by [CallRecorder].
         */
        val requireSpeaker: Boolean = false
    )

    fun buildCandidates(accessibilityArmed: Boolean): List<CaptureCandidate> = buildCandidates(accessibilityArmed, onSpeaker = false)

    fun buildCandidates(accessibilityArmed: Boolean, onSpeaker: Boolean): List<CaptureCandidate> {
        val micKind = if (accessibilityArmed) CaptureKind.MIC_A11Y else CaptureKind.MIC
        val micLabel = if (accessibilityArmed) "ميكروفون (Cube Helper)" else "ميكروفون معزّز"
        // Cube-recipe candidate (v1.3.0): VOICE_RECOGNITION source (the one
        // source Android 10's audio policy allows an enabled accessibility
        // UID to capture during a call, with effects off by default),
        // forced in-communication mode, loudspeaker first. Only offered
        // when the accessibility path is actually armed, because without
        // it the policy normally silences recognition capture in-call and
        // the forced mode switch would be intrusion without benefit.
        val cubeCandidate = CaptureCandidate(
            CaptureKind.CUBE_RECOGNITION, SRC_VOICE_RECOGNITION, null,
            usePcm = true, sampleRate = SAMPLE_RATE_PCM, enableAgc = false,
            label = "ميكروفون (Cube Helper) + مكبر",
            micOnly = true, disableCallEffects = true,
            forceCommunicationMode = true, requireSpeaker = true
        )
        val recognitionMic = CaptureCandidate(
            micKind, SRC_VOICE_RECOGNITION, null,
            usePcm = true, sampleRate = SAMPLE_RATE_PCM, enableAgc = false,
            label = micLabel,
            micOnly = true, disableCallEffects = true
        )
        // Plain microphone: v1.2.0's speakerphone-first choice. Kept after
        // VOICE_RECOGNITION now: in-call plain-MIC capture on MediaTek is
        // routed through the voice handler and reproduced the user's
        // one-sided recordings, while VOICE_RECOGNITION is the documented
        // no-default-effects source. Since v1.4.0 the plain MIC candidate
        // is skipped entirely while our accessibility service is enabled
        // (it is the processed voice-path source most likely to muffle
        // the far end); it remains available when no accessibility
        // service is armed.
        val plainMic = CaptureCandidate(
            CaptureKind.MIC,
            SRC_MIC, null,
            usePcm = true, sampleRate = SAMPLE_RATE_PCM, enableAgc = false,
            label = if (onSpeaker) "ميكروفون عادي + مكبر" else "ميكروفون عادي",
            micOnly = true, disableCallEffects = true
        )
        val digitalLine = CaptureCandidate(
            CaptureKind.DIGITAL_LINE, SRC_VOICE_CALL, null,
            usePcm = true, sampleRate = SAMPLE_RATE_PCM, enableAgc = false,
            label = "الخط المباشر", micOnly = false, disableCallEffects = false
        )
        val dualTrack = CaptureCandidate(
            CaptureKind.DUAL_DOWNLINK_MIC, SRC_VOICE_DOWNLINK, SRC_MIC,
            usePcm = true, sampleRate = SAMPLE_RATE_PCM, enableAgc = false,
            label = "خط + ميكروفون", micOnly = false, disableCallEffects = true
        )
        // Last resort: MediaRecorder microphone (effects not controllable;
        // unverifiable in advance, hence only reached if PCM cannot open).
        val mediaRecorderMic = CaptureCandidate(
            CaptureKind.MIC, SRC_MIC, null,
            usePcm = false, sampleRate = 16_000, enableAgc = false,
            label = "ميكروفون", micOnly = true, disableCallEffects = false
        )
        // Production default (v1.4.0, unchanged from v1.3.0 until the Lab
        // evidence says otherwise): VOICE_RECOGNITION +
        // MODE_IN_COMMUNICATION first (Cube candidate on speakerphone),
        // then the MediaRecorder fallback. MIC/UNPROCESSED are skipped
        // while the accessibility service is enabled.
        return when {
            onSpeaker && accessibilityArmed -> listOf(
                cubeCandidate, recognitionMic, digitalLine, dualTrack, mediaRecorderMic
            )
            onSpeaker -> listOf(
                recognitionMic, plainMic, digitalLine, dualTrack, mediaRecorderMic
            )
            accessibilityArmed -> listOf(
                digitalLine, dualTrack, recognitionMic, mediaRecorderMic
            )
            else -> listOf(
                digitalLine, dualTrack, recognitionMic, plainMic, mediaRecorderMic
            )
        }
    }

    /**
     * Whether a started candidate has proven it carries real audio.
     * Dual-track candidates must prove their *primary* (downlink) track;
     * everything else must prove some non-zero peak. Digital silence from
     * the Android 10 telephony policy is exactly zero, while even a quiet
     * acoustic microphone has a non-zero noise floor.
     */
    fun isAudible(candidate: CaptureCandidate, peakAmplitude: Int, primaryPeakAmplitude: Int): Boolean =
        when (candidate.kind) {
            CaptureKind.DUAL_DOWNLINK_MIC -> primaryPeakAmplitude > 0
            else -> peakAmplitude > 0
        }

    // -- Recording Lab profiles (v1.4.0, Claude spec) -----------------------
    //
    // Run 1 (accessibility service ON): A = VOICE_RECOGNITION with the
    // audio mode untouched; B = VOICE_RECOGNITION + MODE_IN_COMMUNICATION;
    // C = release our override with MODE_NORMAL, then run A again and
    // verify the mode is back to IN_CALL during a call.
    // Run 2 (accessibility service OFF): D = UNPROCESSED (only when the
    // device property reports support) + MODE_IN_COMMUNICATION;
    // E = MIC + MODE_IN_COMMUNICATION.
    // A and B also run with no call as the loudspeaker baseline.

    enum class LabAccessibility { ON, OFF }

    data class LabProfile(
        val id: String,
        val source: Int,
        val forceCommunicationMode: Boolean,
        val releaseModeFirst: Boolean,
        val accessibility: LabAccessibility,
        val requiresUnprocessedProperty: Boolean,
        val description: String
    )

    const val LAB_SAMPLE_RATE = 48_000
    const val LAB_FALLBACK_RATE = 16_000
    const val LAB_DURATION_MS = 20_000L

    val LAB_PROFILES: List<LabProfile> = listOf(
        LabProfile(
            "A", SRC_VOICE_RECOGNITION,
            forceCommunicationMode = false, releaseModeFirst = false,
            accessibility = LabAccessibility.ON, requiresUnprocessedProperty = false,
            description = "VOICE_RECOGNITION بدون لمس وضع الصوت"
        ),
        LabProfile(
            "B", SRC_VOICE_RECOGNITION,
            forceCommunicationMode = true, releaseModeFirst = false,
            accessibility = LabAccessibility.ON, requiresUnprocessedProperty = false,
            description = "VOICE_RECOGNITION + MODE_IN_COMMUNICATION"
        ),
        LabProfile(
            "C", SRC_VOICE_RECOGNITION,
            forceCommunicationMode = false, releaseModeFirst = true,
            accessibility = LabAccessibility.ON, requiresUnprocessedProperty = false,
            description = "تحرير MODE_NORMAL ثم A مرة أخرى"
        ),
        LabProfile(
            "D", SRC_UNPROCESSED,
            forceCommunicationMode = true, releaseModeFirst = false,
            accessibility = LabAccessibility.OFF, requiresUnprocessedProperty = true,
            description = "UNPROCESSED + MODE_IN_COMMUNICATION"
        ),
        LabProfile(
            "E", SRC_MIC,
            forceCommunicationMode = true, releaseModeFirst = false,
            accessibility = LabAccessibility.OFF, requiresUnprocessedProperty = false,
            description = "MIC + MODE_IN_COMMUNICATION"
        )
    )


    fun labProfile(id: String): LabProfile? = LAB_PROFILES.firstOrNull { it.id == id }
}
