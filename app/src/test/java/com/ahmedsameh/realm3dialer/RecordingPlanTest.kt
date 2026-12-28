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
        // v1.4.0: untouched capture — no software AGC/limiter on any candidate.
        assertFalse(candidates[2].enableAgc)
        assertTrue(candidates[3].micOnly)
        assertFalse(candidates[3].enableAgc)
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
        // v1.4.0: plain MIC PCM candidate removed while accessibility is
        // enabled (Claude production rule), so 5 instead of 6.
        assertEquals(5, candidates.size)
        assertFalse(candidates.any { it.usePcm && it.primarySource == RecordingPlan.SRC_MIC })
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
        assertEquals(4, candidates.size)
        assertFalse(candidates.any { it.usePcm && it.primarySource == RecordingPlan.SRC_MIC })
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
    @Test
    fun allPcmCandidatesUse48kWithoutSoftwareAgc() {
        // v1.4.0 capture contract: every PCM candidate requests 48 kHz
        // mono untouched capture (16 kHz is only the AudioPcmRecorder
        // fallback when the HAL refuses 48 kHz) and no candidate enables
        // the software AGC/high-pass/limiter chain. The MediaRecorder
        // last resort keeps its own 16 kHz settings.
        val variants = listOf(
            RecordingPlan.buildCandidates(accessibilityArmed = false, onSpeaker = false),
            RecordingPlan.buildCandidates(accessibilityArmed = false, onSpeaker = true),
            RecordingPlan.buildCandidates(accessibilityArmed = true, onSpeaker = false),
            RecordingPlan.buildCandidates(accessibilityArmed = true, onSpeaker = true)
        )
        variants.flatten().filter { it.usePcm }.forEach { candidate ->
            assertEquals(48_000, candidate.sampleRate)
            assertFalse(candidate.enableAgc)
        }
        assertEquals(16_000, variants.flatten().last().sampleRate)
    }

    @Test
    fun plainMicCandidateSkippedWhileAccessibilityEnabled() {
        // Claude v1.4.0 production rule: skip MIC/UNPROCESSED while our
        // accessibility service is enabled; keep plain MIC otherwise.
        val armedSpeaker = RecordingPlan.buildCandidates(accessibilityArmed = true, onSpeaker = true)
        assertFalse(armedSpeaker.any { it.usePcm && it.primarySource == RecordingPlan.SRC_MIC })
        val armedEarpiece = RecordingPlan.buildCandidates(accessibilityArmed = true, onSpeaker = false)
        assertFalse(armedEarpiece.any { it.usePcm && it.primarySource == RecordingPlan.SRC_MIC })
        val unarmedSpeaker = RecordingPlan.buildCandidates(accessibilityArmed = false, onSpeaker = true)
        assertTrue(unarmedSpeaker.any { it.usePcm && it.primarySource == RecordingPlan.SRC_MIC })
    }

    @Test
    fun labProfilesMatchClaudeSpecExactly() {
        // Run 1 (accessibility ON): A untouched mode, B forced comm mode,
        // C release NORMAL then A again. Run 2 (OFF): D UNPROCESSED only
        // with the device property, E MIC, both forced comm mode.
        val profiles = RecordingPlan.LAB_PROFILES
        assertEquals(5, profiles.size)
        assertEquals(listOf("A", "B", "C", "D", "E"), profiles.map { it.id })

        val a = RecordingPlan.labProfile("A")!!
        assertEquals(RecordingPlan.SRC_VOICE_RECOGNITION, a.source)
        assertFalse(a.forceCommunicationMode)
        assertFalse(a.releaseModeFirst)
        assertEquals(RecordingPlan.LabAccessibility.ON, a.accessibility)

        val b = RecordingPlan.labProfile("B")!!
        assertEquals(RecordingPlan.SRC_VOICE_RECOGNITION, b.source)
        assertTrue(b.forceCommunicationMode)

        val c = RecordingPlan.labProfile("C")!!
        assertEquals(RecordingPlan.SRC_VOICE_RECOGNITION, c.source)
        assertTrue(c.releaseModeFirst)
        assertFalse(c.forceCommunicationMode)

        val d = RecordingPlan.labProfile("D")!!
        assertEquals(RecordingPlan.SRC_UNPROCESSED, d.source)
        assertTrue(d.requiresUnprocessedProperty)
        assertTrue(d.forceCommunicationMode)
        assertEquals(RecordingPlan.LabAccessibility.OFF, d.accessibility)

        val e = RecordingPlan.labProfile("E")!!
        assertEquals(RecordingPlan.SRC_MIC, e.source)
        assertTrue(e.forceCommunicationMode)
        assertEquals(RecordingPlan.LabAccessibility.OFF, e.accessibility)

        assertEquals(48_000, RecordingPlan.LAB_SAMPLE_RATE)
        assertEquals(16_000, RecordingPlan.LAB_FALLBACK_RATE)
        assertEquals(20_000L, RecordingPlan.LAB_DURATION_MS)
    }

}
