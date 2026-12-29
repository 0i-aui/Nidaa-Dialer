package com.ahmedsameh.realm3dialer

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager

/**
 * Real SMS repository & pure JVM-testable helpers for the built-in
 * Google Messages-style inbox and conversation view.
 *
 * Strictly offline and privacy-first:
 * - Zero INTERNET permission, zero uploads, zero mock data.
 * - Uses fixed projections and parameterized ContentResolver queries.
 * - Requests READ_SMS / SEND_SMS at runtime only when used.
 */
object MessagesRepository {

    private const val MAX_SCAN_ROWS = 4000
    private const val MAX_THREAD_MESSAGES = 500
    private const val MAX_RECIPIENT_LEN = 32

    private val OTP_KEYWORD_REGEX = Regex(
        """(otp|code|pin|verify|verification|passcode|password|كود|رمز|تحقق|تأكيد|المرور|التفعيل)""",
        RegexOption.IGNORE_CASE
    )
    private val OTP_DIGITS_REGEX = Regex("""(?<!\d)(\d{4,8})(?!\d)""")

    enum class SmsFilter { ALL, UNREAD, OTP }

    data class SmsThread(
        val threadId: Long,
        val address: String,
        val displayName: String,
        val photoUri: Uri?,
        val snippet: String,
        val dateMillis: Long,
        val unreadCount: Int,
        val isIncoming: Boolean,
        val messageCount: Int
    ) {
        val otpCode: String? = if (isIncoming) extractOtpCode(snippet) else null
    }

    data class SmsMessage(
        val id: Long,
        val threadId: Long,
        val address: String,
        val body: String,
        val dateMillis: Long,
        val isIncoming: Boolean,
        val isRead: Boolean
    ) {
        val otpCode: String? = if (isIncoming) extractOtpCode(body) else null
    }

    fun hasReadPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    fun hasSendPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED

    /** Pure OTP detector used by both the filter chips and inline Copy Code pills. */
    fun isOtpMessage(body: String): Boolean = extractOtpCode(body) != null

    /** Extracts a 4–8 digit verification code when message text contains an OTP cue. */
    fun extractOtpCode(body: String): String? {
        if (body.length < 4 || !OTP_KEYWORD_REGEX.containsMatchIn(body)) return null
        val match = OTP_DIGITS_REGEX.find(body) ?: return null
        return match.groupValues[1]
    }

    /** Validates and trims SMS recipients (phone numbers or alphanumeric sender IDs). */
    fun sanitizeSmsRecipient(raw: String): String {
        val cleaned = raw.trim().filter { ch ->
            ch.isDigit() || ch == '+' || ch == '-' || ch == ' ' || ch in 'a'..'z' || ch in 'A'..'Z'
        }.trim()
        return if (cleaned.any { it.isDigit() || it.isLetter() }) {
            cleaned.take(MAX_RECIPIENT_LEN)
        } else {
            ""
        }
    }

    /** Pure filter + search for thread rows. */
    fun filterThreads(
        threads: List<SmsThread>,
        query: String,
        filter: SmsFilter
    ): List<SmsThread> {
        val q = query.trim().lowercase()
        return threads.filter { thread ->
            val matchesFilter = when (filter) {
                SmsFilter.ALL -> true
                SmsFilter.UNREAD -> thread.unreadCount > 0
                SmsFilter.OTP -> thread.otpCode != null || isOtpMessage(thread.snippet)
            }
            if (!matchesFilter) return@filter false
            if (q.isEmpty()) return@filter true
            thread.displayName.lowercase().contains(q) ||
                thread.address.lowercase().contains(q) ||
                thread.snippet.lowercase().contains(q)
        }
    }

    /** Loads all SMS threads grouped by thread_id, enriched with local contact names/photos. */
    fun loadThreads(context: Context): List<SmsThread> {
        if (!hasReadPermission(context)) return emptyList()
        val hasContactsPerm =
            context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.THREAD_ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE,
            Telephony.Sms.READ
        )

        class MutableBucket(
            val threadId: Long,
            val address: String,
            var snippet: String,
            var dateMillis: Long,
            var isIncoming: Boolean,
            var unreadCount: Int = 0,
            var messageCount: Int = 0
        )

        val buckets = LinkedHashMap<String, MutableBucket>()
        runCatching {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                null,
                null,
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(Telephony.Sms._ID)
                val threadIdx = cursor.getColumnIndex(Telephony.Sms.THREAD_ID)
                val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)
                val readIdx = cursor.getColumnIndex(Telephony.Sms.READ)

                var count = 0
                while (cursor.moveToNext() && count < MAX_SCAN_ROWS) {
                    count++
                    val rawThread = if (threadIdx >= 0 && !cursor.isNull(threadIdx)) cursor.getLong(threadIdx) else -1L
                    val address = if (addrIdx >= 0 && !cursor.isNull(addrIdx)) cursor.getString(addrIdx).orEmpty().trim() else ""
                    if (address.isEmpty() && rawThread <= 0L) continue

                    val body = if (bodyIdx >= 0 && !cursor.isNull(bodyIdx)) cursor.getString(bodyIdx).orEmpty() else ""
                    val date = if (dateIdx >= 0 && !cursor.isNull(dateIdx)) cursor.getLong(dateIdx) else 0L
                    val type = if (typeIdx >= 0 && !cursor.isNull(typeIdx)) cursor.getInt(typeIdx) else Telephony.Sms.MESSAGE_TYPE_INBOX
                    val isIncoming = type == Telephony.Sms.MESSAGE_TYPE_INBOX
                    val isRead = if (readIdx >= 0 && !cursor.isNull(readIdx)) cursor.getInt(readIdx) != 0 else true
                    if (idIdx < 0) continue

                    val key = if (rawThread > 0L) "t:$rawThread" else "a:${address.lowercase()}"
                    val existing = buckets[key]
                    if (existing == null) {
                        buckets[key] = MutableBucket(
                            threadId = rawThread,
                            address = address.ifEmpty { "غير معروف" },
                            snippet = body.replace('\n', ' ').trim(),
                            dateMillis = date,
                            isIncoming = isIncoming,
                            unreadCount = if (isIncoming && !isRead) 1 else 0,
                            messageCount = 1
                        )
                    } else {
                        existing.messageCount++
                        if (isIncoming && !isRead) existing.unreadCount++
                        if (date > existing.dateMillis) {
                            existing.dateMillis = date
                            existing.snippet = body.replace('\n', ' ').trim()
                            existing.isIncoming = isIncoming
                        }
                    }
                }
            }
        }

        val contactCache = HashMap<String, Pair<String, Uri?>>()
        return buckets.values
            .sortedByDescending { it.dateMillis }
            .map { b ->
                val resolved = if (hasContactsPerm && b.address.any { it.isDigit() }) {
                    contactCache.getOrPut(b.address) { lookupContact(context, b.address) }
                } else {
                    b.address to null
                }
                SmsThread(
                    threadId = b.threadId,
                    address = b.address,
                    displayName = resolved.first,
                    photoUri = resolved.second,
                    snippet = b.snippet,
                    dateMillis = b.dateMillis,
                    unreadCount = b.unreadCount,
                    isIncoming = b.isIncoming,
                    messageCount = b.messageCount
                )
            }
    }

    /** Loads messages for a single thread ordered oldest -> newest (chat order). */
    fun loadMessages(context: Context, threadId: Long, addressFallback: String): List<SmsMessage> {
        if (!hasReadPermission(context)) return emptyList()
        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.THREAD_ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE,
            Telephony.Sms.READ
        )
        val selection: String
        val args: Array<String>
        if (threadId > 0L) {
            selection = "${Telephony.Sms.THREAD_ID} = ?"
            args = arrayOf(threadId.toString())
        } else {
            val clean = addressFallback.trim()
            if (clean.isEmpty()) return emptyList()
            selection = "${Telephony.Sms.ADDRESS} = ?"
            args = arrayOf(clean)
        }

        val list = mutableListOf<SmsMessage>()
        runCatching {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                projection,
                selection,
                args,
                "${Telephony.Sms.DATE} ASC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(Telephony.Sms._ID)
                val threadIdx = cursor.getColumnIndex(Telephony.Sms.THREAD_ID)
                val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
                val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)
                val readIdx = cursor.getColumnIndex(Telephony.Sms.READ)

                while (cursor.moveToNext() && list.size < MAX_THREAD_MESSAGES) {
                    val id = if (idIdx >= 0 && !cursor.isNull(idIdx)) cursor.getLong(idIdx) else 0L
                    val tId = if (threadIdx >= 0 && !cursor.isNull(threadIdx)) cursor.getLong(threadIdx) else threadId
                    val addr = if (addrIdx >= 0 && !cursor.isNull(addrIdx)) cursor.getString(addrIdx).orEmpty() else addressFallback
                    val body = if (bodyIdx >= 0 && !cursor.isNull(bodyIdx)) cursor.getString(bodyIdx).orEmpty() else ""
                    val date = if (dateIdx >= 0 && !cursor.isNull(dateIdx)) cursor.getLong(dateIdx) else 0L
                    val type = if (typeIdx >= 0 && !cursor.isNull(typeIdx)) cursor.getInt(typeIdx) else Telephony.Sms.MESSAGE_TYPE_INBOX
                    val isRead = if (readIdx >= 0 && !cursor.isNull(readIdx)) cursor.getInt(readIdx) != 0 else true
                    list.add(
                        SmsMessage(
                            id = id,
                            threadId = tId,
                            address = addr,
                            body = body,
                            dateMillis = date,
                            isIncoming = type == Telephony.Sms.MESSAGE_TYPE_INBOX,
                            isRead = isRead
                        )
                    )
                }
            }
        }
        return list
    }

    /** Sends an SMS (supports multipart Arabic/long messages and dual-SIM selection). */
    @Suppress("DEPRECATION")
    fun sendSms(
        context: Context,
        rawRecipient: String,
        rawBody: String,
        subscriptionId: Int? = null
    ): Result<Unit> {
        if (!hasSendPermission(context)) {
            return Result.failure(SecurityException("يلزم منح صلاحية إرسال الرسائل أولًا."))
        }
        val recipient = sanitizeSmsRecipient(rawRecipient)
        val body = rawBody.trim()
        if (recipient.isEmpty()) {
            return Result.failure(IllegalArgumentException("أدخل رقم مستلم صالحًا."))
        }
        if (body.isEmpty()) {
            return Result.failure(IllegalArgumentException("اكتب نص الرسالة أولًا."))
        }
        return runCatching {
            val manager = if (subscriptionId != null && subscriptionId >= 0) {
                SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
            } else {
                SmsManager.getDefault()
            }
            val parts = manager.divideMessage(body)
            if (parts.size <= 1) {
                manager.sendTextMessage(recipient, null, body, null, null)
            } else {
                manager.sendMultipartTextMessage(recipient, null, parts, null, null)
            }
        }
    }

    /** Safe fallback opening the default system SMS composer with pre-filled recipient/text. */
    fun openSystemSmsComposer(context: Context, address: String, body: String = ""): Boolean {
        val clean = sanitizeSmsRecipient(address)
        val uri = Uri.parse("smsto:${Uri.encode(clean)}")
        val intent = Intent(Intent.ACTION_SENDTO, uri).apply {
            if (body.isNotBlank()) putExtra("sms_body", body)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun lookupContact(context: Context, phone: String): Pair<String, Uri?> {
        return runCatching {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(phone)
            )
            context.contentResolver.query(
                uri,
                arrayOf(
                    ContactsContract.PhoneLookup.DISPLAY_NAME,
                    ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI
                ),
                null,
                null,
                null
            )?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0)?.takeIf { it.isNotBlank() } ?: phone
                    val photo = c.getString(1)?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
                    name to photo
                } else {
                    phone to null
                }
            } ?: (phone to null)
        }.getOrElse { phone to null }
    }
}
