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
