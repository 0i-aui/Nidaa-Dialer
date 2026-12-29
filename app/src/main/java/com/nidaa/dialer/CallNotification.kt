package com.nidaa.dialer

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

    const val ACTION_ANSWER = "com.nidaa.dialer.action.ANSWER"
    const val ACTION_REJECT = "com.nidaa.dialer.action.REJECT"
    const val ACTION_END = "com.nidaa.dialer.action.END"
    const val ACTION_TOGGLE_MUTE = "com.nidaa.dialer.action.TOGGLE_MUTE"
    const val ACTION_TOGGLE_SPEAKER = "com.nidaa.dialer.action.TOGGLE_SPEAKER"
    const val EXTRA_CALL_ID = "com.nidaa.dialer.extra.CALL_ID"

    private const val CHANNEL_ID = "calls"
    private const val ALERTS_CHANNEL_ID = "recording_alerts"
    const val FOREGROUND_NOTIFICATION_ID = 2900
    private const val ALERT_NOTIFICATION_ID = 2901

    private val activeNotificationIds = mutableSetOf<Int>()

    /** Posts/updates one ongoing notification per live call and cancels stale/orphan ones. */
    @Synchronized
    fun updateAll(context: Context, entries: List<Pair<Int, Call>>) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager == null) {
            CallSession.logDiagnostic("notification skipped: no NotificationManager")
            return
        }
        val aliveEntries = entries.filter { (_, call) ->
            call.state != Call.STATE_DISCONNECTED && call.state != Call.STATE_DISCONNECTING
        }
        val aliveIds = aliveEntries.map { it.first }.toSet()

        // Cancel tracked IDs AND any orphan call notification left behind in the shade
        // across service restarts or process rebinds.
        val toCancel = mutableSetOf<Int>()
        toCancel.addAll(activeNotificationIds - aliveIds)
        runCatching {
            manager.activeNotifications.forEach { sbn ->
                val isCallNotif = sbn.id != ALERT_NOTIFICATION_ID && (
                    sbn.notification.channelId == CHANNEL_ID ||
                        sbn.notification.category == Notification.CATEGORY_CALL
                    )
                if (isCallNotif && sbn.id !in aliveIds) {
                    toCancel.add(sbn.id)
                }
            }
        }
        toCancel.forEach { id ->
            runCatching { manager.cancel(id) }
            CallSession.logDiagnostic("notification cancelled id=$id")
        }
        activeNotificationIds.clear()

        if (aliveEntries.isEmpty()) return
        ensureChannel(manager)
        aliveEntries.forEach { (id, call) ->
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

    /** Immediately cancels a single call notification ID (e.g. on End/Reject tap). */
    @Synchronized
    fun cancelForId(context: Context, notificationId: Int) {
        if (notificationId < 0 || notificationId == ALERT_NOTIFICATION_ID) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching { manager.cancel(notificationId) }
        activeNotificationIds.remove(notificationId)
        CallSession.logDiagnostic("notification force-cancelled id=$notificationId")
    }

    @Synchronized
    fun cancelAll(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val toCancel = mutableSetOf<Int>()
        toCancel.addAll(activeNotificationIds)
        toCancel.add(FOREGROUND_NOTIFICATION_ID)
        runCatching {
            manager.activeNotifications.forEach { sbn ->
                val isCallNotif = sbn.id != ALERT_NOTIFICATION_ID && (
                    sbn.notification.channelId == CHANNEL_ID ||
                        sbn.notification.category == Notification.CATEGORY_CALL
                    )
                if (isCallNotif) toCancel.add(sbn.id)
            }
        }
        toCancel.forEach { id -> runCatching { manager.cancel(id) } }
        activeNotificationIds.clear()
        CallSession.logDiagnostic("all call notifications cancelled count=${toCancel.size}")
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
        val holding = call.state == Call.STATE_HOLDING
        val dialing = call.state == Call.STATE_DIALING || call.state == Call.STATE_CONNECTING
        val details = call.details
        val number = details?.handle?.schemeSpecificPart
        val keyguardLocked = context.getSystemService(KeyguardManager::class.java)
            ?.isKeyguardLocked == true
        val headsUpOnly = DialPrefs(context).incomingHeadsUpOnly
        val useFullScreen = CallDisplayPolicy.shouldLaunchFullScreen(
            isRinging = ringing,
            incomingHeadsUpOnly = headsUpOnly,
            isScreenLocked = keyguardLocked
        )
        val suppressedByHeadsUp = ringing && !useFullScreen
        val fsiAvailable = canUseFullScreenIntent(context)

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
        val muteIntent = actionIntent(context, ACTION_TOGGLE_MUTE, notificationId, 4)
        val speakerIntent = actionIntent(context, ACTION_TOGGLE_SPEAKER, notificationId, 5)

        val audio = CallSession.audioState
        val isMuted = audio?.isMuted == true
        val isSpeaker = audio?.route == android.telecom.CallAudioState.ROUTE_SPEAKER
        val isBluetooth = audio?.route == android.telecom.CallAudioState.ROUTE_BLUETOOTH
        val audioBadges = if (!ringing) {
            CallDisplayPolicy.audioStatusBadges(isMuted, isSpeaker, isBluetooth)
        } else ""

        // Connect-time aware (v1.2.0): a ROM that keeps reporting
        // STATE_DIALING after the far end answered must not leave the
        // notification stuck on "جارٍ الاتصال…" either.
        val stateLine = if (ringing) {
            "مكالمة واردة"
        } else {
            CallStatusLabel.label(call.state, (details?.connectTimeMillis ?: 0L) > 0L)
        }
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
        val text = CallDisplayPolicy.buildNotificationSubtitle(
            stateLine = stateLine,
            simLabel = simLabel,
            audioBadges = audioBadges,
            recSuffix = recSuffix,
            isRinging = ringing,
            suppressedByHeadsUp = suppressedByHeadsUp,
            fullScreenDenied = ringing && useFullScreen && !fsiAvailable
        )

        val accentColor = context.getColor(
            when {
                holding -> R.color.warning_amber
                dialing -> R.color.accent
                else -> R.color.call_green
            }
        )

        val publicVersion = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle(stateLine)
            .setContentText("التفاصيل مخفية")
            .setContentIntent(openIntent)
            .setColor(accentColor)
            .build()

        @Suppress("DEPRECATION")
        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle(displayName)
            .setContentText(text)
            .setSubText(if (ringing) "مكالمة واردة" else "نداء")
            .setContentIntent(openIntent)
            .setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setOngoing(true)
            .setColorized(true)
            .setColor(accentColor)
            .setPriority(if (ringing) Notification.PRIORITY_MAX else Notification.PRIORITY_HIGH)
            .setOnlyAlertOnce(!ringing)
            .setGroup("active_calls")

        val speakerAction = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(context, R.drawable.ic_speaker),
            CallDisplayPolicy.speakerActionLabel(isSpeaker),
            speakerIntent
        ).build()
        val muteAction = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(
                context,
                if (isMuted) R.drawable.ic_mic else R.drawable.ic_mic_off
            ),
            CallDisplayPolicy.muteActionLabel(isMuted),
            muteIntent
        ).build()

        if (ringing) {
            if (useFullScreen) {
                if (fsiAvailable) {
                    builder.setFullScreenIntent(openIntent, true)
                } else {
                    CallSession.logDiagnostic("fullScreenIntent denied on id=$notificationId")
                }
            } else {
                CallSession.logDiagnostic("fullScreenIntent skipped (gaming heads-up) id=$notificationId")
            }
            if (Build.VERSION.SDK_INT < 31) {
                builder.addAction(
                    Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(context, R.drawable.ic_call_end),
                        "رفض",
                        rejectIntent
                    ).build()
                )
                builder.addAction(
                    Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(context, R.drawable.ic_phone),
                        "رد",
                        answerIntent
                    ).build()
                )
            }
        } else if (Build.VERSION.SDK_INT < 31) {
            builder.addAction(speakerAction)
            builder.addAction(muteAction)
            builder.addAction(
                Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(context, R.drawable.ic_call_end),
                    "إنهاء",
                    endIntent
                ).build()
            )
        }

        val connectTime = details?.connectTimeMillis ?: 0L
        if (!ringing && connectTime > 0L) {
            builder.setWhen(connectTime)
            builder.setShowWhen(true)
            builder.setUsesChronometer(true)
        }

        if (Build.VERSION.SDK_INT >= 31) {
            applyCallStyle(
                builder, displayName, ringing,
                answerIntent, rejectIntent, endIntent,
                speakerAction, muteAction
            )
        }
        return builder.build()
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
    private fun applyCallStyle(
        builder: Notification.Builder,
        displayName: String,
        ringing: Boolean,
        answerIntent: PendingIntent,
        rejectIntent: PendingIntent,
        endIntent: PendingIntent,
        speakerAction: Notification.Action,
        muteAction: Notification.Action
    ) {
        try {
            val person = Person.Builder().setName(displayName).setImportant(true).build()
            val style = if (ringing) {
                Notification.CallStyle.forIncomingCall(person, rejectIntent, answerIntent)
            } else {
                Notification.CallStyle.forOngoingCall(person, endIntent)
            }
            builder.setStyle(style)
            if (!ringing) {
                builder.addAction(speakerAction)
                builder.addAction(muteAction)
            }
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
