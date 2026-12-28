package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClipboardPhoneTest {

    @Test
    fun plainAndFormattedNumbersAreAccepted() {
        assertEquals("01001234567", ClipboardPhone.candidate("01001234567"))
        assertEquals("01001234567", ClipboardPhone.candidate(" 0100 123 4567 "))
        assertEquals("01001234567", ClipboardPhone.candidate("0100-123-4567"))
        assertEquals("+201001234567", ClipboardPhone.candidate("+20 100 123 4567"))
        assertEquals("01001234567", ClipboardPhone.candidate("(0100) 1234567"))
    }

    @Test
    fun telSchemeAndArabicIndicDigitsAreNormalized() {
        assertEquals("01001234567", ClipboardPhone.candidate("tel:01001234567"))
        assertEquals("01001234567", ClipboardPhone.candidate("٠١٠٠١٢٣٤٥٦٧"))
    }

    @Test
    fun singleNumberInsideCopiedTextIsFound() {
        assertEquals("01001234567", ClipboardPhone.candidate("اتصل بي على 01001234567"))
        assertEquals("+201001234567", ClipboardPhone.candidate("Call: +20 100 123 4567"))
    }

    @Test
    fun nonPhoneTextIsRejected() {
        assertNull(ClipboardPhone.candidate(null))
        assertNull(ClipboardPhone.candidate(""))
        assertNull(ClipboardPhone.candidate("   "))
        assertNull(ClipboardPhone.candidate("مرحبا بالعالم"))
        assertNull(ClipboardPhone.candidate("hello world"))
        assertNull(ClipboardPhone.candidate("12345")) // too short for a phone number
        assertNull(ClipboardPhone.candidate("كود التفعيل 123456")) // 6 digits, not a number
        assertNull(ClipboardPhone.candidate("01001234567890123456")) // over E.164 max
        assertNull(ClipboardPhone.candidate("01001234567 و 01007654321")) // two different numbers: ambiguous
    }
}
