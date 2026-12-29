package com.ahmedsameh.realm3dialer

import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.DialogInterface
import android.content.Intent
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.CancellationSignal
import android.provider.ContactsContract
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import java.util.concurrent.ExecutorService

/**
 * Dialog and privacy helper flows extracted from [MainActivity] to keep the
 * main shell readable while preserving framework-View simplicity on API 29.
 */
object MainDialogs {

    fun confirmExternalFolderSelection(activity: Activity, onProceed: () -> Unit) {
        AlertDialog.Builder(activity)
            .setTitle("تنبيه خصوصية: مجلد خارجي")
            .setMessage(
                "التسجيلات داخل مجلد التطبيق الداخلي الافتراضي محمية عن باقي التطبيقات.\n\n" +
                    "اختيار مجلد خارجي عبر نظام الملفات يعني أن الملفات ستُحفظ غير مشفّرة " +
                    "وقد تتمكن تطبيقات أخرى أو أي شخص يمتلك الجهاز من الوصول إليها.\n\n" +
                    "هل تريد المتابعة؟"
            )
            .setPositiveButton("متابعة واختيار مجلد") { _, _ -> onProceed() }
            .setNegativeButton("البقاء على الداخلي", null)
            .show()
    }

    fun authenticateForRecordings(
        activity: Activity,
        credentialRequestCode: Int,
        onUnlocked: () -> Unit,
        onMessage: (String) -> Unit
    ) {
        val keyguard = activity.getSystemService(KeyguardManager::class.java)
        if (keyguard == null || !keyguard.isDeviceSecure) {
            onMessage("لا يوجد قفل شاشة مفعّل على الجهاز؛ فعّل البصمة أو الرقم السري من إعدادات النظام أولًا.")
            return
        }
        try {
            val cancellation = CancellationSignal()
            @Suppress("DEPRECATION")
            val prompt = BiometricPrompt.Builder(activity)
                .setTitle("التسجيلات المحفوظة")
                .setSubtitle("تأكيد الهوية لعرض التسجيلات")
                .setDeviceCredentialAllowed(true)
                .build()
            prompt.authenticate(
                cancellation,
                activity.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(
                        result: BiometricPrompt.AuthenticationResult?
                    ) {
                        activity.runOnUiThread { onUnlocked() }
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        activity.runOnUiThread {
                            if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED ||
                                errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                            ) {
                                onMessage("تم إلغاء فتح قفل التسجيلات.")
                            } else {
                                fallbackCredentialPrompt(activity, credentialRequestCode, onMessage)
                            }
                        }
                    }

                    override fun onAuthenticationFailed() {
                        activity.runOnUiThread {
                            onMessage("لم يتم التحقق، حاول مرة أخرى.")
                        }
                    }
                }
            )
        } catch (_: Exception) {
            fallbackCredentialPrompt(activity, credentialRequestCode, onMessage)
        }
    }

    private fun fallbackCredentialPrompt(
        activity: Activity,
        requestCode: Int,
        onMessage: (String) -> Unit
    ) {
        val keyguard = activity.getSystemService(KeyguardManager::class.java)
        @Suppress("DEPRECATION")
        val intent: Intent? = runCatching {
            keyguard?.createConfirmDeviceCredentialIntent(
                "التسجيلات المحفوظة",
                "أدخل قفل الشاشة لفتح التسجيلات"
            )
        }.getOrNull()
        if (intent != null) {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, requestCode)
        } else {
            onMessage("تعذّر فتح شاشة التحقق من الهوية.")
        }
    }

    fun announceModeLabel(mode: Int): String = when (mode) {
        DialPrefs.ANNOUNCE_HEADSET_ONLY -> "سماعة أو بلوتوث فقط"
        DialPrefs.ANNOUNCE_ALWAYS -> "دائمًا (مفعّل بموافقة صريحة)"
        else -> "متوقف (الأكثر خصوصية)"
    }

    fun showAnnounceCallerDialog(
        activity: Activity,
        prefs: DialPrefs,
        onUpdated: (String) -> Unit
    ) {
        val options = arrayOf(
            "متوقف (موصى به للخصوصية)",
            "سماعة سلكية / بلوتوث فقط",
            "دائمًا عند فتح القفل أو مع السماعة"
        )
        AlertDialog.Builder(activity)
            .setTitle("نطق اسم المتصل")
            .setSingleChoiceItems(options, prefs.announceCallerMode) { dialog, which ->
                dialog.dismiss()
                when (which) {
                    DialPrefs.ANNOUNCE_OFF -> {
                        prefs.announceCallerMode = DialPrefs.ANNOUNCE_OFF
                        CallerAnnouncer.stop()
                        onUpdated("تم إيقاف نطق اسم المتصل.")
                    }
                    DialPrefs.ANNOUNCE_HEADSET_ONLY -> {
                        prefs.announceCallerMode = DialPrefs.ANNOUNCE_HEADSET_ONLY
                        onUpdated("سيُنطق اسم المتصل فقط عند توصيل سماعة أو بلوتوث.")
                    }
                    DialPrefs.ANNOUNCE_ALWAYS -> {
                        AlertDialog.Builder(activity)
                            .setTitle("تحذير الخصوصية")
                            .setMessage(
                                "عند تفعيل هذا الخيار قد يسمع أي شخص قريب اسم أو رقم المتصل " +
                                    "إذا كان الهاتف مفتوح القفل. لن ينطق التطبيق الاسم والهاتف مقفل " +
                                    "إلا مع سماعة أو بلوتوث، ولن ينطقه أثناء «الوضع الهادئ»."
                            )
                            .setPositiveButton("أفهم وأوافق") { _, _ ->
                                prefs.announceCallerMode = DialPrefs.ANNOUNCE_ALWAYS
                                onUpdated("تم تفعيل نطق اسم المتصل (دائمًا بموافقتك).")
                            }
                            .setNegativeButton("إلغاء", null)
                            .show()
                    }
                }
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    fun themeLabel(theme: Int): String = when (theme) {
        DialPrefs.THEME_EMERALD -> "زمردي"
        DialPrefs.THEME_INDIGO -> "نيلي"
        DialPrefs.THEME_AMBER -> "كهرماني"
        else -> "أزرق ياقوتي"
    }

    fun showThemePickerDialog(
        activity: Activity,
        prefs: DialPrefs,
        onThemeSelected: (Int) -> Unit
    ) {
        val labels = arrayOf("أزرق ياقوتي (افتراضي)", "زمردي", "نيلي", "كهرماني")
        AlertDialog.Builder(activity)
            .setTitle("لون التطبيق")
            .setSingleChoiceItems(labels, prefs.accentTheme) { dialog, which ->
                dialog.dismiss()
                if (prefs.accentTheme != which) {
                    prefs.accentTheme = which
                    onThemeSelected(which)
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    fun openAddContact(
        activity: Activity,
        phoneNumber: String? = null,
        onMessage: (String) -> Unit
    ) {
        val clean = phoneNumber?.let { NumberSanitizer.sanitize(it) }?.takeIf { it.isNotBlank() }
        val mimeCandidates = listOf(
            ContactsContract.RawContacts.CONTENT_TYPE,
            ContactsContract.Contacts.CONTENT_TYPE
        )
        for (mime in mimeCandidates) {
            val intent = Intent(ContactsContract.Intents.Insert.ACTION).apply {
                type = mime
                putExtra("finishActivityOnSaveCompleted", true)
                if (clean != null) {
                    putExtra(ContactsContract.Intents.Insert.PHONE, clean)
                }
            }
            try {
                activity.startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
        onMessage("لا يوجد تطبيق جهات اتصال متاح لفتح شاشة الإضافة.")
    }

    fun showRecentActionsDialog(
        activity: Activity,
        row: RecentRow,
        sanitized: String,
        bgExecutor: ExecutorService,
        onCall: () -> Unit,
        onCopy: () -> Unit,
        onSaveContact: (() -> Unit)? = null,
        onBlockChanged: () -> Unit,
        onMessage: (String) -> Unit
    ) {
        val title = row.name?.takeIf { it.isNotBlank() }?.let { "$it ($sanitized)" } ?: sanitized
        val blockLabel = if (row.isBlocked) "إلغاء حظر الرقم" else "حظر الرقم"
        val canSave = row.name.isNullOrBlank() && onSaveContact != null && NumberSanitizer.isDialable(sanitized)
        val actions = mutableListOf<Pair<String, () -> Unit>>(
            "اتصال بالرقم" to onCall,
            "نسخ الرقم" to onCopy
        )
        if (canSave) {
            actions.add("حفظ كجهة اتصال" to { onSaveContact!!.invoke() })
        }
        actions.add(
            blockLabel to {
                bgExecutor.execute {
                    if (!BlockedNumbersHelper.canBlock(activity)) {
                        activity.runOnUiThread {
                            onMessage("يتطلب حظر الأرقام تعيين «نداء» كتطبيق اتصال افتراضي.")
                        }
                        return@execute
                    }
                    val ok = if (row.isBlocked) {
                        BlockedNumbersHelper.unblock(activity, row.number)
                    } else {
                        BlockedNumbersHelper.block(activity, sanitized)
                    }
                    activity.runOnUiThread {
                        if (ok) {
                            onMessage(if (row.isBlocked) "تم إلغاء حظر الرقم." else "تم حظر الرقم.")
                            onBlockChanged()
                        } else {
                            onMessage("تعذّر تحديث حالة الحظر لهذا الرقم.")
                        }
                    }
                }
            }
        )
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which ->
                actions[which].second.invoke()
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    fun showBlockedNumbersDialog(
        activity: Activity,
        bgExecutor: ExecutorService,
        onChanged: () -> Unit,
        onMessage: (String) -> Unit
    ) {
        bgExecutor.execute {
            val allowed = BlockedNumbersHelper.canBlock(activity)
            val blocked = if (allowed) BlockedNumbersHelper.listBlocked(activity) else emptyList()
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (!allowed) {
                    AlertDialog.Builder(activity)
                        .setTitle("الأرقام المحظورة")
                        .setMessage("حظر الأرقام عبر النظام متاح فقط عندما يكون «نداء» هو تطبيق الاتصال الافتراضي.")
                        .setPositiveButton("حسنًا", null)
                        .show()
                    return@runOnUiThread
                }
                if (blocked.isEmpty()) {
                    AlertDialog.Builder(activity)
                        .setTitle("الأرقام المحظورة")
                        .setMessage("لا توجد أرقام محظورة حاليًا. يمكنك الضغط مطولًا على أي رقم في تبويب «الأخيرة» لحَظره.")
                        .setPositiveButton("إضافة رقم") { _, _ ->
                            promptAddBlockedNumber(activity, bgExecutor, onChanged, onMessage)
                        }
                        .setNegativeButton("إغلاق", null)
                        .show()
                } else {
                    AlertDialog.Builder(activity)
                        .setTitle("الأرقام المحظورة (${blocked.size})")
                        .setItems(blocked.toTypedArray()) { _: DialogInterface, which: Int ->
                            val target = blocked[which]
                            AlertDialog.Builder(activity)
                                .setTitle("إلغاء الحظر")
                                .setMessage("هل تريد إلغاء حظر $target؟")
                                .setPositiveButton("إلغاء الحظر") { _, _ ->
                                    bgExecutor.execute {
                                        val ok = BlockedNumbersHelper.unblock(activity, target)
                                        activity.runOnUiThread {
                                            if (ok) {
                                                onMessage("تم إلغاء حظر $target.")
                                                onChanged()
                                            } else {
                                                onMessage("تعذّر إلغاء حظر الرقم.")
                                            }
                                        }
                                    }
                                }
                                .setNegativeButton("رجوع", null)
                                .show()
                        }
                        .setPositiveButton("إضافة رقم") { _, _ ->
                            promptAddBlockedNumber(activity, bgExecutor, onChanged, onMessage)
                        }
                        .setNegativeButton("إغلاق", null)
                        .show()
                }
            }
        }
    }

    private fun promptAddBlockedNumber(
        activity: Activity,
        bgExecutor: ExecutorService,
        onChanged: () -> Unit,
        onMessage: (String) -> Unit
    ) {
        val input = EditText(activity).apply {
            hint = "اكتب رقم الهاتف لحظره"
            inputType = InputType.TYPE_CLASS_PHONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val pad = UiKit.dp(activity, 18)
        val container = LinearLayout(activity).apply {
            setPadding(pad, UiKit.dp(activity, 8), pad, 0)
            addView(input)
        }
        AlertDialog.Builder(activity)
            .setTitle("حظر رقم")
            .setView(container)
            .setPositiveButton("حظر") { _, _ ->
                val raw = NumberSanitizer.sanitize(input.text.toString())
                if (!NumberSanitizer.isDialable(raw)) {
                    onMessage("اكتب رقمًا صحيحًا أولًا.")
                    return@setPositiveButton
                }
                bgExecutor.execute {
                    val ok = BlockedNumbersHelper.block(activity, raw)
                    activity.runOnUiThread {
                        if (ok) {
                            onMessage("تم حظر $raw.")
                            onChanged()
                        } else {
                            onMessage("تعذّر حظر الرقم.")
                        }
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    fun writeBackupToUri(activity: Activity, uri: Uri, prefs: DialPrefs): Boolean = try {
        val data = SettingsBackup.serialize(prefs.exportMap())
        activity.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
            it.write(data)
        } != null
    } catch (_: Exception) {
        false
    }

    fun readBackupFromUri(activity: Activity, uri: Uri, prefs: DialPrefs): Boolean = try {
        val limit = SettingsBackup.MAX_BACKUP_BYTES + 1
        val text = activity.contentResolver.openInputStream(uri)?.use { stream ->
            val reader = stream.bufferedReader(Charsets.UTF_8)
            val buffer = CharArray(1024)
            val sb = StringBuilder()
            while (sb.length < limit) {
                val read = reader.read(buffer, 0, minOf(buffer.size, limit - sb.length))
                if (read <= 0) break
                sb.append(buffer, 0, read)
            }
            if (sb.length >= limit) return false
            sb.toString()
        } ?: return false
        val map = SettingsBackup.parse(text) ?: return false
        prefs.importMap(map)
        true
    } catch (_: Exception) {
        false
    }
}
