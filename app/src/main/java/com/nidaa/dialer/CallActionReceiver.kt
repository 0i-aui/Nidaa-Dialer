package com.nidaa.dialer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Notification actions (answer / reject / end / mute / speaker) routed to the
 * exact target [android.telecom.Call] identified by [CallNotification.EXTRA_CALL_ID].
 * Not exported: only this app's own PendingIntents can reach it.
 */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        CallSession.bind(context)
        val callId = intent?.getIntExtra(CallNotification.EXTRA_CALL_ID, -1) ?: -1
        val target = if (callId >= 0) CallSession.findCallById(callId) else CallSession.currentCall
        when (intent?.action) {
            CallNotification.ACTION_ANSWER -> CallSession.answer(target)
            CallNotification.ACTION_REJECT,
            CallNotification.ACTION_END -> {
                if (target != null) {
                    CallSession.rejectOrEnd(target)
                } else {
                    if (callId >= 0) CallNotification.cancelForId(context, callId)
                    if (!CallSession.hasActiveCalls) CallNotification.cancelAll(context)
                }
            }
            CallNotification.ACTION_TOGGLE_MUTE -> CallSession.toggleMute()
            CallNotification.ACTION_TOGGLE_SPEAKER -> CallSession.toggleSpeaker()
        }
    }
}
