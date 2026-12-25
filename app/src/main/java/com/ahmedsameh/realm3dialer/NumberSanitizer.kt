package com.ahmedsameh.realm3dialer

/** Pure input cleanup for the dialpad, kept free of Android APIs for tests. */
object NumberSanitizer {
    fun sanitize(raw: String): String {
        val trimmed = raw.trim()
        val out = StringBuilder()
        trimmed.forEachIndexed { index, ch ->
            when {
                ch.isDigit() || ch == '*' || ch == '#' || ch == ',' || ch == ';' -> out.append(ch)
                ch == '+' && index == 0 -> out.append(ch)
                else -> Unit // spaces and common separators are dropped
            }
        }
        return out.toString()
    }

    fun isDialable(sanitized: String): Boolean = sanitized.any { it.isDigit() }
}
