package com.ahmedsameh.realm3dialer

/** Where a contact lives: Google account, this device only, a SIM, or other. */
enum class ContactSource { GOOGLE, LOCAL, SIM, OTHER, UNKNOWN }

/**
 * Pure classification of a raw contact's account into a [ContactSource],
 * kept free of Android APIs for unit tests.
 *
 * Inputs come from `ContactsContract.RawContacts` columns ACCOUNT_TYPE,
 * ACCOUNT_TYPE_AND_DATA_SET and ACCOUNT_NAME. Device-only contacts have a
 * null/blank account type on stock Android; Google sync uses a type or
 * data set containing "google"; SIM contacts use a type/data set containing
 * "sim" (or an account simply named SIM on some ROMs).
 */
object ContactSources {

    fun classify(accountType: String?, accountDataSet: String?, accountName: String?): ContactSource {
        val type = accountType?.lowercase().orEmpty()
        val dataSet = accountDataSet?.lowercase().orEmpty()
        val name = accountName?.lowercase()?.trim().orEmpty()
        return when {
            "google" in type || "google" in dataSet -> ContactSource.GOOGLE
            "sim" in type || "sim" in dataSet || name == "sim" || name.startsWith("sim ") ||
                name.startsWith("sim_card") -> ContactSource.SIM
            type.isBlank() && dataSet.isBlank() -> ContactSource.LOCAL
            "local" in type || "device" in type || "local" in dataSet || "device" in dataSet ->
                ContactSource.LOCAL
            type.isNotBlank() || dataSet.isNotBlank() -> ContactSource.OTHER
            else -> ContactSource.UNKNOWN
        }
    }

    /** Short Arabic label shown in the contacts list and contact details. */
    fun label(source: ContactSource): String = when (source) {
        ContactSource.GOOGLE -> "حساب Google"
        ContactSource.LOCAL -> "الجهاز (محلي)"
        ContactSource.SIM -> "الشريحة SIM"
        ContactSource.OTHER -> "حساب آخر"
        ContactSource.UNKNOWN -> "مصدر غير معروف"
    }
}
