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

    @Test
    fun buildsMaskedWavFileName() {
        val name = CallRecorder.buildFileName("+20 100-123-4567", 1_700_000_000_000L, "wav")
        assertTrue(name.startsWith("call_"))
        assertTrue(name.endsWith("_xxxx4567.wav"))
    }
}
