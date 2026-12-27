package com.ahmedsameh.realm3dialer

import android.content.Context
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.VideoProfile

/**
 * Holds the live telecom calls for the in-call UI and notification.
 * Memory-only: nothing here survives process death, and no call data is
 * persisted, logged or uploaded.
 *
 * Tracks every call Telecom hands the InCallService (addressing Instinct's
 * seq 269 limitation): a ringing call wins the screen, then the active /
 * dialing one, then a held one. The others stay reachable through the
 * call-waiting actions instead of being invisible.
 */
object CallSession {

    private val calls = mutableListOf<Call>()
    private val callbacks = mutableMapOf<Call, Call.Callback>()

    @Volatile
    var audioState: CallAudioState? = null
        private set

    @Volatile
    private var service: InCallService? = null

    @Volatile
    private var appContext: Context? = null

    /** Invoked (possibly on a binder thread) whenever call state changes. */
    @Volatile
    var listener: (() -> Unit)? = null

    private var prefs: DialPrefs? = null
    /** The single Call instance currently associated with the recorder. */
    private var recordingCall: Call? = null

    // Runtime evidence for diagnostics (Instinct, seq 484): what the
    // service and notification actually did, with no name or number.
    private val diagnosticEvents = mutableListOf<String>()

    @Synchronized
    fun logDiagnostic(event: String) {
        diagnosticEvents.add(event)
        while (diagnosticEvents.size > 12) diagnosticEvents.removeAt(0)
    }

    @Synchronized
    fun diagnosticEvents(): List<String> = diagnosticEvents.toList()
    private var proximity: ProximityController? = null

    /** The call the UI should show right now, or null when there is none. */
    val currentCall: Call?
        @Synchronized get() = pickCurrentLocked()

    /** All live calls, current first. */
    @Synchronized
    fun allCalls(): List<Call> {
        val current = pickCurrentLocked()
        return if (current == null) calls.toList()
        else listOf(current) + calls.filter { it !== current }
    }

    @Synchronized
    fun bind(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (prefs == null) prefs = DialPrefs(ctx)
        if (proximity == null) proximity = ProximityController(ctx)
    }

    fun prefs(context: Context): DialPrefs {
        bind(context)
        return prefs!!
    }

    @Synchronized
    fun attachService(inCallService: InCallService) {
        service = inCallService
        bind(inCallService)
    }

    @Synchronized
    fun detachService(inCallService: InCallService) {
        if (service !== inCallService) return
        service = null
        callbacks.forEach { (call, callback) ->
            runCatching { call.unregisterCallback(callback) }
        }
        callbacks.clear()
        calls.clear()
        recordingCall = null
        if (CallRecorder.isRecording) CallRecorder.stop()
        proximity?.release(waitForNoProximity = true)
        audioState = null
    }

    @Synchronized
    fun onCallAdded(call: Call) {
        logDiagnostic(
            "onCallAdded direction=" + call.details?.callDirection +
                " state=" + call.state
        )
        if (calls.contains(call)) {
            notifyChangedLocked()
            return
        }
        val callback = object : Call.Callback() {
            override fun onStateChanged(c: Call, state: Int) {
                synchronized(this@CallSession) {
                    if (state == Call.STATE_DISCONNECTED) {
                        proximity?.release(waitForNoProximity = true)
                    }
                    // Do not keep recording a held call when another call
                    // becomes active. A recorder is intentionally tied to
                    // one Telecom Call, not to the process as a whole.
                    if (CallRecorder.isRecording &&
                        recordingCall?.state != Call.STATE_ACTIVE
                    ) {
                        CallRecorder.stop()
                        recordingCall = null
                    }
                    if (state == Call.STATE_ACTIVE &&
                        prefs?.autoRecordCalls == true &&
                        !CallRecorder.isRecording &&
                        recordingCall == null
                    ) {
                        appContext?.let { ctx ->
                            if (CallRecorder.start(ctx, c.details?.handle?.schemeSpecificPart)) {
                                recordingCall = c
                            }
                        }
                    }
                    if (calls.none { it.state == Call.STATE_ACTIVE || it.state == Call.STATE_HOLDING }) {
                        if (CallRecorder.isRecording) CallRecorder.stop()
                        recordingCall = null
                    }
                    applyProximityLocked()
                    notifyChangedLocked()
                }
            }

            override fun onDetailsChanged(c: Call, details: Call.Details) {
                synchronized(this@CallSession) { notifyChangedLocked() }
            }
        }
        callbacks[call] = callback
        call.registerCallback(callback)
        calls.add(call)
        // Telecom may deliver an already-active call after the service is
        // rebound. In that case no state callback is guaranteed to arrive.
        if (call.state == Call.STATE_ACTIVE &&
            prefs?.autoRecordCalls == true &&
            !CallRecorder.isRecording &&
            recordingCall == null
        ) {
            appContext?.let { ctx ->
                if (CallRecorder.start(ctx, call.details?.handle?.schemeSpecificPart)) {
                    recordingCall = call
                }
            }
        }
        applyProximityLocked()
        notifyChangedLocked()
    }

    @Synchronized
    fun onCallRemoved(call: Call) {
        callbacks.remove(call)?.let { call.unregisterCallback(it) }
        calls.remove(call)
        if (recordingCall === call) {
            if (CallRecorder.isRecording) CallRecorder.stop()
            recordingCall = null
        }
        if (calls.isEmpty()) {
            proximity?.release(waitForNoProximity = true)
            if (CallRecorder.isRecording) CallRecorder.stop()
            recordingCall = null
            CallRecorder.clearError()
            audioState = null
        } else {
            applyProximityLocked()
        }
        notifyChangedLocked()
    }

    @Synchronized
    fun onAudioStateChanged(state: CallAudioState?) {
        audioState = state
        applyProximityLocked()
        listener?.invoke()
    }

    // -- Actions, all routed through Telecom; failures are silent no-ops
    //    because the next state callback redraws the truth. -------------

    fun answer(call: Call? = currentCall) {
        try {
            call?.answer(VideoProfile.STATE_AUDIO_ONLY)
        } catch (_: RuntimeException) {
        }
    }

    /** Reject a ringing call, disconnect anything else. */
    fun rejectOrEnd(call: Call? = currentCall) {
        try {
            if (call?.state == Call.STATE_RINGING) {
                call.reject(false, null)
            } else {
                call?.disconnect()
            }
        } catch (_: RuntimeException) {
        }
    }

    fun toggleHold(call: Call? = currentCall) {
        try {
            when (call?.state) {
                Call.STATE_ACTIVE -> call.hold()
                Call.STATE_HOLDING -> call.unhold()
                else -> Unit
            }
        } catch (_: RuntimeException) {
        }
    }

    @Synchronized
    fun swapCalls() {
        val held = calls.firstOrNull { it.state == Call.STATE_HOLDING }
        val active = calls.firstOrNull { it.state == Call.STATE_ACTIVE }
        try {
            if (held != null) {
                held.unhold()
            } else if (active != null) {
                active.hold()
            }
        } catch (_: RuntimeException) {
        }
    }

    @Synchronized
    fun toggleRecording(context: Context): Boolean {
        bind(context)
        if (CallRecorder.isRecording) {
            CallRecorder.stop()
            recordingCall = null
            notifyChangedLocked()
            return false
        }
        val call = pickCurrentLocked()
        if (call == null ||
            (call.state != Call.STATE_ACTIVE && call.state != Call.STATE_HOLDING)
        ) {
            CallRecorder.clearError()
            notifyChangedLocked()
            return false
        }
        val number = call?.details?.handle?.schemeSpecificPart
        val started = CallRecorder.start(context, number)
        if (started) recordingCall = call
        notifyChangedLocked()
        return started
    }

    fun setMuted(muted: Boolean) {
        try {
            service?.setMuted(muted)
        } catch (_: RuntimeException) {
        }
    }

    fun setAudioRoute(route: Int) {
        try {
            service?.setAudioRoute(route)
        } catch (_: RuntimeException) {
        }
    }

    /** Re-applies the proximity setting immediately (toggled mid-call). */
    @Synchronized
    fun applyProximityForCurrentCall(context: Context) {
        bind(context)
        applyProximityLocked()
    }

    private fun pickCurrentLocked(): Call? {
        if (calls.isEmpty()) return null
        val priority = listOf(
            Call.STATE_RINGING,
            Call.STATE_ACTIVE,
            Call.STATE_DIALING,
            Call.STATE_CONNECTING,
            Call.STATE_NEW,
            Call.STATE_HOLDING,
            Call.STATE_DISCONNECTING
        )
        for (state in priority) {
            calls.firstOrNull { it.state == state }?.let { return it }
        }
        return calls.first()
    }

    private fun applyProximityLocked() {
        val hasActiveOrDialing = calls.any {
            it.state == Call.STATE_ACTIVE ||
                it.state == Call.STATE_DIALING ||
                it.state == Call.STATE_CONNECTING
        }
        val engage = ProximityPolicy.shouldEngage(
            hasActiveOrDialingCall = hasActiveOrDialing,
            audioRoute = audioState?.route,
            disableProximityScreenOff = prefs?.disableProximityScreenOff == true
        )
        proximity?.applyForActiveCall(disableProximityScreenOff = !engage)
    }

    private fun notifyChangedLocked() {
        val ctx = appContext
        if (ctx != null) {
            CallNotification.update(ctx, pickCurrentLocked())
        }
        listener?.invoke()
    }
}
