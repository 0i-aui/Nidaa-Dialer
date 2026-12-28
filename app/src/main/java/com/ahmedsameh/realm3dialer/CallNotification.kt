package com.ahmedsameh.realm3dialer

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telecom.Call

/**
 * Per-call notification manager.
 *
 * Each live [Call] receives its own stable notification ID and PendingIntent
 * request codes carrying [EXTRA_CALL_ID], so call waiting never overwrites
 * the active call's notification or routes a button press to the wrong call.
 *
 * Privacy: lock-screen public versions never carry caller name or number.
 * Recording failures and silence warnings post on a dedicated alert channel.
 */
object CallNotification {

    const val ACTION_ANSWER = "com.ahmedsameh.realm3dialer.action.ANSWER"
    const val ACTION_REJECT = "com.ahmedsameh.realm3dialer.action.REJECT"
    const val ACTION_END = "com.ahmedsameh.realm3dialer.action.END"
    const val EXTRA_CALL_ID = "com.ahmedsameh.realm3dialer.extra.CALL_ID"

    private const val CHANNEL_ID = "calls"
    private const val ALERTS_CHANNEL_ID = "recording_alerts"
    const val FOREGROUND_NOTIFICATION_ID = 2900
    private const val ALERT_NOTIFICATION_ID = 2901

    private val activeNotificationIds = mutableSetOf<Int>()

    /** Posts/updates one ongoing notification per live call and cancels stale ones. */
    @Synchronized
    fun updateAll(context: Context, entries: List<Pair<Int, Call>>) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager == null) {
            CallSession.logDiagnostic("notification skipped: no NotificationManager")
            return
        }
        val aliveIds = entries
            .filter { (_, call) -> call.state != Call.STATE_DISCONNECTED }
            .map { it.first }
            .toSet()

        // Cancel notifications for calls that ended or were removed
        val stale = activeNotificationIds - aliveIds
        stale.forEach { id ->
            runCatching { manager.cancel(id) }
            CallSession.logDiagnostic("notification cancelled id=$id")
        }
        activeNotificationIds.clear()

        if (aliveIds.isEmpty()) return
        ensureChannel(manager)
        entries.forEach { (id, call) ->
            if (call.state == Call.STATE_DISCONNECTED) return@forEach
            try {
                manager.notify(id, build(context, id, call))
                activeNotificationIds.add(id)
                CallSession.logDiagnostic(
                    "notification posted id=$id direction=${call.details?.callDirection} state=${call.state}"
                )
            } catch (e: RuntimeException) {
                CallSession.logDiagnostic("notification post failed: ${e.javaClass.simpleName}")
            }
        }
    }

    @Synchronized
    fun cancelAll(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        activeNotificationIds.forEach { id -> runCatching { manager.cancel(id) } }
        activeNotificationIds.clear()
        CallSession.logDiagnostic("all call notifications cancelled")
    }

    /** Surfaces recording start failures, save errors, or sustained silence honestly. */
    fun postRecordingAlert(context: Context, title: String, body: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        ensureAlertsChannel(manager)
        val openApp = PendingIntent.getActivity(
            context,
            ALERT_NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            val n = Notification.Builder(context, ALERTS_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_call)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setContentIntent(openApp)
                .setAutoCancel(true)
                .setColor(context.getColor(R.color.warning_amber))
                .build()
            manager.notify(ALERT_NOTIFICATION_ID, n)
        } catch (_: RuntimeException) {
        }
    }

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(manager)
        ensureAlertsChannel(manager)
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "المكالمات",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "إشعار المكالمة الواردة والجارية"
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun ensureAlertsChannel(manager: NotificationManager) {
        if (manager.getNotificationChannel(ALERTS_CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            ALERTS_CHANNEL_ID,
            "تنبيهات التسجيل",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "تنبيه عند فشل بدء التسجيل أو التقاط صمت كامل"
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        manager.createNotificationChannel(channel)
    }

    private fun build(context: Context, notificationId: Int, call: Call): Notification {
        val ringing = call.state == Call.STATE_RINGING
        val details = call.details
        val number = details?.handle?.schemeSpecificPart
        val keyguardLocked = context.getSystemService(KeyguardManager::class.java)
            ?.isKeyguardLocked == true
        val displayName = if (keyguardLocked) {
            "متصل"
        } else {
            ContactLookup.lookup(context, number).displayName
                ?: details?.callerDisplayName?.takeIf { it.isNotBlank() }
                ?: number
                ?: "رقم مخفي أو غير معروف"
        }
        val simLabel = if (keyguardLocked) null
        else TelecomHelper.accountLabel(context, details?.accountHandle)

        val openIntent = PendingIntent.getActivity(
            context,
            notificationId * 10,
            Intent(context, InCallActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA_CALL_ID, notificationId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val answerIntent = actionIntent(context, ACTION_ANSWER, notificationId, 1)
        val rejectIntent = actionIntent(context, ACTION_REJECT, notificationId, 2)
        val endIntent = actionIntent(context, ACTION_END, notificationId, 3)

        // Connect-time aware (v1.2.0): a ROM that keeps reporting
        // STATE_DIALING after the far end answered must not leave the
        // notification stuck on "جارٍ الاتصال…" either.
        val stateLine = if (ringing) {
            "مكالمة واردة"
        } else {
            CallStatusLabel.label(call.state, (details?.connectTimeMillis ?: 0L) > 0L)
        }
        val fsiDeniedHint = if (ringing && !canUseFullScreenIntent(context)) {
            " • إذن ملء الشاشة مغلق"
        } else ""
        val recSuffix = if (CallRecorder.isRecording &&
            (call.state == Call.STATE_ACTIVE || (details?.connectTimeMillis ?: 0L) > 0L)
        ) {
            when {
                CallRecorder.silenceWarning -> " • تنبيه: التسجيل صامت"
                CallRecorder.downlinkSilentWarning -> " • تنبيه: صوت الطرف الآخر صامت"
                CallRecorder.isMicOnlyFallback -> " • تسجيل (ميكروفون فقط)"
                else -> " • جاري التسجيل"
            }
        } else ""
        val text = (if (simLabel != null) "$stateLine • $simLabel" else stateLine) +
            recSuffix + fsiDeniedHint

        val publicVersion = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle(stateLine)
            .setContentText("التفاصيل مخفية")
            .setContentIntent(openIntent)
            .build()

        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle(displayName)
            .setContentText(text)
            .setContentIntent(openIntent)
            .setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setOngoing(true)
            .setColorized(true)
            .setColor(context.getColor(R.color.call_green))
            .setOnlyAlertOnce(!ringing)
            .setGroup("active_calls")

        if (ringing) {
            if (canUseFullScreenIntent(context)) {
                builder.setFullScreenIntent(openIntent, true)
            } else {
                CallSession.logDiagnostic("fullScreenIntent denied on id=$notificationId")
            }
            if (Build.VERSION.SDK_INT < 31) {
                builder.addAction(Notification.Action.Builder(null, "رفض", rejectIntent).build())
                builder.addAction(Notification.Action.Builder(null, "رد", answerIntent).build())
            }
        } else if (Build.VERSION.SDK_INT < 31) {
            builder.addAction(Notification.Action.Builder(null, "إنهاء", endIntent).build())
        }

        val connectTime = details?.connectTimeMillis ?: 0L
        if (!ringing && connectTime > 0L) {
            builder.setWhen(connectTime)
            builder.setShowWhen(true)
            builder.setUsesChronometer(true)
        }

        if (Build.VERSION.SDK_INT >= 31) {
            applyCallStyle(builder, displayName, ringing, answerIntent, rejectIntent, endIntent)
        }
        return builder.build()
    }

    private fun applyCallStyle(
        builder: Notification.Builder,
        displayName: String,
        ringing: Boolean,
        answerIntent: PendingIntent,
        rejectIntent: PendingIntent,
        endIntent: PendingIntent
    ) {
        try {
            val person = Person.Builder().setName(displayName).setImportant(true).build()
            val style = if (ringing) {
                Notification.CallStyle.forIncomingCall(person, rejectIntent, answerIntent)
            } else {
                Notification.CallStyle.forOngoingCall(person, endIntent)
            }
            builder.setStyle(style)
        } catch (_: RuntimeException) {
        }
    }

    /** Full-screen-intent access: unrestricted before API 34, appop after. */
    fun canUseFullScreenIntent(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return try {
            manager.canUseFullScreenIntent()
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun actionIntent(
        context: Context,
        action: String,
        callId: Int,
        slot: Int
    ): PendingIntent {
        val intent = Intent(context, CallActionReceiver::class.java)
            .setAction(action)
            .putExtra(EXTRA_CALL_ID, callId)
        return PendingIntent.getBroadcast(
            context,
            callId * 10 + slot,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
