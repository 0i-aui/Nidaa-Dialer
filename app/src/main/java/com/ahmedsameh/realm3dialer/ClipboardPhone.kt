package com.ahmedsameh.realm3dialer

/**
 * Pure detector for "the clipboard looks like a phone number", kept free of
 * Android APIs for unit tests.
 *
 * Privacy contract: this only inspects text the user already copied, in the
 * foreground, when the dialpad is opened. The result is shown as a tappable
 * suggestion; nothing is pasted automatically, logged, or stored.
 */
object ClipboardPhone {

    private const val MIN_DIGITS = 7
    private const val MAX_DIGITS = 15 // E.164 maximum

    /**
     * Returns a sanitized phone-number candidate for [raw] clipboard text,
     * or null when the text is not a plausible single phone number.
     *
     * Accepts the whole text being a number (with spaces, dashes, dots or
     * parentheses, an optional leading + or 00, or a tel: prefix), with
     * Arabic-Indic digits normalized to ASCII. Otherwise scans whitespace
     * separated tokens and accepts only when exactly one distinct phone-like
     * token exists, so a copied sentence mentioning a number still works
     * while unrelated digits are not guessed at.
     */
    fun candidate(raw: CharSequence?): String? {
        val text = normalizeDigits(raw?.toString().orEmpty()).trim()
        if (text.isEmpty()) return null
        val withoutScheme = if (text.startsWith("tel:", ignoreCase = true)) {
            text.drop(4).trim()
        } else {
            text
        }
        phoneLike(withoutScheme)?.let { return it }
        // Otherwise look for one phone-like digit group inside copied text
        // (spaces/dashes between digit groups are allowed), and accept only
        // when exactly one distinct candidate exists.
        val groups = Regex("\\+?[0-9][0-9\\s\\-().]*[0-9]")
            .findAll(withoutScheme)
            .map { it.value }
            .toList()
        val found = groups.mapNotNull { group -> phoneLike(group) }.distinct()
        return found.singleOrNull()
    }

    private fun phoneLike(text: String): String? {
        if (text.isEmpty()) return null
        // Dates copied from text are not phone numbers.
        if (Regex("\\d{4}-\\d{1,2}-\\d{1,2}").matches(text.trim())) return null
        val compact = text.filterNot { it == ' ' || it == '-' || it == '(' || it == ')' || it == '.' }
        if (compact.isEmpty()) return null
        // Strip one international prefix marker (either + or 00) for the
        // character check; NumberSanitizer keeps the leading +.
        val body = when {
            compact.startsWith("+") -> compact.drop(1)
            compact.startsWith("00") -> compact.drop(2)
            else -> compact
        }
        if (body.isEmpty() || !body.all { it.isDigit() || it == '*' || it == '#' }) return null
        val digits = body.count { it.isDigit() }
        if (digits !in MIN_DIGITS..MAX_DIGITS) return null
        val sanitized = NumberSanitizer.sanitize(compact)
        return sanitized.takeIf { NumberSanitizer.isDialable(it) }
    }

    /** Maps Arabic-Indic (٠-٩) and Eastern Arabic (۰-۹) digits to ASCII. */
    fun normalizeDigits(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            append(
                when (ch) {
                    in '٠'..'٩' -> '0' + (ch - '٠')
                    in '۰'..'۹' -> '0' + (ch - '۰')
                    else -> ch
                }
            )
        }
    }
}
