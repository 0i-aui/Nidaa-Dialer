package com.ahmedsameh.realm3dialer

import android.content.Context
import android.telecom.Call
import android.telecom.Connection
import android.telecom.DisconnectCause

/**
 * Holds the single live telecom [Call] plus its [Connection] counterpart for
 * this MVP. Memory-only: nothing here survives process death, and no call
 * data is persisted or uploaded.
 */
object CallSession {
    @Volatile
    var currentCall: Call? = null
        private set

    @Volatile
    var currentConnection: Connection? = null

    /** Invoked (possibly on a binder thread) whenever call state changes. */
    @Volatile
    var listener: (() -> Unit)? = null

    private var prefs: DialPrefs? = null
    private var recorder: ExperimentalRecorder? = null
    private var proximity: ProximityController? = null
    private var callbackCall: Call? = null

    private val callCallback = object : Call.Callback() {
        override fun onStateChanged(call: Call, state: Int) {
            handleState(call, state)
        }

        override fun onDetailsChanged(call: Call, details: Call.Details) {
            listener?.invoke()
        }
    }

    @Synchronized
    fun bind(context: Context) {
        val ctx = context.applicationContext
        if (prefs == null) prefs = DialPrefs(ctx)
        if (recorder == null) recorder = ExperimentalRecorder(ctx)
        if (proximity == null) proximity = ProximityController(ctx)
    }

    fun prefs(context: Context): DialPrefs {
        bind(context)
        return prefs!!
    }

    fun recorderStatus(): RecordingStatus? = recorder?.status

    @Synchronized
    fun setCurrentCall(call: Call?) {
        if (currentCall === call) {
            listener?.invoke()
            return
        }
        callbackCall?.unregisterCallback(callCallback)
        callbackCall = null
        currentCall = call
        if (call != null) {
            call.registerCallback(callCallback)
            callbackCall = call
            handleState(call, call.state)
        } else {
            cleanupCall()
        }
        listener?.invoke()
    }

    @Synchronized
    fun attachConnection(connection: Connection?) {
        currentConnection = connection
        val call = currentCall ?: return
        syncConnection(call.state)
    }

    fun startRecording(): RecordingStatus? = recorder?.start()

    fun stopRecording(): RecordingStatus? = recorder?.stopIfRecording()

    fun isRecording(): Boolean = recorder?.isRecording == true

    /** Re-applies the proximity setting immediately (e.g. toggled mid-call). */
    @Synchronized
    fun applyProximityForCurrentCall(context: Context) {
        bind(context)
        if (currentCall?.state == Call.STATE_ACTIVE) {
            proximity?.applyForActiveCall(prefs?.disableProximityScreenOff == true)
        }
    }

    private fun handleState(call: Call, state: Int) {
        if (currentCall !== call) return
        syncConnection(state)
        when (state) {
            Call.STATE_ACTIVE -> {
                proximity?.applyForActiveCall(
                    prefs?.disableProximityScreenOff == true
                )
                maybeAutoStartRecording()
            }
            Call.STATE_DISCONNECTED -> cleanupCall()
            else -> Unit
        }
        listener?.invoke()
    }

    private fun syncConnection(state: Int) {
        val connection = currentConnection ?: return
        try {
            when (state) {
                Call.STATE_ACTIVE -> connection.setActive()
                Call.STATE_DIALING -> connection.setDialing()
                Call.STATE_RINGING -> connection.setRinging()
                Call.STATE_DISCONNECTED -> {
                    connection.setDisconnected(
                        DisconnectCause(DisconnectCause.REMOTE)
                    )
                    connection.destroy()
                    if (currentConnection === connection) currentConnection = null
                }
                else -> Unit
            }
        } catch (_: RuntimeException) {
            // Connection may already be in a terminal/intermediate state.
        }
    }

    private fun maybeAutoStartRecording() {
        val activePrefs = prefs ?: return
        if (activePrefs.experimentalRecordingEnabled) {
            recorder?.start()
        }
    }

    private fun cleanupCall() {
        recorder?.stopIfRecording()
        proximity?.release()
    }
}
