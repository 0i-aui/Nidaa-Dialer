package com.nidaa.dialer

import android.content.Context
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.VideoProfile
import java.util.IdentityHashMap

/**
 * Holds live telecom calls with stable per-call IDs for per-call notifications,
 * conference merge, reject-with-message, and lock-safe caller announcement.
 * Auto-recording behavior is preserved unchanged.
 */
object CallSession {

    private val diagnosticLock = Any()
    private val diagnosticEvents = mutableListOf<String>()

    private val calls = mutableListOf<Call>()
    private val callbacks = mutableMapOf<Call, Call.Callback>()
    private val callIds = IdentityHashMap<Call, Int>()
    private val endingCalls = java.util.Collections.newSetFromMap(IdentityHashMap<Call, Boolean>())
    private var nextCallId = 1001

    @Volatile var audioState: CallAudioState? = null
        private set
    @Volatile var hasActiveCalls: Boolean = false
        private set
    @Volatile private var service: InCallService? = null
    @Volatile private var appContext: Context? = null
    @Volatile var listener: (() -> Unit)? = null

    private var prefs: DialPrefs? = null
    private var recordingCall: Call? = null
    private var proximity: ProximityController? = null

    fun logDiagnostic(event: String) {
        synchronized(diagnosticLock) {
            diagnosticEvents.add(event)
            while (diagnosticEvents.size > 24) diagnosticEvents.removeAt(0)
        }
    }

    fun diagnosticEvents(): List<String> = synchronized(diagnosticLock) {
        diagnosticEvents.toList()
    }

    val currentCall: Call?
        @Synchronized get() = pickCurrentLocked()

    @Synchronized
    fun allCalls(): List<Call> {
        val live = calls.filter { isLiveCallLocked(it) }
        val current = pickCurrentLocked()
        return if (current == null) live
        else listOf(current) + live.filter { it !== current }
    }

    @Synchronized
    fun findCallById(id: Int): Call? = callIds.entries.firstOrNull { it.value == id }?.key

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
        endingCalls.clear()
        hasActiveCalls = false
        callIds.clear()
        recordingCall = null
        if (CallRecorder.isRecording) CallRecorder.stopAsync()
        CallRecorder.releaseModeOverride()
        proximity?.release(waitForNoProximity = true)
        CallFlashController.stop()
        CallerAnnouncer.stop()
        appContext?.let { CallNotification.cancelAll(it) }
        audioState = null
    }

    fun onCallAdded(call: Call) {
        logDiagnostic(
            "onCallAdded direction=${call.details?.callDirection} state=${call.state}"
        )
        val snapshot = synchronized(this) {
            if (calls.contains(call)) {
                return@synchronized snapshotLocked()
            }
            callIds.getOrPut(call) { nextCallId++ }
            val callback = object : Call.Callback() {
                override fun onStateChanged(c: Call, state: Int) {
                    val stateSnapshot = synchronized(this@CallSession) {
                        if (state == Call.STATE_DISCONNECTED || state == Call.STATE_DISCONNECTING) {
                            endingCalls.add(c)
                            proximity?.release(waitForNoProximity = true)
                        }
                        hasActiveCalls = calls.any { isLiveCallLocked(it) }
                        if (CallRecorder.isRecording &&
                            recordingCall?.state != Call.STATE_ACTIVE &&
                            recordingCall?.state != Call.STATE_HOLDING
                        ) {
                            CallRecorder.stopAsync()
                            recordingCall = null
                        }
                        if (state == Call.STATE_ACTIVE &&
                            c !in endingCalls &&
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
                        if (calls.none { it !in endingCalls && it.state == Call.STATE_RINGING }) {
                            CallerAnnouncer.stop()
                            CallFlashController.stop()
                        }
                        if (calls.none { it !in endingCalls && (it.state == Call.STATE_ACTIVE || it.state == Call.STATE_HOLDING) }) {
                            if (CallRecorder.isRecording) CallRecorder.stopAsync()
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
            hasActiveCalls = calls.any { isLiveCallLocked(it) }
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
        if (call.state == Call.STATE_RINGING) {
            appContext?.let { ctx ->
                CallerAnnouncer.announceIfAllowed(ctx, call)
                CallFlashController.startIfAllowed(ctx)
            }
        }
    }

    fun onCallRemoved(call: Call) {
        val snapshot = synchronized(this) {
            callbacks.remove(call)?.let { runCatching { call.unregisterCallback(it) } }
            calls.remove(call)
            endingCalls.remove(call)
            hasActiveCalls = calls.any { isLiveCallLocked(it) }
            callIds.remove(call)
            if (recordingCall === call) {
                if (CallRecorder.isRecording) CallRecorder.stopAsync()
                recordingCall = null
            }
            if (!hasActiveCalls) {
                proximity?.release(waitForNoProximity = true)
                if (CallRecorder.isRecording) CallRecorder.stopAsync()
                recordingCall = null
                CallRecorder.releaseModeOverride()
                CallRecorder.clearError()
                if (calls.isEmpty()) audioState = null
                CallerAnnouncer.stop()
                CallFlashController.stop()
            } else {
                if (calls.none { it !in endingCalls && it.state == Call.STATE_RINGING }) {
                    CallFlashController.stop()
                }
                applyProximityLocked()
            }
            snapshotLocked()
        }
        dispatchSnapshot(snapshot)
        if (snapshot.entries.isEmpty()) {
            snapshot.context?.let { CallNotification.cancelAll(it) }
        }
    }

    fun onAudioStateChanged(state: CallAudioState?) {
        val snapshot = synchronized(this) {
            audioState = state
            applyProximityLocked()
            snapshotLocked()
        }
        dispatchSnapshot(snapshot)
    }

    // -- Call Actions --------------------------------------------------

    fun answer(call: Call? = currentCall) {
        CallerAnnouncer.stop()
        CallFlashController.stop()
        runCatching { call?.answer(VideoProfile.STATE_AUDIO_ONLY) }
    }

    fun rejectOrEnd(call: Call? = currentCall) {
        CallerAnnouncer.stop()
        CallFlashController.stop()
        val snapshot = synchronized(this) {
            if (call != null) {
                endingCalls.add(call)
                val removedId = callIds[call]
                if (recordingCall === call || calls.none { isLiveCallLocked(it) }) {
                    if (CallRecorder.isRecording) CallRecorder.stopAsync()
                    recordingCall = null
                }
                hasActiveCalls = calls.any { isLiveCallLocked(it) }
                if (!hasActiveCalls) {
                    proximity?.release(waitForNoProximity = true)
                    appContext?.let { CallNotification.cancelAll(it) }
                } else if (removedId != null) {
                    appContext?.let { CallNotification.cancelForId(it, removedId) }
                }
                applyProximityLocked()
            } else if (calls.none { isLiveCallLocked(it) }) {
                hasActiveCalls = false
                appContext?.let { CallNotification.cancelAll(it) }
            }
            snapshotLocked()
        }
        dispatchSnapshot(snapshot)
        try {
            if (call?.state == Call.STATE_RINGING) {
                runCatching { call.reject(false, null) }
                    .onFailure { runCatching { call.disconnect() } }
            } else {
                call?.disconnect()
            }
        } catch (_: RuntimeException) {
        }
    }

    fun rejectWithMessage(call: Call? = currentCall, message: String) {
        CallerAnnouncer.stop()
        CallFlashController.stop()
        val snapshot = synchronized(this) {
            if (call != null) {
                endingCalls.add(call)
                val removedId = callIds[call]
                hasActiveCalls = calls.any { isLiveCallLocked(it) }
                if (!hasActiveCalls) {
                    appContext?.let { CallNotification.cancelAll(it) }
                } else if (removedId != null) {
                    appContext?.let { CallNotification.cancelForId(it, removedId) }
                }
            }
            snapshotLocked()
        }
        dispatchSnapshot(snapshot)
        runCatching { call?.reject(true, message) }
            .onFailure { runCatching { call?.disconnect() } }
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
        val held = calls.firstOrNull { isLiveCallLocked(it) && it.state == Call.STATE_HOLDING }
        val active = calls.firstOrNull { isLiveCallLocked(it) && it.state == Call.STATE_ACTIVE }
        try {
            if (held != null) held.unhold()
            else active?.hold()
        } catch (_: RuntimeException) {
        }
    }

    @Synchronized
    fun canMergeCalls(): Boolean {
        val active = calls.firstOrNull { isLiveCallLocked(it) && it.state == Call.STATE_ACTIVE } ?: return false
        val held = calls.firstOrNull { isLiveCallLocked(it) && it.state == Call.STATE_HOLDING } ?: return false
        if (active === held) return false
        return runCatching {
            active.details?.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) == true ||
                held.details?.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) == true ||
                active.conferenceableCalls.contains(held) ||
                held.conferenceableCalls.contains(active)
        }.getOrDefault(false)
    }

    @Synchronized
    fun mergeCalls(): Boolean {
        val active = calls.firstOrNull { isLiveCallLocked(it) && it.state == Call.STATE_ACTIVE } ?: return false
        val held = calls.firstOrNull { isLiveCallLocked(it) && it.state == Call.STATE_HOLDING } ?: return false
        return try {
            when {
                active.details?.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) == true -> {
                    active.mergeConference(); true
                }
                held.details?.can(Call.Details.CAPABILITY_MERGE_CONFERENCE) == true -> {
                    held.mergeConference(); true
                }
                active.conferenceableCalls.contains(held) -> {
                    active.conference(held); true
                }
                held.conferenceableCalls.contains(active) -> {
                    held.conference(active); true
                }
                else -> false
            }
        } catch (_: RuntimeException) {
            false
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
        // Note: the opt-in auto-speaker switch now happens inside
        // CallRecorder.start, BEFORE a capture candidate is chosen/opened
        // (v1.2.0) — switching after the recorder started came too late.
        return result
    }

    fun refreshNotifications() {
        val snapshot = synchronized(this) { snapshotLocked() }
        dispatchSnapshot(snapshot)
    }

    fun setMuted(muted: Boolean) {
        runCatching { service?.setMuted(muted) }
    }

    fun toggleMute() {
        val currentlyMuted = audioState?.isMuted == true
        setMuted(!currentlyMuted)
    }

    fun setAudioRoute(route: Int) {
        runCatching { service?.setAudioRoute(route) }
    }

    fun toggleSpeaker() {
        val currentRoute = audioState?.route
        val next = if (currentRoute == CallAudioState.ROUTE_SPEAKER) {
            CallAudioState.ROUTE_EARPIECE
        } else {
            CallAudioState.ROUTE_SPEAKER
        }
        setAudioRoute(next)
    }

    @Synchronized
    fun applyProximityForCurrentCall(context: Context) {
        bind(context)
        applyProximityLocked()
    }

    private fun isLiveCallLocked(call: Call): Boolean =
        call !in endingCalls &&
            call.state != Call.STATE_DISCONNECTED &&
            call.state != Call.STATE_DISCONNECTING

    private fun pickCurrentLocked(): Call? {
        val live = calls.filter { isLiveCallLocked(it) }
        if (live.isEmpty()) return null
        val priority = listOf(
            Call.STATE_RINGING,
            Call.STATE_ACTIVE,
            Call.STATE_DIALING,
            Call.STATE_CONNECTING,
            Call.STATE_NEW,
            Call.STATE_HOLDING
        )
        for (state in priority) {
            live.firstOrNull { it.state == state }?.let { return it }
        }
        return live.first()
    }

    private fun applyProximityLocked() {
        val hasActiveOrDialing = calls.any {
            isLiveCallLocked(it) && (
                it.state == Call.STATE_ACTIVE ||
                    it.state == Call.STATE_DIALING ||
                    it.state == Call.STATE_CONNECTING
                )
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
        val entries: List<Pair<Int, Call>>,
        val listener: (() -> Unit)?
    )

    private fun snapshotLocked(): NotifySnapshot {
        val entries = calls
            .filter { isLiveCallLocked(it) }
            .map { call ->
                val id = callIds.getOrPut(call) { nextCallId++ }
                id to call
            }
        return NotifySnapshot(appContext, entries, listener)
    }

    private fun dispatchSnapshot(snapshot: NotifySnapshot) {
        if (snapshot.entries.isEmpty()) {
            (service as? DialerInCallService)?.demoteForeground()
        }
        snapshot.context?.let { ctx ->
            CallNotification.updateAll(ctx, snapshot.entries)
        }
        snapshot.listener?.invoke()
    }
}
