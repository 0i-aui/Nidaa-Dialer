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
 * Tracks every call Telecom hands the InCallService: a ringing call wins
 * the screen, then the active / dialing one, then a held one. The others
 * stay reachable through the call-waiting actions instead of being invisible.
 *
 * Concurrency: diagnostic logging uses its own lock to avoid lock-order
 * inversion with CallRecorder, and notification/UI callbacks always run
 * outside the CallSession monitor lock.
 */
object CallSession {

    private val diagnosticLock = Any()
    private val diagnosticEvents = mutableListOf<String>()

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
    private var proximity: ProximityController? = null

    fun logDiagnostic(event: String) {
        synchronized(diagnosticLock) {
            diagnosticEvents.add(event)
            while (diagnosticEvents.size > 12) diagnosticEvents.removeAt(0)
        }
    }

    fun diagnosticEvents(): List<String> = synchronized(diagnosticLock) {
        diagnosticEvents.toList()
    }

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

    fun onCallAdded(call: Call) {
        logDiagnostic(
            "onCallAdded direction=" + call.details?.callDirection +
                " state=" + call.state
        )
        val snapshot = synchronized(this) {
            if (calls.contains(call)) {
                return@synchronized snapshotLocked()
            }
            val callback = object : Call.Callback() {
                override fun onStateChanged(c: Call, state: Int) {
                    val stateSnapshot = synchronized(this@CallSession) {
                        if (state == Call.STATE_DISCONNECTED) {
                            proximity?.release(waitForNoProximity = true)
                        }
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
                        snapshotLocked()
                    }
                    dispatchSnapshot(stateSnapshot)
                }

                override fun onDetailsChanged(c: Call, details: Call.Details) {
                    val detailsSnapshot = synchronized(this@CallSession) { snapshotLocked() }
                    dispatchSnapshot(detailsSnapshot)
                }
            }
            callbacks[call] = callback
            call.registerCallback(callback)
            calls.add(call)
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
            snapshotLocked()
        }
        dispatchSnapshot(snapshot)
    }

    fun onCallRemoved(call: Call) {
        val snapshot = synchronized(this) {
            callbacks.remove(call)?.let { runCatching { call.unregisterCallback(it) } }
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
            snapshotLocked()
        }
        dispatchSnapshot(snapshot)
    }

    fun onAudioStateChanged(state: CallAudioState?) {
        val cb = synchronized(this) {
            audioState = state
            applyProximityLocked()
            listener
        }
        cb?.invoke()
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

    fun toggleRecording(context: Context): Boolean {
        val result: Boolean
        val snapshot: NotifySnapshot
        synchronized(this) {
            bind(context)
            if (CallRecorder.isRecording) {
                CallRecorder.stop()
                recordingCall = null
                result = false
                snapshot = snapshotLocked()
            } else {
                val call = pickCurrentLocked()
                if (call == null ||
                    (call.state != Call.STATE_ACTIVE && call.state != Call.STATE_HOLDING)
                ) {
                    CallRecorder.clearError()
                    result = false
                    snapshot = snapshotLocked()
                } else {
                    val number = call.details?.handle?.schemeSpecificPart
                    val started = CallRecorder.start(context, number)
                    if (started) recordingCall = call
                    result = started
                    snapshot = snapshotLocked()
                }
            }
        }
        dispatchSnapshot(snapshot)
        return result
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

    private data class NotifySnapshot(
        val context: Context?,
        val currentCall: Call?,
        val listener: (() -> Unit)?
    )

    private fun snapshotLocked(): NotifySnapshot =
        NotifySnapshot(appContext, pickCurrentLocked(), listener)

    private fun dispatchSnapshot(snapshot: NotifySnapshot) {
        snapshot.context?.let { ctx ->
            CallNotification.update(ctx, snapshot.currentCall)
        }
        snapshot.listener?.invoke()
    }
}
