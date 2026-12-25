package com.ahmedsameh.realm3dialer

import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telecom.VideoProfile

/**
 * EXPERIMENTAL managed ConnectionService for this app's phone account.
 *
 * Its [Connection] objects are mirrors of the telecom [android.telecom.Call]
 * tracked by [CallSession]: the InCallService side drives state changes and
 * CallSession syncs them back onto the Connection. This path still needs
 * Cue's feasibility review and a real-device trial before it can be trusted
 * for incoming SIM calls; see README "Known limitations".
 */
class DialerConnectionService : ConnectionService() {

    override fun onCreateOutgoingConnection(
        callManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest
    ): Connection {
        val connection = OutgoingConnection()
        request.address?.let { connection.setAddress(it, TelecomManager.PRESENTATION_ALLOWED) }
        CallSession.attachConnection(connection)
        return connection
    }


    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest
    ): Connection {
        val connection = IncomingConnection()
        request.address?.let { connection.setAddress(it, TelecomManager.PRESENTATION_ALLOWED) }
        CallSession.attachConnection(connection)
        connection.setRinging()
        return connection
    }


    private class OutgoingConnection : Connection() {
        init {
            connectionCapabilities = CAPABILITY_HOLD or CAPABILITY_MUTE
            setDialing()
        }

        override fun onDisconnect() {
            try {
                CallSession.currentCall?.disconnect()
            } catch (_: RuntimeException) {
            }
            finishLocally()
        }

        override fun onAbort() {
            onDisconnect()
        }

        override fun onHold() {
            try {
                CallSession.currentCall?.hold()
            } catch (_: RuntimeException) {
            }
        }

        override fun onUnhold() {
            try {
                CallSession.currentCall?.unhold()
            } catch (_: RuntimeException) {
            }
        }

        private fun finishLocally() {
            try {
                setDisconnected(DisconnectCause(DisconnectCause.LOCAL))
            } catch (_: RuntimeException) {
            }
            destroy()
            if (CallSession.currentConnection === this) {
                CallSession.currentConnection = null
            }
        }
    }

    private class IncomingConnection : Connection() {
        init {
            connectionCapabilities = CAPABILITY_HOLD or CAPABILITY_MUTE
            setRinging()
        }

        override fun onAnswer() {
            try {
                CallSession.currentCall?.answer(VideoProfile.STATE_AUDIO_ONLY)
            } catch (_: RuntimeException) {
            }
        }

        override fun onReject() {
            try {
                CallSession.currentCall?.disconnect()
            } catch (_: RuntimeException) {
            }
        }

        override fun onDisconnect() {
            try {
                CallSession.currentCall?.disconnect()
            } catch (_: RuntimeException) {
            }
            try {
                setDisconnected(DisconnectCause(DisconnectCause.LOCAL))
            } catch (_: RuntimeException) {
            }
            destroy()
            if (CallSession.currentConnection === this) {
                CallSession.currentConnection = null
            }
        }

        override fun onAbort() {
            onDisconnect()
        }
    }
}
