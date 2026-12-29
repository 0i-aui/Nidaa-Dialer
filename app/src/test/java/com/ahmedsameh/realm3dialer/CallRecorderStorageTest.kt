package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallRecorderStorageTest {

    @Test
    fun retentionOptionsAndLabelsAreConsistent() {
        assertEquals(listOf(0, 7, 30, 90), CallRecorder.RETENTION_OPTIONS)
        assertEquals("بدون حذف تلقائي", CallRecorder.retentionLabel(0))
        assertEquals("حذف تلقائي بعد 7 أيام", CallRecorder.retentionLabel(7))
        assertEquals("حذف تلقائي بعد 30 يومًا", CallRecorder.retentionLabel(30))
        assertEquals("حذف تلقائي بعد 90 يومًا", CallRecorder.retentionLabel(90))
        assertEquals("بدون حذف تلقائي", CallRecorder.retentionLabel(-5))
    }

    @Test
    fun expiryCheckHonorsRetentionWindow() {
        val now = 100L * 24L * 60L * 60L * 1000L
        val tenDaysAgo = now - (10L * 24L * 60L * 60L * 1000L)
        val fiveDaysAgo = now - (5L * 24L * 60L * 60L * 1000L)

        assertFalse(CallRecorder.isExpiredForRetention(tenDaysAgo, retentionDays = 0, nowMillis = now))
        assertTrue(CallRecorder.isExpiredForRetention(tenDaysAgo, retentionDays = 7, nowMillis = now))
        assertFalse(CallRecorder.isExpiredForRetention(fiveDaysAgo, retentionDays = 7, nowMillis = now))
        assertFalse(CallRecorder.isExpiredForRetention(tenDaysAgo, retentionDays = 30, nowMillis = now))
    }

    @Test
    fun formatStorageBytesHandlesGbAndSmallerUnits() {
        assertEquals("512 B", CallRecorder.formatStorageBytes(512L))
        assertEquals("2.0 KB", CallRecorder.formatStorageBytes(2048L))
        assertEquals("1.5 MB", CallRecorder.formatStorageBytes(1572864L))
        assertEquals("2.00 GB", CallRecorder.formatStorageBytes(2L * 1024L * 1024L * 1024L))
    }

    @Test
    fun retentionPolicyRoundTripsThroughSettingsBackup() {
        val serialized = SettingsBackup.serialize(mapOf("recording_retention_days" to "30"))
        val parsed = SettingsBackup.parse(serialized)
        assertEquals("30", parsed?.get("recording_retention_days"))
        val legacy = SettingsBackup.parse("NIDAA_BACKUP_V1\nauto_record_calls=true\n")
        assertNull(legacy?.get("recording_retention_days"))
    }

    @Test
    fun digitalCandidatesUseFasterFailoverDelayThanMicCandidates() {
        val candidates = RecordingPlan.buildCandidates(accessibilityArmed = false, onSpeaker = false)
        assertEquals(1_200L, CallRecorder.verifyDelayForCandidate(candidates[0])) // DIGITAL_LINE
        assertEquals(1_200L, CallRecorder.verifyDelayForCandidate(candidates[1])) // DUAL_DOWNLINK_MIC
        assertEquals(RecordingPlan.VERIFY_DELAY_MS, CallRecorder.verifyDelayForCandidate(candidates[2])) // VOICE_RECOGNITION
        assertEquals(RecordingPlan.VERIFY_DELAY_MS, CallRecorder.verifyDelayForCandidate(candidates[3])) // MIC
    }

    @Test
    fun audioModeReleaseIsDeferredWhileCallIsActive() {
        assertFalse(CallRecorder.shouldReleaseAudioModeNow(hasActiveCalls = true))
        assertTrue(CallRecorder.shouldReleaseAudioModeNow(hasActiveCalls = false))
    }
}
