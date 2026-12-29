package com.ahmedsameh.realm3dialer

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import java.util.concurrent.ExecutorService

/**
 * Self-contained Google Messages-style Arabic RTL SMS panel:
 * - Inbox thread list with search pill, All / Unread / OTP filter chips,
 *   unread count pills, real contact avatars, and one-tap OTP copy buttons.
 * - Full conversation chat view with rounded incoming/outgoing bubbles,
 *   timestamps, copy-on-long-press, inline Call action, and bottom composer.
 * - Live ContentObserver refresh when new SMS arrive while active.
 */
class MessagesPanelController(
    private val activity: Activity,
    private val bgExecutor: ExecutorService,
    private val onFeedback: (String) -> Unit,
    private val onRequestReadPermission: () -> Unit,
    private val onRequestSendPermission: () -> Unit,
    private val onCallNumber: (String) -> Unit,
    private val onUnreadCountChanged: (Int) -> Unit
) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val root = FrameLayout(activity).apply {
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    // State
    private var allThreads: List<MessagesRepository.SmsThread> = emptyList()
    private var displayedThreads: List<MessagesRepository.SmsThread> = emptyList()
    private var currentMessages: List<MessagesRepository.SmsMessage> = emptyList()
    private var activeFilter: MessagesRepository.SmsFilter = MessagesRepository.SmsFilter.ALL
    private var searchQuery: String = ""
    private var openThread: MessagesRepository.SmsThread? = null
    private var pendingSend: Pair<String, String>? = null
    private var observerRegistered = false

    // Inbox views
    private val inboxContainer = FrameLayout(activity)
    private lateinit var searchInput: EditText
    private lateinit var clearSearchBtn: ImageButton
    private val filterChips = LinkedHashMap<MessagesRepository.SmsFilter, TextView>()
    private lateinit var threadsListView: ListView
    private lateinit var emptyStateContainer: LinearLayout
    private lateinit var emptyStateTitle: TextView
    private lateinit var emptyStateBody: TextView
    private lateinit var emptyStateButton: Button
    private lateinit var composeFab: LinearLayout
    private val threadAdapter = ThreadListAdapter()

    // Chat views
    private val chatContainer = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        visibility = View.GONE
    }
    private lateinit var chatAvatarBg: FrameLayout
    private lateinit var chatAvatarInitial: TextView
    private lateinit var chatAvatarImage: ImageView
    private lateinit var chatTitle: TextView
    private lateinit var chatSubtitle: TextView
    private lateinit var chatListView: ListView
    private lateinit var composerInput: EditText
    private lateinit var sendButton: ImageButton
    private val messageAdapter = MessageBubbleAdapter()

    private val smsObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            if (MessagesRepository.hasReadPermission(activity)) {
                loadThreads(quiet = true)
                openThread?.let { loadMessages(it) }
            }
        }
    }

    fun buildView(): View {
        buildInboxView()
        buildChatView()
        root.addView(
            inboxContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        root.addView(
            chatContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        return root
    }

    /** True if the user is inside an open conversation (back returns to inbox). */
    fun isInConversation(): Boolean = openThread != null

    /** Pops back to thread list if a conversation is open; returns true if handled. */
    fun handleBack(): Boolean {
        if (openThread != null) {
            closeConversation()
            return true
        }
        return false
    }

    fun startObserving() {
        if (observerRegistered || !MessagesRepository.hasReadPermission(activity)) return
        runCatching {
            activity.contentResolver.registerContentObserver(
                Telephony.Sms.CONTENT_URI,
                true,
                smsObserver
            )
            observerRegistered = true
        }
    }

    fun stopObserving() {
        if (!observerRegistered) return
        runCatching { activity.contentResolver.unregisterContentObserver(smsObserver) }
        observerRegistered = false
    }

    fun onTabOpened() {
        if (MessagesRepository.hasReadPermission(activity)) {
            startObserving()
            loadThreads(quiet = false)
        } else {
            showPermissionState()
        }
    }

    fun onReadPermissionResult(granted: Boolean) {
        if (granted) {
            startObserving()
            loadThreads(quiet = false)
        } else {
            showPermissionState()
            onFeedback("يلزم منح صلاحية قراءة الرسائل لعرض صندوق الوارد.")
        }
    }

    fun onSendPermissionResult(granted: Boolean) {
        val pending = pendingSend ?: return
        pendingSend = null
        if (granted) {
            executeSend(pending.first, pending.second)
        } else {
            val opened = MessagesRepository.openSystemSmsComposer(activity, pending.first, pending.second)
            onFeedback(
                if (opened) "تم فتح تطبيق الرسائل الافتراضي لإرسال الرسالة."
                else "يلزم منح صلاحية إرسال الرسائل أو استخدام تطبيق الرسائل."
            )
        }
    }

    fun openConversationForAddress(rawAddress: String, displayName: String? = null) {
        val address = MessagesRepository.sanitizeSmsRecipient(rawAddress)
        if (address.isEmpty()) {
            onFeedback("رقم غير صالح لفتح محادثة.")
            return
        }
        val existing = allThreads.firstOrNull {
            it.address.equals(address, ignoreCase = true)
        }
        val thread = existing ?: MessagesRepository.SmsThread(
            threadId = -1L,
            address = address,
            displayName = displayName?.takeIf { it.isNotBlank() } ?: address,
            photoUri = null,
            snippet = "",
            dateMillis = System.currentTimeMillis(),
            unreadCount = 0,
            isIncoming = false,
            messageCount = 0
        )
        openConversation(thread)
    }

    private fun buildInboxView() {
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        // Rounded Google Messages-style search pill
        val searchBox = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.rounded(
                activity,
                color(R.color.surface_elevated),
                26f,
                color(R.color.stroke_subtle),
                1f
            )
            setPadding(dp(12), dp(4), dp(14), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(50)
            ).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
                topMargin = dp(8)
                bottomMargin = dp(8)
            }
        }
        searchBox.addView(
            ImageView(activity).apply {
                setImageDrawable(UiKit.tintedIcon(activity, R.drawable.ic_search, color(R.color.on_surface_variant), 20))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) }
        )
        searchInput = EditText(activity).apply {
            hint = "ابحث في الرسائل والأرقام..."
            textSize = 14.5f
            typeface = UiKit.arabic(activity, bold = false)
            setTextColor(color(R.color.on_surface))
            setHintTextColor(color(R.color.on_surface_variant))
            background = null
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            contentDescription = "بحث في الرسائل"
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    searchQuery = s?.toString().orEmpty()
                    clearSearchBtn.visibility = if (searchQuery.isEmpty()) View.GONE else View.VISIBLE
                    applyFilterAndRender()
                }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            })
        }
        searchBox.addView(
            searchInput,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        )
        clearSearchBtn = ImageButton(activity).apply {
            setImageDrawable(UiKit.tintedIcon(activity, R.drawable.ic_close, color(R.color.on_surface_variant), 18))
            background = null
            contentDescription = "مسح البحث"
            visibility = View.GONE
            setOnClickListener {
                UiKit.tapHaptic(it)
                searchInput.setText("")
            }
        }
        searchBox.addView(clearSearchBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        col.addView(searchBox)

        // Filter chips row: الكل · غير مقروءة · أكواد التحقق
        val chipsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), 0, dp(16), dp(8))
        }
        val filters = listOf(
            MessagesRepository.SmsFilter.ALL to "الكل",
            MessagesRepository.SmsFilter.UNREAD to "غير مقروءة",
            MessagesRepository.SmsFilter.OTP to "أكواد التحقق"
        )
        filters.forEach { (filter, label) ->
            val chip = TextView(activity).apply {
                text = label
                textSize = 12.5f
                typeface = UiKit.arabic(activity, bold = true)
                gravity = Gravity.CENTER
                minHeight = dp(38)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                isClickable = true
                isFocusable = true
                contentDescription = label
                UiMotion.pressFeedback(this)
                setOnClickListener {
                    UiKit.tapHaptic(it)
                    activeFilter = filter
                    updateFilterChipStyles()
                    applyFilterAndRender()
                }
            }
            filterChips[filter] = chip
            chipsRow.addView(
                chip,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
            )
        }
        col.addView(chipsRow)
        updateFilterChipStyles()

        // Threads list
        val listHost = FrameLayout(activity)
        threadsListView = ListView(activity).apply {
            divider = null
            dividerHeight = 0
            clipToPadding = false
            setPadding(dp(12), dp(2), dp(12), dp(92))
            adapter = threadAdapter
            setOnItemClickListener { _, _, position, _ ->
                displayedThreads.getOrNull(position)?.let { openConversation(it) }
            }
        }
        listHost.addView(
            threadsListView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // Empty / Permission state
        emptyStateContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(96))
            visibility = View.GONE
        }
        emptyStateContainer.addView(
            SettingsUi.iconBadge(
                activity,
                R.drawable.ic_message,
                color(R.color.accent),
                color(R.color.accent_container),
                56
            ),
            LinearLayout.LayoutParams(dp(56), dp(56))
        )
        emptyStateTitle = TextView(activity).apply {
            textSize = 16.5f
            typeface = UiKit.arabic(activity, bold = true)
            setTextColor(color(R.color.on_surface))
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(6))
        }
        emptyStateBody = TextView(activity).apply {
            textSize = 13.5f
            typeface = UiKit.arabic(activity, bold = false)
            setTextColor(color(R.color.on_surface_variant))
            gravity = Gravity.CENTER
        }
        emptyStateButton = Button(activity).apply {
            text = "السماح بقراءة الرسائل"
            textSize = 14f
            isAllCaps = false
            typeface = UiKit.arabic(activity, bold = true)
            setTextColor(color(R.color.on_call_action))
            background = UiKit.rippleRect(
                activity,
                color(R.color.accent),
                24f,
                0x33FFFFFF
            )
            minHeight = dp(48)
            setPadding(dp(24), dp(10), dp(24), dp(10))
            setOnClickListener {
                UiKit.tapHaptic(it)
                onRequestReadPermission()
            }
        }
        emptyStateContainer.addView(emptyStateTitle)
        emptyStateContainer.addView(emptyStateBody)
        emptyStateContainer.addView(
            emptyStateButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(18) }
        )
        listHost.addView(
            emptyStateContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        col.addView(
            listHost,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        inboxContainer.addView(
            col,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // Google Messages-style Compose pill FAB
        composeFab = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER
            elevation = dp(6).toFloat()
            isClickable = true
            isFocusable = true
            contentDescription = "رسالة جديدة"
            background = UiKit.gradientRippleRect(
                activity,
                color(R.color.accent),
                color(R.color.accent),
                20f,
                0x33FFFFFF
            )
            setPadding(dp(18), dp(12), dp(18), dp(12))
            minimumHeight = dp(52)
            UiMotion.pressFeedback(this)
            addView(
                ImageView(activity).apply {
                    setImageDrawable(UiKit.tintedIcon(activity, R.drawable.ic_edit, color(R.color.on_call_action), 20))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) }
            )
            addView(TextView(activity).apply {
                text = "رسالة جديدة"
                textSize = 14f
                typeface = UiKit.arabic(activity, bold = true)
                setTextColor(color(R.color.on_call_action))
            })
            setOnClickListener {
                UiKit.tapHaptic(it)
                showComposeDialog()
            }
        }
        inboxContainer.addView(
            composeFab,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.START
                marginStart = dp(18)
                bottomMargin = dp(18)
            }
        )
    }

    private fun buildChatView() {
        // Header bar
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(color(R.color.surface_elevated))
            elevation = dp(2).toFloat()
            setPadding(dp(6), dp(8), dp(8), dp(8))
        }
        val backBtn = ImageButton(activity).apply {
            setImageDrawable(UiKit.tintedIcon(activity, R.drawable.ic_back_rtl, color(R.color.on_surface), 22))
            background = UiKit.rippleOval(activity, Color.TRANSPARENT, color(R.color.neutral_ripple))
            contentDescription = "العودة لقائمة الرسائل"
            setOnClickListener {
                UiKit.tapHaptic(it)
                closeConversation()
            }
        }
        header.addView(backBtn, LinearLayout.LayoutParams(dp(48), dp(48)))

        chatAvatarBg = FrameLayout(activity)
        chatAvatarInitial = TextView(activity).apply {
            textSize = 16f
            typeface = UiKit.arabic(activity, bold = true)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        chatAvatarImage = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        chatAvatarBg.addView(chatAvatarInitial, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        chatAvatarBg.addView(chatAvatarImage, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        header.addView(chatAvatarBg, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(10) })

        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        chatTitle = TextView(activity).apply {
            textSize = 15.5f
            typeface = UiKit.arabic(activity, bold = true)
            setTextColor(color(R.color.on_surface))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        chatSubtitle = TextView(activity).apply {
            textSize = 12f
            typeface = UiKit.numeric(activity, bold = false)
            setTextColor(color(R.color.on_surface_variant))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleCol.addView(chatTitle)
        titleCol.addView(chatSubtitle)
        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val callBtn = ImageButton(activity).apply {
            setImageDrawable(UiKit.tintedIcon(activity, R.drawable.ic_phone, color(R.color.accent), 22))
            background = UiKit.rippleOval(activity, color(R.color.accent_container), color(R.color.accent_ripple))
            contentDescription = "اتصال بالمرسل"
            setOnClickListener {
                UiKit.tapHaptic(it)
                val target = openThread?.address.orEmpty()
                if (target.any { ch -> ch.isDigit() }) {
                    onCallNumber(target)
                } else {
                    onFeedback("هذا المرسل نصي ولا يدعم الاتصال الهاتفي.")
                }
            }
        }
        header.addView(callBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        chatContainer.addView(header)
        chatContainer.addView(
            View(activity).apply { setBackgroundColor(color(R.color.stroke_subtle)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
        )

        // Messages list
        chatListView = ListView(activity).apply {
            divider = null
            dividerHeight = 0
            isStackFromBottom = true
            transcriptMode = ListView.TRANSCRIPT_MODE_NORMAL
            clipToPadding = false
            setPadding(dp(12), dp(12), dp(12), dp(12))
            adapter = messageAdapter
        }
        chatContainer.addView(
            chatListView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        // Bottom composer bar
        val composerWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.BOTTOM
            setBackgroundColor(color(R.color.surface_elevated))
            elevation = dp(4).toFloat()
            setPadding(dp(10), dp(8), dp(10), dp(10))
        }
        composerInput = EditText(activity).apply {
            hint = "اكتب رسالة نصية..."
            textSize = 14.5f
            typeface = UiKit.arabic(activity, bold = false)
            setTextColor(color(R.color.on_surface))
            setHintTextColor(color(R.color.on_surface_variant))
            maxLines = 4
            minHeight = dp(46)
            background = UiKit.rounded(
                activity,
                color(R.color.surface_variant),
                24f,
                color(R.color.stroke_subtle),
                1f
            )
            setPadding(dp(16), dp(10), dp(16), dp(10))
            contentDescription = "نص الرسالة"
        }
        composerWrap.addView(
            composerInput,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        )
        sendButton = ImageButton(activity).apply {
            setImageDrawable(UiKit.tintedIcon(activity, R.drawable.ic_message, color(R.color.on_call_action), 22))
            background = UiKit.rippleOval(activity, color(R.color.accent), 0x33FFFFFF)
            contentDescription = "إرسال الرسالة"
            setOnClickListener {
                UiKit.tapHaptic(it)
                val target = openThread?.address.orEmpty()
                val text = composerInput.text?.toString().orEmpty().trim()
                if (text.isEmpty()) {
                    onFeedback("اكتب نص الرسالة أولًا.")
                    return@setOnClickListener
                }
                attemptSend(target, text)
            }
        }
        composerWrap.addView(sendButton, LinearLayout.LayoutParams(dp(48), dp(48)))
        chatContainer.addView(
            View(activity).apply { setBackgroundColor(color(R.color.stroke_subtle)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
        )
        chatContainer.addView(composerWrap)
    }

    private fun showPermissionState() {
        threadsListView.visibility = View.GONE
        emptyStateContainer.visibility = View.VISIBLE
        emptyStateTitle.text = "الرسائل النصية (SMS)"
        emptyStateBody.text = "اعرض كل الرسائل الواردة وأكواد التحقق وأرسل الردود مباشرة — بدون إنترنت وبخصوصية كاملة على جهازك."
        emptyStateButton.visibility = View.VISIBLE
        composeFab.visibility = View.GONE
    }

    private fun loadThreads(quiet: Boolean) {
        if (!MessagesRepository.hasReadPermission(activity)) {
            showPermissionState()
            return
        }
        bgExecutor.execute {
            val loaded = MessagesRepository.loadThreads(activity)
            mainHandler.post {
                allThreads = loaded
                val unreadTotal = loaded.sumOf { it.unreadCount }
                onUnreadCountChanged(unreadTotal)
                applyFilterAndRender(quiet = quiet)
            }
        }
    }

    private fun applyFilterAndRender(quiet: Boolean = false) {
        if (!MessagesRepository.hasReadPermission(activity)) {
            showPermissionState()
            return
        }
        composeFab.visibility = View.VISIBLE
        displayedThreads = MessagesRepository.filterThreads(allThreads, searchQuery, activeFilter)
        threadAdapter.notifyDataSetChanged()
        if (displayedThreads.isEmpty()) {
            threadsListView.visibility = View.GONE
            emptyStateContainer.visibility = View.VISIBLE
            emptyStateButton.visibility = View.GONE
            emptyStateTitle.text = when (activeFilter) {
                MessagesRepository.SmsFilter.UNREAD -> "لا توجد رسائل غير مقروءة"
                MessagesRepository.SmsFilter.OTP -> "لا توجد أكواد تحقق حاليًا"
                MessagesRepository.SmsFilter.ALL -> if (searchQuery.isNotBlank()) "لا توجد نتائج مطابقة" else "صندوق الوارد فارغ"
            }
            emptyStateBody.text = if (quiet) "" else "أي رسالة SMS تصل لهاتفك ستظهر هنا فورًا."
        } else {
            emptyStateContainer.visibility = View.GONE
            threadsListView.visibility = View.VISIBLE
        }
        updateFilterChipStyles()
    }

    private fun updateFilterChipStyles() {
        val unreadCount = allThreads.count { it.unreadCount > 0 }
        val otpCount = allThreads.count { it.otpCode != null || MessagesRepository.isOtpMessage(it.snippet) }
        filterChips.forEach { (filter, chip) ->
            val selected = filter == activeFilter
            chip.text = when (filter) {
                MessagesRepository.SmsFilter.ALL -> "الكل"
                MessagesRepository.SmsFilter.UNREAD -> if (unreadCount > 0) "غير مقروءة ($unreadCount)" else "غير مقروءة"
                MessagesRepository.SmsFilter.OTP -> if (otpCount > 0) "أكواد التحقق ($otpCount)" else "أكواد التحقق"
            }
            chip.setTextColor(color(if (selected) R.color.accent else R.color.on_surface_variant))
            chip.background = UiKit.rounded(
                activity,
                color(if (selected) R.color.accent_container else R.color.surface_elevated),
                20f,
                color(if (selected) R.color.accent else R.color.stroke_subtle),
                1f
            )
        }
    }

    private fun openConversation(thread: MessagesRepository.SmsThread) {
        openThread = thread
        inboxContainer.visibility = View.GONE
        chatContainer.visibility = View.VISIBLE
        UiMotion.enterPanel(chatContainer, fromStart = false)

        chatTitle.text = thread.displayName
        val showSub = thread.displayName != thread.address
        chatSubtitle.text = if (showSub) thread.address else ""
        chatSubtitle.visibility = if (showSub) View.VISIBLE else View.GONE
        UiKit.applyAvatarGradient(chatAvatarBg, thread.displayName)
        chatAvatarInitial.text = UiKit.avatarInitial(thread.displayName)
        UiKit.loadPhoto(activity, thread.photoUri, chatAvatarImage, chatAvatarInitial)

        loadMessages(thread)
    }

    private fun closeConversation() {
        openThread = null
        chatContainer.visibility = View.GONE
        inboxContainer.visibility = View.VISIBLE
        composerInput.setText("")
        loadThreads(quiet = true)
    }

    private fun loadMessages(thread: MessagesRepository.SmsThread) {
        if (!MessagesRepository.hasReadPermission(activity)) return
        bgExecutor.execute {
            val msgs = MessagesRepository.loadMessages(activity, thread.threadId, thread.address)
            mainHandler.post {
                if (openThread?.address != thread.address && openThread?.threadId != thread.threadId) return@post
                currentMessages = msgs
                messageAdapter.notifyDataSetChanged()
                if (msgs.isNotEmpty()) {
                    chatListView.setSelection(msgs.lastIndex)
                }
            }
        }
    }

    private fun attemptSend(recipient: String, body: String) {
        val cleanRecipient = MessagesRepository.sanitizeSmsRecipient(recipient)
        if (cleanRecipient.isEmpty()) {
            onFeedback("رقم مستلم غير صالح.")
            return
        }
        if (!MessagesRepository.hasSendPermission(activity)) {
            pendingSend = cleanRecipient to body
            onRequestSendPermission()
            return
        }
        executeSend(cleanRecipient, body)
    }

    private fun executeSend(recipient: String, body: String) {
        sendButton.isEnabled = false
        bgExecutor.execute {
            val result = MessagesRepository.sendSms(activity, recipient, body)
            mainHandler.post {
                sendButton.isEnabled = true
                result.onSuccess {
                    composerInput.setText("")
                    val now = System.currentTimeMillis()
                    currentMessages = currentMessages + MessagesRepository.SmsMessage(
                        id = -now,
                        threadId = openThread?.threadId ?: -1L,
                        address = recipient,
                        body = body,
                        dateMillis = now,
                        isIncoming = false,
                        isRead = true
                    )
                    messageAdapter.notifyDataSetChanged()
                    if (currentMessages.isNotEmpty()) {
                        chatListView.setSelection(currentMessages.lastIndex)
                    }
                    onFeedback("تم إرسال الرسالة.")
                    mainHandler.postDelayed({
                        openThread?.let { loadMessages(it) }
                        loadThreads(quiet = true)
                    }, 900L)
                }.onFailure { err ->
                    onFeedback(err.message ?: "تعذّر إرسال الرسالة.")
                }
            }
        }
    }

    private fun showComposeDialog() {
        val input = EditText(activity).apply {
            hint = "اكتب رقم الهاتف (مثال: 010xxxxxxxx)"
            inputType = InputType.TYPE_CLASS_PHONE
            textSize = 15f
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            textDirection = View.TEXT_DIRECTION_LTR
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        AlertDialog.Builder(activity)
            .setTitle("رسالة جديدة")
            .setView(input)
            .setPositiveButton("فتح المحادثة") { _, _ ->
                val raw = input.text?.toString().orEmpty()
                openConversationForAddress(raw)
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun color(resId: Int): Int = UiKit.themedColor(activity, resId)
    private fun dp(v: Int): Int = UiKit.dp(activity, v)

    // ------------------------------------------------------------------
    // Inbox thread row adapter
    // ------------------------------------------------------------------
    private inner class ThreadListAdapter : BaseAdapter() {
        override fun getCount(): Int = displayedThreads.size
        override fun getItem(position: Int): Any = displayedThreads[position]
        override fun getItemId(position: Int): Long = displayedThreads[position].threadId

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val thread = displayedThreads[position]
            val holder: Holder
            val row: LinearLayout
            if (convertView == null) {
                row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(76)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                val avatarWrap = FrameLayout(activity)
                val initial = TextView(activity).apply {
                    textSize = 17f
                    typeface = UiKit.arabic(activity, bold = true)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                }
                val photo = ImageView(activity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    visibility = View.GONE
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                avatarWrap.addView(initial, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                avatarWrap.addView(photo, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                row.addView(avatarWrap, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(12) })

                val middle = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                }
                val topLine = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val title = TextView(activity).apply {
                    textSize = 15f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                val time = TextView(activity).apply {
                    textSize = 11.5f
                    typeface = UiKit.arabic(activity, bold = false)
                }
                topLine.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                topLine.addView(time, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
                middle.addView(topLine)

                val bottomLine = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(3), 0, 0)
                }
                val snippet = TextView(activity).apply {
                    textSize = 13f
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }
                val unreadBadge = TextView(activity).apply {
                    textSize = 11f
                    typeface = UiKit.numeric(activity, bold = true)
                    setTextColor(color(R.color.on_call_action))
                    gravity = Gravity.CENTER
                    minWidth = dp(22)
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                    background = UiKit.rounded(activity, color(R.color.accent), 99f)
                    visibility = View.GONE
                }
                bottomLine.addView(snippet, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                bottomLine.addView(unreadBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(22)).apply { marginStart = dp(8) })
                middle.addView(bottomLine)

                val otpPill = TextView(activity).apply {
                    textSize = 11.5f
                    typeface = UiKit.arabic(activity, bold = true)
                    setTextColor(color(R.color.accent))
                    background = UiKit.rippleRect(
                        activity,
                        color(R.color.accent_container),
                        16f,
                        color(R.color.accent_ripple)
                    )
                    setPadding(dp(12), dp(5), dp(12), dp(5))
                    visibility = View.GONE
                    isClickable = true
                    isFocusable = true
                }
                middle.addView(
                    otpPill,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                )

                row.addView(middle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                holder = Holder(avatarWrap, initial, photo, title, time, snippet, unreadBadge, otpPill)
                row.tag = holder
            } else {
                row = convertView as LinearLayout
                holder = row.tag as Holder
            }

            val unread = thread.unreadCount > 0
            row.background = UiKit.rippleRect(
                activity,
                if (unread) color(R.color.surface_elevated) else Color.TRANSPARENT,
                18f,
                color(R.color.neutral_ripple),
                if (unread) color(R.color.accent) else null,
                1f
            )
            UiKit.applyAvatarGradient(holder.avatarWrap, thread.displayName)
            holder.initial.text = UiKit.avatarInitial(thread.displayName)
            UiKit.loadPhoto(activity, thread.photoUri, holder.photo, holder.initial)

            holder.title.text = thread.displayName
            holder.title.typeface = UiKit.arabic(activity, bold = true)
            holder.title.setTextColor(color(R.color.on_surface))

            holder.time.text = if (thread.dateMillis > 0L) UiKit.relativeTimeLabel(thread.dateMillis) else ""
            holder.time.setTextColor(color(if (unread) R.color.accent else R.color.on_surface_variant))

            holder.snippet.text = if (thread.isIncoming) thread.snippet else "أنت: ${thread.snippet}"
            holder.snippet.typeface = UiKit.arabic(activity, bold = unread)
            holder.snippet.setTextColor(color(if (unread) R.color.on_surface else R.color.on_surface_variant))

            if (unread) {
                holder.unreadBadge.visibility = View.VISIBLE
                holder.unreadBadge.text = if (thread.unreadCount > 99) "99+" else thread.unreadCount.toString()
            } else {
                holder.unreadBadge.visibility = View.GONE
            }

            val code = thread.otpCode
            if (code != null) {
                holder.otpPill.visibility = View.VISIBLE
                holder.otpPill.text = "نسخ الكود: $code"
                holder.otpPill.setOnClickListener {
                    UiKit.tapHaptic(it)
                    SettingsUi.copyText(activity, "OTP", code)
                    onFeedback("تم نسخ كود التحقق: $code")
                }
            } else {
                holder.otpPill.visibility = View.GONE
            }

            return row
        }

        private inner class Holder(
            val avatarWrap: FrameLayout,
            val initial: TextView,
            val photo: ImageView,
            val title: TextView,
            val time: TextView,
            val snippet: TextView,
            val unreadBadge: TextView,
            val otpPill: TextView
        )
    }

    // ------------------------------------------------------------------
    // Chat bubble adapter (Google Messages style)
    // ------------------------------------------------------------------
    private inner class MessageBubbleAdapter : BaseAdapter() {
        override fun getCount(): Int = currentMessages.size
        override fun getItem(position: Int): Any = currentMessages[position]
        override fun getItemId(position: Int): Long = currentMessages[position].id

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val msg = currentMessages[position]
            val wrapper = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                gravity = if (msg.isIncoming) Gravity.START else Gravity.END
                setPadding(0, dp(4), 0, dp(4))
            }
            val bubble = TextView(activity).apply {
                text = msg.body
                textSize = 14.5f
                typeface = UiKit.arabic(activity, bold = false)
                setTextColor(color(if (msg.isIncoming) R.color.on_surface else R.color.on_call_action))
                setLineSpacing(dp(2).toFloat(), 1.05f)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                val radiusLarge = UiKit.dpF(activity, 20f)
                val radiusSmall = UiKit.dpF(activity, 6f)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(color(if (msg.isIncoming) R.color.surface_elevated else R.color.accent))
                    if (msg.isIncoming) {
                        setStroke(dp(1).coerceAtLeast(1), color(R.color.stroke_subtle))
                        cornerRadii = floatArrayOf(
                            radiusLarge, radiusLarge,
                            radiusSmall, radiusSmall,
                            radiusLarge, radiusLarge,
                            radiusLarge, radiusLarge
                        )
                    } else {
                        cornerRadii = floatArrayOf(
                            radiusSmall, radiusSmall,
                            radiusLarge, radiusLarge,
                            radiusLarge, radiusLarge,
                            radiusLarge, radiusLarge
                        )
                    }
                }
                setOnLongClickListener {
                    UiKit.tapHaptic(it)
                    SettingsUi.copyText(activity, "SMS", msg.body)
                    onFeedback("تم نسخ نص الرسالة.")
                    true
                }
            }
            wrapper.addView(
                bubble,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (msg.isIncoming) marginEnd = dp(48) else marginStart = dp(48)
                }
            )

            val code = msg.otpCode
            if (code != null) {
                val copyBtn = TextView(activity).apply {
                    text = "نسخ الكود: $code"
                    textSize = 12f
                    typeface = UiKit.arabic(activity, bold = true)
                    setTextColor(color(R.color.accent))
                    background = UiKit.rippleRect(activity, color(R.color.accent_container), 18f, color(R.color.accent_ripple))
                    setPadding(dp(14), dp(7), dp(14), dp(7))
                    minHeight = dp(40)
                    gravity = Gravity.CENTER
                    setOnClickListener {
                        UiKit.tapHaptic(it)
                        SettingsUi.copyText(activity, "OTP", code)
                        onFeedback("تم نسخ كود التحقق: $code")
                    }
                }
                wrapper.addView(
                    copyBtn,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(4) }
                )
            }

            wrapper.addView(
                TextView(activity).apply {
                    text = if (msg.dateMillis > 0L) UiKit.relativeTimeLabel(msg.dateMillis) else ""
                    textSize = 10.5f
                    typeface = UiKit.arabic(activity, bold = false)
                    setTextColor(color(R.color.on_surface_variant))
                    setPadding(dp(6), dp(2), dp(6), 0)
                }
            )
            return wrapper
        }
    }
}
