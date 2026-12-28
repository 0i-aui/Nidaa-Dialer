package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingPlanTest {

    @Test
    fun candidatesStartWithDigitalAttemptsAndEndWithHonestMicrophone() {
        val candidates = RecordingPlan.buildCandidates(accessibilityArmed = false)
        assertEquals(5, candidates.size)
        assertEquals(RecordingPlan.CaptureKind.DIGITAL_LINE, candidates[0].kind)
        assertFalse(candidates[0].micOnly)
        assertTrue(candidates[0].usePcm)
        assertEquals(RecordingPlan.CaptureKind.DUAL_DOWNLINK_MIC, candidates[1].kind)
        assertEquals(RecordingPlan.SRC_VOICE_DOWNLINK, candidates[1].primarySource)
        assertEquals(RecordingPlan.SRC_MIC, candidates[1].secondarySource)
        assertFalse(candidates[1].micOnly)
        assertEquals(RecordingPlan.SRC_VOICE_RECOGNITION, candidates[2].primarySource)
        assertTrue(candidates[2].micOnly)
        assertTrue(candidates[2].enableAgc)
        assertTrue(candidates[3].micOnly)
        assertTrue(candidates[3].enableAgc)
        assertFalse(candidates[4].usePcm)
        assertTrue(candidates[4].micOnly)
    }

    @Test
    fun microphoneCandidatesDisablePlatformCallEffects() {
        // AEC/NS/AGC cancel far-end loudspeaker audio as "echo"; microphone
        // PCM candidates must explicitly disable those effects.
        val candidates = RecordingPlan.buildCandidates(accessibilityArmed = false, onSpeaker = false)
        candidates.filter { it.micOnly && it.usePcm }.forEach { candidate ->
            assertTrue(candidate.disableCallEffects)
        }
        assertFalse(candidates[0].disableCallEffects)
        assertFalse(candidates[4].disableCallEffects) // MediaRecorder: not controllable
    }

    @Test
    fun speakerphoneOrderStartsWithRecognitionMicrophoneWhenNotArmed() {
        // v1.3.0: on speakerphone VOICE_RECOGNITION (no default effects)
        // now precedes the plain microphone, which on MediaTek in-call
        // capture reproduced the user's one-sided recordings. Both stay
        // ahead of VOICE_CALL, whose uplink-only audio could otherwise
        // lock in a one-sided recording mislabelled as a direct line.
        val candidates = RecordingPlan.buildCandidates(accessibilityArmed = false, onSpeaker = true)
        assertEquals(5, candidates.size)
        assertEquals(RecordingPlan.SRC_VOICE_RECOGNITION, candidates[0].primarySource)
        assertTrue(candidates[0].micOnly)
        assertTrue(candidates[0].disableCallEffects)
        assertEquals(RecordingPlan.SRC_MIC, candidates[1].primarySource)
        assertTrue(candidates[1].label.contains("مكبر"))
        assertEquals(RecordingPlan.CaptureKind.DIGITAL_LINE, candidates[2].kind)
        assertEquals(RecordingPlan.SRC_VOICE_CALL, candidates[2].primarySource)
        assertFalse(candidates[4].usePcm)
        assertTrue(candidates.none { it.kind == RecordingPlan.CaptureKind.CUBE_RECOGNITION })
    }

    @Test
    fun speakerphoneCubeCandidateFirstWhenAccessibilityArmed() {
        // Cube ACR's Android 10 recipe: VOICE_RECOGNITION + forced
        // in-communication mode + loudspeaker, first when the
        // accessibility path is armed and the call is on the speaker.
        val candidates = RecordingPlan.buildCandidates(accessibilityArmed = true, onSpeaker = true)
        assertEquals(6, candidates.size)
        val cube = candidates[0]
        assertEquals(RecordingPlan.CaptureKind.CUBE_RECOGNITION, cube.kind)
        assertEquals(RecordingPlan.SRC_VOICE_RECOGNITION, cube.primarySource)
        assertTrue(cube.forceCommunicationMode)
        assertTrue(cube.requireSpeaker)
        assertTrue(cube.micOnly)
        assertTrue(cube.disableCallEffects)
        assertTrue(cube.label.contains("Cube Helper"))
        assertEquals(RecordingPlan.SRC_VOICE_RECOGNITION, candidates[1].primarySource)
        assertEquals(RecordingPlan.CaptureKind.MIC_A11Y, candidates[1].kind)
        assertFalse(candidates.last().usePcm)
    }

    @Test
    fun cubeCandidateAbsentWithoutSpeakerphone() {
        // Forcing communication mode is intrusive; on the earpiece the
        // plan stays exactly the pre-Cube order.
        val candidates = RecordingPlan.buildCandidates(accessibilityArmed = true, onSpeaker = false)
        assertTrue(candidates.none { it.kind == RecordingPlan.CaptureKind.CUBE_RECOGNITION })
        assertTrue(candidates.none { it.forceCommunicationMode })
        assertEquals(RecordingPlan.CaptureKind.DIGITAL_LINE, candidates[0].kind)
    }

    @Test
    fun accessibilityArmedLabelsCubeHelperCandidate() {
        val candidates = RecordingPlan.buildCandidates(accessibilityArmed = true)
        assertEquals(RecordingPlan.CaptureKind.MIC_A11Y, candidates[2].kind)
        assertTrue(candidates[2].label.contains("Cube Helper"))
        assertTrue(candidates[2].micOnly)
    }

    @Test
    fun digitalSilenceIsExactlyZeroAndRejected() {
        val candidates = RecordingPlan.buildCandidates(accessibilityArmed = false)
        // Digital line: silent bytes are rejected, any real peak passes.
        assertFalse(RecordingPlan.isAudible(candidates[0], peakAmplitude = 0, primaryPeakAmplitude = 0))
        assertTrue(RecordingPlan.isAudible(candidates[0], peakAmplitude = 1, primaryPeakAmplitude = 0))
        // Dual track: loud microphone cannot disguise a silent downlink.
        assertFalse(RecordingPlan.isAudible(candidates[1], peakAmplitude = 5000, primaryPeakAmplitude = 0))
        assertTrue(RecordingPlan.isAudible(candidates[1], peakAmplitude = 5000, primaryPeakAmplitude = 3))
        // Microphone: acoustic noise floor is non-zero even when quiet.
        assertFalse(RecordingPlan.isAudible(candidates[2], peakAmplitude = 0, primaryPeakAmplitude = 0))
        assertTrue(RecordingPlan.isAudible(candidates[2], peakAmplitude = 10, primaryPeakAmplitude = 0))
    }

    @Test
    fun settingsBackupAcceptsLegacyHeaderAndWritesNewHeader() {
        val parsed = SettingsBackup.parse("MUTASIL_BACKUP_V1\naccent_theme=1\n")
        assertNotNull(parsed)
        assertEquals(mapOf("accent_theme" to "1"), parsed)
        val serialized = SettingsBackup.serialize(mapOf("accent_theme" to "1"))
        assertTrue(serialized.startsWith("NIDAA_BACKUP_V1\n"))
        assertEquals(mapOf("accent_theme" to "1"), SettingsBackup.parse(serialized))
    }
}
