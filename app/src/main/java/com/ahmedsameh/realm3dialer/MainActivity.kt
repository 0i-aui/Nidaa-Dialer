package com.ahmedsameh.realm3dialer

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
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
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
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
    private lateinit var snackbarView: TextView

    // Dialpad
    private lateinit var setupCard: LinearLayout
    private lateinit var setupText: TextView
    private lateinit var setupDefaultButton: Button
    private lateinit var setupPermissionsButton: Button
    private lateinit var setupNotificationsButton: Button
    private lateinit var setupFullScreenButton: Button
    private lateinit var numberInput: EditText
    private lateinit var dialpadMatchPill: LinearLayout
    private lateinit var dialpadMatchText: TextView
    private lateinit var dialpadSaveContactPill: LinearLayout
    private lateinit var clipboardPill: LinearLayout
    private lateinit var clipboardPillText: TextView
    private var clipboardCandidate: String? = null
    private var clipboardDismissedCandidate: String? = null
    private lateinit var simButton: LinearLayout
    private lateinit var simButtonText: TextView
    private lateinit var messageStatus: TextView
    private var matchedContactRow: ContactRow? = null

    // More / settings / recordings
    private lateinit var diagnosticsText: TextView
    private lateinit var copyDiagnosticsButton: Button
    private lateinit var shareDiagnosticsButton: Button
    private lateinit var proximitySwitch: Switch
    private lateinit var quietIncomingSwitch: Switch
    private lateinit var announceCallerButton: Button
    private lateinit var swipeDirectionButton: Button
    private lateinit var blockedNumbersButton: Button
    private lateinit var themeButton: Button
    private lateinit var autoRecordSwitch: Switch
    private lateinit var cubeHelperSwitch: Switch
    private lateinit var autoSpeakerSwitch: Switch
    private lateinit var lockRecordingsSwitch: Switch
    private lateinit var clipboardSuggestionSwitch: Switch
    private lateinit var dialStyleButton: Button
    private lateinit var dialSoundsSwitch: Switch

    // Shared synthesized keypad sounds (both dialpad styles). Created on
    // first use, released in onDestroy.
    private var dialSoundPlayerRef: DialSoundPlayer? = null
    private fun dialSoundPlayer(): DialSoundPlayer =
        dialSoundPlayerRef ?: DialSoundPlayer(this) { prefs.dialSoundsEnabled }
            .also { dialSoundPlayerRef = it }
    private lateinit var classicKeypadView: LinearLayout
    private lateinit var rotaryDialContainer: LinearLayout
    private lateinit var recorderHelperButton: Button
    private lateinit var recordingFolderButton: Button
    private lateinit var recordingsHeader: TextView

    // Recordings tab (own panel since v1.3.0; the More tab keeps only a
    // summary + the lock toggle). The list itself lives here.
    private lateinit var recordingsTabContainer: LinearLayout
    private lateinit var recordingsTabHeader: TextView
    private lateinit var recordingsSearchInput: EditText
    private var allRecordings: List<CallRecorder.RecordingFile> = emptyList()
    private var recordingsSearchQuery: String = ""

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
    private lateinit var recentsSearch: EditText
    private lateinit var recentsClearButton: ImageButton
    private var recentsMissedOnly = false
    private var recentsAnimatedOnce = false
    private var allRecentRows: List<RecentRow> = emptyList()
    private var recentsLoading = false

    // Contacts
    private lateinit var contactsList: ListView
    private lateinit var contactsAdapter: ContactAdapter
    private lateinit var contactsEmptyBox: LinearLayout
    private lateinit var contactsEmptyTitle: TextView
    private lateinit var contactsEmptyBody: TextView
    private lateinit var contactsEmptyAction: Button
    private lateinit var contactsSearch: EditText
    private lateinit var contactsClearButton: ImageButton
    private var contactsAnimatedOnce = false
    private lateinit var contactsSourceChips: LinearLayout
    private val contactsSourceChipViews = mutableMapOf<ContactSource?, TextView>()
    private var contactsSourceFilter: ContactSource? = null
    private var allContacts: List<ContactRow> = emptyList()
    private var contactsLoading = false

    // Contact detail
    private lateinit var contactDetailAvatar: TextView
    private lateinit var contactDetailPhoto: ImageView
    private lateinit var contactDetailName: TextView
    private lateinit var contactDetailNumber: TextView
    private lateinit var contactDetailSource: TextView
    private lateinit var contactDetailBlockIcon: ImageView
    private lateinit var contactDetailBlockLabel: TextView
    private var contactDetailIsBlocked = false
    private var contactDetailRow: ContactRow? = null

    // Runtime state
    private var sims: List<SimAccount> = emptyList()
    private var selectedSim: SimAccount? = null
    private var recentsAsked = false
    private var contactsAsked = false
    private var simPromptedForGoneKey: String? = null
    private var suppressSwitchCallbacks = false
    private var recordingsLoadGen = 0
    private var recordingsUnlockedThisSession = false
    private var awaitingCredentialUnlock = false

    // Audio playback
    private var mediaPlayer: MediaPlayer? = null
    private var playingPath: String? = null
    private var activePlayButton: Button? = null
    private var activePlayProgress: ProgressBar? = null
    private val recordingPlayButtons = mutableMapOf<String, Button>()
    private val recordingProgressBars = mutableMapOf<String, ProgressBar>()
    private val recordingMetaCache = LruCache<String, Pair<String?, Long>>(100)

    // Concurrency
    private val bgExecutor = Executors.newSingleThreadExecutor()
    private val uiHandler = Handler(Looper.getMainLooper())
    private var dialpadLookupRunnable: Runnable? = null
    private val clipboardListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (activeTab == TAB_DIALPAD) maybeOfferClipboardNumber()
    }
    private var snackbarHideRunnable: Runnable? = null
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
                        activePlayProgress?.let { bar ->
                            bar.progress = ((posMs * 1000L) / durMs).toInt().coerceIn(0, 1000)
                        }
                        uiHandler.postDelayed(this, 350L)
                    }
                } catch (_: IllegalStateException) {
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        UiKit.syncTheme(this)
        UiKit.enableEdgeToEdge(window)
        CallSession.bind(this)
        prefs = DialPrefs(this)
        setContentView(buildShell())
        getSystemService(ClipboardManager::class.java)
            ?.addPrimaryClipChangedListener(clipboardListener)
        handleDialIntent(intent)
        refreshSetup()
        refreshSims()
        maybeOfferClipboardNumber()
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
        if (::quietIncomingSwitch.isInitialized) {
            quietIncomingSwitch.isChecked = prefs.quietIncomingMode
        }
        if (::autoRecordSwitch.isInitialized) {
            autoRecordSwitch.isChecked =
                prefs.autoRecordCalls && CallRecorder.hasPermission(this)
        }
        if (::cubeHelperSwitch.isInitialized) {
            cubeHelperSwitch.isChecked = prefs.cubeHelperModeEnabled
        }
        if (::autoSpeakerSwitch.isInitialized) {
            autoSpeakerSwitch.isChecked = prefs.autoSpeakerOnRecord
        }
        if (::lockRecordingsSwitch.isInitialized) {
            lockRecordingsSwitch.isChecked = prefs.lockRecordings
        }
        if (::clipboardSuggestionSwitch.isInitialized) {
            clipboardSuggestionSwitch.isChecked = prefs.clipboardSuggestionEnabled
        }
        if (::dialSoundsSwitch.isInitialized) {
            dialSoundsSwitch.isChecked = prefs.dialSoundsEnabled
        }
        suppressSwitchCallbacks = false
        if (::announceCallerButton.isInitialized) {
            announceCallerButton.text = "نطق اسم المتصل: ${MainDialogs.announceModeLabel(prefs.announceCallerMode)}"
        }
        if (::swipeDirectionButton.isInitialized) {
            swipeDirectionButton.text = "اتجاه السحب للرد: ${if (prefs.swipeRightToAnswer) "يمينًا" else "يسارًا"}"
        }
        if (::themeButton.isInitialized) {
            themeButton.text = "لون التطبيق: ${MainDialogs.themeLabel(prefs.accentTheme)}"
        }
        if (::dialStyleButton.isInitialized) {
            dialStyleButton.text = dialStyleLabel()
        }
        applyDialStyle()
        if (::recorderHelperButton.isInitialized) {
            refreshRecorderHelperButton()
        }
        if (::recordingFolderButton.isInitialized) {
            recordingFolderButton.text = "مكان الحفظ: ${CallRecorder.selectedFolderLabel(this)}"
        }
        if (activeTab == TAB_DIALPAD && ::numberInput.isInitialized) {
            scheduleDialpadMatch(numberInput.text?.toString())
            maybeOfferClipboardNumber()
        }
        if (activeTab == TAB_RECENTS) loadRecents()
        if (activeTab == TAB_CONTACTS) loadContacts()
        if (activeTab == TAB_MORE || activeTab == TAB_RECORDINGS) refreshRecordings()
    }

    override fun onStop() {
        super.onStop()
        if (!awaitingCredentialUnlock && !isChangingConfigurations) {
            recordingsUnlockedThisSession = false
            if (prefs.lockRecordings) stopPlayback()
        }
    }

    override fun onDestroy() {
        getSystemService(ClipboardManager::class.java)
            ?.removePrimaryClipChangedListener(clipboardListener)
        dialSoundPlayerRef?.release()
        dialSoundPlayerRef = null
        stopPlayback()
        dialpadLookupRunnable?.let { uiHandler.removeCallbacks(it) }
        snackbarHideRunnable?.let { uiHandler.removeCallbacks(it) }
        bgExecutor.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when (activeTab) {
            TAB_CONTACT_DETAIL -> showTab(TAB_CONTACTS)
            TAB_RECENTS, TAB_CONTACTS, TAB_MORE, TAB_RECORDINGS -> showTab(TAB_DIALPAD)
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

        val content = FrameLayout(this)
        root.addView(
            content,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        panels[TAB_DIALPAD] = buildDialpadPanel()
        panels[TAB_RECENTS] = buildRecentsPanel()
        panels[TAB_CONTACTS] = buildContactsPanel()
        panels[TAB_MORE] = buildMorePanel()
        panels[TAB_RECORDINGS] = buildRecordingsPanel()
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
                bottomMargin = dp(96)
                marginStart = dp(24)
                marginEnd = dp(24)
            }
        )

        showTab(TAB_DIALPAD)
        return outer
    }

    private fun showFeedback(message: String) {
        if (::messageStatus.isInitialized) {
            messageStatus.text = message
            messageStatus.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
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
            Triple(TAB_RECORDINGS, "التسجيلات", R.drawable.ic_tab_recordings),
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
            TAB_RECORDINGS -> "التسجيلات"
            TAB_MORE -> "المزيد"
            TAB_CONTACT_DETAIL -> "جهة الاتصال"
            else -> "الهاتف"
        }
        updateHeaderSubtitle()
        when (tab) {
            TAB_RECENTS -> loadRecents()
            TAB_CONTACTS -> loadContacts()
            TAB_RECORDINGS -> refreshRecordings()
            TAB_MORE -> refreshRecordings()
            TAB_DIALPAD -> maybeOfferClipboardNumber()
            else -> hideClipboardPill()
        }
    }

    private fun updateHeaderSubtitle() {
        if (!::subtitleText.isInitialized) return
        val text = when (activeTab) {
            TAB_RECENTS -> if (allRecentRows.isNotEmpty()) "${allRecentRows.size} مكالمة" else ""
            TAB_CONTACTS -> if (allContacts.isNotEmpty()) "${allContacts.size} جهة اتصال" else ""
            TAB_RECORDINGS -> if (allRecordings.isNotEmpty()) "${allRecordings.size} تسجيل" else ""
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
        titleText.textSize = 30f - 8f * fraction
        headerDivider.alpha = fraction
    }

    // ------------------------------------------------------------------
    // Dialpad panel
    // ------------------------------------------------------------------

    private fun buildDialpadPanel(): View {
        // No scrolling on the dialpad (v1.6.0): the keypad area takes the
        // weighted leftover space and the call row is pinned above the
        // bottom navigation, so short screens never need a scroll.
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(6), dp(18), dp(10))
        }

        // Setup status card (hidden once configured)
        setupCard = elevatedCard(strokeColor = color(R.color.accent))
        val setupHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
        }
        setupHeader.addView(
            iconBadge(R.drawable.ic_shield, R.color.accent, R.color.accent_container, 36),
            LinearLayout.LayoutParams(dp(36), dp(36))
        )
        setupHeader.addView(
            TextView(this).apply {
                text = "إكمال الإعداد"
                textSize = 15.5f
                typeface = UiKit.arabic(this@MainActivity, bold = true)
                setTextColor(color(R.color.on_surface))
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(10)
            }
        )
        setupCard.addView(setupHeader)
        // Collapsible: on first run this card is tall, so let the user fold
        // it away instead of pushing the dialpad below the fold.
        val setupChevron = ImageView(this).apply {
            setImageDrawable(
                UiKit.tintedIcon(this@MainActivity, R.drawable.ic_chevron_down, color(R.color.on_surface_variant), 20)
            )
            contentDescription = "طي قسم إكمال الإعداد أو توسيعه"
        }
        setupHeader.addView(
            setupChevron,
            LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginStart = dp(8) }
        )
        val setupContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        setupHeader.isClickable = true
        setupHeader.isFocusable = true
        setupHeader.contentDescription = "إكمال الإعداد، اضغط للطي أو التوسيع"
        UiMotion.pressFeedback(setupHeader)
        setupHeader.setOnClickListener {
            val collapsed = setupContent.visibility != View.GONE
            setupContent.visibility = if (collapsed) View.GONE else View.VISIBLE
            setupChevron.rotation = if (collapsed) 180f else 0f
            UiKit.tapHaptic(it)
        }
        setupCard.addView(setupContent)
        setupText = bodyText("").apply {
            textSize = 13f
            setTextColor(color(R.color.on_surface_variant))
            setPadding(0, dp(8), 0, dp(4))
        }
        setupContent.addView(setupText)
        setupDefaultButton = actionButton("تعيين كتطبيق اتصال افتراضي", primary = true) {
            requestDefaultDialer()
        }
        setupContent.addView(setupDefaultButton)
        setupPermissionsButton = actionButton("طلب صلاحيات الاتصال") {
            requestCorePermissions()
        }
        setupContent.addView(setupPermissionsButton)
        setupNotificationsButton = actionButton("تفعيل إشعارات التطبيق") {
            openNotificationSettings()
        }
        setupContent.addView(setupNotificationsButton)
        setupFullScreenButton = actionButton("إذن الإشعار بملء الشاشة") {
            openFullScreenIntentSettings()
        }
        setupContent.addView(setupFullScreenButton)
        column.addView(setupCard)

        // Number display card
        numberInput = EditText(this).apply {
            hint = "اكتب رقم الهاتف"
            textSize = 34f
            typeface = UiKit.numeric(this@MainActivity, bold = true)
            gravity = Gravity.CENTER
            inputType = InputType.TYPE_CLASS_PHONE
            showSoftInputOnFocus = false
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            textDirection = View.TEXT_DIRECTION_LTR
            background = null
            setPadding(dp(12), dp(6), dp(12), dp(4))
            contentDescription = "رقم الهاتف"
            setTextColor(color(R.color.on_surface))
            setHintTextColor(color(R.color.on_surface_variant))
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) = scheduleDialpadMatch(s?.toString())
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            })
        }
        column.addView(
            numberInput,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64))
        )

        // Fixed-height suggestions zone (v1.7.0): the clipboard pill, the
        // T9 match pill and the add-to-contacts pill all live inside this
        // permanently reserved 112dp strip. Showing/hiding any of them
        // therefore never changes the weighted keypad area below, so the
        // rotary disc keeps exactly the same size in every state (empty
        // field, short/long number, pills visible or not). At most two
        // pills are visible at once: clipboard alone on an empty field,
        // or match + save-contact together (56dp each incl. margins).
        val pillsZone = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        column.addView(
            pillsZone,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(DialpadFit.SUGGESTIONS_ZONE_DP.toInt())
            )
        )

        // Clipboard phone suggestion pill (tap to paste; never auto-pastes)
        clipboardPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.rippleRect(
                this@MainActivity,
                color(R.color.surface_elevated),
                24f,
                color(R.color.accent_ripple),
                color(R.color.stroke_subtle),
                1f
            )
            minimumHeight = dp(48)
            setPadding(dp(16), dp(6), dp(8), dp(6))
            visibility = View.GONE
            contentDescription = "رقم في الحافظة، اضغط للصق في اللوحة"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                pasteClipboardCandidate()
            }
        }
        clipboardPill.addView(
            ImageView(this).apply {
                setImageDrawable(
                    UiKit.tintedIcon(this@MainActivity, R.drawable.ic_copy, color(R.color.accent), 18)
                )
            },
            LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) }
        )
        clipboardPillText = TextView(this).apply {
            textSize = 13f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.accent))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        clipboardPill.addView(
            clipboardPillText,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        clipboardPill.addView(
            TextView(this).apply {
                text = "إخفاء"
                textSize = 12.5f
                typeface = UiKit.arabic(this@MainActivity, bold = true)
                gravity = Gravity.CENTER
                setTextColor(color(R.color.on_surface_variant))
                setPadding(dp(10), 0, dp(10), 0)
                contentDescription = "إخفاء اقتراح الحافظة"
                setOnClickListener {
                    UiKit.tapHaptic(it)
                    clipboardDismissedCandidate = clipboardCandidate
                    hideClipboardPill()
                }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48))
        )
        pillsZone.addView(
            clipboardPill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(48)
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(6)
            }
        )

        // Contact match pill (tappable!)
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
            minimumHeight = dp(48)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            visibility = View.GONE
            UiMotion.pressFeedback(this)
            setOnClickListener {
                matchedContactRow?.let { showContactDetail(it) }
            }
        }
        dialpadMatchText = TextView(this).apply {
            textSize = 13.5f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.accent))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        dialpadMatchPill.addView(dialpadMatchText)
        pillsZone.addView(
            dialpadMatchPill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(48)
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(2)
                bottomMargin = dp(4)
            }
        )

        // Save new number as contact pill (zero extra permissions)
        dialpadSaveContactPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            background = UiKit.rippleRect(
                this@MainActivity,
                color(R.color.surface_elevated),
                24f,
                color(R.color.accent_ripple),
                color(R.color.stroke_subtle),
                1f
            )
            setPadding(dp(16), dp(8), dp(16), dp(8))
            visibility = View.GONE
            contentDescription = "إضافة الرقم لجهات الاتصال"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                val sanitized = NumberSanitizer.sanitize(numberInput.text.toString())
                MainDialogs.openAddContact(this@MainActivity, sanitized) { msg ->
                    showFeedback(msg)
                }
            }
        }
        dialpadSaveContactPill.addView(
            ImageView(this).apply {
                setImageDrawable(
                    UiKit.tintedIcon(this@MainActivity, R.drawable.ic_person_add, color(R.color.accent), 18)
                )
            },
            LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) }
        )
        dialpadSaveContactPill.addView(TextView(this).apply {
            text = "إضافة لجهات الاتصال"
            textSize = 13f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.accent))
        })
        pillsZone.addView(
            dialpadSaveContactPill,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(48)
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(2)
                bottomMargin = dp(6)
            }
        )

        // SIM selector chip (48dp touch height)
        simButton = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            background = UiKit.rippleRect(
                this@MainActivity,
                color(R.color.surface_elevated),
                24f,
                color(R.color.accent_ripple),
                color(R.color.stroke_subtle),
                1f
            )
            setPadding(dp(14), dp(8), dp(12), dp(8))
            contentDescription = "اختيار شريحة الاتصال"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                pickSim()
            }
        }
        simButton.addView(
            ImageView(this).apply {
                setImageDrawable(UiKit.tintedIcon(this@MainActivity, R.drawable.ic_sim, color(R.color.accent), 18))
            },
            LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) }
        )
        simButtonText = TextView(this).apply {
            textSize = 13.5f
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
                        18
                    )
                )
            },
            LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(4) }
        )
        column.addView(
            simButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(48)
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(4)
                bottomMargin = dp(12)
            }
        )

        // Keypad holder: classic 3x4 grid or analog rotary disc (one is visible)
        val keysHolder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        classicKeypadView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        keysHolder.addView(
            classicKeypadView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        // Tactile 3x4 keypad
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
                val key = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = true
                    background = UiKit.rippleRect(
                        this@MainActivity,
                        color(R.color.surface_elevated),
                        24f,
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
                        dialSoundPlayer().playKeyTone(digit.firstOrNull() ?: '0')
                        appendDigit(digit)
                    }
                    setOnLongClickListener {
                        if (digit == "0") {
                            UiKit.tapHaptic(it)
                            dialSoundPlayer().playKeyTone('+')
                            appendDigit("+")
                            true
                        } else {
                            false
                        }
                    }
                }
                val digitView = TextView(this).apply {
                    text = digit
                    textSize = 26f
                    typeface = UiKit.numeric(this@MainActivity, bold = true)
                    gravity = Gravity.CENTER
                    textAlignment = View.TEXT_ALIGNMENT_CENTER
                    setTextColor(color(R.color.on_surface))
                    includeFontPadding = false
                }
                key.addView(
                    digitView,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { gravity = Gravity.CENTER_HORIZONTAL }
                )
                val subView = TextView(this).apply {
                    text = letters.ifEmpty { " " }
                    textSize = 10f
                    typeface = UiKit.numeric(this@MainActivity, bold = true)
                    letterSpacing = 0.08f
                    gravity = Gravity.CENTER
                    textAlignment = View.TEXT_ALIGNMENT_CENTER
                    setTextColor(color(R.color.on_surface_variant))
                    includeFontPadding = false
                    visibility = if (letters.isNotEmpty()) View.VISIBLE else View.INVISIBLE
                }
                key.addView(
                    subView,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        topMargin = dp(2)
                    }
                )
                row.addView(
                    key,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                        marginStart = dp(5)
                        marginEnd = dp(5)
                        topMargin = dp(5)
                        bottomMargin = dp(5)
                    }
                )
            }
            classicKeypadView.addView(
                row,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            )
        }

        // Analog rotary dial (opt-in): real drag-to-the-stop gesture with
        // spring return; digit buttons stay focusable for accessibility.
        rotaryDialContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        rotaryDialContainer.addView(
            RotaryDialPadView(
                this,
                onDigit = { digit -> appendDigit(digit) },
                soundPlayer = dialSoundPlayer()
            ),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply { topMargin = dp(4) }
        )
        val rotaryExtraRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        listOf("*" to "نجمة", "#" to "علامة شباك", "+" to "علامة زائد").forEach { (symbol, label) ->
            val symbolKey = TextView(this).apply {
                text = symbol
                textSize = 24f
                typeface = UiKit.numeric(this@MainActivity, bold = true)
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                setTextColor(color(R.color.on_surface))
                isClickable = true
                isFocusable = true
                background = UiKit.rippleRect(
                    this@MainActivity,
                    color(R.color.surface_elevated),
                    24f,
                    color(R.color.accent_ripple),
                    color(R.color.stroke_subtle),
                    1f
                )
                contentDescription = label
                UiMotion.pressFeedback(this)
                setOnClickListener {
                    UiKit.tapHaptic(it)
                    dialSoundPlayer().playKeyTone(symbol.firstOrNull() ?: '0')
                    appendDigit(symbol)
                }
            }
            rotaryExtraRow.addView(
                symbolKey,
                LinearLayout.LayoutParams(0, dp(56), 1f).apply {
                    marginStart = dp(5)
                    marginEnd = dp(5)
                    topMargin = dp(6)
                    bottomMargin = dp(5)
                }
            )
        }
        rotaryDialContainer.addView(rotaryExtraRow)
        keysHolder.addView(
            rotaryDialContainer,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        column.addView(
            keysHolder,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                topMargin = dp(2)
            }
        )
        applyDialStyle()

        // Bottom call + backspace row
        val callRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backspace = ImageButton(this).apply {
            minimumWidth = dp(64)
            minimumHeight = dp(64)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(
                UiKit.tintedIcon(this@MainActivity, R.drawable.ic_backspace, color(R.color.on_surface), 24)
            )
            background = UiKit.rippleRect(
                this@MainActivity,
                color(R.color.surface_variant),
                32f,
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
        callRow.addView(backspace, LinearLayout.LayoutParams(dp(64), dp(64)))

        val callButton = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            elevation = dp(4).toFloat()
            background = UiKit.gradientRippleRect(
                this@MainActivity,
                color(R.color.call_green),
                color(R.color.call_green_dark),
                32f,
                0x44FFFFFF
            )
            contentDescription = "اتصال بالرقم"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                placeCallFromPad()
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
            text = "اتصال"
            textSize = 18f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.on_call_action))
        })
        callRow.addView(
            callButton,
            LinearLayout.LayoutParams(0, dp(64), 1f).apply { marginStart = dp(12) }
        )
        column.addView(
            callRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        )

        // Deliberately NOT added to the column flow (v1.7.0): feedback is
        // shown by the floating snackbar overlay, so toggling this view
        // can never steal height from the weighted keypad area or resize
        // the rotary disc. The view still receives showFeedback text.
        messageStatus = TextView(this).apply {
            textSize = 12.5f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.on_surface_variant))
            setPadding(dp(8), dp(8), dp(8), 0)
            visibility = View.GONE
        }

        return column
    }

    private fun appendDigit(digit: String) {
        if (digit == "+" && numberInput.text.isNotEmpty()) return
        numberInput.append(digit)
        numberInput.setSelection(numberInput.text.length)
        UiMotion.pop(numberInput)
    }

    private fun dialStyleLabel(): String =
        if (prefs.dialStyleAnalog) "شكل لوحة الاتصال: قرص دوّار Analog"
        else "شكل لوحة الاتصال: كلاسيكي"

    private fun applyDialStyle() {
        if (!::classicKeypadView.isInitialized || !::rotaryDialContainer.isInitialized) return
        val analog = prefs.dialStyleAnalog
        classicKeypadView.visibility = if (analog) View.GONE else View.VISIBLE
        rotaryDialContainer.visibility = if (analog) View.VISIBLE else View.GONE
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

    private fun hideClipboardPill() {
        if (::clipboardPill.isInitialized) clipboardPill.visibility = View.GONE
    }

    /**
     * Foreground-only clipboard check: when the dialpad is open and empty
     * and the clipboard holds a phone-like number, offer a tappable paste
     * pill. Nothing is pasted automatically; the copied text is never
     * logged or stored (only a dismissed candidate is remembered in memory
     * for this session so the pill does not nag for the same copy).
     * Android 10 only allows clipboard reads while the app is foregrounded,
     * which is exactly when the dialpad is visible.
     */
    private fun maybeOfferClipboardNumber() {
        if (!::clipboardPill.isInitialized || !::numberInput.isInitialized) return
        if (activeTab != TAB_DIALPAD || !prefs.clipboardSuggestionEnabled ||
            numberInput.text.isNotEmpty()
        ) {
            hideClipboardPill()
            return
        }
        val raw = try {
            val clip = getSystemService(ClipboardManager::class.java)?.primaryClip
            if (clip != null && clip.itemCount > 0) {
                clip.getItemAt(0)?.coerceToText(this)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
        val candidate = ClipboardPhone.candidate(raw)
        if (candidate == null || candidate == clipboardDismissedCandidate) {
            hideClipboardPill()
            return
        }
        clipboardCandidate = candidate
        clipboardPillText.text = "رقم في الحافظة: $candidate — اضغط للصق"
        clipboardPill.visibility = View.VISIBLE
    }

    private fun pasteClipboardCandidate() {
        val candidate = clipboardCandidate ?: return
        clipboardDismissedCandidate = candidate
        if (::numberInput.isInitialized) {
            numberInput.setText(candidate)
            numberInput.setSelection(numberInput.text.length)
        }
        hideClipboardPill()
    }

    private fun scheduleDialpadMatch(raw: String?) {
        dialpadLookupRunnable?.let { uiHandler.removeCallbacks(it) }
        if (!::dialpadMatchPill.isInitialized) return
        if (raw.isNullOrEmpty()) maybeOfferClipboardNumber() else hideClipboardPill()
        val sanitized = NumberSanitizer.sanitize(raw.orEmpty())
        val dialable = NumberSanitizer.isDialable(sanitized) && sanitized.length >= 3
        if (::dialpadSaveContactPill.isInitialized) {
            dialpadSaveContactPill.visibility = if (dialable) View.VISIBLE else View.GONE
        }
        val minLen = 2
        if (sanitized.length < minLen ||
            checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED
        ) {
            matchedContactRow = null
            dialpadMatchPill.visibility = View.GONE
            return
        }
        val task = Runnable {
            bgExecutor.execute {
                val snapshot = if (allContacts.isNotEmpty()) allContacts else queryContacts().also { loaded ->
                    runOnUiThread { if (!isFinishing && !isDestroyed && allContacts.isEmpty()) allContacts = loaded }
                }
                val t9Matches = snapshot.filter { T9Search.matches(it.name, it.number, sanitized) }
                val identity = if (sanitized.length >= 3) ContactLookup.lookup(this, sanitized) else null
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    val current = NumberSanitizer.sanitize(numberInput.text.toString())
                    if (current != sanitized) return@runOnUiThread
                    val exactName = identity?.displayName
                    if (::dialpadSaveContactPill.isInitialized) {
                        dialpadSaveContactPill.visibility =
                            if (exactName == null && dialable) View.VISIBLE else View.GONE
                    }
                    when {
                        exactName != null -> {
                            matchedContactRow = ContactRow(exactName, sanitized, identity.photoUri)
                            dialpadMatchText.text = "$exactName  •  عرض"
                            dialpadMatchPill.visibility = View.VISIBLE
                        }
                        t9Matches.isNotEmpty() -> {
                            val first = t9Matches.first()
                            matchedContactRow = first
                            dialpadMatchText.text = if (t9Matches.size > 1) {
                                "${first.name} (+${t9Matches.size - 1})  •  عرض"
                            } else {
                                "${first.name}  •  عرض"
                            }
                            dialpadMatchPill.visibility = View.VISIBLE
                        }
                        else -> {
                            matchedContactRow = null
                            dialpadMatchPill.visibility = View.GONE
                        }
                    }
                }
            }
        }
        dialpadLookupRunnable = task
        uiHandler.postDelayed(task, 120L)
    }

    // ------------------------------------------------------------------
    // Recordings: dedicated bottom-nav tab (v1.3.0) — every saved recording
    // with its resolved name, date, duration, size and storage source.
    // ------------------------------------------------------------------

    private fun buildRecordingsPanel(): View {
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

        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
        }
        headRow.addView(
            iconBadge(R.drawable.ic_tab_recordings, R.color.accent, R.color.accent_container, 36),
            LinearLayout.LayoutParams(dp(36), dp(36))
        )
        recordingsTabHeader = TextView(this).apply {
            text = "التسجيلات"
            textSize = 16.5f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.on_surface))
        }
        headRow.addView(
            recordingsTabHeader,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(10)
            }
        )
        column.addView(headRow)

        recordingsSearchInput = EditText(this).apply {
            hint = "ابحث بالاسم أو الرقم أو المصدر…"
            textSize = 15f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            setHintTextColor(color(R.color.on_surface_variant))
            isSingleLine = true
            background = UiKit.rounded(this@MainActivity, color(R.color.surface_variant), 14f)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) {
                    recordingsSearchQuery = text?.toString().orEmpty()
                    if (::recordingsTabContainer.isInitialized) renderRecordings(allRecordings)
                }
                override fun afterTextChanged(text: Editable?) = Unit
            })
        }
        column.addView(
            recordingsSearchInput,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        )

        recordingsTabContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        column.addView(
            recordingsTabContainer,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )
        return scroll
    }

    // More: Settings, Recorder, Diagnostics, About (recordings list moved
    // to its own tab in v1.3.0; this panel keeps a summary + lock toggle)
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
        settingsCard.addView(sectionHeader("المكالمات", R.drawable.ic_tune, R.color.accent, R.color.accent_container))
        proximitySwitch = Switch(this).apply {
            text = "إبقاء الشاشة مضاءة أثناء المكالمة"
            textSize = 15f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            minimumHeight = dp(52)
            isChecked = prefs.disableProximityScreenOff
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                prefs.disableProximityScreenOff = checked
                CallSession.applyProximityForCurrentCall(this@MainActivity)
                showFeedback(if (checked) "الشاشة ستبقى مضاءة أثناء المكالمة." else "تم تفعيل حساس القرب.")
            }
        }
        settingsCard.addView(proximitySwitch)
        quietIncomingSwitch = Switch(this).apply {
            text = "الوضع الهادئ للمكالمات الواردة"
            textSize = 15f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            minimumHeight = dp(52)
            isChecked = prefs.quietIncomingMode
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                prefs.quietIncomingMode = checked
                if (checked) CallerAnnouncer.stop()
                showFeedback(if (checked) "تم تفعيل الوضع الهادئ (يوقف نطق المتصل)." else "تم إيقاف الوضع الهادئ.")
            }
        }
        settingsCard.addView(quietIncomingSwitch)
        announceCallerButton = actionButton("نطق اسم المتصل: ${MainDialogs.announceModeLabel(prefs.announceCallerMode)}") {
            MainDialogs.showAnnounceCallerDialog(this, prefs) { msg ->
                announceCallerButton.text = "نطق اسم المتصل: ${MainDialogs.announceModeLabel(prefs.announceCallerMode)}"
                showFeedback(msg)
            }
        }
        settingsCard.addView(announceCallerButton)
        swipeDirectionButton = actionButton("اتجاه السحب للرد: ${if (prefs.swipeRightToAnswer) "يمينًا" else "يسارًا"}", subtle = true) {
            prefs.swipeRightToAnswer = !prefs.swipeRightToAnswer
            swipeDirectionButton.text = "اتجاه السحب للرد: ${if (prefs.swipeRightToAnswer) "يمينًا" else "يسارًا"}"
            showFeedback(if (prefs.swipeRightToAnswer) "اسحب يمينًا للرد على المكالمة." else "اسحب يسارًا للرد على المكالمة.")
        }
        settingsCard.addView(swipeDirectionButton)
        settingsCard.addView(bodyText(
            "حساس القرب والوضع الهادئ ونطق اسم المتصل واتجاه سحب الرد تخص المكالمة نفسها. نطق الاسم متوقف افتراضيًا حفاظًا على الخصوصية."
        ).apply {
            textSize = 12.5f
            setTextColor(color(R.color.on_surface_variant))
            setPadding(0, dp(6), 0, 0)
        })
        column.addView(settingsCard)

        // Dialpad section (clipboard paste suggestion)
        val dialpadCard = elevatedCard()
        dialpadCard.addView(sectionHeader("لوحة الاتصال", R.drawable.ic_tab_keypad, R.color.accent, R.color.accent_container))
        clipboardSuggestionSwitch = Switch(this).apply {
            text = "اقتراح لصق رقم من الحافظة"
            textSize = 15f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            minimumHeight = dp(52)
            isChecked = prefs.clipboardSuggestionEnabled
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                prefs.clipboardSuggestionEnabled = checked
                if (!checked) hideClipboardPill() else maybeOfferClipboardNumber()
                showFeedback(
                    if (checked) "سيُقترح لصق رقم الحافظة عند فتح اللوحة."
                    else "تم إيقاف اقتراح الحافظة."
                )
            }
        }
        dialpadCard.addView(clipboardSuggestionSwitch)
        dialStyleButton = actionButton(dialStyleLabel()) {
            prefs.dialStyleAnalog = !prefs.dialStyleAnalog
            dialStyleButton.text = dialStyleLabel()
            applyDialStyle()
            showFeedback(
                if (prefs.dialStyleAnalog) "تم تفعيل قرص الاتصال الدوّار Analog."
                else "تم الرجوع لشكل لوحة الاتصال الكلاسيكي."
            )
        }
        dialpadCard.addView(dialStyleButton)
        dialSoundsSwitch = Switch(this).apply {
            text = "أصوات لوحة الاتصال"
            textSize = 15f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            minimumHeight = dp(52)
            isChecked = prefs.dialSoundsEnabled
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                prefs.dialSoundsEnabled = checked
                showFeedback(
                    if (checked) "أصوات لوحة الاتصال تعمل (وتحترم الوضع الصامت)."
                    else "تم إيقاف أصوات لوحة الاتصال."
                )
            }
        }
        dialpadCard.addView(dialSoundsSwitch)
        dialpadCard.addView(bodyText(
            "أصوات مُصنّعة برمجيًا: نقرات حركة القرص أثناء السحب والرجوع، ونغمة لكل رقم يُقبَل. تعمل في الشكلين الكلاسيكي والدوّار، وتتوقف تلقائيًا في الوضع الصامت/الاهتزاز."
        ).apply {
            textSize = 12.5f
            setTextColor(color(R.color.on_surface_variant))
            setPadding(0, dp(2), 0, 0)
        })
        dialpadCard.addView(bodyText(
            "عند فتح لوحة الاتصال وكانت الحافظة تحتوي رقم هاتف، يظهر اقتراح للصقه بضغطة واحدة. لا يُلصق شيء تلقائيًا أبدًا، ولا يُحفظ محتوى الحافظة أو يُسجَّل؛ القراءة تتم فقط أثناء فتح اللوحة والتطبيق في المقدمة."
        ).apply {
            textSize = 12.5f
            setTextColor(color(R.color.on_surface_variant))
            setPadding(0, dp(2), 0, 0)
        })
        column.addView(dialpadCard)

        // Privacy section (blocked numbers + recordings lock toggle)
        val privacyCard = elevatedCard()
        privacyCard.addView(sectionHeader("الخصوصية وحظر الأرقام", R.drawable.ic_shield, R.color.warning_amber, R.color.warning_container))
        blockedNumbersButton = actionButton("إدارة الأرقام المحظورة") {
            MainDialogs.showBlockedNumbersDialog(
                activity = this,
                bgExecutor = bgExecutor,
                onChanged = { if (activeTab == TAB_RECENTS || allRecentRows.isNotEmpty()) loadRecents() },
                onMessage = { showFeedback(it) }
            )
        }
        privacyCard.addView(blockedNumbersButton)
        themeButton = actionButton("لون التطبيق: ${MainDialogs.themeLabel(prefs.accentTheme)}", subtle = true) {
            MainDialogs.showThemePickerDialog(this, prefs) {
                recreate()
            }
        }
        column.addView(privacyCard)

        // Appearance section
        val appearanceCard = elevatedCard()
        appearanceCard.addView(sectionHeader("المظهر", R.drawable.ic_tune, R.color.accent, R.color.accent_container))
        appearanceCard.addView(themeButton)
        column.addView(appearanceCard)

        // Backup section
        val backupCard = elevatedCard()
        backupCard.addView(sectionHeader("البيانات والنسخ الاحتياطي", R.drawable.ic_folder, R.color.accent, R.color.accent_container))

        val backupRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        backupRow.addView(
            actionButton("تصدير الإعدادات", subtle = true) {
                @Suppress("DEPRECATION")
                startActivityForResult(
                    Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TITLE, "mutasil_settings.txt")
                    },
                    REQUEST_EXPORT_SETTINGS
                )
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                    topMargin = dp(8)
                    marginEnd = dp(4)
                }
            }
        )
        backupRow.addView(
            actionButton("استيراد الإعدادات", subtle = true) {
                @Suppress("DEPRECATION")
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "text/*"
                    },
                    REQUEST_IMPORT_SETTINGS
                )
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                    topMargin = dp(8)
                    marginStart = dp(4)
                }
            }
        )
        backupCard.addView(backupRow)
        backupCard.addView(bodyText(
            "تصدير واستيراد تفضيلات التطبيق فقط — بدون أرقام أو سجلات أو تسجيلات. اسم وصورة المتصل يظهران تلقائيًا بعد منح صلاحية جهات الاتصال من تبويب «الأسماء»."
        ).apply {
            textSize = 12.5f
            setTextColor(color(R.color.on_surface_variant))
            setPadding(0, dp(6), 0, 0)
        })
        column.addView(backupCard)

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
        cubeHelperSwitch = Switch(this).apply {
            text = "وضع Cube Helper (تحسين التسجيل عبر مساعد الوصول)"
            textSize = 15f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            minimumHeight = dp(52)
            isChecked = prefs.cubeHelperModeEnabled
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                prefs.cubeHelperModeEnabled = checked
                refreshRecorderHelperButton()
                showFeedback(
                    if (checked) "تم تفعيل وضع Cube Helper — فعّل «مساعد التسجيل» من إعدادات إمكانية الوصول بالأسفل."
                    else "تم إيقاف وضع Cube Helper."
                )
            }
        }
        recorderCard.addView(cubeHelperSwitch)
        autoSpeakerSwitch = Switch(this).apply {
            text = "تشغيل المكبر تلقائيًا عند بدء التسجيل بالميكروفون"
            textSize = 15f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            minimumHeight = dp(52)
            isChecked = prefs.autoSpeakerOnRecord
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                prefs.autoSpeakerOnRecord = checked
                showFeedback(
                    if (checked) "سيُشغَّل المكبر عند بدء أي تسجيل ميكروفون (قد يسمعك من حولك)."
                    else "تم إيقاف التشغيل التلقائي للمكبر."
                )
            }
        }
        recorderCard.addView(autoSpeakerSwitch)
        recorderCard.addView(bodyText(
            "التسجيل محلي وبمؤشر ظاهر دائمًا. طريقة العمل وقيودها موضّحة في صفحة «اعرف اكتر»."
        ).apply {
            textSize = 12.5f
            setTextColor(color(R.color.on_surface_variant))
            setPadding(0, dp(2), 0, dp(6))
        })
        recorderCard.addView(actionButton("اعرف اكتر") {
            showRecordingInfo()
        })
        recorderHelperButton = actionButton("") {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: Exception) {
                showFeedback("افتح إعدادات إمكانية الوصول وفعّل مساعد التسجيل.")
            }
        }
        recorderCard.addView(recorderHelperButton)
        refreshRecorderHelperButton()

        recordingFolderButton = actionButton("مكان الحفظ: ${CallRecorder.selectedFolderLabel(this)}") {
            MainDialogs.confirmExternalFolderSelection(this) {
                @Suppress("DEPRECATION")
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                    },
                    REQUEST_RECORDINGS_FOLDER
                )
            }
        }
        recorderCard.addView(recordingFolderButton)
        recorderCard.addView(actionButton("الرجوع لمجلد التطبيق الداخلي المحمي", subtle = true) {
            prefs.recordingsTreeUri = null
            recordingFolderButton.text = "مكان الحفظ: ${CallRecorder.selectedFolderLabel(this)}"
            recordingMetaCache.evictAll()
            refreshRecordings()
            showFeedback("تم اختيار مجلد التطبيق الداخلي المحمي.")
        })
        column.addView(recorderCard)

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
        lockRecordingsSwitch = Switch(this).apply {
            text = "قفل قائمة التسجيلات بالبصمة / قفل الشاشة"
            textSize = 14f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface))
            minimumHeight = dp(48)
            isChecked = prefs.lockRecordings
            setOnCheckedChangeListener { _, checked ->
                if (suppressSwitchCallbacks) return@setOnCheckedChangeListener
                prefs.lockRecordings = checked
                if (checked) {
                    recordingsUnlockedThisSession = false
                    stopPlayback()
                }
                refreshRecordings()
                showFeedback(if (checked) "قائمة التسجيلات مقفولة الآن." else "تم إلغاء قفل قائمة التسجيلات.")
            }
        }
        // The lock toggle itself lives in the privacy card above.
        privacyCard.addView(lockRecordingsSwitch)
        recordingsCard.addView(actionButton("فتح تبويب «التسجيلات»") {
            showTab(TAB_RECORDINGS)
        })
        recordingsCard.addView(bodyText(
            "كل التسجيلات المحفوظة بالاسم والتاريخ والمدة والحجم والمصدر، مع بحث وتشغيل ومشاركة وإعادة تسمية وحذف — في تبويب «التسجيلات» أسفل الشاشة."
        ).apply {
            textSize = 12.5f
            setTextColor(color(R.color.on_surface_variant))
            setPadding(0, dp(2), 0, dp(4))
        })
        column.addView(recordingsCard)

        // Diagnostics section
        val diagCard = elevatedCard()
        diagCard.addView(sectionHeader("التشخيص والنظام", R.drawable.ic_shield, R.color.warning_amber, R.color.warning_container))
        diagCard.addView(actionButton("مختبر التسجيل (Recording Lab)") {
            startActivity(Intent(this@MainActivity, RecordingLabActivity::class.java))
        })
        diagCard.addView(actionButton("عرض / إخفاء التشخيص") {
            val showing = diagnosticsText.visibility == View.VISIBLE
            diagnosticsText.visibility = if (showing) View.GONE else View.VISIBLE
            copyDiagnosticsButton.visibility = if (showing) View.GONE else View.VISIBLE
            shareDiagnosticsButton.visibility = if (showing) View.GONE else View.VISIBLE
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
        shareDiagnosticsButton = actionButton("مشاركة تقرير التشخيص", subtle = true) {
            val text = diagnostics()
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "تقرير تشخيص نداء")
                putExtra(Intent.EXTRA_TEXT, text)
            }
            runCatching { startActivity(Intent.createChooser(intent, "مشاركة التشخيص")) }
                .onFailure { showFeedback("تعذّرت مشاركة تقرير التشخيص.") }
        }.apply { visibility = View.GONE }
        diagCard.addView(shareDiagnosticsButton)
        column.addView(diagCard)

        // About card
        val versionName = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: "—"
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

    private fun refreshRecorderHelperButton() {
        val enabled = RecorderAccessibilityService.isEnabled(this)
        val armed = RecorderAccessibilityService.isArmed(this)
        recorderHelperButton.text = when {
            armed -> "مساعد التسجيل: مفعّل ووضع Cube Helper جاهز"
            enabled -> "مساعد التسجيل: الخدمة مفعّلة لكن وضع Cube Helper مطفي من الأعلى"
            else -> "مساعد التسجيل (اختياري): غير مفعّل"
        }
        recorderHelperButton.setTextColor(
            color(if (armed) R.color.call_green else R.color.on_surface)
        )
    }

    /** Loads recordings off the main thread so SAF DocumentFile IPC never freezes UI. */
    private fun refreshRecordings() {
        if (!::recordingsTabContainer.isInitialized) return
        if (prefs.lockRecordings && !recordingsUnlockedThisSession) {
            recordingsTabContainer.removeAllViews()
            recordingsTabHeader.text = "التسجيلات (مقفولة)"
            if (::recordingsHeader.isInitialized) {
                recordingsHeader.text = "التسجيلات المحفوظة (مقفولة)"
            }
            allRecordings = emptyList()
            updateHeaderSubtitle()
            if (::recordingsSearchInput.isInitialized) {
                recordingsSearchInput.visibility = View.GONE
            }
            recordingsTabContainer.addView(bodyText("التسجيلات محمية بقفل الشاشة أو البصمة.").apply {
                textSize = 13.5f
                setTextColor(color(R.color.on_surface_variant))
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(4))
            })
            recordingsTabContainer.addView(actionButton("فتح قفل التسجيلات", primary = true) {
                awaitingCredentialUnlock = true
                MainDialogs.authenticateForRecordings(
                    activity = this,
                    credentialRequestCode = REQUEST_UNLOCK_RECORDINGS,
                    onUnlocked = {
                        awaitingCredentialUnlock = false
                        recordingsUnlockedThisSession = true
                        refreshRecordings()
                    },
                    onMessage = {
                        awaitingCredentialUnlock = false
                        showFeedback(it)
                    }
                )
            })
            return
        }
        if (::recordingsSearchInput.isInitialized) {
            recordingsSearchInput.visibility = View.VISIBLE
        }
        val gen = ++recordingsLoadGen
        bgExecutor.execute {
            val items = runCatching { CallRecorder.listRecordings(this) }.getOrDefault(emptyList())
            runOnUiThread {
                if (isFinishing || isDestroyed || gen != recordingsLoadGen) return@runOnUiThread
                allRecordings = items
                renderRecordings(items)
            }
        }
    }

    private fun renderRecordings(items: List<CallRecorder.RecordingFile>) {
        if (!::recordingsTabContainer.isInitialized) return
        recordingsTabContainer.removeAllViews()
        recordingPlayButtons.clear()
        recordingProgressBars.clear()
        activePlayButton = null
        activePlayProgress = null

        val filtered = items.filter { rec ->
            val cachedName = recordingMetaCache
                .get("${rec.key}|${rec.lastModifiedMillis}|${rec.sizeBytes}")?.first
            CallRecorder.matchesRecordingSearch(rec, cachedName, recordingsSearchQuery)
        }
        recordingsTabHeader.text = when {
            items.isEmpty() -> "التسجيلات"
            filtered.isEmpty() -> "التسجيلات (لا نتائج)"
            filtered.size <= 30 -> "التسجيلات (${filtered.size})"
            else -> "التسجيلات (أحدث 30 من ${filtered.size})"
        }
        if (::recordingsHeader.isInitialized) {
            recordingsHeader.text = when {
                prefs.lockRecordings && !recordingsUnlockedThisSession ->
                    "التسجيلات المحفوظة (مقفولة)"
                items.isEmpty() -> "التسجيلات المحفوظة"
                else -> "التسجيلات المحفوظة (${items.size})"
            }
        }
        updateHeaderSubtitle()

        if (filtered.isEmpty()) {
            recordingsTabContainer.addView(bodyText(
                if (items.isEmpty()) "لا توجد تسجيلات محفوظة بعد." else "لا توجد نتائج مطابقة للبحث."
            ).apply {
                textSize = 13.5f
                setTextColor(color(R.color.on_surface_variant))
                setPadding(0, dp(10), 0, dp(4))
                gravity = Gravity.CENTER
            })
            if (items.isEmpty()) {
                recordingsTabContainer.addView(actionButton("فتح لوحة الاتصال") {
                    showTab(TAB_DIALPAD)
                })
            }
            return
        }

        filtered.take(30).forEachIndexed { index, rec ->
            if (index > 0) {
                recordingsTabContainer.addView(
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
            val sourceText = CallRecorder.recordingSourceLabel(rec)

            val titleView = TextView(this).apply {
                text = CallRecorder.recordingDisplayTitle(rec, null)
                textSize = 15f
                typeface = UiKit.arabic(this@MainActivity, bold = true)
                setTextColor(color(R.color.on_surface))
            }
            val metaView = TextView(this).apply {
                text = "$whenText • $sizeText • $sourceText"
                textSize = 12.5f
                typeface = UiKit.arabic(this@MainActivity, bold = false)
                setTextColor(color(R.color.on_surface_variant))
            }
            val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000
                progress = 0
                visibility = if (playingPath == rec.key) View.VISIBLE else View.GONE
            }
            row.addView(titleView)
            row.addView(metaView)
            if (rec.isLegacyExternal) {
                row.addView(TextView(this).apply {
                    text = "⚠ تخزين خارجي قديم — غير مشفّر"
                    textSize = 11.5f
                    typeface = UiKit.arabic(this@MainActivity, bold = true)
                    setTextColor(color(R.color.warning_amber))
                    background = UiKit.rounded(this@MainActivity, color(R.color.warning_container), 8f)
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                }, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) })
            }
            row.addView(
                progressBar,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)).apply {
                    topMargin = dp(6)
                }
            )

            val cacheKey = "${rec.key}|${rec.lastModifiedMillis}|${rec.sizeBytes}"
            val cached = recordingMetaCache.get(cacheKey)
            if (cached != null) {
                applyRecordingMeta(rec, titleView, metaView, whenText, sizeText, sourceText, cached)
            } else {
                bgExecutor.execute {
                    val extracted = CallRecorder.extractNumberFromFileName(rec.name)
                    val contactName = extracted
                        ?.takeIf { !it.startsWith("xxxx") }
                        ?.let { ContactLookup.lookup(this, it).displayName }
                    val durationMs = CallRecorder.readDurationMillis(this, rec)
                    val pair = contactName to durationMs
                    recordingMetaCache.put(cacheKey, pair)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        applyRecordingMeta(rec, titleView, metaView, whenText, sizeText, sourceText, pair)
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
            recordingProgressBars[rec.key] = progressBar
            if (isPlaying) {
                activePlayButton = playBtn
                activePlayProgress = progressBar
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
            val renameBtn = ImageButton(this).apply {
                minimumWidth = dp(48)
                minimumHeight = dp(48)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = "إعادة تسمية التسجيل"
                setImageDrawable(
                    UiKit.tintedIcon(this@MainActivity, R.drawable.ic_edit, color(R.color.accent), 20)
                )
                background = UiKit.rippleOval(
                    this@MainActivity,
                    color(R.color.surface_variant),
                    color(R.color.accent_ripple)
                )
                UiMotion.pressFeedback(this)
                setOnClickListener {
                    UiKit.tapHaptic(it)
                    confirmRenameRecording(rec)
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
                renameBtn,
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
            recordingsTabContainer.addView(row)
        }
    }

    private fun applyRecordingMeta(
        rec: CallRecorder.RecordingFile,
        titleView: TextView,
        metaView: TextView,
        whenText: String,
        sizeText: String,
        sourceText: String,
        meta: Pair<String?, Long>
    ) {
        val (contactName, durationMs) = meta
        titleView.text = CallRecorder.recordingDisplayTitle(rec, contactName)
        val numberLabel = CallRecorder.recordingNumberLabel(
            CallRecorder.extractNumberFromFileName(rec.name)
        )
        val parts = listOfNotNull(
            whenText,
            if (durationMs > 0L) CallDuration.format(durationMs) else null,
            sizeText,
            sourceText,
            numberLabel
        )
        metaView.text = parts.joinToString(" • ")
    }

    private fun shareRecording(rec: CallRecorder.RecordingFile) {
        try {
            val uri = rec.uri ?: FileProvider.getUriForFile(
                this, "$packageName.fileprovider", rec.file!!
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = if (rec.isWav) "audio/wav" else "audio/mp4"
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
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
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
            val bar = recordingProgressBars[path]
            if (btn != null) {
                activePlayButton = btn
                activePlayProgress = bar
                btn.text = "إيقاف"
                btn.background = UiKit.rippleRect(this, color(R.color.accent), 20f, 0x44FFFFFF)
                btn.setTextColor(color(R.color.on_call_action))
                bar?.progress = 0
                bar?.visibility = View.VISIBLE
                uiHandler.removeCallbacks(playbackTicker)
                uiHandler.post(playbackTicker)
            }
        } catch (_: Exception) {
            stopPlayback()
            showFeedback("تعذّر تشغيل التسجيل.")
        }
    }

    private fun stopPlayback() {
        uiHandler.removeCallbacks(playbackTicker)
        activePlayButton?.let { btn ->
            btn.text = "تشغيل"
            btn.background = UiKit.rippleRect(
                this, color(R.color.accent_container), 20f, color(R.color.accent_ripple)
            )
            btn.setTextColor(color(R.color.accent))
        }
        activePlayProgress?.let { bar ->
            bar.progress = 0
            bar.visibility = View.GONE
        }
        activePlayButton = null
        activePlayProgress = null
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

    private fun confirmRenameRecording(rec: CallRecorder.RecordingFile) {
        val lower = rec.name.lowercase()
        val baseName = if (lower.endsWith(".m4a") || lower.endsWith(".wav")) {
            rec.name.dropLast(4)
        } else {
            rec.name
        }
        val input = EditText(this).apply {
            setText(baseName)
            setSelection(text.length)
            hint = "اسم التسجيل"
            textSize = 15f
            isSingleLine = true
        }
        AlertDialog.Builder(this)
            .setTitle("إعادة تسمية التسجيل")
            .setView(input)
            .setPositiveButton("حفظ") { _, _ ->
                val newName = CallRecorder.recordingFileNameWithExt(
                    input.text?.toString().orEmpty(), rec.name
                )
                if (newName == rec.name) return@setPositiveButton
                if (playingPath == rec.key) stopPlayback()
                bgExecutor.execute {
                    val renamed = runCatching {
                        if (rec.uri != null) {
                            val doc = androidx.documentfile.provider.DocumentFile
                                .fromSingleUri(this@MainActivity, rec.uri)
                            doc?.renameTo(newName) == true
                        } else {
                            val file = rec.file ?: return@runCatching false
                            val dest = File(file.parentFile, newName)
                            !dest.exists() && file.renameTo(dest)
                        }
                    }.getOrDefault(false)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (renamed) {
                            recordingMetaCache.evictAll()
                            refreshRecordings()
                            showFeedback("تمت إعادة تسمية التسجيل.")
                        } else {
                            showFeedback("تعذّرت إعادة التسمية؛ قد يكون الاسم مستخدمًا أو المجلد غير متاح.")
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
        simButton.visibility = if (sims.isEmpty()) View.GONE else View.VISIBLE
        simButtonText.text = when {
            sims.isEmpty() -> ""
            selectedSim != null -> selectedSim!!.label
            choice.savedChoiceGone -> "اختر شريحة"
            else -> "اختيار النظام"
        }
        simButton.isEnabled = sims.isNotEmpty()
        updateHeaderSubtitle()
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
                showFeedback("الشريحة الافتراضية: ${sims[which].label}")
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

        // Call-log search bar (Arabic/Latin name or number)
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
        recentsSearch = EditText(this).apply {
            hint = "بحث في السجل بالاسم أو الرقم…"
            textSize = 14.5f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            background = null
            setPadding(dp(10), dp(12), dp(10), dp(12))
            setTextColor(color(R.color.on_surface))
            setHintTextColor(color(R.color.on_surface_variant))
            isSingleLine = true
            contentDescription = "بحث في سجل المكالمات"
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    recentsClearButton.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                    applyRecentsFilter()
                }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            })
        }
        searchBox.addView(recentsSearch, LinearLayout.LayoutParams(0, dp(48), 1f))
        recentsClearButton = ImageButton(this).apply {
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            visibility = View.GONE
            contentDescription = "مسح بحث السجل"
            setImageDrawable(
                UiKit.tintedIcon(this@MainActivity, R.drawable.ic_close, color(R.color.on_surface_variant), 18)
            )
            background = UiKit.rippleOval(this@MainActivity, 0x00000000, color(R.color.neutral_ripple))
            setOnClickListener {
                UiKit.tapHaptic(it)
                recentsSearch.setText("")
            }
        }
        searchBox.addView(recentsClearButton, LinearLayout.LayoutParams(dp(48), dp(48)))
        column.addView(
            searchBox,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        )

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
            onRowLongPress = { row, sanitized ->
                MainDialogs.showRecentActionsDialog(
                    activity = this,
                    row = row,
                    sanitized = sanitized,
                    bgExecutor = bgExecutor,
                    onCall = { showFeedback(TelecomHelper.placeCall(this, sanitized, selectedSim)) },
                    onCopy = {
                        val clipboard = getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(ClipData.newPlainText("رقم الهاتف", row.number))
                        showFeedback("تم نسخ الرقم.")
                    },
                    onSaveContact = {
                        MainDialogs.openAddContact(this, sanitized) { showFeedback(it) }
                    },
                    onBlockChanged = { loadRecents() },
                    onMessage = { showFeedback(it) }
                )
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

    private fun updateRecentsFilterButtons() {
        if (!::recentsAllButton.isInitialized) return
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
        val query = if (::recentsSearch.isInitialized) recentsSearch.text.toString().trim() else ""
        val byType = if (recentsMissedOnly) {
            allRecentRows.filter {
                it.type == CallLog.Calls.MISSED_TYPE || it.type == CallLog.Calls.REJECTED_TYPE
            }
        } else {
            allRecentRows
        }
        val filtered = if (query.isEmpty()) {
            byType
        } else {
            byType.filter { T9Search.matchesText(it.name.orEmpty(), it.number, query) }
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
            recentsEmptyTitle.text = when {
                allRecentRows.isEmpty() -> "لا توجد مكالمات بعد"
                query.isNotEmpty() -> "لا نتائج للبحث"
                else -> "لا توجد مكالمات فائتة"
            }
            recentsEmptyBody.text = when {
                allRecentRows.isEmpty() -> "كل مكالماتك الواردة والصادرة والفائتة هتظهر هنا بمجرد إجرائها."
                query.isNotEmpty() -> "جرّب البحث باسم مختلف أو جزء من الرقم."
                else -> "رائع! مفيش مكالمات فائتة أو مرفوضة في السجل."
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
        val canReadContacts =
            checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        bgExecutor.execute {
            val contactSnapshot = if (existingContacts.isNotEmpty()) {
                existingContacts
            } else if (canReadContacts) {
                queryContacts()
            } else {
                emptyList()
            }
            val photoMap = contactSnapshot.mapNotNull { c ->
                c.photoUri?.let { normalizePhone(c.number) to it }
            }.toMap()
            val nameMap = contactSnapshot.associate { normalizePhone(it.number) to it.name }
            val rows = queryRecents(accountLabels, photoMap, nameMap)
            runOnUiThread {
                recentsLoading = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (allContacts.isEmpty() && contactSnapshot.isNotEmpty()) {
                    allContacts = contactSnapshot
                }
                allRecentRows = rows
                applyRecentsFilter()
            }
        }
    }

    private fun queryRecents(
        accountLabels: Map<String, String>,
        photoMap: Map<String, Uri>,
        nameMap: Map<String, String>
    ): List<RecentRow> {
        val rows = mutableListOf<RecentRow>()
        val blockedSet = if (BlockedNumbersHelper.canBlock(this)) {
            BlockedNumbersHelper.listBlocked(this).map { normalizePhone(it) }.toSet()
        } else {
            emptySet()
        }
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
                    val normalized = normalizePhone(num)
                    val resolvedName = cursor.stringOrNull(1) ?: nameMap[normalized]
                    rows.add(
                        RecentRow(
                            name = resolvedName,
                            number = num,
                            type = cursor.getInt(2),
                            dateMillis = cursor.getLong(3),
                            durationSeconds = cursor.getLong(4),
                            simLabel = cursor.stringOrNull(5)?.let { accountLabels[it] },
                            photoUri = photoMap[normalized],
                            isBlocked = normalized.isNotEmpty() && blockedSet.contains(normalized)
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
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(10), dp(16), dp(4))
        }

        // Rounded search bar with leading icon & clear button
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
            ).apply { bottomMargin = dp(10) }
        )

        // Source filter chips: All / Google / device-local / SIM / other
        contactsSourceChips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val chipDefs: List<Pair<ContactSource?, String>> = listOf(
            null to "الكل",
            ContactSource.GOOGLE to "Google",
            ContactSource.LOCAL to "محلي",
            ContactSource.SIM to "SIM",
            ContactSource.OTHER to "أخرى"
        )
        chipDefs.forEach { (source, chipLabel) ->
            val chip = TextView(this).apply {
                text = chipLabel
                textSize = 12.5f
                typeface = UiKit.arabic(this@MainActivity, bold = false)
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                setPadding(dp(14), dp(6), dp(14), dp(6))
                contentDescription = "فلترة جهات الاتصال: $chipLabel"
                UiMotion.pressFeedback(this)
                setOnClickListener {
                    UiKit.tapHaptic(it)
                    contactsSourceFilter = source
                    refreshContactSourceChips()
                    filterContacts()
                }
            }
            contactsSourceChipViews[source] = chip
            contactsSourceChips.addView(
                chip,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
            )
        }
        refreshContactSourceChips()
        column.addView(
            HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                addView(contactsSourceChips)
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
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

        val container = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        container.addView(
            column,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        val addContactFab = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            minimumHeight = dp(52)
            elevation = dp(6).toFloat()
            background = UiKit.gradientRippleRect(
                this@MainActivity,
                color(R.color.accent),
                color(R.color.accent),
                26f,
                0x44FFFFFF
            )
            setPadding(dp(18), dp(12), dp(20), dp(12))
            contentDescription = "إضافة جهة اتصال جديدة"
            isClickable = true
            isFocusable = true
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                val query = contactsSearch.text.toString().trim()
                val prefill = query.takeIf { NumberSanitizer.isDialable(NumberSanitizer.sanitize(it)) }
                MainDialogs.openAddContact(this@MainActivity, prefill) { msg ->
                    showFeedback(msg)
                }
            }
        }
        addContactFab.addView(
            ImageView(this).apply {
                setImageDrawable(
                    UiKit.tintedIcon(this@MainActivity, R.drawable.ic_person_add, color(R.color.on_call_action), 22)
                )
            },
            LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(8) }
        )
        addContactFab.addView(TextView(this).apply {
            text = "إضافة"
            textSize = 15f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.on_call_action))
        })
        container.addView(
            addContactFab,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(52),
                Gravity.BOTTOM or Gravity.START
            ).apply {
                bottomMargin = dp(16)
                marginStart = dp(16)
            }
        )
        return container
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
        // Account (Google / device-local / SIM / other) per contact id, from
        // RawContacts, so each row can show and filter by its source.
        data class AccountInfo(val source: ContactSource, val accountName: String?)
        val accountsByContactId = mutableMapOf<Long, AccountInfo>()
        try {
            contentResolver.query(
                ContactsContract.RawContacts.CONTENT_URI,
                arrayOf(
                    ContactsContract.RawContacts.CONTACT_ID,
                    ContactsContract.RawContacts.ACCOUNT_TYPE,
                    ContactsContract.RawContacts.ACCOUNT_TYPE_AND_DATA_SET,
                    ContactsContract.RawContacts.ACCOUNT_NAME
                ),
                null,
                null,
                null
            )?.use { cursor ->
                while (cursor.moveToNext() && accountsByContactId.size < 5000) {
                    if (cursor.isNull(0)) continue
                    val contactId = cursor.getLong(0)
                    val accountName = cursor.stringOrNull(3)
                    val source = ContactSources.classify(
                        cursor.stringOrNull(1), cursor.stringOrNull(2), accountName
                    )
                    val existing = accountsByContactId[contactId]
                    if (existing == null ||
                        (existing.source == ContactSource.UNKNOWN && source != ContactSource.UNKNOWN)
                    ) {
                        accountsByContactId[contactId] = AccountInfo(source, accountName)
                    }
                }
            }
        } catch (_: Exception) {
        }
        val rows = mutableListOf<ContactRow>()
        try {
            contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI,
                    ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                    ContactsContract.CommonDataKinds.Phone.TYPE,
                    ContactsContract.CommonDataKinds.Phone.LABEL
                ),
                null,
                null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
            )?.use { cursor ->
                while (cursor.moveToNext() && rows.size < 1000) {
                    val name = cursor.stringOrNull(0) ?: continue
                    val number = cursor.stringOrNull(1) ?: continue
                    val contactId = if (cursor.isNull(3)) -1L else cursor.getLong(3)
                    val phoneType = if (cursor.isNull(4)) null else cursor.getInt(4)
                    val typeLabel = phoneType?.let { type ->
                        ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                            resources, type, cursor.stringOrNull(5)
                        )
                    }
                    val account = accountsByContactId[contactId]
                    rows.add(
                        ContactRow(
                            name = name,
                            number = number,
                            photoUri = cursor.stringOrNull(2)?.let { Uri.parse(it) },
                            contactId = contactId,
                            source = account?.source ?: ContactSource.UNKNOWN,
                            accountName = account?.accountName,
                            typeLabel = typeLabel?.toString()
                        )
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

    private fun refreshContactSourceChips() {
        if (!::contactsSourceChips.isInitialized) return
        contactsSourceChipViews.forEach { (source, chip) ->
            val active = contactsSourceFilter == source
            chip.background = UiKit.rounded(
                this,
                color(if (active) R.color.accent_container else R.color.surface_elevated),
                16f,
                color(if (active) R.color.accent else R.color.stroke_subtle),
                1f
            )
            chip.setTextColor(
                color(if (active) R.color.accent else R.color.on_surface_variant)
            )
            chip.typeface = UiKit.arabic(this, bold = active)
        }
    }

    private fun filterContacts() {
        if (!::contactsAdapter.isInitialized) return
        val query = contactsSearch.text.toString().trim()
        val sourceFiltered = if (contactsSourceFilter == null) {
            allContacts
        } else {
            allContacts.filter { it.source == contactsSourceFilter }
        }
        val filtered = if (query.isEmpty()) {
            sourceFiltered
        } else {
            sourceFiltered.filter { T9Search.matchesText(it.name, it.number, query) }
        }
        if (filtered.isEmpty()) {
            contactsList.visibility = View.GONE
            contactsEmptyBox.visibility = View.VISIBLE
            contactsEmptyTitle.text = if (allContacts.isEmpty()) "لا توجد جهات اتصال" else "لا نتائج للبحث"
            contactsEmptyBody.text = if (allContacts.isEmpty()) {
                "لم يتم العثور على أرقام هواتف محفوظة على الجهاز."
            } else if (query.isEmpty() && contactsSourceFilter != null) {
                "لا توجد جهات اتصال من «${ContactSources.label(contactsSourceFilter!!)}» على هذا الجهاز."
            } else {
                "جرّب البحث باسم مختلف أو جزء من الرقم."
            }
            if (allContacts.isEmpty()) {
                contactsEmptyAction.text = "إضافة جهة اتصال"
                contactsEmptyAction.visibility = View.VISIBLE
                contactsEmptyAction.setOnClickListener {
                    MainDialogs.openAddContact(this, null) { showFeedback(it) }
                }
            } else {
                contactsEmptyAction.visibility = View.GONE
            }
        } else {
            contactsEmptyBox.visibility = View.GONE
            contactsList.visibility = View.VISIBLE
            contactsAdapter.update(filtered)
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

        contactDetailSource = TextView(this).apply {
            textSize = 13f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.accent))
        }
        heroCard.addView(
            contactDetailSource,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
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

        // Secondary action tiles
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
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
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
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
        )
        val blockTile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = dp(76)
            background = UiKit.rippleRect(
                this@MainActivity,
                color(R.color.surface_elevated),
                20f,
                color(R.color.call_red_container),
                color(R.color.stroke_subtle),
                1f
            )
            setPadding(dp(10), dp(14), dp(10), dp(14))
            isClickable = true
            isFocusable = true
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                toggleBlockFromContactDetail()
            }
        }
        contactDetailBlockIcon = ImageView(this).apply {
            setImageDrawable(
                UiKit.tintedIcon(this@MainActivity, R.drawable.ic_block, color(R.color.call_red), 22)
            )
        }
        contactDetailBlockLabel = TextView(this).apply {
            text = "حظر الرقم"
            textSize = 13f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.call_red))
        }
        blockTile.addView(contactDetailBlockIcon, LinearLayout.LayoutParams(dp(22), dp(22)))
        blockTile.addView(
            contactDetailBlockLabel,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )
        actionsRow.addView(
            blockTile,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
            }
        )
        column.addView(
            actionsRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )

        // Message / share row
        val messageShareRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        messageShareRow.addView(
            detailActionTile(R.drawable.ic_message, "رسالة") { openSmsForDetail() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(4)
            }
        )
        messageShareRow.addView(
            detailActionTile(R.drawable.ic_share, "مشاركة") { shareContactFromDetail() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
            }
        )
        column.addView(
            messageShareRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )

        // View / edit in the system contacts app row
        val systemRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        systemRow.addView(
            detailActionTile(R.drawable.ic_info, "عرض بالنظام") {
                openContactInSystemApp(edit = false)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(4)
            }
        )
        systemRow.addView(
            detailActionTile(R.drawable.ic_edit, "تعديل بالنظام") {
                openContactInSystemApp(edit = true)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
            }
        )
        column.addView(
            systemRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )
        return scroll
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
        contactDetailSource.text = buildString {
            append(ContactSources.label(row.source))
            row.accountName?.takeIf { it.isNotBlank() }?.let {
                append(" • ")
                append(it)
            }
            row.typeLabel?.takeIf { it.isNotBlank() }?.let {
                append(" • ")
                append(it)
            }
        }
        contactDetailAvatar.background = UiKit.avatarGradient(this, row.name)
        contactDetailAvatar.text = UiKit.avatarInitial(row.name)
        UiKit.loadPhoto(this, row.photoUri, contactDetailPhoto, contactDetailAvatar)
        updateContactBlockState(false)
        bgExecutor.execute {
            val blocked = BlockedNumbersHelper.canBlock(this) &&
                BlockedNumbersHelper.isBlocked(this, row.number)
            runOnUiThread {
                if (isFinishing || isDestroyed || contactDetailRow?.number != row.number) return@runOnUiThread
                updateContactBlockState(blocked)
            }
        }
        showTab(TAB_CONTACT_DETAIL)
    }

    private fun updateContactBlockState(blocked: Boolean) {
        contactDetailIsBlocked = blocked
        if (!::contactDetailBlockLabel.isInitialized) return
        contactDetailBlockLabel.text = if (blocked) "إلغاء الحظر" else "حظر الرقم"
        val tint = color(if (blocked) R.color.call_green else R.color.call_red)
        contactDetailBlockLabel.setTextColor(tint)
        contactDetailBlockIcon.setImageDrawable(
            UiKit.tintedIcon(this, R.drawable.ic_block, tint, 22)
        )
    }

    private fun openSmsForDetail() {
        val row = contactDetailRow ?: return
        val sanitized = NumberSanitizer.sanitize(row.number)
        try {
            startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$sanitized")))
        } catch (_: Exception) {
            showFeedback("لا يوجد تطبيق رسائل متاح لإرسال رسالة.")
        }
    }

    private fun shareContactFromDetail() {
        val row = contactDetailRow ?: return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, row.name)
            putExtra(Intent.EXTRA_TEXT, "${row.name}\n${row.number}")
        }
        runCatching { startActivity(Intent.createChooser(intent, "مشاركة جهة الاتصال")) }
            .onFailure { showFeedback("تعذّرت مشاركة جهة الاتصال.") }
    }

    private fun openContactInSystemApp(edit: Boolean) {
        val row = contactDetailRow ?: return
        if (row.contactId <= 0L) {
            showFeedback("لا يتوفر معرف لهذه الجهة لفتحها في تطبيق النظام.")
            return
        }
        val uri = ContentUris.withAppendedId(
            ContactsContract.Contacts.CONTENT_URI, row.contactId
        )
        val intent = Intent(if (edit) Intent.ACTION_EDIT else Intent.ACTION_VIEW, uri)
        try {
            startActivity(intent)
        } catch (_: Exception) {
            showFeedback(
                if (edit) "تعذّر فتح محرر جهات الاتصال."
                else "تعذّر فتح جهة الاتصال في تطبيق النظام."
            )
        }
    }

    private fun toggleBlockFromContactDetail() {
        val row = contactDetailRow ?: return
        val targetBlocked = !contactDetailIsBlocked
        bgExecutor.execute {
            if (!BlockedNumbersHelper.canBlock(this)) {
                runOnUiThread { showFeedback("عيّن «نداء» كافتراضي لتفعيل حظر الأرقام.") }
                return@execute
            }
            val ok = if (targetBlocked) {
                BlockedNumbersHelper.block(this, row.number)
            } else {
                BlockedNumbersHelper.unblock(this, row.number)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (ok) {
                    updateContactBlockState(targetBlocked)
                    showFeedback(if (targetBlocked) "تم حظر ${row.name}." else "تم إلغاء حظر ${row.name}.")
                    if (allRecentRows.isNotEmpty()) loadRecents()
                } else {
                    showFeedback("تعذّر تحديث حالة الحظر.")
                }
            }
        }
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
        setupDefaultButton.visibility = if (isDefault) View.GONE else View.VISIBLE
        setupPermissionsButton.visibility = if (missing.isEmpty()) View.GONE else View.VISIBLE
        setupNotificationsButton.visibility = if (notificationsOff) View.VISIBLE else View.GONE
        setupFullScreenButton.visibility = if (fullScreenOff) View.VISIBLE else View.GONE

        val stroke = if (fullScreenOff) color(R.color.warning_amber) else color(R.color.accent)
        setupCard.background = UiKit.rounded(this, color(R.color.surface_elevated), 22f, stroke, 1.5f)
        setupText.text = buildString {
            if (!isDefault) append("«نداء» ليس تطبيق الاتصال الافتراضي بعد. ")
            if (missing.isNotEmpty()) append("صلاحيات الاتصال غير مكتملة. ")
            if (notificationsOff) append("إشعارات التطبيق مقفولة. ")
            if (fullScreenOff) {
                append("⚠ إذن الإشعار بملء الشاشة مقفول — على Android 14+ قد لا تظهر شاشة المكالمة الواردة فوق القفل حتى تفعّله من الإعدادات. ")
            }
            append("أكمل الخطوات المطلوبة ليعمل الاتصال والإشعارات بشكل كامل.")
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
            showFeedback("افتح الإعدادات > التطبيقات > متصل > الإشعارات.")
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
        if (requestCode == REQUEST_UNLOCK_RECORDINGS) {
            awaitingCredentialUnlock = false
            if (resultCode == RESULT_OK) {
                recordingsUnlockedThisSession = true
                refreshRecordings()
            } else {
                showFeedback("تم إلغاء فتح قفل التسجيلات.")
            }
            return
        }
        if (requestCode == REQUEST_EXPORT_SETTINGS && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            bgExecutor.execute {
                val ok = MainDialogs.writeBackupToUri(this, uri, prefs)
                runOnUiThread {
                    showFeedback(if (ok) "تم تصدير الإعدادات بنجاح." else "تعذّر تصدير الإعدادات.")
                }
            }
            return
        }
        if (requestCode == REQUEST_IMPORT_SETTINGS && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            bgExecutor.execute {
                val ok = MainDialogs.readBackupFromUri(this, uri, prefs)
                runOnUiThread {
                    if (ok) {
                        showFeedback("تم استيراد الإعدادات.")
                        recreate()
                    } else {
                        showFeedback("ملف الإعدادات غير صالح أو تعذّرت قراءته.")
                    }
                }
            }
            return
        }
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
                    showFeedback("تم تحديث مجلد حفظ التسجيلات (غير مشفّر).")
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

    /**
     * Short in-app explanation replacing the former long settings paragraph
     * (v1.4.0): what changed, how recording works, and its honest limits,
     * with a shortcut to the GitHub release notes in the browser.
     */
    private fun showRecordingInfo() {
        val text = "كيف يعمل التسجيل؟\n" +
            "يجرّب التطبيق مصادر صوت مرتّبة ويتحقق بعد ثانيتين من وجود صوت فعلي؛ الصامت يُحذف ويُنتقل للتالي. عند المكبّر يبدأ بـVOICE_RECOGNITION (ومع Cube Helper مع MODE_IN_COMMUNICATION) لأن Android 10 يسمح به لخدمة الوصول أثناء المكالمة.\n\n" +
            "ما الجديد في v1.4.0؟\n" +
            "• التقاط خام 48kHz ثم حفظ AAC — بلا AGC أو محدّد صوت يرفع الصوت أو يضغطه.\n" +
            "• مؤثرات AEC/NS/AGC تُعطَّل فقط إذا أدرجها النظام في إعدادات التسجيل الفعلية، ويُسجَّل ذلك في التشخيص.\n" +
            "• وضع الصوت يُحرَّر بـMODE_NORMAL فقط — لا نستعيد وضعًا سابقًا ولا نطلب MODE_IN_CALL.\n" +
            "• تنبيه «التسجيل مكتوم» إذا بلّغ النظام عن كتم عميل التسجيل أو وردت أصفار كاملة لأكثر من 3 ثوانٍ.\n" +
            "• «مختبر التسجيل» في قسم التشخيص يقارن خمسة إعدادات (A–E) بسجلات NidaaRec لمعرفة سبب الكتم.\n\n" +
            "القيود بصراحة:\n" +
            "التسجيل عبر الميكروفون فقط في الغالب: صوت الطرف الآخر يُلتقط صوتيًا من السماعة/المكبّر، وقد يكتمه معالج الصدى في الهاردوير، وتضعف النتيجة مع السماعات. لا ندّعي تسجيل الطرفين إلا إذا أثبت مصدر خط رقمي صوتًا فعليًا غير صفري.\n\n" +
            "اختبر الملف بعد كل تسجيل وبموافقة جميع الأطراف."
        AlertDialog.Builder(this)
            .setTitle("تسجيل المكالمات — اعرف اكتر")
            .setMessage(text)
            .setPositiveButton("ملاحظات إصدار v1.4.0") { _, _ ->
                runCatching {
                    startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("https://github.com/0i-aui/Realme3-Dialer/releases/tag/v1.4.0")
                        )
                    )
                }.onFailure { showFeedback("تعذّر فتح ملاحظات الإصدار.") }
            }
            .setNegativeButton("إغلاق", null)
            .show()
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
        return "Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})" +
            " | ${Build.MANUFACTURER} ${Build.MODEL}" +
            "\nنسخة التطبيق: $version" +
            "\nisRoleAvailable(ROLE_DIALER)=" +
            (if (roleManager == null) "—" else safe { roleManager.isRoleAvailable(RoleManager.ROLE_DIALER) }) +
            " | isRoleHeld=" +
            (if (roleManager == null) "—" else safe { roleManager.isRoleHeld(RoleManager.ROLE_DIALER) }) +
            "\ndefaultDialerPackage=" + safe { telecomManager?.defaultDialerPackage } +
            "\nمعالجات ACTION_DIAL بلا رقم=$bareDial، بـtel=$telDial، خدمات InCallService=$inCallServices" +
            "\nشرائح متاحة=${sims.size}، المختارة=${selectedSim?.label ?: "النظام"}" +
            "\nإشعار ملء الشاشة: " + (if (CallNotification.canUseFullScreenIntent(this)) "متاح" else "غير متاح") +
            "\nمساعد التسجيل (إمكانية وصول): مفعّل في النظام=" +
            (if (RecorderAccessibilityService.isEnabled(this)) "نعم" else "لا") +
            "، متصل الآن=" + (if (RecorderAccessibilityService.isConnected) "نعم" else "لا") +
            "، وضع Cube Helper=" + (if (prefs.cubeHelperModeEnabled) "مفعّل" else "موقف") +
            "، أولوية التقاط=" +
            (if (RecorderAccessibilityService.isCapturePrivileged(this)) "متاحة" else "غير متاحة") +
            "\nآخر تسجيل: المصدر=" + (CallRecorder.activeSourceLabel ?: "—") +
            "، وضع اتصال قسري (Cube)=" +
            (if (CallRecorder.activeForceCommunicationMode) "مفعّل" else "لا") +
            "، مؤثرات معطّلة=" + CallRecorder.activeEffectsDisabledCount +
            "، ميكروفون فقط=" + (if (CallRecorder.isMicOnlyFallback) "نعم" else "لا") +
            "\nتسجيل مكتوم في آخر تسجيل=" + (if (CallRecorder.lastRecordingMuted) "نعم" else "لا") +
            "\nNidaaRec (أحدث الأسطر):\n" +
            RecordingDiagnostics.tail(15).ifEmpty { listOf("لا سجلات بعد — شغّل تسجيلًا أو افتح مختبر التسجيل") }.joinToString("\n") +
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
    private fun color(resId: Int): Int =
        if (::prefs.isInitialized) UiKit.resolveColor(this, resId, prefs.accentTheme)
        else getColor(resId)
    private fun Cursor.stringOrNull(index: Int): String? =
        if (isNull(index)) null else getString(index)?.takeIf { it.isNotBlank() }

    private companion object {
        const val TAB_DIALPAD = 0
        const val TAB_RECENTS = 1
        const val TAB_CONTACTS = 2
        const val TAB_MORE = 3
        const val TAB_CONTACT_DETAIL = 4
        const val TAB_RECORDINGS = 5
        const val REQUEST_ROLE = 4201
        const val REQUEST_PERMISSIONS = 4202
        const val REQUEST_ROLE_FALLBACK = 4203
        const val REQUEST_CALL_LOG = 4204
        const val REQUEST_CONTACTS = 4205
        const val REQUEST_RECORD_AUDIO = 4206
        const val REQUEST_RECORDINGS_FOLDER = 4207
        const val REQUEST_UNLOCK_RECORDINGS = 4208
        const val REQUEST_EXPORT_SETTINGS = 4209
        const val REQUEST_IMPORT_SETTINGS = 4210
    }
}
