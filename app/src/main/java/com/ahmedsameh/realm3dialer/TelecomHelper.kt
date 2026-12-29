package com.ahmedsameh.realm3dialer

import android.app.Activity
import android.app.role.RoleManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.TelephonyManager

/** One call-capable account (a SIM, on this phone) the user can pick. */
data class SimAccount(
    val handle: PhoneAccountHandle,
    val label: String
) {
    /** Stable local key for saving the choice; holds no phone number. */
    val key: String
        get() = handle.componentName.flattenToString() + "|" + handle.id
}

/**
 * Outgoing-call path for system (SIM) accounts.
 *
 * Per Instinct's PR #1 review (Pachat seq 267) and Cue's feasibility study
 * (seq 273): this app must NOT register itself as a call provider. There is
 * deliberately no app-specific PhoneAccountHandle, no CAPABILITY_CALL_PROVIDER
 * account and no DialerConnectionService in the SIM path. Outgoing calls go
 * through TelecomManager.placeCall() on a system account: the SIM the user
 * picked and saved on the dialpad (seq 356-361), or the system's own
 * outgoing-account selection when none is picked. Incoming/ongoing calls
 * surface through DialerInCallService + InCallActivity.
 */
object TelecomHelper {

    fun isDefaultDialer(context: Context): Boolean {
        val roleManager = context.getSystemService(RoleManager::class.java)
        if (roleManager != null) {
            return roleManager.isRoleHeld(RoleManager.ROLE_DIALER)
        }
        val telecomManager = context.getSystemService(TelecomManager::class.java)
        return telecomManager?.defaultDialerPackage == context.packageName
    }

    /**
     * Call-capable accounts with their system labels (SIM names), in system
     * order. Empty when Telecom is unavailable or the read is not permitted
     * yet; callers then let the system choose the outgoing account.
     */
    fun simAccounts(context: Context): List<SimAccount> {
        val telecomManager = context.getSystemService(TelecomManager::class.java)
            ?: return emptyList()
        val handles = try {
            telecomManager.callCapablePhoneAccounts ?: emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }
        return handles.map { handle ->
            val label = try {
                telecomManager.getPhoneAccount(handle)?.label?.toString()
            } catch (_: SecurityException) {
                null
            }
            SimAccount(handle, label?.takeIf { it.isNotBlank() } ?: handle.id)
        }
    }

    /** Label of the account a live call is on, or null when unknown. */
    fun accountLabel(context: Context, handle: PhoneAccountHandle?): String? {
        if (handle == null) return null
        val telecomManager = context.getSystemService(TelecomManager::class.java)
            ?: return null
        return try {
            telecomManager.getPhoneAccount(handle)?.label?.toString()
                ?.takeIf { it.isNotBlank() } ?: handle.id
        } catch (_: SecurityException) {
            handle.id
        }
    }

    /**
     * Places a call via TelecomManager.placeCall() (the default-dialer path,
     * including emergency-call routing by the system). Only attempted when
     * this app is the default dialer; otherwise we refuse instead of silently
     * using another dialer. [sim] is the user's saved SIM choice and is
     * passed as EXTRA_PHONE_ACCOUNT_HANDLE — except for emergency numbers,
     * where the system must route freely. Returns a status line.
     */
    fun placeCall(activity: Activity, sanitizedNumber: String, sim: SimAccount?): String {
        if (!isDefaultDialer(activity)) {
            return "التطبيق ليس تطبيق الاتصال الافتراضي بعد؛ لن يتم الاتصال. " +
                "عيّنه كافتراضي أولًا من البطاقة بالأعلى."
        }
        val telecomManager = activity.getSystemService(TelecomManager::class.java)
            ?: return "TelecomManager غير متاح على هذا الجهاز."
        val uri = Uri.fromParts("tel", sanitizedNumber, null)
        val extras = Bundle()
        // TelephonyManager.isEmergencyNumber is the API 29 surface
        // (Instinct, seq 442): an emergency call must never carry the
        // saved account handle; the system routes it freely. Fail-safe
        // (seq 445): when the check cannot run at all — no telephony
        // service, or it throws — the verdict stays null and the handle
        // is withheld too, never read as "ordinary number".
        val telephonyManager =
            activity.getSystemService(TelephonyManager::class.java)
        val isEmergency: Boolean? = try {
            telephonyManager?.isEmergencyNumber(sanitizedNumber)
        } catch (_: Exception) {
            null
        }
        val savedSim = sim?.takeIf {
            EmergencyRouting.shouldAttachSavedHandle(isEmergency)
        }
        if (savedSim != null) {
            extras.putParcelable(
                TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, savedSim.handle
            )
        }
        return try {
            telecomManager.placeCall(uri, extras)
            if (savedSim != null) {
                "جارٍ الاتصال عبر ${savedSim.label}…"
            } else {
                "جارٍ الاتصال…"
            }
        } catch (_: SecurityException) {
            "لا توجد صلاحية لإجراء المكالمة؛ تحقّق من صلاحية الهاتف."
        } catch (e: Exception) {
            "فشل طلب المكالمة (${e.javaClass.simpleName})."
        }
    }
}
