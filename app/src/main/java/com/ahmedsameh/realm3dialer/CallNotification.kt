package com.ahmedsameh.realm3dialer

import android.app.Notification
import android.app.NotificationChannel
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.os.Build
import android.telecom.Call

/**
 * The call notification: the piece that puts the ongoing call in the
 * status bar and on the lock screen.
 *
 * Target baseline is Realme 3 / Android 10 / API 29 (Ahmed, seq 371/374),
 * so the classic ongoing notification with actions is the real path and
 * must work there. CallStyle (API 31+) and the promoted Live Update that
 * feeds Samsung's Now Bar (API 36+) are guarded enhancements for newer
 * phones like the Galaxy A15 test device — never a requirement, and a
 * false canPostPromotedNotifications() never blocks this notification
 * (Instinct, seq 368/401).
 *
 * Privacy: the lock-screen public version never carries the caller's name
 * or number (seq 369/407), whatever the system privacy setting says.
 */
object CallNotification {

    const val ACTION_ANSWER = "com.ahmedsameh.realm3dialer.action.ANSWER"
    const val ACTION_REJECT = "com.ahmedsameh.realm3dialer.action.REJECT"
    const val ACTION_END = "com.ahmedsameh.realm3dialer.action.END"

    private const val CHANNEL_ID = "calls"
    private const val NOTIFICATION_ID = 1001

    fun update(context: Context, call: Call?) {
        val manager = context.getSystemService(NotificationManager::class.java)
            ?: return
        if (call == null || call.state == Call.STATE_DISCONNECTED) {
            manager.cancel(NOTIFICATION_ID)
            return
        }
        ensureChannel(manager)
        try {
            manager.notify(NOTIFICATION_ID, build(context, call))
        } catch (_: RuntimeException) {
            // A refused notification must never take the call down with it;
            // the in-call activity is still the primary surface.
        }
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java)
            ?.cancel(NOTIFICATION_ID)
    }

    /**
     * Creates the call channel up front, at app start (Instinct, seq 444).
     * With targetSdk 29, Android 13+ shows the notification-permission
     * prompt itself when the first activity starts after the first
     * channel is created; creating it here, during setup, keeps that
     * prompt out of an incoming call. update() still calls this as a
     * fallback. Raising targetSdk is the long-term fix.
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
            description = "إشعار المكالمة الواردة والجارية"
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun build(context: Context, call: Call): Notification {
        val ringing = call.state == Call.STATE_RINGING
        val details = call.details
        val number = details?.handle?.schemeSpecificPart
        // No identity work at all while locked (seq 436): the public
        // version hides it on the lock screen, and the full version must
        // not even resolve the contact until unlock.
        val keyguardLocked = context.getSystemService(KeyguardManager::class.java)
            ?.isKeyguardLocked == true
        val identity = if (keyguardLocked) {
            CallerIdentity(null, null)
        } else {
            ContactLookup.lookup(context, number)
        }
        val displayName = if (keyguardLocked) {
            "متصل"
        } else {
            identity.displayName
                ?: details?.callerDisplayName?.takeIf { it.isNotBlank() }
                ?: number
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

        val stateLine = when {
            ringing -> "مكالمة واردة"
            call.state == Call.STATE_DIALING ||
                call.state == Call.STATE_CONNECTING -> "جارٍ الاتصال…"
            call.state == Call.STATE_HOLDING -> "المكالمة في الانتظار"
            else -> "مكالمة جارية"
        }
        val text = if (simLabel != null) "$stateLine • $simLabel" else stateLine

        // Lock-screen-safe version: no name, no number, ever.
        val publicVersion = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle(stateLine)
            .setContentText("متصل")
            .setContentIntent(openIntent)
            .build()

        // Live Update promotion (API 36+) is for ongoing calls only and
        // a colorized notification is not eligible, so decide promotion
        // before styling; ringing and older systems keep CallStyle's
        // colorized classic form (Cue verification, seq 432).
        // Promotion is for ongoing calls the user started; an answered
        // incoming call stays on the classic notification (seq 441).
        // No Live Update promotion: on Ahmed's device the promoted
        // outgoing call left no entry in the notification shade at
        // all, while the incoming classic notification showed
        // (seq 470). The classic ongoing notification in the shade
        // is the requirement, for outgoing and incoming alike.
        val promoted = false
        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_call)
            .setContentTitle(displayName)
            .setContentText(text)
            .setContentIntent(openIntent)
            .setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setOngoing(true)
            .setColorized(!promoted)
            .setColor(0xFF16A34A.toInt())
            .setOnlyAlertOnce(true)

        if (ringing) {
            // Full-screen intent is how a ringing call takes the lock
            // screen on API 29; USE_FULL_SCREEN_INTENT is declared for
            // it. From API 34 it is an appop: check canUseFullScreenIntent
            // and fall back to the plain high-importance notification
            // when revoked (seq 432).
            if (canUseFullScreenIntent(context)) {
                builder.setFullScreenIntent(openIntent, true)
            }
            // On API 31+ CallStyle supplies its own answer/decline
            // actions; adding the classic ones too duplicated them in
            // the shade (Ahmed's screenshot, seq 467). Classic actions
            // are the pre-31 path only.
            if (Build.VERSION.SDK_INT < 31) {
                builder.addAction(
                    Notification.Action.Builder(null, "رفض", rejectIntent).build()
                )
                builder.addAction(
                    Notification.Action.Builder(null, "رد", answerIntent).build()
                )
            }
        } else if (Build.VERSION.SDK_INT < 31) {
            builder.addAction(
                Notification.Action.Builder(null, "إنهاء", endIntent).build()
            )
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
        if (promoted) {
            requestPromotedOngoing(builder)
        }
        return builder.build()
    }

    /** API 31+ CallStyle; the classic actions above stay as the fallback. */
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

    /**
     * API 36+ Live Update promotion (what Samsung's Now Bar surfaces).
     * Reached by reflection so the app still compiles and runs on the
     * API 29 target. The check result is recorded for diagnostics only,
     * and a false result never blocks the classic notification.
     */
    private fun promotedAllowed(context: Context): Boolean {
        return try {
            val manager = context.getSystemService(NotificationManager::class.java)
            val allowed = manager?.javaClass
                ?.getMethod("canPostPromotedNotifications")
                ?.invoke(manager) as? Boolean
            if (allowed != null) {
                DialPrefs(context).promotedNotificationsAllowed = allowed
            }
            allowed == true
        } catch (_: Exception) {
            false
        }
    }

    private fun requestPromotedOngoing(builder: Notification.Builder) {
        try {
            builder.javaClass
                .getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
                .invoke(builder, true)
        } catch (_: Exception) {
            // Promotion is an enhancement; the call notification stands.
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
