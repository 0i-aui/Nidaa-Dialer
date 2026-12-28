package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallRecorderTest {

    @Test
    fun buildsMaskedFileNameWithoutFullNumber() {
        val name = CallRecorder.buildFileName("+20 100-123-4567", 1_700_000_000_000L)
        assertTrue(name.startsWith("call_"))
        assertTrue(name.endsWith("_xxxx4567.m4a"))
        assertFalse(name.contains("201001234567"))
    }

    @Test
    fun buildsFallbackFileNameWhenNumberMissing() {
        val name = CallRecorder.buildFileName(null, 1_700_000_000_000L)
        assertTrue(name.startsWith("call_"))
        assertTrue(name.endsWith("_unknown.m4a"))
    }

    @Test
    fun formatsFileSizes() {
        assertEquals("512 B", CallRecorder.formatFileSize(512L))
        assertEquals("2.0 KB", CallRecorder.formatFileSize(2048L))
        assertEquals("1.5 MB", CallRecorder.formatFileSize(1572864L))
    }

    @Test
    fun extractsNumberFromFileName() {
        assertEquals(
            "+201001234567",
            CallRecorder.extractNumberFromFileName("call_20261226_210800_+201001234567.m4a")
        )
        assertEquals(
            "+201001234567",
            CallRecorder.extractNumberFromFileName("call_20261226_210800_+201001234567.wav")
        )
        assertEquals(
            null,
            CallRecorder.extractNumberFromFileName("call_20261226_210800_unknown.m4a")
        )
        assertEquals(null, CallRecorder.extractNumberFromFileName("other.m4a"))
        // New masked names still parse (UI shows them as ••••4567).
        assertEquals(
            "xxxx4567",
            CallRecorder.extractNumberFromFileName("call_20261226_210800_xxxx4567.wav")
        )
    }

    private fun rec(name: String, legacy: Boolean = false) = CallRecorder.RecordingFile(
        file = null, uri = null, name = name,
        lastModifiedMillis = 0L, sizeBytes = 1024L, isLegacyExternal = legacy
    )

    @Test
    fun recordingsTabTitlesPreferContactNameThenMaskedLabel() {
        val masked = rec("call_20261228_120000_xxxx4567.wav")
        assertEquals("أحمد سماح", CallRecorder.recordingDisplayTitle(masked, "أحمد سماح"))
        assertEquals("تسجيل ••••4567", CallRecorder.recordingDisplayTitle(masked, null))
        val renamed = rec("مكالمة مهمة.m4a")
        assertEquals("مكالمة مهمة", CallRecorder.recordingDisplayTitle(renamed, null))
        assertEquals("••••4567", CallRecorder.recordingNumberLabel("xxxx4567"))
        assertEquals("+201001234567", CallRecorder.recordingNumberLabel("+201001234567"))
    }

    @Test
    fun recordingsTabSourceLabelsAndSearch() {
        assertEquals("داخلي محمي", CallRecorder.recordingSourceLabel(rec("call_x_xxxx4567.wav")))
        assertEquals(
            "تخزين خارجي قديم",
            CallRecorder.recordingSourceLabel(rec("call_x_1234.wav", legacy = true))
        )
        val masked = rec("call_20261228_120000_xxxx4567.wav")
        assertTrue(CallRecorder.matchesRecordingSearch(masked, "أحمد", "أحمد"))
        assertTrue(CallRecorder.matchesRecordingSearch(masked, null, "4567"))
        assertTrue(CallRecorder.matchesRecordingSearch(masked, null, "داخلي"))
        assertTrue(CallRecorder.matchesRecordingSearch(masked, null, ""))
        assertFalse(CallRecorder.matchesRecordingSearch(masked, null, "غيرموجود"))
    }

    @Test
    fun renameSanitizesBaseNameAndKeepsExtension() {
        assertEquals("أحمد test 1", CallRecorder.sanitizeRecordingBaseName("  أحمد:test/1  "))
        assertEquals("", CallRecorder.sanitizeRecordingBaseName("   "))
        assertEquals(
            "أحمد test 1.wav",
            CallRecorder.recordingFileNameWithExt("أحمد:test/1", "call_old.wav")
        )
        assertEquals(
            "call_old.m4a",
            CallRecorder.recordingFileNameWithExt("  ", "call_old.m4a")
        )
    }

    @Test
    fun buildsMaskedWavFileName() {
        val name = CallRecorder.buildFileName("+20 100-123-4567", 1_700_000_000_000L, "wav")
        assertTrue(name.startsWith("call_"))
        assertTrue(name.endsWith("_xxxx4567.wav"))
    }
    @Test
    fun wavSampleRateReadsHeaderLittleEndian() {
        // The AAC encoder trusts the WAV master's own header rate over
        // the requested rate, so a wrong parse would pitch-shift audio.
        val header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            putInt(24, 48_000)
        }.array()
        val file = java.io.File.createTempFile("nidaa_wav_rate", ".wav")
        try {
            file.writeBytes(header)
            assertEquals(48_000, CallRecorder.wavSampleRate(file))
        } finally {
            file.delete()
        }
        assertEquals(0, CallRecorder.wavSampleRate(java.io.File("/nonexistent/nidaa.wav")))
    }

}
