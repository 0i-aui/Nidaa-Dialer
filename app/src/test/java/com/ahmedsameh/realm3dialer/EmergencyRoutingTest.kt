package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmergencyRoutingTest {

    @Test
    fun ordinaryNumberKeepsSavedHandle() {
        assertTrue(EmergencyRouting.shouldAttachSavedHandle(false))
    }

    @Test
    fun emergencyNumberNeverCarriesSavedHandle() {
        assertFalse(EmergencyRouting.shouldAttachSavedHandle(true))
    }

    @Test
    fun undeterminedEmergencyStatusFailsSafe() {
        // Telephony service unavailable or the check threw: route freely
        // instead of treating the number as ordinary (seq 445).
        assertFalse(EmergencyRouting.shouldAttachSavedHandle(null))
    }
}
