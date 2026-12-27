package com.ahmedsameh.realm3dialer

/**
 * Pure-Kotlin predictive T9 search helper supporting phone digits,
 * Latin letters (A-Z), and Arabic letters mapped onto the 2..9 dialpad grid.
 */
object T9Search {

    private fun charToDigit(ch: Char): Char? = when (ch.lowercaseChar()) {
        '0', '٠' -> '0'
        '1', '١' -> '1'
        '2', '٢', 'a', 'b', 'c',
        'ا', 'أ', 'إ', 'آ', 'ى', 'ب', 'ت', 'ة', 'ث' -> '2'
        '3', '٣', 'd', 'e', 'f',
        'ج', 'ح', 'خ', 'د' -> '3'
        '4', '٤', 'g', 'h', 'i',
        'ذ', 'ر', 'ز', 'س' -> '4'
        '5', '٥', 'j', 'k', 'l',
        'ش', 'ص', 'ض', 'ط' -> '5'
        '6', '٦', 'm', 'n', 'o',
        'ظ', 'ع', 'غ', 'ف' -> '6'
        '7', '٧', 'p', 'q', 'r', 's',
        'ق', 'ك', 'ل' -> '7'
        '8', '٨', 't', 'u', 'v',
        'م', 'ن', 'ه' -> '8'
        '9', '٩', 'w', 'x', 'y', 'z',
        'و', 'ؤ', 'ي', 'ئ' -> '9'
        else -> null
    }

    fun toT9Digits(text: String): String = buildString(text.length) {
        for (ch in text) {
            charToDigit(ch)?.let(::append)
        }
    }

    fun normalizeDigits(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        return when {
            digits.startsWith("0020") -> "0" + digits.drop(4)
            digits.startsWith("20") && digits.length == 12 -> "0" + digits.drop(2)
            else -> digits
        }
    }

    /**
     * Returns matching contacts ranked by:
     * 1) exact/prefix phone number match
     * 2) substring phone number match
     * 3) T9 word-prefix match on contact name
     * 4) T9 substring match on contact name
     */
    fun matchContacts(query: String, contacts: List<ContactRow>, limit: Int = 5): List<ContactRow> {
        val cleanDigits = query.filter { it.isDigit() }
        if (cleanDigits.length < 2 || contacts.isEmpty()) return emptyList()
        val normQuery = normalizeDigits(cleanDigits)

        val scored = mutableListOf<Pair<Int, ContactRow>>()
        for (row in contacts) {
            val normNum = normalizeDigits(row.number)
            val numScore = when {
                normNum == normQuery -> 0
                normNum.startsWith(normQuery) -> 1
                normNum.contains(normQuery) || row.number.filter { it.isDigit() }.contains(cleanDigits) -> 2
                else -> -1
            }
            if (numScore >= 0) {
                scored.add(numScore to row)
                continue
            }

            // Check T9 name word prefixes & full string
            val words = row.name.split(' ', '-', '_').filter { it.isNotBlank() }
            val wordMatch = words.any { w -> toT9Digits(w).startsWith(cleanDigits) }
            if (wordMatch) {
                scored.add(3 to row)
                continue
            }
            if (cleanDigits.length >= 3 && toT9Digits(row.name).contains(cleanDigits)) {
                scored.add(4 to row)
            }
        }
        return scored
            .sortedBy { it.first }
            .map { it.second }
            .take(limit)
    }
}
