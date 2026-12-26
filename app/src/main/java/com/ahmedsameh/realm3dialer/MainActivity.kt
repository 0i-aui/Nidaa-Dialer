package com.ahmedsameh.realm3dialer

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.app.role.RoleManager
import android.telecom.InCallService
import android.telecom.TelecomManager
import android.widget.Button
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView

/**
 * Dialpad + MVP settings: explicit Arabic RTL screens after Cue's UI
 * review (Pachat seq 287) and Muse's seq 288 batch, pending Instinct's
 * quick re-review of that diff. No recording UI exists in this revision.
 */
class MainActivity : Activity() {

    private lateinit var prefs: DialPrefs
    private lateinit var numberInput: EditText
    private lateinit var defaultDialerStatus: TextView
    private lateinit var roleDiagnosticStatus: TextView
    private lateinit var permissionsStatus: TextView
    private lateinit var proximityStatus: TextView
    private lateinit var messageStatus: TextView
    private lateinit var proximitySwitch: Switch

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        CallSession.bind(this)
        prefs = DialPrefs(this)

        numberInput = findViewById(R.id.number_input)
        defaultDialerStatus = findViewById(R.id.default_dialer_status)
        roleDiagnosticStatus = findViewById(R.id.role_diagnostic_status)
        permissionsStatus = findViewById(R.id.permissions_status)
        proximityStatus = findViewById(R.id.proximity_status)
        messageStatus = findViewById(R.id.message_status)
        proximitySwitch = findViewById(R.id.proximity_switch)

        val dialKeys = listOf(
            R.id.key_1 to "1", R.id.key_2 to "2", R.id.key_3 to "3",
            R.id.key_4 to "4", R.id.key_5 to "5", R.id.key_6 to "6",
            R.id.key_7 to "7", R.id.key_8 to "8", R.id.key_9 to "9",
            R.id.key_star to "*", R.id.key_0 to "0", R.id.key_hash to "#"
        )
        dialKeys.forEach { (id, digit) ->
            findViewById<Button>(id).setOnClickListener { appendDigit(digit) }
        }
        findViewById<Button>(R.id.backspace_button).setOnClickListener {
            val text = numberInput.text.toString()
            if (text.isNotEmpty()) numberInput.setText(text.dropLast(1))
            numberInput.setSelection(numberInput.text.length)
        }
        findViewById<Button>(R.id.call_button).setOnClickListener {
            val sanitized = NumberSanitizer.sanitize(numberInput.text.toString())
            messageStatus.text = if (NumberSanitizer.isDialable(sanitized)) {
                TelecomHelper.placeCall(this, sanitized)
            } else {
                "اكتب رقمًا أولًا ثم اضغط اتصال."
            }
        }
        findViewById<Button>(R.id.request_default_button).setOnClickListener {
            requestDefaultDialer()
        }
        findViewById<Button>(R.id.request_permissions_button).setOnClickListener {
            requestRuntimePermissions()
        }
        proximitySwitch.setOnCheckedChangeListener { _, checked ->
            prefs.disableProximityScreenOff = checked
            CallSession.applyProximityForCurrentCall(this)
            refreshAll()
        }
        proximitySwitch.isChecked = prefs.disableProximityScreenOff
        // Recording has no UI and no code in this revision (Pachat seq 288):
        // clear any legacy toggle-on preference so nothing can auto-start it.
        prefs.experimentalRecordingEnabled = false

        // ACTION_DIAL / tel: intents prefill the pad instead of calling directly.
        intent?.data?.schemeSpecificPart?.let { incoming ->
            numberInput.setText(NumberSanitizer.sanitize(incoming))
        }
        refreshAll()
        // Visible-from-launch diagnostic (Pachat seq 311/314): the old
        // failure texts went to messageStatus below the dialpad, so a
        // failed ROLE_DIALER request looked completely silent on device.
        setRoleDiagnostic(
            if (TelecomHelper.isDefaultDialer(this)) {
                "التطبيق هو تطبيق الاتصال الافتراضي ✅"
            } else {
                "التطبيق ليس افتراضيًا بعد. اضغط زر التعيين بالأعلى، وانسخ أي نص يظهر هنا لو حصل فشل."
            } + "\n" + roleSnapshot("تشخيص الجهاز والدور:")
        )
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
    }

    @Deprecated("Legacy result API is used deliberately with framework Activities")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_ROLE || requestCode == REQUEST_ROLE_FALLBACK) {
            val source = if (requestCode == REQUEST_ROLE) {
                "طلب ROLE_DIALER من النظام"
            } else {
                "إعدادات التطبيقات الافتراضية"
            }
            val resultName = when (resultCode) {
                Activity.RESULT_OK -> "RESULT_OK (-1)"
                Activity.RESULT_CANCELED -> "RESULT_CANCELED (0)"
                else -> "resultCode=$resultCode"
            }
            val held = TelecomHelper.isDefaultDialer(this)
            val text = if (held) {
                "تم تعيين التطبيق كتطبيق اتصال افتراضي ✅\n" +
                    "رجع من $source بـ$resultName.\n" +
                    roleSnapshot("التشخيص بعد الرجوع:")
            } else {
                "لم يُعيَّن التطبيق كافتراضي بعد.\n" +
                    "رجع من $source بـ$resultName من غير ما دور الاتصال يتسجل. " +
                    "هذا النص كان يضيع أسفل الشاشة قبل الإصلاح (Pachat seq 311/314)؛ " +
                    "الآن يظهر هنا تحت الزر مباشرة — انسخه وابعه في Pachat لو تكرر.\n" +
                    roleSnapshot("التشخيص بعد الرجوع:")
            }
            setRoleDiagnostic(text)
            refreshAll()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERMISSIONS) {
            messageStatus.text = "تم تحديث حالة الصلاحيات بالأسفل."
            refreshAll()
        }
    }

    private fun appendDigit(digit: String) {
        numberInput.append(digit)
        numberInput.setSelection(numberInput.text.length)
    }

    /**
     * Writes role-request outcomes to the banner directly under the
     * "set as default" button (top of the screen), mirroring to the
     * bottom messageStatus. Before this fix (Pachat seq 311/314) every
     * branch wrote only to messageStatus far below the dialpad, so on
     * device a failed/cancelled RoleManager request looked silent:
     * no early return happens unless already held, but the success,
     * cancellation and exception texts were all off-screen.
     */
    private fun setRoleDiagnostic(text: String) {
        if (::roleDiagnosticStatus.isInitialized) {
            roleDiagnosticStatus.text = text
        }
        if (::messageStatus.isInitialized) {
            messageStatus.text = text
        }
        // No Logcat here (Pachat seq 322): the full snapshot includes
        // device model/build, so it stays on-screen only and the user
        // copies it voluntarily; nothing is written to logs automatically.
    }

    private fun roleSnapshot(label: String): String {
        val roleManager = getSystemService(RoleManager::class.java)
        val telecomManager = getSystemService(TelecomManager::class.java)
        fun safe(block: () -> Any?): String = try {
            block().toString()
        } catch (e: Exception) {
            "خطأ ${e.javaClass.simpleName}: ${e.message}"
        }
        val dialHandlers = safe {
            val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:123"))
            packageManager
                .queryIntentActivities(dialIntent, PackageManager.MATCH_DEFAULT_ONLY)
                .count { it.activityInfo.packageName == packageName }
        }
        // Bare ACTION_DIAL (no data/empty scheme): the first required
        // component DefaultDialerManager looks up. Counting only the tel
        // variant hid the missing filter behind a reassuring 1/1
        // (Pachat seq 342/344).
        val bareDialHandlers = safe {
            val bareDialIntent = Intent(Intent.ACTION_DIAL)
            packageManager
                .queryIntentActivities(bareDialIntent, PackageManager.MATCH_DEFAULT_ONLY)
                .count { it.activityInfo.packageName == packageName }
        }
        val inCallServices = safe {
            packageManager
                .queryIntentServices(
                    Intent(InCallService.SERVICE_INTERFACE), 0
                )
                .count { it.serviceInfo.packageName == packageName }
        }
        val version = safe {
            val info = packageManager.getPackageInfo(packageName, 0)
            "${info.versionName} (${info.longVersionCode})"
        }
        return label +
            "\nAndroid: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})" +
            " | ${Build.MANUFACTURER} ${Build.MODEL} | incremental ${Build.VERSION.INCREMENTAL}" +
            "\nنسخة التطبيق: $version | الحزمة: $packageName" +
            "\nRoleManager: ${if (roleManager == null) "غير متاح (null)" else "متاح"}" +
            " | isRoleAvailable(ROLE_DIALER)=" +
            (if (roleManager == null) "—" else safe { roleManager.isRoleAvailable(RoleManager.ROLE_DIALER) }) +
            " | isRoleHeld=" +
            (if (roleManager == null) "—" else safe { roleManager.isRoleHeld(RoleManager.ROLE_DIALER) }) +
            "\ndefaultDialerPackage=" + safe { telecomManager?.defaultDialerPackage } +
            "\nأهلية ظاهرة عند التطبيق: معالجات ACTION_DIAL من غير رقم لنا=$bareDialHandlers" +
            "، ACTION_DIAL/tel لنا=$dialHandlers" +
            "، خدمات InCallService لنا=$inCallServices"
    }

    private fun tryOpenDefaultAppsSettings(baseText: String, reason: String) {
        val candidates = listOf(
            "ACTION_CHANGE_DEFAULT_DIALER" to Intent(
                TelecomManager.ACTION_CHANGE_DEFAULT_DIALER
            ).apply {
                putExtra(
                    TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME,
                    packageName
                )
            },
            "ACTION_MANAGE_DEFAULT_APPS_SETTINGS" to Intent(
                Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS
            )
        )
        val failures = mutableListOf<String>()
        for ((label, intent) in candidates) {
            val resolved = try {
                intent.resolveActivity(packageManager)
            } catch (e: Exception) {
                failures += "$label: resolve رمى ${e.javaClass.simpleName}: ${e.message}"
                continue
            }
            if (resolved == null) {
                failures += "$label: resolve=null"
                continue
            }
            try {
                setRoleDiagnostic(
                    baseText + "\nفتحنا $label كمسار بديل ($reason)؛ " +
                        "يُحلّ إلى ${resolved.flattenToShortString()}. " +
                        "اختار «متصل» من قائمة تطبيق الاتصال لو ظهرت هناك، " +
                        "وانسخ النص اللي هيرجع هنا."
                )
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQUEST_ROLE_FALLBACK)
                return
            } catch (e: Exception) {
                failures += "$label: start فشل ${e.javaClass.simpleName}: ${e.message}"
            }
        }
        setRoleDiagnostic(
            baseText + "\nفشل فتح كل المسارات لتعيين الافتراضي ($reason):\n" +
                failures.joinToString("\n") +
                "\nانسخ هذا النص وابعه في Pachat."
        )
    }

    private fun requestDefaultDialer() {
        if (TelecomHelper.isDefaultDialer(this)) {
            setRoleDiagnostic(
                "التطبيق هو تطبيق الاتصال الافتراضي أصلًا.\n" +
                    roleSnapshot("التشخيص:")
            )
            refreshAll()
            return
        }
        val before = roleSnapshot("قبل طلب ROLE_DIALER:")
        setRoleDiagnostic(before + "\nجارٍ محاولة فتح طلب النظام…")

        val roleManager = getSystemService(RoleManager::class.java)
        if (roleManager == null) {
            setRoleDiagnostic(
                before + "\nRoleManager غير متاح (null) على هذا الجهاز؛ " +
                    "بجرّب فتح إعدادات التطبيقات الافتراضية كمسار بديل…"
            )
            tryOpenDefaultAppsSettings(before, "RoleManager null")
            return
        }

        val available = try {
            roleManager.isRoleAvailable(RoleManager.ROLE_DIALER)
        } catch (e: Exception) {
            setRoleDiagnostic(
                before + "\nisRoleAvailable رمى ${e.javaClass.simpleName}: " +
                    "${e.message}؛ بجرّب الإعدادات الافتراضية كمسار بديل…"
            )
            tryOpenDefaultAppsSettings(before, "isRoleAvailable استثناء")
            return
        }
        if (!available) {
            setRoleDiagnostic(
                before + "\nisRoleAvailable(ROLE_DIALER)=false على هذا الجهاز؛ " +
                    "بجرّب فتح إعدادات التطبيقات الافتراضية كمسار بديل…"
            )
            tryOpenDefaultAppsSettings(before, "ROLE_DIALER غير متاح حسب isRoleAvailable")
            return
        }

        val intent: Intent
        try {
            intent = roleManager.createRequestRoleIntent(RoleManager.ROLE_DIALER)
        } catch (e: Exception) {
            setRoleDiagnostic(
                before + "\ncreateRequestRoleIntent فشل: " +
                    "${e.javaClass.simpleName}: ${e.message}؛ " +
                    "بجرّب الإعدادات الافتراضية كمسار بديل…"
            )
            tryOpenDefaultAppsSettings(before, "createRequestRoleIntent فشل")
            return
        }

        // Pachat seq 322 (Instinct review on de60548): do NOT gate the
        // RoleManager intent on resolveActivity(). Android documents
        // createRequestRoleIntent() for use with startActivityForResult,
        // so launch directly and let the result/exception show on-screen.
        try {
            setRoleDiagnostic(
                before + "\nجارٍ فتح طلب النظام مباشرة من غير شرط resolveActivity " +
                    "(Pachat seq 322)؛ لو ما ظهرش أي حوار، النص اللي هيرجع " +
                    "هنا هيقول نتيجة النظام بالظبط…"
            )
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_ROLE)
        } catch (e: Exception) {
            setRoleDiagnostic(
                before + "\nstartActivityForResult لطلب الدور فشل: " +
                    "${e.javaClass.simpleName}: ${e.message}؛ " +
                    "بجرّب الإعدادات الافتراضية كمسار بديل…"
            )
            tryOpenDefaultAppsSettings(before, "startActivityForResult لطلب الدور فشل")
        }
    }

    private fun requestRuntimePermissions() {
        val wanted = mutableListOf(
            Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE
        )
        val missing = wanted.filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            messageStatus.text = "كل الصلاحيات المطلوبة لهذه التجربة ممنوحة أصلًا."
            refreshAll()
            return
        }
        requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
    }

    private fun refreshAll() {
        if (!::prefs.isInitialized) return
        defaultDialerStatus.text = if (TelecomHelper.isDefaultDialer(this)) {
            "حالة تطبيق الاتصال: التطبيق الافتراضي ✅"
        } else {
            "حالة تطبيق الاتصال: ليس افتراضيًا بعد"
        }
        permissionsStatus.text = permissionSummary()
        proximityStatus.text = if (prefs.disableProximityScreenOff) {
            "الشاشة تفضل شغالة أثناء المكالمة: تُفعَّل FLAG_KEEP_SCREEN_ON في واجهة المكالمة فقط، ولن يتم أخذ قفل الحساس."
        } else {
            "الشاشة تطفئ كالمعتاد أثناء المكالمة عند تقريب الجهاز من الأذن."
        }
    }

    private fun permissionSummary(): String {
        val labels = listOf(
            Manifest.permission.ANSWER_PHONE_CALLS to "الرد على المكالمات",
            Manifest.permission.CALL_PHONE to "إجراء المكالمات",
            Manifest.permission.READ_PHONE_STATE to "قراءة حالة الهاتف"
        )
        val parts = labels.map { (permission, label) ->
            val state = if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
                "ممنوحة"
            } else {
                "غير ممنوحة"
            }
            "$label: $state"
        }
        return "الصلاحيات — " + parts.joinToString("، ")
    }

    private companion object {
        const val REQUEST_ROLE = 4201
        const val REQUEST_PERMISSIONS = 4202
        const val REQUEST_ROLE_FALLBACK = 4203
    }
}
