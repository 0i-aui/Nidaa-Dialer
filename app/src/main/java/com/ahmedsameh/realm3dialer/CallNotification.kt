package com.ahmedsameh.realm3dialer

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.SystemClock
import android.telecom.Call
import android.telecom.CallAudioState

/**
 * The call notification: keeps incoming, outgoing dialing, active, and held
 * calls alive and fully controllable in the notification shade and on the
 * lock screen even after the user leaves the app.
 *
 * - API 29 / 30 (Realme 3 / Android 10 baseline): classic ongoing notification
 *   with up to 3 icon+label actions:
 *     - Ringing: Answer, Reject, Silence
 *     - Dialing / Active / Holding: Mute/Unmute, Speaker/Earpiece, Cancel/End
 * - API 31+: native CallStyle (which supplies Answer/Decline or Hang Up) plus
 *   up to 2 custom actions (Silence for ringing; Mute/Unmute & Speaker/Earpiece
 *   for outgoing/active/held calls), matching Android's CallStyle template cap.
 *
 * Privacy: the lock-screen public version and locked-state full version never
 * carry the caller's name, number, or SIM label.
 */
object CallNotification {

    const val ACTION_ANSWER = "com.ahmedsameh.realm3dialer.action.ANSWER"
    const val ACTION_REJECT = "com.ahmedsameh.realm3dialer.action.REJECT"
    const val ACTION_END = "com.ahmedsameh.realm3dialer.action.END"
    const val ACTION_TOGGLE_MUTE = "com.ahmedsameh.realm3dialer.action.TOGGLE_MUTE"
    const val ACTION_TOGGLE_SPEAKER = "com.ahmedsameh.realm3dialer.action.TOGGLE_SPEAKER"
    const val ACTION_SILENCE = "com.ahmedsameh.realm3dialer.action.SILENCE"

    internal const val NOTIFICATION_ID = 1001
    private const val CHANNEL_ID = "calls"

    fun update(
        context: Context,
        call: Call?,
        audioState: CallAudioState? = CallSession.audioState,
        contactName: String? = null,
        ringerSilenced: Boolean = CallSession.isRingerSilenced,
        foregroundHost: DialerInCallService? = null
    ) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager == null) {
            CallSession.logDiagnostic("notification skipped: no NotificationManager")
            return
        }
        if (call == null || call.state == Call.STATE_DISCONNECTED) {
            foregroundHost?.demoteForeground()
            manager.cancel(NOTIFICATION_ID)
            CallSession.logDiagnostic("notification cancelled id=$NOTIFICATION_ID")
            return
        }
        ensureChannel(manager)
        val notification = build(context, call, audioState, contactName, ringerSilenced)
        val promoted = foregroundHost?.promoteForeground(notification) == true
        if (!promoted) {
            try {
                manager.notify(NOTIFICATION_ID, notification)
            } catch (e: RuntimeException) {
                CallSession.logDiagnostic(
                    "notification post failed: " + e.javaClass.simpleName
                )
                return
            }
        }
        CallSession.logDiagnostic(
            "notification posted id=$NOTIFICATION_ID fg=$promoted direction=" +
                call.details?.callDirection + " state=" + call.state
        )
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java)
            ?.cancel(NOTIFICATION_ID)
        CallSession.logDiagnostic("notification cancelled id=$NOTIFICATION_ID")
    }

    /**
     * Creates the call channel up front, at app start. With targetSdk 29,
     * Android 13+ shows the notification-permission prompt when the first
     * activity starts after the first channel is created; creating it here
     * keeps that prompt out of an incoming call.
     */
    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
            ?: return
        ensureChannel(manager)
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "المكالمات",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "إشعار والتحكم بالمكالمة الواردة والصادرة والجارية"
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun build(
        context: Context,
        call: Call,
        audioState: CallAudioState?,
        contactName: String?,
        ringerSilenced: Boolean
    ): Notification {
        val state = call.state
        val ringing = state == Call.STATE_RINGING
        val dialing = state == Call.STATE_DIALING ||
            state == Call.STATE_CONNECTING ||
            state == Call.STATE_NEW
        val holding = state == Call.STATE_HOLDING
        val isMuted = audioState?.isMuted == true
        val route = audioState?.route
        val isSpeaker = route == CallAudioState.ROUTE_SPEAKER
        val isBluetooth = route == CallAudioState.ROUTE_BLUETOOTH

        val details = call.details
        val number = details?.handle?.schemeSpecificPart
        val keyguardLocked = context.getSystemService(KeyguardManager::class.java)
            ?.isKeyguardLocked == true
        val displayName = if (keyguardLocked) {
            "نداء"
        } else {
            contactName?.takeIf { it.isNotBlank() }
                ?: details?.callerDisplayName?.takeIf { it.isNotBlank() }
                ?: number?.takeIf { it.isNotBlank() }
                ?: "رقم مخفي أو غير معروف"
        }
        val simLabel = if (keyguardLocked) {
            null
        } else {
            TelecomHelper.accountLabel(context, details?.accountHandle)
        }

        val openIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, InCallActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val answerIntent = actionIntent(context, ACTION_ANSWER, 1)
        val rejectIntent = actionIntent(context, ACTION_REJECT, 2)
        val endIntent = actionIntent(context, ACTION_END, 3)
        val muteIntent = actionIntent(context, ACTION_TOGGLE_MUTE, 4)
        val speakerIntent = actionIntent(context, ACTION_TOGGLE_SPEAKER, 5)
        val silenceIntent = actionIntent(context, ACTION_SILENCE, 6)

        val stateLine = when {
            ringing && ringerSilenced -> "مكالمة واردة • الرنين صامت"
            ringing -> "مكالمة واردة"
            dialing -> "جارٍ الاتصال…"
            holding -> "المكالمة في الانتظار"
            state == Call.STATE_DISCONNECTING -> "جارٍ الإنهاء…"
            else -> "مكالمة جارية"
        }
        val parts = mutableListOf(stateLine)
        if (!simLabel.isNullOrBlank()) parts.add(simLabel)
        if (!ringing) {
            if (isMuted) parts.add("مكتوم")
            if (isSpeaker) parts.add("مكبر الصوت")
            else if (isBluetooth) parts.add("بلوتوث")
        }
        if (CallRecorder.isRecording) {
            parts.add(if (CallRecorder.isPaused) "التسجيل متوقف مؤقتًا" else "جاري التسجيل")
        }
        val text = parts.joinToString(" • ")

        // Lock-screen-safe version: no name, no number, no SIM, ever.
        val publicStateLine = when {
            ringing -> "مكالمة واردة"
            dialing -> "جارٍ الاتصال…"
            holding -> "المكالمة في الانتظار"
            else -> "مكالمة جارية"
        }
        val publicVersion = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle(publicStateLine)
            .setContentText("نداء")
            .setContentIntent(openIntent)
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            .build()

        val notifColor = when {
            CallRecorder.isRecording -> context.getColor(R.color.call_red)
            holding -> context.getColor(R.color.warning_amber)
            dialing -> context.getColor(R.color.accent)
            else -> context.getColor(R.color.call_green)
        }

        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle(displayName)
            .setContentText(text)
            .setContentIntent(openIntent)
            .setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setOngoing(true)
            .setAutoCancel(false)
            .setColorized(true)
            .setColor(notifColor)
            .setOnlyAlertOnce(true)

        val muteLabel = if (isMuted) "إلغاء الكتم" else "كتم"
        val muteIcon = if (isMuted) R.drawable.ic_mic else R.drawable.ic_mic_off
        val speakerLabel = if (isSpeaker) "السماعة" else "مكبر"
        val speakerIcon = if (isSpeaker) R.drawable.ic_volume_up else R.drawable.ic_speaker
        val endLabel = if (dialing) "إلغاء" else "إنهاء"

        if (ringing) {
            if (canUseFullScreenIntent(context)) {
                builder.setFullScreenIntent(openIntent, true)
            }
            if (Build.VERSION.SDK_INT < 31) {
                builder.addAction(action(context, R.drawable.ic_call_end, "رفض", rejectIntent))
                builder.addAction(action(context, R.drawable.ic_phone, "رد", answerIntent))
                if (!ringerSilenced) {
                    builder.addAction(action(context, R.drawable.ic_volume_off, "إسكات", silenceIntent))
                }
            } else if (!ringerSilenced) {
                // CallStyle supplies Answer/Decline; add Silence as the single custom action.
                builder.addAction(action(context, R.drawable.ic_volume_off, "إسكات", silenceIntent))
            }
        } else {
            // Mute and Speaker work across both API 29 classic and API 31+ CallStyle (2 custom slots).
            builder.addAction(action(context, muteIcon, muteLabel, muteIntent))
            builder.addAction(action(context, speakerIcon, speakerLabel, speakerIntent))
            if (Build.VERSION.SDK_INT < 31) {
                builder.addAction(action(context, R.drawable.ic_call_end, endLabel, endIntent))
            }
        }

        // Convert Telecom connect timestamp to wall-clock epoch millis so the
        // notification chronometer counts accurately across APIs and OEM builds.
        val connectTime = details?.connectTimeMillis ?: 0L
        if (!ringing && !dialing && !holding && connectTime > 0L) {
            val nowWall = System.currentTimeMillis()
            val elapsed = CallDuration.elapsedMillis(connectTime, nowWall, SystemClock.elapsedRealtime())
            builder.setWhen(nowWall - elapsed)
            builder.setShowWhen(true)
            builder.setUsesChronometer(true)
        } else {
            builder.setUsesChronometer(false)
            builder.setShowWhen(false)
        }

        if (Build.VERSION.SDK_INT >= 31) {
            applyCallStyle(builder, displayName, ringing, answerIntent, rejectIntent, endIntent)
        }
        return builder.build()
    }

    private fun action(
        context: Context,
        iconRes: Int,
        title: String,
        pendingIntent: PendingIntent
    ): Notification.Action = Notification.Action.Builder(
        Icon.createWithResource(context, iconRes),
        title,
        pendingIntent
    ).build()

    /** API 31+ CallStyle; classic actions above handle API 29/30 and custom controls. */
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
            // Keep the classic notification if a build refuses CallStyle.
        }
    }

    /** Full-screen-intent access: unrestricted before API 34, appop after. */
    fun canUseFullScreenIntent(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true
        val manager = context.getSystemService(NotificationManager::class.java)
            ?: return false
        return try {
            manager.canUseFullScreenIntent()
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun actionIntent(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, CallActionReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
