package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyFeaturesTest {

    @Test
    fun groupConsecutive_collapsesSameNumberWithEgyptianPrefix() {
        val rows = listOf(
            RecentRow(name = "أحمد", number = "01012345678", type = 3, dateMillis = 3000L, durationSeconds = 0, simLabel = "SIM 1"),
            RecentRow(name = null, number = "+201012345678", type = 3, dateMillis = 2000L, durationSeconds = 0, simLabel = "SIM 1"),
            RecentRow(name = "سارة", number = "01199998888", type = 2, dateMillis = 1500L, durationSeconds = 45, simLabel = "SIM 2"),
            RecentRow(name = "أحمد", number = "00201012345678", type = 1, dateMillis = 1000L, durationSeconds = 12, simLabel = "SIM 1")
        )
        val grouped = RecentGrouping.groupConsecutive(rows)
        assertEquals(3, grouped.size)
        assertEquals(2, grouped[0].repeatCount)
        assertEquals(2, grouped[0].groupedCalls.size)
        assertEquals("أحمد", grouped[0].name)
        assertEquals(1, grouped[1].repeatCount)
        assertEquals(1, grouped[2].repeatCount)
    }

    @Test
    fun groupConsecutive_doesNotMergeHiddenNumbers() {
        val rows = listOf(
            RecentRow(name = null, number = "", type = 3, dateMillis = 2000L, durationSeconds = 0, simLabel = null),
            RecentRow(name = null, number = "", type = 3, dateMillis = 1000L, durationSeconds = 0, simLabel = null)
        )
        val grouped = RecentGrouping.groupConsecutive(rows)
        assertEquals(2, grouped.size)
    }

    @Test
    fun dailyCallStore_helpersNormalizeAndMatch() {
        assertEquals("01012345678", DailyCallStore.normalizeKey("+20 101 234 5678"))
        assertEquals("01012345678", DailyCallStore.normalizeKey("00201012345678"))
        assertEquals("01012345678", DailyCallStore.normalizeKey("01012345678"))

        val cleaned = DailyCallStore.sanitizeTags(listOf(" مهم ", "مهم", "", "شغل"))
        assertEquals(listOf("مهم", "شغل"), cleaned)

        val entry = DailyCallStore.NoteEntry(note = "متابعة بخصوص الفاتورة", tags = listOf("شغل"), updatedAt = 1L)
        assertEquals("#شغل — متابعة بخصوص الفاتورة", DailyCallStore.formatNotePreview(entry))
        assertTrue(DailyCallStore.matchesQuery(entry, "الفاتورة"))
        assertTrue(DailyCallStore.matchesQuery(entry, "شغل"))
        assertFalse(DailyCallStore.matchesQuery(entry, "غير موجود"))
        assertNull(DailyCallStore.formatNotePreview(DailyCallStore.NoteEntry("", emptyList(), 0L)))
    }

    @Test
    fun notificationReader_readsGroupMessagesAndFullBigText() {
        val groupPhrase = NotificationReaderService.formatFullAnnouncement(
            appName = "واتساب",
            conversationTitle = "العائلة",
            isGroupConversation = true,
            messages = listOf(
                NotificationReaderService.Companion.ChatLine("أحمد", "السلام عليكم"),
                NotificationReaderService.Companion.ChatLine("منى", "وعليكم السلام")
            ),
            title = "العائلة",
            text = "رسالتان",
            hideContent = false
        )
        assertNotNull(groupPhrase)
        assertTrue(groupPhrase!!.contains("مجموعة العائلة"))
        assertTrue(groupPhrase.contains("أحمد قال: السلام عليكم"))
        assertTrue(groupPhrase.contains("منى قال: وعليكم السلام"))

        val longText = "رسالة طويلة جدًا ".repeat(20).trim()
        assertTrue(longText.length > 200)
        val fullPhrase = NotificationReaderService.formatFullAnnouncement(
            appName = "تيليجرام",
            title = "محمود",
            bigText = longText,
            text = "ملخص قصير",
            hideContent = false
        )
        assertNotNull(fullPhrase)
        assertTrue(fullPhrase!!.contains(longText))

        val lockedPhrase = NotificationReaderService.formatFullAnnouncement(
            appName = "واتساب",
            conversationTitle = "العائلة",
            isGroupConversation = true,
            messages = listOf(NotificationReaderService.Companion.ChatLine("أحمد", "سري")),
            title = "العائلة",
            text = "سري",
            hideContent = true
        )
        assertEquals("وصلك إشعار جديد من واتساب", lockedPhrase)
    }
}
