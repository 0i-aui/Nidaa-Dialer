package com.ahmedsameh.realm3dialer

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local, on-device store for daily calling conveniences:
 * - Favorite phone numbers (supplements Android STARRED without needing WRITE_CONTACTS)
 * - Speed dial slots ("2".."9") for classic keypad long-press calling
 * - Local notes and tags for contacts and call recordings
 *
 * Strictly device-local (SharedPreferences JSON); never leaves the phone.
 */
class DailyCallStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    data class SpeedDialEntry(
        val digit: String,
        val name: String,
        val number: String
    )

    data class NoteEntry(
        val note: String,
        val tags: List<String>,
        val updatedAt: Long
    ) {
        val isEmpty: Boolean get() = note.isBlank() && tags.isEmpty()
    }

    // ------------------------------------------------------------------
    // Favorites
    // ------------------------------------------------------------------

    fun favoriteKeys(): Set<String> {
        val raw = prefs.getString(KEY_FAVORITES, null) ?: return emptySet()
        return parseStringSet(raw)
    }

    fun isFavorite(number: String?): Boolean {
        val key = normalizeKey(number)
        if (key.isEmpty()) return false
        return key in favoriteKeys()
    }

    fun setFavorite(number: String, favorite: Boolean) {
        val key = normalizeKey(number)
        if (key.isEmpty()) return
        val next = favoriteKeys().toMutableSet()
        if (favorite) next.add(key) else next.remove(key)
        prefs.edit().putString(KEY_FAVORITES, JSONArray(next.toList()).toString()).apply()
    }

    fun toggleFavorite(number: String): Boolean {
        val target = !isFavorite(number)
        setFavorite(number, target)
        return target
    }

    // ------------------------------------------------------------------
    // Speed Dial (keys "2".."9")
    // ------------------------------------------------------------------

    fun getSpeedDial(digit: String): SpeedDialEntry? {
        if (digit !in SPEED_DIAL_DIGITS) return null
        val obj = readJsonObject(KEY_SPEED_DIAL)
        val entry = obj.optJSONObject(digit) ?: return null
        val number = entry.optString("number").trim()
        if (number.isEmpty()) return null
        val name = entry.optString("name").trim().ifEmpty { number }
        return SpeedDialEntry(digit = digit, name = name, number = number)
    }

    fun findSpeedDialDigitForNumber(number: String?): String? {
        val target = normalizeKey(number)
        if (target.isEmpty()) return null
        return SPEED_DIAL_DIGITS.firstOrNull { digit ->
            val entry = getSpeedDial(digit)
            entry != null && normalizeKey(entry.number) == target
        }
    }

    fun setSpeedDial(digit: String, name: String, number: String): Boolean {
        if (digit !in SPEED_DIAL_DIGITS) return false
        val cleanNum = NumberSanitizer.sanitize(number)
        if (!NumberSanitizer.isDialable(cleanNum)) return false
        val cleanName = name.trim().ifEmpty { cleanNum }
        val obj = readJsonObject(KEY_SPEED_DIAL)
        obj.put(
            digit,
            JSONObject()
                .put("name", cleanName)
                .put("number", cleanNum)
        )
        prefs.edit().putString(KEY_SPEED_DIAL, obj.toString()).apply()
        return true
    }

    fun clearSpeedDial(digit: String) {
        if (digit !in SPEED_DIAL_DIGITS) return
        val obj = readJsonObject(KEY_SPEED_DIAL)
        if (obj.has(digit)) {
            obj.remove(digit)
            prefs.edit().putString(KEY_SPEED_DIAL, obj.toString()).apply()
        }
    }

    fun allSpeedDials(): Map<String, SpeedDialEntry> {
        val result = linkedMapOf<String, SpeedDialEntry>()
        SPEED_DIAL_DIGITS.forEach { digit ->
            getSpeedDial(digit)?.let { result[digit] = it }
        }
        return result
    }

    // ------------------------------------------------------------------
    // Local Notes & Tags (contacts & recordings)
    // ------------------------------------------------------------------

    fun getContactNote(number: String?): NoteEntry? {
        val key = normalizeKey(number)
        if (key.isEmpty()) return null
        return getNote(KEY_CONTACT_NOTES, key)
    }

    fun setContactNote(number: String, note: String, tags: List<String>) {
        val key = normalizeKey(number)
        if (key.isEmpty()) return
        setNote(KEY_CONTACT_NOTES, key, note, tags)
    }

    fun getRecordingNote(recordingKey: String?): NoteEntry? {
        val key = recordingKey?.trim().orEmpty()
        if (key.isEmpty()) return null
        return getNote(KEY_RECORDING_NOTES, key)
    }

    fun setRecordingNote(recordingKey: String, note: String, tags: List<String>) {
        val key = recordingKey.trim()
        if (key.isEmpty()) return
        setNote(KEY_RECORDING_NOTES, key, note, tags)
    }

    fun allRecordingNotes(): Map<String, NoteEntry> {
        val obj = readJsonObject(KEY_RECORDING_NOTES)
        val out = mutableMapOf<String, NoteEntry>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            parseNoteObject(obj.optJSONObject(k))?.takeIf { !it.isEmpty }?.let {
                out[k] = it
            }
        }
        return out
    }

    fun allContactNotes(): Map<String, NoteEntry> {
        val obj = readJsonObject(KEY_CONTACT_NOTES)
        val out = mutableMapOf<String, NoteEntry>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            parseNoteObject(obj.optJSONObject(k))?.takeIf { !it.isEmpty }?.let {
                out[k] = it
            }
        }
        return out
    }

    private fun getNote(prefKey: String, itemKey: String): NoteEntry? {
        val obj = readJsonObject(prefKey)
        return parseNoteObject(obj.optJSONObject(itemKey))?.takeIf { !it.isEmpty }
    }

    private fun setNote(prefKey: String, itemKey: String, note: String, tags: List<String>) {
        val cleanNote = note.trim().take(MAX_NOTE_LENGTH)
        val cleanTags = sanitizeTags(tags)
        val obj = readJsonObject(prefKey)
        if (cleanNote.isEmpty() && cleanTags.isEmpty()) {
            obj.remove(itemKey)
        } else {
            obj.put(
                itemKey,
                JSONObject()
                    .put("note", cleanNote)
                    .put("tags", JSONArray(cleanTags))
                    .put("updatedAt", System.currentTimeMillis())
            )
        }
        prefs.edit().putString(prefKey, obj.toString()).apply()
    }

    private fun readJsonObject(prefKey: String): JSONObject {
        val raw = prefs.getString(prefKey, null) ?: return JSONObject()
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    private fun parseNoteObject(entry: JSONObject?): NoteEntry? {
        entry ?: return null
        val note = entry.optString("note").trim()
        val tagsArr = entry.optJSONArray("tags")
        val tags = mutableListOf<String>()
        if (tagsArr != null) {
            for (i in 0 until tagsArr.length()) {
                tagsArr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { tags.add(it) }
            }
        }
        val updated = entry.optLong("updatedAt", 0L)
        return NoteEntry(note = note, tags = tags, updatedAt = updated)
    }

    private fun parseStringSet(raw: String): Set<String> = runCatching {
        val arr = JSONArray(raw)
        val out = linkedSetOf<String>()
        for (i in 0 until arr.length()) {
            arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { out.add(it) }
        }
        out
    }.getOrDefault(emptySet())

    companion object {
        private const val PREFS_NAME = "daily_call_store"
        private const val KEY_FAVORITES = "favorite_numbers"
        private const val KEY_SPEED_DIAL = "speed_dial_slots"
        private const val KEY_CONTACT_NOTES = "contact_notes"
        private const val KEY_RECORDING_NOTES = "recording_notes"
        private const val MAX_NOTE_LENGTH = 400
        private const val MAX_TAGS = 8
        private const val MAX_TAG_LENGTH = 24

        val SPEED_DIAL_DIGITS = listOf("2", "3", "4", "5", "6", "7", "8", "9")

        val PRESET_TAGS = listOf(
            "مهم",
            "شغل",
            "عائلة",
            "متابعة",
            "توثيق",
            "إزعاج"
        )

        /** Pure normalization matching Egyptian +20 / 0020 prefixes. */
        fun normalizeKey(raw: String?): String {
            if (raw.isNullOrBlank()) return ""
            val digits = raw.filter { it.isDigit() }
            if (digits.isEmpty()) return ""
            return when {
                digits.startsWith("0020") -> "0" + digits.drop(4)
                digits.startsWith("20") && digits.length == 12 -> "0" + digits.drop(2)
                else -> digits
            }
        }

        fun sanitizeTags(tags: List<String>): List<String> = tags
            .map { it.trim().take(MAX_TAG_LENGTH) }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .take(MAX_TAGS)

        /** Formats a brief preview string for list rows. */
        fun formatNotePreview(entry: NoteEntry?): String? {
            entry ?: return null
            if (entry.isEmpty) return null
            val tagText = entry.tags.joinToString(" • ") { "#$it" }
            val noteText = entry.note.replace('\n', ' ').trim()
            return when {
                tagText.isNotEmpty() && noteText.isNotEmpty() -> "$tagText — $noteText"
                tagText.isNotEmpty() -> tagText
                else -> noteText
            }
        }

        /** Pure matcher checking whether a note/tags entry matches a search query. */
        fun matchesQuery(entry: NoteEntry?, query: String): Boolean {
            if (entry == null || entry.isEmpty) return false
            val q = query.trim().lowercase()
            if (q.isEmpty()) return false
            if (entry.note.lowercase().contains(q)) return true
            return entry.tags.any { it.lowercase().contains(q) }
        }
    }
}
