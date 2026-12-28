package com.ahmedsameh.realm3dialer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallStatusLabelTest {

    @Test
    fun preConnectionStatesReadAsDialingBeforeConnectTime() {
        assertEquals("جارٍ الاتصال…", CallStatusLabel.label(CallStatusLabel.STATE_DIALING, hasConnectTime = false))
        assertEquals("جارٍ التوصيل…", CallStatusLabel.label(CallStatusLabel.STATE_CONNECTING, hasConnectTime = false))
        assertEquals("بدء المكالمة…", CallStatusLabel.label(CallStatusLabel.STATE_NEW, hasConnectTime = false))
        assertEquals("اختيار الشريحة", CallStatusLabel.label(CallStatusLabel.STATE_SELECT_PHONE_ACCOUNT, hasConnectTime = false))
    }

    @Test
    fun stuckDialingStateWithConnectTimeReadsConnected() {
        // The reported bug: this ROM keeps STATE_DIALING after the far end
        // answers; the label must not stay on "جارٍ الاتصال…".
        assertEquals("مكالمة نشطة", CallStatusLabel.label(CallStatusLabel.STATE_DIALING, hasConnectTime = true))
        assertEquals("مكالمة نشطة", CallStatusLabel.label(CallStatusLabel.STATE_CONNECTING, hasConnectTime = true))
        assertEquals("مكالمة نشطة", CallStatusLabel.label(CallStatusLabel.STATE_NEW, hasConnectTime = true))
        assertEquals("مكالمة نشطة", CallStatusLabel.label(CallStatusLabel.STATE_SELECT_PHONE_ACCOUNT, hasConnectTime = true))
    }

    @Test
    fun ringingHoldingAndEndingKeepTheirOwnLabels() {
        assertEquals("مكالمة واردة…", CallStatusLabel.label(CallStatusLabel.STATE_RINGING, hasConnectTime = false))
        assertEquals("مكالمة واردة…", CallStatusLabel.label(CallStatusLabel.STATE_RINGING, hasConnectTime = true))
        assertEquals("في الانتظار", CallStatusLabel.label(CallStatusLabel.STATE_HOLDING, hasConnectTime = true))
        assertEquals("جارٍ الإنهاء", CallStatusLabel.label(CallStatusLabel.STATE_DISCONNECTING, hasConnectTime = true))
        assertEquals("انتهت", CallStatusLabel.label(CallStatusLabel.STATE_DISCONNECTED, hasConnectTime = true))
        assertEquals("مكالمة نشطة", CallStatusLabel.label(CallStatusLabel.STATE_ACTIVE, hasConnectTime = false))
        assertEquals("حالة 99", CallStatusLabel.label(99, hasConnectTime = false))
    }

    @Test
    fun isConnectedMatchesTheLabel() {
        assertTrue(CallStatusLabel.isConnected(CallStatusLabel.STATE_ACTIVE, hasConnectTime = false))
        assertTrue(CallStatusLabel.isConnected(CallStatusLabel.STATE_DIALING, hasConnectTime = true))
        assertTrue(CallStatusLabel.isConnected(CallStatusLabel.STATE_HOLDING, hasConnectTime = true))
        assertFalse(CallStatusLabel.isConnected(CallStatusLabel.STATE_DIALING, hasConnectTime = false))
        assertFalse(CallStatusLabel.isConnected(CallStatusLabel.STATE_RINGING, hasConnectTime = true))
        assertFalse(CallStatusLabel.isConnected(CallStatusLabel.STATE_DISCONNECTED, hasConnectTime = true))
    }
}
