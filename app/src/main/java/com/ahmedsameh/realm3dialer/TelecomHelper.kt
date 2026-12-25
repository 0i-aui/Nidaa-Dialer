package com.ahmedsameh.realm3dialer

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.app.role.RoleManager
import android.telecom.TelecomManager

object TelecomHelper {

    fun phoneAccountHandle(context: Context): PhoneAccountHandle {
        val component = ComponentName(
            context.applicationContext,
            DialerConnectionService::class.java
        )
        return PhoneAccountHandle(component, context.packageName)
    }

    fun isDefaultDialer(context: Context): Boolean {
        val roleManager = context.getSystemService(RoleManager::class.java)
        if (roleManager != null) {
            return roleManager.isRoleHeld(RoleManager.ROLE_DIALER)
        }
        val telecomManager = context.getSystemService(TelecomManager::class.java)
        return telecomManager?.defaultDialerPackage == context.packageName
    }

    /** Registers this app's (experimental) phone account. Returns a status line. */
    fun registerPhoneAccount(context: Context): String {
        val telecomManager = context.getSystemService(TelecomManager::class.java)
            ?: return "TelecomManager غير متاح على هذا الجهاز."
        return try {
            val account = PhoneAccount.builder(
                phoneAccountHandle(context),
                context.getString(R.string.app_name)
            )
                .setCapabilities(PhoneAccount.CAPABILITY_CALL_PROVIDER)
                .setShortDescription(context.getString(R.string.phone_account_description))
                .build()
            telecomManager.registerPhoneAccount(account)
            "تم تسجيل حساب الهاتف التجريبي لهذا التطبيق."
        } catch (e: Exception) {
            "تعذر تسجيل حساب الهاتف التجريبي (${e.javaClass.simpleName}). " +
                "قد يحتاج التطبيق أن يكون تطبيق الاتصال الافتراضي أولًا."
        }
    }

    /**
     * Places a call through our phone account. Only attempted when this app
     * is the default dialer; otherwise we refuse instead of silently using
     * another dialer. Returns a status line describing what happened.
     */
    fun placeCall(activity: Activity, sanitizedNumber: String): String {
        if (!isDefaultDialer(activity)) {
            return "التطبيق ليس تطبيق الاتصال الافتراضي بعد؛ لن يتم الاتصال. " +
                "اضغط زر تعيين التطبيق كافتراضي أولًا."
        }
        val uri = Uri.fromParts("tel", sanitizedNumber, null)
        val intent = Intent(Intent.ACTION_CALL, uri).apply {
            putExtra(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, phoneAccountHandle(activity))
        }
        return try {
            activity.startActivity(intent)
            "تم طلب المكالمة؛ ستظهر شاشة المكالمة من خدمة الاتصال."
        } catch (e: Exception) {
            "فشل طلب المكالمة (${e.javaClass.simpleName}${e.message?.let { ": $it" } ?: ""})."
        }
    }
}
