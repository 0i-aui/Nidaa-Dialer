package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CallRecorderTest {

    @Test
    fun buildsSafeFileNameWithNumber() {
        val name = CallRecorder.buildFileName("+20 100-123-4567", 1_700_000_000_000L)
        assertTrue(name.startsWith("call_"))
        assertTrue(name.endsWith("_+201001234567.m4a"))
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
}
