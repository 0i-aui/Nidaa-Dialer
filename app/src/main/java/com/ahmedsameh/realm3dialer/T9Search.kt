package com.ahmedsameh.realm3dialer

/**
 * Pure Kotlin T9 + Arabic/Latin contact matching helper.
 * Maps both English letters (standard ITU E.161) and Arabic letters to
 * keypad digits 2–9 so dialpad search works naturally in bilingual contact lists.
 */
object T9Search {

    private fun charToDigit(ch: Char): Char? = when (ch.lowercaseChar()) {
        in '0'..'9' -> ch
        'a', 'b', 'c', 'أ', 'إ', 'آ', 'ا', 'ء', 'ب', 'ت', 'ث' -> '2'
        'd', 'e', 'f', 'ج', 'ح', 'خ', 'د', 'ذ' -> '3'
        'g', 'h', 'i', 'ر', 'ز', 'س', 'ش' -> '4'
        'j', 'k', 'l', 'ص', 'ض', 'ط', 'ظ' -> '5'
        'm', 'n', 'o', 'ع', 'غ', 'ف', 'ق' -> '6'
        'p', 'q', 'r', 's', 'ك', 'ل', 'م' -> '7'
        't', 'u', 'v', 'ن', 'ه', 'ة' -> '8'
        'w', 'x', 'y', 'z', 'و', 'ؤ', 'ي', 'ى', 'ئ' -> '9'
        else -> null
    }

    fun nameToT9Digits(name: String): String {
        val sb = StringBuilder(name.length)
        for (ch in name) {
            // Skip Arabic diacritics (tashkeel) and tatweel
            if (ch in '\u064B'..'\u065F' || ch == '\u0640') continue
            charToDigit(ch)?.let { sb.append(it) }
        }
        return sb.toString()
    }

    fun matches(name: String, number: String, digitQuery: String): Boolean {
        val cleanQuery = digitQuery.filter { it.isDigit() }
        if (cleanQuery.isEmpty()) return false
        val cleanNumber = number.filter { it.isDigit() }
        if (cleanNumber.contains(cleanQuery)) return true
        return nameToT9Digits(name).contains(cleanQuery)
    }

    fun normalizeArabic(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text.trim().lowercase()) {
            when (ch) {
                'أ', 'إ', 'آ' -> sb.append('ا')
                'ة' -> sb.append('ه')
                'ى' -> sb.append('ي')
                in '\u064B'..'\u065F', '\u0640' -> Unit
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun matchesText(name: String, number: String, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        if (number.contains(q, ignoreCase = true)) return true
        val normQ = normalizeArabic(q)
        return normalizeArabic(name).contains(normQ)
    }
}
