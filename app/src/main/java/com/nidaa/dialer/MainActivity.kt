package com.nidaa.dialer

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
 * Lightweight framework Views only — tuned for Android 10 (API 29).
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
    private lateinit var setupCountLabel: TextView
    private lateinit var setupActionChip: TextView
    private lateinit var setupIconBadge: View
    private lateinit var numberInput: EditText
    private lateinit var dialpadMatchPill: LinearLayout
    private lateinit var dialpadMatchText: TextView
    private lateinit var dialpadSaveContactPill: LinearLayout
    private lateinit var dialpadSaveContactText: TextView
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
    private lateinit var incomingHeadsUpSwitch: Switch
    private lateinit var announceCallerValue: TextView
    private lateinit var swipeDirectionValue: TextView
    private lateinit var themeValue: TextView
    private lateinit var settingsRoleChip: TextView
    private lateinit var autoRecordSwitch: Switch
    private lateinit var cubeHelperSwitch: Switch
    private lateinit var autoSpeakerSwitch: Switch
    private lateinit var lockRecordingsSwitch: Switch
    private lateinit var clipboardSuggestionSwitch: Switch
    private lateinit var analogModeSwitch: Switch
    private lateinit var contactsCubeSwitch: Switch
    private lateinit var dialSoundsSwitch: Switch
    private lateinit var flashIncomingSwitch: Switch
    private lateinit var readNotificationsSwitch: Switch
    private lateinit var readNotifRespectSilentSwitch: Switch
    private lateinit var readNotifHideLockSwitch: Switch
    private lateinit var readNotifAccessValue: TextView

    // Shared synthesized keypad sounds (both dialpad styles). Created on
    // first use, released in onDestroy.
    private var dialSoundPlayerRef: DialSoundPlayer? = null
    private fun dialSoundPlayer(): DialSoundPlayer =
        dialSoundPlayerRef ?: DialSoundPlayer(this) { prefs.dialSoundsEnabled }
            .also { dialSoundPlayerRef = it }
    private lateinit var dialpadColumn: LinearLayout
    private lateinit var dialpadPillsZone: LinearLayout
    private lateinit var dialpadCallRow: LinearLayout
    private lateinit var classicKeypadView: LinearLayout
    private lateinit var rotaryDialContainer: LinearLayout
    private lateinit var rotaryDialView: RotaryDialPadView
    private lateinit var recorderHelperValue: TextView
    private lateinit var recordingFolderValue: TextView
    private lateinit var recordingRetentionValue: TextView
    private lateinit var recordingResetFolderRow: View
    private lateinit var recordingsHeader: TextView

    // Recordings tab (own panel since v1.3.0; the More tab keeps only a
    // summary + the lock toggle). The list itself lives here.
    private lateinit var recordingsTabContainer: LinearLayout
    private lateinit var recordingsTabHeader: TextView
    private lateinit var recordingsStorageCard: LinearLayout
    private lateinit var recordingsStorageText: TextView
    private lateinit var recordingsStorageFreeText: TextView
    private lateinit var recordingsTabRetentionButton: Button
    private lateinit var recordingsMigrateButton: Button
    private lateinit var recordingsSearchInput: EditText
    private var allRecordings: List<CallRecorder.RecordingFile> = emptyList()
    private var recordingsSearchQuery: String = ""
    private var recordingsDisplayLimit: Int = 30

    // Navigation & panels
    private val panels = mutableMapOf<Int, View>()
    private val tabContainers = mutableMapOf<Int, LinearLayout>()
    private val tabIcons = mutableMapOf<Int, ImageView>()
    private val tabLabels = mutableMapOf<Int, TextView>()
    private var messagesTabBadge: TextView? = null
    private var unreadSmsCount = 0
    private lateinit var messagesController: MessagesPanelController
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
    private lateinit var contactsCubeContainer: FrameLayout
    private lateinit var contactsCubeList: ListView
    private lateinit var contactsCubeAdapter: CubeContactsAdapter
    private lateinit var contactsCubeRail: AlphabetIndexRail
    private lateinit var contactsCubeBubble: TextView
    private lateinit var contactsEmptyBox: LinearLayout
    private lateinit var contactsEmptyTitle: TextView
    private lateinit var contactsEmptyBody: TextView
    private lateinit var contactsEmptyAction: Button
    private lateinit var contactsSearch: EditText
    private lateinit var contactsClearButton: ImageButton
    private var contactsAnimatedOnce = false
    private lateinit var contactsSourceChips: LinearLayout
    private val contactsSourceChipViews = mutableMapOf<ContactSource?, TextView>()
    private lateinit var contactsFavoritesChip: TextView
    private var contactsFavoritesOnly = false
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
    private lateinit var contactDetailFavIcon: ImageView
    private lateinit var contactDetailFavLabel: TextView
    private lateinit var contactDetailSpeedLabel: TextView
    private lateinit var contactDetailNoteText: TextView
    private lateinit var contactDetailNoteAction: TextView
    private var contactDetailIsBlocked = false
    private var contactDetailRow: ContactRow? = null
    private lateinit var dailyStore: DailyCallStore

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
        dailyStore = DailyCallStore(this)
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
        if (::incomingHeadsUpSwitch.isInitialized) {
            incomingHeadsUpSwitch.isChecked = prefs.incomingHeadsUpOnly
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
        if (::analogModeSwitch.isInitialized) {
            analogModeSwitch.isChecked = prefs.dialStyleAnalog
        }
        if (::contactsCubeSwitch.isInitialized) {
            contactsCubeSwitch.isChecked = prefs.contactsCubeStyle
        }
        if (::dialSoundsSwitch.isInitialized) {
            dialSoundsSwitch.isChecked = prefs.dialSoundsEnabled
        }
        if (::flashIncomingSwitch.isInitialized) {
            flashIncomingSwitch.isChecked = prefs.flashOnIncomingCall
        }
        if (::readNotificationsSwitch.isInitialized) {
            readNotificationsSwitch.isChecked = prefs.readNotificationsEnabled
        }
        if (::readNotifRespectSilentSwitch.isInitialized) {
            readNotifRespectSilentSwitch.isChecked = prefs.readNotificationsRespectSilent
        }
        if (::readNotifHideLockSwitch.isInitialized) {
            readNotifHideLockSwitch.isChecked = prefs.readNotificationsHideOnLockScreen
        }
        suppressSwitchCallbacks = false
        if (::readNotifAccessValue.isInitialized) {
            refreshReadNotifAccessLabel()
        }
        if (::announceCallerValue.isInitialized) {
            announceCallerValue.text = MainDialogs.announceModeLabel(prefs.announceCallerMode)
        }
        if (::swipeDirectionValue.isInitialized) {
            swipeDirectionValue.text = if (prefs.swipeRightToAnswer) "اسحب يمينًا للرد" else "اسحب يسارًا للرد"
        }
        if (::themeValue.isInitialized) {
            themeValue.text = MainDialogs.themeLabel(prefs.accentTheme)
        }
        if (::settingsRoleChip.isInitialized) {
            val isDefault = TelecomHelper.isDefaultDialer(this)
            settingsRoleChip.text = if (isDefault) "تطبيق افتراضي" else "ليس الافتراضي"
            settingsRoleChip.setTextColor(color(if (isDefault) R.color.call_green_dark else R.color.warning_amber))
            settingsRoleChip.background = UiKit.rounded(
                this,
                color(if (isDefault) R.color.call_green_container else R.color.warning_container),
                99f
            )
        }
        applyDialStyle()
        applyContactsStyle()
        if (::recorderHelperValue.isInitialized) {
            refreshRecorderHelperButton()
        }
        if (::recordingFolderValue.isInitialized) {
            recordingFolderValue.text = CallRecorder.selectedFolderLabel(this)
        }
        if (::recordingResetFolderRow.isInitialized) {
            recordingResetFolderRow.visibility =
                if (CallRecorder.selectedFolderUri(this) != null) View.VISIBLE else View.GONE
        }
        refreshRetentionLabels()
        if (activeTab == TAB_DIALPAD && ::numberInput.isInitialized) {
            scheduleDialpadMatch(numberInput.text?.toString())
            maybeOfferClipboardNumber()
        }
        if (activeTab == TAB_RECENTS) loadRecents()
        if (activeTab == TAB_CONTACTS) loadContacts()
        if (activeTab == TAB_MORE || activeTab == TAB_RECORDINGS) refreshRecordings()
        if (::messagesController.isInitialized) {
            messagesController.startObserving()
            if (activeTab == TAB_MESSAGES) messagesController.onTabOpened()
        }
    }

    override fun onStop() {
        super.onStop()
        if (::messagesController.isInitialized) {
            messagesController.stopObserving()
        }
        if (!awaitingCredentialUnlock && !isChangingConfigurations) {
            recordingsUnlockedThisSession = false
            if (prefs.lockRecordings) stopPlayback()
        }
    }

    override fun onDestroy() {
        if (::messagesController.isInitialized) {
            messagesController.stopObserving()
        }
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
        if (activeTab == TAB_MESSAGES && ::messagesController.isInitialized && messagesController.handleBack()) {
            return
        }
        when (activeTab) {
            TAB_CONTACT_DETAIL -> showTab(TAB_CONTACTS)
            TAB_RECORDINGS -> showTab(TAB_MORE)
            TAB_RECENTS, TAB_CONTACTS, TAB_MESSAGES, TAB_MORE -> showTab(TAB_DIALPAD)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    private fun handleDialIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            AppShortcuts.ACTION_OPEN_MESSAGES -> {
                showTab(TAB_MESSAGES)
                return
            }
            AppShortcuts.ACTION_OPEN_RECORDINGS -> {
                showTab(TAB_RECORDINGS)
                return
            }
        }
        val action = intent.action ?: return
        if (action != Intent.ACTION_DIAL) return
        val data = intent.data ?: return
        if (data.scheme != null && !data.scheme.equals("tel", ignoreCase = true)) return
        val incoming = data.schemeSpecificPart ?: return
        val sanitized = NumberSanitizer.sanitize(incoming).take(64)
        if (sanitized.isNotEmpty() && ::numberInput.isInitialized) {
            numberInput.setText(sanitized)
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
        messagesController = MessagesPanelController(
            activity = this,
            bgExecutor = bgExecutor,
            onFeedback = { showFeedback(it) },
            onRequestReadPermission = {
                requestPermissions(arrayOf(Manifest.permission.READ_SMS), REQUEST_SMS_READ)
            },
            onRequestSendPermission = {
                requestPermissions(arrayOf(Manifest.permission.SEND_SMS), REQUEST_SMS_SEND)
            },
            onCallNumber = { number ->
                val clean = NumberSanitizer.sanitize(number)
                if (NumberSanitizer.isDialable(clean)) {
                    showFeedback(TelecomHelper.placeCall(this, clean, selectedSim))
                } else {
                    showFeedback("رقم غير صالح للاتصال.")
                }
            },
            onUnreadCountChanged = { count -> updateMessagesBadge(count) }
        )
        panels[TAB_DIALPAD] = buildDialpadPanel()
        panels[TAB_RECENTS] = buildRecentsPanel()
        panels[TAB_CONTACTS] = buildContactsPanel()
        panels[TAB_MESSAGES] = messagesController.buildView()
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
            Triple(TAB_MESSAGES, "الرسائل", R.drawable.ic_message),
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
            if (tab == TAB_MESSAGES) {
                val badge = TextView(this).apply {
                    textSize = 9.5f
                    typeface = UiKit.numeric(this@MainActivity, bold = true)
                    setTextColor(color(R.color.on_call_action))
                    gravity = Gravity.CENTER
                    minWidth = dp(16)
                    setPadding(dp(4), 0, dp(4), 0)
                    background = UiKit.rounded(this@MainActivity, color(R.color.accent), 99f)
                    visibility = View.GONE
                }
                pill.addView(
                    badge,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        dp(16),
                        Gravity.TOP or Gravity.END
                    )
                )
                messagesTabBadge = badge
            }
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
            val active = key == tab ||
                (tab == TAB_CONTACT_DETAIL && key == TAB_CONTACTS) ||
                (tab == TAB_RECORDINGS && key == TAB_MORE)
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
            TAB_MESSAGES -> "الرسائل"
            TAB_RECORDINGS -> "التسجيلات"
            TAB_MORE -> "المزيد"
            TAB_CONTACT_DETAIL -> "جهة الاتصال"
            else -> "الهاتف"
        }
        updateHeaderSubtitle()
        when (tab) {
            TAB_RECENTS -> loadRecents()
            TAB_CONTACTS -> loadContacts()
            TAB_MESSAGES -> if (::messagesController.isInitialized) messagesController.onTabOpened()
            TAB_RECORDINGS -> refreshRecordings()
            TAB_MORE -> refreshRecordings()
            TAB_DIALPAD -> maybeOfferClipboardNumber()
            else -> hideClipboardPill()
        }
    }

    private fun updateMessagesBadge(count: Int) {
        unreadSmsCount = count.coerceAtLeast(0)
        messagesTabBadge?.apply {
            if (unreadSmsCount > 0) {
                text = if (unreadSmsCount > 99) "99+" else unreadSmsCount.toString()
                visibility = View.VISIBLE
            } else {
                visibility = View.GONE
            }
        }
        if (activeTab == TAB_MESSAGES) updateHeaderSubtitle()
    }

    private fun updateHeaderSubtitle() {
        if (!::subtitleText.isInitialized) return
        val text = when (activeTab) {
            TAB_RECENTS -> if (allRecentRows.isNotEmpty()) "${allRecentRows.size} مكالمة" else ""
            TAB_CONTACTS -> if (allContacts.isNotEmpty()) "${allContacts.size} جهة اتصال" else ""
            TAB_MESSAGES -> if (unreadSmsCount > 0) "$unreadSmsCount غير مقروءة" else "رسائل SMS على جهازك"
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

    private fun collapsing(listView: AbsListView) {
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
        // GPU-only scale avoids mutating headerContainer height mid-scroll
        // (changing textSize caused a relayout feedback loop / shaking).
        val scale = 1f - 0.14f * fraction
        if (titleText.width > 0) {
            titleText.pivotX = if (titleText.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
                titleText.width.toFloat()
            } else {
                0f
            }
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
        // No scrolling on the dialpad (v1.6.0): the keypad area takes the
        // weighted leftover space and the call row is pinned above the
        // bottom navigation, so short screens never need a scroll.
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(6), dp(18), dp(10))
        }
        dialpadColumn = column

        // Compact single-line setup pill (hidden once configured).
        // Opens a modal checklist dialog so it NEVER crushes or shifts the dialpad!
        setupCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(46)
            setPadding(dp(12), dp(6), dp(10), dp(6))
            background = UiKit.rippleRect(
                this@MainActivity,
                color(R.color.surface_elevated),
                20f,
                color(R.color.accent_ripple),
                color(R.color.accent),
                1.2f
            )
            isClickable = true
            isFocusable = true
            contentDescription = "إكمال الإعداد، اضغط لعرض الخطوات المطلوبة"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                showSetupDialog()
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(4)
            }
        }
        setupIconBadge = iconBadge(R.drawable.ic_shield, R.color.accent, R.color.accent_container, 30)
        setupCard.addView(setupIconBadge, LinearLayout.LayoutParams(dp(30), dp(30)))
        setupCountLabel = TextView(this).apply {
            text = "إكمال الإعداد"
            textSize = 13f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.on_surface))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        setupCard.addView(
            setupCountLabel,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(10)
            }
        )
        setupActionChip = SettingsUi.chip(
            this,
            "إكمال",
            color(R.color.on_call_action),
            color(R.color.accent)
        )
        setupCard.addView(setupActionChip)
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
        dialpadPillsZone = pillsZone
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
        dialpadSaveContactText = TextView(this).apply {
            text = "إضافة لجهات الاتصال"
            textSize = 13f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.accent))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        dialpadSaveContactPill.addView(dialpadSaveContactText)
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
                        when {
                            digit == "0" -> {
                                UiKit.tapHaptic(it)
                                dialSoundPlayer().playKeyTone('+')
                                appendDigit("+")
                                true
                            }
                            digit in DailyCallStore.SPEED_DIAL_DIGITS -> {
                                UiKit.tapHaptic(it)
                                val entry = dailyStore.getSpeedDial(digit)
                                if (entry != null) {
                                    showFeedback(TelecomHelper.placeCall(this@MainActivity, entry.number, selectedSim))
                                } else {
                                    MainDialogs.showAssignSpeedDialDialog(
                                        activity = this@MainActivity,
                                        digit = digit,
                                        store = dailyStore,
                                        contacts = allContacts,
                                        onUpdated = { filterContacts() },
                                        onMessage = { msg -> showFeedback(msg) }
                                    )
                                }
                                true
                            }
                            else -> false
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
        // spring return, synchronized sounds, and center Call dome.
        rotaryDialContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        rotaryDialView = RotaryDialPadView(
            this,
            onDigit = { digit -> appendDigit(digit) },
            soundPlayer = dialSoundPlayer(),
            onCall = { placeCallFromPad() }
        )
        rotaryDialContainer.addView(
            rotaryDialView,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply { topMargin = dp(2) }
        )
        val rotaryExtraRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
        }
        listOf("*" to "نجمة", "#" to "علامة شباك", "+" to "علامة زائد").forEach { (symbol, label) ->
            val symbolKey = TextView(this).apply {
                text = symbol
                textSize = 23f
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
                LinearLayout.LayoutParams(0, dp(52), 1f).apply {
                    marginStart = dp(4)
                    marginEnd = dp(4)
                    topMargin = dp(4)
                    bottomMargin = dp(4)
                }
            )
        }
        // Backspace lives right beside * / # / + in Analog mode since the bottom call row is hidden.
        val rotaryBackspace = ImageButton(this).apply {
            minimumWidth = dp(52)
            minimumHeight = dp(52)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(
                UiKit.tintedIcon(this@MainActivity, R.drawable.ic_backspace, color(R.color.on_surface), 22)
            )
            background = UiKit.rippleRect(
                this@MainActivity,
                color(R.color.surface_variant),
                24f,
                color(R.color.neutral_ripple),
                color(R.color.stroke_subtle),
                1f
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
        rotaryExtraRow.addView(
            rotaryBackspace,
            LinearLayout.LayoutParams(0, dp(52), 1f).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
                topMargin = dp(4)
                bottomMargin = dp(4)
            }
        )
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

        // Bottom call + backspace row (Classic mode only; Analog uses center Call button)
        val callRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
        }
        dialpadCallRow = callRow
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

        applyDialStyle()
        return column
    }

    private fun appendDigit(digit: String) {
        if (digit == "+" && numberInput.text.isNotEmpty()) return
        numberInput.append(digit)
        numberInput.setSelection(numberInput.text.length)
        UiMotion.pop(numberInput)
    }

    private fun applyDialStyle() {
        if (!::classicKeypadView.isInitialized || !::rotaryDialContainer.isInitialized) return
        val analog = prefs.dialStyleAnalog
        classicKeypadView.visibility = if (analog) View.GONE else View.VISIBLE
        rotaryDialContainer.visibility = if (analog) View.VISIBLE else View.GONE
        if (::dialpadCallRow.isInitialized) {
            dialpadCallRow.visibility = if (analog) View.GONE else View.VISIBLE
        }
        if (::dialpadColumn.isInitialized) {
            val side = if (analog) dp(2) else dp(18)
            val top = if (analog) dp(2) else dp(6)
            val bottom = if (analog) dp(2) else dp(10)
            dialpadColumn.setPadding(side, top, side, bottom)
        }
        if (::numberInput.isInitialized) {
            (numberInput.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                lp.height = dp(if (analog) 52 else 64)
                numberInput.layoutParams = lp
            }
            numberInput.textSize = if (analog) 30f else 34f
        }
        if (::simButton.isInitialized) {
            (simButton.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                lp.topMargin = if (analog) dp(2) else dp(4)
                lp.bottomMargin = if (analog) dp(2) else dp(12)
                simButton.layoutParams = lp
            }
        }
        updateDialpadPillsZoneLayout()
        if (analog) {
            dialSoundPlayer().warmup()
        } else if (::rotaryDialView.isInitialized) {
            rotaryDialView.cancelAnimation()
        }
        if (::rotaryDialView.isInitialized && ::numberInput.isInitialized) {
            val sanitized = NumberSanitizer.sanitize(numberInput.text.toString())
            rotaryDialView.setCallReady(NumberSanitizer.isDialable(sanitized))
        }
    }

    /**
     * Keeps the suggestions strip at a strictly fixed height in BOTH modes so
     * typing or deleting digits never resizes the keypad or rotary wheel.
     * Analog mode uses a compact fixed 56dp single horizontal row so the
     * rotary wheel stays large and completely steady across 0, 1, or 2 pills.
     */
    private fun updateDialpadPillsZoneLayout() {
        if (!::dialpadPillsZone.isInitialized) return
        val analog = prefs.dialStyleAnalog
        val clipVisible = ::clipboardPill.isInitialized && clipboardPill.visibility == View.VISIBLE
        val matchVisible = ::dialpadMatchPill.isInitialized && dialpadMatchPill.visibility == View.VISIBLE
        val saveVisible = ::dialpadSaveContactPill.isInitialized && dialpadSaveContactPill.visibility == View.VISIBLE

        val targetOrientation = if (analog) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        val targetGravity = if (analog) Gravity.CENTER else Gravity.TOP
        val targetH = dp(DialpadFit.suggestionsZoneHeightDp(analog).toInt())
        val padH = if (analog) dp(10) else 0

        if (dialpadPillsZone.orientation != targetOrientation) {
            dialpadPillsZone.orientation = targetOrientation
        }
        if (dialpadPillsZone.layoutDirection != View.LAYOUT_DIRECTION_RTL) {
            dialpadPillsZone.layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        dialpadPillsZone.gravity = targetGravity
        if (dialpadPillsZone.paddingLeft != padH || dialpadPillsZone.paddingRight != padH) {
            dialpadPillsZone.setPadding(padH, 0, padH, 0)
        }
        val zoneLp = dialpadPillsZone.layoutParams as? LinearLayout.LayoutParams
        if (zoneLp != null && zoneLp.height != targetH) {
            zoneLp.height = targetH
            dialpadPillsZone.layoutParams = zoneLp
        }
        if (dialpadPillsZone.visibility != View.VISIBLE) {
            dialpadPillsZone.visibility = View.VISIBLE
        }

        if (::clipboardPill.isInitialized) {
            val lp = clipboardPill.layoutParams as? LinearLayout.LayoutParams
            val wantTop = if (analog) 0 else dp(2)
            val wantBottom = if (analog) 0 else dp(6)
            if (lp != null && (lp.width != ViewGroup.LayoutParams.MATCH_PARENT || lp.height != dp(48) ||
                    lp.topMargin != wantTop || lp.bottomMargin != wantBottom || lp.weight != 0f)
            ) {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT
                lp.height = dp(48)
                lp.weight = 0f
                lp.topMargin = wantTop
                lp.bottomMargin = wantBottom
                clipboardPill.layoutParams = lp
            }
        }

        if (::dialpadMatchPill.isInitialized) {
            val lp = dialpadMatchPill.layoutParams as? LinearLayout.LayoutParams
            val bothVisible = analog && matchVisible && saveVisible && !clipVisible
            val wantW = if (bothVisible) 0 else ViewGroup.LayoutParams.WRAP_CONTENT
            val wantWeight = if (bothVisible) 1f else 0f
            val wantEnd = if (bothVisible) dp(8) else 0
            val wantTop = if (analog) 0 else dp(2)
            val wantBottom = if (analog) 0 else dp(4)
            val wantGrav = if (analog) Gravity.CENTER_VERTICAL else Gravity.CENTER_HORIZONTAL
            if (lp != null && (lp.width != wantW || lp.height != dp(48) || lp.weight != wantWeight ||
                    lp.marginEnd != wantEnd || lp.topMargin != wantTop ||
                    lp.bottomMargin != wantBottom || lp.gravity != wantGrav)
            ) {
                lp.width = wantW
                lp.height = dp(48)
                lp.weight = wantWeight
                lp.marginEnd = wantEnd
                lp.topMargin = wantTop
                lp.bottomMargin = wantBottom
                lp.gravity = wantGrav
                dialpadMatchPill.layoutParams = lp
            }
        }

        if (::dialpadSaveContactPill.isInitialized) {
            val lp = dialpadSaveContactPill.layoutParams as? LinearLayout.LayoutParams
            val compactLabel = analog && matchVisible && saveVisible && !clipVisible
            val wantLabel = if (compactLabel) "إضافة" else "إضافة لجهات الاتصال"
            if (::dialpadSaveContactText.isInitialized && dialpadSaveContactText.text.toString() != wantLabel) {
                dialpadSaveContactText.text = wantLabel
            }
            val wantPadH = if (compactLabel) dp(12) else dp(16)
            if (dialpadSaveContactPill.paddingLeft != wantPadH || dialpadSaveContactPill.paddingRight != wantPadH) {
                dialpadSaveContactPill.setPadding(wantPadH, dp(6), wantPadH, dp(6))
            }
            val wantTop = if (analog) 0 else dp(2)
            val wantBottom = if (analog) 0 else dp(6)
            val wantGrav = if (analog) Gravity.CENTER_VERTICAL else Gravity.CENTER_HORIZONTAL
            if (lp != null && (lp.width != ViewGroup.LayoutParams.WRAP_CONTENT || lp.height != dp(48) ||
                    lp.topMargin != wantTop || lp.bottomMargin != wantBottom ||
                    lp.gravity != wantGrav || lp.weight != 0f)
            ) {
                lp.width = ViewGroup.LayoutParams.WRAP_CONTENT
                lp.height = dp(48)
                lp.weight = 0f
                lp.topMargin = wantTop
                lp.bottomMargin = wantBottom
                lp.gravity = wantGrav
                dialpadSaveContactPill.layoutParams = lp
            }
        }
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
        updateDialpadPillsZoneLayout()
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
        updateDialpadPillsZoneLayout()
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
        if (::rotaryDialView.isInitialized) {
            rotaryDialView.setCallReady(NumberSanitizer.isDialable(sanitized))
        }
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
            updateDialpadPillsZoneLayout()
            return
        }
        updateDialpadPillsZoneLayout()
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
                    updateDialpadPillsZoneLayout()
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
        val pinRecBtn = ImageButton(this).apply {
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setImageDrawable(
                UiKit.tintedIcon(this@MainActivity, R.drawable.ic_share, color(R.color.accent), 20)
            )
            background = UiKit.rippleOval(this@MainActivity, color(R.color.accent_container), color(R.color.accent_ripple))
            contentDescription = "إضافة اختصار التسجيلات للشاشة الرئيسية"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                showFeedback(AppShortcuts.pinRecordingsShortcut(this@MainActivity))
            }
        }
        headRow.addView(pinRecBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        column.addView(headRow)

        // Compact local storage management card
        recordingsStorageCard = elevatedCard().apply {
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        recordingsStorageText = TextView(this).apply {
            text = "التخزين المستخدم: —"
            textSize = 14f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.on_surface))
        }
        recordingsStorageFreeText = TextView(this).apply {
            text = CallRecorder.selectedFolderLabel(this@MainActivity)
            textSize = 12f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface_variant))
        }
        recordingsStorageCard.addView(recordingsStorageText)
        recordingsStorageCard.addView(
            recordingsStorageFreeText,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) }
        )
        val storageActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        recordingsTabRetentionButton = actionButton(
            CallRecorder.retentionLabel(prefs.recordingRetentionDays),
            subtle = true
        ) {
            showRetentionPolicyDialog()
        }.apply {
            textSize = 12.5f
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                topMargin = dp(8)
                marginEnd = dp(4)
            }
        }
        val cleanupBtn = actionButton("تنظيف / حذف", subtle = true) {
            showStorageCleanupDialog()
        }.apply {
            textSize = 12.5f
            setTextColor(color(R.color.call_red))
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                topMargin = dp(8)
                marginStart = dp(4)
            }
        }
        storageActionsRow.addView(recordingsTabRetentionButton)
        storageActionsRow.addView(cleanupBtn)
        recordingsStorageCard.addView(storageActionsRow)

        recordingsMigrateButton = actionButton("نقل التسجيلات القديمة للتخزين الداخلي المحمي", subtle = true) {
            migrateLegacyRecordings()
        }.apply {
            visibility = View.GONE
        }
        recordingsStorageCard.addView(recordingsMigrateButton)
        column.addView(
            recordingsStorageCard,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        )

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
            setPadding(dp(16), dp(8), dp(16), dp(28))
        }
        scroll.addView(column)

        val versionName = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: "—"

        // ── Identity & Privacy Hero Card ────────────────────────────────
        val heroCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = UiKit.gradientRect(
                this@MainActivity,
                color(R.color.surface_elevated),
                color(R.color.accent_container),
                24f
            ).apply {
                setStroke(dp(1), color(R.color.stroke_subtle))
            }
            elevation = dp(2).toFloat()
            setPadding(dp(16), dp(16), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }
        val heroTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
        }
        heroTop.addView(
            SettingsUi.iconBadge(this, R.drawable.ic_phone, color(R.color.on_call_action), color(R.color.accent), 46),
            LinearLayout.LayoutParams(dp(46), dp(46))
        )
        val heroTitleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(12), 0, dp(8), 0)
        }
        heroTitleCol.addView(TextView(this).apply {
            text = "نداء • الإصدار $versionName"
            textSize = 17f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.on_surface))
        })
        heroTitleCol.addView(TextView(this).apply {
            text = "اتصال محلي خفيف ومفتوح المصدر لنظام Android 10"
            textSize = 12.5f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface_variant))
        })
        heroTop.addView(heroTitleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        heroCard.addView(heroTop)

        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        val isDefault = TelecomHelper.isDefaultDialer(this)
        settingsRoleChip = SettingsUi.chip(
            this,
            if (isDefault) "تطبيق افتراضي" else "ليس الافتراضي",
            color(if (isDefault) R.color.call_green_dark else R.color.warning_amber),
            color(if (isDefault) R.color.call_green_container else R.color.warning_container)
        ).apply {
            if (!isDefault) {
                isClickable = true
                setOnClickListener { openDefaultAppsSettings() }
            }
        }
        chipRow.addView(settingsRoleChip, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(6) })
        chipRow.addView(
            SettingsUi.chip(this, "بدون إنترنت", color(R.color.accent_dark), color(R.color.surface_elevated)),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = dp(6) }
        )
        chipRow.addView(
            SettingsUi.chip(this, "تخزين محمي", color(R.color.on_surface_variant), color(R.color.surface_elevated)),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        heroCard.addView(chipRow)
        column.addView(heroCard)

        // ── Category: Theme & Appearance ────────────────────────────────
        column.addView(SettingsUi.categoryLabel(this, "الثيم والمظهر"))
        val themeCard = SettingsUi.card(this)
        val themeRow = SettingsUi.actionRow(
            this,
            R.drawable.ic_tune, R.color.accent, R.color.accent_container,
            "لون التطبيق",
            MainDialogs.themeLabel(prefs.accentTheme)
        ) {
            MainDialogs.showThemePickerDialog(this, prefs) { recreate() }
        }
        themeValue = themeRow.subtitle
        themeCard.addView(themeRow.root)
        themeCard.addView(SettingsUi.divider(this))

        val (analogRow, analogSw) = SettingsUi.toggleRow(
            this,
            R.drawable.ic_tab_keypad, R.color.accent, R.color.accent_container,
            "وضع القرص التناظري (Analog)",
            "الاتصال من وسط القرص مع عرض الأسماء كمكعبات",
            prefs.dialStyleAnalog
        ) { _, checked ->
            if (suppressSwitchCallbacks) return@toggleRow
            prefs.dialStyleAnalog = checked
            prefs.contactsCubeStyle = checked
            if (::contactsCubeSwitch.isInitialized) {
                suppressSwitchCallbacks = true
                contactsCubeSwitch.isChecked = checked
                suppressSwitchCallbacks = false
            }
            applyDialStyle()
            applyContactsStyle()
            showFeedback(
                if (checked) "تم تفعيل وضع القرص التناظري مع عرض الأسماء بشكل Cube."
                else "تم الرجوع للوضع الكلاسيكي."
            )
        }
        analogModeSwitch = analogSw
        themeCard.addView(analogRow)
        themeCard.addView(SettingsUi.divider(this))

        val (cubeRow, cubeSw) = SettingsUi.toggleRow(
            this,
            R.drawable.ic_tab_contacts, R.color.accent, R.color.accent_container,
            "عرض الأسماء بشكل مكعبات (Cube)",
            "بطاقات ثلاثية الأبعاد تلتف مع التمرير",
            prefs.contactsCubeStyle
        ) { _, checked ->
            if (suppressSwitchCallbacks) return@toggleRow
            prefs.contactsCubeStyle = checked
            applyContactsStyle()
            showFeedback(
                if (checked) "تم تفعيل عرض الأسماء بشكل Cube."
                else "تم الرجوع لقائمة الأسماء الكلاسيكية."
            )
        }
        contactsCubeSwitch = cubeSw
        themeCard.addView(cubeRow)
        themeCard.addView(SettingsUi.divider(this))

        val (soundsRow, soundsSw) = SettingsUi.toggleRow(
            this,
            R.drawable.ic_volume_up, R.color.accent, R.color.accent_container,
            "أصوات القرص ولوحة الاتصال",
            "متزامنة مع الحركة وتحترم الوضع الصامت",
            prefs.dialSoundsEnabled
        ) { _, checked ->
            if (suppressSwitchCallbacks) return@toggleRow
            prefs.dialSoundsEnabled = checked
            showFeedback(
                if (checked) "أصوات القرص تعمل ومتزامنة مع الحركة (وتحترم الوضع الصامت)."
                else "تم إيقاف أصوات لوحة الاتصال."
            )
        }
        dialSoundsSwitch = soundsSw
        themeCard.addView(soundsRow)
        column.addView(themeCard)

        // ── Category: Calls & Dialpad ───────────────────────────────────
        column.addView(SettingsUi.categoryLabel(this, "المكالمات ولوحة الاتصال"))
        val callsCard = SettingsUi.card(this)
        val (proxRow, proxSw) = SettingsUi.toggleRow(
            this,
            R.drawable.ic_screen_on, R.color.accent, R.color.accent_container,
            "إبقاء الشاشة مضاءة أثناء المكالمة",
            "يعطّل حساس القرب أثناء التحدث",
            prefs.disableProximityScreenOff
        ) { _, checked ->
            if (suppressSwitchCallbacks) return@toggleRow
            prefs.disableProximityScreenOff = checked
            CallSession.applyProximityForCurrentCall(this@MainActivity)
            showFeedback(if (checked) "الشاشة ستبقى مضاءة أثناء المكالمة." else "تم تفعيل حساس القرب.")
        }
        proximitySwitch = proxSw
        callsCard.addView(proxRow)
        callsCard.addView(SettingsUi.divider(this))

        val (quietRow, quietSw) = SettingsUi.toggleRow(
            this,
            R.drawable.ic_volume_off, R.color.accent, R.color.accent_container,
            "الوضع الهادئ للمكالمات الواردة",
            "يوقف نطق اسم المتصل مؤقتًا",
            prefs.quietIncomingMode
        ) { _, checked ->
            if (suppressSwitchCallbacks) return@toggleRow
            prefs.quietIncomingMode = checked
            if (checked) CallerAnnouncer.stop()
            showFeedback(if (checked) "تم تفعيل الوضع الهادئ (يوقف نطق المتصل)." else "تم إيقاف الوضع الهادئ.")
        }
        quietIncomingSwitch = quietSw
        callsCard.addView(quietRow)
        callsCard.addView(SettingsUi.divider(this))

        val announceRow = SettingsUi.actionRow(
            this,
            R.drawable.ic_volume_up, R.color.accent, R.color.accent_container,
            "نطق اسم المتصل",
            MainDialogs.announceModeLabel(prefs.announceCallerMode)
        ) {
            MainDialogs.showAnnounceCallerDialog(this, prefs) { msg ->
                announceCallerValue.text = MainDialogs.announceModeLabel(prefs.announceCallerMode)
                showFeedback(msg)
            }
        }
        announceCallerValue = announceRow.subtitle
        callsCard.addView(announceRow.root)
        callsCard.addView(SettingsUi.divider(this))

        val swipeRow = SettingsUi.actionRow(
            this,
            R.drawable.ic_phone, R.color.call_green_dark, R.color.call_green_container,
            "اتجاه السحب للرد",
            if (prefs.swipeRightToAnswer) "اسحب يمينًا للرد" else "اسحب يسارًا للرد"
        ) {
            prefs.swipeRightToAnswer = !prefs.swipeRightToAnswer
            swipeDirectionValue.text = if (prefs.swipeRightToAnswer) "اسحب يمينًا للرد" else "اسحب يسارًا للرد"
            showFeedback(if (prefs.swipeRightToAnswer) "اسحب يمينًا للرد على المكالمة." else "اسحب يسارًا للرد على المكالمة.")
        }
        swipeDirectionValue = swipeRow.subtitle
        callsCard.addView(swipeRow.root)
        callsCard.addView(SettingsUi.divider(this))

        val (headsUpRow, headsUpSw) = SettingsUi.toggleRow(
            this,
            R.drawable.ic_stat_call, R.color.accent, R.color.accent_container,
            "المكالمة الواردة كإشعار علوي (وضع الألعاب)",
            "عدم فتح شاشة كاملة فوق الألعاب أو الفيديو عند فك القفل",
            prefs.incomingHeadsUpOnly
        ) { _, checked ->
            if (suppressSwitchCallbacks) return@toggleRow
            prefs.incomingHeadsUpOnly = checked
            showFeedback(
                if (checked) "عند فك القفل ستظهر المكالمة الواردة كإشعار علوي مع أزرار رد/رفض."
                else "ستُفتح شاشة المكالمة الواردة بملء الشاشة."
            )
        }
        incomingHeadsUpSwitch = headsUpSw
        callsCard.addView(headsUpRow)
        callsCard.addView(SettingsUi.divider(this))

        val (clipRow, clipSw) = SettingsUi.toggleRow(
            this,
            R.drawable.ic_copy, R.color.accent, R.color.accent_container,
            "اقتراح لصق رقم من الحافظة",
            "يُقرأ فقط أثناء فتح اللوحة والتطبيق في المقدمة",
            prefs.clipboardSuggestionEnabled
        ) { _, checked ->
            if (suppressSwitchCallbacks) return@toggleRow
            prefs.clipboardSuggestionEnabled = checked
            if (!checked) hideClipboardPill() else maybeOfferClipboardNumber()
            showFeedback(
                if (checked) "سيُقترح لصق رقم الحافظة عند فتح اللوحة."
                else "تم إيقاف اقتراح الحافظة."
            )
        }
        clipboardSuggestionSwitch = clipSw
        callsCard.addView(clipRow)
        callsCard.addView(SettingsUi.divider(this))

        val (flashRow, flashSw) = SettingsUi.toggleRow(
            this,
            R.drawable.ic_flash, R.color.warning_amber, R.color.warning_container,
            "فلاش الكاميرا عند المكالمات الواردة",
            "وميض الفلاش أثناء الرنين (يحترم الوضع الهادئ)",
            prefs.flashOnIncomingCall
        ) { sw, checked ->
            if (suppressSwitchCallbacks) return@toggleRow
            if (checked && !CallFlashController.hasFlash(this@MainActivity)) {
                suppressSwitchCallbacks = true
                sw.isChecked = false
                suppressSwitchCallbacks = false
                showFeedback("لا يوجد فلاش كاميرا متاح على هذا الجهاز.")
                return@toggleRow
            }
            prefs.flashOnIncomingCall = checked
            if (checked) {
                CallFlashController.testFlash(this@MainActivity)
                showFeedback("تم تفعيل فلاش المكالمات الواردة (تمت تجربة الوميض).")
            } else {
                CallFlashController.stop()
                showFeedback("تم إيقاف فلاش المكالمات الواردة.")
            }
        }
        flashIncomingSwitch = flashSw
        callsCard.addView(flashRow)
        callsCard.addView(SettingsUi.divider(this))
        callsCard.addView(
            SettingsUi.actionRow(
                this,
                R.drawable.ic_star, R.color.warning_amber, R.color.warning_container,
                "المفضلة والاتصال السريع (2 - 9)",
                "اضغط مطوّلًا على أرقام 2 إلى 9 في اللوحة للاتصال الفوري"
            ) {
                MainDialogs.showSpeedDialManagerDialog(
                    activity = this,
                    store = dailyStore,
                    contacts = allContacts,
                    onCall = { num ->
                        showFeedback(TelecomHelper.placeCall(this, num, selectedSim))
                    },
                    onChanged = { filterContacts() },
                    onMessage = { showFeedback(it) }
                )
            }.root
        )
        column.addView(callsCard)

        // ── Category: Notification Reader ───────────────────────────────
        column.addView(SettingsUi.categoryLabel(this, "نطق الإشعارات"))
        val notifReaderCard = SettingsUi.card(this)
        val (readNotifRow, readNotifSw) = SettingsUi.toggleRow(
            this,
            R.drawable.ic_volume_up, R.color.accent, R.color.accent_container,
            "نطق الإشعارات الواردة تلقائيًا",
            "يقرأ إشعارات التطبيقات بصوت مصري واضح عند وصولها",
            prefs.readNotificationsEnabled
        ) { _, checked ->
            if (suppressSwitchCallbacks) return@toggleRow
            prefs.readNotificationsEnabled = checked
            refreshReadNotifAccessLabel()
            if (checked && !NotificationReaderService.isListenerEnabled(this@MainActivity)) {
                NotificationReaderService.openListenerSettings(this@MainActivity)
                showFeedback("فعّل «قارئ إشعارات نداء» من القائمة ليبدأ النطق.")
            } else {
                showFeedback(
                    if (checked) "تم تفعيل نطق الإشعارات الواردة."
                    else "تم إيقاف نطق الإشعارات الواردة."
                )
            }
        }
        readNotificationsSwitch = readNotifSw
        notifReaderCard.addView(readNotifRow)
        notifReaderCard.addView(SettingsUi.divider(this))

        val readNotifAccessRow = SettingsUi.actionRow(
            this,
            R.drawable.ic_shield, R.color.accent, R.color.accent_container,
            "صلاحية قراءة الإشعارات",
            "",
            trailingActionIconRes = R.drawable.ic_volume_up,
            trailingActionDesc = "تجربة نطق الإشعارات",
            onTrailingClick = {
                NotificationReaderService.speakTestPhrase(this@MainActivity)
                showFeedback("جارٍ تجربة نطق إشعار تجريبي…")
            }
        ) {
            if (!NotificationReaderService.openListenerSettings(this@MainActivity)) {
                showFeedback("افتح إعدادات الجهاز → الوصول إلى الإشعارات وفعّل «قارئ إشعارات نداء».")
            }
        }
        readNotifAccessValue = readNotifAccessRow.subtitle
        notifReaderCard.addView(readNotifAccessRow.root)
        refreshReadNotifAccessLabel()
        notifReaderCard.addView(SettingsUi.divider(this))

        val (readSilentRow, readSilentSw) = SettingsUi.toggleRow(
            this,
            R.drawable.ic_volume_off, R.color.accent, R.color.accent_container,
            "احترام الوضع الصامت والاهتزاز",
            "يقرأ بالسماعات فقط عندما يكون الهاتف صامتًا",
            prefs.readNotificationsRespectSilent
        ) { _, checked ->
            if (suppressSwitchCallbacks) return@toggleRow
            prefs.readNotificationsRespectSilent = checked
            showFeedback(
                if (checked) "سيحترم قارئ الإشعارات الوضع الصامت والاهتزاز."
                else "سيقرأ الإشعارات حتى في الوضع الصامت."
            )
        }
        readNotifRespectSilentSwitch = readSilentSw
        notifReaderCard.addView(readSilentRow)
        notifReaderCard.addView(SettingsUi.divider(this))

        val (readLockRow, readLockSw) = SettingsUi.toggleRow(
            this,
            R.drawable.ic_lock, R.color.warning_amber, R.color.warning_container,
            "إخفاء المحتوى على شاشة القفل",
            "يذكر اسم التطبيق فقط دون قراءة نص الرسالة عند القفل",
            prefs.readNotificationsHideOnLockScreen
        ) { _, checked ->
            if (suppressSwitchCallbacks) return@toggleRow
            prefs.readNotificationsHideOnLockScreen = checked
            showFeedback(
                if (checked) "سيُخفى نص الإشعارات أثناء قفل الشاشة لحماية الخصوصية."
                else "سيُقرأ محتوى الإشعارات حتى مع قفل الشاشة."
            )
        }
        readNotifHideLockSwitch = readLockSw
        notifReaderCard.addView(readLockRow)
        column.addView(notifReaderCard)

        // ── Category: Home Screen Shortcuts ─────────────────────────────
        column.addView(SettingsUi.categoryLabel(this, "اختصارات الشاشة الرئيسية"))
        val shortcutsCard = SettingsUi.card(this)
        val pinMessagesRow = SettingsUi.actionRow(
            this,
            R.drawable.ic_message, R.color.accent, R.color.accent_container,
            "إضافة اختصار «الرسائل» للشاشة الرئيسية",
            "يفتح تاب الرسائل مباشرة من الشاشة الرئيسية"
        ) {
            showFeedback(AppShortcuts.pinMessagesShortcut(this@MainActivity))
        }
        shortcutsCard.addView(pinMessagesRow.root)
        shortcutsCard.addView(SettingsUi.divider(this))

        val pinRecordingsRow = SettingsUi.actionRow(
            this,
            R.drawable.ic_tab_recordings, R.color.call_red, R.color.call_red_container,
            "إضافة اختصار «تسجيلات المكالمات» للشاشة الرئيسية",
            "يفتح قائمة التسجيلات مباشرة بضغطة واحدة"
        ) {
            showFeedback(AppShortcuts.pinRecordingsShortcut(this@MainActivity))
        }
        shortcutsCard.addView(pinRecordingsRow.root)
        column.addView(shortcutsCard)

        // ── Category: Call Recording ────────────────────────────────────
        column.addView(SettingsUi.categoryLabel(this, "تسجيل المكالمات"))
        val recorderCard = SettingsUi.card(this)
        val (autoRecRow, autoRecSw) = SettingsUi.toggleRow(
            this,
            R.drawable.ic_mic, R.color.call_red, R.color.call_red_container,
            "تسجيل تلقائي للمكالمات",
            "يعمل بمؤشر ظاهر دائمًا أثناء المكالمة",
            prefs.autoRecordCalls && CallRecorder.hasPermission(this@MainActivity)
        ) { sw, checked ->
            if (suppressSwitchCallbacks) return@toggleRow
            if (checked && !CallRecorder.hasPermission(this@MainActivity)) {
                suppressSwitchCallbacks = true
                sw.isChecked = false
                suppressSwitchCallbacks = false
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_RECORD_AUDIO)
                return@toggleRow
            }
            prefs.autoRecordCalls = checked
            showFeedback(if (checked) "التسجيل التلقائي مفعّل بمؤشر ظاهر." else "تم إيقاف التسجيل التلقائي.")
        }
        autoRecordSwitch = autoRecSw
        recorderCard.addView(autoRecRow)
        recorderCard.addView(SettingsUi.divider(this))

        val (cubeHelperRow, cubeHelperSw) = SettingsUi.toggleRow(
            this,
            R.drawable.ic_tune, R.color.warning_amber, R.color.warning_container,
            "وضع Cube Helper",
            "تحسين التقاط الميكروفون عبر مساعد الوصول الاختياري",
            prefs.cubeHelperModeEnabled
        ) { _, checked ->
            if (suppressSwitchCallbacks) return@toggleRow
            prefs.cubeHelperModeEnabled = checked
            refreshRecorderHelperButton()
            showFeedback(
                if (checked) "تم تفعيل وضع Cube Helper — فعّل «مساعد التسجيل» من إعدادات إمكانية الوصول."
                else "تم إيقاف وضع Cube Helper."
            )
        }
        cubeHelperSwitch = cubeHelperSw
        recorderCard.addView(cubeHelperRow)
        recorderCard.addView(SettingsUi.divider(this))

        val (autoSpkRow, autoSpkSw) = SettingsUi.toggleRow(
            this,
            R.drawable.ic_speaker, R.color.warning_amber, R.color.warning_container,
            "تشغيل المكبر تلقائيًا عند التسجيل",
            "يساعد في التقاط صوت الطرف الآخر عبر الميكروفون",
            prefs.autoSpeakerOnRecord
        ) { _, checked ->
            if (suppressSwitchCallbacks) return@toggleRow
            prefs.autoSpeakerOnRecord = checked
            showFeedback(
                if (checked) "سيُشغَّل المكبر عند بدء أي تسجيل ميكروفون (قد يسمعك من حولك)."
                else "تم إيقاف التشغيل التلقائي للمكبر."
            )
        }
        autoSpeakerSwitch = autoSpkSw
        recorderCard.addView(autoSpkRow)
        recorderCard.addView(SettingsUi.divider(this))

        val helperStatusRow = SettingsUi.actionRow(
            this,
            R.drawable.ic_shield, R.color.accent, R.color.accent_container,
            "مساعد التسجيل (إمكانية الوصول)",
            ""
        ) {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: Exception) {
                showFeedback("افتح إعدادات إمكانية الوصول وفعّل مساعد التسجيل.")
            }
        }
        recorderHelperValue = helperStatusRow.subtitle
        recorderCard.addView(helperStatusRow.root)
        refreshRecorderHelperButton()
        recorderCard.addView(SettingsUi.divider(this))

        val folderRow = SettingsUi.actionRow(
            this,
            R.drawable.ic_folder, R.color.accent, R.color.accent_container,
            "مكان حفظ التسجيلات",
            CallRecorder.selectedFolderLabel(this)
        ) {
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
        recordingFolderValue = folderRow.subtitle
        recorderCard.addView(folderRow.root)

        val resetFolderRow = SettingsUi.actionRow(
            this,
            R.drawable.ic_lock, R.color.call_green_dark, R.color.call_green_container,
            "الرجوع للمجلد الداخلي المحمي",
            "إيقاف الحفظ في المجلد الخارجي"
        ) {
            prefs.recordingsTreeUri = null
            recordingFolderValue.text = CallRecorder.selectedFolderLabel(this)
            recordingResetFolderRow.visibility = View.GONE
            recordingMetaCache.evictAll()
            refreshRecordings()
            showFeedback("تم اختيار مجلد التطبيق الداخلي المحمي.")
        }
        recordingResetFolderRow = resetFolderRow.root
        recordingResetFolderRow.visibility =
            if (CallRecorder.selectedFolderUri(this) != null) View.VISIBLE else View.GONE
        recorderCard.addView(recordingResetFolderRow)
        recorderCard.addView(SettingsUi.divider(this))

        val retentionRow = SettingsUi.actionRow(
            this,
            R.drawable.ic_delete, R.color.warning_amber, R.color.warning_container,
            "سياسة الاحتفاظ بالتسجيلات",
            CallRecorder.retentionLabel(prefs.recordingRetentionDays)
        ) {
            showRetentionPolicyDialog()
        }
        recordingRetentionValue = retentionRow.subtitle
        recorderCard.addView(retentionRow.root)
        recorderCard.addView(SettingsUi.divider(this))

        val openRecsRow = SettingsUi.actionRow(
            this,
            R.drawable.ic_tab_recordings, R.color.accent, R.color.accent_container,
            "التسجيلات المحفوظة",
            "البحث والتشغيل والمشاركة والحذف"
        ) { showTab(TAB_RECORDINGS) }
        recordingsHeader = openRecsRow.title
        recorderCard.addView(openRecsRow.root)
        recorderCard.addView(SettingsUi.divider(this))

        val infoRow = SettingsUi.actionRow(
            this,
            R.drawable.ic_info, R.color.accent, R.color.accent_container,
            "كيف يعمل التسجيل؟ (اعرف أكثر)",
            "مصادر الصوت والمعايرة والقيود بصراحة"
        ) { showRecordingInfo() }
        recorderCard.addView(infoRow.root)
        column.addView(recorderCard)

        // ── Category: Privacy & Security ────────────────────────────────
        column.addView(SettingsUi.categoryLabel(this, "الخصوصية والأمان"))
        val privacyCard = SettingsUi.card(this)
        val (lockRow, lockSw) = SettingsUi.toggleRow(
            this,
            R.drawable.ic_lock, R.color.warning_amber, R.color.warning_container,
            "قفل قائمة التسجيلات بالبصمة",
            "يطلب البصمة أو قفل الشاشة قبل العرض",
            prefs.lockRecordings
        ) { _, checked ->
            if (suppressSwitchCallbacks) return@toggleRow
            prefs.lockRecordings = checked
            if (checked) {
                recordingsUnlockedThisSession = false
                stopPlayback()
            }
            refreshRecordings()
            showFeedback(if (checked) "قائمة التسجيلات مقفولة الآن." else "تم إلغاء قفل قائمة التسجيلات.")
        }
        lockRecordingsSwitch = lockSw
        privacyCard.addView(lockRow)
        privacyCard.addView(SettingsUi.divider(this))

        privacyCard.addView(
            SettingsUi.actionRow(
                this,
                R.drawable.ic_block, R.color.call_red, R.color.call_red_container,
                "إدارة الأرقام المحظورة",
                "قائمة الحظر الرسمية في النظام"
            ) {
                val contactNames = allContacts.associate {
                    DailyCallStore.normalizeKey(it.number) to it.name
                }
                val recentCandidates = allRecentRows.map { it.number to it.name }
                MainDialogs.showBlockedNumbersDialog(
                    activity = this,
                    bgExecutor = bgExecutor,
                    onChanged = { if (activeTab == TAB_RECENTS || allRecentRows.isNotEmpty()) loadRecents() },
                    onMessage = { showFeedback(it) },
                    recentCandidates = recentCandidates,
                    contactNames = contactNames
                )
            }.root
        )
        privacyCard.addView(SettingsUi.divider(this))

        privacyCard.addView(
            bodyText(
                "التوافق مع الحماية: بدون صلاحية إنترنت، بدون إعلانات أو تتبّع، منع النسخ السحابي التلقائي، منع النصوص غير المشفّرة، وخدمة الوصول الاختيارية لا تقرأ محتوى الشاشة أبدًا."
            ).apply {
                textSize = 12f
                setTextColor(color(R.color.on_surface_variant))
                setPadding(dp(14), dp(10), dp(14), dp(12))
            }
        )
        column.addView(privacyCard)

        // ── Category: Data & Backup ─────────────────────────────────────
        column.addView(SettingsUi.categoryLabel(this, "البيانات والنسخ الاحتياطي"))
        val backupCard = SettingsUi.card(this)
        val backupInner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(12), dp(8), dp(12), dp(12))
        }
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
                        putExtra(Intent.EXTRA_TITLE, "nidaa_settings.txt")
                    },
                    REQUEST_EXPORT_SETTINGS
                )
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(5) }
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
                layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(5) }
            }
        )
        backupInner.addView(backupRow)
        backupInner.addView(bodyText(
            "يحفظ التفضيلات فقط (بحد أقصى 64 KB) — بدون أرقام أو سجلات مكالمات أو تسجيلات."
        ).apply {
            textSize = 12f
            setTextColor(color(R.color.on_surface_variant))
            setPadding(dp(2), dp(8), dp(2), 0)
        })
        backupCard.addView(backupInner)
        column.addView(backupCard)

        // ── Category: Diagnostics ───────────────────────────────────────
        column.addView(SettingsUi.categoryLabel(this, "التشخيص والنظام"))
        val diagCard = SettingsUi.card(this)
        diagCard.addView(
            SettingsUi.actionRow(
                this,
                R.drawable.ic_mic, R.color.warning_amber, R.color.warning_container,
                "مختبر التسجيل (Recording Lab)",
                "مقارنة مصادر الصوت A–E وسجلات NidaaRec"
            ) {
                startActivity(Intent(this@MainActivity, RecordingLabActivity::class.java))
            }.root
        )
        diagCard.addView(SettingsUi.divider(this))
        diagCard.addView(
            SettingsUi.actionRow(
                this,
                R.drawable.ic_shield, R.color.accent, R.color.accent_container,
                "عرض / إخفاء تقرير التشخيص",
                "حالة الصلاحيات، الشرائح، وآخر أحداث التسجيل"
            ) {
                val showing = diagnosticsText.visibility == View.VISIBLE
                diagnosticsText.visibility = if (showing) View.GONE else View.VISIBLE
                copyDiagnosticsButton.visibility = if (showing) View.GONE else View.VISIBLE
                shareDiagnosticsButton.visibility = if (showing) View.GONE else View.VISIBLE
                if (!showing) {
                    diagnosticsText.text = diagnostics()
                    UiMotion.enterPanel(diagnosticsText, true)
                }
            }.root
        )
        val diagPad = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(12), 0, dp(12), dp(8))
        }
        diagnosticsText = TextView(this).apply {
            visibility = View.GONE
            setTextIsSelectable(true)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(color(R.color.on_surface))
            background = UiKit.rounded(this@MainActivity, color(R.color.surface_variant), 14f)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        diagPad.addView(
            diagnosticsText,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        )
        copyDiagnosticsButton = actionButton("نسخ تقرير التشخيص", subtle = true) {
            SettingsUi.copyText(this, "تشخيص نداء", diagnosticsText.text.toString())
            showFeedback("تم نسخ تقرير التشخيص.")
        }.apply { visibility = View.GONE }
        diagPad.addView(copyDiagnosticsButton)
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
        diagPad.addView(shareDiagnosticsButton)
        diagCard.addView(diagPad)
        column.addView(diagCard)

        // ── Category: About & Source Code (GitHub) ──────────────────────
        column.addView(SettingsUi.categoryLabel(this, "عن التطبيق والمصدر"))
        val aboutCard = SettingsUi.card(this)
        aboutCard.addView(
            SettingsUi.actionRow(
                this,
                R.drawable.ic_github, R.color.on_surface, R.color.surface_variant,
                "مستودع GitHub",
                SettingsUi.GITHUB_DISPLAY,
                trailingActionIconRes = R.drawable.ic_copy,
                trailingActionDesc = "نسخ رابط مستودع GitHub",
                onTrailingClick = {
                    SettingsUi.copyText(this, "GitHub", SettingsUi.GITHUB_REPO_URL)
                    showFeedback("تم نسخ رابط مستودع GitHub.")
                }
            ) {
                SettingsUi.openSafeExternalUrl(this, SettingsUi.GITHUB_REPO_URL) { showFeedback(it) }
            }.root
        )
        aboutCard.addView(SettingsUi.divider(this))
        aboutCard.addView(
            SettingsUi.actionRow(
                this,
                R.drawable.ic_info, R.color.accent, R.color.accent_container,
                "ملاحظات الإصدارات (Releases)",
                "الإصدار الحالي v$versionName • سجل التغييرات الكامل"
            ) {
                SettingsUi.openSafeExternalUrl(this, SettingsUi.GITHUB_RELEASES_URL) { showFeedback(it) }
            }.root
        )
        aboutCard.addView(SettingsUi.divider(this))
        aboutCard.addView(bodyText(
            "«نداء» تطبيق اتصال مفتوح المصدر مصمم لنظام Android 10. يعمل محليًا بالكامل بدون إنترنت، وجهات الاتصال وسجل المكالمات للقراءة فقط."
        ).apply {
            textSize = 12f
            setTextColor(color(R.color.on_surface_variant))
            setPadding(dp(14), dp(10), dp(14), dp(12))
        })
        column.addView(aboutCard)
        return scroll
    }

    private fun refreshRecorderHelperButton() {
        val enabled = RecorderAccessibilityService.isEnabled(this)
        val armed = RecorderAccessibilityService.isArmed(this)
        recorderHelperValue.text = when {
            armed -> "مفعّل وجاهز (وضع Cube Helper)"
            enabled -> "مفعّل في النظام — شغّل وضع Cube Helper بالأعلى"
            else -> "اختياري • غير مفعّل حاليًا"
        }
        recorderHelperValue.setTextColor(
            color(if (armed) R.color.call_green_dark else R.color.on_surface_variant)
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
            if (::recordingsStorageCard.isInitialized) {
                recordingsStorageCard.visibility = View.GONE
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
        if (::recordingsStorageCard.isInitialized) {
            recordingsStorageCard.visibility = View.VISIBLE
        }
        val gen = ++recordingsLoadGen
        bgExecutor.execute {
            val items = runCatching { CallRecorder.listRecordings(this) }.getOrDefault(emptyList())
            val summary = runCatching { CallRecorder.computeStorageSummary(this, items) }.getOrNull()
            runOnUiThread {
                if (isFinishing || isDestroyed || gen != recordingsLoadGen) return@runOnUiThread
                allRecordings = items
                if (summary != null && ::recordingsStorageText.isInitialized) {
                    val used = CallRecorder.formatStorageBytes(summary.totalBytes)
                    val free = CallRecorder.formatStorageBytes(summary.availableBytes)
                    recordingsStorageText.text = "التخزين المستخدم: $used • ${summary.count} تسجيل"
                    recordingsStorageFreeText.text =
                        "متاح على الجهاز: $free • ${CallRecorder.selectedFolderLabel(this)}"
                    if (::recordingsMigrateButton.isInitialized) {
                        if (summary.legacyCount > 0) {
                            recordingsMigrateButton.text =
                                "نقل ${summary.legacyCount} تسجيل قديم للتخزين الداخلي المحمي"
                            recordingsMigrateButton.visibility = View.VISIBLE
                        } else {
                            recordingsMigrateButton.visibility = View.GONE
                        }
                    }
                }
                refreshRetentionLabels()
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

        val recordingNotes = dailyStore.allRecordingNotes()
        val filtered = items.filter { rec ->
            val cachedName = recordingMetaCache
                .get("${rec.key}|${rec.lastModifiedMillis}|${rec.sizeBytes}")?.first
            CallRecorder.matchesRecordingSearch(rec, cachedName, recordingsSearchQuery) ||
                DailyCallStore.matchesQuery(recordingNotes[rec.key], recordingsSearchQuery)
        }
        recordingsTabHeader.text = when {
            items.isEmpty() -> "التسجيلات"
            filtered.isEmpty() -> "التسجيلات (لا نتائج)"
            filtered.size <= recordingsDisplayLimit -> "التسجيلات (${filtered.size})"
            else -> "التسجيلات (${minOf(recordingsDisplayLimit, filtered.size)} من ${filtered.size})"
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

        val visibleItems = filtered.take(recordingsDisplayLimit)
        visibleItems.forEachIndexed { index, rec ->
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
            val recNote = recordingNotes[rec.key]
            val recNotePreview = DailyCallStore.formatNotePreview(recNote)
            if (!recNotePreview.isNullOrBlank()) {
                row.addView(
                    TextView(this).apply {
                        text = recNotePreview
                        textSize = 12f
                        typeface = UiKit.arabic(this@MainActivity, bold = false)
                        setTextColor(color(R.color.accent))
                        background = UiKit.rounded(this@MainActivity, color(R.color.accent_container), 8f)
                        setPadding(dp(8), dp(3), dp(8), dp(3))
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(4) }
                )
            }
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

            val noteBtn = ImageButton(this).apply {
                minimumWidth = dp(48)
                minimumHeight = dp(48)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = "ملاحظات ووسوم التسجيل"
                setImageDrawable(
                    UiKit.tintedIcon(
                        this@MainActivity,
                        R.drawable.ic_info,
                        color(if (recNote != null && !recNote.isEmpty) R.color.warning_amber else R.color.accent),
                        20
                    )
                )
                background = UiKit.rippleOval(
                    this@MainActivity,
                    color(if (recNote != null && !recNote.isEmpty) R.color.warning_container else R.color.surface_variant),
                    color(R.color.accent_ripple)
                )
                UiMotion.pressFeedback(this)
                setOnClickListener {
                    UiKit.tapHaptic(it)
                    MainDialogs.showNoteAndTagsDialog(
                        activity = this@MainActivity,
                        title = "ملاحظات ووسوم التسجيل",
                        current = dailyStore.getRecordingNote(rec.key),
                        onSave = { note, tags ->
                            dailyStore.setRecordingNote(rec.key, note, tags)
                            showFeedback(
                                if (note.isBlank() && tags.isEmpty()) "تم مسح ملاحظة التسجيل."
                                else "تم حفظ ملاحظة التسجيل محليًا."
                            )
                            renderRecordings(items)
                        }
                    )
                }
            }
            buttons.addView(
                playBtn,
                LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) }
            )
            buttons.addView(
                noteBtn,
                LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(4) }
            )
            buttons.addView(
                shareBtn,
                LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(4) }
            )
            buttons.addView(
                renameBtn,
                LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(4) }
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
        if (filtered.size > visibleItems.size) {
            val remaining = filtered.size - visibleItems.size
            recordingsTabContainer.addView(
                actionButton("عرض المزيد ($remaining)", subtle = true) {
                    recordingsDisplayLimit += 30
                    renderRecordings(allRecordings)
                }
            )
        }
    }

    private fun refreshRetentionLabels() {
        val label = CallRecorder.retentionLabel(prefs.recordingRetentionDays)
        if (::recordingRetentionValue.isInitialized) {
            recordingRetentionValue.text = label
        }
        if (::recordingsTabRetentionButton.isInitialized) {
            recordingsTabRetentionButton.text = label
        }
    }

    private fun showRetentionPolicyDialog() {
        val options = CallRecorder.RETENTION_OPTIONS
        val labels = options.map { CallRecorder.retentionLabel(it) }.toTypedArray()
        val currentIdx = options.indexOf(prefs.recordingRetentionDays).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("سياسة الاحتفاظ بالتسجيلات")
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                val days = options[which]
                prefs.recordingRetentionDays = days
                refreshRetentionLabels()
                dialog.dismiss()
                if (days > 0) {
                    bgExecutor.execute {
                        val removed = CallRecorder.pruneExpiredRecordings(this, days)
                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            recordingMetaCache.evictAll()
                            refreshRecordings()
                            showFeedback(
                                if (removed > 0) "تم ضبط السياسة وحذف $removed تسجيل قديم."
                                else "تم ضبط سياسة الحذف التلقائي: ${CallRecorder.retentionLabel(days)}."
                            )
                        }
                    }
                } else {
                    showFeedback("سيتم الاحتفاظ بجميع التسجيلات حتى تحذفها يدويًا.")
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showStorageCleanupDialog() {
        if (allRecordings.isEmpty()) {
            showFeedback("لا توجد تسجيلات لحذفها.")
            return
        }
        val items = arrayOf(
            "حذف التسجيلات الأقدم من 7 أيام",
            "حذف التسجيلات الأقدم من 30 يومًا",
            "حذف التسجيلات الأقدم من 90 يومًا",
            "حذف جميع التسجيلات"
        )
        AlertDialog.Builder(this)
            .setTitle("تنظيف التخزين المحلي")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> confirmBulkCleanup(days = 7, title = "حذف الأقدم من 7 أيام")
                    1 -> confirmBulkCleanup(days = 30, title = "حذف الأقدم من 30 يومًا")
                    2 -> confirmBulkCleanup(days = 90, title = "حذف الأقدم من 90 يومًا")
                    3 -> confirmBulkCleanup(days = 0, title = "حذف جميع التسجيلات")
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun confirmBulkCleanup(days: Int, title: String) {
        val message = if (days > 0) {
            "سيتم حذف كل التسجيلات الأقدم من $days يوم نهائيًا. هل تريد المتابعة؟"
        } else {
            "سيتم حذف جميع التسجيلات (${allRecordings.size}) نهائيًا. هل تريد المتابعة؟"
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("حذف") { _, _ ->
                stopPlayback()
                bgExecutor.execute {
                    val removed = if (days > 0) {
                        CallRecorder.deleteRecordingsOlderThan(this, days)
                    } else {
                        CallRecorder.deleteAllRecordings(this)
                    }
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        recordingMetaCache.evictAll()
                        recordingsDisplayLimit = 30
                        refreshRecordings()
                        showFeedback(
                            if (removed > 0) "تم حذف $removed تسجيل وتوفير المساحة."
                            else "لا توجد تسجيلات مطابقة للحذف."
                        )
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun migrateLegacyRecordings() {
        stopPlayback()
        bgExecutor.execute {
            val moved = CallRecorder.migrateLegacyExternalToInternal(this)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                recordingMetaCache.evictAll()
                refreshRecordings()
                showFeedback(
                    if (moved > 0) "تم نقل $moved تسجيل إلى التخزين الداخلي المحمي."
                    else "تعذّر نقل بعض الملفات؛ لم يُحذف أي ملف غير منقول."
                )
            }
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
                clipData = ClipData.newRawUri(rec.name, uri)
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
                    val deleted = CallRecorder.deleteRecording(this@MainActivity, rec)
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
                            val parent = file.parentFile ?: return@runCatching false
                            val dest = File(parent, newName)
                            if (!SettingsUi.isConfinedChildFile(parent, dest)) {
                                return@runCatching false
                            }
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
            onRowTap = { row, sanitized ->
                if (row.repeatCount > 1) {
                    MainDialogs.showGroupedCallsDialog(
                        activity = this,
                        grouped = row,
                        sanitized = sanitized,
                        onCall = {
                            if (NumberSanitizer.isDialable(sanitized)) {
                                showFeedback(TelecomHelper.placeCall(this, sanitized, selectedSim))
                            }
                        },
                        onOpenActions = {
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
                } else if (NumberSanitizer.isDialable(sanitized)) {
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
        val grouped = RecentGrouping.groupConsecutive(byType) { normalizePhone(it) }
        val filtered = if (query.isEmpty()) {
            grouped
        } else {
            grouped.filter { T9Search.matchesText(it.name.orEmpty(), it.number, query) }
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
            setBackgroundColor(color(R.color.surface))
            clipChildren = true
            clipToPadding = true
            setPadding(0, 0, 0, 0)
        }
        val contactsTopBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(color(R.color.surface))
            elevation = dp(3).toFloat()
            clipChildren = true
            clipToPadding = true
            setPadding(dp(16), dp(10), dp(16), dp(6))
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
        contactsTopBar.addView(
            searchBox,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        )

        // Source filter chips: All / Favorites / Google / device-local / SIM / other
        contactsSourceChips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val allChip = TextView(this).apply {
            text = "الكل"
            textSize = 12.5f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            contentDescription = "فلترة جهات الاتصال: الكل"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                contactsFavoritesOnly = false
                contactsSourceFilter = null
                refreshContactSourceChips()
                filterContacts()
            }
        }
        contactsSourceChipViews[null] = allChip
        contactsSourceChips.addView(
            allChip,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
        )
        contactsFavoritesChip = TextView(this).apply {
            text = "المفضلة ★"
            textSize = 12.5f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            contentDescription = "عرض جهات الاتصال المفضلة فقط"
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                contactsFavoritesOnly = !contactsFavoritesOnly
                if (contactsFavoritesOnly) contactsSourceFilter = null
                refreshContactSourceChips()
                filterContacts()
            }
        }
        contactsSourceChips.addView(
            contactsFavoritesChip,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
        )
        val chipDefs: List<Pair<ContactSource, String>> = listOf(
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
                    contactsFavoritesOnly = false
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
        contactsTopBar.addView(
            HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                addView(contactsSourceChips)
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        column.addView(
            contactsTopBar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        column.addView(
            View(this).apply {
                setBackgroundColor(color(R.color.stroke_subtle))
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1))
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
            clipChildren = true
            clipToPadding = true
            overScrollMode = View.OVER_SCROLL_NEVER
            setBackgroundColor(color(R.color.surface))
            setPadding(dp(16), dp(4), dp(16), 0)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addFooterView(
                View(this@MainActivity).apply {
                    layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(88))
                },
                null,
                false
            )
            adapter = contactsAdapter
        }
        collapsing(contactsList)
        column.addView(
            contactsList,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        contactsCubeAdapter = CubeContactsAdapter(
            context = this,
            onRowTap = { showContactDetail(it) },
            onQuickCall = { _, sanitized ->
                showFeedback(TelecomHelper.placeCall(this, sanitized, selectedSim))
            },
            onSms = { _, sanitized ->
                try {
                    startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$sanitized")))
                } catch (_: Exception) {
                    showFeedback("لا يوجد تطبيق رسائل متاح على الجهاز.")
                }
            }
        )
        contactsCubeList = ListView(this).apply {
            divider = null
            dividerHeight = 0
            clipToPadding = true
            clipChildren = true
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            setBackgroundColor(color(R.color.surface))
            setPadding(dp(4), dp(6), dp(4), 0)
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            addFooterView(
                View(this@MainActivity).apply {
                    layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(96))
                },
                null,
                false
            )
            adapter = contactsCubeAdapter
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                contactsCubeAdapter.refreshVisibleTilts(this)
            }
            setOnScrollListener(object : AbsListView.OnScrollListener {
                override fun onScroll(
                    view: AbsListView?,
                    firstVisibleItem: Int,
                    visibleItemCount: Int,
                    totalItemCount: Int
                ) {
                    contactsCubeAdapter.refreshVisibleTilts(this@apply)
                }

                override fun onScrollStateChanged(view: AbsListView?, state: Int) {
                    contactsCubeAdapter.refreshVisibleTilts(this@apply)
                }
            })
        }
        contactsCubeAdapter.attachListView(contactsCubeList)

        contactsCubeBubble = TextView(this).apply {
            textSize = 28f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            gravity = Gravity.CENTER
            setTextColor(color(R.color.on_call_action))
            background = UiKit.oval(this@MainActivity, color(R.color.accent))
            elevation = dp(8).toFloat()
            visibility = View.GONE
        }

        contactsCubeRail = AlphabetIndexRail(
            context = this,
            onLetterSelected = { letter, position ->
                contactsCubeBubble.text = letter
                contactsCubeBubble.visibility = View.VISIBLE
                contactsCubeList.setSelectionFromTop(position, (contactsCubeList.height / 2) - dp(39))
                contactsCubeList.post { contactsCubeAdapter.refreshVisibleTilts(contactsCubeList) }
            },
            onScrubEnd = {
                contactsCubeBubble.visibility = View.GONE
            }
        ).apply {
            contentDescription = "شريط الانتقال السريع حسب الحرف"
        }

        contactsCubeContainer = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setBackgroundColor(color(R.color.surface))
            clipChildren = true
            clipToPadding = true
            outlineProvider = android.view.ViewOutlineProvider.BOUNDS
            clipToOutline = true
            visibility = View.GONE
        }
        contactsCubeContainer.addView(
            contactsCubeList,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        contactsCubeContainer.addView(
            contactsCubeRail,
            FrameLayout.LayoutParams(
                dp(26),
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.RIGHT or Gravity.CENTER_VERTICAL
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(78)
                rightMargin = dp(2)
            }
        )
        contactsCubeContainer.addView(
            contactsCubeBubble,
            FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER)
        )
        column.addView(
            contactsCubeContainer,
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
            if (::contactsCubeContainer.isInitialized) contactsCubeContainer.visibility = View.GONE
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
                    ContactsContract.CommonDataKinds.Phone.LABEL,
                    ContactsContract.CommonDataKinds.Phone.STARRED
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
                    val isStarred = !cursor.isNull(6) && cursor.getInt(6) != 0
                    val account = accountsByContactId[contactId]
                    rows.add(
                        ContactRow(
                            name = name,
                            number = number,
                            photoUri = cursor.stringOrNull(2)?.let { Uri.parse(it) },
                            contactId = contactId,
                            source = account?.source ?: ContactSource.UNKNOWN,
                            accountName = account?.accountName,
                            typeLabel = typeLabel?.toString(),
                            isStarred = isStarred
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
            val active = !contactsFavoritesOnly && contactsSourceFilter == source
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
        if (::contactsFavoritesChip.isInitialized) {
            val active = contactsFavoritesOnly
            contactsFavoritesChip.background = UiKit.rounded(
                this,
                color(if (active) R.color.warning_container else R.color.surface_elevated),
                16f,
                color(if (active) R.color.warning_amber else R.color.stroke_subtle),
                1f
            )
            contactsFavoritesChip.setTextColor(
                color(if (active) R.color.warning_amber else R.color.on_surface_variant)
            )
            contactsFavoritesChip.typeface = UiKit.arabic(this, bold = active)
        }
    }

    private fun filterContacts() {
        if (!::contactsAdapter.isInitialized) return
        val favKeys = dailyStore.favoriteKeys()
        val speedDialByNum = dailyStore.allSpeedDials().entries.associate { (digit, entry) ->
            DailyCallStore.normalizeKey(entry.number) to digit
        }
        val notesByNum = dailyStore.allContactNotes()
        val query = contactsSearch.text.toString().trim()
        val sourceFiltered = when {
            contactsFavoritesOnly -> allContacts.filter { c ->
                c.isStarred || DailyCallStore.normalizeKey(c.number) in favKeys
            }
            contactsSourceFilter == null -> allContacts
            else -> allContacts.filter { it.source == contactsSourceFilter }
        }
        val filtered = if (query.isEmpty()) {
            sourceFiltered
        } else {
            sourceFiltered.filter {
                T9Search.matchesText(it.name, it.number, query) ||
                    DailyCallStore.matchesQuery(notesByNum[DailyCallStore.normalizeKey(it.number)], query)
            }
        }
        if (filtered.isEmpty()) {
            contactsList.visibility = View.GONE
            if (::contactsCubeContainer.isInitialized) contactsCubeContainer.visibility = View.GONE
            contactsEmptyBox.visibility = View.VISIBLE
            contactsEmptyTitle.text = when {
                allContacts.isEmpty() -> "لا توجد جهات اتصال"
                contactsFavoritesOnly && query.isEmpty() -> "لا توجد مفضلات بعد"
                else -> "لا نتائج للبحث"
            }
            contactsEmptyBody.text = when {
                allContacts.isEmpty() -> "لم يتم العثور على أرقام هواتف محفوظة على الجهاز."
                contactsFavoritesOnly && query.isEmpty() -> "افتح أي جهة اتصال واضغط «إضافة للمفضلة» لتظهر هنا."
                query.isEmpty() && contactsSourceFilter != null ->
                    "لا توجد جهات اتصال من «${ContactSources.label(contactsSourceFilter!!)}» على هذا الجهاز."
                else -> "جرّب البحث باسم مختلف أو جزء من الرقم أو وسم."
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
            contactsAdapter.update(filtered, favKeys, speedDialByNum, notesByNum)
            if (::contactsCubeAdapter.isInitialized) {
                contactsCubeAdapter.update(filtered)
                if (::contactsCubeRail.isInitialized) {
                    contactsCubeRail.setSections(contactsCubeAdapter.indexSections())
                }
            }
            applyContactsStyle()
            if (!contactsAnimatedOnce) {
                contactsAnimatedOnce = true
                if (!prefs.contactsCubeStyle) {
                    contactsList.layoutAnimation = listEntrance()
                    contactsList.scheduleLayoutAnimation()
                }
            }
        }
        updateHeaderSubtitle()
    }

    private fun applyContactsStyle() {
        if (!::contactsList.isInitialized || !::contactsCubeContainer.isInitialized) return
        if (::contactsEmptyBox.isInitialized && contactsEmptyBox.visibility == View.VISIBLE) {
            contactsList.visibility = View.GONE
            contactsCubeContainer.visibility = View.GONE
            return
        }
        val cube = prefs.contactsCubeStyle
        contactsList.visibility = if (cube) View.GONE else View.VISIBLE
        contactsCubeContainer.visibility = if (cube) View.VISIBLE else View.GONE
        if (cube && ::contactsCubeList.isInitialized && ::contactsCubeAdapter.isInitialized) {
            contactsCubeList.post { contactsCubeAdapter.refreshVisibleTilts(contactsCubeList) }
        }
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

        // Favorite & Speed Dial row
        val favSpeedRow = LinearLayout(this).apply {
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
                color(R.color.warning_container),
                color(R.color.stroke_subtle),
                1f
            )
            setPadding(dp(10), dp(14), dp(10), dp(14))
            isClickable = true
            isFocusable = true
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                val row = contactDetailRow ?: return@setOnClickListener
                val nowFav = dailyStore.toggleFavorite(row.number)
                updateContactDailyMeta(row)
                filterContacts()
                showFeedback(if (nowFav) "تمت الإضافة للمفضلة." else "تمت الإزالة من المفضلة.")
            }
        }
        contactDetailFavIcon = ImageView(this).apply {
            setImageDrawable(
                UiKit.tintedIcon(this@MainActivity, R.drawable.ic_star_outline, color(R.color.on_surface_variant), 22)
            )
        }
        contactDetailFavLabel = TextView(this).apply {
            text = "إضافة للمفضلة"
            textSize = 13f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.on_surface))
        }
        favTile.addView(contactDetailFavIcon, LinearLayout.LayoutParams(dp(22), dp(22)))
        favTile.addView(
            contactDetailFavLabel,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )
        favSpeedRow.addView(
            favTile,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(4)
            }
        )

        val speedTile = LinearLayout(this).apply {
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
            setPadding(dp(10), dp(14), dp(10), dp(14))
            isClickable = true
            isFocusable = true
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                val row = contactDetailRow ?: return@setOnClickListener
                MainDialogs.showSpeedDialSlotPickerForContact(
                    activity = this@MainActivity,
                    store = dailyStore,
                    name = row.name,
                    number = row.number,
                    onUpdated = {
                        updateContactDailyMeta(row)
                        filterContacts()
                    },
                    onMessage = { showFeedback(it) }
                )
            }
        }
        speedTile.addView(
            ImageView(this).apply {
                setImageDrawable(UiKit.tintedIcon(this@MainActivity, R.drawable.ic_tab_keypad, color(R.color.accent), 22))
            },
            LinearLayout.LayoutParams(dp(22), dp(22))
        )
        contactDetailSpeedLabel = TextView(this).apply {
            text = "اتصال سريع"
            textSize = 13f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.on_surface))
        }
        speedTile.addView(
            contactDetailSpeedLabel,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )
        favSpeedRow.addView(
            speedTile,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
            }
        )
        column.addView(
            favSpeedRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        )

        // Local Notes & Tags card
        val notesCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = UiKit.rippleRect(
                this@MainActivity,
                color(R.color.surface_elevated),
                20f,
                color(R.color.accent_ripple),
                color(R.color.stroke_subtle),
                1f
            )
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            isFocusable = true
            UiMotion.pressFeedback(this)
            setOnClickListener {
                UiKit.tapHaptic(it)
                val row = contactDetailRow ?: return@setOnClickListener
                MainDialogs.showNoteAndTagsDialog(
                    activity = this@MainActivity,
                    title = "ملاحظات ووسوم: ${row.name}",
                    current = dailyStore.getContactNote(row.number),
                    onSave = { note, tags ->
                        dailyStore.setContactNote(row.number, note, tags)
                        updateContactDailyMeta(row)
                        filterContacts()
                        showFeedback(
                            if (note.isBlank() && tags.isEmpty()) "تم مسح الملاحظة."
                            else "تم حفظ الملاحظة محليًا على الجهاز."
                        )
                    }
                )
            }
        }
        val notesHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
        }
        notesHeader.addView(
            TextView(this).apply {
                text = "ملاحظات ووسوم محلية"
                textSize = 13.5f
                typeface = UiKit.arabic(this@MainActivity, bold = true)
                setTextColor(color(R.color.on_surface))
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        contactDetailNoteAction = TextView(this).apply {
            text = "إضافة"
            textSize = 12.5f
            typeface = UiKit.arabic(this@MainActivity, bold = true)
            setTextColor(color(R.color.accent))
        }
        notesHeader.addView(contactDetailNoteAction)
        notesCard.addView(notesHeader)
        contactDetailNoteText = TextView(this).apply {
            text = "لا توجد ملاحظات بعد — اضغط لإضافة ملاحظة أو وسم."
            textSize = 13f
            typeface = UiKit.arabic(this@MainActivity, bold = false)
            setTextColor(color(R.color.on_surface_variant))
        }
        notesCard.addView(
            contactDetailNoteText,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )
        column.addView(
            notesCard,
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
        updateContactDailyMeta(row)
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

    private fun updateContactDailyMeta(row: ContactRow) {
        if (::contactDetailFavIcon.isInitialized && ::contactDetailFavLabel.isInitialized) {
            val fav = dailyStore.isFavorite(row.number)
            contactDetailFavIcon.setImageDrawable(
                UiKit.tintedIcon(
                    this,
                    if (fav) R.drawable.ic_star else R.drawable.ic_star_outline,
                    color(if (fav) R.color.warning_amber else R.color.on_surface_variant),
                    22
                )
            )
            contactDetailFavLabel.text = if (fav) "في المفضلة" else "إضافة للمفضلة"
            contactDetailFavLabel.setTextColor(
                color(if (fav) R.color.warning_amber else R.color.on_surface)
            )
        }
        if (::contactDetailSpeedLabel.isInitialized) {
            val slot = dailyStore.findSpeedDialDigitForNumber(row.number)
            contactDetailSpeedLabel.text = if (slot != null) "سريع: رقم $slot" else "اتصال سريع"
        }
        if (::contactDetailNoteText.isInitialized && ::contactDetailNoteAction.isInitialized) {
            val entry = dailyStore.getContactNote(row.number)
            val preview = DailyCallStore.formatNotePreview(entry)
            if (preview != null) {
                contactDetailNoteText.text = preview
                contactDetailNoteText.setTextColor(color(R.color.on_surface))
                contactDetailNoteAction.text = "تعديل"
            } else {
                contactDetailNoteText.text = "لا توجد ملاحظات بعد — اضغط لإضافة ملاحظة أو وسم."
                contactDetailNoteText.setTextColor(color(R.color.on_surface_variant))
                contactDetailNoteAction.text = "إضافة"
            }
        }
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

        var pendingSteps = 0
        if (!isDefault) pendingSteps++
        if (missing.isNotEmpty()) pendingSteps++
        if (notificationsOff) pendingSteps++
        if (fullScreenOff) pendingSteps++

        setupCard.visibility = if (pendingSteps == 0) View.GONE else View.VISIBLE
        if (pendingSteps == 0) return

        val stroke = if (fullScreenOff) color(R.color.warning_amber) else color(R.color.accent)
        setupCard.background = UiKit.rippleRect(
            this,
            color(R.color.surface_elevated),
            20f,
            color(R.color.accent_ripple),
            stroke,
            1.2f
        )
        setupCountLabel.text = when (pendingSteps) {
            1 -> "إكمال الإعداد • خطوة واحدة متبقية"
            2 -> "إكمال الإعداد • خطوتان متبقيتان"
            else -> "إكمال الإعداد • $pendingSteps خطوات متبقية"
        }
    }

    private fun showSetupDialog() {
        val isDefault = TelecomHelper.isDefaultDialer(this)
        val missing = corePermissions().filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        val notificationsOff = getSystemService(NotificationManager::class.java)
            ?.areNotificationsEnabled() == false
        val fullScreenOff = !CallNotification.canUseFullScreenIntent(this)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        val summary = buildString {
            if (!isDefault) append("• «نداء» ليس تطبيق الاتصال الافتراضي بعد.\n")
            if (missing.isNotEmpty()) append("• صلاحيات الاتصال غير مكتملة.\n")
            if (notificationsOff) append("• إشعارات التطبيق مقفولة.\n")
            if (fullScreenOff) append("• إذن الإشعار بملء الشاشة مقفول.\n")
            append("\nأكمل الخطوات المطلوبة ليعمل الاتصال والإشعارات بشكل كامل دون التأثير على حجم لوحة المفاتيح.")
        }
        body.addView(bodyText(summary).apply {
            textSize = 13.5f
            setTextColor(color(R.color.on_surface_variant))
            setPadding(0, 0, 0, dp(10))
        })

        var dialog: AlertDialog? = null
        if (!isDefault) {
            body.addView(actionButton("تعيين كتطبيق اتصال افتراضي", primary = true) {
                dialog?.dismiss()
                requestDefaultDialer()
            })
        }
        if (missing.isNotEmpty()) {
            body.addView(actionButton("طلب صلاحيات الاتصال") {
                dialog?.dismiss()
                requestCorePermissions()
            })
        }
        if (notificationsOff) {
            body.addView(actionButton("تفعيل إشعارات التطبيق") {
                dialog?.dismiss()
                openNotificationSettings()
            })
        }
        if (fullScreenOff) {
            body.addView(actionButton("إذن الإشعار بملء الشاشة") {
                dialog?.dismiss()
                openFullScreenIntentSettings()
            })
        }

        dialog = AlertDialog.Builder(this)
            .setTitle("إكمال الإعداد")
            .setView(body)
            .setNegativeButton("لاحقًا", null)
            .show()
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
                    if (::recordingFolderValue.isInitialized) {
                        recordingFolderValue.text = CallRecorder.selectedFolderLabel(this)
                    }
                    if (::recordingResetFolderRow.isInitialized) {
                        recordingResetFolderRow.visibility = View.VISIBLE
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
            REQUEST_SMS_READ -> {
                val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
                if (::messagesController.isInitialized) messagesController.onReadPermissionResult(granted)
            }
            REQUEST_SMS_SEND -> {
                val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
                if (::messagesController.isInitialized) messagesController.onSendPermissionResult(granted)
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
            "أبرز التحسينات:\n" +
            "• التقاط PCM بـ 48 kHz مع نزول تلقائي لـ 16/8 kHz عند الحاجة ثم حفظ AAC-LC متوافق.\n" +
            "• محدّد صوت ناعم (soft-knee limiter) وموازن كسب هادئ لرفع صوت الطرف الآخر دون تشويش أو قص.\n" +
            "• مؤثرات AEC/NS/AGC تُعطَّل لتفادي كتم صوت المكبّر، وتحرير MODE_NORMAL مؤجل لنهاية المكالمة.\n" +
            "• تبديل أسرع للمصدر عند كتم النظام أو صمت خط المكالمة، ومختبر تسجيل A–E.\n\n" +
            "القيود بصراحة:\n" +
            "على Android 10 يمنع النظام تسجيل الخط الرقمي للتطبيقات العادية؛ لذلك يعتمد التقاط الطرفين على الميكروفون مع المكبّر (ومساعد الوصول الاختياري). لا ندّعي تسجيل الطرفين رقميًا إلا إذا أثبت مصدر خط صوتًا فعليًا.\n\n" +
            "اختبر الملف بعد كل تسجيل وبموافقة جميع الأطراف."
        AlertDialog.Builder(this)
            .setTitle("تسجيل المكالمات — اعرف أكثر")
            .setMessage(text)
            .setPositiveButton("ملاحظات الإصدارات") { _, _ ->
                SettingsUi.openSafeExternalUrl(this, SettingsUi.GITHUB_RELEASES_URL) { showFeedback(it) }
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

    private fun refreshReadNotifAccessLabel() {
        if (!::readNotifAccessValue.isInitialized) return
        val enabled = NotificationReaderService.isListenerEnabled(this)
        readNotifAccessValue.text = if (enabled) {
            "مفعّلة ✓ — جاهز لقراءة الإشعارات"
        } else {
            "غير مفعّلة — اضغط لمنح صلاحية قراءة الإشعارات"
        }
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
        const val TAB_MESSAGES = 6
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
        const val REQUEST_SMS_READ = 4211
        const val REQUEST_SMS_SEND = 4212
    }
}
