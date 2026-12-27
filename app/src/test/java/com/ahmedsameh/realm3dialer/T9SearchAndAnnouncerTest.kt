package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class T9SearchAndAnnouncerTest {

    @Test
    fun t9_matchesArabicAndLatinNamesAndEgyptianNumbers() {
        val contacts = listOf(
            ContactRow("أحمد محمد", "+201012345678", null),
            ContactRow("Ali Hassan", "01198765432", null),
            ContactRow("منى سامي", "01255554444", null)
        )

        // Egyptian normalized phone prefix search
        val byNum = T9Search.matchContacts("010123", contacts)
        assertEquals(1, byNum.size)
        assertEquals("أحمد محمد", byNum[0].name)

        // Latin T9 search for "Ali" -> 2 5 4
        val byLatinT9 = T9Search.matchContacts("254", contacts)
        assertTrue(byLatinT9.any { it.name == "Ali Hassan" })

        // Arabic T9 search for "منى" -> م(8) ن(8) ى(2) = "882"
        val byArabicT9 = T9Search.matchContacts("882", contacts)
        assertTrue(byArabicT9.any { it.name == "منى سامي" })
    }

    @Test
    fun announcer_buildsEgyptianArabicPhrasesAndRespectsLockScreen() {
        assertEquals(
            "مكالمة جاية من أحمد",
            CallerAnnouncer.buildAnnouncement(
                displayName = "أحمد",
                number = "01012345678",
                readUnknownDigits = true,
                hideOnLockScreen = true,
                isLocked = false
            )
        )
        assertEquals(
            "في مكالمة جاية",
            CallerAnnouncer.buildAnnouncement(
                displayName = "أحمد",
                number = "01012345678",
                readUnknownDigits = true,
                hideOnLockScreen = true,
                isLocked = true
            )
        )
        assertEquals(
            "رقم مش مسجل بيتصل بيك",
            CallerAnnouncer.buildAnnouncement(
                displayName = null,
                number = "01012345678",
                readUnknownDigits = false,
                hideOnLockScreen = false,
                isLocked = false
            )
        )
        val unknownSpoken = CallerAnnouncer.buildAnnouncement(
            displayName = null,
            number = "012",
            readUnknownDigits = true,
            hideOnLockScreen = false,
            isLocked = false
        )
        assertTrue(unknownSpoken.contains("صفر"))
        assertTrue(unknownSpoken.contains("واحد"))
        assertTrue(unknownSpoken.contains("اتنين"))
    }
}
