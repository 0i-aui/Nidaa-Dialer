package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallDisplayPolicyTest {

    @Test
    fun shouldLaunchFullScreen_handlesAllGamingModeCombinations() {
        // Outgoing / ongoing calls always launch full-screen
        assertTrue(CallDisplayPolicy.shouldLaunchFullScreen(isRinging = false, incomingHeadsUpOnly = false, isScreenLocked = false))
        assertTrue(CallDisplayPolicy.shouldLaunchFullScreen(isRinging = false, incomingHeadsUpOnly = true, isScreenLocked = false))
        assertTrue(CallDisplayPolicy.shouldLaunchFullScreen(isRinging = false, incomingHeadsUpOnly = false, isScreenLocked = true))
        assertTrue(CallDisplayPolicy.shouldLaunchFullScreen(isRinging = false, incomingHeadsUpOnly = true, isScreenLocked = true))

        // Locked screen incoming calls always launch full-screen
        assertTrue(CallDisplayPolicy.shouldLaunchFullScreen(isRinging = true, incomingHeadsUpOnly = false, isScreenLocked = true))
        assertTrue(CallDisplayPolicy.shouldLaunchFullScreen(isRinging = true, incomingHeadsUpOnly = true, isScreenLocked = true))

        // Unlocked screen incoming calls follow gaming heads-up toggle
        assertTrue(CallDisplayPolicy.shouldLaunchFullScreen(isRinging = true, incomingHeadsUpOnly = false, isScreenLocked = false))
        assertFalse(CallDisplayPolicy.shouldLaunchFullScreen(isRinging = true, incomingHeadsUpOnly = true, isScreenLocked = false))
    }

    @Test
    fun actionLabelsAndAudioBadges_matchExpectedArabicStrings() {
        assertEquals("سماعة", CallDisplayPolicy.speakerActionLabel(isSpeaker = true))
        assertEquals("مكبر", CallDisplayPolicy.speakerActionLabel(isSpeaker = false))
        assertEquals("إلغاء الكتم", CallDisplayPolicy.muteActionLabel(isMuted = true))
        assertEquals("كتم", CallDisplayPolicy.muteActionLabel(isMuted = false))

        assertEquals("", CallDisplayPolicy.audioStatusBadges(isMuted = false, isSpeaker = false, isBluetooth = false))
        assertEquals(" • مكتوم", CallDisplayPolicy.audioStatusBadges(isMuted = true, isSpeaker = false, isBluetooth = false))
        assertEquals(" • مكبر الصوت", CallDisplayPolicy.audioStatusBadges(isMuted = false, isSpeaker = true, isBluetooth = false))
        assertEquals(" • بلوتوث", CallDisplayPolicy.audioStatusBadges(isMuted = false, isSpeaker = false, isBluetooth = true))
        assertEquals(" • مكتوم • مكبر الصوت", CallDisplayPolicy.audioStatusBadges(isMuted = true, isSpeaker = true, isBluetooth = true))
    }

    @Test
    fun notificationSubtitle_suppressesFsiWarningInHeadsUpMode() {
        val headsUpSubtitle = CallDisplayPolicy.buildNotificationSubtitle(
            stateLine = "مكالمة واردة",
            simLabel = "SIM 1",
            audioBadges = "",
            recSuffix = "",
            isRinging = true,
            suppressedByHeadsUp = true,
            fullScreenDenied = true
        )
        assertEquals("مكالمة واردة • SIM 1 • إشعار علوي", headsUpSubtitle)
        assertFalse(headsUpSubtitle.contains("إذن ملء الشاشة مغلق"))

        val fsiDeniedSubtitle = CallDisplayPolicy.buildNotificationSubtitle(
            stateLine = "مكالمة واردة",
            simLabel = null,
            audioBadges = "",
            recSuffix = "",
            isRinging = true,
            suppressedByHeadsUp = false,
            fullScreenDenied = true
        )
        assertEquals("مكالمة واردة • إذن ملء الشاشة مغلق", fsiDeniedSubtitle)

        val activeSubtitle = CallDisplayPolicy.buildNotificationSubtitle(
            stateLine = "متصل",
            simLabel = "SIM 2",
            audioBadges = " • مكتوم • مكبر الصوت",
            recSuffix = " • جاري التسجيل",
            isRinging = false,
            suppressedByHeadsUp = false,
            fullScreenDenied = false
        )
        assertEquals("متصل • SIM 2 • مكتوم • مكبر الصوت • جاري التسجيل", activeSubtitle)
    }

    @Test
    fun backupSerialization_roundTripsIncomingHeadsUpPreference() {
        val encoded = SettingsBackup.serialize(mapOf("incoming_heads_up_only" to "true"))
        val decoded = SettingsBackup.parse(encoded)
        assertNotNull(decoded)
        assertEquals("true", decoded?.get("incoming_heads_up_only"))
    }
}
