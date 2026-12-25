package com.ahmedsameh.realm3dialer

import android.app.Activity
import android.app.role.RoleManager
import android.net.Uri
import android.telecom.TelecomManager

/**
 * Outgoing-call path for system (SIM) accounts.
 *
 * Per Instinct's PR #1 review (Pachat seq 267) and Cue's feasibility study
 * (seq 273): this app must NOT register itself as a call provider. There is
 * deliberately no app-specific PhoneAccountHandle, no CAPABILITY_CALL_PROVIDER
 * account and no DialerConnectionService in the SIM path. Outgoing calls go
 * through TelecomManager.placeCall() with the user's/system-managed account
 * (no forced app account), and incoming/ongoing calls surface through
 * DialerInCallService + InCallActivity.
 */
object TelecomHelper {

    fun isDefaultDialer(context: android.content.Context): Boolean {
        val roleManager = context.getSystemService(RoleManager::class.java)
        if (roleManager != null) {
            return roleManager.isRoleHeld(RoleManager.ROLE_DIALER)
        }
        val telecomManager = context.getSystemService(TelecomManager::class.java)
        return telecomManager?.defaultDialerPackage == context.packageName
    }

    /**
     * Places a call via TelecomManager.placeCall() (the default-dialer path,
     * including emergency-call routing by the system). Only attempted when
     * this app is the default dialer; otherwise we refuse instead of silently
     * using another dialer. No EXTRA_PHONE_ACCOUNT_HANDLE is forced: Telecom
     * uses the user's/system-managed outgoing account selection.
     * Returns a status line describing what happened.
     */
    fun placeCall(activity: Activity, sanitizedNumber: String): String {
        if (!isDefaultDialer(activity)) {
            return "التطبيق ليس تطبيق الاتصال الافتراضي بعد؛ لن يتم الاتصال. " +
                "اضغط زر تعيين التطبيق كافتراضي أولًا."
        }
        val telecomManager = activity.getSystemService(TelecomManager::class.java)
            ?: return "TelecomManager غير متاح على هذا الجهاز."
        val uri = Uri.fromParts("tel", sanitizedNumber, null)
        return try {
            telecomManager.placeCall(uri, null)
            "تم طلب المكالمة عبر TelecomManager.placeCall بحساب المستخدم/النظام؛ " +
                "ستظهر شاشة المكالمة من خدمة الاتصال."
        } catch (e: Exception) {
            "فشل طلب المكالمة (${e.javaClass.simpleName}${e.message?.let { ": $it" } ?: ""})."
        }
    }
}
