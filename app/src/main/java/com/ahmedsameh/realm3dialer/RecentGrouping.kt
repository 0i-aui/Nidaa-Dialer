package com.ahmedsameh.realm3dialer

/**
 * Pure helper to collapse consecutive call log rows for the same phone number
 * so repeated attempts stay clean and scannable in the Recents tab.
 */
object RecentGrouping {

    fun groupConsecutive(
        rows: List<RecentRow>,
        normalizer: (String) -> String = { DailyCallStore.normalizeKey(it) }
    ): List<RecentRow> {
        if (rows.isEmpty()) return emptyList()
        val result = mutableListOf<RecentRow>()
        val bucket = mutableListOf<RecentRow>()
        var currentKey = ""

        fun flush() {
            if (bucket.isEmpty()) return
            val head = bucket.first()
            if (bucket.size == 1) {
                result.add(head.copy(repeatCount = 1, groupedCalls = emptyList()))
            } else {
                val resolvedName = head.name ?: bucket.firstOrNull { !it.name.isNullOrBlank() }?.name
                val resolvedPhoto = head.photoUri ?: bucket.firstOrNull { it.photoUri != null }?.photoUri
                val anyBlocked = bucket.any { it.isBlocked }
                result.add(
                    head.copy(
                        name = resolvedName,
                        photoUri = resolvedPhoto,
                        isBlocked = anyBlocked,
                        repeatCount = bucket.size,
                        groupedCalls = bucket.toList()
                    )
                )
            }
            bucket.clear()
        }

        for (row in rows) {
            val normalized = normalizer(row.number)
            val key = if (normalized.isNotEmpty()) normalized else row.number.trim().ifEmpty { "__hidden__" }
            if (bucket.isEmpty()) {
                currentKey = key
                bucket.add(row)
            } else if (key == currentKey && key != "__hidden__") {
                bucket.add(row)
            } else {
                flush()
                currentKey = key
                bucket.add(row)
            }
        }
        flush()
        return result
    }
}
