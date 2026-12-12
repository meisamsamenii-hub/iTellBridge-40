package com.bridge.itell

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs

/**
 * Samen Pro v5.3 - Native-Style SMS UI Manager
 * Fixes:
 * 1. Keyboard never closes when delivery ticks or incoming SMS arrive (composer is decoupled from message list).
 * 2. Sent/Delivered ticks (✓ / ✓✓) are persisted in SharedPreferences and matched by fuzzy key (phone + body),
 *    so they NEVER disappear after SMS_LIST sync or app restart.
 * 3. Modern Samsung/Android Messages look: grouped threads, avatars, bubble chat, OTP copy chip, fixed composer.
 */
class SmsUiManager(
    private val context: Context,
    private val isDark: Boolean = true,
    private val onSendSms: (to: String, body: String, simSlot: Int) -> Unit,
    private val onDial: (number: String) -> Unit,
    private val onDeleteSms: (address: String, timestamp: Long, body: String) -> Unit,
    private val onDeleteThread: (address: String, messages: List<SmsModel>) -> Unit = { _, _ -> },
    private val onBulkDeleteThreads: (threads: Map<String, List<SmsModel>>, deleteAll: Boolean) -> Unit = { _, _ -> },
    private val onRequestSync: () -> Unit,
    private val resolveContactName: (String) -> String?,
    private val getUnreadCount: (String) -> Int = { 0 },
    private val onThreadOpened: (String) -> Unit = {},
    private val searchContacts: (String) -> List<Pair<String, String>> = { emptyList() }
) {

    data class SmsModel(
        val address: String,
        val body: String,
        val timestamp: Long,
        val outgoing: Boolean,
        var status: String = "" // SENDING, SENT, DELIVERED, FAILED
    )

    private val prefs = context.getSharedPreferences("samen_sms_status_v53", Context.MODE_PRIVATE)
    private val allMessages = mutableListOf<SmsModel>()
    private val tickViewsByKey = mutableMapOf<String, TextView>()
    private val tickViewsByTs = mutableMapOf<Long, TextView>()

    private var activeChatAddress: String? = null
    private var selectedSimSlot: Int = -1
    private var searchQuery: String = ""
    private var smsFilterMode: Int = 0 // 0=All, 1=Bank/OTP, 2=Personal

    // انتخاب چندتایی: گفت‌وگوها (لیست اصلی) و پیام‌ها (داخل چت)
    private var threadSelMode = false
    private val selectedThreads = linkedSetOf<String>()
    private var threadSelBar: LinearLayout? = null
    private var threadSelCount: TextView? = null

    private var msgSelMode = false
    private val selectedMsgKeys = linkedSetOf<String>()
    private var msgSelBar: LinearLayout? = null
    private var msgSelCount: TextView? = null

    // Persistent root containers (never rebuilt while typing!)
    private lateinit var rootContainer: FrameLayout
    private lateinit var threadsPage: LinearLayout
    private lateinit var threadsListContainer: LinearLayout

    private lateinit var chatPage: LinearLayout
    private lateinit var chatHeaderTitle: TextView
    private lateinit var chatHeaderSub: TextView
    private lateinit var chatScrollView: ScrollView
    private lateinit var chatMessagesContainer: LinearLayout
    private lateinit var chatInputEdit: EditText
    private lateinit var simChipBtn: TextView

    // Theme Palette (Dark Navy Pro)
    private val colBg = Color.TRANSPARENT
    private val colCard = if (isDark) SamenGlass.CARD else ThemeManager.Light.CARD
    private val colIncomingBubble = if (isDark) SamenGlass.CARD_HIGH else ThemeManager.Light.CARD_HIGH
    private val colOutgoingBubble = if (isDark) SamenGlass.ACCENT_DEEP else ThemeManager.Light.ACCENT_DEEP
    private val colAccent = if (isDark) SamenGlass.ACCENT else ThemeManager.Light.ACCENT
    private val colGreen = if (isDark) SamenGlass.SUCCESS else ThemeManager.Light.SUCCESS
    private val colRed = if (isDark) SamenGlass.DANGER else ThemeManager.Light.DANGER
    private val colMuted = if (isDark) Color.parseColor("#94A3B8") else ThemeManager.Light.TEXT_MUTED

    fun buildRootView(): View {
        rootContainer = FrameLayout(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(colBg)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        threadsPage = buildThreadsPage()
        chatPage = buildChatPage().apply { visibility = View.GONE }

        rootContainer.addView(threadsPage)
        rootContainer.addView(chatPage)
        return rootContainer
    }

    // ==================== 1. THREADS LIST PAGE ====================
    private fun buildThreadsPage(): LinearLayout {
        val page = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        // Top Bar: Title + Sync + New SMS
        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(10))
        }

        val title = TextView(context).apply {
            text = "پیامک‌ها"
            textSize = 22f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val bulkDelBtn = TextView(context).apply {
            text = "🗑"
            textSize = 17f
            setTextColor(colRed)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setOnClickListener { showBulkDeleteThreadsDialog() }
        }
        val syncBtn = TextView(context).apply {
            text = "🔄"
            textSize = 17f
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setOnClickListener { onRequestSync() }
        }

        val newMsgBtn = TextView(context).apply {
            text = "＋ پیام جدید"
            textSize = 13f
            setTextColor(Color.BLACK)
            setTypeface(null, Typeface.BOLD)
            background = SamenGlass.accentFill(context, 18)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { showNewMessageDialog() }
        }

        val bulkSmsBtn = TextView(context).apply {
            text = "👥 گروهی"
            textSize = 12f
            setTextColor(colAccent)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setOnClickListener { showBulkSmsDialog() }
        }

        topBar.addView(title)
        topBar.addView(bulkSmsBtn)
        topBar.addView(bulkDelBtn)
        topBar.addView(syncBtn)
        topBar.addView(newMsgBtn)
        page.addView(topBar)
        page.addView(buildThreadSelBar())

        // Search Box
        val searchBox = EditText(context).apply {
            hint = "جستجو در مخاطبین یا متن پیامک..."
            setHintTextColor(colMuted)
            setTextColor(Color.WHITE)
            textSize = 14f
            isSingleLine = true
            background = roundedBg(colCard, 16)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(14), 0, dp(14), dp(10)) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString()?.trim() ?: ""
                    renderThreadsList()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        page.addView(searchBox)

        // Smart Filter Chips: همه / بانکی و رمز / شخصی
        val filterBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), 0, dp(14), dp(8))
        }
        val filterSpecs = listOf(
            Pair(0, "همه پیام‌ها"),
            Pair(1, "🏦 بانکی و رمز"),
            Pair(2, "👤 شخصی")
        )
        val filterViews = mutableListOf<TextView>()
        fun updateSmsFilterChips() {
            filterViews.forEachIndexed { idx, tv ->
                val active = (smsFilterMode == idx)
                tv.background = if (active) SamenGlass.accentFill(context, 14) else roundedBg(colCard, 14)
                tv.setTextColor(if (active) Color.WHITE else SamenGlass.TEXT_MUTED)
                tv.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
        }
        for ((mode, label) in filterSpecs) {
            val chip = TextView(context).apply {
                text = label
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (mode < 2) marginEnd = dp(6)
                }
                setOnClickListener {
                    smsFilterMode = mode
                    updateSmsFilterChips()
                    renderThreadsList()
                }
            }
            filterViews.add(chip)
            filterBar.addView(chip)
        }
        updateSmsFilterChips()
        page.addView(filterBar)

        // Scrollable Threads Container
        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        threadsListContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(20))
        }
        scroll.addView(threadsListContainer)
        page.addView(scroll)

        return page
    }

    // ==================== 2. BUBBLE CHAT PAGE (FIXED COMPOSER) ====================
    private fun buildChatPage(): LinearLayout {
        val page = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(colBg)
        }

        // Chat Header
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = SamenGlass.glass(context, 18, 0x14FFFFFF, 0x08FFFFFF)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        val backBtn = TextView(context).apply {
            text = "→"
            textSize = 22f
            setTextColor(colAccent)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener { closeActiveChat() }
        }

        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(8), 0, dp(8), 0)
            }
        }
        chatHeaderTitle = TextView(context).apply {
            textSize = 16f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        chatHeaderSub = TextView(context).apply {
            textSize = 12f
            setTextColor(colMuted)
            textDirection = View.TEXT_DIRECTION_LTR
            gravity = Gravity.LEFT
        }
        titleCol.addView(chatHeaderTitle)
        titleCol.addView(chatHeaderSub)

        val delChatBtn = TextView(context).apply {
            text = "🗑"
            textSize = 18f
            background = roundedBg(Color.parseColor("#F43F5E26"), 18)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            setOnClickListener {
                val target = activeChatAddress ?: return@setOnClickListener
                confirmDeleteThread(target)
            }
        }

        val callBtn = TextView(context).apply {
            text = "📞"
            textSize = 19f
            background = roundedBg(Color.parseColor("#10B98133"), 18)
            setPadding(dp(11), dp(8), dp(11), dp(8))
            setOnClickListener { activeChatAddress?.let { onDial(it) } }
        }

        header.addView(backBtn)
        header.addView(titleCol)
        header.addView(delChatBtn)
        header.addView(callBtn)
        page.addView(header)
        page.addView(buildMsgSelBar())

        // Messages ScrollView (ONLY this inner container updates — composer stays untouched!)
        chatScrollView = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            isFillViewport = true
        }
        chatMessagesContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        chatScrollView.addView(chatMessagesContainer)
        page.addView(chatScrollView)

        // Quick Reply Templates Bar (1-tap insert or instant send)
        val quickRepliesScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        val quickRepliesRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val prefsTpl = context.getSharedPreferences("itell_sms_templates_v1", Context.MODE_PRIVATE)
        val defaultTemplates = listOf(
            "در حال رانندگی هستم، بعداً تماس می‌گیرم.",
            "الان جلسه هستم، لطفاً پیامک بدهید.",
            "باشه، ممنون از اطلاع‌رسانی شما.",
            "شماره کارت یا اطلاعات را پیامک کنید."
        )
        fun rebuildTemplatesBar() {
            quickRepliesRow.removeAllViews()
            val customRaw = prefsTpl.getString("custom_list", "") ?: ""
            val customItems = if (customRaw.isBlank()) emptyList() else customRaw.split("||").filter { it.isNotBlank() }
            val allTemplates = customItems + defaultTemplates
            for (tpl in allTemplates) {
                val chip = TextView(context).apply {
                    text = "⚡ $tpl"
                    textSize = 11.5f
                    setTextColor(Color.parseColor("#E0F2FE"))
                    background = roundedBg(Color.parseColor("#1E293B"), 14)
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(6) }
                    setOnClickListener {
                        if (::chatInputEdit.isInitialized) {
                            val cur = chatInputEdit.text.toString()
                            chatInputEdit.setText(if (cur.isBlank()) tpl else "$cur $tpl")
                            chatInputEdit.setSelection(chatInputEdit.text.length)
                        }
                    }
                }
                quickRepliesRow.addView(chip)
            }
            val addTplBtn = TextView(context).apply {
                text = "＋ قالب جدید"
                textSize = 11.5f
                setTextColor(Color.BLACK)
                setTypeface(null, Typeface.BOLD)
                background = roundedBg(colAccent, 14)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                setOnClickListener {
                    val et = EditText(context).apply { hint = "متن پیامک آماده دلخواه شما..." }
                    android.app.AlertDialog.Builder(context)
                        .setTitle("افزودن قالب پیامک آماده")
                        .setView(et)
                        .setPositiveButton("ذخیره") { _, _ ->
                            val txt = et.text.toString().trim()
                            if (txt.isNotEmpty()) {
                                val updated = (listOf(txt) + customItems).distinct().take(10)
                                prefsTpl.edit().putString("custom_list", updated.joinToString("||")).apply()
                                rebuildTemplatesBar()
                            }
                        }
                        .setNegativeButton("انصراف", null)
                        .show()
                }
            }
            quickRepliesRow.addView(addTplBtn)
        }
        rebuildTemplatesBar()
        quickRepliesScroll.addView(quickRepliesRow)
        page.addView(quickRepliesScroll)

        // Fixed Bottom Composer Bar (NEVER destroyed while typing -> Keyboard stays open!)
        val composer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = SamenGlass.glassPanel(context, 24)
            setPadding(dp(10), dp(8), dp(10), dp(10))
        }

        simChipBtn = TextView(context).apply {
            text = "SIM"
            textSize = 11f
            setTextColor(colAccent)
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(Color.parseColor("#0B1120"), 14)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setOnClickListener {
                selectedSimSlot = when (selectedSimSlot) {
                    -1 -> 0
                    0 -> 1
                    else -> -1
                }
                text = when (selectedSimSlot) {
                    0 -> "SIM 1"
                    1 -> "SIM 2"
                    else -> "خودکار"
                }
            }
        }

        chatInputEdit = EditText(context).apply {
            hint = "پیامک بنویسید..."
            setHintTextColor(colMuted)
            setTextColor(Color.WHITE)
            textSize = 15f
            maxLines = 4
            background = roundedBg(colBg, 20)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(8), 0, dp(8), 0)
            }
        }

        val sendBtn = TextView(context).apply {
            text = "➤"
            textSize = 18f
            setTextColor(Color.BLACK)
            gravity = Gravity.CENTER
            background = roundedBg(colAccent, 24)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            setOnClickListener {
                val target = activeChatAddress ?: return@setOnClickListener
                val body = chatInputEdit.text.toString().trim()
                if (body.isNotEmpty()) {
                    chatInputEdit.setText("")
                    val now = System.currentTimeMillis()
                    val localMsg = SmsModel(target, body, now, outgoing = true, status = "SENDING")
                    saveStatusPersistent(target, body, now, "SENDING")
                    allMessages.add(0, localMsg)
                    appendBubbleToChat(localMsg)
                    scrollChatToBottom()
                    onSendSms(target, body, selectedSimSlot)
                }
            }
        }

        composer.addView(simChipBtn)
        composer.addView(chatInputEdit)
        composer.addView(sendBtn)
        page.addView(composer)

        return page
    }

    // ==================== 3. DATA UPDATES (ZERO KEYBOARD INTERRUPTION) ====================
    fun onSmsListReceived(items: List<SmsModel>) {
        allMessages.clear()
        for (m in items) {
            val resolvedStatus = if (m.outgoing) {
                loadPersistentStatus(m.address, m.body, m.timestamp).ifEmpty { "SENT" }
            } else ""
            allMessages.add(m.copy(status = resolvedStatus))
        }
        if (activeChatAddress == null) {
            renderThreadsList()
        } else {
            // Only refresh message list container; NEVER touch chatInputEdit!
            renderActiveChatMessages(scrollToBottom = false)
        }
    }

    fun onNewIncomingSms(sender: String, body: String, timestamp: Long) {
        val msg = SmsModel(sender, body, timestamp, outgoing = false, status = "")
        allMessages.add(0, msg)
        val active = activeChatAddress
        if (active != null && normalizePhone(active) == normalizePhone(sender)) {
            appendBubbleToChat(msg)
            scrollChatToBottom()
        } else if (active == null) {
            renderThreadsList()
        }
    }

    /**
     * Updates ONLY the tick TextView in-place — 100% immune to keyboard dismissal!
     */
    fun onSmsStatusUpdated(msgId: Long, status: String, address: String = "", body: String = "") {
        // 1. Persist forever so SMS_LIST sync won't wipe it out
        if (address.isNotEmpty() && body.isNotEmpty()) {
            saveStatusPersistent(address, body, msgId, status)
        } else {
            prefs.edit().putString("ts_$msgId", status).apply()
        }

        // 2. Update in-memory model
        val match = allMessages.firstOrNull {
            it.outgoing && (abs(it.timestamp - msgId) < 15_000 ||
                    (address.isNotEmpty() && normalizePhone(it.address) == normalizePhone(address) && it.body.trim() == body.trim()))
        }
        if (match != null) {
            match.status = status
            saveStatusPersistent(match.address, match.body, match.timestamp, status)
            val key = fuzzyKey(match.address, match.body)
            tickViewsByKey[key]?.let { applyTickStyle(it, status) }
            tickViewsByTs[match.timestamp]?.let { applyTickStyle(it, status) }
        }
        tickViewsByTs[msgId]?.let { applyTickStyle(it, status) }

        if (activeChatAddress == null) {
            renderThreadsList()
        }
    }

    fun refreshThreads() {
        if (activeChatAddress == null && ::threadsListContainer.isInitialized) {
            renderThreadsList()
        }
    }

    fun handleBackPress(): Boolean {
        if (msgSelMode) {
            exitMsgSel()
            return true
        }
        if (threadSelMode) {
            exitThreadSel()
            return true
        }
        if (activeChatAddress != null) {
            closeActiveChat()
            return true
        }
        return false
    }

    // ==================== 4. RENDERING ====================
    private fun renderThreadsList() {
        threadsListContainer.removeAllViews()
        val grouped = allMessages.groupBy { normalizePhone(it.address) }
            .mapNotNull { (_, msgs) -> msgs.maxByOrNull { it.timestamp } }
            .sortedByDescending { it.timestamp }
            .filter { m ->
                val isBankOrService = m.address.any { it.isLetter() } ||
                        m.address.startsWith("98") && m.address.length <= 8 ||
                        m.address.length <= 7 ||
                        m.body.contains("بانک") || m.body.contains("رمز") || m.body.contains("واریز") || m.body.contains("برداشت")
                val modeOk = when (smsFilterMode) {
                    1 -> isBankOrService
                    2 -> !isBankOrService
                    else -> true
                }
                if (!modeOk) false
                else if (searchQuery.isEmpty()) true
                else {
                    val name = resolveContactName(m.address) ?: ""
                    name.contains(searchQuery, ignoreCase = true) ||
                            m.address.contains(searchQuery, ignoreCase = true) ||
                            m.body.contains(searchQuery, ignoreCase = true)
                }
            }

        if (grouped.isEmpty()) {
            val empty = TextView(context).apply {
                text = "پیامکی برای نمایش وجود ندارد"
                setTextColor(colMuted)
                gravity = Gravity.CENTER
                setPadding(0, dp(48), 0, 0)
            }
            threadsListContainer.addView(empty)
            return
        }

        for (latest in grouped) {
            val resolved = resolveContactName(latest.address)
            val displayName = resolved ?: "\u2066\u200E${latest.address.trim()}\u2069"
            val unreadCount = getUnreadCount(latest.address)
            val isSelThread = threadSelMode && selectedThreads.contains(normalizePhone(latest.address))
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (isSelThread) selectedBg(16) else if (unreadCount > 0) SamenGlass.tinted(context, colAccent, 16, 0x22) else SamenGlass.glass(context, 16)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener {
                    if (threadSelMode) toggleThread(latest.address) else openChat(latest.address)
                }
                setOnLongClickListener {
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    if (!threadSelMode) enterThreadSel(latest.address) else toggleThread(latest.address)
                    true
                }
            }

            // Avatar Circle
            val avatar = TextView(context).apply {
                text = if (isSelThread) "✓" else (displayName.firstOrNull()?.toString() ?: "#")
                textSize = 18f
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = roundedBg(if (isSelThread) colAccent else avatarColor(displayName), 24)
                layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
            }

            val midCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(12), 0, dp(12), 0)
                }
            }

            val topLine = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val isPhoneTitle = (resolved == null)
            val nameTv = TextView(context).apply {
                text = displayName
                textSize = 15f
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                textDirection = if (isPhoneTitle) View.TEXT_DIRECTION_LTR else View.TEXT_DIRECTION_ANY_RTL
                gravity = if (isPhoneTitle) Gravity.LEFT else Gravity.RIGHT
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val timeTv = TextView(context).apply {
                text = formatTime(latest.timestamp)
                textSize = 11f
                setTextColor(colMuted)
            }
            topLine.addView(nameTv)
            if (unreadCount > 0) {
                val badgeTv = TextView(context).apply {
                    text = "● $unreadCount جدید"
                    textSize = 10.5f
                    setTextColor(Color.BLACK)
                    setTypeface(null, Typeface.BOLD)
                    background = roundedBg(colGreen, 12)
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(6) }
                }
                topLine.addView(badgeTv)
            }
            topLine.addView(timeTv)

            val previewLine = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val bodyTv = TextView(context).apply {
                text = latest.body
                textSize = 13f
                setTextColor(colMuted)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            previewLine.addView(bodyTv)

            if (latest.outgoing) {
                val tick = TextView(context).apply { textSize = 12f }
                applyTickStyle(tick, latest.status.ifEmpty { "SENT" })
                previewLine.addView(tick)
            }

            midCol.addView(topLine)
            midCol.addView(previewLine)

            val delThreadBtn = TextView(context).apply {
                text = "🗑"
                textSize = 15f
                background = roundedBg(Color.parseColor("#F43F5E20"), 14)
                setPadding(dp(9), dp(7), dp(9), dp(7))
                setOnClickListener { confirmDeleteThread(latest.address) }
            }

            row.addView(avatar)
            row.addView(midCol)
            if (!threadSelMode) row.addView(delThreadBtn)
            threadsListContainer.addView(row)
        }
    }

    fun openChatWith(address: String) {
        if (::threadsPage.isInitialized && ::chatPage.isInitialized) {
            openChat(address)
        }
    }

    fun isChatOpenWith(address: String): Boolean {
        val active = activeChatAddress ?: return false
        return normalizePhone(active) == normalizePhone(address)
    }

    private fun openChat(address: String) {
        msgSelMode = false
        selectedMsgKeys.clear()
        updateMsgSelBar()
        activeChatAddress = address
        onThreadOpened(address)
        val name = resolveContactName(address)
        val ltrAddr = "\u2066\u200E${address.trim()}\u2069"
        chatHeaderTitle.text = name ?: ltrAddr
        chatHeaderTitle.textDirection = if (name != null) View.TEXT_DIRECTION_ANY_RTL else View.TEXT_DIRECTION_LTR
        chatHeaderSub.text = if (name != null) ltrAddr else "پیامک سیم‌کارت گوشی اول"
        chatHeaderSub.textDirection = if (name != null) View.TEXT_DIRECTION_LTR else View.TEXT_DIRECTION_ANY_RTL
        threadsPage.visibility = View.GONE
        chatPage.visibility = View.VISIBLE
        renderActiveChatMessages(scrollToBottom = true)
    }

    private fun closeActiveChat() {
        msgSelMode = false
        selectedMsgKeys.clear()
        updateMsgSelBar()
        activeChatAddress = null
        chatPage.visibility = View.GONE
        threadsPage.visibility = View.VISIBLE
        renderThreadsList()
    }

    private fun renderActiveChatMessages(scrollToBottom: Boolean) {
        val target = activeChatAddress ?: return
        val norm = normalizePhone(target)
        chatMessagesContainer.removeAllViews()
        tickViewsByKey.clear()
        tickViewsByTs.clear()

        val msgs = allMessages
            .filter { normalizePhone(it.address) == norm }
            .sortedBy { it.timestamp }

        for (m in msgs) {
            appendBubbleToChat(m)
        }
        if (scrollToBottom) scrollChatToBottom()
    }

    private fun appendBubbleToChat(msg: SmsModel) {
        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (msg.outgoing) Gravity.START else Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        val bubble = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = if (selectedMsgKeys.contains(msgKey(msg))) selectedBg(18) else if (msg.outgoing) SamenGlass.accentFill(context, 18) else SamenGlass.glass(context, 18)
            setPadding(dp(14), dp(10), dp(14), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                if (msg.outgoing) marginEnd = dp(48) else marginStart = dp(48)
            }
            setOnLongClickListener {
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                if (!msgSelMode) enterMsgSel(msg) else toggleMsg(msg)
                true
            }
            setOnClickListener { if (msgSelMode) toggleMsg(msg) }
        }

        val maxBubbleWidth = (context.resources.displayMetrics.widthPixels * 0.76f).toInt()
        val bodyTv = TextView(context).apply {
            autoLinkMask = android.text.util.Linkify.WEB_URLS or android.text.util.Linkify.PHONE_NUMBERS
            linksClickable = true
            setLinkTextColor(if (msg.outgoing) Color.parseColor("#E0F2FE") else colAccent)
            movementMethod = android.text.method.LinkMovementMethod.getInstance()
            text = msg.body
            textSize = 14.5f
            setTextColor(Color.WHITE)
            maxWidth = maxBubbleWidth
            // متن پیام لمس را می‌گیرد؛ پس نگه‌داشتن/لمس روی خود متن هم باید کار کند
            setOnLongClickListener {
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                if (!msgSelMode) enterMsgSel(msg) else toggleMsg(msg)
                true
            }
            setOnClickListener { if (msgSelMode) toggleMsg(msg) }
            setLineSpacing(dp(3).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        bubble.addView(bodyTv)

        // One-tap OTP Copy Chip for incoming bank/verification SMS
        if (!msg.outgoing) {
            extractOtp(msg.body)?.let { otp ->
                val otpBtn = TextView(context).apply {
                    text = "🔑 کپی کد: $otp"
                    textSize = 12f
                    setTextColor(Color.BLACK)
                    setTypeface(null, Typeface.BOLD)
                    background = roundedBg(colGreen, 12)
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                    setOnClickListener {
                        copyText(otp)
                        Toast.makeText(context, "کد $otp کپی شد", Toast.LENGTH_SHORT).show()
                    }
                }
                bubble.addView(otpBtn)
            }
        }

        // Footer: Time + Persistent Tick
        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }

        val timeTv = TextView(context).apply {
            text = formatTime(msg.timestamp)
            textSize = 10.5f
            setTextColor(Color.parseColor("#E2E8F0"))
        }
        footer.addView(timeTv)

        if (msg.outgoing) {
            val tickTv = TextView(context).apply {
                textSize = 11.5f
                setPadding(dp(6), 0, 0, 0)
            }
            applyTickStyle(tickTv, msg.status.ifEmpty { "SENT" })
            tickViewsByKey[fuzzyKey(msg.address, msg.body)] = tickTv
            tickViewsByTs[msg.timestamp] = tickTv
            footer.addView(tickTv)
        }

        bubble.addView(footer)
        wrapper.addView(bubble)
        chatMessagesContainer.addView(wrapper)
    }

    private fun scrollChatToBottom() {
        chatScrollView.post { chatScrollView.fullScroll(View.FOCUS_DOWN) }
    }

    // ==================== 5. PERSISTENT DELIVERY STATUS ====================
    private fun saveStatusPersistent(address: String, body: String, timestamp: Long, status: String) {
        prefs.edit()
            .putString(fuzzyKey(address, body), status)
            .putString("ts_$timestamp", status)
            .apply()
    }

    private fun loadPersistentStatus(address: String, body: String, timestamp: Long): String {
        val byFuzzy = prefs.getString(fuzzyKey(address, body), null)
        if (!byFuzzy.isNullOrEmpty()) return byFuzzy
        val byTs = prefs.getString("ts_$timestamp", null)
        if (!byTs.isNullOrEmpty()) return byTs
        return ""
    }

    private fun applyTickStyle(tv: TextView, status: String) {
        when (status) {
            "DELIVERED" -> {
                tv.text = "✓✓"
                tv.setTextColor(Color.parseColor("#E0F2FE"))
                tv.setTypeface(null, Typeface.BOLD)
            }
            "SENT" -> {
                tv.text = "✓"
                tv.setTextColor(Color.parseColor("#CBD5E1"))
            }
            "FAILED" -> {
                tv.text = "✕"
                tv.setTextColor(colRed)
            }
            else -> {
                tv.text = "🕒"
                tv.setTextColor(Color.parseColor("#CBD5E1"))
            }
        }
    }

    // ==================== 6. DIALOGS & HELPERS ====================
    private fun showNewMessageDialog() {
        var dialogRef: android.app.AlertDialog? = null
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(12), dp(18), dp(6))
        }

        val input = EditText(context).apply {
            hint = "نام مخاطب یا شماره موبایل را بنویسید..."
            setSingleLine(true)
        }
        container.addView(input)

        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(220)
            ).apply { topMargin = dp(8) }
        }
        val listBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(listBox)
        container.addView(scroll)

        fun renderMatches(q: String) {
            listBox.removeAllViews()
            val matches = searchContacts(q.trim()).take(25)
            if (matches.isEmpty()) {
                val emptyTv = TextView(context).apply {
                    text = if (q.isBlank()) "مخاطبی ذخیره نشده است — شماره را بالا وارد کنید" else "مخاطبی با این نام یافت نشد"
                    textSize = 12.5f
                    setTextColor(Color.GRAY)
                    setPadding(dp(6), dp(12), dp(6), dp(12))
                }
                listBox.addView(emptyTv)
                return
            }
            for ((name, phone) in matches) {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(10), dp(8), dp(10))
                    setOnClickListener {
                        dialogRef?.dismiss()
                        openChat(phone)
                    }
                }
                val nameTv = TextView(context).apply {
                    text = name
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val phoneTv = TextView(context).apply {
                    text = "\u2066\u200E${phone.trim()}\u2069"
                    textSize = 12.5f
                    setTextColor(Color.parseColor("#0284C7"))
                }
                row.addView(nameTv)
                row.addView(phoneTv)
                listBox.addView(row)
            }
        }

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderMatches(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        renderMatches("")

        dialogRef = android.app.AlertDialog.Builder(context)
            .setTitle("پیام جدید (انتخاب مخاطب یا شماره)")
            .setView(container)
            .setPositiveButton("باز کردن چت") { _, _ ->
                val raw = input.text.toString().trim()
                if (raw.isNotEmpty()) {
                    val firstMatch = searchContacts(raw).firstOrNull()
                    if (firstMatch != null && !raw.any { it.isDigit() }) {
                        openChat(firstMatch.second)
                    } else {
                        openChat(raw)
                    }
                }
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    // ==================== ارسال گروهی پیامک (چند مخاطب) ====================
    private fun showBulkSmsDialog() {
        val contacts = try {
            searchContacts("").distinctBy { it.second }.take(400)
        } catch (_: Exception) {
            emptyList()
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        container.addView(TextView(context).apply {
            text = "گیرنده را انتخاب کنید، یا نام/شماره را بنویسید و فاصله بزنید تا اضافه شود:"
            textSize = 12.5f
            setTextColor(colMuted)
            setPadding(dp(4), 0, dp(4), dp(6))
        })

        val toInput = EditText(context).apply {
            hint = "نام مخاطب یا شماره (مثلاً: علی ۰۹۱۲۳۴۵۶۷۸۹ ...)"
            setTextColor(Color.WHITE)
            setHintTextColor(colMuted)
            textSize = 14f
            setSingleLine(true)
            background = roundedBg(colCard, 14)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        }
        container.addView(toInput)

        val suggBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        container.addView(suggBox)

        val chipsBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(6), 0, 0)
        }
        container.addView(chipsBox)

        container.addView(TextView(context).apply {
            text = "متن پیام:"
            textSize = 12.5f
            setTextColor(colMuted)
            setPadding(dp(4), dp(10), dp(4), dp(6))
        })

        val msgInput = EditText(context).apply {
            hint = "متن پیامک گروهی..."
            setTextColor(Color.WHITE)
            setHintTextColor(colMuted)
            minLines = 2
            maxLines = 5
            background = roundedBg(colCard, 14)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        container.addView(msgInput)

        val countTv = TextView(context).apply {
            text = "۰ گیرنده انتخاب شده"
            textSize = 12f
            setTextColor(colAccent)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(4), dp(10), dp(4), dp(4))
        }
        container.addView(countTv)

        val allBtn = TextView(context).apply {
            text = "انتخاب همه"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(colAccent)
            setPadding(dp(4), dp(6), dp(4), dp(6))
        }
        container.addView(allBtn)

        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(200)
            )
        }
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)
        container.addView(scroll)

        val selected = linkedMapOf<String, String>() // phone -> name
        var selectAll = false
        var refreshAll: () -> Unit = {}

        fun updateCount() {
            countTv.text = "${selected.size} گیرنده انتخاب شده"
        }

        fun refreshChips() {
            chipsBox.removeAllViews()
            if (selected.isEmpty()) {
                chipsBox.visibility = View.GONE
                return
            }
            chipsBox.visibility = View.VISIBLE
            for ((phone, label) in selected.toList()) {
                val chip = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                    gravity = Gravity.CENTER_VERTICAL
                    background = selectedBg(12)
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, dp(3), 0, dp(3)) }
                    setOnClickListener {
                        selected.remove(phone)
                        updateCount()
                        refreshAll()
                    }
                }
                chip.addView(TextView(context).apply {
                    text = "✕"
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(colRed)
                    setPadding(0, 0, dp(8), 0)
                })
                chip.addView(TextView(context).apply {
                    text = if (label == phone) phone else "$label  •  $phone"
                    textSize = 12.5f
                    setTextColor(Color.WHITE)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                chipsBox.addView(chip)
            }
        }

        fun refreshRows() {
            list.removeAllViews()
            if (contacts.isEmpty()) {
                list.addView(TextView(context).apply {
                    text = "مخاطبی ذخیره نشده است — شماره را در کادر بالا بنویسید و فاصله بزنید"
                    textSize = 12.5f
                    setTextColor(Color.GRAY)
                    setPadding(dp(6), dp(12), dp(6), dp(12))
                })
                return
            }
            for ((name, phone) in contacts) {
                val key = normalizePhone(phone)
                val checked = selected.containsKey(key)
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(10), dp(4), dp(10))
                    setOnClickListener {
                        if (selected.containsKey(key)) selected.remove(key) else selected[key] = name
                        updateCount()
                        refreshAll()
                    }
                }
                row.addView(TextView(context).apply {
                    text = if (checked) "☑" else "☐"
                    textSize = 18f
                    setTextColor(if (checked) colAccent else Color.GRAY)
                    setPadding(0, 0, dp(8), 0)
                })
                row.addView(TextView(context).apply {
                    text = name
                    textSize = 13.5f
                    setTextColor(Color.WHITE)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(TextView(context).apply {
                    text = "\u2066\u200E${phone.trim()}\u2069"
                    textSize = 11.5f
                    setTextColor(Color.GRAY)
                })
                list.addView(row)
            }
        }

        fun addRecipient(phone: String, label: String) {
            val key = normalizePhone(phone)
            if (key.count { it.isDigit() } < 3) return
            selected[key] = if (label.isBlank()) key else label
            updateCount()
            refreshAll()
        }

        fun commitToken(token: String) {
            val t = token.trim()
            if (t.isEmpty()) return
            val match = try { searchContacts(t).firstOrNull() } catch (_: Exception) { null }
            val digits = toLatinDigits(t).filter { it.isDigit() || it == '+' }
            if (digits.count { it.isDigit() } >= 3) {
                addRecipient(digits, if (match != null && t.any { ch -> ch.isDigit() }) match.first else digits)
            } else if (match != null) {
                addRecipient(match.second, match.first)
            } else {
                Toast.makeText(context, "مخاطب یا شماره پیدا نشد", Toast.LENGTH_SHORT).show()
            }
        }

        fun renderSuggestions(q: String) {
            suggBox.removeAllViews()
            val query = q.trim()
            if (query.isEmpty()) {
                suggBox.visibility = View.GONE
                return
            }
            suggBox.visibility = View.VISIBLE
            val matches = try {
                searchContacts(query).distinctBy { it.second }.take(6)
            } catch (_: Exception) {
                emptyList()
            }
            for ((name, phone) in matches) {
                val key = normalizePhone(phone)
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                    gravity = Gravity.CENTER_VERTICAL
                    background = roundedBg(colCard, 12)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, dp(3), 0, dp(3)) }
                    setOnClickListener {
                        if (selected.containsKey(key)) {
                            Toast.makeText(context, "قبلاً اضافه شده است", Toast.LENGTH_SHORT).show()
                        } else {
                            addRecipient(phone, name)
                        }
                        toInput.setText("")
                        renderSuggestions("")
                    }
                }
                row.addView(TextView(context).apply {
                    text = if (selected.containsKey(key)) "✓" else "＋"
                    textSize = 14f
                    setTextColor(colAccent)
                    setPadding(0, 0, dp(8), 0)
                })
                row.addView(TextView(context).apply {
                    text = name
                    textSize = 13.5f
                    setTextColor(Color.WHITE)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(TextView(context).apply {
                    text = "\u2066\u200E${phone.trim()}\u2069"
                    textSize = 11.5f
                    setTextColor(colMuted)
                })
                suggBox.addView(row)
            }
            val digits = toLatinDigits(query).filter { it.isDigit() || it == '+' }
            val alreadyInContacts = matches.any { normalizePhone(it.second) == normalizePhone(digits) }
            if (digits.count { it.isDigit() } >= 3 && !alreadyInContacts && !selected.containsKey(normalizePhone(digits))) {
                val addRow = TextView(context).apply {
                    text = "افزودن شماره جدید: \u2066\u200E$digits\u2069"
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(colGreen)
                    background = roundedBg(colCard, 12)
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, dp(3), 0, dp(3)) }
                    setOnClickListener {
                        addRecipient(digits, digits)
                        toInput.setText("")
                        renderSuggestions("")
                    }
                }
                suggBox.addView(addRow)
            }
        }

        val separators = charArrayOf(' ', ',', ';', '\n', '\t', '،')

        toInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val text = s?.toString() ?: ""
                if (text.isNotEmpty() && separators.contains(text.last())) {
                    commitToken(text.dropLast(1))
                    toInput.setText("")
                    renderSuggestions("")
                    return
                }
                renderSuggestions(text)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        toInput.setOnEditorActionListener { _, _, _ ->
            val token = toInput.text.toString().trim()
            if (token.isEmpty()) {
                false
            } else {
                commitToken(token)
                toInput.setText("")
                renderSuggestions("")
                true
            }
        }

        allBtn.setOnClickListener {
            selectAll = !selectAll
            selected.clear()
            if (selectAll) contacts.forEach { selected[normalizePhone(it.second)] = it.first }
            allBtn.text = if (selectAll) "حذف انتخاب همه" else "انتخاب همه"
            updateCount()
            refreshAll()
        }
        refreshAll = {
            refreshRows()
            refreshChips()
        }
        refreshAll()

        val dlg = android.app.AlertDialog.Builder(context)
            .setTitle("ارسال گروهی پیامک")
            .setView(container)
            .setPositiveButton("ارسال", null)
            .setNegativeButton("انصراف", null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pending = toInput.text.toString().trim()
                if (pending.isNotEmpty()) {
                    commitToken(pending)
                    toInput.setText("")
                }
                val body = msgInput.text.toString()
                if (selected.isEmpty()) {
                    Toast.makeText(context, "حداقل یک گیرنده انتخاب کنید", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (body.isBlank()) {
                    Toast.makeText(context, "متن پیام خالی است", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                for (phone in selected.keys) onSendSms(phone, body, selectedSimSlot)
                Toast.makeText(context, "${selected.size} پیامک به صف ارسال رفت", Toast.LENGTH_SHORT).show()
                dlg.dismiss()
            }
        }
        dlg.show()
    }

    // ==================== انتخاب چندتایی (نگه داشتن انگشت) ====================
    private fun selectedBg(radiusDp: Int): GradientDrawable = GradientDrawable().apply {
        setColor(Color.parseColor("#3338BDF8"))
        cornerRadius = dp(radiusDp).toFloat()
        setStroke(dp(1), colAccent)
    }

    private fun selBarChip(label: String, color: Int, bg: Int, onClick: () -> Unit) = TextView(context).apply {
        text = label
        textSize = 12.5f
        setTextColor(color)
        setTypeface(null, Typeface.BOLD)
        background = roundedBg(bg, 12)
        setPadding(dp(11), dp(7), dp(11), dp(7))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(6) }
        setOnClickListener { onClick() }
    }

    private fun newSelBar(): Pair<LinearLayout, TextView> {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(Color.parseColor("#1B2540"), 14)
            setPadding(dp(14), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(14), dp(6), dp(14), dp(8)) }
            visibility = View.GONE
        }
        val count = TextView(context).apply {
            textSize = 13.5f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        bar.addView(count)
        return Pair(bar, count)
    }

    // ---- گفت‌وگوها ----
    private fun buildThreadSelBar(): View {
        val (bar, count) = newSelBar()
        bar.addView(selBarChip("همه", colAccent, Color.parseColor("#3338BDF8")) {
            val all = allMessages.map { normalizePhone(it.address) }.toSet()
            if (selectedThreads.size >= all.size) selectedThreads.clear() else selectedThreads.addAll(all)
            if (selectedThreads.isEmpty()) threadSelMode = false
            updateThreadSelBar()
            renderThreadsList()
        })
        bar.addView(selBarChip("🗑 حذف", colRed, Color.parseColor("#33F43F5E")) { deleteSelectedThreads() })
        bar.addView(selBarChip("✕", Color.WHITE, Color.parseColor("#33FFFFFF")) { exitThreadSel() })
        threadSelBar = bar
        threadSelCount = count
        return bar
    }

    private fun updateThreadSelBar() {
        threadSelBar?.visibility = if (threadSelMode) View.VISIBLE else View.GONE
        threadSelCount?.text = "${selectedThreads.size} گفت‌وگو انتخاب شده"
    }

    private fun enterThreadSel(address: String) {
        threadSelMode = true
        selectedThreads.clear()
        selectedThreads.add(normalizePhone(address))
        updateThreadSelBar()
        renderThreadsList()
    }

    private fun toggleThread(address: String) {
        val k = normalizePhone(address)
        if (!selectedThreads.remove(k)) selectedThreads.add(k)
        if (selectedThreads.isEmpty()) threadSelMode = false
        updateThreadSelBar()
        renderThreadsList()
    }

    private fun exitThreadSel() {
        threadSelMode = false
        selectedThreads.clear()
        updateThreadSelBar()
        if (::threadsListContainer.isInitialized) renderThreadsList()
    }

    private fun deleteSelectedThreads() {
        val grouped = allMessages.groupBy { normalizePhone(it.address) }
        val map = LinkedHashMap<String, List<SmsModel>>()
        for (k in selectedThreads) {
            val msgs = grouped[k] ?: continue
            map[msgs.first().address] = msgs
        }
        if (map.isEmpty()) {
            exitThreadSel()
            return
        }
        android.app.AlertDialog.Builder(context)
            .setTitle("حذف گفت‌وگوهای انتخاب‌شده")
            .setMessage("${map.size} گفت‌وگو با همه‌ی پیام‌هایشان از گوشی دوم و گوشی اول حذف شود؟")
            .setPositiveButton("حذف") { _, _ ->
                for ((_, msgs) in map) allMessages.removeAll(msgs.toSet())
                onBulkDeleteThreads(map, false)
                threadSelMode = false
                selectedThreads.clear()
                updateThreadSelBar()
                renderThreadsList()
                Toast.makeText(context, "${map.size} گفت‌وگو حذف شد", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    // ---- پیام‌های داخل چت ----
    private fun msgKey(m: SmsModel) = "${m.timestamp}|${m.body.hashCode()}"

    private fun currentChatMessages(): List<SmsModel> {
        val target = activeChatAddress ?: return emptyList()
        val norm = normalizePhone(target)
        return allMessages.filter { normalizePhone(it.address) == norm }.sortedBy { it.timestamp }
    }

    private fun buildMsgSelBar(): View {
        val (bar, count) = newSelBar()
        bar.addView(selBarChip("همه", colAccent, Color.parseColor("#3338BDF8")) {
            val list = currentChatMessages()
            if (selectedMsgKeys.size >= list.size) selectedMsgKeys.clear() else list.forEach { selectedMsgKeys.add(msgKey(it)) }
            if (selectedMsgKeys.isEmpty()) msgSelMode = false
            updateMsgSelBar()
            renderActiveChatMessages(scrollToBottom = false)
        })
        bar.addView(selBarChip("کپی", Color.WHITE, Color.parseColor("#33FFFFFF")) {
            val texts = currentChatMessages().filter { selectedMsgKeys.contains(msgKey(it)) }.joinToString("\n\n") { it.body }
            if (texts.isNotEmpty()) {
                copyText(texts)
                Toast.makeText(context, "متن کپی شد", Toast.LENGTH_SHORT).show()
            }
        })
        bar.addView(selBarChip("🗑 حذف", colRed, Color.parseColor("#33F43F5E")) { deleteSelectedMsgs() })
        bar.addView(selBarChip("✕", Color.WHITE, Color.parseColor("#33FFFFFF")) { exitMsgSel() })
        msgSelBar = bar
        msgSelCount = count
        return bar
    }

    private fun updateMsgSelBar() {
        msgSelBar?.visibility = if (msgSelMode) View.VISIBLE else View.GONE
        msgSelCount?.text = "${selectedMsgKeys.size} پیام انتخاب شده"
    }

    private fun enterMsgSel(msg: SmsModel) {
        msgSelMode = true
        selectedMsgKeys.clear()
        selectedMsgKeys.add(msgKey(msg))
        updateMsgSelBar()
        renderActiveChatMessages(scrollToBottom = false)
    }

    private fun toggleMsg(msg: SmsModel) {
        val k = msgKey(msg)
        if (!selectedMsgKeys.remove(k)) selectedMsgKeys.add(k)
        if (selectedMsgKeys.isEmpty()) msgSelMode = false
        updateMsgSelBar()
        renderActiveChatMessages(scrollToBottom = false)
    }

    private fun exitMsgSel() {
        msgSelMode = false
        selectedMsgKeys.clear()
        updateMsgSelBar()
        if (activeChatAddress != null) renderActiveChatMessages(scrollToBottom = false)
    }

    private fun deleteSelectedMsgs() {
        val selected = currentChatMessages().filter { selectedMsgKeys.contains(msgKey(it)) }
        if (selected.isEmpty()) {
            exitMsgSel()
            return
        }
        android.app.AlertDialog.Builder(context)
            .setTitle("حذف پیام‌های انتخاب‌شده")
            .setMessage("${selected.size} پیام از گوشی دوم و گوشی اول حذف شود؟")
            .setPositiveButton("حذف") { _, _ ->
                for (m in selected) {
                    onDeleteSms(m.address, m.timestamp, m.body)
                    allMessages.removeAll { it.timestamp == m.timestamp && it.body == m.body }
                }
                msgSelMode = false
                selectedMsgKeys.clear()
                updateMsgSelBar()
                renderActiveChatMessages(scrollToBottom = false)
                Toast.makeText(context, "${selected.size} پیام حذف شد", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun confirmDeleteThread(address: String) {
        val norm = normalizePhone(address)
        val matching = allMessages.filter { normalizePhone(it.address) == norm }
        val display = resolveContactName(address) ?: "\u2066\u200E${address.trim()}\u2069"
        android.app.AlertDialog.Builder(context)
            .setTitle("حذف گفت‌وگوی پیامکی")
            .setMessage("تمام پیامک‌های $display (${matching.size} پیام) حذف شوند؟")
            .setPositiveButton("حذف") { _, _ ->
                onDeleteThread(address, matching)
                allMessages.removeAll(matching.toSet())
                if (activeChatAddress != null && normalizePhone(activeChatAddress!!) == norm) {
                    closeActiveChat()
                } else {
                    renderThreadsList()
                }
                Toast.makeText(context, "گفت‌وگو حذف شد", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun showBulkDeleteThreadsDialog() {
        val grouped = allMessages.groupBy { normalizePhone(it.address) }
        if (grouped.isEmpty()) {
            Toast.makeText(context, "پیامکی برای حذف وجود ندارد", Toast.LENGTH_SHORT).show()
            return
        }
        val entries = grouped.entries.toList()
        val labels = entries.map { (_, msgs) ->
            val firstAddr = msgs.first().address
            val name = resolveContactName(firstAddr) ?: "\u2066\u200E${firstAddr.trim()}\u2069"
            "$name (${msgs.size} پیام)"
        }.toTypedArray()
        val checked = BooleanArray(labels.size)
        android.app.AlertDialog.Builder(context)
            .setTitle("حذف دسته‌ای پیامک‌ها")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton("حذف انتخاب‌شده‌ها") { _, _ ->
                val selectedMap = LinkedHashMap<String, List<SmsModel>>()
                for (i in checked.indices) {
                    if (checked[i]) {
                        val msgs = entries[i].value
                        selectedMap[msgs.first().address] = msgs
                        allMessages.removeAll(msgs.toSet())
                    }
                }
                if (selectedMap.isNotEmpty()) {
                    onBulkDeleteThreads(selectedMap, false)
                    renderThreadsList()
                    Toast.makeText(context, "${selectedMap.size} گفت‌وگو حذف شد", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("حذف همه") { _, _ ->
                val allMap = entries.associate { it.value.first().address to it.value }
                onBulkDeleteThreads(allMap, true)
                allMessages.clear()
                renderThreadsList()
                Toast.makeText(context, "تمام پیامک‌ها حذف شدند", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun showMessageOptions(msg: SmsModel) {
        val options = arrayOf("کپی متن پیامک", "حذف از گوشی اول")
        android.app.AlertDialog.Builder(context)
            .setItems(options) { _, which ->
                if (which == 0) {
                    copyText(msg.body)
                    Toast.makeText(context, "متن کپی شد", Toast.LENGTH_SHORT).show()
                } else {
                    onDeleteSms(msg.address, msg.timestamp, msg.body)
                    allMessages.removeAll { it.timestamp == msg.timestamp && it.body == msg.body }
                    renderActiveChatMessages(scrollToBottom = false)
                }
            }
            .show()
    }

    private fun copyText(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("SamenPro", text))
    }

    private fun fuzzyKey(address: String, body: String): String {
        return "fz_${normalizePhone(address)}_${body.trim().hashCode()}"
    }

    private fun toLatinDigits(raw: String): String {
        val sb = StringBuilder()
        for (ch in raw) {
            sb.append(
                when (ch) {
                    in '۰'..'۹' -> ('0' + (ch - '۰'))
                    in '٠'..'٩' -> ('0' + (ch - '٠'))
                    else -> ch
                }
            )
        }
        return sb.toString()
    }

    private fun normalizePhone(raw: String): String {
        val digits = toLatinDigits(raw).filter { it.isDigit() }
        return if (digits.length > 10) digits.takeLast(10) else digits.ifEmpty { raw }
    }

    private fun extractOtp(text: String): String? {
        val lower = text.lowercase(Locale.ROOT)
        val keys = listOf("رمز", "کد", "تایید", "پویا", "otp", "code", "verify")
        if (keys.none { lower.contains(it) }) return null
        return Regex("\\b\\d{4,8}\\b").find(text)?.value
    }

    private fun formatTime(ts: Long): String {
        if (ts <= 0L) return ""
        return SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US).format(Date(ts))
    }

    private fun avatarColor(seed: String): Int {
        val palette = listOf("#0284C7", "#10B981", "#8B5CF6", "#F59E0B", "#EC4899", "#06B6D4")
        val idx = abs(seed.hashCode()) % palette.size
        return Color.parseColor(palette[idx])
    }

    private fun roundedBg(color: Int, radiusDp: Int): GradientDrawable {
        if (color == colCard) return SamenGlass.glass(context, radiusDp)
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()
}
