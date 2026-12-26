package com.ahmedsameh.realm3dialer

/**
 * Pure SIM-selection logic, kept free of Android APIs for unit tests.
 *
 * Ahmed's decision (Pachat seq 360): the last SIM picked on the dialpad is
 * the saved default and can be switched any time before dialing; there is
 * no prompt before every call. If the saved account disappears (SIM
 * removed), fall back to the first available account and say so, instead
 * of silently using a stale choice (Cue spec, seq 390).
 */
object SimSelection {

    data class Choice(
        /** Key of the account to use, or null to let the system choose. */
        val key: String?,
        /** True when a saved choice existed but is no longer available. */
        val savedChoiceGone: Boolean
    )

    fun choose(savedKey: String?, availableKeys: List<String>): Choice {
        if (availableKeys.isEmpty()) return Choice(null, savedKey != null)
        if (savedKey != null && savedKey in availableKeys) {
            return Choice(savedKey, savedChoiceGone = false)
        }
        return Choice(availableKeys.first(), savedChoiceGone = savedKey != null)
    }
}
