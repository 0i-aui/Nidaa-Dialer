package com.ahmedsameh.realm3dialer

import android.content.ContentValues
import android.content.Context
import android.provider.BlockedNumberContract

/**
 * Default-dialer wrapper over Android's [BlockedNumberContract].
 * Requires no extra manifest permissions when this app holds ROLE_DIALER.
 */
object BlockedNumbersHelper {

    fun canBlock(context: Context): Boolean = try {
        BlockedNumberContract.canCurrentUserBlockNumbers(context)
    } catch (_: Exception) {
        false
    }

    fun isBlocked(context: Context, number: String?): Boolean {
        val clean = number?.takeIf { it.isNotBlank() } ?: return false
        return try {
            BlockedNumberContract.isBlocked(context, clean)
        } catch (_: Exception) {
            false
        }
    }

    fun block(context: Context, number: String): Boolean {
        val sanitized = NumberSanitizer.sanitize(number)
        if (!NumberSanitizer.isDialable(sanitized)) return false
        return try {
            val values = ContentValues().apply {
                put(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, sanitized)
            }
            context.contentResolver.insert(
                BlockedNumberContract.BlockedNumbers.CONTENT_URI,
                values
            ) != null
        } catch (_: Exception) {
            false
        }
    }

    fun unblock(context: Context, number: String): Boolean {
        val clean = number.trim()
        if (clean.isEmpty()) return false
        return try {
            if (BlockedNumberContract.unblock(context, clean) > 0) return true
            val sanitized = NumberSanitizer.sanitize(clean)
            if (sanitized.isNotEmpty() && sanitized != clean) {
                BlockedNumberContract.unblock(context, sanitized) > 0
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    fun listBlocked(context: Context): List<String> {
        val result = mutableListOf<String>()
        try {
            context.contentResolver.query(
                BlockedNumberContract.BlockedNumbers.CONTENT_URI,
                arrayOf(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER),
                null,
                null,
                null
            )?.use { cursor ->
                while (cursor.moveToNext() && result.size < 500) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() }?.let { result.add(it) }
                }
            }
        } catch (_: Exception) {
        }
        return result
    }
}
