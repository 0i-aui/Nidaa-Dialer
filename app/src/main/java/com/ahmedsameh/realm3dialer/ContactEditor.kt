package com.ahmedsameh.realm3dialer

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract

/**
 * Local contact writes: add, edit and delete rows in the device contacts
 * provider. Runs only after WRITE_CONTACTS is granted from the contacts
 * tab; nothing leaves the device and no contact data is logged or copied.
 */
object ContactEditor {

    fun canWrite(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    fun add(context: Context, name: String, number: String): Boolean {
        if (!canWrite(context)) return false
        return try {
            val ops = ArrayList<ContentProviderOperation>()
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                    .build()
            )
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(
                        ContactsContract.Data.RAW_CONTACT_ID, 0
                    )
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
                    )
                    .withValue(
                        ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME,
                        name
                    )
                    .build()
            )
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(
                        ContactsContract.Data.RAW_CONTACT_ID, 0
                    )
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
                    )
                    .withValue(
                        ContactsContract.CommonDataKinds.Phone.NUMBER,
                        number
                    )
                    .withValue(
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                    )
                    .build()
            )
            context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Updates the name and phone row of one raw contact. Inserts a row if
     * the contact came from another account without a local name/phone row.
     */
    fun update(
        context: Context,
        rawContactId: Long,
        name: String,
        number: String
    ): Boolean {
        if (!canWrite(context) || rawContactId <= 0L) return false
        return try {
            val resolver = context.contentResolver
            val raw = rawContactId.toString()
            val rawSelection = ContactsContract.Data.RAW_CONTACT_ID + "=?"
            val nameValues = ContentValues().apply {
                put(
                    ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME,
                    name
                )
            }
            val nameSelection = rawSelection + " AND " +
                ContactsContract.Data.MIMETYPE + "=?"
            val nameArgs = arrayOf(
                raw,
                ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
            )
            val nameUpdated = resolver.update(
                ContactsContract.Data.CONTENT_URI,
                nameValues,
                nameSelection,
                nameArgs
            )
            if (nameUpdated == 0) {
                resolver.insert(
                    ContactsContract.Data.CONTENT_URI,
                    nameValues.apply {
                        put(ContactsContract.Data.RAW_CONTACT_ID, rawContactId)
                        put(
                            ContactsContract.Data.MIMETYPE,
                            ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
                        )
                    }
                )
            }
            val phoneValues = ContentValues().apply {
                put(ContactsContract.CommonDataKinds.Phone.NUMBER, number)
            }
            val phoneSelection = rawSelection + " AND " +
                ContactsContract.Data.MIMETYPE + "=?"
            val phoneArgs = arrayOf(
                raw,
                ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
            )
            val phoneUpdated = resolver.update(
                ContactsContract.Data.CONTENT_URI,
                phoneValues,
                phoneSelection,
                phoneArgs
            )
            if (phoneUpdated == 0) {
                resolver.insert(
                    ContactsContract.Data.CONTENT_URI,
                    phoneValues.apply {
                        put(ContactsContract.Data.RAW_CONTACT_ID, rawContactId)
                        put(
                            ContactsContract.Data.MIMETYPE,
                            ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
                        )
                        put(
                            ContactsContract.CommonDataKinds.Phone.TYPE,
                            ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                        )
                    }
                )
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Deletes the aggregated contact (all of its raw contacts). */
    fun delete(context: Context, contactId: Long, rawContactId: Long): Boolean {
        if (!canWrite(context)) return false
        return try {
            val resolver = context.contentResolver
            val deleted = if (contactId > 0L) {
                resolver.delete(
                    ContactsContract.RawContacts.CONTENT_URI,
                    ContactsContract.RawContacts.CONTACT_ID + "=?",
                    arrayOf(contactId.toString())
                )
            } else {
                0
            }
            if (deleted > 0) {
                true
            } else if (rawContactId > 0L) {
                resolver.delete(
                    ContactsContract.RawContacts.CONTENT_URI,
                    ContactsContract.RawContacts._ID + "=?",
                    arrayOf(rawContactId.toString())
                ) > 0
            } else {
                false
            }
        } catch (_: Exception) {
            false
        }
    }
}
