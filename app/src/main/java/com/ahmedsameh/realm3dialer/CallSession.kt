package com.ahmedsameh.realm3dialer

import android.app.KeyguardManager
import android.content.Context
import android.media.AudioManager
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.VideoProfile
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

/**
 * Holds the live telecom calls for the in-call UI and notification.
 * Memory-only: nothing here survives process death, and no call data is
 * persisted, logged or uploaded.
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

    private val extraListeners = CopyOnWriteArraySet<() -> Unit>()

    fun addListener(l: () -> Unit) {
        extraListeners.add(l)
    }

    fun removeListener(l: () -> Unit) {
        extraListeners.remove(l)
    }

    @Volatile
    var isRingerSilenced: Boolean = false
        private set

    private val lookupExecutor = Executors.newSingleThreadExecutor()
    private val contactNameCache = mutableMapOf<String, String>()
    private val pendingLookups = mutableSetOf<String>()

    private var prefs: DialPrefs? = null
    /** The single Call instance currently associated with the recorder. */
    private var recordingCall: Call? = null
    /** Restores previous audio route & volume when speaker-assist was turned on for recording. */
    private var previousRouteBeforeSpeakerAssist: Int? = null
    private var previousVoiceCallVolume: Int? = null
    private var proximity: ProximityController? = null
    private var announcedCall: Call? = null
    private var cubeFallbackDoneForCall: Call? = null

    @Synchronized
    fun resolvedContactName(number: String?): String? =
        if (number.isNullOrBlank()) null else contactNameCache[number]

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
        stopRecordingAndRestoreRouteLocked()
        service = null
        callbacks.forEach { (call, callback) ->
            runCatching { call.unregisterCallback(callback) }
        }
        callbacks.clear()
        calls.clear()
        announcedCall = null
        cubeFallbackDoneForCall = null
        isRingerSilenced = false
        contactNameCache.clear()
        pendingLookups.clear()
        CallerAnnouncer.stop()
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
                            if (announcedCall === c) {
                                announcedCall = null
                                CallerAnnouncer.stop()
                            }
                        } else if (state == Call.STATE_ACTIVE || state == Call.STATE_HOLDING) {
                            isRingerSilenced = false
                            if (announcedCall === c) {
                                announcedCall = null
                                CallerAnnouncer.stop()
                            }
                        }
                        // Pause/resume recording smoothly across hold transitions instead of aborting.
                        if (CallRecorder.isRecording && recordingCall === c) {
                            when (state) {
                                Call.STATE_HOLDING -> CallRecorder.pause()
                                Call.STATE_ACTIVE -> CallRecorder.resume()
                                Call.STATE_DISCONNECTING, Call.STATE_DISCONNECTED ->
                                    stopRecordingAndRestoreRouteLocked()
                            }
                        }
                        if (state == Call.STATE_ACTIVE &&
                            prefs?.autoRecordCalls == true &&
                            !CallRecorder.isRecording &&
                            recordingCall == null
                        ) {
                            appContext?.let { ctx ->
                                startRecordingWithAssistLocked(ctx, c)
                            }
                        }
                        if (calls.none { it.state == Call.STATE_ACTIVE || it.state == Call.STATE_HOLDING }) {
                            stopRecordingAndRestoreRouteLocked()
                        }
                        applyProximityLocked()
                        snapshotLocked()
                    }
                    dispatchSnapshot(stateSnapshot)
                }

                override fun onDetailsChanged(c: Call, details: Call.Details) {
                    val detailsSnapshot = synchronized(this@CallSession) {
                        scheduleContactLookupLocked(c)
                        snapshotLocked()
                    }
                    dispatchSnapshot(detailsSnapshot)
                }
            }
            callbacks[call] = callback
            call.registerCallback(callback)
            calls.add(call)
            if (call.state == Call.STATE_RINGING) {
                isRingerSilenced = false
            }
            if (call.state == Call.STATE_RINGING && announcedCall !== call) {
                announcedCall = call
                val ctx = appContext
                if (ctx != null) {
                    val number = call.details?.handle?.schemeSpecificPart
                    val hint = call.details?.callerDisplayName
                    CallerAnnouncer.announceIncoming(ctx, number, hint)
                }
            }
            if (call.state == Call.STATE_ACTIVE &&
                prefs?.autoRecordCalls == true &&
                !CallRecorder.isRecording &&
                recordingCall == null
            ) {
                appContext?.let { ctx ->
                    startRecordingWithAssistLocked(ctx, call)
                }
            }
            scheduleContactLookupLocked(call)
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
                stopRecordingAndRestoreRouteLocked()
            }
            if (announcedCall === call) {
                announcedCall = null
                CallerAnnouncer.stop()
            }
            if (cubeFallbackDoneForCall === call) {
                cubeFallbackDoneForCall = null
            }
            if (calls.isEmpty()) {
                proximity?.release(waitForNoProximity = true)
                stopRecordingAndRestoreRouteLocked()
                CallRecorder.clearError()
                audioState = null
                isRingerSilenced = false
                contactNameCache.clear()
                pendingLookups.clear()
            } else {
                if (calls.none { it.state == Call.STATE_RINGING }) {
                    isRingerSilenced = false
                }
                applyProximityLocked()
            }
            snapshotLocked()
        }
        dispatchSnapshot(snapshot)
    }

    fun onAudioStateChanged(state: CallAudioState?) {
        val snapshot = synchronized(this) {
            audioState = state
            applyProximityLocked()
            snapshotLocked()
        }
        dispatchSnapshot(snapshot)
    }

    // -- Actions, all routed through Telecom; failures are silent no-ops
    //    because the next state callback redraws the truth. -------------

    fun answer(call: Call? = currentCall) {
        CallerAnnouncer.stop()
        try {
            call?.answer(VideoProfile.STATE_AUDIO_ONLY)
        } catch (_: RuntimeException) {
        }
    }

    /** Reject a ringing call, disconnect anything else. */
    fun rejectOrEnd(call: Call? = currentCall) {
        CallerAnnouncer.stop()
        try {
            if (call?.state == Call.STATE_RINGING) {
                call.reject(false, null)
            } else {
                call?.disconnect()
            }
        } catch (_: RuntimeException) {
        }
    }

    /** Silences the incoming ringer & stops caller-name speech without rejecting the call. */
    fun silenceRinger(context: Context): Boolean {
        CallerAnnouncer.stop()
        val silenced = runCatching {
            val tm = context.getSystemService(android.telecom.TelecomManager::class.java)
            if (tm != null) {
                tm.silenceRinger()
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (silenced) {
            val snapshot = synchronized(this) {
                bind(context)
                isRingerSilenced = true
                snapshotLocked()
            }
            dispatchSnapshot(snapshot)
        }
        return silenced
    }

    fun toggleMute() {
        val nextMuted = audioState?.isMuted != true
        setMuted(nextMuted)
    }

    fun toggleSpeaker() {
        val currentRoute = audioState?.route
        val nextRoute = if (currentRoute == CallAudioState.ROUTE_SPEAKER) {
            CallAudioState.ROUTE_WIRED_OR_EARPIECE
        } else {
            CallAudioState.ROUTE_SPEAKER
        }
        setAudioRoute(nextRoute)
    }

    /** Re-posts/promotes the active call notification (e.g. when leaving the UI or task). */
    fun ensureNotification(context: Context) {
        val snapshot = synchronized(this) {
            bind(context)
            val current = pickCurrentLocked()
            if (current != null) scheduleContactLookupLocked(current)
            snapshotLocked()
        }
        dispatchSnapshot(snapshot)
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
                stopRecordingAndRestoreRouteLocked()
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
                    result = startRecordingWithAssistLocked(context, call)
                    snapshot = snapshotLocked()
                }
            }
        }
        dispatchSnapshot(snapshot)
        return result
    }

    /** One-tap helper to route audio to speaker and boost volume so the mic captures the remote side. */
    @Synchronized
    fun enableSpeakerForRecording() {
        val currentRoute = audioState?.route
        if (currentRoute != CallAudioState.ROUTE_SPEAKER) {
            if (previousRouteBeforeSpeakerAssist == null && currentRoute != null) {
                previousRouteBeforeSpeakerAssist = currentRoute
            }
            setAudioRoute(CallAudioState.ROUTE_SPEAKER)
        }
        if (prefs?.boostSpeakerVolumeOnRecord != false) {
            boostVoiceCallVolumeLocked()
        }
    }

    private fun boostVoiceCallVolumeLocked() {
        val ctx = appContext ?: return
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        try {
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
            val curVol = am.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
            val targetVol = (maxVol * 0.9f).toInt().coerceIn(1, maxVol)
            if (curVol < targetVol) {
                if (previousVoiceCallVolume == null) {
                    previousVoiceCallVolume = curVol
                }
                am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, targetVol, 0)
                logDiagnostic("speaker volume boosted $curVol -> $targetVol/$maxVol")
            }
        } catch (_: RuntimeException) {
        }
    }

    private fun restoreVoiceCallVolumeLocked() {
        val oldVol = previousVoiceCallVolume ?: return
        previousVoiceCallVolume = null
        val ctx = appContext ?: return
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        runCatching { am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, oldVol, 0) }
    }

    /**
     * Cube ACR Helper-style smart fallback: if direct VOICE_CALL capture runs
     * silently (peak=0) for >3.5s during an active call, automatically restart
     * on low-AEC PCM VOICE_RECOGNITION + AGC (+ optional speaker assist).
     */
    fun tryCubeHelperFallbackOnSilence(context: Context): Boolean {
        val snapshot: NotifySnapshot
        val switched: Boolean
        synchronized(this) {
            bind(context)
            val p = prefs ?: return false
            if (!p.cubeHelperModeEnabled || !p.cubeAutoSwitchOnSilence) return false
            val call = recordingCall ?: return false
            if (cubeFallbackDoneForCall === call) return false
            if (!CallRecorder.isRecording || CallRecorder.isPaused) return false
            if (!CallRecorder.isDirectCallSource || CallRecorder.peakAmplitude > 0) return false
            if (CallRecorder.elapsedMillis() < 3_500L) return false

            cubeFallbackDoneForCall = call
            logDiagnostic("cube helper: silent VOICE_CALL detected -> switching to PCM_VOICE_RECOGNITION+AGC")
            CallRecorder.stop()
            CallRecorder.clearError()
            switched = startRecordingWithAssistLocked(
                context,
                call,
                overrideMode = CallRecorder.SourceMode.PCM_VOICE_RECOGNITION
            )
            snapshot = snapshotLocked()
        }
        if (switched) dispatchSnapshot(snapshot)
        return switched
    }

    private fun startRecordingWithAssistLocked(
        context: Context,
        call: Call,
        overrideMode: CallRecorder.SourceMode? = null
    ): Boolean {
        val number = call.details?.handle?.schemeSpecificPart
        val started = CallRecorder.start(context, number, overrideMode)
        if (!started) return false
        recordingCall = call
        if (call.state == Call.STATE_HOLDING) {
            CallRecorder.pause()
        }
        // Only auto-switch earpiece -> speaker when user opted in AND we are on an
        // acoustic/microphone source (not direct VOICE_CALL line capture).
        val currentRoute = audioState?.route
        val shouldAssist = prefs?.speakerAssistOnRecord == true &&
            !CallRecorder.isDirectCallSource &&
            (currentRoute == null || currentRoute == CallAudioState.ROUTE_EARPIECE)
        if (shouldAssist) {
            previousRouteBeforeSpeakerAssist = currentRoute ?: CallAudioState.ROUTE_EARPIECE
            setAudioRoute(CallAudioState.ROUTE_SPEAKER)
            if (prefs?.boostSpeakerVolumeOnRecord == true) {
                boostVoiceCallVolumeLocked()
            }
            logDiagnostic("speaker assist enabled for recording")
        }
        return true
    }

    private fun stopRecordingAndRestoreRouteLocked() {
        if (CallRecorder.isRecording) {
            CallRecorder.stop()
        }
        recordingCall = null
        restoreVoiceCallVolumeLocked()
        val restoreRoute = previousRouteBeforeSpeakerAssist
        previousRouteBeforeSpeakerAssist = null
        if (restoreRoute != null &&
            calls.isNotEmpty() &&
            audioState?.route == CallAudioState.ROUTE_SPEAKER
        ) {
            setAudioRoute(restoreRoute)
            logDiagnostic("speaker assist restored route=$restoreRoute")
        }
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

    private fun scheduleContactLookupLocked(call: Call) {
        val ctx = appContext ?: return
        val number = call.details?.handle?.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: return
        if (contactNameCache.containsKey(number) || pendingLookups.contains(number)) return
        val locked = ctx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        if (locked) return
        pendingLookups.add(number)
        lookupExecutor.execute {
            val found = runCatching { ContactLookup.lookup(ctx, number).displayName }.getOrNull()
            val snapshot = synchronized(this) {
                pendingLookups.remove(number)
                val stillLocked = ctx.getSystemService(KeyguardManager::class.java)
                    ?.isKeyguardLocked == true
                if (!stillLocked && !found.isNullOrBlank()) {
                    contactNameCache[number] = found
                    snapshotLocked()
                } else {
                    null
                }
            }
            if (snapshot != null) {
                dispatchSnapshot(snapshot)
            }
        }
    }

    private data class NotifySnapshot(
        val context: Context?,
        val currentCall: Call?,
        val audioState: CallAudioState?,
        val contactName: String?,
        val ringerSilenced: Boolean,
        val foregroundHost: DialerInCallService?,
        val listener: (() -> Unit)?
    )

    private fun snapshotLocked(): NotifySnapshot {
        val current = pickCurrentLocked()
        val number = current?.details?.handle?.schemeSpecificPart
        val locked = appContext?.getSystemService(KeyguardManager::class.java)
            ?.isKeyguardLocked == true
        val contactName = if (!locked && !number.isNullOrBlank()) contactNameCache[number] else null
        return NotifySnapshot(
            context = appContext,
            currentCall = current,
            audioState = audioState,
            contactName = contactName,
            ringerSilenced = isRingerSilenced,
            foregroundHost = service as? DialerInCallService,
            listener = listener
        )
    }

    private fun dispatchSnapshot(snapshot: NotifySnapshot) {
        snapshot.context?.let { ctx ->
            CallNotification.update(
                context = ctx,
                call = snapshot.currentCall,
                audioState = snapshot.audioState,
                contactName = snapshot.contactName,
                ringerSilenced = snapshot.ringerSilenced,
                foregroundHost = snapshot.foregroundHost
            )
        }
        snapshot.listener?.invoke()
        extraListeners.forEach { it.invoke() }
    }
}
