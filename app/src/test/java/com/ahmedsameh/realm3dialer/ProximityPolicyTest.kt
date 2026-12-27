package com.ahmedsameh.realm3dialer

import android.telecom.CallAudioState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProximityPolicyTest {

    @Test
    fun engagesOnEarpieceWhenEnabled() {
        assertTrue(
            ProximityPolicy.shouldEngage(
                hasActiveOrDialingCall = true,
                audioRoute = CallAudioState.ROUTE_EARPIECE,
                disableProximityScreenOff = false
            )
        )
        assertFalse(
            ProximityPolicy.shouldEngage(
                hasActiveOrDialingCall = true,
                audioRoute = null,
                disableProximityScreenOff = false
            )
        )
    }

    @Test
    fun disengagesWhenUserDisabledProximity() {
        assertFalse(
            ProximityPolicy.shouldEngage(
                hasActiveOrDialingCall = true,
                audioRoute = CallAudioState.ROUTE_EARPIECE,
                disableProximityScreenOff = true
            )
        )
    }

    @Test
    fun disengagesWhenNoActiveOrDialingCall() {
        assertFalse(
            ProximityPolicy.shouldEngage(
                hasActiveOrDialingCall = false,
                audioRoute = CallAudioState.ROUTE_EARPIECE,
                disableProximityScreenOff = false
            )
        )
    }

    @Test
    fun disengagesOnSpeakerBluetoothOrWiredHeadset() {
        assertFalse(
            ProximityPolicy.shouldEngage(
                hasActiveOrDialingCall = true,
                audioRoute = CallAudioState.ROUTE_SPEAKER,
                disableProximityScreenOff = false
            )
        )
        assertFalse(
            ProximityPolicy.shouldEngage(
                hasActiveOrDialingCall = true,
                audioRoute = CallAudioState.ROUTE_BLUETOOTH,
                disableProximityScreenOff = false
            )
        )
        assertFalse(
            ProximityPolicy.shouldEngage(
                hasActiveOrDialingCall = true,
                audioRoute = CallAudioState.ROUTE_WIRED_HEADSET,
                disableProximityScreenOff = false
            )
        )
    }
}
