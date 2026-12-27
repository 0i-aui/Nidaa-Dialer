package com.ahmedsameh.realm3dialer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Notification actions (answer / reject / end). Not exported: only this
 * app's own PendingIntents can reach it, and every action goes through
 * Telecom via [CallSession].
 */
class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        CallSession.bind(context)
        when (intent?.action) {
            CallNotification.ACTION_ANSWER -> CallSession.answer()
            CallNotification.ACTION_REJECT,
            CallNotification.ACTION_END -> CallSession.rejectOrEnd()
        }
    }
}
