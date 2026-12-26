package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimSelectionTest {

    @Test
    fun savedChoiceWinsWhenStillAvailable() {
        val choice = SimSelection.choose("sim2", listOf("sim1", "sim2"))
        assertEquals("sim2", choice.key)
        assertFalse(choice.savedChoiceGone)
    }

    @Test
    fun firstAvailableWhenNothingSaved() {
        val choice = SimSelection.choose(null, listOf("sim1", "sim2"))
        assertEquals("sim1", choice.key)
        assertFalse(choice.savedChoiceGone)
    }

    @Test
    fun goneSavedChoiceFallsBackAndSaysSo() {
        val choice = SimSelection.choose("removed", listOf("sim1", "sim2"))
        assertEquals("sim1", choice.key)
        assertTrue(choice.savedChoiceGone)
    }

    @Test
    fun noAccountsLetsSystemChoose() {
        val choice = SimSelection.choose("sim1", emptyList())
        assertNull(choice.key)
        assertTrue(choice.savedChoiceGone)
    }
}
