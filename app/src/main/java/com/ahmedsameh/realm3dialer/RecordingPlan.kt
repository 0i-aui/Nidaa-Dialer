package com.ahmedsameh.realm3dialer

/**
 * Pure, JVM-testable recording-candidate policy for Android 10 / Realme 3.
 *
 * Why this exists: since Android 10, capturing the telephony stream itself
 * (`VOICE_CALL` / `VOICE_DOWNLINK`) requires the signature-level
 * `CAPTURE_AUDIO_OUTPUT` permission, which ordinary sideloaded apps cannot
 * hold. On such devices those sources either fail to open or — worse —
 * open successfully and deliver digital silence (or uplink-only audio).
 * A recorder that commits to the first source that merely *opens* therefore
 * records silence (or one side) while claiming success.
 *
 * The plan is a short ordered candidate list. [CallRecorder] tries them in
 * order and *verifies actual non-zero audio* shortly after each start; a
 * candidate that stays silent is discarded and the next one takes over.
 * Microphone candidates are always labelled honestly as microphone-only:
 * the other party is then only picked up acoustically through the
 * earpiece/speaker, never as a digital line recording.
 *
 * Speakerphone ordering (v1.2.0): when the far end is played through the
 * loudspeaker, the platform voice-processing chain (AEC/NS) treats that
 * loudspeaker audio as echo of the user's own voice and cancels it in the
 * microphone capture — the other party ends up "practically absent" even
 * with the speaker on. Two defences, both applied here:
 *  1. Every microphone PCM candidate sets [CaptureCandidate.disableCallEffects]
 *     so [AudioPcmRecorder] explicitly disables AcousticEchoCanceler,
 *     NoiseSuppressor and AutomaticGainControl on its audio session.
 *  2. When the call is on the speakerphone (or the auto-speaker option is
 *     about to switch it there), the plain microphone candidate goes first
 *     — ahead of VOICE_CALL, whose non-zero uplink-only audio on some ROMs
 *     would otherwise pass verification and lock in a one-sided recording
 *     mislabelled as a direct line.
 */
object RecordingPlan {

    // Values mirror android.media.MediaRecorder.AudioSource constants.
    const val SRC_MIC = 1
    const val SRC_VOICE_DOWNLINK = 3
    const val SRC_VOICE_CALL = 4
    const val SRC_VOICE_RECOGNITION = 6

    /** How long a PCM candidate may run before its audio must be non-zero. */
    const val VERIFY_DELAY_MS = 2_000L

    /** Sampler/watchdog tick while recording. */
    const val SAMPLE_INTERVAL_MS = 500L

    enum class CaptureKind { DIGITAL_LINE, DUAL_DOWNLINK_MIC, MIC_A11Y, MIC }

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
         * True for microphone captures: explicitly disable the platform
         * AEC/NS/AGC effects on this audio session so far-end speakerphone
         * audio is not cancelled as "echo" of the near-end voice.
         */
        val disableCallEffects: Boolean = false
    )

    fun buildCandidates(accessibilityArmed: Boolean): List<CaptureCandidate> = buildCandidates(accessibilityArmed, onSpeaker = false)

    fun buildCandidates(accessibilityArmed: Boolean, onSpeaker: Boolean): List<CaptureCandidate> {
        val micKind = if (accessibilityArmed) CaptureKind.MIC_A11Y else CaptureKind.MIC
        val micLabel = if (accessibilityArmed) "ميكروفون (Cube Helper)" else "ميكروفون معزّز"
        // Plain microphone first on speakerphone: least platform voice
        // processing, and the software AGC/high-pass stack in
        // AudioPcmRecorder lifts the quiet far end picked up acoustically.
        val plainMic = CaptureCandidate(
            micKind, SRC_MIC, null,
            usePcm = true, sampleRate = 16_000, enableAgc = true,
            label = if (onSpeaker) "$micLabel + مكبر" else micLabel,
            micOnly = true, disableCallEffects = true
        )
        val recognitionMic = CaptureCandidate(
            micKind, SRC_VOICE_RECOGNITION, null,
            usePcm = true, sampleRate = 16_000, enableAgc = true,
            label = micLabel,
            micOnly = true, disableCallEffects = true
        )
        val digitalLine = CaptureCandidate(
            CaptureKind.DIGITAL_LINE, SRC_VOICE_CALL, null,
            usePcm = true, sampleRate = 16_000, enableAgc = false,
            label = "الخط المباشر", micOnly = false, disableCallEffects = false
        )
        val dualTrack = CaptureCandidate(
            CaptureKind.DUAL_DOWNLINK_MIC, SRC_VOICE_DOWNLINK, SRC_MIC,
            usePcm = true, sampleRate = 16_000, enableAgc = false,
            label = "خط + ميكروفون", micOnly = false, disableCallEffects = true
        )
        // Last resort: MediaRecorder microphone (effects not controllable;
        // unverifiable in advance, hence only reached if PCM cannot open).
        val mediaRecorderMic = CaptureCandidate(
            CaptureKind.MIC, SRC_MIC, null,
            usePcm = false, sampleRate = 16_000, enableAgc = false,
            label = "ميكروفون", micOnly = true, disableCallEffects = false
        )
        return if (onSpeaker) {
            listOf(plainMic, recognitionMic, digitalLine, dualTrack, mediaRecorderMic)
        } else {
            listOf(digitalLine, dualTrack, recognitionMic, plainMic, mediaRecorderMic)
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
}

