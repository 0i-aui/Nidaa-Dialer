package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Test

class CallDurationTest {

    @Test
    fun formatsMinutesAndHours() {
        assertEquals("00:00", CallDuration.format(0L))
        assertEquals("01:05", CallDuration.format(65_000L))
        assertEquals("1:02:03", CallDuration.format(3_723_000L))
    }

    @Test
    fun wallClockConnectTime() {
        assertEquals(
            90_000L,
            CallDuration.elapsedMillis(1_000_000L, 1_090_000L, 5_000L)
        )
    }

    @Test
    fun elapsedRealtimeConnectTime() {
        assertEquals(
            30_000L,
            CallDuration.elapsedMillis(100_000L, 1_700_000_000_000L, 130_000L)
        )
    }

    @Test
    fun bogusConnectTimeReadsZero() {
        assertEquals(0L, CallDuration.elapsedMillis(0L, 1_000L, 1_000L))
        assertEquals(
            0L,
            CallDuration.elapsedMillis(10L, 1_700_000_000_000L, 999_999_999L)
        )
    }
}
