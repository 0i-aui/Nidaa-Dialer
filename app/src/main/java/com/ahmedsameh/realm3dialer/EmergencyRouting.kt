package com.ahmedsameh.realm3dialer

/**
 * Pure emergency-routing logic, kept free of Android APIs for unit tests.
 *
 * The saved SIM handle may only ride along when the number is positively
 * known NOT to be an emergency number (Instinct, seq 442/445). An
 * emergency number routes freely through the system, and so does a
 * number whose emergency status could not be determined at all — the
 * telephony service being unavailable or the check throwing must never
 * be read as "ordinary number" (fail-safe).
 */
object EmergencyRouting {

    /**
     * [isEmergency] is the check's verdict, or null when it could not be
     * determined. Only a definite false attaches the saved handle.
     */
    fun shouldAttachSavedHandle(isEmergency: Boolean?): Boolean =
        isEmergency == false
}
