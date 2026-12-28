package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Test

class ContactSourceTest {

    @Test
    fun googleAccountsAreDetectedByTypeOrDataSet() {
        assertEquals(
            ContactSource.GOOGLE,
            ContactSources.classify("com.google", "com.google", "user@gmail.com")
        )
        assertEquals(
            ContactSource.GOOGLE,
            ContactSources.classify(null, "com.google", "user@gmail.com")
        )
        assertEquals(
            ContactSource.GOOGLE,
            ContactSources.classify("com.google.android.gm", null, null)
        )
    }

    @Test
    fun deviceOnlyContactsAreLocal() {
        assertEquals(ContactSource.LOCAL, ContactSources.classify(null, null, null))
        assertEquals(ContactSource.LOCAL, ContactSources.classify("", "", ""))
        assertEquals(
            ContactSource.LOCAL,
            ContactSources.classify("com.android.localphone", null, null)
        )
        assertEquals(
            ContactSource.LOCAL,
            ContactSources.classify("com.samsung.android.contacts.device", null, null)
        )
    }

    @Test
    fun simAccountsAreDetected() {
        assertEquals(
            ContactSource.SIM,
            ContactSources.classify("com.android.sim", "8991...", null)
        )
        assertEquals(
            ContactSource.SIM,
            ContactSources.classify(null, "com.android.sim123", null)
        )
        assertEquals(ContactSource.SIM, ContactSources.classify(null, null, "SIM"))
        assertEquals(ContactSource.SIM, ContactSources.classify(null, null, "SIM 1"))
    }

    @Test
    fun otherSyncedAccountsFallBackToOther() {
        assertEquals(
            ContactSource.OTHER,
            ContactSources.classify("com.whatsapp", "com.whatsapp", null)
        )
        assertEquals(
            ContactSource.OTHER,
            ContactSources.classify("com.microsoft.exchange", null, "work@corp.example")
        )
    }

    @Test
    fun labelsAreArabicAndDistinct() {
        assertEquals("حساب Google", ContactSources.label(ContactSource.GOOGLE))
        assertEquals("الجهاز (محلي)", ContactSources.label(ContactSource.LOCAL))
        assertEquals("الشريحة SIM", ContactSources.label(ContactSource.SIM))
        assertEquals("حساب آخر", ContactSources.label(ContactSource.OTHER))
        assertEquals("مصدر غير معروف", ContactSources.label(ContactSource.UNKNOWN))
    }
}
