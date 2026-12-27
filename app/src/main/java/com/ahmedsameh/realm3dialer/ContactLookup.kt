package com.ahmedsameh.realm3dialer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract

/** Display identity for a number: contact name/photo when available. */
data class CallerIdentity(
    val displayName: String?,
    val photoUri: Uri?
)

/**
 * Read-only contact lookup for the in-call screen, notification and
 * dialpad match. Only ever queried when READ_CONTACTS is already granted
 * (the permission is requested from the contacts tab, never for this),
 * nothing is copied into app storage, and no number or name is ever
 * logged.
 *
 * A small in-memory cache avoids repeating the same provider query for
 * every call refresh or keystroke on the Realme 3; it is cleared whenever
 * a contact is added, edited or deleted.
 */
object ContactLookup {

    private const val CACHE_LIMIT = 64
    private val cache = object : LinkedHashMap<String, CallerIdentity>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, CallerIdentity>?
        ): Boolean = size > CACHE_LIMIT
    }

    @Synchronized
    fun clearCache() = cache.clear()

    fun lookup(context: Context, number: String?): CallerIdentity {
        if (number.isNullOrBlank()) return CallerIdentity(null, null)
        val key = NumberSanitizer.sanitize(number)
        synchronized(this) {
            cache[key]?.let { return it }
        }
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return CallerIdentity(null, null)
        }
        val uri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(number)
        )
        val result = try {
            context.contentResolver.query(
                uri,
                arrayOf(
                    ContactsContract.PhoneLookup.DISPLAY_NAME,
                    ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI
                ),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0)?.takeIf { it.isNotBlank() }
                    val photo = cursor.getString(1)?.let { Uri.parse(it) }
                    CallerIdentity(name, photo)
                } else {
                    CallerIdentity(null, null)
                }
            } ?: CallerIdentity(null, null)
        } catch (_: Exception) {
            CallerIdentity(null, null)
        }
        synchronized(this) { cache[key] = result }
        return result
    }
}
