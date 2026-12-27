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
import android.media.AudioAttributes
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
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.AlphaAnimation
import android.view.animation.AnimationSet
import android.view.animation.LayoutAnimationController
import android.view.animation.TranslateAnimation
import android.widget.AbsListView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.core.content.FileProvider
import java.util.concurrent.Executors

/**
 * Redesigned «نداء» dialer shell: One UI × Material 3 Expressive spirit
 * with bundled Cairo (Arabic) + Plus Jakarta Sans (numerals), semantic
 * light/dark surfaces, edge-to-edge WindowInsets, tinted pill bottom nav,
 * sticky ListView adapters, debounced background lookups, and a floating
 * feedback snackbar visible from every tab.
 *
 * Lightweight framework Views only — tuned for Realme 3 (API 29).
 */
class MainActivity : Activity() {

    private lateinit var prefs: DialPrefs
    private lateinit var headerContainer: LinearLayout
    private lateinit var titleText: TextView
    private lateinit var subtitleText: TextView
    private lateinit var headerDivider: View
    private lateinit var activeCallBar: LinearLayout
    private lateinit var activeCallBarTitle: TextView
    private lateinit var activeCallBarSub: TextView
    private lateinit var snackbarView: TextView

    // Dialpad
    private lateinit var setupCard: LinearLayout
    private lateinit var setupText: TextView
    private lateinit var setupDetailsContainer: LinearLayout
    private lateinit var setupPrimaryButton: Button
    private lateinit var setupExpandButton: TextView
    private lateinit var setupDefaultButton: Button
    private lateinit var setupPermissionsButton: Button
    private lateinit var setupNotificationsButton: Button
    private lateinit var setupFullScreenButton: Button
    private var setupExpanded = false
    private lateinit var numberInput: EditText
    private lateinit var dialpadMatchPill: LinearLayout
    private lateinit var dialpadMatchText: TextView
    private lateinit var dialpadAddContactPill: LinearLayout
    private lateinit var simButton: LinearLayout
    private lateinit var simButtonText: TextView
    private lateinit var simSwitchButton: FrameLayout
    private lateinit var simSwitchIcon: ImageView
    private lateinit var simSwitchBadge: TextView
    private lateinit var callButtonSimLabel: TextView
    private lateinit var messageStatus: TextView
    private lateinit var backspaceButton: ImageButton
    private var matchedContactRow: ContactRow? = null

    // More / settings / recordings
    private lateinit var diagnosticsText: TextView
    private lateinit var copyDiagnosticsButton: Button
    private lateinit var proximitySwitch: Switch
    private lateinit var announceCallerSwitch: Switch
    private lateinit var announceUnknownSwitch: Switch
    private lateinit var announceSilentSwitch: Switch
    private lateinit var announceLockSwitch: Switch
    private lateinit var announceRepeatButton: Button
    private lateinit var announceStatusText: TextView
    private lateinit var announceDownloadButton: Button
    private lateinit var autoRecordSwitch: Switch
    private lateinit var speakerAssistSwitch: Switch
    private lateinit var boostVolumeSwitch: Switch
    private lateinit var cubeHelperSwitch: Switch
    private lateinit var cubeAutoSwitch: Switch
    private lateinit var recordingSourceButton: Button
    private lateinit var probeSourcesButton: Button
    private lateinit var recorderHelperButton: Button
    private lateinit var recordingFolderButton: Button
    private lateinit var recordingsHeader: TextView
    private lateinit var recordingsContainer: LinearLayout

    // Navigation & panels
    private val panels = mutableMapOf<Int, View>()
    private val tabContainers = mutableMapOf<Int, LinearLayout>()
    private val tabIcons = mutableMapOf<Int, ImageView>()
    private val tabLabels = mutableMapOf<Int, TextView>()
    private var activeTab = TAB_DIALPAD

    // Recents
    private lateinit var recentsList: ListView
    private lateinit var recentsAdapter: RecentAdapter
    private lateinit var recentsEmptyBox: LinearLayout
    private lateinit var recentsEmptyIcon: ImageView
    private lateinit var recentsEmptyTitle: TextView
    private lateinit var recentsEmptyBody: TextView
    private lateinit var recentsEmptyAction: Button
    private lateinit var recentsAllButton: Button
    private lateinit var recentsMissedButton: Button
    private var recentsMissedOnly = false
    private var recentsAnimatedOnce = false
    private var allRecentRows: List<RecentRow> = emptyList()
    private var recentsLoading = false

    // Contacts
    private lateinit var contactsList: ListView
    private lateinit var contactsAdapter: ContactAdapter
    private lateinit var favoritesScroll: android.widget.HorizontalScrollView
    private lateinit var favoritesRow: LinearLayout
    private lateinit var contactsEmptyBox: LinearLayout
    private lateinit var contactsEmptyTitle: TextView
    private lateinit var contactsEmptyBody: TextView
    private lateinit var contactsEmptyAction: Button
    private lateinit var contactsSearch: EditText
    private lateinit var contactsClearButton: ImageButton
    private var contactsAnimatedOnce = false
    private var allContacts: List<ContactRow> = emptyList()
    private var contactsLoading = false

    // Contact detail
    private lateinit var contactDetailAvatar: TextView
    private lateinit var contactDetailPhoto: ImageView
    private lateinit var contactDetailName: TextView
    private lateinit var contactDetailNumber: TextView
    private lateinit var contactDetailFavIcon: ImageView
    private lateinit var contactDetailFavLabel: TextView
    private var contactDetailRow: ContactRow? = null

    // Runtime state
    private var sims: List<SimAccount> = emptyList()
    private var selectedSim: SimAccount? = null
    private var recentsAsked = false
    private var contactsAsked = false
    private var simPromptedForGoneKey: String? = null
    private var suppressSwitchCallbacks = false
    private var recordingsLoadGen = 0

    // Audio playback
    private var mediaPlayer: MediaPlayer? = null
    private var playingPath: String? = null
    private var activePlayButton: Button? = null
    private var activePlaySeekBar: android.widget.SeekBar? = null
    private var isSeeking = false
    private val recordingPlayButtons = mutableMapOf<String, Button>()
    private val recordingSeekBars = mutableMapOf<String, android.widget.SeekBar>()
    private val recordingMetaCache = LruCache<String, Pair<String?, Long>>(100)

    // Concurrency: keep fast UI lookups separate from slower SAF/media I/O
    private val bgExecutor = Executors.newFixedThreadPool(2)
    private val mediaExecutor = Executors.newSingleThreadExecutor()
    private val uiHandler = Handler(Looper.getMainLooper())
    private var dialpadLookupRunnable: Runnable? = null
    private var snackbarHideRunnable: Runnable? = null
    private val activeCallListener: () -> Unit = {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) refreshActiveCallBar()
        }
    }
    private val activeCallTicker = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            refreshActiveCallBar()
            if (CallSession.currentCall != null) {
                uiHandler.postDelayed(this, 1000L)
            }
        }
    }
    private val playbackTicker = object : Runnable {
        override fun run() {
            val mp = mediaPlayer
            val btn = activePlayButton
            if (mp != null && btn != null && playingPath != null) {
                try {
                    if (mp.isPlaying) {
                        val posMs = mp.currentPosition.toLong()
                        val durMs = mp.duration.toLong().coerceAtLeast(1L)
                        val pos = CallDuration.format(posMs)
                        val dur = CallDuration.format(durMs)
                        btn.text = "إيقاف • $pos / $dur"
                        if (!isSeeking) {
                            activePlaySeekBar?.progress =
                                ((posMs * 1000L) / durMs).toInt().coerceIn(0, 1000)
                        }
                        uiHandler.postDelayed(this, 300L)
                    }
                } catch (_: IllegalStateException) {
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        UiKit.enableEdgeToEdge(window)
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
        suppressSwitchCallbacks = true
        if (::proximitySwitch.isInitialized) {
            proximitySwitch.isChecked = prefs.disableProximityScreenOff
        }
        if (::autoRecordSwitch.isInitialized) {
            autoRecordSwitch.isChecked =
                prefs.autoRecordCalls && CallRecorder.hasPermission(this)
        }
        if (::speakerAssistSwitch.isInitialized) {
            speakerAssistSwitch.isChecked = prefs.speakerAssistOnRecord
        }
        if (::boostVolumeSwitch.isInitialized) {
            boostVolumeSwitch.isChecked = prefs.boostSpeakerVolumeOnRecord
        }
        if (::cubeHelperSwitch.isInitialized) {
            cubeHelperSwitch.isChecked = prefs.cubeHelperModeEnabled
        }
        if (::cubeAutoSwitch.isInitialized) {
            cubeAutoSwitch.isChecked = prefs.cubeAutoSwitchOnSilence
        }
        if (::announceCallerSwitch.isInitialized) {
            announceCallerSwitch.isChecked = prefs.announceCallerEnabled
            announceUnknownSwitch.isChecked = prefs.announceCallerUnknown
            announceSilentSwitch.isChecked = prefs.announceRespectSilent
            announceLockSwitch.isChecked = prefs.announceHideOnLockScreen
            announceRepeatButton.text = "تكرار النطق: ${repeatLabel(prefs.announceRepeatCount)}"
            refreshAnnouncerStatus()
        }
        suppressSwitchCallbacks = false
        if (::recordingSourceButton.isInitialized) {
            refreshRecordingSourceButton()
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
        CallSession.addListener(activeCallListener)
        refreshActiveCallBar()
    }

    override fun onPause() {
        CallSession.removeListener(activeCallListener)
        uiHandler.removeCallbacks(activeCallTicker)
        super.onPause()
    }

    override fun onDestroy() {
        CallSession.removeListener(activeCallListener)
        uiHandler.removeCallbacks(activeCallTicker)
        stopPlayback()
        dialpadLookupRunnable?.let { uiHandler.removeCallbacks(it) }
        snackbarHideRunnable?.let { uiHandler.removeCallbacks(it) }
        bgExecutor.shutdownNow()
        mediaExecutor.shutdownNow()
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
        val incoming = intent?.data?.schemeSpecificPart ?: return
        if (::numberInput.isInitialized) {
            numberInput.setText(NumberSanitizer.sanitize(incoming))
            numberInput.setSelection(numberInput.text.length)
            showTab(TAB_DIALPAD)
        }
    }

    // ------------------------------------------------------------------
    // Shell: Edge-to-edge header, panel stack, floating snackbar, pill nav
    // ------------------------------------------------------------------

    private fun buildShell(): View {
        val outer = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(color(R.color.surface))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        headerContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(color(R.color.surface))
            setPadding(dp(22), dp(14), dp(22), dp(8))
        }
        UiKit.applySystemBarPadding(headerContainer, applyTop = true, applyBottom = false)

        titleText = TextView(this).apply {
            text = "الهاتف"
            textSize = 30f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.on_surface))
        }
        subtitleText = TextView(this).apply {
            textSize = 12.5f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface_variant))
            visibility = View.GONE
        }
        headerContainer.addView(titleText)
        headerContainer.addView(subtitleText)
        root.addView(headerContainer)

        headerDivider = View(this).apply {
            setBackgroundColor(color(R.color.stroke_subtle))
            alpha = 0f
        }
        root.addView(
            headerDivider,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1))
        )

        activeCallBar = buildActiveCallBar()
        root.addView(
            activeCallBar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(18)
                marginEnd = dp(18)
                topMargin = dp(8)
                bottomMargin = dp(4)
            }
        )

        val content = FrameLayout(this)
        root.addView(
            content,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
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
        outer.addView(
            root,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // Floating snackbar pill visible across every tab
        snackbarView = TextView(this).apply {
            textSize = 13.5f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.snackbar_text))
            background = UiKit.rounded(this@MainActivity, color(R.color.snackbar_bg), 24f)
            elevation = dp(8).toFloat()
            setPadding(dp(20), dp(12), dp(20), dp(12))
            visibility = View.GONE
        }
        outer.addView(
            snackbarView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(88)
                marginStart = dp(24)
                marginEnd = dp(24)
            }
        )
        UiKit.applyBottomMarginInset(snackbarView, baseBottomDp = 88)

        showTab(TAB_DIALPAD)
        return outer
    }

    private fun buildActiveCallBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.rippleRect(
                this@MainActivity,
                color(R.color.call_green_container),
                18f,
                0x330EA977,
                color(R.color.call_green),
                1f
            )
            setPadding(dp(14), dp(8), dp(10), dp(8))
            minimumHeight = dp(56)
            visibility = View.GONE
            contentDescription = "العودة إلى شاشة المكالمة الجارية"
            setOnClickListener {
                UiKit.tapHaptic(it)
                startActivity(
                    Intent(this@MainActivity, InCallActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                )
            }
        }
        val icon = ImageView(this).apply {
            setImageDrawable(
                UiKit.tintedIcon(this@MainActivity, R.drawable.ic_phone, color(R.color.call_green), 20)
            )
        }
        bar.addView(
            icon,
            LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(10) }
        )
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        activeCallBarTitle = TextView(this).apply {
            textSize = 14f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.on_surface))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        activeCallBarSub = TextView(this).apply {
            textSize = 12f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.call_green_dark))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(activeCallBarTitle)
        textCol.addView(activeCallBarSub)
        bar.addView(
            textCol,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        val endBtn = ImageButton(this).apply {
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(
                UiKit.tintedIcon(this@MainActivity, R.drawable.ic_call_end, color(R.color.on_call_action), 20)
            )
            background = UiKit.rippleOval(this@MainActivity, color(R.color.call_red), 0x44FFFFFF)
            contentDescription = "إنهاء المكالمة"
            setOnClickListener {
                UiKit.tapHaptic(it)
                CallSession.rejectOrEnd()
            }
        }
        bar.addView(endBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        return bar
    }

    private fun refreshActiveCallBar() {
        if (!::activeCallBar.isInitialized) return
        val call = CallSession.currentCall
        uiHandler.removeCallbacks(activeCallTicker)
        if (call == null || call.state == android.telecom.Call.STATE_DISCONNECTED) {
            activeCallBar.visibility = View.GONE
            return
        }
        val details = call.details
        val number = details?.handle?.schemeSpecificPart
        val title = CallSession.resolvedContactName(number)
            ?: details?.callerDisplayName?.takeIf { it.isNotBlank() }
            ?: number?.takeIf { it.isNotBlank() }
            ?: "مكالمة جارية"
        val connectTime = details?.connectTimeMillis ?: 0L
        val stateText = when (call.state) {
            android.telecom.Call.STATE_RINGING -> "مكالمة واردة • اضغط للرد"
            android.telecom.Call.STATE_DIALING,
            android.telecom.Call.STATE_CONNECTING -> "جارٍ الاتصال… • اضغط للعودة"
            android.telecom.Call.STATE_HOLDING -> "في الانتظار • اضغط للعودة"
            else -> if (connectTime > 0L) {
                val elapsed = CallDuration.elapsedMillis(
                    connectTime,
                    System.currentTimeMillis(),
                    android.os.SystemClock.elapsedRealtime()
                )
                "مكالمة جارية • ${CallDuration.format(elapsed)} • اضغط للعودة"
            } else {
                "مكالمة جارية • اضغط للعودة"
            }
        }
        activeCallBarTitle.text = title
        activeCallBarSub.text = stateText
        activeCallBar.visibility = View.VISIBLE
        uiHandler.postDelayed(activeCallTicker, 1000L)
    }

    private fun showFeedback(message: String) {
        if (::messageStatus.isInitialized) {
            messageStatus.text = message
        }
        if (!::snackbarView.isInitialized || message.isBlank()) return
        snackbarHideRunnable?.let { uiHandler.removeCallbacks(it) }
        snackbarView.text = message
        snackbarView.animate().cancel()
        if (snackbarView.visibility != View.VISIBLE) {
            snackbarView.alpha = 0f
            snackbarView.translationY = dp(12).toFloat()
            snackbarView.visibility = View.VISIBLE
        }
        snackbarView.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(180L)
            .start()
        val hide = Runnable {
            snackbarView.animate()
                .alpha(0f)
                .translationY(dp(12).toFloat())
                .setDuration(200L)
                .withEndAction { snackbarView.visibility = View.GONE }
                .start()
        }
        snackbarHideRunnable = hide
        uiHandler.postDelayed(hide, 2800L)
    }

    private fun buildBottomNav(): View {
        val navWrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(color(R.color.surface_nav))
            elevation = dp(10).toFloat()
        }
        navWrapper.addView(
            View(this).apply { setBackgroundColor(color(R.color.stroke_subtle)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
        )
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(8), dp(6), dp(8), dp(8))
        }
        UiKit.applySystemBarPadding(nav, applyTop = false, applyBottom = true)

        val tabs = listOf(
            Triple(TAB_DIALPAD, "المفاتيح", R.drawable.ic_tab_keypad),
            Triple(TAB_RECENTS, "الأخيرة", R.drawable.ic_tab_recents),
            Triple(TAB_CONTACTS, "الأسماء", R.drawable.ic_tab_contacts),
            Triple(TAB_MORE, "المزيد", R.drawable.ic_tab_more)
        )
        tabs.forEach { (tab, label, iconRes) ->
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumHeight = dp(60)
                setPadding(dp(4), dp(6), dp(4), dp(6))
                contentDescription = label
                isClickable = true
                isFocusable = true
                UiMotion.pressFeedback(this)
                setOnClickListener {
                    UiKit.tapHaptic(it)
                    showTab(tab)
                }
            }
            val pill = FrameLayout(this).apply {
                setPadding(dp(16), dp(4), dp(16), dp(4))
            }
            val icon = ImageView(this).apply {
                tag = iconRes
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            pill.addView(icon, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            val text = TextView(this).apply {
                text = label
                textSize = 11.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
            }
            container.addView(
                pill,
                LinearLayout.LayoutParams(dp(56), dp(30))
            )
            container.addView(
                text,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2) }
            )
            tabContainers[tab] = container
            tabIcons[tab] = icon
            tabLabels[tab] = text
            nav.addView(
                container,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
        }
        navWrapper.addView(nav)
        return navWrapper
    }

    private fun showTab(tab: Int) {
        val previousTab = activeTab
        activeTab = tab
        panels.forEach { (key, panel) ->
            panel.visibility = if (key == tab) View.VISIBLE else View.GONE
        }
        if (tab != previousTab) {
            panels[tab]?.let { UiMotion.enterPanel(it, tab < previousTab) }
            if (::titleText.isInitialized) {
                shrinkTitle(0)
            }
        }
        tabContainers.forEach { (key, container) ->
            val active = key == tab || (tab == TAB_CONTACT_DETAIL && key == TAB_CONTACTS)
            val tint = color(if (active) R.color.accent else R.color.on_surface_variant)
            val iconView = tabIcons[key]
            val iconRes = iconView?.tag as? Int ?: R.drawable.ic_tab_keypad
            iconView?.setImageDrawable(UiKit.tintedIcon(this, iconRes, tint, 22))
            val pill = container.getChildAt(0)
            pill?.background = if (active) {
                UiKit.rounded(this, color(R.color.accent_container), 15f)
            } else {
                null
            }
            tabLabels[key]?.apply {
                setTextColor(tint)
                typeface = UiKit.arabic(this@MainActivity, bold = active)
            }
            if (active && tab != previousTab) {
                pill?.let { UiMotion.pop(it) }
            }
        }
        titleText.text = when (tab) {
            TAB_RECENTS -> "الأخيرة"
            TAB_CONTACTS -> "جهات الاتصال"
            TAB_MORE -> "المزيد"
            TAB_CONTACT_DETAIL -> "جهة الاتصال"
            else -> "الهاتف"
        }
        updateHeaderSubtitle()
        when (tab) {
            TAB_RECENTS -> loadRecents()
            TAB_CONTACTS -> loadContacts()
            TAB_MORE -> refreshRecordings()
        }
    }

    private fun updateHeaderSubtitle() {
        if (!::subtitleText.isInitialized) return
        val text = when (activeTab) {
            TAB_RECENTS -> if (allRecentRows.isNotEmpty()) "${allRecentRows.size} مكالمة" else ""
            TAB_CONTACTS -> {
                if (allContacts.isEmpty()) ""
                else {
                    val query = if (::contactsSearch.isInitialized) contactsSearch.text.toString().trim() else ""
                    if (query.isEmpty()) "${allContacts.size} جهة اتصال"
                    else "${contactsAdapter.count} من ${allContacts.size} جهة اتصال"
                }
            }
            TAB_DIALPAD -> selectedSim?.let { "الشريحة الافتراضية: ${it.label}" } ?: ""
            else -> ""
        }
        subtitleText.text = text
        subtitleText.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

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
                val scrolled = firstVisibleItem * itemHeight - (firstChild?.top ?: 0)
                shrinkTitle(scrolled)
            }

            override fun onScrollStateChanged(view: AbsListView?, state: Int) = Unit
        })
    }

    private fun shrinkTitle(scrollY: Int) {
        val fraction = (scrollY / dp(100).toFloat()).coerceIn(0f, 1f)
        val scale = 1f - 0.24f * fraction
        if (titleText.width > 0) {
            titleText.pivotX = titleText.width.toFloat() // RTL start edge (right)
            titleText.pivotY = titleText.height / 2f
        }
        titleText.scaleX = scale
        titleText.scaleY = scale
        headerDivider.alpha = fraction
    }

    // ------------------------------------------------------------------
    // Dialpad panel
    // ------------------------------------------------------------------

    private fun buildDialpadPanel(): View {
        val scroll = ScrollView(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            isFillViewport = true
            isVerticalScrollBarEnabled = false
        }
        collapsing(scroll)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(4), dp(18), dp(12))
        }
        scroll.addView(column)

        // Compact collapsible setup banner so keypad + Call button ALWAYS stay visible on screen
        setupCard = elevatedCard(strokeColor = color(R.color.accent)).apply {
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val setupHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
        }
        setupHeader.addView(
            iconBadge(R.drawable.ic_shield, R.color.accent, R.color.accent_container, 32),
            LinearLayout.LayoutParams(dp(32), dp(32))
        )
        setupText = TextView(this).apply {
            textSize = 12.5f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.on_surface))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        setupHeader.addView(
            setupText,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(6)
            }
        )
        setupPrimaryButton = Button(this).apply {
            text = "إعداد"
            textSize = 12.5f
            isAllCaps = false
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            background = UiKit.rippleRect(this@MainActivity, color(R.color.accent), 18f, 0x44FFFFFF)
            setTextColor(color(R.color.on_call_action))
            setPadding(dp(12), 0, dp(12), 0)
            minimumHeight = dp(40)
            UiMotion.pressFeedback(this)
        }
        setupHeader.addView(
            setupPrimaryButton,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40))
        )
        setupExpandButton = TextView(this).apply {
            text = "▾"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(color(R.color.accent))
            minimumWidth = dp(40)
            minimumHeight = dp(40)
            contentDescription = "عرض كل خطوات الإعداد"
            setOnClickListener {
                setupExpanded = !setupExpanded
                setupDetailsContainer.visibility = if (setupExpanded) View.VISIBLE else View.GONE
                text = if (setupExpanded) "▴" else "▾"
            }
        }
        setupHeader.addView(setupExpandButton, LinearLayout.LayoutParams(dp(40), dp(40)))
        setupCard.addView(setupHeader)

        setupDetailsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            visibility = View.GONE
        }
        setupDefaultButton = actionButton("تعيين كتطبيق اتصال افتراضي", primary = true) {
            requestDefaultDialer()
        }
        setupDetailsContainer.addView(setupDefaultButton)
        setupPermissionsButton = actionButton("طلب صلاحيات الاتصال") {
            requestCorePermissions()
        }
        setupDetailsContainer.addView(setupPermissionsButton)
        setupNotificationsButton = actionButton("تفعيل إشعارات التطبيق") {
            openNotificationSettings()
        }
        setupDetailsContainer.addView(setupNotificationsButton)
        setupFullScreenButton = actionButton("إذن الإشعار بملء الشاشة") {
            openFullScreenIntentSettings()
        }
        setupDetailsContainer.addView(setupFullScreenButton)
        setupCard.addView(setupDetailsContainer)
        column.addView(setupCard)

        // Spacer pushes keypad comfortably into thumb zone
        column.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        // Number display
        numberInput = EditText(this).apply {
            hint = "اكتب رقم الهاتف"
            textSize = 32f
            typeface = UiKit.numeric(this@MainActivity, bold = true)
            gravity = Gravity.CENTER
            inputType = InputType.TYPE_CLASS_PHONE
            showSoftInputOnFocus = false
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            textDirection = View.TEXT_DIRECTION_LTR
            background = null
            setPadding(dp(12), dp(2), dp(12), dp(2))
            contentDescription = "رقم الهاتف"
            setTextColor(color(R.color.on_surface))
            setHintTextColor(color(R.color.on_surface_variant))
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    updateBackspaceVisual()
                    scheduleDialpadMatch(s?.toString())
                }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            })
        }
        column.addView(
            numberInput,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54))
        )

        // Action pills row under number (matched T9 contact OR Add Contact)
        val dialPillsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
        }
        dialpadMatchPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            background = UiKit.rippleRect(
                this@MainActivity,
                color(R.color.accent_container),
                20f,
                color(R.color.accent_ripple)
            )
            minimumHeight = dp(38)
            setPadding(dp(14), dp(5), dp(14), dp(5))
            visibility = View.GONE
            UiMotion.pressFeedback(this)
            setOnClickListener {
                matchedContactRow?.let { row -> showContactDetail(row) }
            }
        }
        dialpadMatchText = TextView(this).apply {
            textSize = 13f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.accent))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        dialpadMatchPill.addView(dialpadMatchText)
        dialPillsRow.addView(
            dialpadMatchPill,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        dialpadAddContactPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            background = UiKit.rippleRect(
                this@MainActivity,
                color(R.color.surface_elevated),
                20f,
                color(R.color.accent_ripple),
                color(R.color.stroke_subtle),
                1f
            )
            minimumHeight = dp(38)
            setPadding(dp(14), dp(5), dp(14), dp(5))
            visibility = View.GONE
            contentDescription = "إضافة الرقم لجهة اتصال"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                openAddOrEditContactMenu(numberInput.text.toString())
            }
            addView(
                ImageView(this@MainActivity).apply {
                    setImageDrawable(
                        UiKit.tintedIcon(this@MainActivity, R.drawable.ic_person_add, color(R.color.accent), 17)
                    )
                },
                LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(6) }
            )
            addView(TextView(this@MainActivity).apply {
                text = "إضافة لجهة اتصال"
                textSize = 13f
                typeface = UiKit.arabic(this@MainActivity, bold = true)
                setTextColor(color(R.color.accent))
            })
        }
        dialPillsRow.addView(
            dialpadAddContactPill,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        column.addView(
            dialPillsRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
                bottomMargin = dp(4)
            }
        )

        // SIM selector chip (48dp touch height)
        simButton = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            minimumHeight = dp(44)
            background = UiKit.rippleRect(
                this@MainActivity,
                color(R.color.surface_elevated),
                22f,
                color(R.color.accent_ripple),
                color(R.color.stroke_subtle),
                1f
            )
            setPadding(dp(14), dp(6), dp(12), dp(6))
            contentDescription = "تبديل شريحة الاتصال"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                onSimSwitchTapped()
            }
            setOnLongClickListener {
                UiKit.tapHaptic(it)
                pickSim()
                true
            }
        }
        simButton.addView(
            ImageView(this).apply {
                setImageDrawable(UiKit.tintedIcon(this@MainActivity, R.drawable.ic_sim, color(R.color.accent), 17))
            },
            LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(6) }
        )
        simButtonText = TextView(this).apply {
            textSize = 13f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.on_surface))
        }
        simButton.addView(simButtonText)
        simButton.addView(
            ImageView(this).apply {
                setImageDrawable(
                    UiKit.tintedIcon(
                        this@MainActivity,
                        R.drawable.ic_chevron_down,
                        color(R.color.on_surface_variant),
                        17
                    )
                )
            },
            LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginStart = dp(4) }
        )
        column.addView(
            simButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(44)
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(2)
                bottomMargin = dp(8)
            }
        )

        // Tactile 3x4 keypad — FIXED: explicit Gravity.CENTER on digits & letters
        val keys = listOf(
            "1" to " ", "2" to "ABC", "3" to "DEF",
            "4" to "GHI", "5" to "JKL", "6" to "MNO",
            "7" to "PQRS", "8" to "TUV", "9" to "WXYZ",
            "*" to " ", "0" to "+", "#" to " "
        )
        keys.chunked(3).forEach { rowKeys ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
            }
            rowKeys.forEach { (digit, letters) ->
                val key = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = true
                    background = UiKit.rippleRect(
                        this@MainActivity,
                        color(R.color.surface_elevated),
                        22f,
                        color(R.color.accent_ripple),
                        color(R.color.stroke_subtle),
                        1f
                    )
                    UiMotion.pressFeedback(this)
                    contentDescription = when (digit) {
                        "*" -> "نجمة"
                        "#" -> "علامة شباك"
                        else -> "رقم $digit"
                    }
                    setOnClickListener {
                        UiKit.tapHaptic(it)
                        appendDigit(digit)
                    }
                    setOnLongClickListener {
                        when (digit) {
                            "0" -> {
                                UiKit.tapHaptic(it)
                                appendDigit("+")
                                true
                            }
                            in listOf("1", "2", "3", "4", "5", "6", "7", "8", "9") -> {
                                UiKit.tapHaptic(it)
                                handleSpeedDialLongPress(digit[0])
                                true
                            }
                            else -> false
                        }
                    }
                }
                val digitView = TextView(this).apply {
                    text = digit
                    textSize = 25f
                    typeface = UiKit.numeric(this@MainActivity, bold = true)
                    gravity = Gravity.CENTER
                    textAlignment = View.TEXT_ALIGNMENT_CENTER
                    setTextColor(color(R.color.on_surface))
                    includeFontPadding = false
                }
                key.addView(
                    digitView,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
                val subView = TextView(this).apply {
                    text = letters
                    textSize = 10f
                    typeface = UiKit.numeric(this@MainActivity, bold = true)
                    gravity = Gravity.CENTER
                    textAlignment = View.TEXT_ALIGNMENT_CENTER
                    letterSpacing = 0.08f
                    setTextColor(color(R.color.on_surface_variant))
                    includeFontPadding = false
                    visibility = if (letters.isBlank()) View.INVISIBLE else View.VISIBLE
                }
                key.addView(
                    subView,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(2) }
                )
                row.addView(
                    key,
                    LinearLayout.LayoutParams(0, dp(60), 1f).apply {
                        marginStart = dp(4)
                        marginEnd = dp(4)
                        topMargin = dp(4)
                        bottomMargin = dp(4)
                    }
                )
            }
            column.addView(row)
        }

        // Bottom call + backspace row
        val callRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
        }
        backspaceButton = ImageButton(this).apply {
            minimumWidth = dp(58)
            minimumHeight = dp(58)
            alpha = 0.42f
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(
                UiKit.tintedIcon(this@MainActivity, R.drawable.ic_backspace, color(R.color.on_surface), 22)
            )
            background = UiKit.rippleRect(
                this@MainActivity,
                color(R.color.surface_variant),
                29f,
                color(R.color.neutral_ripple)
            )
            contentDescription = "مسح الرقم الأخير"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                val text = numberInput.text.toString()
                if (text.isNotEmpty()) {
                    numberInput.setText(text.dropLast(1))
                    numberInput.setSelection(numberInput.text.length)
                }
            }
            setOnLongClickListener {
                UiKit.tapHaptic(it)
                numberInput.setText("")
                true
            }
        }
        callRow.addView(backspaceButton, LinearLayout.LayoutParams(dp(58), dp(58)))

        // One-tap SIM switch button (mirroring backspace beside the Call button)
        simSwitchButton = FrameLayout(this).apply {
            minimumWidth = dp(58)
            minimumHeight = dp(58)
            isClickable = true
            isFocusable = true
            background = UiKit.rippleOval(
                this@MainActivity,
                color(R.color.accent_container),
                color(R.color.accent_ripple),
                color(R.color.accent),
                1.2f
            )
            contentDescription = "تبديل شريحة الاتصال"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                onSimSwitchTapped()
            }
            setOnLongClickListener {
                UiKit.tapHaptic(it)
                pickSim()
                true
            }
        }
        simSwitchIcon = ImageView(this).apply {
            setImageDrawable(UiKit.tintedIcon(this@MainActivity, R.drawable.ic_sim, color(R.color.accent), 22))
        }
        simSwitchButton.addView(
            simSwitchIcon,
            FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
        )
        simSwitchBadge = TextView(this).apply {
            text = "1"
            textSize = 10f
            typeface = UiKit.numeric(this@MainActivity, bold = true)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.on_call_action))
            background = UiKit.oval(this@MainActivity, color(R.color.accent))
            includeFontPadding = false
        }
        simSwitchButton.addView(
            simSwitchBadge,
            FrameLayout.LayoutParams(dp(18), dp(18), Gravity.BOTTOM or Gravity.END).apply {
                bottomMargin = dp(4)
                marginEnd = dp(4)
            }
        )
        callRow.addView(simSwitchButton, LinearLayout.LayoutParams(dp(58), dp(58)).apply { marginEnd = dp(10) })

        val callButton = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            elevation = dp(4).toFloat()
            background = UiKit.gradientRippleRect(
                this@MainActivity,
                color(R.color.call_green),
                color(R.color.call_green_dark),
                29f,
                0x44FFFFFF
            )
            contentDescription = "اتصال بالرقم"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                placeCallFromPad()
            }
        }
        val callMainLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
        }
        callMainLine.addView(
            ImageView(this).apply {
                setImageDrawable(
                    UiKit.tintedIcon(this@MainActivity, R.drawable.ic_phone, color(R.color.on_call_action), 21)
                )
            },
            LinearLayout.LayoutParams(dp(21), dp(21)).apply { marginEnd = dp(7) }
        )
        callMainLine.addView(TextView(this).apply {
            text = "اتصال"
            textSize = 17f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.on_call_action))
            includeFontPadding = false
        })
        callButton.addView(callMainLine)
        callButtonSimLabel = TextView(this).apply {
            textSize = 10.5f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_call_action))
            alpha = 0.88f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            visibility = View.GONE
        }
        callButton.addView(
            callButtonSimLabel,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(1) }
        )
        callRow.addView(
            callButton,
            LinearLayout.LayoutParams(0, dp(58), 1f)
        )
        // Add backspace at the end (left edge in RTL)
        callRow.removeView(backspaceButton)
        callRow.addView(backspaceButton, LinearLayout.LayoutParams(dp(58), dp(58)).apply { marginStart = dp(10) })
        column.addView(
            callRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )

        messageStatus = TextView(this).apply {
            textSize = 12f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.on_surface_variant))
            setPadding(dp(8), dp(4), dp(8), 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        column.addView(messageStatus)

        return scroll
    }

    private fun handleSpeedDialLongPress(digit: Char) {
        val assigned = prefs.getSpeedDial(digit)
        if (assigned != null) {
            showFeedback(TelecomHelper.placeCall(this, NumberSanitizer.sanitize(assigned), selectedSim))
            return
        }
        val typed = NumberSanitizer.sanitize(numberInput.text.toString())
        if (NumberSanitizer.isDialable(typed)) {
            AlertDialog.Builder(this)
                .setTitle("الاتصال السريع للرقم $digit")
                .setMessage("هل تريد تخصيص الرقم $typed للاتصال السريع عند الضغط المطول على $digit؟")
                .setPositiveButton("تخصيص") { _, _ ->
                    prefs.setSpeedDial(digit, typed)
                    showFeedback("تم تخصيص الرقم $digit للاتصال السريع.")
                }
                .setNegativeButton("إلغاء", null)
                .show()
        } else {
            showFeedback("اكتب رقمًا واضغط مطولًا على $digit لتعيينه اتصال سريع.")
        }
    }

    private fun appendDigit(digit: String) {
        if (digit == "+" && numberInput.text.isNotEmpty()) return
        numberInput.append(digit)
        numberInput.setSelection(numberInput.text.length)
        UiMotion.pop(numberInput)
    }

    private fun updateBackspaceVisual() {
        if (!::backspaceButton.isInitialized) return
        val hasDigits = numberInput.text.isNotEmpty()
        backspaceButton.alpha = if (hasDigits) 1f else 0.4f
        backspaceButton.isEnabled = hasDigits
    }

    private fun placeCallFromPad() {
        val sanitized = NumberSanitizer.sanitize(numberInput.text.toString())
        val status = if (NumberSanitizer.isDialable(sanitized)) {
            TelecomHelper.placeCall(this, sanitized, selectedSim)
        } else {
            "اكتب رقمًا أولًا ثم اضغط اتصال."
        }
        showFeedback(status)
    }

    private fun scheduleDialpadMatch(raw: String?) {
        dialpadLookupRunnable?.let { uiHandler.removeCallbacks(it) }
        if (!::dialpadMatchPill.isInitialized) return
        val sanitized = NumberSanitizer.sanitize(raw.orEmpty())
        if (sanitized.length < 2) {
            matchedContactRow = null
            dialpadMatchPill.visibility = View.GONE
            dialpadAddContactPill.visibility = View.GONE
            return
        }
        val canReadContacts =
            checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        if (!canReadContacts) {
            matchedContactRow = null
            dialpadMatchPill.visibility = View.GONE
            dialpadAddContactPill.visibility = if (sanitized.length >= 3) View.VISIBLE else View.GONE
            return
        }
        val task = Runnable {
            bgExecutor.execute {
                val cachedList = allContacts.ifEmpty { queryContacts() }
                val t9Matches = T9Search.matchContacts(sanitized, cachedList, limit = 3)
                val bestMatch = t9Matches.firstOrNull() ?: run {
                    val identity = ContactLookup.lookup(this, sanitized)
                    identity.displayName?.let { ContactRow(it, sanitized, identity.photoUri, prefs.isFavorite(sanitized)) }
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    val current = NumberSanitizer.sanitize(numberInput.text.toString())
                    if (current != sanitized) return@runOnUiThread
                    if (allContacts.isEmpty() && cachedList.isNotEmpty()) {
                        allContacts = cachedList
                    }
                    if (bestMatch != null) {
                        matchedContactRow = bestMatch
                        val extra = if (t9Matches.size > 1) " (+${t9Matches.size - 1})" else ""
                        dialpadMatchText.text = "${bestMatch.name}$extra  •  عرض"
                        dialpadMatchPill.visibility = View.VISIBLE
                        dialpadAddContactPill.visibility = View.GONE
                    } else {
                        matchedContactRow = null
                        dialpadMatchPill.visibility = View.GONE
                        dialpadAddContactPill.visibility = if (sanitized.length >= 3) View.VISIBLE else View.GONE
                    }
                }
            }
        }
        dialpadLookupRunnable = task
        uiHandler.postDelayed(task, 100L)
    }

    // ------------------------------------------------------------------
    // More: Settings, Recorder, Recordings, Diagnostics, About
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
            setPadding(dp(16), dp(10), dp(16), dp(24))
        }
        scroll.addView(column)

        // Call settings section
        val settingsCard = elevatedCard()
        settingsCard.addView(sectionHeader("إعدادات المكالمات", R.drawable.ic_tune, R.color.accent, R.color.accent_container))
        proximitySwitch = Switch(this).apply {
            text = "إبقاء الشاشة مضاءة دائمًا (حساس القرب معطّل)"
            textSize = 15f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            minimumHeight = dp(52)
            isChecked = prefs.disableProximityScreenOff
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                prefs.disableProximityScreenOff = checked
                CallSession.applyProximityForCurrentCall(this@MainActivity)
                showFeedback(if (checked) "الشاشة ستبقى مضاءة أثناء المكالمة (موصى به لـ Realme 3)." else "تم تفعيل حساس القرب.")
            }
        }
        settingsCard.addView(proximitySwitch)
        settingsCard.addView(bodyText(
            "مفعّل افتراضيًا لأن حساس القرب في جهاز Realme 3 معطّل، لمنع انطفاء الشاشة أثناء المكالمة. اسم وصورة المتصل يظهران بعد منح صلاحية جهات الاتصال من تبويب «الأسماء»."
        ).apply {
            textSize = 12.5f
            setTextColor(color(R.color.on_surface_variant))
            setPadding(0, dp(2), 0, 0)
        })
        column.addView(settingsCard)

        // Recorder settings section
        val recorderCard = elevatedCard()
        recorderCard.addView(sectionHeader("تسجيل المكالمات", R.drawable.ic_mic, R.color.call_red, R.color.call_red_container))
        autoRecordSwitch = Switch(this).apply {
            text = "تسجيل تلقائي عند بدء المكالمة"
            textSize = 15f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            minimumHeight = dp(52)
            isChecked = prefs.autoRecordCalls && CallRecorder.hasPermission(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                if (checked && !CallRecorder.hasPermission(this@MainActivity)) {
                    suppressSwitchCallbacks = true
                    isChecked = false
                    suppressSwitchCallbacks = false
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_RECORD_AUDIO)
                    return@setOnCheckedChangeListener
                }
                prefs.autoRecordCalls = checked
                showFeedback(if (checked) "التسجيل التلقائي مفعّل بمؤشر ظاهر." else "تم إيقاف التسجيل التلقائي.")
            }
        }
        recorderCard.addView(autoRecordSwitch)

        speakerAssistSwitch = Switch(this).apply {
            text = "تشغيل المكبر تلقائيًا لالتقاط الطرف الآخر"
            textSize = 14.5f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            minimumHeight = dp(52)
            isChecked = prefs.speakerAssistOnRecord
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                prefs.speakerAssistOnRecord = checked
                showFeedback(
                    if (checked) "سيتم تحويل المكالمة للمكبر أثناء التسجيل وإرجاعها بعده."
                    else "تم إيقاف التحويل التلقائي للمكبر."
                )
            }
        }
        recorderCard.addView(speakerAssistSwitch)

        boostVolumeSwitch = Switch(this).apply {
            text = "رفع صوت المكبر تلقائيًا (90%) عند التسجيل"
            textSize = 14.5f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            minimumHeight = dp(52)
            isChecked = prefs.boostSpeakerVolumeOnRecord
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                prefs.boostSpeakerVolumeOnRecord = checked
                showFeedback(
                    if (checked) "سيتم رفع صوت المكبر تلقائيًا أثناء التسجيل وإرجاعه بعده."
                    else "تم إيقاف الرفع التلقائي لصوت المكبر."
                )
            }
        }
        recorderCard.addView(boostVolumeSwitch)

        // Honest, actionable Realme 3 / Android 10 / Realme UI 1.0 explanation card
        val recTipBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = UiKit.rounded(
                this@MainActivity,
                color(R.color.warning_container),
                14f,
                color(R.color.warning_amber),
                0.8f
            )
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        recTipBox.addView(TextView(this).apply {
            text = "توافق التسجيل على Realme 3 (Realme UI 1.0)"
            textSize = 13f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.warning_amber))
        })
        recTipBox.addView(TextView(this).apply {
            text = "تطبيق الهاتف الأصلي يملك صلاحية نظام خاصة لخط المكالمة لا تُمنح لتطبيقات الطرف الثالث على Android 10 بدون روت. لذلك يوفّر «نداء» محركًا متعددًا (AMR-WB / AMR-NB / AAC / PCM WAV + تعزيز صوت AGC + رفع صوت المكبر) ومؤشر صوت مباشر أثناء المكالمة. اضغط «فحص توافق مصادر التسجيل» أثناء مكالمة فعلية لمعرفة أفضل مصدر يعمل على إصدار جهازك."
            textSize = 12f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            setPadding(0, dp(3), 0, 0)
        })
        recorderCard.addView(
            recTipBox,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(4)
            }
        )

        // Cube ACR Helper-style App Connector card
        val cubeCard = elevatedCard()
        cubeCard.addView(
            sectionHeader(
                "مساعد تسجيل نداء (Cube ACR Helper)",
                R.drawable.ic_shield,
                R.color.accent,
                R.color.accent_container
            )
        )
        cubeCard.addView(bodyText(
            "وضع بديل مستوحى من Cube ACR App Connector: يراقب حالة المكالمات وتطبيقات الاتصال الاختيارية (واتساب، تيليجرام، فايبر، ماسنجر) بدون قراءة نصوص الشاشة، ويحوّل تلقائيًا لمحرك PCM + AGC إذا كتم النظام قناة VOICE_CALL."
        ).apply {
            textSize = 12f
            setTextColor(color(R.color.on_surface_variant))
        })
        cubeHelperSwitch = Switch(this).apply {
            text = "تفعيل وضع App Connector (بديل Cube ACR Helper)"
            textSize = 14.5f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            minimumHeight = dp(52)
            isChecked = prefs.cubeHelperModeEnabled
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                prefs.cubeHelperModeEnabled = checked
                refreshRecorderHelperButton()
                showFeedback(
                    if (checked) "تم تفعيل وضع App Connector. تأكد من تفعيله في إمكانية الوصول."
                    else "تم إيقاف وضع App Connector."
                )
            }
        }
        cubeCard.addView(cubeHelperSwitch)

        cubeAutoSwitch = Switch(this).apply {
            text = "تحويل تلقائي إلى PCM + AGC عند صمت خط المكالمة"
            textSize = 14f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            minimumHeight = dp(52)
            isChecked = prefs.cubeAutoSwitchOnSilence
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                prefs.cubeAutoSwitchOnSilence = checked
            }
        }
        cubeCard.addView(cubeAutoSwitch)

        recorderHelperButton = actionButton("") {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: Exception) {
                showFeedback("افتح إعدادات إمكانية الوصول وفعّل مساعد تسجيل نداء.")
            }
        }
        cubeCard.addView(recorderHelperButton)
        refreshRecorderHelperButton()

        cubeCard.addView(actionButton("إعدادات البطارية (منع إيقاف المساعد في Realme UI)", subtle = true) {
            try {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                )
            } catch (_: Exception) {
                showFeedback("افتح معلومات التطبيق > استهلاك البطارية > السماح بالعمل في الخلفية.")
            }
        })
        cubeCard.addView(actionButton("خطوات التفعيل الكاملة (3 خطوات)", subtle = true) {
            AlertDialog.Builder(this)
                .setTitle("تفعيل مساعد التسجيل على Realme UI 1.0")
                .setMessage(
                    "1) فعّل خيار «App Connector» أعلاه ثم افتح إعدادات إمكانية الوصول وفعّل «مساعد تسجيل نداء».\n\n" +
                    "2) من «إعدادات البطارية» اسمح للتطبيق بالعمل في الخلفية بدون قيود (Allow background activity).\n\n" +
                    "3) افتح التطبيقات المفتوحة (Recent Apps) واضغط على أيقونة «نداء» ثم اختر «قفل / Lock» حتى لا يقتله مدير الهاتف.\n\n" +
                    "ملاحظة: التطبيق لا يقرأ الشاشة أو الرسائل أو كلمات السر."
                )
                .setPositiveButton("حسنًا", null)
                .show()
        })

        recordingSourceButton = actionButton("") {
            pickRecordingSourceMode()
        }
        recorderCard.addView(recordingSourceButton)
        refreshRecordingSourceButton()

        probeSourcesButton = actionButton("فحص توافق مصادر التسجيل على جهازك", primary = true) {
            runRecordingCompatibilityProbe()
        }
        recorderCard.addView(probeSourcesButton)

        recordingFolderButton = actionButton("مكان الحفظ: ${CallRecorder.selectedFolderLabel(this)}") {
            @Suppress("DEPRECATION")
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                },
                REQUEST_RECORDINGS_FOLDER
            )
        }
        recorderCard.addView(recordingFolderButton)
        recorderCard.addView(actionButton("الرجوع لمجلد التطبيق الافتراضي", subtle = true) {
            prefs.recordingsTreeUri = null
            recordingFolderButton.text = "مكان الحفظ: ${CallRecorder.selectedFolderLabel(this)}"
            recordingMetaCache.evictAll()
            refreshRecordings()
            showFeedback("تم اختيار مجلد التطبيق الافتراضي.")
        })
        column.addView(recorderCard)
        column.addView(cubeCard)

        // Egyptian Arabic Caller Name Announcer card
        val ttsCard = elevatedCard()
        ttsCard.addView(
            sectionHeader(
                "نطق اسم المتصل (عربي مصري)",
                R.drawable.ic_volume_up,
                R.color.call_green,
                R.color.call_green_container
            )
        )
        announceStatusText = bodyText("جارٍ فحص صوت العربي في محرك النطق…").apply {
            textSize = 12.5f
            setTextColor(color(R.color.on_surface_variant))
        }
        ttsCard.addView(announceStatusText)

        announceCallerSwitch = Switch(this).apply {
            text = "نطق اسم المتصل بالعربي المصري"
            textSize = 15f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            minimumHeight = dp(52)
            isChecked = prefs.announceCallerEnabled
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                prefs.announceCallerEnabled = checked
                showFeedback(
                    if (checked) "سيتم نطق «مكالمة جاية من…» عند الرنين."
                    else "تم إيقاف نطق اسم المتصل."
                )
            }
        }
        ttsCard.addView(announceCallerSwitch)

        announceUnknownSwitch = Switch(this).apply {
            text = "قراءة أرقام المتصل غير المسجل"
            textSize = 14f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            minimumHeight = dp(48)
            isChecked = prefs.announceCallerUnknown
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                prefs.announceCallerUnknown = checked
            }
        }
        ttsCard.addView(announceUnknownSwitch)

        announceSilentSwitch = Switch(this).apply {
            text = "احترام الوضع الصامت والاهتزاز"
            textSize = 14f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            minimumHeight = dp(48)
            isChecked = prefs.announceRespectSilent
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                prefs.announceRespectSilent = checked
            }
        }
        ttsCard.addView(announceSilentSwitch)

        announceLockSwitch = Switch(this).apply {
            text = "إخفاء الاسم على شاشة القفل (خصوصية)"
            textSize = 14f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            minimumHeight = dp(48)
            isChecked = prefs.announceHideOnLockScreen
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                prefs.announceHideOnLockScreen = checked
            }
        }
        ttsCard.addView(announceLockSwitch)

        announceRepeatButton = actionButton("تكرار النطق: ${repeatLabel(prefs.announceRepeatCount)}", subtle = true) {
            val options = arrayOf("مرة واحدة", "مرتين", "3 مرات")
            AlertDialog.Builder(this)
                .setTitle("عدد مرات نطق اسم المتصل")
                .setSingleChoiceItems(options, prefs.announceRepeatCount - 1) { dialog, which ->
                    prefs.announceRepeatCount = which + 1
                    announceRepeatButton.text = "تكرار النطق: ${repeatLabel(prefs.announceRepeatCount)}"
                    dialog.dismiss()
                }
                .setNegativeButton("إلغاء", null)
                .show()
        }
        ttsCard.addView(announceRepeatButton)

        ttsCard.addView(actionButton("جرّب النطق بالعربي المصري", primary = true) {
            CallerAnnouncer.testEgyptianVoice(this) { status ->
                updateAnnouncerStatusUi(status)
                if (status == CallerAnnouncer.Status.MISSING_ARABIC_DATA) {
                    showFeedback("حمّل حزمة الصوت العربي من الزر بالأسفل أولًا.")
                } else if (status == CallerAnnouncer.Status.ERROR) {
                    showFeedback("محرك النطق غير متاح على الجهاز.")
                } else {
                    showFeedback("يتم تشغيل مثال باللهجة المصرية…")
                }
            }
        })
        announceDownloadButton = actionButton("تحميل صوت العربي في إعدادات النطق", subtle = true) {
            openTtsSettings(installData = true)
        }.apply { visibility = View.GONE }
        ttsCard.addView(announceDownloadButton)
        column.addView(ttsCard)
        refreshAnnouncerStatus()

        // Saved recordings section
        val recordingsCard = elevatedCard()
        val recHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
        }
        recHeaderRow.addView(
            iconBadge(R.drawable.ic_folder, R.color.accent, R.color.accent_container, 36),
            LinearLayout.LayoutParams(dp(36), dp(36))
        )
        recordingsHeader = TextView(this).apply {
            text = "التسجيلات المحفوظة"
            textSize = 16.5f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.on_surface))
        }
        recHeaderRow.addView(
            recordingsHeader,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(10)
            }
        )
        recordingsCard.addView(recHeaderRow)
        recordingsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        recordingsCard.addView(recordingsContainer)
        column.addView(recordingsCard)

        // Diagnostics section
        val diagCard = elevatedCard()
        diagCard.addView(sectionHeader("التشخيص والنظام", R.drawable.ic_shield, R.color.warning_amber, R.color.warning_container))
        diagCard.addView(actionButton("عرض / إخفاء التشخيص") {
            val showing = diagnosticsText.visibility == View.VISIBLE
            diagnosticsText.visibility = if (showing) View.GONE else View.VISIBLE
            copyDiagnosticsButton.visibility = if (showing) View.GONE else View.VISIBLE
            if (!showing) {
                diagnosticsText.text = diagnostics()
                UiMotion.enterPanel(diagnosticsText, true)
            }
        })
        diagnosticsText = TextView(this).apply {
            visibility = View.GONE
            setTextIsSelectable(true)
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(color(R.color.on_surface))
            background = UiKit.rounded(this@MainActivity, color(R.color.surface_variant), 14f)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        diagCard.addView(
            diagnosticsText,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )
        copyDiagnosticsButton = actionButton("نسخ تقرير التشخيص", subtle = true) {
            val clipboard = getSystemService(ClipboardManager::class.java)
            clipboard?.setPrimaryClip(ClipData.newPlainText("تشخيص نداء", diagnosticsText.text))
            showFeedback("تم نسخ تقرير التشخيص.")
        }.apply { visibility = View.GONE }
        diagCard.addView(copyDiagnosticsButton)
        column.addView(diagCard)

        // About card
        val versionName = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: "0.9.0"
        val aboutCard = elevatedCard()
        aboutCard.addView(sectionHeader("عن «نداء» • v$versionName", R.drawable.ic_info, R.color.accent, R.color.accent_container))
        aboutCard.addView(bodyText(
            "تطبيق اتصال خفيف مصمم خصيصًا لـ Realme 3 (Android 10). لا يستخدم الإنترنت ولا يرفع أي بيانات؛ جهات الاتصال وسجل المكالمات للقراءة فقط من الجهاز."
        ).apply {
            textSize = 13f
            setTextColor(color(R.color.on_surface_variant))
            setPadding(0, dp(4), 0, 0)
        })
        column.addView(aboutCard)
        return scroll
    }

    private fun refreshRecordingSourceButton() {
        val mode = CallRecorder.SourceMode.fromKey(prefs.recordingSourceMode)
        recordingSourceButton.text = "مصدر التسجيل: ${mode.label}"
    }

    private fun pickRecordingSourceMode() {
        val modes = CallRecorder.SourceMode.values()
        val labels = modes.map { "${it.label}\n${it.detail}" }.toTypedArray()
        val checked = modes.indexOfFirst { it.key == prefs.recordingSourceMode }.coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("اختر مصدر تسجيل المكالمات")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                prefs.recordingSourceMode = modes[which].key
                refreshRecordingSourceButton()
                showFeedback("تم اختيار: ${modes[which].label}")
                dialog.dismiss()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun runRecordingCompatibilityProbe() {
        if (!CallRecorder.hasPermission(this)) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_RECORD_AUDIO)
            return
        }
        probeSourcesButton.isEnabled = false
        probeSourcesButton.text = "جارٍ فحص مصادر الصوت…"
        mediaExecutor.execute {
            val report = CallRecorder.runCompatibilityProbe(this)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                probeSourcesButton.isEnabled = true
                probeSourcesButton.text = "فحص توافق مصادر التسجيل على جهازك"
                AlertDialog.Builder(this)
                    .setTitle("تقرير توافق التسجيل")
                    .setMessage(report)
                    .setPositiveButton("نسخ النتيجة") { _, _ ->
                        val clipboard = getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(ClipData.newPlainText("فحص تسجيل نداء", report))
                        showFeedback("تم نسخ نتيجة الفحص.")
                    }
                    .setNegativeButton("إغلاق", null)
                    .show()
            }
        }
    }

    private fun repeatLabel(count: Int): String = when (count) {
        1 -> "مرة واحدة"
        3 -> "3 مرات"
        else -> "مرتين"
    }

    private fun refreshAnnouncerStatus() {
        if (!::announceStatusText.isInitialized) return
        CallerAnnouncer.checkAvailability(this) { status ->
            if (!isFinishing && !isDestroyed) updateAnnouncerStatusUi(status)
        }
    }

    private fun updateAnnouncerStatusUi(status: CallerAnnouncer.Status) {
        if (!::announceStatusText.isInitialized) return
        announceStatusText.text = CallerAnnouncer.statusLabel(status)
        announceStatusText.setTextColor(
            color(
                when (status) {
                    CallerAnnouncer.Status.READY_EG, CallerAnnouncer.Status.READY_AR -> R.color.call_green
                    CallerAnnouncer.Status.MISSING_ARABIC_DATA -> R.color.warning_amber
                    CallerAnnouncer.Status.ERROR -> R.color.call_red
                }
            )
        )
        announceDownloadButton.visibility =
            if (status == CallerAnnouncer.Status.MISSING_ARABIC_DATA) View.VISIBLE else View.GONE
    }

    private fun openTtsSettings(installData: Boolean) {
        val candidates = if (installData) {
            listOf(
                Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA),
                Intent("com.android.settings.TTS_SETTINGS")
            )
        } else {
            listOf(Intent("com.android.settings.TTS_SETTINGS"))
        }
        for (intent in candidates) {
            try {
                startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
        showFeedback("افتح الإعدادات > اللغة والإدخال > تحويل النص إلى كلام لتثبيت صوت العربي.")
    }

    private fun refreshRecorderHelperButton() {
        val enabled = RecorderAccessibilityService.isEnabled(this)
        val connected = RecorderAccessibilityService.isConnected
        val voipNote = RecorderAccessibilityService.activeVoipApp?.let { " • $it" }.orEmpty()
        when {
            connected -> {
                recorderHelperButton.text = "مساعد App Connector: مفعّل ومتصل ✓$voipNote"
                recorderHelperButton.setTextColor(color(R.color.call_green))
            }
            enabled -> {
                recorderHelperButton.text = "مساعد App Connector: مفعّل لكن أوقفه النظام — راجع البطارية"
                recorderHelperButton.setTextColor(color(R.color.warning_amber))
            }
            else -> {
                recorderHelperButton.text = "تفعيل مساعد App Connector (إمكانية الوصول)"
                recorderHelperButton.setTextColor(color(R.color.on_surface))
            }
        }
    }

    /** Loads recordings on dedicated mediaExecutor so SAF IPC never stalls UI lookups. */
    private fun refreshRecordings() {
        if (!::recordingsContainer.isInitialized) return
        val gen = ++recordingsLoadGen
        mediaExecutor.execute {
            val items = runCatching { CallRecorder.listRecordings(this) }.getOrDefault(emptyList())
            runOnUiThread {
                if (isFinishing || isDestroyed || gen != recordingsLoadGen) return@runOnUiThread
                renderRecordings(items, gen)
            }
        }
    }

    private fun renderRecordings(items: List<CallRecorder.RecordingFile>, gen: Int) {
        recordingsContainer.removeAllViews()
        recordingPlayButtons.clear()
        recordingSeekBars.clear()
        activePlayButton = null
        activePlaySeekBar = null

        recordingsHeader.text = when {
            items.isEmpty() -> "التسجيلات المحفوظة"
            items.size <= 30 -> "التسجيلات المحفوظة (${items.size})"
            else -> "التسجيلات المحفوظة (أحدث 30 من ${items.size})"
        }
        if (items.isEmpty()) {
            val emptyRow = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(0, dp(18), 0, dp(10))
            }
            emptyRow.addView(
                iconBadge(R.drawable.ic_mic, R.color.on_surface_variant, R.color.surface_variant, 48),
                LinearLayout.LayoutParams(dp(48), dp(48))
            )
            emptyRow.addView(bodyText("لا توجد تسجيلات محفوظة بعد.").apply {
                textSize = 13.5f
                setTextColor(color(R.color.on_surface_variant))
                setPadding(0, dp(8), 0, 0)
                gravity = Gravity.CENTER
            })
            recordingsContainer.addView(emptyRow)
            return
        }

        items.take(30).forEachIndexed { index, rec ->
            if (index > 0) {
                recordingsContainer.addView(
                    View(this).apply { setBackgroundColor(color(R.color.stroke_subtle)) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
                        topMargin = dp(8)
                        bottomMargin = dp(4)
                    }
                )
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                setPadding(0, dp(8), 0, dp(4))
            }
            val whenText = UiKit.relativeTimeLabel(rec.lastModifiedMillis)
            val sizeText = CallRecorder.formatFileSize(rec.sizeBytes)
            val number = CallRecorder.extractNumberFromFileName(rec.name)

            val titleView = TextView(this).apply {
                text = number ?: rec.name
                textSize = 15f
                typeface = if (number != null) UiKit.numeric(this@MainActivity, bold = true)
                else UiKit.arabic(this@MainActivity, bold = true)
                setTextColor(color(R.color.on_surface))
                textDirection = View.TEXT_DIRECTION_LTR
                gravity = Gravity.START
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            }
            val metaView = TextView(this).apply {
                text = "$whenText • $sizeText"
                textSize = 12.5f
                typeface = UiKit.arabic(this@MainActivity, bold = false)
                setTextColor(color(R.color.on_surface_variant))
            }
            val seekBar = android.widget.SeekBar(this).apply {
                max = 1000
                progress = 0
                visibility = if (playingPath == rec.key) View.VISIBLE else View.GONE
                contentDescription = "تقديم أو ترجيع التسجيل"
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {
                        isSeeking = true
                    }
                    override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) = Unit
                    override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {
                        val mp = mediaPlayer
                        if (mp != null && playingPath == rec.key && sb != null) {
                            runCatching {
                                val target = (mp.duration.toLong() * sb.progress) / 1000L
                                mp.seekTo(target.toInt())
                            }
                        }
                        isSeeking = false
                    }
                })
            }
            row.addView(titleView)
            row.addView(metaView)
            row.addView(
                seekBar,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(4)
                }
            )

            val cacheKey = "${rec.key}|${rec.lastModifiedMillis}|${rec.sizeBytes}"
            val cached = recordingMetaCache.get(cacheKey)
            if (cached != null) {
                applyRecordingMeta(titleView, metaView, number, whenText, sizeText, cached)
            } else {
                mediaExecutor.execute {
                    val contactName = number?.let { ContactLookup.lookup(this, it).displayName }
                    val durationMs = CallRecorder.readDurationMillis(this, rec)
                    val pair = contactName to durationMs
                    recordingMetaCache.put(cacheKey, pair)
                    runOnUiThread {
                        if (isFinishing || isDestroyed || gen != recordingsLoadGen) return@runOnUiThread
                        applyRecordingMeta(titleView, metaView, number, whenText, sizeText, pair)
                    }
                }
            }

            val buttons = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                gravity = Gravity.CENTER_VERTICAL
            }
            val isPlaying = playingPath == rec.key
            val playBtn = Button(this).apply {
                text = if (isPlaying) "إيقاف" else "تشغيل"
                textSize = 13.5f
                isAllCaps = false
                typeface = UiKit.arabic(this@MainActivity, bold = true)
                background = UiKit.rippleRect(
                    this@MainActivity,
                    color(if (isPlaying) R.color.accent else R.color.accent_container),
                    20f,
                    color(R.color.accent_ripple)
                )
                setTextColor(color(if (isPlaying) R.color.on_call_action else R.color.accent))
                UiMotion.pressFeedback(this)
                setOnClickListener {
                    UiKit.tapHaptic(it)
                    togglePlayback(rec)
                }
            }
            recordingPlayButtons[rec.key] = playBtn
            recordingSeekBars[rec.key] = seekBar
            if (isPlaying) {
                activePlayButton = playBtn
                activePlaySeekBar = seekBar
                uiHandler.removeCallbacks(playbackTicker)
                uiHandler.post(playbackTicker)
            }

            val shareBtn = ImageButton(this).apply {
                minimumWidth = dp(48)
                minimumHeight = dp(48)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = "مشاركة التسجيل"
                setImageDrawable(
                    UiKit.tintedIcon(this@MainActivity, R.drawable.ic_share, color(R.color.accent), 20)
                )
                background = UiKit.rippleOval(
                    this@MainActivity,
                    color(R.color.surface_variant),
                    color(R.color.accent_ripple)
                )
                UiMotion.pressFeedback(this)
                setOnClickListener {
                    UiKit.tapHaptic(it)
                    shareRecording(rec)
                }
            }
            val deleteBtn = ImageButton(this).apply {
                minimumWidth = dp(48)
                minimumHeight = dp(48)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = "حذف التسجيل"
                setImageDrawable(
                    UiKit.tintedIcon(this@MainActivity, R.drawable.ic_delete, color(R.color.call_red), 20)
                )
                background = UiKit.rippleOval(
                    this@MainActivity,
                    color(R.color.call_red_container),
                    color(R.color.call_red)
                )
                UiMotion.pressFeedback(this)
                setOnClickListener {
                    UiKit.tapHaptic(it)
                    confirmDeleteRecording(rec)
                }
            }

            buttons.addView(
                playBtn,
                LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) }
            )
            buttons.addView(
                shareBtn,
                LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(6) }
            )
            buttons.addView(
                deleteBtn,
                LinearLayout.LayoutParams(dp(48), dp(48))
            )
            row.addView(
                buttons,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            )
            recordingsContainer.addView(row)
        }
    }

    private fun applyRecordingMeta(
        titleView: TextView,
        metaView: TextView,
        number: String?,
        whenText: String,
        sizeText: String,
        meta: Pair<String?, Long>
    ) {
        val (contactName, durationMs) = meta
        if (contactName != null && number != null) {
            titleView.text = "$contactName • $number"
            titleView.typeface = UiKit.arabic(this, bold = true)
            titleView.textDirection = View.TEXT_DIRECTION_RTL
        }
        if (durationMs > 0L) {
            metaView.text = "$whenText • ${CallDuration.format(durationMs)} • $sizeText"
        }
    }

    private fun shareRecording(rec: CallRecorder.RecordingFile) {
        try {
            val uri = rec.uri ?: FileProvider.getUriForFile(
                this, "$packageName.fileprovider", rec.file!!
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = CallRecorder.mimeTypeFor(rec.name)
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "مشاركة التسجيل"))
        } catch (_: Exception) {
            showFeedback("تعذّرت مشاركة التسجيل.")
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
            val btn = recordingPlayButtons[path]
            val bar = recordingSeekBars[path]
            playingPath = path
            activePlayButton = btn
            activePlaySeekBar = bar
            btn?.text = "جارٍ التحميل…"
            btn?.background = UiKit.rippleRect(this, color(R.color.accent), 20f, 0x44FFFFFF)
            btn?.setTextColor(color(R.color.on_call_action))
            bar?.progress = 0
            bar?.visibility = View.VISIBLE

            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                if (recording.uri != null) setDataSource(this@MainActivity, recording.uri)
                else setDataSource(recording.file!!.absolutePath)
                setOnPreparedListener { mp ->
                    if (playingPath != path || isFinishing || isDestroyed) return@setOnPreparedListener
                    mp.start()
                    activePlayButton?.text = "إيقاف"
                    uiHandler.removeCallbacks(playbackTicker)
                    uiHandler.post(playbackTicker)
                }
                setOnCompletionListener { stopPlayback() }
                setOnErrorListener { _, _, _ ->
                    stopPlayback()
                    showFeedback("تعذّر تشغيل التسجيل.")
                    true
                }
                prepareAsync()
            }
        } catch (_: Exception) {
            stopPlayback()
            showFeedback("تعذّر تشغيل التسجيل.")
        }
    }

    private fun stopPlayback() {
        uiHandler.removeCallbacks(playbackTicker)
        isSeeking = false
        activePlayButton?.let { btn ->
            btn.text = "تشغيل"
            btn.background = UiKit.rippleRect(
                this, color(R.color.accent_container), 20f, color(R.color.accent_ripple)
            )
            btn.setTextColor(color(R.color.accent))
        }
        activePlaySeekBar?.let { bar ->
            bar.progress = 0
            bar.visibility = View.GONE
        }
        activePlayButton = null
        activePlaySeekBar = null
        try { mediaPlayer?.stop() } catch (_: Exception) {}
        try { mediaPlayer?.release() } catch (_: Exception) {}
        mediaPlayer = null
        playingPath = null
    }

    private fun confirmDeleteRecording(rec: CallRecorder.RecordingFile) {
        AlertDialog.Builder(this)
            .setTitle("حذف التسجيل")
            .setMessage("هل تريد حذف ${rec.name}؟")
            .setPositiveButton("حذف") { _, _ ->
                if (playingPath == rec.key) stopPlayback()
                bgExecutor.execute {
                    val deleted = runCatching {
                        if (rec.uri != null) {
                            contentResolver.delete(rec.uri, null, null) > 0
                        } else {
                            rec.file?.delete() == true
                        }
                    }.getOrDefault(false)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (deleted) {
                            recordingMetaCache.evictAll()
                            refreshRecordings()
                            showFeedback("تم حذف التسجيل.")
                        } else {
                            showFeedback("تعذّر حذف التسجيل؛ قد يكون المجلد غير متاح.")
                        }
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    // ------------------------------------------------------------------
    // SIM selection (saved default, never silently overwritten)
    // ------------------------------------------------------------------

    private fun refreshSims() {
        if (!::simButton.isInitialized) return
        sims = TelecomHelper.simAccounts(this)
        val savedKey = prefs.selectedSimKey
        val choice = SimSelection.choose(savedKey, sims.map { it.key })
        selectedSim = sims.firstOrNull { it.key == choice.key }
        if (choice.savedChoiceGone) {
            showFeedback("الشريحة المحفوظة غير متاحة؛ النظام يختار حتى تحدد شريحة.")
            if (sims.size > 1 && simPromptedForGoneKey != savedKey) {
                simPromptedForGoneKey = savedKey
                pickSim()
            }
        }
        simButton.visibility = if (sims.size <= 1) View.GONE else View.VISIBLE
        simButtonText.text = when {
            sims.isEmpty() -> ""
            selectedSim != null -> "${selectedSim!!.label}  ⇄"
            choice.savedChoiceGone -> "اختر شريحة"
            else -> "اختيار النظام"
        }
        simButton.isEnabled = sims.isNotEmpty()
        updateSimSwitchUi()
        updateHeaderSubtitle()
    }

    private fun updateSimSwitchUi() {
        if (!::simSwitchButton.isInitialized) return
        val activeIndex = sims.indexOfFirst { it.key == selectedSim?.key }
        val active = activeIndex >= 0
        when {
            sims.isEmpty() -> {
                simSwitchBadge.text = "!"
                simSwitchBadge.background = UiKit.oval(this, color(R.color.on_surface_variant))
                simSwitchIcon.setImageDrawable(
                    UiKit.tintedIcon(this, R.drawable.ic_sim, color(R.color.on_surface_variant), 22)
                )
                simSwitchButton.background = UiKit.rippleOval(
                    this,
                    color(R.color.surface_variant),
                    color(R.color.neutral_ripple),
                    color(R.color.stroke_subtle),
                    1f
                )
                simSwitchButton.contentDescription = "لا توجد شرائح متاحة — اضغط لمنح الصلاحية"
                if (::callButtonSimLabel.isInitialized) callButtonSimLabel.visibility = View.GONE
            }
            active -> {
                val slotNum = (activeIndex + 1).toString()
                val accentRes = if (activeIndex == 0) R.color.accent else R.color.call_green
                val containerRes = if (activeIndex == 0) R.color.accent_container else R.color.call_green_container
                simSwitchBadge.text = slotNum
                simSwitchBadge.background = UiKit.oval(this, color(accentRes))
                simSwitchIcon.setImageDrawable(
                    UiKit.tintedIcon(this, R.drawable.ic_sim, color(accentRes), 22)
                )
                simSwitchButton.background = UiKit.rippleOval(
                    this,
                    color(containerRes),
                    color(R.color.accent_ripple),
                    color(accentRes),
                    1.2f
                )
                simSwitchButton.contentDescription =
                    "الشريحة الحالية: ${selectedSim!!.label}. اضغط للتبديل، واضغط مطولًا للاختيار."
                if (::callButtonSimLabel.isInitialized) {
                    callButtonSimLabel.text = selectedSim!!.label
                    callButtonSimLabel.visibility = View.VISIBLE
                }
            }
            else -> {
                simSwitchBadge.text = "⇄"
                simSwitchBadge.background = UiKit.oval(this, color(R.color.warning_amber))
                simSwitchIcon.setImageDrawable(
                    UiKit.tintedIcon(this, R.drawable.ic_sim, color(R.color.warning_amber), 22)
                )
                simSwitchButton.background = UiKit.rippleOval(
                    this,
                    color(R.color.warning_container),
                    color(R.color.accent_ripple),
                    color(R.color.warning_amber),
                    1.2f
                )
                simSwitchButton.contentDescription = "اختيار النظام — اضغط لتحديد شريحة"
                if (::callButtonSimLabel.isInitialized) {
                    callButtonSimLabel.text = "اختيار النظام"
                    callButtonSimLabel.visibility = View.VISIBLE
                }
            }
        }
    }

    /** Instant one-tap cycle between available SIM cards (falls back to dialog if 3+). */
    private fun onSimSwitchTapped() {
        if (sims.isEmpty()) {
            if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE), REQUEST_PERMISSIONS)
            } else {
                refreshSims()
                showFeedback("لم يتم العثور على شرائح اتصال متاحة.")
            }
            return
        }
        if (sims.size == 1) {
            selectedSim = sims[0]
            prefs.selectedSimKey = sims[0].key
            refreshSims()
            showFeedback("يوجد شريحة واحدة فقط: ${sims[0].label}")
            return
        }
        if (sims.size > 2) {
            pickSim()
            return
        }
        val currentIdx = sims.indexOfFirst { it.key == selectedSim?.key }
        val nextIdx = if (currentIdx < 0) 0 else (currentIdx + 1) % sims.size
        val next = sims[nextIdx]
        selectedSim = next
        prefs.selectedSimKey = next.key
        refreshSims()
        UiMotion.pop(simSwitchButton)
        showFeedback("تم التبديل إلى شريحة ${nextIdx + 1}: ${next.label}")
    }

    private fun pickSim() {
        if (sims.isEmpty()) return
        val labels = (sims.map { it.label } + "اختيار النظام (سؤال كل مرة)").toTypedArray()
        val checked = sims.indexOfFirst { it.key == selectedSim?.key }.let {
            if (it >= 0) it else sims.size
        }
        AlertDialog.Builder(this)
            .setTitle("الاتصال عبر")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                if (which < sims.size) {
                    selectedSim = sims[which]
                    prefs.selectedSimKey = sims[which].key
                    refreshSims()
                    showFeedback("الشريحة الافتراضية: ${sims[which].label}")
                } else {
                    selectedSim = null
                    prefs.selectedSimKey = null
                    refreshSims()
                    showFeedback("تم الضبط على اختيار النظام.")
                }
                dialog.dismiss()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    // ------------------------------------------------------------------
    // Recents panel (sticky adapter + empty state + quick call)
    // ------------------------------------------------------------------

    private fun buildRecentsPanel(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(10), dp(16), dp(4))
        }

        // Segmented pill filter (48dp touch height)
        val filterShell = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = UiKit.rounded(
                this@MainActivity,
                color(R.color.surface_variant),
                24f
            )
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        recentsAllButton = Button(this).apply {
            text = "الكل"
            textSize = 14f
            isAllCaps = false
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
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
                UiKit.tapHaptic(it)
                recentsMissedOnly = true
                applyRecentsFilter()
            }
        }
        filterShell.addView(recentsAllButton, LinearLayout.LayoutParams(0, dp(48), 1f))
        filterShell.addView(recentsMissedButton, LinearLayout.LayoutParams(0, dp(48), 1f))
        column.addView(
            filterShell,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        )
        updateRecentsFilterButtons()

        val emptyData = buildEmptyState(R.drawable.ic_tab_recents)
        recentsEmptyBox = emptyData.box
        recentsEmptyIcon = emptyData.icon
        recentsEmptyTitle = emptyData.title
        recentsEmptyBody = emptyData.body
        recentsEmptyAction = emptyData.action
        column.addView(recentsEmptyBox)

        recentsAdapter = RecentAdapter(
            context = this,
            onRowTap = { _, sanitized ->
                if (NumberSanitizer.isDialable(sanitized)) {
                    numberInput.setText(sanitized)
                    numberInput.setSelection(numberInput.text.length)
                    showTab(TAB_DIALPAD)
                }
            },
            onQuickCall = { _, sanitized ->
                showFeedback(TelecomHelper.placeCall(this, sanitized, selectedSim))
            },
            onRowLongTap = { row, sanitized ->
                showQuickNumberActions(row.name ?: row.number, row.number, sanitized, row.photoUri)
            }
        )
        recentsList = ListView(this).apply {
            divider = null
            clipToPadding = false
            setPadding(0, dp(2), 0, dp(12))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            adapter = recentsAdapter
        }
        collapsing(recentsList)
        column.addView(
            recentsList,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        return column
    }

    private fun openAddOrEditContactMenu(rawNumber: String?) {
        val num = rawNumber?.let { NumberSanitizer.sanitize(it) }.orEmpty()
        if (num.isBlank()) {
            launchInsertContact(null)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("حفظ الرقم $num")
            .setItems(arrayOf("جهة اتصال جديدة", "إضافة لجهة اتصال موجودة")) { _, which ->
                if (which == 0) {
                    launchInsertContact(num)
                } else {
                    runCatching {
                        startActivity(
                            Intent(Intent.ACTION_INSERT_OR_EDIT).apply {
                                type = ContactsContract.Contacts.CONTENT_ITEM_TYPE
                                putExtra(ContactsContract.Intents.Insert.PHONE, num)
                            }
                        )
                    }.onFailure {
                        showFeedback("تعذّر فتح تطبيق جهات الاتصال.")
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun launchInsertContact(rawNumber: String?, name: String? = null) {
        val intent = Intent(Intent.ACTION_INSERT).apply {
            type = ContactsContract.RawContacts.CONTENT_TYPE
            if (!rawNumber.isNullOrBlank()) {
                putExtra(ContactsContract.Intents.Insert.PHONE, rawNumber)
            }
            if (!name.isNullOrBlank()) {
                putExtra(ContactsContract.Intents.Insert.NAME, name)
            }
        }
        runCatching { startActivity(intent) }.onFailure {
            showFeedback("تعذّر فتح شاشة إضافة جهة اتصال.")
        }
    }

    private fun openSms(rawNumber: String) {
        val num = NumberSanitizer.sanitize(rawNumber)
        if (num.isBlank()) return
        runCatching {
            startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$num")))
        }.onFailure {
            showFeedback("تعذّر فتح تطبيق الرسائل.")
        }
    }

    private fun openWhatsAppIfInstalled(rawNumber: String): Boolean {
        val digits = T9Search.normalizeDigits(rawNumber)
        val intl = when {
            digits.startsWith("01") && digits.length == 11 -> "20${digits.drop(1)}"
            else -> digits
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$intl"))
        return if (intent.resolveActivity(packageManager) != null) {
            runCatching { startActivity(intent) }.isSuccess
        } else {
            false
        }
    }

    private fun canOpenWhatsApp(rawNumber: String): Boolean {
        val digits = T9Search.normalizeDigits(rawNumber)
        if (digits.length < 7) return false
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$digits"))
        return intent.resolveActivity(packageManager) != null
    }

    private fun showQuickNumberActions(
        title: String,
        rawNumber: String,
        sanitized: String,
        photoUri: Uri?
    ) {
        val items = mutableListOf<Pair<String, () -> Unit>>()
        if (NumberSanitizer.isDialable(sanitized)) {
            items.add("اتصال الآن" to {
                showFeedback(TelecomHelper.placeCall(this, sanitized, selectedSim))
            })
            items.add("إرسال رسالة SMS" to { openSms(sanitized) })
            if (canOpenWhatsApp(sanitized)) {
                items.add("مراسلة واتساب" to { openWhatsAppIfInstalled(sanitized) })
            }
            items.add("فتح في لوحة المفاتيح" to {
                numberInput.setText(sanitized)
                numberInput.setSelection(numberInput.text.length)
                showTab(TAB_DIALPAD)
            })
        }
        if (rawNumber.isNotBlank()) {
            items.add("حفظ / إضافة لجهة اتصال" to {
                openAddOrEditContactMenu(rawNumber)
            })
            val isFav = prefs.isFavorite(rawNumber)
            items.add((if (isFav) "إزالة من المفضلة" else "إضافة للمفضلة ★") to {
                val added = prefs.toggleFavorite(rawNumber)
                refreshFavoritesStrip()
                filterContacts()
                showFeedback(if (added) "تمت الإضافة للمفضلة." else "تمت الإزالة من المفضلة.")
            })
            items.add("نسخ الرقم" to {
                val clipboard = getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText("رقم الهاتف", rawNumber))
                showFeedback("تم نسخ الرقم.")
            })
            items.add("عرض تفاصيل جهة الاتصال" to {
                showContactDetail(ContactRow(title, rawNumber, photoUri, prefs.isFavorite(rawNumber)))
            })
        }
        if (items.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(items.map { it.first }.toTypedArray()) { _, which ->
                items[which].second.invoke()
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun updateRecentsFilterButtons() {
        if (!::recentsAllButton.isInitialized) return
        val missedCount = allRecentRows.count {
            it.type == CallLog.Calls.MISSED_TYPE || it.type == CallLog.Calls.REJECTED_TYPE
        }
        recentsAllButton.text = if (allRecentRows.isNotEmpty()) "الكل (${allRecentRows.size})" else "الكل"
        recentsMissedButton.text = if (missedCount > 0) "الفائتة ($missedCount)" else "الفائتة"
        fun style(btn: Button, active: Boolean) {
            btn.background = if (active) {
                UiKit.rippleRect(
                    this,
                    color(R.color.surface_elevated),
                    20f,
                    color(R.color.accent_ripple),
                    color(R.color.stroke_subtle),
                    1f
                )
            } else {
                UiKit.rippleRect(this, 0x00000000, 20f, color(R.color.neutral_ripple))
            }
            btn.setTextColor(color(if (active) R.color.accent else R.color.on_surface_variant))
            btn.typeface = UiKit.arabic(this, bold = active)
        }
        style(recentsAllButton, !recentsMissedOnly)
        style(recentsMissedButton, recentsMissedOnly)
    }

    private fun applyRecentsFilter() {
        updateRecentsFilterButtons()
        if (!::recentsAdapter.isInitialized) return
        val filtered = if (recentsMissedOnly) {
            allRecentRows.filter {
                it.type == CallLog.Calls.MISSED_TYPE || it.type == CallLog.Calls.REJECTED_TYPE
            }
        } else {
            allRecentRows
        }
        if (filtered.isEmpty()) {
            recentsList.visibility = View.GONE
            recentsEmptyBox.visibility = View.VISIBLE
            recentsEmptyIcon.setImageDrawable(
                UiKit.tintedIcon(
                    this,
                    if (recentsMissedOnly) R.drawable.ic_call_missed else R.drawable.ic_tab_recents,
                    color(R.color.accent),
                    30
                )
            )
            recentsEmptyTitle.text = if (allRecentRows.isEmpty()) "لا توجد مكالمات بعد" else "لا توجد مكالمات فائتة"
            recentsEmptyBody.text = if (allRecentRows.isEmpty()) {
                "كل مكالماتك الواردة والصادرة والفائتة هتظهر هنا بمجرد إجرائها."
            } else {
                "رائع! مفيش مكالمات فائتة أو مرفوضة في السجل."
            }
            recentsEmptyAction.visibility = View.GONE
        } else {
            recentsEmptyBox.visibility = View.GONE
            recentsList.visibility = View.VISIBLE
            recentsAdapter.update(filtered)
            if (!recentsAnimatedOnce) {
                recentsAnimatedOnce = true
                recentsList.layoutAnimation = listEntrance()
                recentsList.scheduleLayoutAnimation()
            }
        }
        updateHeaderSubtitle()
    }

    private fun loadRecents() {
        if (!::recentsList.isInitialized) return
        if (!TelecomHelper.isDefaultDialer(this)) {
            recentsList.visibility = View.GONE
            recentsEmptyBox.visibility = View.VISIBLE
            recentsEmptyTitle.text = "مطلوب تعيين التطبيق كافتراضي"
            recentsEmptyBody.text = "عيّن «نداء» كتطبيق الاتصال الافتراضي عشان سجل المكالمات يظهر هنا."
            recentsEmptyAction.text = "تعيين كافتراضي"
            recentsEmptyAction.visibility = View.VISIBLE
            recentsEmptyAction.setOnClickListener { requestDefaultDialer() }
            return
        }
        if (checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            recentsList.visibility = View.GONE
            recentsEmptyBox.visibility = View.VISIBLE
            recentsEmptyTitle.text = "صلاحية سجل المكالمات"
            recentsEmptyBody.text = "«الأخيرة» تعرض سجل مكالمات الجهاز للقراءة فقط بدون نسخ أو رفع."
            recentsEmptyAction.text = "منح الصلاحية"
            recentsEmptyAction.visibility = View.VISIBLE
            recentsEmptyAction.setOnClickListener {
                requestPermissions(arrayOf(Manifest.permission.READ_CALL_LOG), REQUEST_CALL_LOG)
            }
            if (!recentsAsked) {
                recentsAsked = true
                requestPermissions(arrayOf(Manifest.permission.READ_CALL_LOG), REQUEST_CALL_LOG)
            }
            return
        }
        if (recentsLoading) return
        recentsLoading = true
        val accountLabels = sims.associate { it.handle.id to it.label }
        val existingContacts = allContacts
        bgExecutor.execute {
            // Load contact photo map lazily even if user opened Recents before Contacts.
            val contactsForPhotos = if (existingContacts.isNotEmpty()) {
                existingContacts
            } else if (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
                queryContacts()
            } else {
                emptyList()
            }
            val photoMap = contactsForPhotos.mapNotNull { c ->
                c.photoUri?.let { normalizePhone(c.number) to it }
            }.toMap()
            val rows = queryRecents(accountLabels, photoMap)
            runOnUiThread {
                recentsLoading = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (allContacts.isEmpty() && contactsForPhotos.isNotEmpty()) {
                    allContacts = contactsForPhotos
                }
                allRecentRows = rows
                applyRecentsFilter()
            }
        }
    }

    private fun queryRecents(
        accountLabels: Map<String, String>,
        photoMap: Map<String, Uri>
    ): List<RecentRow> {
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
                    val num = cursor.stringOrNull(0) ?: ""
                    rows.add(
                        RecentRow(
                            name = cursor.stringOrNull(1),
                            number = num,
                            type = cursor.getInt(2),
                            dateMillis = cursor.getLong(3),
                            durationSeconds = cursor.getLong(4),
                            simLabel = cursor.stringOrNull(5)?.let { accountLabels[it] },
                            photoUri = photoMap[normalizePhone(num)]
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        return rows
    }

    // ------------------------------------------------------------------
    // Contacts panel (search + clear + sticky adapter + quick call)
    // ------------------------------------------------------------------

    private fun buildContactsPanel(): View {
        val wrapper = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(10), dp(16), dp(4))
        }

        // Rounded search bar with leading icon, clear button, and add-contact icon
        val searchBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.rounded(
                this@MainActivity,
                color(R.color.surface_elevated),
                24f,
                color(R.color.stroke_subtle),
                1f
            )
            setPadding(dp(14), dp(2), dp(6), dp(2))
        }
        searchBox.addView(
            ImageView(this).apply {
                setImageDrawable(
                    UiKit.tintedIcon(this@MainActivity, R.drawable.ic_search, color(R.color.on_surface_variant), 20)
                )
            },
            LinearLayout.LayoutParams(dp(20), dp(20))
        )
        contactsSearch = EditText(this).apply {
            hint = "بحث بالاسم أو الرقم…"
            textSize = 15f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            background = null
            setPadding(dp(10), dp(12), dp(10), dp(12))
            setTextColor(color(R.color.on_surface))
            setHintTextColor(color(R.color.on_surface_variant))
            isSingleLine = true
            contentDescription = "بحث في جهات الاتصال"
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    contactsClearButton.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                    filterContacts()
                }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            })
        }
        searchBox.addView(
            contactsSearch,
            LinearLayout.LayoutParams(0, dp(48), 1f)
        )
        contactsClearButton = ImageButton(this).apply {
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            visibility = View.GONE
            contentDescription = "مسح البحث"
            setImageDrawable(
                UiKit.tintedIcon(this@MainActivity, R.drawable.ic_close, color(R.color.on_surface_variant), 18)
            )
            background = UiKit.rippleOval(this@MainActivity, 0x00000000, color(R.color.neutral_ripple))
            setOnClickListener {
                UiKit.tapHaptic(it)
                contactsSearch.setText("")
            }
        }
        searchBox.addView(contactsClearButton, LinearLayout.LayoutParams(dp(48), dp(48)))
        column.addView(
            searchBox,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        )

        // Favorites horizontal quick-dial strip
        favoritesScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        favoritesRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(8))
        }
        favoritesScroll.addView(favoritesRow)
        column.addView(
            favoritesScroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        val emptyData = buildEmptyState(R.drawable.ic_tab_contacts)
        contactsEmptyBox = emptyData.box
        contactsEmptyTitle = emptyData.title
        contactsEmptyBody = emptyData.body
        contactsEmptyAction = emptyData.action
        column.addView(contactsEmptyBox)

        contactsAdapter = ContactAdapter(
            context = this,
            onRowTap = { showContactDetail(it) },
            onQuickCall = { _, sanitized ->
                showFeedback(TelecomHelper.placeCall(this, sanitized, selectedSim))
            },
            onRowLongTap = { row ->
                showQuickNumberActions(row.name, row.number, NumberSanitizer.sanitize(row.number), row.photoUri)
            }
        )
        contactsList = ListView(this).apply {
            divider = null
            clipToPadding = false
            setPadding(0, dp(2), 0, dp(84))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            adapter = contactsAdapter
        }
        collapsing(contactsList)
        column.addView(
            contactsList,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        wrapper.addView(
            column,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        // Prominent Add Contact Floating Action Button
        val addFab = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            elevation = dp(6).toFloat()
            isClickable = true
            isFocusable = true
            background = UiKit.gradientRippleRect(
                this@MainActivity,
                color(R.color.accent),
                color(R.color.accent),
                28f,
                0x44FFFFFF
            )
            setPadding(dp(18), dp(12), dp(18), dp(12))
            contentDescription = "إضافة جهة اتصال جديدة"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                launchInsertContact(null)
            }
            addView(
                ImageView(this@MainActivity).apply {
                    setImageDrawable(
                        UiKit.tintedIcon(this@MainActivity, R.drawable.ic_person_add, color(R.color.on_call_action), 22)
                    )
                },
                LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) }
            )
            addView(TextView(this@MainActivity).apply {
                text = "إضافة"
                textSize = 14.5f
                typeface = UiKit.arabic(this@MainActivity, bold = true)
                setTextColor(color(R.color.on_call_action))
            })
        }
        wrapper.addView(
            addFab,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(52)).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                bottomMargin = dp(18)
                marginEnd = dp(18)
            }
        )
        return wrapper
    }

    private fun refreshFavoritesStrip() {
        if (!::favoritesScroll.isInitialized || !::favoritesRow.isInitialized) return
        val favSet = prefs.favoriteNumbers
        val favContacts = allContacts.filter { favSet.contains(normalizePhone(it.number)) }
        favoritesRow.removeAllViews()
        if (favContacts.isEmpty()) {
            favoritesScroll.visibility = View.GONE
            return
        }
        favoritesScroll.visibility = View.VISIBLE
        favContacts.forEach { contact ->
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(44)
                background = UiKit.rippleRect(
                    this@MainActivity,
                    color(R.color.accent_container),
                    22f,
                    color(R.color.accent_ripple)
                )
                setPadding(dp(12), dp(6), dp(14), dp(6))
                UiMotion.pressFeedback(this)
                contentDescription = "اتصال سريع بالمفضلة ${contact.name}"
                setOnClickListener {
                    UiKit.tapHaptic(it)
                    val s = NumberSanitizer.sanitize(contact.number)
                    showFeedback(TelecomHelper.placeCall(this@MainActivity, s, selectedSim))
                }
                setOnLongClickListener {
                    UiKit.tapHaptic(it)
                    showContactDetail(contact)
                    true
                }
                addView(
                    ImageView(this@MainActivity).apply {
                        setImageDrawable(
                            UiKit.tintedIcon(this@MainActivity, R.drawable.ic_star, color(R.color.warning_amber), 16)
                        )
                    },
                    LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(6) }
                )
                addView(TextView(this@MainActivity).apply {
                    text = contact.name
                    textSize = 13f
                    typeface = UiKit.arabic(this@MainActivity, bold = true)
                    setTextColor(color(R.color.accent))
                    maxLines = 1
                })
            }
            favoritesRow.addView(
                chip,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)).apply {
                    marginEnd = dp(8)
                }
            )
        }
    }

    private fun loadContacts() {
        if (!::contactsList.isInitialized) return
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            contactsList.visibility = View.GONE
            contactsEmptyBox.visibility = View.VISIBLE
            contactsEmptyTitle.text = "صلاحية جهات الاتصال"
            contactsEmptyBody.text = "جهات الاتصال للقراءة فقط لتسهيل الاتصال وإظهار اسم المتصل؛ لا تعديل ولا تصدير."
            contactsEmptyAction.text = "منح الصلاحية"
            contactsEmptyAction.visibility = View.VISIBLE
            contactsEmptyAction.setOnClickListener {
                requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQUEST_CONTACTS)
            }
            if (!contactsAsked) {
                contactsAsked = true
                requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQUEST_CONTACTS)
            }
            return
        }
        if (contactsLoading) return
        contactsLoading = true
        bgExecutor.execute {
            val rows = queryContacts()
            runOnUiThread {
                contactsLoading = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                allContacts = rows
                filterContacts()
            }
        }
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
                    rows.add(
                        ContactRow(name, number, cursor.stringOrNull(2)?.let { Uri.parse(it) })
                    )
                }
            }
        } catch (_: Exception) {
        }
        val seen = mutableSetOf<String>()
        return rows.filter { row ->
            seen.add(row.name.trim().lowercase() + "|" + normalizePhone(row.number))
        }
    }

    private fun normalizePhone(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        return when {
            digits.startsWith("0020") -> "0" + digits.drop(4)
            digits.startsWith("20") && digits.length == 12 -> "0" + digits.drop(2)
            else -> digits
        }
    }

    private fun filterContacts() {
        if (!::contactsAdapter.isInitialized) return
        val query = contactsSearch.text.toString().trim()
        val queryDigits = query.filter { it.isDigit() }
        val filtered = if (query.isEmpty()) {
            allContacts
        } else {
            allContacts.filter {
                it.name.contains(query, ignoreCase = true) ||
                    it.number.contains(query) ||
                    (queryDigits.length >= 2 && normalizePhone(it.number).contains(queryDigits))
            }
        }
        val favs = prefs.favoriteNumbers
        val enriched = filtered.map { row ->
            row.copy(isFavorite = favs.contains(normalizePhone(row.number)))
        }.sortedByDescending { it.isFavorite }
        refreshFavoritesStrip()
        if (enriched.isEmpty()) {
            contactsAdapter.update(emptyList())
            contactsList.visibility = View.GONE
            contactsEmptyBox.visibility = View.VISIBLE
            contactsEmptyTitle.text = if (allContacts.isEmpty()) "لا توجد جهات اتصال" else "لا نتائج للبحث"
            contactsEmptyBody.text = if (allContacts.isEmpty()) {
                "لم يتم العثور على أرقام هواتف محفوظة على الجهاز."
            } else {
                "جرّب البحث باسم مختلف أو جزء من الرقم."
            }
            if (allContacts.isEmpty()) {
                contactsEmptyAction.text = "إضافة جهة اتصال"
                contactsEmptyAction.visibility = View.VISIBLE
                contactsEmptyAction.setOnClickListener { launchInsertContact(null) }
            } else {
                contactsEmptyAction.visibility = View.GONE
            }
        } else {
            contactsEmptyBox.visibility = View.GONE
            contactsList.visibility = View.VISIBLE
            contactsAdapter.update(enriched)
            if (!contactsAnimatedOnce) {
                contactsAnimatedOnce = true
                contactsList.layoutAnimation = listEntrance()
                contactsList.scheduleLayoutAnimation()
            }
        }
        updateHeaderSubtitle()
    }

    // ------------------------------------------------------------------
    // Contact detail panel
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
            setPadding(dp(18), dp(12), dp(18), dp(24))
        }
        scroll.addView(column)

        // Back pill
        val backRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            background = UiKit.rippleRect(
                this@MainActivity,
                color(R.color.surface_elevated),
                24f,
                color(R.color.accent_ripple),
                color(R.color.stroke_subtle),
                1f
            )
            setPadding(dp(14), dp(8), dp(18), dp(8))
            contentDescription = "رجوع لجهات الاتصال"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                showTab(TAB_CONTACTS)
            }
        }
        backRow.addView(
            ImageView(this).apply {
                setImageDrawable(
                    UiKit.tintedIcon(this@MainActivity, R.drawable.ic_back_rtl, color(R.color.on_surface), 20)
                )
            },
            LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(6) }
        )
        backRow.addView(TextView(this).apply {
            text = "رجوع للأسماء"
            textSize = 14f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.on_surface))
        })
        column.addView(
            backRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(48)
            ).apply { gravity = Gravity.START }
        )

        // Hero card
        val heroCard = elevatedCard().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(28), dp(20), dp(24))
        }
        val avatarBox = FrameLayout(this)
        val avSize = dp(104)
        contactDetailAvatar = TextView(this).apply {
            textSize = 42f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.on_call_action))
        }
        contactDetailPhoto = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            background = UiKit.oval(this@MainActivity, color(R.color.surface_variant))
            clipToOutline = true
            contentDescription = "صورة جهة الاتصال"
        }
        avatarBox.addView(contactDetailAvatar, FrameLayout.LayoutParams(avSize, avSize))
        avatarBox.addView(contactDetailPhoto, FrameLayout.LayoutParams(avSize, avSize))
        heroCard.addView(
            avatarBox,
            LinearLayout.LayoutParams(avSize, avSize).apply { gravity = Gravity.CENTER_HORIZONTAL }
        )

        contactDetailName = TextView(this).apply {
            textSize = 24f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.on_surface))
        }
        heroCard.addView(
            contactDetailName,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        )

        contactDetailNumber = TextView(this).apply {
            textSize = 19f
            typeface = UiKit.numeric(this@MainActivity, bold = true)
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_LTR
            setTextColor(color(R.color.on_surface_variant))
        }
        heroCard.addView(
            contactDetailNumber,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        )

        // Primary call button
        val callButton = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            elevation = dp(3).toFloat()
            background = UiKit.gradientRippleRect(
                this@MainActivity,
                color(R.color.call_green),
                color(R.color.call_green_dark),
                28f,
                0x44FFFFFF
            )
            contentDescription = "اتصال بجهة الاتصال"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                val row = contactDetailRow ?: return@setOnClickListener
                val sanitized = NumberSanitizer.sanitize(row.number)
                showFeedback(TelecomHelper.placeCall(this@MainActivity, sanitized, selectedSim))
            }
        }
        callButton.addView(
            ImageView(this).apply {
                setImageDrawable(
                    UiKit.tintedIcon(this@MainActivity, R.drawable.ic_phone, color(R.color.on_call_action), 22)
                )
            },
            LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) }
        )
        callButton.addView(TextView(this).apply {
            text = "اتصال الآن"
            textSize = 17f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.on_call_action))
        })
        heroCard.addView(
            callButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(58)
            ).apply { topMargin = dp(20) }
        )
        column.addView(heroCard)

        // Secondary action tiles row 1 (Keypad, SMS, Copy)
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        actionsRow.addView(
            detailActionTile(R.drawable.ic_tab_keypad, "فتح باللوحة") {
                val row = contactDetailRow ?: return@detailActionTile
                numberInput.setText(NumberSanitizer.sanitize(row.number))
                numberInput.setSelection(numberInput.text.length)
                showTab(TAB_DIALPAD)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) }
        )
        actionsRow.addView(
            detailActionTile(R.drawable.ic_message, "رسالة SMS") {
                val row = contactDetailRow ?: return@detailActionTile
                openSms(row.number)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
        )
        actionsRow.addView(
            detailActionTile(R.drawable.ic_copy, "نسخ الرقم") {
                val row = contactDetailRow ?: return@detailActionTile
                val clipboard = getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText("رقم الهاتف", row.number))
                showFeedback("تم نسخ الرقم.")
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(4) }
        )
        column.addView(
            actionsRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )

        // Secondary action tiles row 2 (Favorite toggle, Save/Edit contact)
        val actionsRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val favTile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = dp(76)
            background = UiKit.rippleRect(
                this@MainActivity,
                color(R.color.surface_elevated),
                20f,
                color(R.color.accent_ripple),
                color(R.color.stroke_subtle),
                1f
            )
            setPadding(dp(12), dp(14), dp(12), dp(14))
            isClickable = true
            isFocusable = true
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                val row = contactDetailRow ?: return@setOnClickListener
                val added = prefs.toggleFavorite(row.number)
                updateDetailFavoriteUi(added)
                refreshFavoritesStrip()
                filterContacts()
                showFeedback(if (added) "تمت الإضافة للمفضلة." else "تمت الإزالة من المفضلة.")
            }
        }
        contactDetailFavIcon = ImageView(this)
        contactDetailFavLabel = TextView(this).apply {
            textSize = 13.5f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.on_surface))
        }
        favTile.addView(contactDetailFavIcon, LinearLayout.LayoutParams(dp(22), dp(22)))
        favTile.addView(
            contactDetailFavLabel,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(6) }
        )
        actionsRow2.addView(
            favTile,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) }
        )
        actionsRow2.addView(
            detailActionTile(R.drawable.ic_edit, "حفظ / تعديل") {
                val row = contactDetailRow ?: return@detailActionTile
                openAddOrEditContactMenu(row.number)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(4) }
        )
        column.addView(
            actionsRow2,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )
        return scroll
    }

    private fun updateDetailFavoriteUi(isFav: Boolean) {
        if (!::contactDetailFavIcon.isInitialized) return
        val tint = color(if (isFav) R.color.warning_amber else R.color.accent)
        val iconRes = if (isFav) R.drawable.ic_star else R.drawable.ic_star_outline
        contactDetailFavIcon.setImageDrawable(UiKit.tintedIcon(this, iconRes, tint, 22))
        contactDetailFavLabel.text = if (isFav) "في المفضلة" else "إضافة للمفضلة"
    }

    private fun detailActionTile(iconRes: Int, label: String, onClick: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = dp(76)
            background = UiKit.rippleRect(
                this@MainActivity,
                color(R.color.surface_elevated),
                20f,
                color(R.color.accent_ripple),
                color(R.color.stroke_subtle),
                1f
            )
            setPadding(dp(12), dp(14), dp(12), dp(14))
            isClickable = true
            isFocusable = true
            contentDescription = label
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                onClick()
            }
            addView(
                ImageView(this@MainActivity).apply {
                    setImageDrawable(
                        UiKit.tintedIcon(this@MainActivity, iconRes, color(R.color.accent), 22)
                    )
                },
                LinearLayout.LayoutParams(dp(22), dp(22))
            )
            addView(
                TextView(this@MainActivity).apply {
                    text = label
                    textSize = 13.5f
                    typeface = UiKit.arabic(this@MainActivity, bold = true)
                    setTextColor(color(R.color.on_surface))
                },
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
            )
        }

    private fun showContactDetail(row: ContactRow) {
        contactDetailRow = row
        contactDetailName.text = row.name
        contactDetailNumber.text = row.number
        contactDetailAvatar.background = UiKit.avatarGradient(this, row.name)
        contactDetailAvatar.text = UiKit.avatarInitial(row.name)
        UiKit.loadPhoto(this, row.photoUri, contactDetailPhoto, contactDetailAvatar)
        updateDetailFavoriteUi(prefs.isFavorite(row.number))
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
        val stepsLeft = (if (!isDefault) 1 else 0) +
            (if (missing.isNotEmpty()) 1 else 0) +
            (if (notificationsOff) 1 else 0) +
            (if (fullScreenOff) 1 else 0)

        setupCard.visibility = if (stepsLeft == 0) View.GONE else View.VISIBLE
        setupDefaultButton.visibility = if (isDefault) View.GONE else View.VISIBLE
        setupPermissionsButton.visibility = if (missing.isEmpty()) View.GONE else View.VISIBLE
        setupNotificationsButton.visibility = if (notificationsOff) View.VISIBLE else View.GONE
        setupFullScreenButton.visibility = if (fullScreenOff) View.VISIBLE else View.GONE

        when {
            !isDefault -> {
                setupText.text = "عيّن «نداء» كافتراضي ($stepsLeft خطوات متبقية)"
                setupPrimaryButton.text = "تعيين"
                setupPrimaryButton.setOnClickListener { requestDefaultDialer() }
            }
            missing.isNotEmpty() -> {
                setupText.text = "اطلب صلاحيات الاتصال ($stepsLeft متبقية)"
                setupPrimaryButton.text = "منح"
                setupPrimaryButton.setOnClickListener { requestCorePermissions() }
            }
            notificationsOff -> {
                setupText.text = "فعّل إشعارات التطبيق لإظهار المكالمات"
                setupPrimaryButton.text = "تفعيل"
                setupPrimaryButton.setOnClickListener { openNotificationSettings() }
            }
            else -> {
                setupText.text = "فعّل إذن الإشعار بملء الشاشة"
                setupPrimaryButton.text = "فتح"
                setupPrimaryButton.setOnClickListener { openFullScreenIntentSettings() }
            }
        }
    }

    private fun openFullScreenIntentSettings() {
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT)
                        .setData(Uri.parse("package:$packageName"))
                )
                return
            } catch (_: Exception) {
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
            showFeedback("افتح الإعدادات > التطبيقات > نداء > الإشعارات.")
        }
    }

    private fun corePermissions(): List<String> {
        val permissions = mutableListOf(
            Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_PHONE_STATE
        )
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
            showFeedback("كل صلاحيات الاتصال ممنوحة.")
            refreshSetup()
            return
        }
        requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
    }

    private fun requestDefaultDialer() {
        if (TelecomHelper.isDefaultDialer(this)) {
            showFeedback("«نداء» هو تطبيق الاتصال الافتراضي بالفعل.")
            refreshSetup()
            return
        }
        val roleManager = getSystemService(RoleManager::class.java)
        if (roleManager == null || !roleManager.isRoleAvailable(RoleManager.ROLE_DIALER)) {
            openDefaultAppsSettings()
            return
        }
        try {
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
                putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, packageName)
            },
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
        )
        for (intent in candidates) {
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQUEST_ROLE_FALLBACK)
                return
            } catch (_: Exception) {
            }
        }
        showFeedback("افتح الإعدادات > التطبيقات الافتراضية واختر «نداء».")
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
                    recordingMetaCache.evictAll()
                    refreshRecordings()
                    showFeedback("تم تحديث مجلد حفظ التسجيلات.")
                } catch (_: SecurityException) {
                    showFeedback("تعذّر حفظ صلاحية المجلد المحدد.")
                }
            }
            return
        }
        if (requestCode == REQUEST_ROLE || requestCode == REQUEST_ROLE_FALLBACK) {
            showFeedback(
                if (TelecomHelper.isDefaultDialer(this)) {
                    "تم تعيين «نداء» كتطبيق اتصال افتراضي."
                } else {
                    "لم يُعيَّن التطبيق كافتراضي بعد (${if (resultCode == RESULT_OK) "RESULT_OK" else "RESULT_CANCELED"})."
                }
            )
            refreshSetup()
            refreshSims()
            if (activeTab == TAB_RECENTS) loadRecents()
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
                    suppressSwitchCallbacks = true
                    autoRecordSwitch.isChecked = true
                    suppressSwitchCallbacks = false
                    showFeedback("تم تفعيل التسجيل التلقائي.")
                } else if (!granted) {
                    showFeedback("يلزم منح صلاحية الميكروفون لتسجيل المكالمات.")
                }
            }
        }
    }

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
        val fullScreenState = if (CallNotification.canUseFullScreenIntent(this)) "متاح" else "غير متاح"
        val recMode = CallRecorder.SourceMode.fromKey(prefs.recordingSourceMode).key
        val recHelper = if (RecorderAccessibilityService.isEnabled(this)) "مفعّل" else "غير مفعّل"
        val helperBound = RecorderAccessibilityService.isConnected
        val speakerAssist = if (prefs.speakerAssistOnRecord) "مفعّل" else "معطّل"
        val boostVol = if (prefs.boostSpeakerVolumeOnRecord) "مفعّل" else "معطّل"
        val proxDisabled = prefs.disableProximityScreenOff
        val activeFmt = CallRecorder.activeFormatLabel ?: "—"
        val cubeMode = prefs.cubeHelperModeEnabled
        val voipApp = RecorderAccessibilityService.activeVoipApp ?: "—"
        val ttsEnabled = prefs.announceCallerEnabled
        val ttsStatus = CallerAnnouncer.lastStatus.name
        return "Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})" +
            " | ${Build.MANUFACTURER} ${Build.MODEL}" +
            "\nنسخة التطبيق: $version (نداء)" +
            "\nisRoleAvailable(ROLE_DIALER)=" +
            (if (roleManager == null) "—" else safe { roleManager.isRoleAvailable(RoleManager.ROLE_DIALER) }) +
            " | isRoleHeld=" +
            (if (roleManager == null) "—" else safe { roleManager.isRoleHeld(RoleManager.ROLE_DIALER) }) +
            "\ndefaultDialerPackage=" + safe { telecomManager?.defaultDialerPackage } +
            "\nمعالجات ACTION_DIAL بلا رقم=$bareDial، بـtel=$telDial، خدمات InCallService=$inCallServices" +
            "\nشرائح متاحة=${sims.size}، المختارة=${selectedSim?.label ?: "النظام"} | المفضلة=${prefs.favoriteNumbers.size}" +
            "\nإشعار ملء الشاشة: $fullScreenState | proximityDisabled=$proxDisabled" +
            "\nالتسجيل: وضع=$recMode | صيغة=$activeFmt | مساعد=$recHelper (bound=$helperBound, cube=$cubeMode, voip=$voipApp)" +
            "\nمساعدة المكبر=$speakerAssist | boostVol=$boostVol | نطق المتصل=$ttsEnabled ($ttsStatus)" +
            (CallRecorder.lastError?.let { "\nآخر خطأ تسجيل: $it" } ?: "") +
            "\nأحداث الجلسة: " +
            CallSession.diagnosticEvents().ifEmpty { listOf("لا أحداث بعد") }.joinToString("؛ ")
    }

    // ------------------------------------------------------------------
    // Reusable view builders
    // ------------------------------------------------------------------

    private data class EmptyStateViews(
        val box: LinearLayout,
        val icon: ImageView,
        val title: TextView,
        val body: TextView,
        val action: Button
    )

    private fun buildEmptyState(iconRes: Int): EmptyStateViews {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(dp(28), dp(48), dp(28), dp(48))
        }
        val badge = FrameLayout(this).apply {
            background = UiKit.oval(this@MainActivity, color(R.color.accent_container))
        }
        val icon = ImageView(this).apply {
            setImageDrawable(UiKit.tintedIcon(this@MainActivity, iconRes, color(R.color.accent), 30))
        }
        badge.addView(icon, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
        box.addView(badge, LinearLayout.LayoutParams(dp(72), dp(72)))

        val title = TextView(this).apply {
            textSize = 18f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.on_surface))
        }
        box.addView(
            title,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        )

        val body = TextView(this).apply {
            textSize = 13.5f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.on_surface_variant))
        }
        box.addView(
            body,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )

        val action = Button(this).apply {
            textSize = 14f
            isAllCaps = false
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.on_call_action))
            background = UiKit.gradientRippleRect(
                this@MainActivity,
                color(R.color.accent),
                color(R.color.accent),
                24f,
                0x44FFFFFF
            )
            setPadding(dp(22), dp(10), dp(22), dp(10))
            visibility = View.GONE
            UiMotion.pressFeedback(this)
        }
        box.addView(
            action,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply {
                topMargin = dp(18)
            }
        )
        return EmptyStateViews(box, icon, title, body, action)
    }

    private fun sectionHeader(title: String, iconRes: Int, iconColorRes: Int, bgColorRes: Int): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                iconBadge(iconRes, iconColorRes, bgColorRes, 36),
                LinearLayout.LayoutParams(dp(36), dp(36))
            )
            addView(
                TextView(this@MainActivity).apply {
                    text = title
                    textSize = 16.5f
                    typeface = UiKit.arabic(this@MainActivity, bold = true)
                    setTextColor(color(R.color.on_surface))
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(10)
                }
            )
            setPadding(0, 0, 0, dp(8))
        }

    private fun iconBadge(iconRes: Int, tintRes: Int, bgRes: Int, sizeDp: Int): View =
        FrameLayout(this).apply {
            background = UiKit.rounded(this@MainActivity, color(bgRes), 12f)
            addView(
                ImageView(this@MainActivity).apply {
                    setImageDrawable(
                        UiKit.tintedIcon(this@MainActivity, iconRes, color(tintRes), (sizeDp * 0.54f).toInt())
                    )
                },
                FrameLayout.LayoutParams(dp((sizeDp * 0.54f).toInt()), dp((sizeDp * 0.54f).toInt()), Gravity.CENTER)
            )
        }

    private fun listEntrance(): LayoutAnimationController? {
        if (!UiMotion.animationsEnabled(this)) return null
        val fade = AlphaAnimation(0f, 1f).apply { duration = 220L }
        val rise = TranslateAnimation(0f, 0f, dp(14).toFloat(), 0f).apply { duration = 220L }
        val set = AnimationSet(true).apply {
            addAnimation(fade)
            addAnimation(rise)
        }
        return LayoutAnimationController(set, 0.05f)
    }

    private fun elevatedCard(strokeColor: Int = color(R.color.stroke_subtle)): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = UiKit.rounded(
                this@MainActivity,
                color(R.color.surface_elevated),
                22f,
                strokeColor,
                1f
            )
            elevation = dp(1).toFloat()
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
            }
        }

    private fun bodyText(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 14.5f
        typeface = UiKit.arabic(this@MainActivity, bold = false)
        setTextColor(color(R.color.on_surface))
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private fun actionButton(
        label: String,
        primary: Boolean = false,
        subtle: Boolean = false,
        onClick: () -> Unit
    ): Button = Button(this).apply {
        text = label
        textSize = 14f
        isAllCaps = false
        typeface = UiKit.arabic(this@MainActivity, bold = true)
        val bg = when {
            primary -> color(R.color.accent)
            subtle -> color(R.color.surface_variant)
            else -> color(R.color.accent_container)
        }
        val fg = when {
            primary -> color(R.color.on_call_action)
            subtle -> color(R.color.on_surface_variant)
            else -> color(R.color.accent)
        }
        val ripple = if (primary) 0x44FFFFFF else color(R.color.accent_ripple)
        background = UiKit.rippleRect(this@MainActivity, bg, 18f, ripple)
        setTextColor(fg)
        UiMotion.pressFeedback(this)
        contentDescription = label
        setOnClickListener {
            UiKit.tapHaptic(it)
            onClick()
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
        ).apply { topMargin = dp(8) }
    }

    private fun dp(value: Int): Int = UiKit.dp(this, value)
    private fun color(resId: Int): Int = getColor(resId)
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
