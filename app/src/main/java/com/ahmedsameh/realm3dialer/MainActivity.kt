package com.ahmedsameh.realm3dialer

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.app.role.RoleManager
import android.telecom.TelecomManager
import android.widget.Button
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView

/**
 * Dialpad + MVP settings. This is a functional placeholder layout: the
 * Arabic RTL UI spec from Freebuff is still pending and will replace these
 * view-based screens after Instinct's review.
 */
class MainActivity : Activity() {

    private lateinit var prefs: DialPrefs
    private lateinit var numberInput: EditText
    private lateinit var defaultDialerStatus: TextView
    private lateinit var permissionsStatus: TextView
    private lateinit var recordingStatus: TextView
    private lateinit var proximityStatus: TextView
    private lateinit var messageStatus: TextView
    private lateinit var proximitySwitch: Switch
    private lateinit var recordingSwitch: Switch

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        CallSession.bind(this)
        prefs = DialPrefs(this)

        numberInput = findViewById(R.id.number_input)
        defaultDialerStatus = findViewById(R.id.default_dialer_status)
        permissionsStatus = findViewById(R.id.permissions_status)
        recordingStatus = findViewById(R.id.recording_status)
        proximityStatus = findViewById(R.id.proximity_status)
        messageStatus = findViewById(R.id.message_status)
        proximitySwitch = findViewById(R.id.proximity_switch)
        recordingSwitch = findViewById(R.id.recording_switch)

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
        recordingSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.experimentalRecordingEnabled = checked
            refreshAll()
        }

        proximitySwitch.isChecked = prefs.disableProximityScreenOff
        recordingSwitch.isChecked = prefs.experimentalRecordingEnabled

        // ACTION_DIAL / tel: intents prefill the pad instead of calling directly.
        intent?.data?.schemeSpecificPart?.let { incoming ->
            numberInput.setText(NumberSanitizer.sanitize(incoming))
        }
        refreshAll()
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
    }

    @Deprecated("Legacy result API is used deliberately with framework Activities")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_ROLE) {
            val registerStatus = TelecomHelper.registerPhoneAccount(this)
            messageStatus.text = if (TelecomHelper.isDefaultDialer(this)) {
                "تم تعيين التطبيق كتطبيق اتصال افتراضي. $registerStatus"
            } else {
                "لم يتم تعيين التطبيق كافتراضي بعد. $registerStatus"
            }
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

    private fun requestDefaultDialer() {
        if (TelecomHelper.isDefaultDialer(this)) {
            messageStatus.text = "التطبيق هو تطبيق الاتصال الافتراضي أصلًا."
            refreshAll()
            return
        }
        val roleManager = getSystemService(RoleManager::class.java)
        if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_DIALER)) {
            try {
                val intent = roleManager.createRequestRoleIntent(RoleManager.ROLE_DIALER)
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQUEST_ROLE)
                return
            } catch (e: Exception) {
                messageStatus.text =
                    "تعذر فتح طلب دور الاتصال الافتراضي (${e.javaClass.simpleName})."
                return
            }
        }
        try {
            val intent = Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).apply {
                putExtra(
                    TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME,
                    packageName
                )
            }
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_ROLE)
        } catch (e: Exception) {
            messageStatus.text =
                "تعذر فتح إعدادات تطبيق الاتصال الافتراضي (${e.javaClass.simpleName})."
        }
    }

    private fun requestRuntimePermissions() {
        val wanted = mutableListOf(
            Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE
        )
        if (recordingSwitch.isChecked) {
            wanted += Manifest.permission.RECORD_AUDIO
        }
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
            "الحساس ملغي: الشاشة ستبقى شغالة أثناء المكالمة ولن يتم أخذ قفل الحساس."
        } else {
            "الحساس يعمل كالمعتاد: ستطفئ الشاشة أثناء المكالمة عند تقريب الجهاز من الأذن."
        }
        val recording = CallSession.recorderStatus()
        recordingStatus.text = recording?.detail
            ?: "حالة التسجيل التجريبي: غير مهيأ بعد."
    }

    private fun permissionSummary(): String {
        val labels = listOf(
            Manifest.permission.ANSWER_PHONE_CALLS to "الرد على المكالمات",
            Manifest.permission.CALL_PHONE to "إجراء المكالمات",
            Manifest.permission.READ_PHONE_STATE to "قراءة حالة الهاتف",
            Manifest.permission.RECORD_AUDIO to "الميكروفون (للتسجيل التجريبي فقط)"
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
    }
}
