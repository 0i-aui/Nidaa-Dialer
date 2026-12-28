package com.ahmedsameh.realm3dialer

/**
 * Pure, JVM-testable mapping from Telecom call state to the Arabic status
 * line shown on the in-call screen and in the ongoing-call notification.
 *
 * Why this exists: on some Android 10 builds the platform keeps reporting
 * STATE_DIALING / STATE_CONNECTING even after the far end has answered and
 * `connectTimeMillis` is set. A label derived from the raw state alone then
 * stays stuck on "جارٍ الاتصال…" for the whole call. Once a connect time
 * exists the call is by definition connected, so the label must say so.
 *
 * State values mirror android.telecom.Call constants so this file stays
 * free of Android APIs for unit tests:
 * NEW=0, CONNECTING=1, RINGING=2, DIALING=3, ACTIVE=4, HOLDING=5,
 * DISCONNECTED=6, SELECT_PHONE_ACCOUNT=7, DISCONNECTING=8, PULLING_CALL=9.
 */
object CallStatusLabel {

    const val STATE_NEW = 0
    const val STATE_CONNECTING = 1
    const val STATE_RINGING = 2
    const val STATE_DIALING = 3
    const val STATE_ACTIVE = 4
    const val STATE_HOLDING = 5
    const val STATE_DISCONNECTED = 6
    const val STATE_SELECT_PHONE_ACCOUNT = 7
    const val STATE_DISCONNECTING = 8
    const val STATE_PULLING_CALL = 9

    fun label(state: Int, hasConnectTime: Boolean): String = when (state) {
        STATE_DISCONNECTED -> "انتهت"
        STATE_DISCONNECTING -> "جارٍ الإنهاء"
        STATE_HOLDING -> "في الانتظار"
        STATE_RINGING -> "مكالمة واردة…"
        STATE_ACTIVE -> "مكالمة نشطة"
        // The far end answered (connect time is set) even though this ROM
        // still reports a pre-connection state: the call is live.
        else -> if (hasConnectTime) {
            "مكالمة نشطة"
        } else when (state) {
            STATE_DIALING -> "جارٍ الاتصال…"
            STATE_CONNECTING -> "جارٍ التوصيل…"
            STATE_SELECT_PHONE_ACCOUNT -> "اختيار الشريحة"
            STATE_PULLING_CALL -> "جارٍ النقل…"
            STATE_NEW -> "بدء المكالمة…"
            else -> "حالة $state"
        }
    }

    /** True when the label must describe a live, connected call. */
    fun isConnected(state: Int, hasConnectTime: Boolean): Boolean =
        state == STATE_ACTIVE || (hasConnectTime && state != STATE_RINGING &&
            state != STATE_DISCONNECTED && state != STATE_DISCONNECTING)
}
