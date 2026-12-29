package com.ahmedsameh.realm3dialer

/**
 * Pure JVM-testable policy rules for call presentation (full-screen vs
 * gaming heads-up banner) and live notification control labels.
 */
object CallDisplayPolicy {

    /**
     * Outgoing calls always open the in-call UI. Incoming calls open
     * full-screen when the device is locked or when heads-up mode is off;
     * when the screen is unlocked and heads-up mode is enabled, the call
     * stays as an actionable banner notification so games/videos keep running.
     */
    fun shouldLaunchFullScreen(
        isRinging: Boolean,
        incomingHeadsUpOnly: Boolean,
        isScreenLocked: Boolean
    ): Boolean {
        if (!isRinging) return true
        if (isScreenLocked) return true
        return !incomingHeadsUpOnly
    }

    fun speakerActionLabel(isSpeaker: Boolean): String =
        if (isSpeaker) "سماعة" else "مكبر"

    fun muteActionLabel(isMuted: Boolean): String =
        if (isMuted) "إلغاء الكتم" else "كتم"

    fun audioStatusBadges(
        isMuted: Boolean,
        isSpeaker: Boolean,
        isBluetooth: Boolean
    ): String = buildString {
        if (isMuted) append(" • مكتوم")
        if (isSpeaker) append(" • مكبر الصوت")
        else if (isBluetooth) append(" • بلوتوث")
    }

    fun buildNotificationSubtitle(
        stateLine: String,
        simLabel: String?,
        audioBadges: String,
        recSuffix: String,
        isRinging: Boolean,
        suppressedByHeadsUp: Boolean,
        fullScreenDenied: Boolean
    ): String = buildString {
        append(stateLine)
        if (!simLabel.isNullOrBlank()) {
            append(" • ")
            append(simLabel)
        }
        append(audioBadges)
        append(recSuffix)
        if (isRinging) {
            when {
                suppressedByHeadsUp -> append(" • إشعار علوي")
                fullScreenDenied -> append(" • إذن ملء الشاشة مغلق")
            }
        }
    }
}
