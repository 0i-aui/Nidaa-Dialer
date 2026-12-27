package com.ahmedsameh.realm3dialer

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Settings
import android.telecom.InCallService
import android.telecom.TelecomManager
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.animation.AlphaAnimation
import android.view.animation.LayoutAnimationController
import android.view.animation.TranslateAnimation
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.AbsListView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One UI-spirited dialer shell (Ahmed, seq 363; Cue spec, seq 390):
 * big collapsing title, bottom tabs — لوحة المفاتيح / الأخيرة / جهات
 * الاتصال / المزيد — rounded cards, green call button, Arabic RTL with
 * numbers kept LTR, light/dark following the system. Original styling in
 * that spirit; no Samsung assets.
 *
 * Built with framework Views only: light on the Realme 3 / API 29 target
 * and no extra dependencies. Diagnostics live in a collapsible card so
 * the dialpad stays the main surface.
 */
class MainActivity : Activity() {

    private lateinit var prefs: DialPrefs
    private lateinit var titleText: TextView
    private lateinit var setupCard: LinearLayout
    private lateinit var setupText: TextView
    private lateinit var setupDefaultButton: Button
    private lateinit var setupPermissionsButton: Button
    private lateinit var setupNotificationsButton: Button
    private lateinit var setupFullScreenButton: Button
    private lateinit var numberInput: EditText
    private lateinit var dialpadMatchText: TextView
    private lateinit var simButton: Button
    private lateinit var messageStatus: TextView
    private lateinit var diagnosticsText: TextView
    private lateinit var proximitySwitch: Switch
    private lateinit var autoRecordSwitch: Switch
    private lateinit var recorderHelperButton: Button
    private lateinit var recordingFolderButton: Button
    private lateinit var recordingsHeader: TextView
    private lateinit var recordingsContainer: LinearLayout

    private val panels = mutableMapOf<Int, View>()
    private val tabButtons = mutableMapOf<Int, Button>()
    private var activeTab = TAB_DIALPAD

    private lateinit var recentsList: ListView
    private lateinit var recentsEmpty: TextView
    private lateinit var recentsAllButton: Button
    private lateinit var recentsMissedButton: Button
    private var recentsMissedOnly = false
    private var allRecentRows: List<RecentRow> = emptyList()
    private lateinit var contactsList: ListView
    private lateinit var contactsEmpty: TextView
    private lateinit var contactsSearch: EditText
    private lateinit var contactDetailAvatar: TextView
    private lateinit var contactDetailPhoto: ImageView
    private lateinit var contactDetailName: TextView
    private lateinit var contactDetailNumber: TextView
    private var contactDetailRow: ContactRow? = null

    private var sims: List<SimAccount> = emptyList()
    private var selectedSim: SimAccount? = null
    private var recentsAsked = false
    private var contactsAsked = false
    private var simPromptedForGoneKey: String? = null
    private var allContacts: List<ContactRow> = emptyList()
    private var contactsLoading = false
    private var mediaPlayer: MediaPlayer? = null
    private var playingPath: String? = null
    private var activePlayButton: Button? = null
    private val recordingPlayButtons = mutableMapOf<String, Button>()
    private val recordingMetaCache = mutableMapOf<String, Pair<String?, Long>>()
    private val recordingExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val uiHandler = Handler(Looper.getMainLooper())
    private val playbackTicker = object : Runnable {
        override fun run() {
            val mp = mediaPlayer
            val btn = activePlayButton
            if (mp != null && btn != null && playingPath != null) {
                try {
                    if (mp.isPlaying) {
                        val pos = CallDuration.format(mp.currentPosition.toLong())
                        val dur = CallDuration.format(mp.duration.toLong().coerceAtLeast(0L))
                        btn.text = "إيقاف ($pos / $dur)"
                        uiHandler.postDelayed(this, 500L)
                    }
                } catch (_: IllegalStateException) {
                }
            }
        }
    }
    private val recentDateFormat = SimpleDateFormat("d MMM، h:mm a", Locale("ar"))

    data class RecentRow(
        val name: String?,
        val number: String,
        val type: Int,
        val dateMillis: Long,
        val durationSeconds: Long,
        val simLabel: String?
    )

    data class ContactRow(val name: String, val number: String, val photoUri: Uri?)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CallSession.bind(this)
        prefs = DialPrefs(this)
        setContentView(buildShell())
        handleDialIntent(intent)
        refreshSetup()
        refreshSims()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDialIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshSetup()
        refreshSims()
        if (::proximitySwitch.isInitialized) {
            proximitySwitch.isChecked = prefs.disableProximityScreenOff
        }
        if (::autoRecordSwitch.isInitialized) {
            autoRecordSwitch.isChecked =
                prefs.autoRecordCalls && CallRecorder.hasPermission(this)
        }
        if (::recorderHelperButton.isInitialized) {
            refreshRecorderHelperButton()
        }
        if (::recordingFolderButton.isInitialized) {
            recordingFolderButton.text = "مكان الحفظ: ${CallRecorder.selectedFolderLabel(this)}"
        }
        if (activeTab == TAB_RECENTS) loadRecents()
        if (activeTab == TAB_CONTACTS) loadContacts()
        if (activeTab == TAB_MORE) refreshRecordings()
    }

    override fun onDestroy() {
        stopPlayback()
        recordingExecutor.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when (activeTab) {
            TAB_CONTACT_DETAIL -> showTab(TAB_CONTACTS)
            TAB_RECENTS, TAB_CONTACTS, TAB_MORE -> showTab(TAB_DIALPAD)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    private fun handleDialIntent(intent: Intent?) {
        // ACTION_DIAL / tel: intents prefill the pad instead of calling.
        val incoming = intent?.data?.schemeSpecificPart ?: return
        if (::numberInput.isInitialized) {
            numberInput.setText(NumberSanitizer.sanitize(incoming))
            numberInput.setSelection(numberInput.text.length)
            showTab(TAB_DIALPAD)
        }
    }

    // ------------------------------------------------------------------
    // Shell
    // ------------------------------------------------------------------

    private fun buildShell(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(color(R.color.surface))
        }

        titleText = TextView(this).apply {
            text = "الهاتف"
            textSize = 34f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(color(R.color.on_surface))
            setPadding(dp(24), dp(28), dp(24), dp(8))
        }
        root.addView(titleText)

        val content = FrameLayout(this)
        root.addView(
            content,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )
        panels[TAB_DIALPAD] = buildDialpadPanel()
        panels[TAB_RECENTS] = buildRecentsPanel()
        panels[TAB_CONTACTS] = buildContactsPanel()
        panels[TAB_MORE] = buildMorePanel()
        panels[TAB_CONTACT_DETAIL] = buildContactDetailPanel()
        panels.values.forEach { panel ->
            panel.visibility = View.GONE
            content.addView(
                panel,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        }

        root.addView(buildBottomNav())
        showTab(TAB_DIALPAD)
        return root
    }

    private fun buildBottomNav(): View {
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(color(R.color.surface_variant))
            setPadding(dp(8), dp(6), dp(8), dp(12))
        }
        val tabs = listOf(
            Triple(TAB_DIALPAD, "لوحة المفاتيح", R.drawable.ic_tab_keypad),
            Triple(TAB_RECENTS, "الأخيرة", R.drawable.ic_tab_recents),
            Triple(TAB_CONTACTS, "جهات الاتصال", R.drawable.ic_tab_contacts),
            Triple(TAB_MORE, "المزيد", R.drawable.ic_tab_more)
        )
        tabs.forEach { (tab, label, icon) ->
            val button = Button(this).apply {
                text = label
                textSize = 12f
                isAllCaps = false
                includeFontPadding = false
                minHeight = 0
                minimumHeight = 0
                setPadding(dp(2), dp(6), dp(2), dp(6))
                background = UiMotion.rippleBackground(
                    this@MainActivity, color(R.color.surface_variant), 24,
                    color(R.color.accent_container)
                )
                contentDescription = label
                UiMotion.pressFeedback(this)
                val iconDrawable = getDrawable(icon)?.apply {
                    setBounds(0, 0, dp(22), dp(22))
                }
                setCompoundDrawables(null, iconDrawable, null, null)
                compoundDrawablePadding = dp(3)
                setOnClickListener { showTab(tab) }
            }
            tabButtons[tab] = button
            nav.addView(
                button,
                LinearLayout.LayoutParams(0, dp(64), 1f).apply {
                    marginStart = dp(4)
                    marginEnd = dp(4)
                }
            )
        }
        return nav
    }

    private fun showTab(tab: Int) {
        val previousTab = activeTab
        activeTab = tab
        panels.forEach { (key, panel) ->
            panel.visibility = if (key == tab) View.VISIBLE else View.GONE
        }
        if (tab != previousTab) {
            // RTL: later tabs sit to the left, so the panel slides in
            // from that side (seq 487 motion pass).
            panels[tab]?.let { UiMotion.enterPanel(it, tab < previousTab) }
            if (::titleText.isInitialized) {
                shrinkTitle(0)
                UiMotion.pop(titleText)
            }
        }
        tabButtons.forEach { (key, button) ->
            val active = key == tab ||
                (tab == TAB_CONTACT_DETAIL && key == TAB_CONTACTS)
            button.setTextColor(
                color(if (active) R.color.accent else R.color.on_surface_variant)
            )
            button.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            button.background = UiMotion.rippleBackground(
                this,
                color(if (active) R.color.accent_container else R.color.surface_variant),
                24,
                color(R.color.accent_container)
            )
            if (active && tab != previousTab) UiMotion.pop(button)
        }
        titleText.text = when (tab) {
            TAB_RECENTS -> "الأخيرة"
            TAB_CONTACTS -> "جهات الاتصال"
            TAB_MORE -> "المزيد"
            TAB_CONTACT_DETAIL -> "جهة الاتصال"
            else -> "الهاتف"
        }
        when (tab) {
            TAB_RECENTS -> loadRecents()
            TAB_CONTACTS -> loadContacts()
            TAB_MORE -> refreshRecordings()
        }
    }

    /** Big title shrinks toward a top bar as the panel scrolls (One UI). */
    private fun collapsing(scrollView: ScrollView) {
        scrollView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            shrinkTitle(scrollY)
        }
    }

    private fun collapsing(listView: ListView) {
        listView.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScroll(
                view: AbsListView?,
                firstVisibleItem: Int,
                visibleItemCount: Int,
                totalItemCount: Int
            ) {
                val firstChild = listView.getChildAt(0)
                val itemHeight = firstChild?.height ?: dp(72)
                val scrolled = firstVisibleItem * itemHeight -
                    (firstChild?.top ?: 0)
                shrinkTitle(scrolled)
            }

            override fun onScrollStateChanged(view: AbsListView?, state: Int) =
                Unit
        })
    }

    private fun shrinkTitle(scrollY: Int) {
        val fraction = (scrollY / dp(120).toFloat()).coerceIn(0f, 1f)
        titleText.textSize = 34f - 12f * fraction
        titleText.setPadding(
            dp(24), (dp(28) - dp(14) * fraction).toInt(), dp(24), dp(8)
        )
    }

    // ------------------------------------------------------------------
    // Dialpad panel
    // ------------------------------------------------------------------

    private fun buildDialpadPanel(): View {
        val scroll = ScrollView(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            isFillViewport = true
        }
        collapsing(scroll)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(4), dp(20), dp(20))
        }
        scroll.addView(column)

        setupCard = card()
        setupText = bodyText("")
        setupCard.addView(setupText)
        setupDefaultButton = actionButton("تعيين التطبيق كتطبيق اتصال افتراضي") {
            requestDefaultDialer()
        }
        setupCard.addView(setupDefaultButton)
        setupPermissionsButton = actionButton("طلب صلاحيات الاتصال") {
            requestCorePermissions()
        }
        setupCard.addView(setupPermissionsButton)
        setupNotificationsButton = actionButton("إعدادات إشعارات التطبيق") {
            openNotificationSettings()
        }
        setupCard.addView(setupNotificationsButton)
        setupFullScreenButton = actionButton("إذن الإشعار بملء الشاشة") {
            openFullScreenIntentSettings()
        }
        setupCard.addView(setupFullScreenButton)
        column.addView(setupCard)

        numberInput = EditText(this).apply {
            hint = "اكتب رقم الهاتف"
            textSize = 30f
            gravity = Gravity.CENTER
            inputType = android.text.InputType.TYPE_CLASS_PHONE
            showSoftInputOnFocus = false
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            textDirection = View.TEXT_DIRECTION_LTR
            background = rounded(color(R.color.surface_variant), 24)
            setPadding(dp(16), dp(4), dp(16), dp(4))
            contentDescription = "رقم الهاتف"
            setTextColor(color(R.color.on_surface))
            setHintTextColor(color(R.color.on_surface_variant))
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    updateDialpadMatch(s?.toString())
                }
                override fun beforeTextChanged(
                    s: CharSequence?, start: Int, count: Int, after: Int
                ) = Unit
                override fun onTextChanged(
                    s: CharSequence?, start: Int, before: Int, count: Int
                ) = Unit
            })
        }
        column.addView(
            numberInput,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(68)
            ).apply { topMargin = dp(10) }
        )

        dialpadMatchText = TextView(this).apply {
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(color(R.color.accent))
            visibility = View.GONE
        }
        column.addView(
            dialpadMatchText,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        )

        simButton = Button(this).apply {
            textSize = 15f
            isAllCaps = false
            background = UiMotion.rippleBackground(
                this@MainActivity, color(R.color.surface_variant), 24,
                color(R.color.accent_container)
            )
            setTextColor(color(R.color.on_surface))
            UiMotion.pressFeedback(this)
            contentDescription = "اختيار شريحة الاتصال"
            setOnClickListener { pickSim() }
        }
        column.addView(
            simButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(4)
                bottomMargin = dp(8)
            }
        )

        val keys = listOf(
            "1" to "", "2" to "ABC", "3" to "DEF",
            "4" to "GHI", "5" to "JKL", "6" to "MNO",
            "7" to "PQRS", "8" to "TUV", "9" to "WXYZ",
            "*" to "", "0" to "+", "#" to ""
        )
        keys.chunked(3).forEach { rowKeys ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
            }
            rowKeys.forEach { (digit, letters) ->
                val key = Button(this).apply {
                    text = if (letters.isEmpty()) digit else "$digit\n$letters"
                    textSize = 24f
                    isAllCaps = false
                    background = UiMotion.rippleBackground(
                        this@MainActivity, color(R.color.surface_variant), 36,
                        color(R.color.accent_container)
                    )
                    setTextColor(color(R.color.on_surface))
                    UiMotion.pressFeedback(this)
                    contentDescription = when (digit) {
                        "*" -> "نجمة"
                        "#" -> "علامة شباك"
                        else -> "رقم $digit"
                    }
                    setOnClickListener { appendDigit(digit) }
                    setOnLongClickListener {
                        if (digit == "0") {
                            appendDigit("+")
                            true
                        } else {
                            false
                        }
                    }
                }
                row.addView(
                    key,
                    LinearLayout.LayoutParams(0, dp(72), 1f).apply {
                        marginStart = dp(6)
                        marginEnd = dp(6)
                        topMargin = dp(4)
                        bottomMargin = dp(4)
                    }
                )
            }
            column.addView(row)
        }

        val callRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backspace = Button(this).apply {
            text = "مسح"
            textSize = 16f
            isAllCaps = false
            background = UiMotion.rippleBackground(
                this@MainActivity, color(R.color.surface_variant), 36,
                color(R.color.accent_container)
            )
            setTextColor(color(R.color.on_surface))
            UiMotion.pressFeedback(this)
            contentDescription = "مسح الحرف الأخير"
            setOnClickListener {
                val text = numberInput.text.toString()
                if (text.isNotEmpty()) numberInput.setText(text.dropLast(1))
                numberInput.setSelection(numberInput.text.length)
            }
            setOnLongClickListener {
                numberInput.setText("")
                true
            }
        }
        callRow.addView(backspace, LinearLayout.LayoutParams(0, dp(64), 1f))
        val callButton = Button(this).apply {
            text = "اتصال"
            textSize = 18f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            background = UiMotion.gradientBackground(
                this@MainActivity, color(R.color.call_green),
                color(R.color.call_green_dark), 36
            )
            setTextColor(color(R.color.on_call_action))
            UiMotion.pressFeedback(this)
            contentDescription = "اتصال بالرقم"
            setOnClickListener { placeCallFromPad() }
        }
        callRow.addView(
            callButton,
            LinearLayout.LayoutParams(0, dp(68), 1.45f).apply {
                marginStart = dp(12)
            }
        )
        column.addView(
            callRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        )

        messageStatus = bodyText("").apply {
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(color(R.color.on_surface_variant))
            setPadding(dp(8), dp(8), dp(8), dp(4))
        }
        column.addView(messageStatus)

        return scroll
    }

    private fun appendDigit(digit: String) {
        // "+" only makes sense at the start; NumberSanitizer enforces it too.
        if (digit == "+" && numberInput.text.isNotEmpty()) return
        numberInput.append(digit)
        numberInput.setSelection(numberInput.text.length)
        UiMotion.pop(numberInput)
    }

    private fun placeCallFromPad() {
        val sanitized = NumberSanitizer.sanitize(numberInput.text.toString())
        messageStatus.text = if (NumberSanitizer.isDialable(sanitized)) {
            TelecomHelper.placeCall(this, sanitized, selectedSim)
        } else {
            "اكتب رقمًا أولًا ثم اضغط اتصال."
        }
    }

    private fun updateDialpadMatch(raw: String?) {
        if (!::dialpadMatchText.isInitialized) return
        val sanitized = NumberSanitizer.sanitize(raw.orEmpty())
        if (sanitized.length < 3 ||
            checkSelfPermission(Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            dialpadMatchText.visibility = View.GONE
            dialpadMatchText.text = ""
            return
        }
        Thread {
            val name = ContactLookup.lookup(this, sanitized).displayName
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val current = NumberSanitizer.sanitize(numberInput.text.toString())
                if (current != sanitized) return@runOnUiThread
                if (name != null) {
                    dialpadMatchText.text = name
                    dialpadMatchText.visibility = View.VISIBLE
                } else {
                    dialpadMatchText.text = ""
                    dialpadMatchText.visibility = View.GONE
                }
            }
        }.start()
    }


    // ------------------------------------------------------------------
    // More: settings + diagnostics, out of the dialpad's way (seq 390).
    // ------------------------------------------------------------------

    private fun buildMorePanel(): View {
        val scroll = ScrollView(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            isFillViewport = true
        }
        collapsing(scroll)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(4), dp(20), dp(20))
        }
        scroll.addView(column)
        column.addView(
            bodyText(
                "اسم وصورة المتصل بيظهروا بعد منح صلاحية جهات الاتصال من " +
                    "تبويب «جهات الاتصال»؛ قبلها الرقم بس هو اللي بيظهر."
            )
        )
        val settingsCard = card()
        proximitySwitch = Switch(this).apply {
            text = "الشاشة تفضل شغالة أثناء المكالمة"
            textSize = 16f
            setTextColor(color(R.color.on_surface))
            isChecked = prefs.disableProximityScreenOff
            setOnCheckedChangeListener { _, checked ->
                prefs.disableProximityScreenOff = checked
                CallSession.applyProximityForCurrentCall(this@MainActivity)
            }
        }
        settingsCard.addView(proximitySwitch)
        val diagnosticsToggle = actionButton("التشخيص") {
            diagnosticsText.visibility =
                if (diagnosticsText.visibility == View.VISIBLE) View.GONE
                else View.VISIBLE
            if (diagnosticsText.visibility == View.VISIBLE) {
                diagnosticsText.text = diagnostics()
                UiMotion.enterPanel(diagnosticsText, true)
            }
        }
        settingsCard.addView(diagnosticsToggle)
        diagnosticsText = bodyText("").apply {
            visibility = View.GONE
            setTextIsSelectable(true)
            textSize = 13f
        }
        settingsCard.addView(diagnosticsText)
        column.addView(settingsCard)
        val recorderCard = card()
        recorderCard.addView(bodyText("تسجيل المكالمات").apply {
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
        })
        autoRecordSwitch = Switch(this).apply {
            text = "تسجيل المكالمات تلقائيًا عند الرد"
            textSize = 16f
            setTextColor(color(R.color.on_surface))
            isChecked = prefs.autoRecordCalls
            setOnCheckedChangeListener { _, checked ->
                if (checked && !CallRecorder.hasPermission(this@MainActivity)) {
                    isChecked = false
                    requestPermissions(
                        arrayOf(Manifest.permission.RECORD_AUDIO),
                        REQUEST_RECORD_AUDIO
                    )
                    return@setOnCheckedChangeListener
                }
                prefs.autoRecordCalls = checked
            }
        }
        recorderCard.addView(autoRecordSwitch.apply {
            setPadding(0, dp(8), 0, dp(4))
        })
        recorderHelperButton = actionButton("") {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(
                    this,
                    "افتح إعدادات إمكانية الوصول وفعّل مساعد تسجيل المكالمات.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        recorderCard.addView(recorderHelperButton)
        refreshRecorderHelperButton()
        recordingFolderButton = actionButton("مكان الحفظ: ${CallRecorder.selectedFolderLabel(this)}") {
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                },
                REQUEST_RECORDINGS_FOLDER
            )
        }
        recorderCard.addView(recordingFolderButton)
        recorderCard.addView(actionButton("استخدام مجلد التطبيق الافتراضي") {
            prefs.recordingsTreeUri = null
            recordingFolderButton.text = "مكان الحفظ: ${CallRecorder.selectedFolderLabel(this)}"
            refreshRecordings()
        })
        column.addView(recorderCard)

        val recordingsCard = card()
        recordingsHeader = bodyText("التسجيلات المحفوظة").apply {
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
        }
        recordingsCard.addView(recordingsHeader)
        recordingsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        recordingsCard.addView(recordingsContainer)
        column.addView(recordingsCard)

        val aboutCard = card()
        aboutCard.addView(bodyText("عن «متصل»").apply {
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
        })
        aboutCard.addView(bodyText(
            "تطبيق اتصال تجريبي لجهاز Realme 3 (Android 10). " +
                "جهات الاتصال وسجل المكالمات للقراءة فقط من الجهاز، " +
                "ولا تُنسخ ولا تُرفع لأي مكان."
        ).apply { setPadding(0, dp(6), 0, 0) })
        column.addView(aboutCard)
        return scroll
    }

    private fun refreshRecorderHelperButton() {
        val enabled = RecorderAccessibilityService.isEnabled(this)
        recorderHelperButton.text = if (enabled) {
            "مساعد التسجيل: مفعّل — فتح إعداداته"
        } else {
            "مساعد التسجيل: غير مفعّل — تفعيل من Accessibility"
        }
        recorderHelperButton.setTextColor(
            color(if (enabled) R.color.accent else R.color.on_surface)
        )
    }

    private fun refreshRecordings() {
        if (!::recordingsContainer.isInitialized) return
        recordingsContainer.removeAllViews()
        recordingPlayButtons.clear()
        activePlayButton = null
        val items = CallRecorder.listRecordings(this)
        if (::recordingsHeader.isInitialized) {
            recordingsHeader.text = when {
                items.isEmpty() -> "التسجيلات المحفوظة"
                items.size <= 30 -> "التسجيلات المحفوظة (${items.size})"
                else -> "التسجيلات المحفوظة (عرض 30 من ${items.size})"
            }
        }
        if (items.isEmpty()) {
            recordingsContainer.addView(bodyText("لا توجد تسجيلات محفوظة بعد.").apply {
                textSize = 14f
                setTextColor(color(R.color.on_surface_variant))
                setPadding(0, dp(8), 0, 0)
            })
            return
        }
        items.take(30).forEach { rec ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                setPadding(0, dp(10), 0, dp(6))
            }
            val whenText = recentDateFormat.format(Date(rec.lastModifiedMillis))
            val sizeText = CallRecorder.formatFileSize(rec.sizeBytes)
            val number = CallRecorder.extractNumberFromFileName(rec.name)
            val titleView = bodyText(number ?: rec.name).apply {
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                textDirection = View.TEXT_DIRECTION_LTR
                gravity = Gravity.START
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            }
            val metaView = bodyText("$whenText • $sizeText").apply {
                textSize = 13f
                setTextColor(color(R.color.on_surface_variant))
            }
            row.addView(titleView)
            row.addView(metaView)

            val cacheKey = "${rec.key}|${rec.lastModifiedMillis}|${rec.sizeBytes}"
            val cached = recordingMetaCache[cacheKey]
            if (cached != null) {
                val (contactName, durationMs) = cached
                if (contactName != null) {
                    titleView.text = "$contactName ($number)"
                    titleView.textDirection = View.TEXT_DIRECTION_RTL
                }
                if (durationMs > 0L) {
                    val durText = CallDuration.format(durationMs)
                    metaView.text = "$whenText • $durText • $sizeText"
                }
            } else {
                recordingExecutor.execute {
                    val contactName = number?.let { ContactLookup.lookup(this, it).displayName }
                    val durationMs = CallRecorder.readDurationMillis(this, rec)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        recordingMetaCache[cacheKey] = contactName to durationMs
                        if (contactName != null) {
                            titleView.text = "$contactName ($number)"
                            titleView.textDirection = View.TEXT_DIRECTION_RTL
                        }
                        if (durationMs > 0L) {
                            val durText = CallDuration.format(durationMs)
                            metaView.text = "$whenText • $durText • $sizeText"
                        }
                    }
                }
            }

            val buttons = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
            }
            val isPlaying = playingPath == rec.key
            val playBtn = Button(this).apply {
                text = if (isPlaying) "إيقاف" else "تشغيل"
                textSize = 14f
                isAllCaps = false
                background = UiMotion.rippleBackground(
                    this@MainActivity, color(R.color.accent_container), 20,
                    color(R.color.accent)
                )
                setTextColor(color(R.color.on_surface))
                UiMotion.pressFeedback(this)
                setOnClickListener { togglePlayback(rec) }
            }
            recordingPlayButtons[rec.key] = playBtn
            if (isPlaying) {
                activePlayButton = playBtn
                uiHandler.removeCallbacks(playbackTicker)
                uiHandler.post(playbackTicker)
            }
            val shareBtn = Button(this).apply {
                text = "مشاركة"
                textSize = 14f
                isAllCaps = false
                background = UiMotion.rippleBackground(
                    this@MainActivity, color(R.color.surface), 20,
                    color(R.color.accent_container)
                )
                setTextColor(color(R.color.accent))
                UiMotion.pressFeedback(this)
                setOnClickListener { shareRecording(rec) }
            }
            val deleteBtn = Button(this).apply {
                text = "حذف"
                textSize = 14f
                isAllCaps = false
                background = UiMotion.rippleBackground(
                    this@MainActivity, color(R.color.surface), 20,
                    color(R.color.call_red)
                )
                setTextColor(color(R.color.call_red))
                UiMotion.pressFeedback(this)
                setOnClickListener { confirmDeleteRecording(rec) }
            }
            buttons.addView(
                playBtn,
                LinearLayout.LayoutParams(0, dp(42), 1.2f).apply { marginEnd = dp(4) }
            )
            buttons.addView(
                shareBtn,
                LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                    marginStart = dp(4)
                    marginEnd = dp(4)
                }
            )
            buttons.addView(
                deleteBtn,
                LinearLayout.LayoutParams(0, dp(42), 0.9f).apply { marginStart = dp(4) }
            )
            row.addView(
                buttons,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
            )
            recordingsContainer.addView(row)
        }
    }

    private fun shareRecording(rec: CallRecorder.RecordingFile) {
        try {
            val uri = rec.uri ?: androidx.core.content.FileProvider.getUriForFile(
                this, "$packageName.fileprovider", rec.file!!
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "audio/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "مشاركة التسجيل"))
        } catch (_: Exception) {
            Toast.makeText(this, "تعذّرت مشاركة التسجيل.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun togglePlayback(recording: CallRecorder.RecordingFile) {
        val path = recording.key
        if (playingPath == path) {
            stopPlayback()
            return
        }
        stopPlayback()
        try {
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                if (recording.uri != null) setDataSource(this@MainActivity, recording.uri)
                else setDataSource(recording.file!!.absolutePath)
                prepare()
                setOnCompletionListener { stopPlayback() }
                start()
            }
            playingPath = path
            val btn = recordingPlayButtons[path]
            if (btn != null) {
                activePlayButton = btn
                btn.text = "إيقاف"
                uiHandler.removeCallbacks(playbackTicker)
                uiHandler.post(playbackTicker)
            }
        } catch (_: Exception) {
            stopPlayback()
            Toast.makeText(this, "تعذّر تشغيل التسجيل.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopPlayback() {
        uiHandler.removeCallbacks(playbackTicker)
        activePlayButton?.text = "تشغيل"
        activePlayButton = null
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
        playingPath = null
    }

    private fun confirmDeleteRecording(rec: CallRecorder.RecordingFile) {
        AlertDialog.Builder(this)
            .setTitle("حذف التسجيل")
            .setMessage("هل تريد حذف ${rec.name}؟")
            .setPositiveButton("حذف") { _, _ ->
                if (playingPath == rec.key) stopPlayback()
                val deleted = runCatching {
                    if (rec.uri != null) {
                        contentResolver.delete(rec.uri, null, null) > 0
                    } else {
                        rec.file?.delete() == true
                    }
                }.getOrDefault(false)
                if (deleted) {
                    refreshRecordings()
                } else {
                    Toast.makeText(
                        this,
                        "تعذّر حذف التسجيل؛ قد يكون المجلد غير متاح.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    // ------------------------------------------------------------------
    // SIM selection (saved default, switchable any time — seq 360)
    // ------------------------------------------------------------------

    private fun refreshSims() {
        if (!::simButton.isInitialized) return
        sims = TelecomHelper.simAccounts(this)
        val savedKey = prefs.selectedSimKey
        val choice = SimSelection.choose(savedKey, sims.map { it.key })
        selectedSim = sims.firstOrNull { it.key == choice.key }
        if (choice.savedChoiceGone) {
            // Never silently re-pick or overwrite the saved key: the
            // system chooses until Ahmed picks explicitly, even when a
            // single account remains (Instinct, seq 439).
            messageStatus.text =
                "الشريحة المحفوظة لم تعد متاحة؛ النظام هيختار لحد ما تختار شريحة بنفسك."
            if (sims.size > 1 && simPromptedForGoneKey != savedKey) {
                simPromptedForGoneKey = savedKey
                pickSim()
            }
        }
        simButton.visibility = if (sims.isEmpty()) View.GONE else View.VISIBLE
        simButton.text = when {
            sims.isEmpty() -> ""
            selectedSim != null -> "الاتصال عبر: ${selectedSim!!.label} ▾"
            choice.savedChoiceGone -> "الشريحة المحفوظة غير متاحة — اختر شريحة ▾"
            else -> "الاتصال عبر: النظام ▾"
        }
        simButton.isEnabled = sims.isNotEmpty()
    }

    private fun pickSim() {
        if (sims.isEmpty()) return
        val labels = sims.map { it.label }.toTypedArray()
        val checked = sims.indexOfFirst { it.key == selectedSim?.key }
        AlertDialog.Builder(this)
            .setTitle("الاتصال عبر")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                selectedSim = sims[which]
                prefs.selectedSimKey = sims[which].key
                refreshSims()
                dialog.dismiss()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    // ------------------------------------------------------------------
    // Recents: the whole device call log (Ahmed, seq 409), read-only,
    // requested only when this tab opens and after the dialer role.
    // ------------------------------------------------------------------

    private fun buildRecentsPanel(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(4), dp(16), dp(8))
        }
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        recentsAllButton = Button(this).apply {
            text = "الكل"
            textSize = 14f
            isAllCaps = false
            UiMotion.pressFeedback(this)
            setOnClickListener {
                recentsMissedOnly = false
                applyRecentsFilter()
            }
        }
        recentsMissedButton = Button(this).apply {
            text = "الفائتة"
            textSize = 14f
            isAllCaps = false
            UiMotion.pressFeedback(this)
            setOnClickListener {
                recentsMissedOnly = true
                applyRecentsFilter()
            }
        }
        filterRow.addView(
            recentsAllButton,
            LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(6) }
        )
        filterRow.addView(
            recentsMissedButton,
            LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(6) }
        )
        column.addView(
            filterRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        )
        updateRecentsFilterButtons()

        recentsEmpty = bodyText("")
        column.addView(recentsEmpty)
        recentsList = ListView(this).apply {
            divider = null
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            layoutAnimation = listEntrance()
        }
        collapsing(recentsList)
        column.addView(
            recentsList,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )
        return column
    }

    private fun updateRecentsFilterButtons() {
        if (!::recentsAllButton.isInitialized) return
        fun style(btn: Button, active: Boolean) {
            btn.background = UiMotion.rippleBackground(
                this,
                color(if (active) R.color.accent_container else R.color.surface_variant),
                20,
                color(R.color.accent_container)
            )
            btn.setTextColor(color(if (active) R.color.accent else R.color.on_surface_variant))
            btn.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        style(recentsAllButton, !recentsMissedOnly)
        style(recentsMissedButton, recentsMissedOnly)
    }

    private fun applyRecentsFilter() {
        updateRecentsFilterButtons()
        if (!::recentsList.isInitialized) return
        val filtered = if (recentsMissedOnly) {
            allRecentRows.filter { it.type == CallLog.Calls.MISSED_TYPE }
        } else {
            allRecentRows
        }
        recentsEmpty.text = when {
            allRecentRows.isEmpty() -> "لا توجد مكالمات في السجل بعد."
            filtered.isEmpty() -> "لا توجد مكالمات فائتة."
            else -> ""
        }
        recentsList.adapter = RecentAdapter(filtered)
    }

    private fun loadRecents() {
        if (!::recentsList.isInitialized) return
        if (!TelecomHelper.isDefaultDialer(this)) {
            recentsEmpty.text =
                "عيّن «متصل» كتطبيق الاتصال الافتراضي أولًا عشان سجل المكالمات يظهر هنا."
            recentsList.adapter = null
            return
        }
        if (checkSelfPermission(Manifest.permission.READ_CALL_LOG) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            recentsEmpty.text =
                "«الأخيرة» تعرض سجل مكالمات الجهاز كله. الصلاحية للقراءة فقط، " +
                    "ولا تُنسخ أي بيانات ولا تُرفع."
            recentsList.adapter = null
            if (!recentsAsked) {
                recentsAsked = true
                requestPermissions(
                    arrayOf(Manifest.permission.READ_CALL_LOG),
                    REQUEST_CALL_LOG
                )
            }
            return
        }
        if (allRecentRows.isEmpty()) {
            recentsEmpty.text = "جارٍ تحميل سجل المكالمات…"
        }
        val accountLabels = sims.associate { it.handle.id to it.label }
        Thread {
            val rows = queryRecents(accountLabels)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allRecentRows = rows
                applyRecentsFilter()
            }
        }.start()
    }

    private fun queryRecents(accountLabels: Map<String, String>): List<RecentRow> {
        val rows = mutableListOf<RecentRow>()
        try {
            contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(
                    CallLog.Calls.NUMBER,
                    CallLog.Calls.CACHED_NAME,
                    CallLog.Calls.TYPE,
                    CallLog.Calls.DATE,
                    CallLog.Calls.DURATION,
                    CallLog.Calls.PHONE_ACCOUNT_ID
                ),
                null,
                null,
                CallLog.Calls.DATE + " DESC"
            )?.use { cursor ->
                while (cursor.moveToNext() && rows.size < 200) {
                    rows.add(
                        RecentRow(
                            name = cursor.stringOrNull(1),
                            number = cursor.stringOrNull(0) ?: "",
                            type = cursor.getInt(2),
                            dateMillis = cursor.getLong(3),
                            durationSeconds = cursor.getLong(4),
                            simLabel = cursor.stringOrNull(5)
                                ?.let { accountLabels[it] }
                        )
                    )
                }
            }
        } catch (_: Exception) {
            // Permission revoked mid-read etc.: show the empty state.
        }
        return rows
    }

    private inner class RecentAdapter(
        private val rows: List<RecentRow>
    ) : BaseAdapter() {
        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): RecentRow = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()

        private inner class Holder(
            val cardView: LinearLayout,
            val title: TextView,
            val meta: TextView,
            val number: TextView,
            val quickCall: Button
        )

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = rows[position]
            val wrapper: View
            val holder: Holder
            if (convertView != null && convertView.tag is Holder) {
                wrapper = convertView
                holder = convertView.tag as Holder
            } else {
                val cardView = card()
                val container = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val infoCol = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                }
                val title = bodyText("").apply {
                    textSize = 17f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.START
                    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                }
                val meta = bodyText("").apply {
                    textSize = 14f
                    gravity = Gravity.START
                    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                    setTextColor(color(R.color.on_surface_variant))
                }
                val number = bodyText("").apply {
                    textSize = 14f
                    gravity = Gravity.START
                    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                    textDirection = View.TEXT_DIRECTION_LTR
                    setTextColor(color(R.color.on_surface_variant))
                }
                infoCol.addView(title)
                infoCol.addView(meta)
                infoCol.addView(number)
                container.addView(
                    infoCol,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                )
                val quickCall = Button(this@MainActivity).apply {
                    text = "اتصال"
                    textSize = 14f
                    isAllCaps = false
                    typeface = Typeface.DEFAULT_BOLD
                    background = UiMotion.gradientBackground(
                        this@MainActivity, color(R.color.call_green),
                        color(R.color.call_green_dark), 20
                    )
                    setTextColor(color(R.color.on_call_action))
                    UiMotion.pressFeedback(this)
                }
                container.addView(
                    quickCall,
                    LinearLayout.LayoutParams(dp(72), dp(42)).apply {
                        marginStart = dp(10)
                    }
                )
                cardView.addView(container)
                wrapper = listCardWrapper(cardView)
                holder = Holder(cardView, title, meta, number, quickCall)
                wrapper.tag = holder
            }

            val typeLabel = when (row.type) {
                CallLog.Calls.INCOMING_TYPE -> "واردة"
                CallLog.Calls.OUTGOING_TYPE -> "صادرة"
                CallLog.Calls.MISSED_TYPE -> "فائتة"
                CallLog.Calls.REJECTED_TYPE -> "مرفوضة"
                CallLog.Calls.BLOCKED_TYPE -> "محظورة"
                else -> "مكالمة"
            }
            val whenText = recentDateFormat.format(Date(row.dateMillis))
            val duration = if (row.durationSeconds > 0) {
                " • " + CallDuration.format(row.durationSeconds * 1000L)
            } else {
                ""
            }
            val sim = row.simLabel?.let { " • $it" } ?: ""

            holder.title.text = row.name ?: row.number
            holder.title.setTextColor(
                color(
                    if (row.type == CallLog.Calls.MISSED_TYPE) R.color.call_red
                    else R.color.on_surface
                )
            )
            holder.title.textDirection =
                if (row.name == null) View.TEXT_DIRECTION_LTR else View.TEXT_DIRECTION_INHERIT
            holder.meta.text = "$typeLabel • $whenText$duration$sim"
            if (row.name != null) {
                holder.number.text = row.number
                holder.number.visibility = View.VISIBLE
            } else {
                holder.number.visibility = View.GONE
            }

            val sanitized = NumberSanitizer.sanitize(row.number)
            if (NumberSanitizer.isDialable(sanitized)) {
                holder.quickCall.visibility = View.VISIBLE
                holder.quickCall.contentDescription = "اتصال بـ ${row.name ?: row.number}"
                holder.quickCall.setOnClickListener {
                    messageStatus.text = TelecomHelper.placeCall(
                        this@MainActivity, sanitized, selectedSim
                    )
                }
            } else {
                holder.quickCall.visibility = View.GONE
            }
            holder.cardView.setOnClickListener {
                numberInput.setText(sanitized)
                numberInput.setSelection(numberInput.text.length)
                showTab(TAB_DIALPAD)
            }
            holder.cardView.contentDescription =
                "${row.name ?: row.number}، $typeLabel، $whenText"
            return wrapper
        }
    }

    // ------------------------------------------------------------------
    // Contacts: read-only, permission only when this tab opens.
    // ------------------------------------------------------------------

    private fun buildContactsPanel(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(4), dp(16), dp(8))
        }
        contactsSearch = EditText(this).apply {
            hint = "بحث في جهات الاتصال"
            textSize = 16f
            background = rounded(color(R.color.surface_variant), 24)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setTextColor(color(R.color.on_surface))
            setHintTextColor(color(R.color.on_surface_variant))
            contentDescription = "بحث في جهات الاتصال"
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) = filterContacts()
                override fun beforeTextChanged(
                    s: CharSequence?, start: Int, count: Int, after: Int
                ) = Unit

                override fun onTextChanged(
                    s: CharSequence?, start: Int, before: Int, count: Int
                ) = Unit
            })
        }
        column.addView(contactsSearch)
        contactsEmpty = bodyText("")
        column.addView(contactsEmpty)
        contactsList = ListView(this).apply {
            divider = null
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            layoutAnimation = listEntrance()
        }
        collapsing(contactsList)
        column.addView(
            contactsList,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )
        return column
    }

    private fun loadContacts() {
        if (!::contactsList.isInitialized) return
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            contactsEmpty.text =
                "جهات الاتصال للقراءة فقط عشان تتصل منها؛ لا تعديل ولا تصدير."
            contactsList.adapter = null
            if (!contactsAsked) {
                contactsAsked = true
                requestPermissions(
                    arrayOf(Manifest.permission.READ_CONTACTS),
                    REQUEST_CONTACTS
                )
            }
            return
        }
        // Re-query on every open/resume so edits made in the system
        // contacts app show up; keep the current list visible meanwhile
        // and never run two queries at once.
        if (contactsLoading) return
        contactsLoading = true
        if (allContacts.isEmpty()) {
            contactsEmpty.text = "جارٍ تحميل جهات الاتصال…"
        } else {
            filterContacts()
        }
        Thread {
            val rows = queryContacts()
            runOnUiThread {
                contactsLoading = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                allContacts = rows
                filterContacts()
            }
        }.start()
    }

    private fun queryContacts(): List<ContactRow> {
        val rows = mutableListOf<ContactRow>()
        try {
            contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI
                ),
                null,
                null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
            )?.use { cursor ->
                while (cursor.moveToNext() && rows.size < 1000) {
                    val name = cursor.stringOrNull(0) ?: continue
                    val number = cursor.stringOrNull(1) ?: continue
                    rows.add(ContactRow(name, number, cursor.stringOrNull(2)?.let { Uri.parse(it) }))
                }
            }
        } catch (_: Exception) {
            // Show the empty state rather than crashing on a revoked grant.
        }
        // The same contact often appears once per account/format
        // (spaced, unspaced, +20…): keep one row per name+number.
        val seen = mutableSetOf<String>()
        return rows.filter { row ->
            val digits = row.number.filter { it.isDigit() }
            val normalized = when {
                digits.startsWith("0020") -> "0" + digits.drop(4)
                digits.startsWith("20") && digits.length == 12 ->
                    "0" + digits.drop(2)
                else -> digits
            }
            seen.add(row.name.trim().lowercase() + "|" + normalized)
        }
    }

    private fun filterContacts() {
        if (!::contactsList.isInitialized) return
        val query = contactsSearch.text.toString().trim()
        val filtered = if (query.isEmpty()) {
            allContacts
        } else {
            allContacts.filter {
                it.name.contains(query, ignoreCase = true) ||
                    it.number.contains(query)
            }
        }
        contactsEmpty.text = when {
            allContacts.isEmpty() -> "لا توجد جهات اتصال بأرقام."
            filtered.isEmpty() -> "لا نتائج للبحث."
            else -> ""
        }
        contactsList.adapter = ContactAdapter(filtered)
    }

    private inner class ContactAdapter(
        private val rows: List<ContactRow>
    ) : BaseAdapter() {
        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): ContactRow = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()

        private inner class Holder(
            val cardView: LinearLayout,
            val photo: ImageView,
            val avatar: TextView,
            val name: TextView,
            val number: TextView
        )

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = rows[position]
            val wrapper: View
            val holder: Holder
            if (convertView != null && convertView.tag is Holder) {
                wrapper = convertView
                holder = convertView.tag as Holder
            } else {
                val cardView = card()
                val line = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val avatarBox = FrameLayout(this@MainActivity)
                val photo = ImageView(this@MainActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = rounded(color(R.color.surface_variant), 28)
                    clipToOutline = true
                    visibility = View.GONE
                }
                val avatar = TextView(this@MainActivity).apply {
                    textSize = 20f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    setTextColor(color(R.color.on_call_action))
                    background = UiMotion.gradientBackground(
                        this@MainActivity, color(R.color.primary_violet),
                        color(R.color.accent), 28
                    )
                }
                avatarBox.addView(avatar, FrameLayout.LayoutParams(dp(56), dp(56)))
                avatarBox.addView(photo, FrameLayout.LayoutParams(dp(56), dp(56)))
                line.addView(avatarBox, LinearLayout.LayoutParams(dp(56), dp(56)))

                val texts = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                }
                val name = bodyText("").apply {
                    textSize = 17f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.START
                    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                }
                val number = bodyText("").apply {
                    textSize = 14f
                    gravity = Gravity.START
                    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                    textDirection = View.TEXT_DIRECTION_LTR
                    setTextColor(color(R.color.on_surface_variant))
                }
                texts.addView(name)
                texts.addView(number)
                line.addView(
                    texts,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { marginStart = dp(12) }
                )
                cardView.addView(line)
                wrapper = listCardWrapper(cardView)
                holder = Holder(cardView, photo, avatar, name, number)
                wrapper.tag = holder
            }

            if (row.photoUri != null) {
                holder.photo.setImageURI(row.photoUri)
            } else {
                holder.photo.setImageDrawable(null)
            }
            val hasPhoto = row.photoUri != null && holder.photo.drawable != null
            if (hasPhoto) {
                holder.photo.visibility = View.VISIBLE
                holder.photo.contentDescription = "صورة ${row.name}"
                holder.avatar.visibility = View.GONE
            } else {
                holder.photo.visibility = View.GONE
                holder.avatar.visibility = View.VISIBLE
                holder.avatar.text = row.name.trim().take(1).uppercase()
            }
            holder.name.text = row.name
            holder.number.text = row.number
            holder.cardView.setOnClickListener { showContactDetail(row) }
            holder.cardView.contentDescription = "${row.name}، ${row.number}"
            return wrapper
        }
    }

    // ------------------------------------------------------------------
    // Contact detail: tapping a contact opens its own page with its
    // information and actions, not the dialpad (Ahmed, seq 460).
    // ------------------------------------------------------------------

    private fun buildContactDetailPanel(): View {
        val scroll = ScrollView(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            isFillViewport = true
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(8), dp(20), dp(20))
        }
        scroll.addView(column)
        val back = Button(this).apply {
            text = "رجوع لجهات الاتصال"
            textSize = 15f
            isAllCaps = false
            background = UiMotion.rippleBackground(
                this@MainActivity, color(R.color.surface_variant), 24,
                color(R.color.accent_container)
            )
            setTextColor(color(R.color.on_surface))
            UiMotion.pressFeedback(this)
            contentDescription = "رجوع لجهات الاتصال"
            setOnClickListener { showTab(TAB_CONTACTS) }
        }
        column.addView(
            back,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)
            ).apply { gravity = Gravity.START }
        )
        val avatarBox = FrameLayout(this)
        contactDetailAvatar = TextView(this).apply {
            textSize = 40f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(color(R.color.on_call_action))
            background = UiMotion.gradientBackground(
                this@MainActivity, color(R.color.primary_violet),
                color(R.color.accent), 48
            )
        }
        contactDetailPhoto = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            background = rounded(color(R.color.surface_variant), 48)
            clipToOutline = true
            contentDescription = "صورة جهة الاتصال"
        }
        avatarBox.addView(
            contactDetailAvatar,
            FrameLayout.LayoutParams(dp(96), dp(96))
        )
        avatarBox.addView(
            contactDetailPhoto,
            FrameLayout.LayoutParams(dp(96), dp(96))
        )
        column.addView(
            avatarBox,
            LinearLayout.LayoutParams(dp(96), dp(96)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(24)
            }
        )
        contactDetailName = bodyText("").apply {
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }
        column.addView(
            contactDetailName,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        )
        val infoCard = card()
        infoCard.addView(bodyText("رقم الهاتف").apply {
            textSize = 13f
            setTextColor(color(R.color.on_surface_variant))
        })
        contactDetailNumber = bodyText("").apply {
            textSize = 20f
            gravity = Gravity.START
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            textDirection = View.TEXT_DIRECTION_LTR
        }
        infoCard.addView(contactDetailNumber)
        column.addView(infoCard)
        val callButton = Button(this).apply {
            text = "اتصال"
            textSize = 18f
            isAllCaps = false
            typeface = Typeface.DEFAULT_BOLD
            background = UiMotion.gradientBackground(
                this@MainActivity, color(R.color.call_green),
                color(R.color.call_green_dark), 36
            )
            setTextColor(color(R.color.on_call_action))
            UiMotion.pressFeedback(this)
            contentDescription = "اتصال بجهة الاتصال"
            setOnClickListener {
                val row = contactDetailRow ?: return@setOnClickListener
                val sanitized = NumberSanitizer.sanitize(row.number)
                messageStatus.text =
                    TelecomHelper.placeCall(this@MainActivity, sanitized, selectedSim)
            }
        }
        column.addView(
            callButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64)
            ).apply { topMargin = dp(12) }
        )
        column.addView(actionButton("فتح الرقم في لوحة المفاتيح") {
            val row = contactDetailRow ?: return@actionButton
            numberInput.setText(NumberSanitizer.sanitize(row.number))
            numberInput.setSelection(numberInput.text.length)
            showTab(TAB_DIALPAD)
        })
        column.addView(actionButton("نسخ الرقم") {
            val row = contactDetailRow ?: return@actionButton
            val clipboard = getSystemService(ClipboardManager::class.java)
            clipboard?.setPrimaryClip(ClipData.newPlainText("رقم الهاتف", row.number))
            messageStatus.text = "اتنسخ الرقم."
        })
        return scroll
    }

    private fun showContactDetail(row: ContactRow) {
        contactDetailRow = row
        contactDetailName.text = row.name
        contactDetailNumber.text = row.number
        contactDetailAvatar.text = row.name.trim().take(1).uppercase()
        if (row.photoUri != null) {
            contactDetailPhoto.setImageURI(row.photoUri)
        }
        val hasPhoto = row.photoUri != null && contactDetailPhoto.drawable != null
        contactDetailPhoto.visibility = if (hasPhoto) View.VISIBLE else View.GONE
        contactDetailAvatar.visibility = if (hasPhoto) View.GONE else View.VISIBLE
        showTab(TAB_CONTACT_DETAIL)
    }

    // ------------------------------------------------------------------
    // Setup card, role request, permissions, diagnostics
    // ------------------------------------------------------------------

    private fun refreshSetup() {
        if (!::setupCard.isInitialized) return
        val isDefault = TelecomHelper.isDefaultDialer(this)
        val missing = corePermissions().filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        val notificationsOff = getSystemService(NotificationManager::class.java)
            ?.areNotificationsEnabled() == false
        val fullScreenOff = !CallNotification.canUseFullScreenIntent(this)
        setupCard.visibility =
            if (isDefault && missing.isEmpty() && !notificationsOff && !fullScreenOff) {
                View.GONE
            } else {
                View.VISIBLE
            }
        // Only the steps still missing get a button (seq 456).
        if (::setupDefaultButton.isInitialized) {
            setupDefaultButton.visibility =
                if (isDefault) View.GONE else View.VISIBLE
            setupPermissionsButton.visibility =
                if (missing.isEmpty()) View.GONE else View.VISIBLE
            setupNotificationsButton.visibility =
                if (notificationsOff) View.VISIBLE else View.GONE
            setupFullScreenButton.visibility =
                if (fullScreenOff) View.VISIBLE else View.GONE
        }
        setupText.text = buildString {
            if (!isDefault) {
                append("«متصل» ليس تطبيق الاتصال الافتراضي بعد. ")
            }
            if (missing.isNotEmpty()) {
                append("صلاحيات الاتصال غير مكتملة. ")
            }
            if (notificationsOff) {
                append("إشعارات التطبيق مقفولة؛ إشعار المكالمة الجارية مش هيظهر " +
                    "في شريط الحالة. فعّلها من زر إعدادات الإشعارات. ")
            }
            if (fullScreenOff) {
                append("إذن الإشعار بملء الشاشة مقفول؛ المكالمة الواردة هتظهر " +
                    "كإشعار عادي بدل شاشة كاملة فوق القفل. ")
            }
            append("عيّن الافتراضي وامنح الصلاحيات عشان الاتصال يشتغل من هنا.")
        }
    }

    private fun openFullScreenIntentSettings() {
        // API 34+ has a dedicated page for this appop; older systems do
        // not need it (seq 441).
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                        .setData(Uri.parse("package:$packageName"))
                )
                return
            } catch (_: Exception) {
                // Fall through to the general notification settings.
            }
        }
        openNotificationSettings()
    }

    private fun openNotificationSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                }
            )
        } catch (_: Exception) {
            messageStatus.text =
                "افتح الإعدادات > التطبيقات > متصل > الإشعارات وفعّلها."
        }
    }

    private fun corePermissions(): List<String> {
        val permissions = mutableListOf(
            Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE
        )
        // Pre-setup on API 33+ so the system prompt does not first appear
        // mid-call (seq 441); not a runtime permission below that.
        if (Build.VERSION.SDK_INT >= 33) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return permissions
    }

    private fun requestCorePermissions() {
        val missing = corePermissions().filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            messageStatus.text = "كل صلاحيات الاتصال ممنوحة أصلًا."
            refreshSetup()
            return
        }
        requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
    }

    private fun requestDefaultDialer() {
        if (TelecomHelper.isDefaultDialer(this)) {
            messageStatus.text = "التطبيق هو تطبيق الاتصال الافتراضي أصلًا ✅"
            refreshSetup()
            return
        }
        val roleManager = getSystemService(RoleManager::class.java)
        if (roleManager == null ||
            !roleManager.isRoleAvailable(RoleManager.ROLE_DIALER)
        ) {
            openDefaultAppsSettings()
            return
        }
        try {
            // Launch directly, never gated on resolveActivity (seq 322).
            @Suppress("DEPRECATION")
            startActivityForResult(
                roleManager.createRequestRoleIntent(RoleManager.ROLE_DIALER),
                REQUEST_ROLE
            )
        } catch (_: Exception) {
            openDefaultAppsSettings()
        }
    }

    private fun openDefaultAppsSettings() {
        val candidates = listOf(
            Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER).apply {
                putExtra(
                    TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME,
                    packageName
                )
            },
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
        )
        for (intent in candidates) {
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQUEST_ROLE_FALLBACK)
                return
            } catch (_: Exception) {
                // Try the next candidate.
            }
        }
        messageStatus.text =
            "تعذّر فتح طلب تعيين الافتراضي؛ افتح الإعدادات > التطبيقات الافتراضية واختار «متصل»."
    }

    @Deprecated("Legacy result API is used deliberately with framework Activities")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_RECORDINGS_FOLDER && resultCode == RESULT_OK) {
            val uri = data?.data
            if (uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                    prefs.recordingsTreeUri = uri.toString()
                    if (::recordingFolderButton.isInitialized) {
                        recordingFolderButton.text = "مكان الحفظ: ${CallRecorder.selectedFolderLabel(this)}"
                    }
                    refreshRecordings()
                } catch (_: SecurityException) {
                    Toast.makeText(this, "تعذّر حفظ صلاحية المجلد المحدد.", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }
        if (requestCode == REQUEST_ROLE || requestCode == REQUEST_ROLE_FALLBACK) {
            messageStatus.text = if (TelecomHelper.isDefaultDialer(this)) {
                "تم تعيين التطبيق كتطبيق اتصال افتراضي ✅"
            } else {
                "لم يُعيَّن التطبيق كافتراضي بعد (النتيجة: " +
                    (if (resultCode == RESULT_OK) "RESULT_OK" else "RESULT_CANCELED") +
                    "). افتح «التشخيص» بالأسفل وانسخ النص لو تكرر."
            }
            refreshSetup()
            refreshSims()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQUEST_PERMISSIONS -> {
                refreshSetup()
                refreshSims()
            }
            REQUEST_CALL_LOG -> loadRecents()
            REQUEST_CONTACTS -> loadContacts()
            REQUEST_RECORD_AUDIO -> {
                val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
                if (granted && ::autoRecordSwitch.isInitialized) {
                    prefs.autoRecordCalls = true
                    autoRecordSwitch.isChecked = true
                } else if (!granted) {
                    Toast.makeText(
                        this,
                        "يلزم منح صلاحية الميكروفون لتفعيل تسجيل المكالمات.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    /**
     * On-screen diagnostics only (seq 322): includes device model/build,
     * so it is never written to Logcat; the user copies it voluntarily.
     */
    private fun diagnostics(): String {
        val roleManager = getSystemService(RoleManager::class.java)
        val telecomManager = getSystemService(TelecomManager::class.java)
        fun safe(block: () -> Any?): String = try {
            block().toString()
        } catch (e: Exception) {
            "خطأ ${e.javaClass.simpleName}"
        }
        val bareDial = safe {
            packageManager.queryIntentActivities(
                Intent(Intent.ACTION_DIAL), PackageManager.MATCH_DEFAULT_ONLY
            ).count { it.activityInfo.packageName == packageName }
        }
        val telDial = safe {
            packageManager.queryIntentActivities(
                Intent(Intent.ACTION_DIAL, Uri.parse("tel:123")),
                PackageManager.MATCH_DEFAULT_ONLY
            ).count { it.activityInfo.packageName == packageName }
        }
        val inCallServices = safe {
            packageManager.queryIntentServices(
                Intent(InCallService.SERVICE_INTERFACE), 0
            ).count { it.serviceInfo.packageName == packageName }
        }
        val version = safe {
            val info = packageManager.getPackageInfo(packageName, 0)
            "${info.versionName} (${info.longVersionCode})"
        }
        val promoted = "مطفأة عمدًا؛ الإشعار الكلاسيكي في الشريط هو المطلوب"
        return "Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})" +
            " | ${Build.MANUFACTURER} ${Build.MODEL}" +
            "\nنسخة التطبيق: $version" +
            "\nisRoleAvailable(ROLE_DIALER)=" +
            (if (roleManager == null) "—"
            else safe { roleManager.isRoleAvailable(RoleManager.ROLE_DIALER) }) +
            " | isRoleHeld=" +
            (if (roleManager == null) "—"
            else safe { roleManager.isRoleHeld(RoleManager.ROLE_DIALER) }) +
            "\ndefaultDialerPackage=" + safe { telecomManager?.defaultDialerPackage } +
            "\nمعالجات ACTION_DIAL بلا رقم=$bareDial، بـtel=$telDial" +
            "، خدمات InCallService=$inCallServices" +
            "\nشرائح متاحة=${sims.size}، المختارة=${selectedSim?.label ?: "النظام"}" +
            "\nترقية Live Update: $promoted" +
            "\nأحداث المكالمة/الإشعار: " +
            CallSession.diagnosticEvents()
                .ifEmpty { listOf("لا أحداث بعد في هذه الجلسة") }
                .joinToString("؛ ") +
            "\nإشعار ملء الشاشة: " +
            if (CallNotification.canUseFullScreenIntent(this)) {
                "متاح"
            } else {
                "غير متاح (fallback إشعار عادي)"
            }
    }

    // ------------------------------------------------------------------
    // Small view helpers
    // ------------------------------------------------------------------

    /**
     * Staggered fade-rise for list rows when a tab first fills, or null
     * when system animations are off (Instinct, Pachat seq 525), so the
     * lists stay still like every other UiMotion animation.
     */
    private fun listEntrance(): LayoutAnimationController? {
        if (!UiMotion.animationsEnabled(this)) return null
        val fade = AlphaAnimation(0f, 1f).apply { duration = 260L }
        val rise = TranslateAnimation(0f, 0f, dp(18).toFloat(), 0f)
            .apply { duration = 260L }
        val set = android.view.animation.AnimationSet(true).apply {
            addAnimation(fade)
            addAnimation(rise)
        }
        return LayoutAnimationController(set, 0.06f)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun color(resId: Int): Int = getColor(resId)

    private fun rounded(fill: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fill)
        }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        background = rounded(color(R.color.surface_variant), 20)
        elevation = dp(2).toFloat()
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(6)
            bottomMargin = dp(6)
        }
    }

    /**
     * ListView ignores the LinearLayout margins card() sets, so list
     * cards touched each other (seq 456). The wrapper's padding is
     * the spacing between rows.
     */
    private fun listCardWrapper(cardView: View): View =
        FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(4), 0, dp(4))
            addView(
                cardView,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }

    private fun bodyText(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 15f
        setTextColor(color(R.color.on_surface))
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private fun actionButton(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 15f
            isAllCaps = false
            background = UiMotion.rippleBackground(
                this@MainActivity, color(R.color.accent_container), 24,
                color(R.color.accent)
            )
            setTextColor(color(R.color.on_surface))
            UiMotion.pressFeedback(this)
            contentDescription = label
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
            ).apply { topMargin = dp(8) }
        }

    private fun Cursor.stringOrNull(index: Int): String? =
        if (isNull(index)) null else getString(index)?.takeIf { it.isNotBlank() }

    private companion object {
        const val TAB_DIALPAD = 0
        const val TAB_RECENTS = 1
        const val TAB_CONTACTS = 2
        const val TAB_MORE = 3
        const val TAB_CONTACT_DETAIL = 4
        const val REQUEST_ROLE = 4201
        const val REQUEST_PERMISSIONS = 4202
        const val REQUEST_ROLE_FALLBACK = 4203
        const val REQUEST_CALL_LOG = 4204
        const val REQUEST_CONTACTS = 4205
        const val REQUEST_RECORD_AUDIO = 4206
        const val REQUEST_RECORDINGS_FOLDER = 4207
    }
}
