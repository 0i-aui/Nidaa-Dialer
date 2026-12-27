package com.ahmedsameh.realm3dialer

import android.app.KeyguardManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Offline Egyptian Arabic caller name announcer powered by Android's built-in
 * TextToSpeech engine. Zero internet, zero extra permissions.
 *
 * Uses natural Egyptian phrasing (e.g. "مكالمة جاية من {الاسم}"), prefers
 * Locale("ar", "EG") with fallback to generic Locale("ar"), respects ringer
 * mode and lock-screen privacy, and stops immediately once answered/ended.
 */
object CallerAnnouncer {

    enum class Status { READY_EG, READY_AR, MISSING_ARABIC_DATA, ERROR }

    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }
    private var tts: TextToSpeech? = null
    private var initialized = false
    private var activeRepeatRunnable: Runnable? = null
    private var currentLocale: Locale? = null
    private var utteranceCounter = 0

    @Volatile
    var lastStatus: Status = Status.MISSING_ARABIC_DATA
        private set

    fun statusLabel(status: Status): String = when (status) {
        Status.READY_EG -> "جاهز بالعربي المصري (ar-EG) ✓"
        Status.READY_AR -> "جاهز باللغة العربية (ar) ✓"
        Status.MISSING_ARABIC_DATA -> "صوت العربي غير مثبّت في محرك النطق — اضغط تحميل"
        Status.ERROR -> "محرك النطق (TTS) غير متاح على الجهاز"
    }

    /** Formats the spoken Egyptian Arabic announcement message. */
    fun buildAnnouncement(
        displayName: String?,
        number: String?,
        readUnknownDigits: Boolean,
        hideOnLockScreen: Boolean,
        isLocked: Boolean
    ): String {
        if (isLocked && hideOnLockScreen) {
            return "في مكالمة جاية"
        }
        val cleanName = displayName?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanName != null) {
            return "مكالمة جاية من $cleanName"
        }
        if (readUnknownDigits && !number.isNullOrBlank()) {
            val digits = number.filter { it.isDigit() }.take(15)
            if (digits.isNotEmpty()) {
                val spokenDigits = digits.map(::arabicDigitWord).joinToString("، ")
                return "رقم مش مسجل بيتصل بيك: $spokenDigits"
            }
        }
        return "رقم مش مسجل بيتصل بيك"
    }

    private fun arabicDigitWord(ch: Char): String = when (ch) {
        '0', '٠' -> "صفر"
        '1', '١' -> "واحد"
        '2', '٢' -> "اتنين"
        '3', '٣' -> "تلاتة"
        '4', '٤' -> "أربعة"
        '5', '٥' -> "خمسة"
        '6', '٦' -> "ستة"
        '7', '٧' -> "سبعة"
        '8', '٨' -> "تمانية"
        '9', '٩' -> "تسعة"
        else -> ""
    }

    /** Initializes TTS asynchronously and runs [onReady] with detected Arabic support status. */
    fun checkAvailability(context: Context, onReady: (Status) -> Unit) {
        ensureEngine(context.applicationContext) { status ->
            mainHandler.post { onReady(status) }
        }
    }

    /** Announces an incoming call according to user preferences. */
    fun announceIncoming(
        context: Context,
        number: String?,
        displayNameHint: String?
    ) {
        val appCtx = context.applicationContext
        val prefs = DialPrefs(appCtx)
        if (!prefs.announceCallerEnabled) return

        val am = appCtx.getSystemService(AudioManager::class.java)
        if (prefs.announceRespectSilent && am != null && am.ringerMode != AudioManager.RINGER_MODE_NORMAL) {
            return
        }

        val locked = appCtx.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        val resolvedName = if (locked && prefs.announceHideOnLockScreen) {
            null
        } else {
            displayNameHint?.takeIf { it.isNotBlank() }
                ?: runCatching { ContactLookup.lookup(appCtx, number).displayName }.getOrNull()
        }

        val phrase = buildAnnouncement(
            displayName = resolvedName,
            number = number,
            readUnknownDigits = prefs.announceCallerUnknown,
            hideOnLockScreen = prefs.announceHideOnLockScreen,
            isLocked = locked
        )
        val repeats = prefs.announceRepeatCount.coerceIn(1, 3)

        ensureEngine(appCtx) { status ->
            if (status == Status.ERROR) return@ensureEngine
            mainHandler.post {
                speakPhrase(
                    phrase = phrase,
                    repeats = repeats,
                    isTest = false
                )
            }
        }
    }

    /** Plays a short Egyptian Arabic preview sentence on the media stream. */
    fun testEgyptianVoice(context: Context, onResult: (Status) -> Unit) {
        val appCtx = context.applicationContext
        ensureEngine(appCtx) { status ->
            mainHandler.post {
                if (status == Status.READY_EG || status == Status.READY_AR) {
                    speakPhrase(
                        phrase = "أهلًا بيك في نداء! مكالمة جاية من أحمد محمد.",
                        repeats = 1,
                        isTest = true
                    )
                }
                onResult(status)
            }
        }
    }

    /** Immediately halts any ongoing or queued announcement. */
    fun stop() {
        mainHandler.post {
            activeRepeatRunnable?.let { mainHandler.removeCallbacks(it) }
            activeRepeatRunnable = null
            runCatching { tts?.stop() }
        }
    }

    private fun ensureEngine(appCtx: Context, callback: (Status) -> Unit) {
        val existing = tts
        if (existing != null && initialized) {
            callback(lastStatus)
            return
        }
        try {
            var newEngine: TextToSpeech? = null
            newEngine = TextToSpeech(appCtx) { code ->
                val engine = newEngine
                if (code != TextToSpeech.SUCCESS || engine == null) {
                    lastStatus = Status.ERROR
                    initialized = false
                    callback(Status.ERROR)
                    return@TextToSpeech
                }
                val egLocale = Locale("ar", "EG")
                val arLocale = Locale("ar")
                val egAvail = engine.isLanguageAvailable(egLocale)
                val arAvail = engine.isLanguageAvailable(arLocale)
                val status = when {
                    egAvail >= TextToSpeech.LANG_AVAILABLE -> {
                        engine.language = egLocale
                        currentLocale = egLocale
                        Status.READY_EG
                    }
                    arAvail >= TextToSpeech.LANG_AVAILABLE -> {
                        engine.language = arLocale
                        currentLocale = arLocale
                        Status.READY_AR
                    }
                    else -> {
                        currentLocale = egLocale
                        Status.MISSING_ARABIC_DATA
                    }
                }
                engine.setSpeechRate(0.95f)
                engine.setPitch(1.0f)
                lastStatus = status
                initialized = true
                tts = engine
                callback(status)
            }
        } catch (_: Exception) {
            lastStatus = Status.ERROR
            callback(Status.ERROR)
        }
    }

    private fun speakPhrase(phrase: String, repeats: Int, isTest: Boolean) {
        val engine = tts ?: return
        activeRepeatRunnable?.let { mainHandler.removeCallbacks(it) }
        activeRepeatRunnable = null

        val attrs = AudioAttributes.Builder()
            .setUsage(
                if (isTest) AudioAttributes.USAGE_MEDIA
                else AudioAttributes.USAGE_NOTIFICATION_RINGTONE
            )
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        runCatching { engine.setAudioAttributes(attrs) }
        currentLocale?.let { runCatching { engine.language = it } }

        var remaining = repeats
        fun speakOnce() {
            if (remaining <= 0) return
            remaining--
            val uid = "nidaa_tts_${++utteranceCounter}"
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onError(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) {
                    if (utteranceId == uid && remaining > 0) {
                        val next = Runnable {
                            if (CallSession.currentCall?.state == android.telecom.Call.STATE_RINGING) {
                                speakOnce()
                            }
                        }
                        activeRepeatRunnable = next
                        mainHandler.postDelayed(next, 1400L)
                    }
                }
            })
            val queueMode = if (isTest) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_FLUSH
            runCatching { engine.speak(phrase, queueMode, null, uid) }
        }
        speakOnce()
    }
}
