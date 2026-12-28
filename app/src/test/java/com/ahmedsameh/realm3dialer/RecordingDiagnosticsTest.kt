package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import android.telecom.CallAudioState
import org.junit.Test

class RecordingDiagnosticsTest {

    @Test
    fun modeAndRouteNamesUseSpecVocabulary() {
        assertEquals("NORMAL", RecordingDiagnostics.modeName(0))
        assertEquals("IN_CALL", RecordingDiagnostics.modeName(2))
        assertEquals("IN_COMMUNICATION", RecordingDiagnostics.modeName(3))
        assertEquals("none", RecordingDiagnostics.routeName(null))
        assertEquals("SPEAKER", RecordingDiagnostics.routeName(CallAudioState.ROUTE_SPEAKER))
    }

    @Test
    fun sourceNamesCoverLabProfiles() {
        assertEquals("MIC", RecordingDiagnostics.sourceName(1))
        assertEquals("VOICE_RECOGNITION", RecordingDiagnostics.sourceName(6))
        assertEquals("UNPROCESSED", RecordingDiagnostics.sourceName(9))
        assertEquals("UNKNOWN(42)", RecordingDiagnostics.sourceName(42))
    }

    @Test
    fun levelLineHasAllSpecFields() {
        val line = RecordingDiagnostics.lvlLine(2, 123.4f, 999, 5.0f, 3)
        assertEquals("LVL t=2 rms=123.4 peak=999 zeroPct=5.0 clipped=3", line)
    }

    @Test
    fun hwAndStopLinesHaveAllSpecFields() {
        assertTrue(RecordingDiagnostics.hwLine("true", listOf("7")).contains("unprocessedProp=true"))
        assertTrue(RecordingDiagnostics.hwLine(null, emptyList()).contains("activeMics=0"))
        assertEquals("STOP modeAfterRelease=NORMAL(0)", RecordingDiagnostics.stopLine(0))
    }

    @Test
    fun startAndEnvLinesHaveAllSpecFields() {
        val start = RecordingDiagnostics.startLine("lab-B", 6, 48_000, null)
        assertTrue(start.contains("profile=lab-B"))
        assertTrue(start.contains("src=VOICE_RECOGNITION(6)"))
        assertTrue(start.contains("reqRate=48000"))
        val env = RecordingDiagnostics.envLineValues(0, CallAudioState.ROUTE_SPEAKER, 7, 10, true, false, 100, true)
        assertTrue(env.contains("mode=NORMAL"))
        assertTrue(env.contains("route=SPEAKER"))
        assertTrue(env.contains("vol=7/10"))
        assertTrue(env.contains("a11yEnabled=true"))
        assertTrue(env.contains("a11yConnected=false"))
        assertTrue(env.contains("procImportance=100"))
        assertTrue(env.contains("screenOn=true"))
    }

    @Test
    fun emptyEffectListsRenderAsBracketPair() {
        // effects=[] is the key device-ceiling evidence: it must render
        // exactly like that, never as a claim that effects were disabled.
        assertEquals("[]", RecordingDiagnostics.effectNames(null))
        assertEquals("[]", RecordingDiagnostics.effectNames(emptyList()))
    }
}
