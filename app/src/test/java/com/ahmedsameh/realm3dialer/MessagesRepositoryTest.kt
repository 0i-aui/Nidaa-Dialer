package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessagesRepositoryTest {

    @Test
    fun extractOtpCode_detectsArabicAndEnglishVerificationCodes() {
        assertEquals("482910", MessagesRepository.extractOtpCode("رمز التحقق الخاص بك هو 482910 لا تشاركه"))
        assertEquals("9012", MessagesRepository.extractOtpCode("Your OTP code is 9012. Valid for 5 minutes."))
        assertEquals("73618294", MessagesRepository.extractOtpCode("كود التفعيل: 73618294"))
        assertTrue(MessagesRepository.isOtpMessage("Verification PIN: 5544"))
    }

    @Test
    fun extractOtpCode_ignoresNormalMessagesAndLongNumbers() {
        assertNull(MessagesRepository.extractOtpCode("هنتقابل الساعة 7 بالليل"))
        assertNull(MessagesRepository.extractOtpCode("مبلغ الفاتورة 1250 جنيه"))
        assertNull(MessagesRepository.extractOtpCode("Your code is 123")) // too short
        assertNull(MessagesRepository.extractOtpCode("code 123456789")) // too long (9 digits)
        assertFalse(MessagesRepository.isOtpMessage("السلام عليكم"))
    }

    @Test
    fun sanitizeSmsRecipient_acceptsValidNumbersAndSenderIds() {
        assertEquals("+201055436781", MessagesRepository.sanitizeSmsRecipient("  +201055436781  "))
        assertEquals("Vodafone", MessagesRepository.sanitizeSmsRecipient("Vodafone"))
        assertEquals("010-5543-6781", MessagesRepository.sanitizeSmsRecipient("010-5543-6781!@#"))
        assertEquals("", MessagesRepository.sanitizeSmsRecipient("   ---  "))
        assertEquals("", MessagesRepository.sanitizeSmsRecipient(""))
        assertEquals(32, MessagesRepository.sanitizeSmsRecipient("1".repeat(50)).length)
    }

    @Test
    fun filterThreads_filtersByModeAndSearchQuery() {
        val threads = listOf(
            MessagesRepository.SmsThread(
                threadId = 1,
                address = "+201000000001",
                displayName = "أحمد",
                photoUri = null,
                snippet = "ألو فينك؟",
                dateMillis = 3000L,
                unreadCount = 2,
                isIncoming = true,
                messageCount = 5
            ),
            MessagesRepository.SmsThread(
                threadId = 2,
                address = "BankEgypt",
                displayName = "BankEgypt",
                photoUri = null,
                snippet = "رمز التحقق هو 654321",
                dateMillis = 2000L,
                unreadCount = 0,
                isIncoming = true,
                messageCount = 1
            ),
            MessagesRepository.SmsThread(
                threadId = 3,
                address = "+201000000003",
                displayName = "محمد",
                photoUri = null,
                snippet = "تمام هشوفك بكره",
                dateMillis = 1000L,
                unreadCount = 0,
                isIncoming = false,
                messageCount = 2
            )
        )

        assertEquals(3, MessagesRepository.filterThreads(threads, "", MessagesRepository.SmsFilter.ALL).size)
        assertEquals(listOf(1L), MessagesRepository.filterThreads(threads, "", MessagesRepository.SmsFilter.UNREAD).map { it.threadId })
        assertEquals(listOf(2L), MessagesRepository.filterThreads(threads, "", MessagesRepository.SmsFilter.OTP).map { it.threadId })
        assertEquals(listOf(1L), MessagesRepository.filterThreads(threads, "أحمد", MessagesRepository.SmsFilter.ALL).map { it.threadId })
        assertEquals(listOf(2L), MessagesRepository.filterThreads(threads, "654321", MessagesRepository.SmsFilter.ALL).map { it.threadId })
        assertTrue(MessagesRepository.filterThreads(threads, "nonexistent", MessagesRepository.SmsFilter.ALL).isEmpty())
    }
}
