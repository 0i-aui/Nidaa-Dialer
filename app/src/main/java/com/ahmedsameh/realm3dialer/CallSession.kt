package com.ahmedsameh.realm3dialer

import android.content.Context
import android.telecom.Call

/**
 * Holds the single live telecom [Call] for this MVP. Memory-only: nothing
 * here survives process death, and no call data is persisted or uploaded.
 *
 * Known limitation (Instinct, Pachat seq 269): only one current call is
 * tracked, so concurrent/waiting calls are not represented in the in-call
 * UI. That must be addressed before real-world use or merge; it is not part
 * of the call-path fix in this revision.
 */
object CallSession {
    @Volatile
    var currentCall: Call? = null
        private set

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
