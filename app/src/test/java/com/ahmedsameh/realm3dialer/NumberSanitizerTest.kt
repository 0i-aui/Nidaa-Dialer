package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NumberSanitizerTest {

    @Test
    fun keepsDigitsAndCallSymbols() {
        assertEquals("0123*#", NumberSanitizer.sanitize("0123*#"))
    }

    @Test
    fun keepsLeadingPlusOnly() {
        assertEquals("+20100", NumberSanitizer.sanitize("+20 100"))
        assertEquals("20100", NumberSanitizer.sanitize("20+100"))
    }

    @Test
    fun dropsSeparatorsAndLetters() {
        assertEquals("0100", NumberSanitizer.sanitize("(0100) - ext. abc"))
    }

    @Test
    fun dialableRequiresAtLeastOneDigit() {
        assertTrue(NumberSanitizer.isDialable("0"))
        assertFalse(NumberSanitizer.isDialable("*#"))
        assertFalse(NumberSanitizer.isDialable(""))
    }
}
