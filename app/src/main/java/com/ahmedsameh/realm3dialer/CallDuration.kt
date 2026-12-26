package com.ahmedsameh.realm3dialer

import java.util.Locale

/** Pure call-duration formatting, kept free of Android APIs for tests. */
object CallDuration {

    const val MAX_PLAUSIBLE_MILLIS: Long = 24L * 60L * 60L * 1000L

    /**
     * Elapsed millis from Telecom's connect timestamp, which different
     * builds report on the wall clock or the elapsed-realtime clock.
     * Bounded to one day so a bogus timestamp reads as 00:00, not garbage.
     */
    fun elapsedMillis(
        connectTimeMillis: Long,
        wallClockNowMillis: Long,
        elapsedRealtimeNowMillis: Long
    ): Long {
        if (connectTimeMillis <= 0L) return 0L
        val byWallClock = wallClockNowMillis - connectTimeMillis
        if (byWallClock in 0L..MAX_PLAUSIBLE_MILLIS) return byWallClock
        val byElapsedRealtime = elapsedRealtimeNowMillis - connectTimeMillis
        if (byElapsedRealtime in 0L..MAX_PLAUSIBLE_MILLIS) return byElapsedRealtime
        return 0L
    }

    fun format(elapsedMillis: Long): String {
        val totalSeconds = elapsedMillis.coerceAtLeast(0L) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }
}
