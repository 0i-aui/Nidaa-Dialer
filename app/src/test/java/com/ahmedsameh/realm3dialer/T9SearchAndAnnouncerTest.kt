package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class T9SearchAndAnnouncerTest {

    @Test
    fun t9_matchesArabicAndLatinNamesAndEgyptianNumbers() {
        // Egyptian phone number substring match (+20 -> 010...)
        assertTrue(T9Search.matches("أحمد محمد", "+201012345678", "010123"))

        // Latin T9 search for "Ali" -> 2 5 4
        assertTrue(T9Search.matches("Ali Hassan", "01198765432", "254"))

        // Arabic T9 search for "منى" -> م(7) ن(8) ى(9) = "789"
        assertEquals("789", T9Search.nameToT9Digits("منى"))
        assertTrue(T9Search.matches("منى سامي", "01255554444", "789"))

        // Text search normalizes Arabic variants
        assertTrue(T9Search.matchesText("أحمد محمد", "+201012345678", "احمد"))
        assertTrue(T9Search.matchesText("منى سامي", "01255554444", "مني"))
    }

    @Test
    fun announcer_respectsLockScreenAndHeadsetRules() {
        // Never announces when OFF even with headset and unlocked screen
        assertEquals(
            false,
            CallerAnnouncer.shouldAnnounce(
                mode = DialPrefs.ANNOUNCE_OFF,
                quietIncoming = false,
                headsetConnected = true,
                keyguardLocked = false
            )
        )
        // Always mode hides caller identity when screen is locked without a headset
        assertEquals(
            false,
            CallerAnnouncer.shouldAnnounce(
                mode = DialPrefs.ANNOUNCE_ALWAYS,
                quietIncoming = false,
                headsetConnected = false,
                keyguardLocked = true
            )
        )
        // Always mode speaks when unlocked
        assertEquals(
            true,
            CallerAnnouncer.shouldAnnounce(
                mode = DialPrefs.ANNOUNCE_ALWAYS,
                quietIncoming = false,
                headsetConnected = false,
                keyguardLocked = false
            )
        )
    }
}
