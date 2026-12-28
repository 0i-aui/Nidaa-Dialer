package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditFeaturesTest {

    @Test
    fun t9_matchesArabicNamesAndDiacritics() {
        assertEquals("2373", T9Search.nameToT9Digits("أحمد"))
        assertEquals("2373", T9Search.nameToT9Digits("أَحْمَد"))
        assertEquals("4248", T9Search.nameToT9Digits("سارة"))
        assertTrue(T9Search.matches("أحمد", "01001234567", "2373"))
        assertTrue(T9Search.matches("أحمد", "01001234567", "0100"))
        assertFalse(T9Search.matches("أحمد", "01001234567", "9999"))
    }

    @Test
    fun t9_matchesLatinNames() {
        assertEquals("24633", T9Search.nameToT9Digits("Ahmed"))
        assertTrue(T9Search.matches("Ahmed Ali", "011", "24633"))
        assertFalse(T9Search.matches("Ahmed Ali", "011", ""))
    }

    @Test
    fun t9_matchesTextNormalizesArabicVariants() {
        assertTrue(T9Search.matchesText("إبراهيم", "012", "ابراهيم"))
        assertTrue(T9Search.matchesText("فاطمة", "012", "فاطمه"))
        assertTrue(T9Search.matchesText("منى", "012", "مني"))
        assertTrue(T9Search.matchesText("سارة", "01098765432", "9876"))
        assertFalse(T9Search.matchesText("سارة", "01098765432", "محمود"))
        assertTrue(T9Search.matchesText("سارة", "01098765432", "   "))
    }

    @Test
    fun settingsBackup_roundTripsValidPayload() {
        val original = mapOf(
            "accent_theme" to "2",
            "lock_recordings" to "true",
            "swipe_right_to_answer" to "false",
            "announce_caller_mode" to "1"
        )
        val serialized = SettingsBackup.serialize(original)
        val parsed = SettingsBackup.parse(serialized)
        assertNotNull(parsed)
        assertEquals(original, parsed)
    }

    @Test
    fun settingsBackup_rejectsInvalidHeader() {
        assertNull(SettingsBackup.parse("wrong_header\naccent_theme=1"))
        assertNull(SettingsBackup.parse(""))
    }

    @Test
    fun callerAnnouncer_respectsPrivacyModes() {
        // Default OFF never speaks
        assertFalse(
            CallerAnnouncer.shouldAnnounce(
                mode = DialPrefs.ANNOUNCE_OFF,
                quietIncoming = false,
                headsetConnected = true,
                keyguardLocked = false
            )
        )
        // Headset-only requires headset
        assertFalse(
            CallerAnnouncer.shouldAnnounce(
                mode = DialPrefs.ANNOUNCE_HEADSET_ONLY,
                quietIncoming = false,
                headsetConnected = false,
                keyguardLocked = false
            )
        )
        assertTrue(
            CallerAnnouncer.shouldAnnounce(
                mode = DialPrefs.ANNOUNCE_HEADSET_ONLY,
                quietIncoming = false,
                headsetConnected = true,
                keyguardLocked = true
            )
        )
        // Quiet incoming mode suppresses all modes
        assertFalse(
            CallerAnnouncer.shouldAnnounce(
                mode = DialPrefs.ANNOUNCE_ALWAYS,
                quietIncoming = true,
                headsetConnected = true,
                keyguardLocked = false
            )
        )
        // Always still avoids speaking aloud when locked without headset
        assertFalse(
            CallerAnnouncer.shouldAnnounce(
                mode = DialPrefs.ANNOUNCE_ALWAYS,
                quietIncoming = false,
                headsetConnected = false,
                keyguardLocked = true
            )
        )
        assertTrue(
            CallerAnnouncer.shouldAnnounce(
                mode = DialPrefs.ANNOUNCE_ALWAYS,
                quietIncoming = false,
                headsetConnected = false,
                keyguardLocked = false
            )
        )
    }
}
