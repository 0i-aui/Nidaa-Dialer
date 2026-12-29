package com.ahmedsameh.realm3dialer

import android.app.KeyguardManager
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.speech.tts.TextToSpeech
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Optional on-device notification reader using Android [NotificationListenerService]
 * and local [TextToSpeech] (Egyptian Arabic with Arabic fallback).
 *
 * Strictly opt-in (OFF by default), zero network permissions, skips ongoing
 * notifications / group summaries / our own call notifications, respects
 * silent/vibrate mode, and hides private message content on the lock screen
 * unless a headset is connected.
 */
class NotificationReaderService : NotificationListenerService() {

    private val recentSpoken = ConcurrentHashMap<String, Long>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingPhrase: String? = null

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val prefs = DialPrefs(this)
        if (!prefs.readNotificationsEnabled) return
        if (CallSession.hasActiveCalls) return

        val pkg = sbn.packageName ?: return
        if (pkg == packageName || pkg == "com.android.systemui" || pkg == "android") return

        val n = sbn.notification ?: return
        if ((n.flags and Notification.FLAG_ONGOING_EVENT) != 0) return
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val headset = CallerAnnouncer.hasPrivateHeadset(this)
        val ringerMode = getSystemService(AudioManager::class.java)?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
        if (!shouldSpeakForAudio(prefs.readNotificationsRespectSilent, ringerMode, headset)) return

        val dedupKey = sbn.key ?: pkg
        val now = System.currentTimeMillis()
        val last = recentSpoken[dedupKey] ?: 0L
        if (now - last < DEDUP_WINDOW_MS) return
        recentSpoken[dedupKey] = now
        if (recentSpoken.size > 64) {
            val cutoff = now - DEDUP_WINDOW_MS * 3
            recentSpoken.entries.removeAll { it.value < cutoff }
        }

        val appName = runCatching {
            val pm = packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault("")

        val extras = n.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val conversationTitle = extras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim().orEmpty()
        val isGroupConversation = extras?.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false) == true
        val parsedMessages = extractMessagingStyleLines(extras)
        val keyguardLocked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        val hideBody = prefs.readNotificationsHideOnLockScreen && keyguardLocked && !headset

        val phrase = formatFullAnnouncement(
            appName = appName,
            conversationTitle = conversationTitle,
            isGroupConversation = isGroupConversation,
            messages = parsedMessages,
            title = title,
            bigText = bigText,
            text = text,
            hideContent = hideBody
        ) ?: return

        mainHandler.post { speak(phrase) }
    }

    override fun onDestroy() {
        pendingPhrase = null
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        ttsReady = false
        super.onDestroy()
    }

    private fun speak(phrase: String) {
        val current = tts
        if (current != null && ttsReady) {
            runCatching {
                current.speak(phrase, TextToSpeech.QUEUE_ADD, null, "notif_read_${System.nanoTime()}")
            }
            return
        }
        pendingPhrase = phrase
        if (current != null) return
        tts = TextToSpeech(applicationContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                configureArabicLocale(tts)
                pendingPhrase?.let { p ->
                    pendingPhrase = null
                    runCatching {
                        tts?.speak(p, TextToSpeech.QUEUE_ADD, null, "notif_read_${System.nanoTime()}")
                    }
                }
            } else {
                pendingPhrase = null
            }
        }
    }

    companion object {
        private const val DEDUP_WINDOW_MS = 4_000L
        private const val MAX_TEXT_CHARS = 1_200
        private const val MAX_GROUP_MESSAGES = 6

        private var testTts: TextToSpeech? = null
        private var testReady = false

        data class ChatLine(val sender: String, val text: String)

        private fun extractMessagingStyleLines(extras: android.os.Bundle?): List<ChatLine> {
            if (extras == null) return emptyList()
            @Suppress("DEPRECATION")
            val rawArray = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return emptyList()
            val lines = mutableListOf<ChatLine>()
            for (item in rawArray) {
                val bundle = item as? android.os.Bundle ?: continue
                val msgText = bundle.getCharSequence("text")?.toString()?.trim().orEmpty()
                if (msgText.isEmpty()) continue
                val sender = bundle.getCharSequence("sender")?.toString()?.trim().orEmpty()
                    .ifEmpty {
                        bundle.getParcelable<android.app.Person>("sender_person")
                            ?.name?.toString()?.trim().orEmpty()
                    }
                lines.add(ChatLine(sender = sender, text = msgText))
            }
            return lines.takeLast(MAX_GROUP_MESSAGES)
        }

        fun shouldSpeakForAudio(
            respectSilent: Boolean,
            ringerMode: Int,
            headsetConnected: Boolean
        ): Boolean {
            if (!respectSilent) return true
            if (headsetConnected) return true
            return ringerMode == AudioManager.RINGER_MODE_NORMAL
        }

        /**
         * Builds a natural Egyptian Arabic announcement supporting full big-text
         * notifications as well as MessagingStyle group conversations.
         */
        fun formatFullAnnouncement(
            appName: String,
            conversationTitle: String = "",
            isGroupConversation: Boolean = false,
            messages: List<ChatLine> = emptyList(),
            title: String,
            bigText: String = "",
            text: String,
            hideContent: Boolean
        ): String? {
            val cleanApp = appName.trim()
            if (hideContent) {
                return if (cleanApp.isNotEmpty()) "وصلك إشعار جديد من $cleanApp"
                else "وصلك إشعار جديد"
            }

            if (messages.isNotEmpty()) {
                val cleanConv = conversationTitle.trim()
                val isGroup = isGroupConversation || cleanConv.isNotEmpty()
                val spokenLines = messages.mapNotNull { line ->
                    val t = line.text.trim()
                    if (t.isEmpty()) return@mapNotNull null
                    val s = line.sender.trim()
                    when {
                        isGroup && s.isNotEmpty() -> "$s قال: $t"
                        else -> t
                    }
                }
                if (spokenLines.isNotEmpty()) {
                    val body = spokenLines.joinToString(". ").take(MAX_TEXT_CHARS)
                    return when {
                        isGroup && cleanConv.isNotEmpty() && cleanApp.isNotEmpty() ->
                            "رسائل من مجموعة $cleanConv على $cleanApp. $body"
                        isGroup && cleanConv.isNotEmpty() ->
                            "رسائل من مجموعة $cleanConv. $body"
                        cleanApp.isNotEmpty() && title.isNotBlank() ->
                            "رسالة من ${title.trim()} على $cleanApp. $body"
                        title.isNotBlank() ->
                            "رسالة من ${title.trim()}. $body"
                        cleanApp.isNotEmpty() ->
                            "إشعار من $cleanApp. $body"
                        else -> body
                    }
                }
            }

            val fullBody = bigText.trim().ifEmpty { text.trim() }
            return formatAnnouncement(
                appName = cleanApp,
                title = title,
                text = fullBody,
                hideContent = false
            )
        }

        /** Builds a concise, natural Egyptian Arabic phrase for reading an incoming notification. */
        fun formatAnnouncement(
            appName: String,
            title: String,
            text: String,
            hideContent: Boolean
        ): String? {
            val cleanApp = appName.trim()
            if (hideContent) {
                return if (cleanApp.isNotEmpty()) "وصلك إشعار جديد من $cleanApp"
                else "وصلك إشعار جديد"
            }
            val cleanTitle = title.trim()
            val cleanText = text.trim().take(MAX_TEXT_CHARS)
            val body = when {
                cleanTitle.isNotEmpty() && cleanText.isNotEmpty() && cleanTitle != cleanText ->
                    "$cleanTitle: $cleanText"
                cleanText.isNotEmpty() -> cleanText
                cleanTitle.isNotEmpty() -> cleanTitle
                else -> ""
            }
            return when {
                cleanApp.isNotEmpty() && body.isNotEmpty() -> "إشعار من $cleanApp. $body"
                body.isNotEmpty() -> "إشعار جديد. $body"
                cleanApp.isNotEmpty() -> "وصلك إشعار من $cleanApp"
                else -> null
            }
        }

        fun isListenerEnabled(context: Context): Boolean {
            val flat = runCatching {
                Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            }.getOrNull().orEmpty()
            if (flat.isBlank()) return false
            val target = ComponentName(context, NotificationReaderService::class.java).flattenToString()
            val shortTarget = ComponentName(context, NotificationReaderService::class.java).flattenToShortString()
            return flat.split(':').any { entry ->
                entry.equals(target, ignoreCase = true) || entry.equals(shortTarget, ignoreCase = true)
            }
        }

        fun openListenerSettings(context: Context): Boolean = runCatching {
            context.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
            true
        }.getOrDefault(false)

        fun speakTestPhrase(context: Context) {
            val appCtx = context.applicationContext
            val phrase = "تجربة نطق الإشعارات. إشعار جديد من تطبيق نداء."
            val current = testTts
            if (current != null && testReady) {
                runCatching { current.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, "notif_test") }
                return
            }
            testTts = TextToSpeech(appCtx) { status ->
                testReady = status == TextToSpeech.SUCCESS
                if (testReady) {
                    configureArabicLocale(testTts)
                    runCatching { testTts?.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, "notif_test") }
                }
            }
        }

        private fun configureArabicLocale(engine: TextToSpeech?) {
            engine ?: return
            val eg = Locale("ar", "EG")
            val resEg = engine.setLanguage(eg)
            if (resEg == TextToSpeech.LANG_MISSING_DATA || resEg == TextToSpeech.LANG_NOT_SUPPORTED) {
                val ar = Locale("ar")
                val resAr = engine.setLanguage(ar)
                if (resAr == TextToSpeech.LANG_MISSING_DATA || resAr == TextToSpeech.LANG_NOT_SUPPORTED) {
                    engine.language = Locale.getDefault()
                }
            }
        }
    }
}
