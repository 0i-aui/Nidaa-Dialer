package com.ahmedsameh.realm3dialer

/**
 * Safe, dependency-free key=value backup serializer for non-sensitive
 * preferences (themes, toggles, gestures). Never exports phone numbers,
 * contacts, call logs, or recordings.
 */
object SettingsBackup {

    private const val HEADER = "NIDAA_BACKUP_V1"

    /** Backups written by older builds under the previous app name. */
    private const val LEGACY_HEADER = "MUTASIL_BACKUP_V1"

    fun serialize(values: Map<String, String>): String = buildString {
        append(HEADER).append('\n')
        values.toSortedMap().forEach { (k, v) ->
            append(k).append('=').append(v).append('\n')
        }
    }

    const val MAX_BACKUP_BYTES = 64 * 1024
    private const val MAX_KEYS = 64
    private const val MAX_TOKEN_LENGTH = 128

    fun parse(content: String): Map<String, String>? {
        if (content.length > MAX_BACKUP_BYTES) return null
        val lines = content.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty() || lines.first() !in setOf(HEADER, LEGACY_HEADER)) return null
        val map = mutableMapOf<String, String>()
        lines.drop(1).take(MAX_KEYS).forEach { line ->
            val idx = line.indexOf('=')
            if (idx > 0 && idx < line.length - 1) {
                val key = line.substring(0, idx).trim()
                val value = line.substring(idx + 1).trim()
                if (key.length in 1..MAX_TOKEN_LENGTH && value.length in 1..MAX_TOKEN_LENGTH) {
                    map[key] = value
                }
            }
        }
        return map
    }
}

object QuickReplyHelper {
    val defaultReplies = listOf(
        "أنا في اجتماع حاليًا، هكلمك بعد شوية.",
        "مش قادر أرد دلوقتي، ابعتلي رسالة لو ضروري.",
        "هتواصل معاك في أقرب وقت.",
        "أنا بسوق دلوقتي، هكلمك لما أوصل."
    )
}
