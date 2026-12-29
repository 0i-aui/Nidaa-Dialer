package com.nidaa.dialer

/**
 * Pure SIM-selection logic, kept free of Android APIs for unit tests.
 *
 * SIM selection policy: the last SIM picked on the dialpad is
 * the saved default and can be switched any time before dialing; there is
 * no prompt before every call. Nothing is ever forced silently:
 * with no saved choice, or when the saved account disappears, the choice
 * is null — Telecom/system decides — until the user picks explicitly.
 * The old key is kept, never overwritten silently, so a call can never
 * leave on a different carrier than chosen.
 */
object SimSelection {

    data class Choice(
        /** Key of the account to use, or null to let the system choose. */
        val key: String?,
        /** True when a saved choice existed but is no longer available. */
        val savedChoiceGone: Boolean
    )

    fun choose(savedKey: String?, availableKeys: List<String>): Choice {
        if (savedKey != null && savedKey in availableKeys) {
            return Choice(savedKey, savedChoiceGone = false)
        }
        return Choice(null, savedChoiceGone = savedKey != null)
    }
}
