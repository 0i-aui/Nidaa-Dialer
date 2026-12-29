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

    fun showGroupedCallsDialog(
        activity: Activity,
        grouped: RecentRow,
        sanitized: String,
        onCall: () -> Unit,
        onOpenActions: () -> Unit
    ) {
        val display = grouped.name?.takeIf { it.isNotBlank() } ?: sanitized.ifBlank { "رقم مخفي" }
        val calls = grouped.groupedCalls.ifEmpty { listOf(grouped) }
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
            val pad = UiKit.dp(activity, 18)
            setPadding(pad, UiKit.dp(activity, 10), pad, UiKit.dp(activity, 6))
        }
        val listWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
        }
        calls.forEachIndexed { idx, call ->
            if (idx > 0) {
                listWrap.addView(
                    android.view.View(activity).apply {
                        setBackgroundColor(activity.getColor(R.color.stroke_subtle))
                    },
                    LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        1
                    ).apply {
                        topMargin = UiKit.dp(activity, 6)
                        bottomMargin = UiKit.dp(activity, 6)
                    }
                )
            }
            val typeLabel = when (call.type) {
                android.provider.CallLog.Calls.INCOMING_TYPE -> "واردة"
                android.provider.CallLog.Calls.OUTGOING_TYPE -> "صادرة"
                android.provider.CallLog.Calls.MISSED_TYPE -> "فائتة"
                android.provider.CallLog.Calls.REJECTED_TYPE -> "مرفوضة"
                android.provider.CallLog.Calls.BLOCKED_TYPE -> "محظورة"
                else -> "مكالمة"
            }
            val tint = when (call.type) {
                android.provider.CallLog.Calls.OUTGOING_TYPE -> activity.getColor(R.color.call_green)
                android.provider.CallLog.Calls.MISSED_TYPE -> activity.getColor(R.color.call_red)
                android.provider.CallLog.Calls.REJECTED_TYPE, android.provider.CallLog.Calls.BLOCKED_TYPE ->
                    activity.getColor(R.color.warning_amber)
                else -> UiKit.themedColor(activity, R.color.accent)
            }
            val line = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, UiKit.dp(activity, 4), 0, UiKit.dp(activity, 4))
            }
            line.addView(
                android.widget.TextView(activity).apply {
                    text = typeLabel
                    textSize = 13.5f
                    typeface = UiKit.arabic(activity, bold = true)
                    setTextColor(tint)
                },
                LinearLayout.LayoutParams(
                    UiKit.dp(activity, 68),
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            val details = buildString {
                append(UiKit.relativeTimeLabel(call.dateMillis))
                if (call.durationSeconds > 0) {
                    append(" • ")
                    append(CallDuration.format(call.durationSeconds * 1000L))
                }
                call.simLabel?.takeIf { it.isNotBlank() }?.let {
                    append(" • ")
                    append(it)
                }
            }
            line.addView(
                android.widget.TextView(activity).apply {
                    text = details
                    textSize = 13f
                    typeface = UiKit.arabic(activity, bold = false)
                    setTextColor(activity.getColor(R.color.on_surface_variant))
                },
                LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            listWrap.addView(line)
        }
        val scroll = android.widget.ScrollView(activity).apply { addView(listWrap) }
        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                UiKit.dp(activity, minOf(280, maxOf(100, calls.size * 44)))
            )
        )
        AlertDialog.Builder(activity)
            .setTitle("$display (${calls.size} مكالمات)")
            .setView(root)
            .setPositiveButton("اتصال") { _, _ -> onCall() }
            .setNeutralButton("خيارات") { _, _ -> onOpenActions() }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    fun showSpeedDialManagerDialog(
        activity: Activity,
        store: DailyCallStore,
        contacts: List<ContactRow>,
        onCall: (String) -> Unit,
        onChanged: () -> Unit,
        onMessage: (String) -> Unit
    ) {
        lateinit var dialog: AlertDialog
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
            val pad = UiKit.dp(activity, 16)
            setPadding(pad, UiKit.dp(activity, 8), pad, UiKit.dp(activity, 6))
        }
        root.addView(
            android.widget.TextView(activity).apply {
                text = "اضغط مطوّلًا على أي رقم من 2 إلى 9 في لوحة المفاتيح للاتصال السريع."
                textSize = 12.5f
                typeface = UiKit.arabic(activity, bold = false)
                setTextColor(activity.getColor(R.color.on_surface_variant))
            },
            LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiKit.dp(activity, 8) }
        )
        val rowsWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
        }

        fun rebuildRows() {
            rowsWrap.removeAllViews()
            DailyCallStore.SPEED_DIAL_DIGITS.forEachIndexed { idx, digit ->
                val entry = store.getSpeedDial(digit)
                if (idx > 0) {
                    rowsWrap.addView(
                        android.view.View(activity).apply {
                            setBackgroundColor(activity.getColor(R.color.stroke_subtle))
                        },
                        LinearLayout.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            1
                        )
                    )
                }
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    minimumHeight = UiKit.dp(activity, 56)
                    background = UiKit.rippleRect(
                        activity,
                        0x00000000,
                        12f,
                        UiKit.themedColor(activity, R.color.accent_ripple)
                    )
                    setPadding(UiKit.dp(activity, 6), UiKit.dp(activity, 6), UiKit.dp(activity, 6), UiKit.dp(activity, 6))
                    setOnClickListener {
                        showAssignSpeedDialDialog(
                            activity,
                            digit,
                            store,
                            contacts,
                            onUpdated = {
                                rebuildRows()
                                onChanged()
                            },
                            onMessage = onMessage
                        )
                    }
                }
                row.addView(
                    android.widget.TextView(activity).apply {
                        text = digit
                        textSize = 18f
                        gravity = android.view.Gravity.CENTER
                        typeface = UiKit.numeric(activity, bold = true)
                        setTextColor(UiKit.themedColor(activity, R.color.accent))
                        background = UiKit.oval(activity, UiKit.themedColor(activity, R.color.accent_container))
                    },
                    LinearLayout.LayoutParams(UiKit.dp(activity, 38), UiKit.dp(activity, 38)).apply {
                        marginEnd = UiKit.dp(activity, 12)
                    }
                )
                val info = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
                }
                info.addView(
                    android.widget.TextView(activity).apply {
                        text = entry?.name ?: "غير معيّن — اضغط للإضافة"
                        textSize = 14.5f
                        typeface = UiKit.arabic(activity, bold = entry != null)
                        setTextColor(
                            activity.getColor(
                                if (entry != null) R.color.on_surface else R.color.on_surface_variant
                            )
                        )
                    }
                )
                if (entry != null) {
                    info.addView(
                        android.widget.TextView(activity).apply {
                            text = entry.number
                            textSize = 12.5f
                            textDirection = android.view.View.TEXT_DIRECTION_LTR
                            typeface = UiKit.numeric(activity, bold = false)
                            setTextColor(activity.getColor(R.color.on_surface_variant))
                        }
                    )
                }
                row.addView(info, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (entry != null) {
                    row.addView(
                        android.widget.ImageButton(activity).apply {
                            minimumWidth = UiKit.dp(activity, 48)
                            minimumHeight = UiKit.dp(activity, 48)
                            contentDescription = "اتصال سريع بالرقم $digit"
                            setImageDrawable(
                                UiKit.tintedIcon(activity, R.drawable.ic_phone, activity.getColor(R.color.call_green), 18)
                            )
                            background = UiKit.rippleOval(activity, 0x00000000, activity.getColor(R.color.call_green_container))
                            setOnClickListener {
                                dialog.dismiss()
                                onCall(entry.number)
                            }
                        },
                        LinearLayout.LayoutParams(UiKit.dp(activity, 48), UiKit.dp(activity, 48))
                    )
                    row.addView(
                        android.widget.ImageButton(activity).apply {
                            minimumWidth = UiKit.dp(activity, 48)
                            minimumHeight = UiKit.dp(activity, 48)
                            contentDescription = "إزالة الرقم السريع $digit"
                            setImageDrawable(
                                UiKit.tintedIcon(activity, R.drawable.ic_close, activity.getColor(R.color.call_red), 18)
                            )
                            background = UiKit.rippleOval(activity, 0x00000000, activity.getColor(R.color.call_red_container))
                            setOnClickListener {
                                store.clearSpeedDial(digit)
                                rebuildRows()
                                onChanged()
                                onMessage("تم مسح الاختصار من رقم $digit.")
                            }
                        },
                        LinearLayout.LayoutParams(UiKit.dp(activity, 48), UiKit.dp(activity, 48))
                    )
                }
                rowsWrap.addView(row)
            }
        }

        rebuildRows()
        root.addView(
            android.widget.ScrollView(activity).apply { addView(rowsWrap) },
            LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                UiKit.dp(activity, 340)
            )
        )
        dialog = AlertDialog.Builder(activity)
            .setTitle("الاتصال السريع (2 - 9)")
            .setView(root)
            .setNegativeButton("إغلاق", null)
            .show()
    }

    fun showAssignSpeedDialDialog(
        activity: Activity,
        digit: String,
        store: DailyCallStore,
        contacts: List<ContactRow>,
        onUpdated: () -> Unit,
        onMessage: (String) -> Unit
    ) {
        val options = mutableListOf<String>()
        if (contacts.isNotEmpty()) options.add("اختيار من جهات الاتصال")
        options.add("إدخال رقم يدويًا")
        if (store.getSpeedDial(digit) != null) options.add("إزالة التعيين")
        AlertDialog.Builder(activity)
            .setTitle("اتصال سريع — رقم $digit")
            .setItems(options.toTypedArray()) { _, which ->
                when (options[which]) {
                    "اختيار من جهات الاتصال" -> {
                        val labels = contacts.map { "${it.name} (${it.number})" }.toTypedArray()
                        AlertDialog.Builder(activity)
                            .setTitle("اختر جهة اتصال للرقم $digit")
                            .setItems(labels) { _, idx ->
                                val picked = contacts[idx]
                                if (store.setSpeedDial(digit, picked.name, picked.number)) {
                                    onMessage("تم تعيين ${picked.name} للاتصال السريع رقم $digit.")
                                    onUpdated()
                                }
                            }
                            .setNegativeButton("إلغاء", null)
                            .show()
                    }
                    "إدخال رقم يدويًا" -> {
                        val nameInput = EditText(activity).apply {
                            hint = "الاسم (اختياري)"
                            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PERSON_NAME
                        }
                        val numInput = EditText(activity).apply {
                            hint = "رقم الهاتف"
                            inputType = InputType.TYPE_CLASS_PHONE
                        }
                        val pad = UiKit.dp(activity, 18)
                        val box = LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
                            setPadding(pad, UiKit.dp(activity, 8), pad, 0)
                            addView(nameInput)
                            addView(
                                numInput,
                                LinearLayout.LayoutParams(
                                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                                ).apply { topMargin = UiKit.dp(activity, 8) }
                            )
                        }
                        AlertDialog.Builder(activity)
                            .setTitle("تعيين الرقم السريع $digit")
                            .setView(box)
                            .setPositiveButton("حفظ") { _, _ ->
                                val num = numInput.text.toString()
                                val name = nameInput.text.toString()
                                if (store.setSpeedDial(digit, name, num)) {
                                    onMessage("تم حفظ الاختصار على رقم $digit.")
                                    onUpdated()
                                } else {
                                    onMessage("اكتب رقمًا صحيحًا أولًا.")
                                }
                            }
                            .setNegativeButton("إلغاء", null)
                            .show()
                    }
                    "إزالة التعيين" -> {
                        store.clearSpeedDial(digit)
                        onMessage("تم مسح الاختصار من رقم $digit.")
                        onUpdated()
                    }
                }
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    fun showSpeedDialSlotPickerForContact(
        activity: Activity,
        store: DailyCallStore,
        name: String,
        number: String,
        onUpdated: () -> Unit,
        onMessage: (String) -> Unit
    ) {
        val currentDigit = store.findSpeedDialDigitForNumber(number)
        val labels = DailyCallStore.SPEED_DIAL_DIGITS.map { d ->
            val existing = store.getSpeedDial(d)
            when {
                d == currentDigit -> "رقم $d (معيّن حاليًا لهذا الاسم)"
                existing != null -> "رقم $d (${existing.name})"
                else -> "رقم $d (فارغ)"
            }
        }.toTypedArray()
        val builder = AlertDialog.Builder(activity)
            .setTitle("تعيين اتصال سريع لـ $name")
            .setItems(labels) { _, idx ->
                val digit = DailyCallStore.SPEED_DIAL_DIGITS[idx]
                if (store.setSpeedDial(digit, name, number)) {
                    onMessage("تم تعيين $name للاتصال السريع رقم $digit (ضغط مطوّل).")
                    onUpdated()
                }
            }
            .setNegativeButton("إلغاء", null)
        if (currentDigit != null) {
            builder.setNeutralButton("إزالة من $currentDigit") { _, _ ->
                store.clearSpeedDial(currentDigit)
                onMessage("تمت إزالة الاتصال السريع من رقم $currentDigit.")
                onUpdated()
            }
        }
        builder.show()
    }

    fun showNoteAndTagsDialog(
        activity: Activity,
        title: String,
        current: DailyCallStore.NoteEntry?,
        onSave: (note: String, tags: List<String>) -> Unit
    ) {
        val selectedTags = linkedSetOf<String>()
        current?.tags?.forEach { selectedTags.add(it) }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
            val pad = UiKit.dp(activity, 16)
            setPadding(pad, UiKit.dp(activity, 8), pad, UiKit.dp(activity, 4))
        }
        root.addView(
            android.widget.TextView(activity).apply {
                text = "الوسوم السريعة"
                textSize = 12.5f
                typeface = UiKit.arabic(activity, bold = true)
                setTextColor(activity.getColor(R.color.on_surface_variant))
            },
            LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiKit.dp(activity, 6) }
        )

        val chipRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
        }
        val allTagOptions = (DailyCallStore.PRESET_TAGS + selectedTags).distinct()
        allTagOptions.forEach { tag ->
            val chip = android.widget.TextView(activity).apply {
                text = "#$tag"
                textSize = 12.5f
                minimumHeight = UiKit.dp(activity, 40)
                gravity = android.view.Gravity.CENTER
                setPadding(UiKit.dp(activity, 12), UiKit.dp(activity, 6), UiKit.dp(activity, 12), UiKit.dp(activity, 6))
                fun style(active: Boolean) {
                    typeface = UiKit.arabic(activity, bold = active)
                    setTextColor(
                        if (active) UiKit.themedColor(activity, R.color.accent)
                        else activity.getColor(R.color.on_surface_variant)
                    )
                    background = UiKit.rounded(
                        activity,
                        if (active) UiKit.themedColor(activity, R.color.accent_container)
                        else activity.getColor(R.color.surface_variant),
                        16f,
                        if (active) UiKit.themedColor(activity, R.color.accent)
                        else activity.getColor(R.color.stroke_subtle),
                        1f
                    )
                }
                style(tag in selectedTags)
                setOnClickListener {
                    if (tag in selectedTags) selectedTags.remove(tag) else selectedTags.add(tag)
                    style(tag in selectedTags)
                }
            }
            chipRow.addView(
                chip,
                LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = UiKit.dp(activity, 8) }
            )
        }
        root.addView(
            android.widget.HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
                addView(chipRow)
            },
            LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiKit.dp(activity, 10) }
        )

        val customTagInput = EditText(activity).apply {
            hint = "وسم إضافي (اختياري)"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
        }
        root.addView(
            customTagInput,
            LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiKit.dp(activity, 8) }
        )

        val noteInput = EditText(activity).apply {
            hint = "اكتب ملاحظة محلية محفوظة على جهازك فقط..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            maxLines = 6
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            setText(current?.note.orEmpty())
        }
        root.addView(noteInput)

        val builder = AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(root)
            .setPositiveButton("حفظ") { _, _ ->
                val extra = customTagInput.text.toString()
                    .split(',', '،', '#')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                selectedTags.addAll(extra)
                onSave(noteInput.text.toString(), selectedTags.toList())
            }
            .setNegativeButton("إلغاء", null)
        if (current != null && !current.isEmpty) {
            builder.setNeutralButton("مسح الكل") { _, _ ->
                onSave("", emptyList())
            }
        }
        builder.show()
    }

    fun showBlockedNumbersDialog(
        activity: Activity,
        bgExecutor: ExecutorService,
        onChanged: () -> Unit,
        onMessage: (String) -> Unit,
        recentCandidates: List<Pair<String, String?>> = emptyList(),
        contactNames: Map<String, String> = emptyMap()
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

                lateinit var dialog: AlertDialog
                val currentBlocked = blocked.toMutableList()
                val root = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
                    val pad = UiKit.dp(activity, 16)
                    setPadding(pad, UiKit.dp(activity, 8), pad, UiKit.dp(activity, 6))
                }

                val quickRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
                }
                val addManualBtn = android.widget.Button(activity).apply {
                    text = "إضافة رقم"
                    isAllCaps = false
                    textSize = 13f
                    typeface = UiKit.arabic(activity, bold = true)
                    setTextColor(UiKit.themedColor(activity, R.color.accent))
                    background = UiKit.rippleRect(
                        activity,
                        UiKit.themedColor(activity, R.color.accent_container),
                        16f,
                        UiKit.themedColor(activity, R.color.accent_ripple)
                    )
                    setOnClickListener {
                        dialog.dismiss()
                        promptAddBlockedNumber(activity, bgExecutor, onChanged, onMessage)
                    }
                }
                quickRow.addView(
                    addManualBtn,
                    LinearLayout.LayoutParams(0, UiKit.dp(activity, 44), 1f).apply {
                        marginEnd = UiKit.dp(activity, 6)
                    }
                )
                val pickRecentBtn = android.widget.Button(activity).apply {
                    text = "من السجل"
                    isAllCaps = false
                    textSize = 13f
                    typeface = UiKit.arabic(activity, bold = true)
                    setTextColor(activity.getColor(R.color.on_surface))
                    background = UiKit.rippleRect(
                        activity,
                        activity.getColor(R.color.surface_variant),
                        16f,
                        UiKit.themedColor(activity, R.color.accent_ripple)
                    )
                    setOnClickListener {
                        dialog.dismiss()
                        promptBlockFromRecents(
                            activity,
                            recentCandidates,
                            currentBlocked.toSet(),
                            bgExecutor,
                            onChanged,
                            onMessage
                        )
                    }
                }
                quickRow.addView(
                    pickRecentBtn,
                    LinearLayout.LayoutParams(0, UiKit.dp(activity, 44), 1f).apply {
                        marginStart = UiKit.dp(activity, 6)
                    }
                )
                root.addView(
                    quickRow,
                    LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = UiKit.dp(activity, 10) }
                )

                val filterInput = EditText(activity).apply {
                    hint = "بحث في المحظورين..."
                    inputType = InputType.TYPE_CLASS_TEXT
                    setSingleLine(true)
                    visibility = if (currentBlocked.size > 3) android.view.View.VISIBLE else android.view.View.GONE
                }
                root.addView(filterInput)

                val listWrap = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
                }
                fun rebuildList(query: String = "") {
                    listWrap.removeAllViews()
                    val q = query.trim().lowercase()
                    val visible = if (q.isEmpty()) currentBlocked else currentBlocked.filter { num ->
                        val name = contactNames[DailyCallStore.normalizeKey(num)].orEmpty()
                        num.contains(q) || name.lowercase().contains(q)
                    }
                    if (visible.isEmpty()) {
                        listWrap.addView(
                            android.widget.TextView(activity).apply {
                                text = if (currentBlocked.isEmpty()) {
                                    "لا توجد أرقام محظورة حاليًا."
                                } else {
                                    "لا توجد نتائج مطابقة للبحث."
                                }
                                textSize = 13.5f
                                typeface = UiKit.arabic(activity, bold = false)
                                gravity = android.view.Gravity.CENTER
                                setTextColor(activity.getColor(R.color.on_surface_variant))
                                setPadding(0, UiKit.dp(activity, 20), 0, UiKit.dp(activity, 20))
                            }
                        )
                        return
                    }
                    visible.forEachIndexed { idx, target ->
                        if (idx > 0) {
                            listWrap.addView(
                                android.view.View(activity).apply {
                                    setBackgroundColor(activity.getColor(R.color.stroke_subtle))
                                },
                                LinearLayout.LayoutParams(
                                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                    1
                                )
                            )
                        }
                        val resolvedName = contactNames[DailyCallStore.normalizeKey(target)]
                        val row = LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
                            gravity = android.view.Gravity.CENTER_VERTICAL
                            minimumHeight = UiKit.dp(activity, 54)
                            setPadding(UiKit.dp(activity, 4), UiKit.dp(activity, 4), UiKit.dp(activity, 4), UiKit.dp(activity, 4))
                        }
                        val texts = LinearLayout(activity).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
                        }
                        if (!resolvedName.isNullOrBlank()) {
                            texts.addView(
                                android.widget.TextView(activity).apply {
                                    text = resolvedName
                                    textSize = 14.5f
                                    typeface = UiKit.arabic(activity, bold = true)
                                    setTextColor(activity.getColor(R.color.on_surface))
                                }
                            )
                        }
                        texts.addView(
                            android.widget.TextView(activity).apply {
                                text = target
                                textSize = if (resolvedName.isNullOrBlank()) 15f else 12.5f
                                textDirection = android.view.View.TEXT_DIRECTION_LTR
                                typeface = UiKit.numeric(activity, bold = resolvedName.isNullOrBlank())
                                setTextColor(
                                    activity.getColor(
                                        if (resolvedName.isNullOrBlank()) R.color.on_surface
                                        else R.color.on_surface_variant
                                    )
                                )
                            }
                        )
                        row.addView(texts, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        row.addView(
                            android.widget.ImageButton(activity).apply {
                                minimumWidth = UiKit.dp(activity, 48)
                                minimumHeight = UiKit.dp(activity, 48)
                                contentDescription = "إلغاء حظر $target"
                                setImageDrawable(
                                    UiKit.tintedIcon(activity, R.drawable.ic_close, activity.getColor(R.color.call_green), 18)
                                )
                                background = UiKit.rippleOval(
                                    activity,
                                    activity.getColor(R.color.call_green_container),
                                    activity.getColor(R.color.call_green)
                                )
                                setOnClickListener {
                                    bgExecutor.execute {
                                        val ok = BlockedNumbersHelper.unblock(activity, target)
                                        activity.runOnUiThread {
                                            if (ok) {
                                                currentBlocked.remove(target)
                                                dialog.setTitle("الأرقام المحظورة (${currentBlocked.size})")
                                                filterInput.visibility =
                                                    if (currentBlocked.size > 3) android.view.View.VISIBLE else android.view.View.GONE
                                                rebuildList(filterInput.text.toString())
                                                onMessage("تم إلغاء حظر $target.")
                                                onChanged()
                                            } else {
                                                onMessage("تعذّر إلغاء حظر الرقم.")
                                            }
                                        }
                                    }
                                }
                            },
                            LinearLayout.LayoutParams(UiKit.dp(activity, 48), UiKit.dp(activity, 48))
                        )
                        listWrap.addView(row)
                    }
                }
                filterInput.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(s: android.text.Editable?) {
                        rebuildList(s?.toString().orEmpty())
                    }
                })
                rebuildList()
                root.addView(
                    android.widget.ScrollView(activity).apply { addView(listWrap) },
                    LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        UiKit.dp(activity, minOf(300, maxOf(100, currentBlocked.size * 58)))
                    )
                )
                dialog = AlertDialog.Builder(activity)
                    .setTitle(
                        if (currentBlocked.isEmpty()) "الأرقام المحظورة"
                        else "الأرقام المحظورة (${currentBlocked.size})"
                    )
                    .setView(root)
                    .setNegativeButton("إغلاق", null)
                    .show()
            }
        }
    }

    private fun promptBlockFromRecents(
        activity: Activity,
        candidates: List<Pair<String, String?>>,
        alreadyBlocked: Set<String>,
        bgExecutor: ExecutorService,
        onChanged: () -> Unit,
        onMessage: (String) -> Unit
    ) {
        val blockedNorm = alreadyBlocked.map { DailyCallStore.normalizeKey(it) }.toSet()
        val unique = candidates
            .map { NumberSanitizer.sanitize(it.first) to it.second }
            .filter { (num, _) ->
                NumberSanitizer.isDialable(num) && DailyCallStore.normalizeKey(num) !in blockedNorm
            }
            .distinctBy { DailyCallStore.normalizeKey(it.first) }
            .take(30)
        if (unique.isEmpty()) {
            onMessage("لا توجد أرقام إضافية في السجل لحظرها.")
            return
        }
        val labels = unique.map { (num, name) ->
            if (!name.isNullOrBlank()) "$name ($num)" else num
        }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle("اختر رقمًا من السجل لحظره")
            .setItems(labels) { _, idx ->
                val target = unique[idx].first
                bgExecutor.execute {
                    val ok = BlockedNumbersHelper.block(activity, target)
                    activity.runOnUiThread {
                        if (ok) {
                            onMessage("تم حظر $target.")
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
