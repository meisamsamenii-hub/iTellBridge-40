package com.bridge.itell

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.text.SimpleDateFormat
import java.util.*

/**
 * Samen Pro v6.0 - Pro Calls & Dialer Manager
 * Fixes:
 * 1. Left-aligned LTR phone numbers (\u200E + TEXT_DIRECTION_LTR + Gravity.LEFT) so "+98..." NEVER flips '+' to the right!
 * 2. T9 Smart Contact Search while typing digits in the dialer.
 * 3. Filter tabs (همه تماس‌ها / بی‌پاسخ) + Quick USSD Chips + Long-press delete.
 */
class CallLogProManager(
    private val context: Context,
    private val onDial: (number: String) -> Unit,
    private val onEndCall: () -> Unit,
    private val onDeleteCallLog: (number: String, date: Long) -> Unit,
    private val onBulkDeleteCallLogs: (items: List<CallItem>, deleteAll: Boolean) -> Unit = { _, _ -> },
    private val onRequestSync: () -> Unit,
    private val resolveContactName: (String) -> String?,
    private val searchContacts: (String) -> List<Pair<String, String>>,
    private val onSmsToNumber: (String) -> Unit = {},
    private val onSaveContact: (String) -> Unit = {},
    private val onDialWithSim: (String, Int) -> Unit = { _, _ -> },
    private val onToggleBlock: (String, Boolean) -> Unit = { _, _ -> }
) {

    data class CallItem(
        val number: String,
        val name: String,
        val callType: Int, // 1=Incoming, 2=Outgoing, 3=Missed
        val date: Long,
        val duration: Long
    )

    private val allCalls = mutableListOf<CallItem>()

    // حالت انتخاب چندتایی (با نگه داشتن انگشت روی یک تماس)
    private var selectionMode = false
    private val selectedKeys = linkedSetOf<String>()
    private var selectionBar: LinearLayout? = null
    private var selCountTv: TextView? = null
    private var onlyMissed = false
    private var currentSimSlot = -1
    private var onSimSlotChanged: ((Int) -> Unit)? = null

    private lateinit var dialInput: EditText
    private lateinit var glassDialpadCard: LinearLayout
    private lateinit var t9ResultsContainer: LinearLayout
    private lateinit var callListContainer: LinearLayout
    private lateinit var filterAllBtn: TextView
    private lateinit var filterMissedBtn: TextView
    private lateinit var historySectionLayout: LinearLayout
    private lateinit var dialerSectionLayout: LinearLayout
    private lateinit var subTabHistoryBtn: TextView
    private lateinit var subTabDialerBtn: TextView
    private var activeSubTab: Int = 0 // 0=سابقه تماس‌ها, 1=شماره‌گیر

    private val colBg = Color.TRANSPARENT
    private val colCard = SamenGlass.CARD
    private val colCyan = SamenGlass.ACCENT
    private val colEmerald = SamenGlass.SUCCESS
    private val colRose = SamenGlass.DANGER
    private val colMuted = SamenGlass.TEXT_MUTED

    fun buildRootView(): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colBg)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Top Bar
        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(8))
        }
        val title = TextView(context).apply {
            text = "تماس‌ها"
            textSize = 26f
            setTextColor(Color.WHITE)
            typeface = IOS27.fontTitle()
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val simPillBtn = TextView(context).apply {
            text = "SIM: خودکار"
            textSize = 11.5f
            setTextColor(colCyan)
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(colCard, 12)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            setOnClickListener {
                currentSimSlot = when (currentSimSlot) {
                    -1 -> 0
                    0 -> 1
                    else -> -1
                }
                text = when (currentSimSlot) {
                    0 -> "SIM 1"
                    1 -> "SIM 2"
                    else -> "SIM: خودکار"
                }
                onSimSlotChanged?.invoke(currentSimSlot)
            }
        }
        val bulkDelBtn = TextView(context).apply {
            text = "🗑 حذف"
            textSize = 12f
            setTextColor(colRose)
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(Color.parseColor("#F43F5E22"), 12)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            setOnClickListener { showBulkDeleteCallsDialog() }
        }
        val syncBtn = TextView(context).apply {
            text = "🔄"
            textSize = 18f
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setOnClickListener { onRequestSync() }
        }
        topBar.addView(title)
        root.addView(topBar)

        // Sub-tab Switcher Bar: سابقه تماس‌ها | شماره‌گیر
        val subTabRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundedBg(colCard, 14)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(14), 0, dp(14), dp(10)) }
        }
        subTabHistoryBtn = TextView(context).apply {
            text = "📋 سابقه تماس‌ها"
            textSize = 13.5f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(9), dp(12), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { switchSubTab(0) }
        }
        subTabDialerBtn = TextView(context).apply {
            text = "🔢 شماره‌گیر و USSD"
            textSize = 13.5f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(9), dp(12), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { switchSubTab(1) }
        }
        subTabRow.addView(subTabHistoryBtn)
        subTabRow.addView(subTabDialerBtn)
        // The dialer now lives in its own tab; this page is only call history.
        root.addView(buildSelectionBar())

        // Container 1: Dialer & USSD Section (Completely separate from Call Logs!)
        dialerSectionLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            visibility = View.GONE
        }

        // Quick Dial / USSD Input (Forced LTR so +98 and *140*11# render accurately)
        val dialRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(colCard, 16)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(14), 0, dp(14), dp(8)) }
        }

        dialInput = EditText(context).apply {
            hint = "شماره یا کد USSD (مثلاً *100#)"
            setHintTextColor(colMuted)
            setTextColor(Color.WHITE)
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            isSingleLine = true
            showSoftInputOnFocus = false
            background = null
            textDirection = View.TEXT_DIRECTION_LTR
            gravity = Gravity.LEFT or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                if (::glassDialpadCard.isInitialized) glassDialpadCard.visibility = View.VISIBLE
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    renderT9Suggestions(s?.toString()?.trim() ?: "")
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }

        val callBtn = TextView(context).apply {
            text = "📞 تماس"
            textSize = 13f
            setTextColor(Color.BLACK)
            setTypeface(null, Typeface.BOLD)
            background = roundedBg(colEmerald, 12)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener {
                val num = dialInput.text.toString().trim()
                if (num.isNotEmpty()) onDial(num)
            }
        }

        val keypadToggleBtn = TextView(context).apply {
            text = "⌨"
            textSize = 16f
            setTextColor(colCyan)
            gravity = Gravity.CENTER
            background = roundedBg(Color.parseColor("#38BDF822"), 12)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
            setOnClickListener {
                if (::glassDialpadCard.isInitialized) {
                    glassDialpadCard.visibility = if (glassDialpadCard.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                }
            }
        }

        val backspaceBtn = TextView(context).apply {
            text = "⌫"
            textSize = 16f
            setTextColor(colMuted)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(7), dp(8), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(4) }
            setOnClickListener {
                val cur = dialInput.text.toString()
                if (cur.isNotEmpty()) {
                    dialInput.setText(cur.substring(0, cur.length - 1))
                    dialInput.setSelection(dialInput.text.length)
                }
            }
            setOnLongClickListener {
                dialInput.setText("")
                true
            }
        }

        dialRow.addView(dialInput)
        dialRow.addView(backspaceBtn)
        dialRow.addView(keypadToggleBtn)
        dialRow.addView(callBtn)
        dialerSectionLayout.addView(dialRow)

        // Collapsible Glass T9 Numeric Dialpad
        glassDialpadCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#131D33"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#2A3B5C"))
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(14), 0, dp(14), dp(8)) }
        }

        val padHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), dp(6))
        }
        val padHint = TextView(context).apply {
            text = "شماره‌گیر شیشه‌ای (نگه‌داشتن 0 برای +)"
            textSize = 11f
            setTextColor(colMuted)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val hidePadBtn = TextView(context).apply {
            text = "▼ مخفی کردن کیبورد"
            textSize = 11.5f
            setTextColor(colCyan)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setOnClickListener { glassDialpadCard.visibility = View.GONE }
        }
        padHeader.addView(padHint)
        padHeader.addView(hidePadBtn)
        glassDialpadCard.addView(padHeader)

        val keyRows = listOf(
            listOf(Pair("1", ""), Pair("2", "ABC"), Pair("3", "DEF")),
            listOf(Pair("4", "GHI"), Pair("5", "JKL"), Pair("6", "MNO")),
            listOf(Pair("7", "PQRS"), Pair("8", "TUV"), Pair("9", "WXYZ")),
            listOf(Pair("*", ""), Pair("0", "+"), Pair("#", ""))
        )

        for (r in keyRows) {
            val rowLayout = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
            }
            for ((digit, sub) in r) {
                val keyBox = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#1D2B47"))
                        cornerRadius = dp(12).toFloat()
                        setStroke(1, Color.parseColor("#33476E"))
                    }
                    setPadding(0, dp(7), 0, dp(7))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(dp(4), 0, dp(4), 0)
                    }
                    setOnClickListener {
                        dialInput.append(digit)
                    }
                    if (digit == "0") {
                        setOnLongClickListener {
                            dialInput.append("+")
                            true
                        }
                    }
                }
                val dTv = TextView(context).apply {
                    text = digit
                    textSize = 18f
                    setTextColor(Color.WHITE)
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                }
                val sTv = TextView(context).apply {
                    text = if (sub.isEmpty()) " " else sub
                    textSize = 9.5f
                    setTextColor(colMuted)
                    gravity = Gravity.CENTER
                }
                keyBox.addView(dTv)
                keyBox.addView(sTv)
                rowLayout.addView(keyBox)
            }
            glassDialpadCard.addView(rowLayout)
        }
        dialerSectionLayout.addView(glassDialpadCard)

        // Quick USSD Bar for 1-tap USSD execution
        val ussdScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(14), 0, dp(14), dp(8))
        }
        val ussdRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val quickUssds = listOf(
            Pair("بسته همراه اول", "*100#"),
            Pair("مانده همراه اول", "*140*11#"),
            Pair("بسته ایرانسل", "*555*5#"),
            Pair("مانده ایرانسل", "*141*1#"),
            Pair("رایتل", "*140#")
        )
        for ((label, code) in quickUssds) {
            val chip = TextView(context).apply {
                text = "$label ($code)"
                textSize = 11.5f
                setTextColor(colCyan)
                setTypeface(null, Typeface.BOLD)
                background = roundedBg(colCard, 12)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                setOnClickListener {
                    dialInput.setText(code)
                    onDial(code)
                }
            }
            ussdRow.addView(chip)
        }
        ussdScroll.addView(ussdRow)
        dialerSectionLayout.addView(ussdScroll)

        // T9 Smart Suggestions Container
        t9ResultsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(14), dp(4))
        }
        val t9Scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        t9Scroll.addView(t9ResultsContainer)
        dialerSectionLayout.addView(t9Scroll)
        dialerSectionLayout.visibility = View.GONE

        // Container 2: Call History Section (Clean full-screen list)
        historySectionLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        // Filter Bar: All / Missed
        val filterRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), dp(4), dp(14), dp(10))
        }
        filterAllBtn = TextView(context).apply {
            text = "همه تماس‌ها"
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { onlyMissed = false; updateFilterUi(); renderCallList() }
        }
        filterMissedBtn = TextView(context).apply {
            text = "بی‌پاسخ"
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
            setOnClickListener { onlyMissed = true; updateFilterUi(); renderCallList() }
        }
        filterRow.addView(filterAllBtn)
        filterRow.addView(filterMissedBtn)
        updateFilterUi()

        // Scrollable Call Log List
        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        callListContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(2), dp(12), dp(20))
        }
        scroll.addView(callListContainer)
        historySectionLayout.addView(scroll)
        root.addView(historySectionLayout)

        switchSubTab(0)
        return root
    }

    fun switchSubTab(index: Int) {
        activeSubTab = index
        if (index != 0) exitSelection()
        if (::historySectionLayout.isInitialized && ::dialerSectionLayout.isInitialized) {
            historySectionLayout.visibility = if (index == 0) View.VISIBLE else View.GONE
            dialerSectionLayout.visibility = if (index == 1) View.VISIBLE else View.GONE
        }
        if (::subTabHistoryBtn.isInitialized && ::subTabDialerBtn.isInitialized) {
            if (index == 0) {
                subTabHistoryBtn.background = roundedBg(colCyan, 11)
                subTabHistoryBtn.setTextColor(Color.BLACK)
                subTabHistoryBtn.setTypeface(null, Typeface.BOLD)
                subTabDialerBtn.background = null
                subTabDialerBtn.setTextColor(colMuted)
                subTabDialerBtn.setTypeface(null, Typeface.NORMAL)
            } else {
                subTabDialerBtn.background = roundedBg(colCyan, 11)
                subTabDialerBtn.setTextColor(Color.BLACK)
                subTabDialerBtn.setTypeface(null, Typeface.BOLD)
                subTabHistoryBtn.background = null
                subTabHistoryBtn.setTextColor(colMuted)
                subTabHistoryBtn.setTypeface(null, Typeface.NORMAL)
            }
        }
    }

    fun onCallLogsReceived(items: List<CallItem>) {
        allCalls.clear()
        allCalls.addAll(items)
        if (selectionMode) {
            val valid = allCalls.map { keyOf(it) }.toSet()
            selectedKeys.retainAll(valid)
            if (selectedKeys.isEmpty()) selectionMode = false
            updateSelectionBar()
        }
        renderCallList()
    }

    private fun updateFilterUi() {
        filterAllBtn.background = roundedBg(if (!onlyMissed) colCyan else colCard, 12)
        filterAllBtn.setTextColor(if (!onlyMissed) Color.BLACK else Color.WHITE)
        filterMissedBtn.background = roundedBg(if (onlyMissed) colRose else colCard, 12)
        filterMissedBtn.setTextColor(Color.WHITE)
    }

    private fun renderT9Suggestions(query: String) {
        t9ResultsContainer.removeAllViews()
        if (query.length < 2) return
        val matches = searchContacts(query).take(4)
        for ((name, phone) in matches) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg(Color.parseColor("#1E293B"), 12)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(4) }
                setOnClickListener {
                    dialInput.setText(phone)
                    onDial(phone)
                }
            }
            val tvName = TextView(context).apply {
                text = name
                textSize = 13.5f
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val tvPhone = TextView(context).apply {
                text = formatLtrPhone(phone)
                textSize = 13f
                setTextColor(colCyan)
                textDirection = View.TEXT_DIRECTION_LTR
                gravity = Gravity.LEFT
            }
            row.addView(tvName)
            row.addView(tvPhone)
            t9ResultsContainer.addView(row)
        }
    }

    /**
     * Renders call list with explicit LTR alignment for phone numbers so "+98..." never flips!
     */
    private fun renderCallList() {
        callListContainer.removeAllViews()
        val list = if (onlyMissed) allCalls.filter { it.callType == 3 } else allCalls

        if (list.isEmpty()) {
            val empty = TextView(context).apply {
                text = "سابقه تماسی وجود ندارد"
                setTextColor(colMuted)
                gravity = Gravity.CENTER
                setPadding(0, dp(40), 0, 0)
            }
            callListContainer.addView(empty)
            return
        }

        for (item in list) {
            val savedName = item.name.ifBlank { resolveContactName(item.number) ?: "" }
            val hasName = savedName.isNotBlank()
            val isSel = selectionMode && selectedKeys.contains(keyOf(item))

            // Force LTR layout on the call row so numbers & '+' always align cleanly from the left
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                gravity = Gravity.CENTER_VERTICAL
                background = if (isSel) selectedRowBg() else roundedBg(colCard, 16)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener { if (selectionMode) toggleSelection(item) else showCallDetails(item) }
                setOnLongClickListener {
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    if (selectionMode) toggleSelection(item) else showRowActions(item)
                    true
                }
            }

            // Call Type Icon (Left side)
            val iconTv = TextView(context).apply {
                text = when (item.callType) {
                    2 -> "↗"
                    3 -> "↙"
                    else -> "↘"
                }
                textSize = 18f
                setTypeface(null, Typeface.BOLD)
                setTextColor(
                    when (item.callType) {
                        2 -> colCyan
                        3 -> colRose
                        else -> colEmerald
                    }
                )
                gravity = Gravity.CENTER
                background = SamenGlass.glass(context, 18)
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
                if (isSel) {
                    text = "✓"
                    setTextColor(Color.WHITE)
                    background = roundedBg(colCyan, 18)
                }
            }

            // Center Column: Left-aligned Number / Name + Time & Duration
            val infoCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(12), 0, dp(10), 0)
                }
            }

            val primaryTv = TextView(context).apply {
                text = if (hasName) savedName else formatLtrPhone(item.number)
                textSize = 15.5f
                setTextColor(if (item.callType == 3) colRose else Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                textDirection = if (hasName) View.TEXT_DIRECTION_ANY_RTL else View.TEXT_DIRECTION_LTR
                gravity = Gravity.LEFT
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            val subText = if (hasName) {
                "${formatLtrPhone(item.number)}  •  ${formatTime(item.date)}"
            } else {
                "${formatTime(item.date)}  •  ${item.duration}s"
            }

            val secondaryTv = TextView(context).apply {
                text = subText
                textSize = 12f
                setTextColor(colMuted)
                textDirection = View.TEXT_DIRECTION_LTR
                gravity = Gravity.LEFT
                maxLines = 1
            }

            infoCol.addView(primaryTv)
            infoCol.addView(secondaryTv)

            // Quick Call Button (Right side)
            val quickCall = TextView(context).apply {
                text = "📞"
                textSize = 17f
                background = roundedBg(Color.parseColor("#10B98126"), 16)
                setPadding(dp(9), dp(7), dp(9), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                setOnClickListener { onDial(item.number) }
            }

            row.addView(iconTv)
            row.addView(infoCol)
            if (!selectionMode) row.addView(quickCall)
            callListContainer.addView(wrapWithSwipe(row, item))
        }
    }

    // ==================== انتخاب چندتایی ====================
    private fun keyOf(item: CallItem) = "${item.number}|${item.date}"

    private fun visibleCalls(): List<CallItem> = if (onlyMissed) allCalls.filter { it.callType == 3 } else allCalls

    private fun selectedRowBg(): GradientDrawable = SamenGlass.tinted(context, colCyan, 16, 0x26).apply {
        setStroke(dp(1), 0x804C9AFF.toInt())
        setStroke(dp(1), colCyan)
    }

    private fun buildSelectionBar(): View {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(Color.parseColor("#1B2540"), 14)
            setPadding(dp(14), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(14), 0, dp(14), dp(8)) }
            visibility = View.GONE
        }
        val count = TextView(context).apply {
            textSize = 13.5f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        fun chip(label: String, color: Int, bg: Int, onClick: () -> Unit) = TextView(context).apply {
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
        bar.addView(count)
        bar.addView(chip("همه", colCyan, Color.parseColor("#3338BDF8")) {
            val list = visibleCalls()
            if (selectedKeys.size >= list.size) selectedKeys.clear() else list.forEach { selectedKeys.add(keyOf(it)) }
            if (selectedKeys.isEmpty()) selectionMode = false
            updateSelectionBar()
            renderCallList()
        })
        bar.addView(chip("🗑 حذف", colRose, Color.parseColor("#33F43F5E")) { deleteSelected() })
        bar.addView(chip("✕", Color.WHITE, Color.parseColor("#33FFFFFF")) { exitSelection() })
        selectionBar = bar
        selCountTv = count
        return bar
    }

    private fun updateSelectionBar() {
        selectionBar?.visibility = if (selectionMode) View.VISIBLE else View.GONE
        selCountTv?.text = "${selectedKeys.size} تماس انتخاب شده"
    }

    private fun enterSelection(item: CallItem) {
        selectionMode = true
        selectedKeys.clear()
        selectedKeys.add(keyOf(item))
        updateSelectionBar()
        renderCallList()
    }

    private fun toggleSelection(item: CallItem) {
        val k = keyOf(item)
        if (!selectedKeys.remove(k)) selectedKeys.add(k)
        if (selectedKeys.isEmpty()) selectionMode = false
        updateSelectionBar()
        renderCallList()
    }

    private fun exitSelection() {
        if (!selectionMode && selectedKeys.isEmpty()) return
        selectionMode = false
        selectedKeys.clear()
        updateSelectionBar()
        if (::callListContainer.isInitialized) renderCallList()
    }

    /** برای دکمه‌ی برگشت: اگر در حالت انتخاب بود، فقط از آن خارج می‌شود. */
    fun handleBackPress(): Boolean {
        if (selectionMode) {
            exitSelection()
            return true
        }
        return false
    }

    private fun deleteSelected() {
        val selected = allCalls.filter { selectedKeys.contains(keyOf(it)) }
        if (selected.isEmpty()) {
            exitSelection()
            return
        }
        android.app.AlertDialog.Builder(context)
            .setTitle("حذف تماس‌های انتخاب‌شده")
            .setMessage("${selected.size} تماس از گوشی دوم و گوشی اول حذف شود؟")
            .setPositiveButton("حذف") { _, _ ->
                onBulkDeleteCallLogs(selected, false)
                allCalls.removeAll(selected.toSet())
                selectionMode = false
                selectedKeys.clear()
                updateSelectionBar()
                renderCallList()
                Toast.makeText(context, "${selected.size} تماس حذف شد", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    // ==================== کشیدن انگشت: راست = پیامک ، چپ = حذف ====================
    private fun wrapWithSwipe(row: LinearLayout, item: CallItem): View {
        val wrapper = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val bgLayer = FrameLayout(context).apply { background = roundedBg(Color.TRANSPARENT, 16) }
        val smsHint = TextView(context).apply {
            text = "💬  ارسال پیامک"
            textSize = 13f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), 0, dp(18), 0)
            visibility = View.INVISIBLE
        }
        val delHint = TextView(context).apply {
            text = "حذف  🗑"
            textSize = 13f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), 0, dp(18), 0)
            visibility = View.INVISIBLE
        }
        bgLayer.addView(smsHint, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.LEFT or Gravity.CENTER_VERTICAL
        ))
        bgLayer.addView(delHint, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.RIGHT or Gravity.CENTER_VERTICAL
        ))
        wrapper.addView(bgLayer, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        wrapper.addView(row, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var swiping = false
        var tracking = false
        var lastSign = 0

        row.setOnTouchListener { v, e ->
            if (selectionMode) return@setOnTouchListener false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    swiping = false
                    tracking = true
                    lastSign = 0
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!tracking) return@setOnTouchListener false
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!swiping) {
                        if (Math.abs(dy) > slop && Math.abs(dy) > Math.abs(dx)) {
                            tracking = false
                            return@setOnTouchListener false
                        }
                        if (Math.abs(dx) > slop * 2 && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                            swiping = true
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                            // لمس عادی (کلیک/نگه‌داشتن) لغو می‌شود
                            val cancel = MotionEvent.obtain(e)
                            cancel.action = MotionEvent.ACTION_CANCEL
                            v.onTouchEvent(cancel)
                            cancel.recycle()
                        }
                    }
                    if (swiping) {
                        v.translationX = dx
                        val sign = if (dx > 0f) 1 else if (dx < 0f) -1 else 0
                        if (sign != lastSign) {
                            lastSign = sign
                            if (sign > 0) {
                                bgLayer.background = roundedBg(Color.parseColor("#CC10B981"), 16)
                                smsHint.visibility = View.VISIBLE
                                delHint.visibility = View.INVISIBLE
                            } else if (sign < 0) {
                                bgLayer.background = roundedBg(Color.parseColor("#CCF43F5E"), 16)
                                delHint.visibility = View.VISIBLE
                                smsHint.visibility = View.INVISIBLE
                            }
                        }
                        true
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    tracking = false
                    if (swiping) {
                        swiping = false
                        val dx = v.translationX
                        val threshold = v.width * 0.32f
                        if (dx > threshold) {
                            v.animate().translationX(0f).setDuration(160).withEndAction {
                                bgLayer.background = roundedBg(Color.TRANSPARENT, 16)
                                smsHint.visibility = View.INVISIBLE
                                onSmsToNumber(item.number)
                            }.start()
                        } else if (dx < -threshold) {
                            v.animate().translationX(-v.width.toFloat()).alpha(0f).setDuration(170).withEndAction {
                                onDeleteCallLog(item.number, item.date)
                                allCalls.removeAll { it.number == item.number && it.date == item.date }
                                renderCallList()
                                Toast.makeText(context, "تماس حذف شد", Toast.LENGTH_SHORT).show()
                            }.start()
                        } else {
                            v.animate().translationX(0f).setDuration(150).withEndAction {
                                bgLayer.background = roundedBg(Color.TRANSPARENT, 16)
                                smsHint.visibility = View.INVISIBLE
                                delHint.visibility = View.INVISIBLE
                            }.start()
                        }
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }
        return wrapper
    }

    /** Tap on a call record: compact details sheet with redial and SMS. */
    private fun showCallDetails(item: CallItem) {
        val name = item.name.ifBlank { resolveContactName(item.number) ?: "" }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(18), dp(22), dp(10))
        }
        box.addView(IOS27.avatar(context, name, item.number, 76))
        if (name.isNotBlank()) {
            box.addView(TextView(context).apply {
                text = name
                textSize = 18f
                setTextColor(Color.WHITE)
                typeface = IOS27.fontTitle()
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(2))
            })
        }
        box.addView(TextView(context).apply {
            text = formatLtrPhone(item.number)
            textSize = 14f
            setTextColor(colCyan)
            textDirection = View.TEXT_DIRECTION_LTR
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(6))
        })
        val typeLabel = when (item.callType) {
            2 -> "خروجی"
            3 -> "بی‌پاسخ"
            else -> "ورودی"
        }
        val durSec = (item.duration / 1000).coerceAtLeast(0)
        box.addView(TextView(context).apply {
            text = "$typeLabel  •  ${formatTime(item.date)}  •  ${durSec / 60}:${String.format(Locale.US, "%02d", durSec % 60)}"
            textSize = 12f
            setTextColor(colMuted)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(16))
        })
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fun actionChip(label: String, color: Int, onClick: () -> Unit) = TextView(context).apply {
            text = label
            textSize = 13f
            setTextColor(color)
            typeface = IOS27.fontTitle()
            gravity = Gravity.CENTER
            background = IOS27.withRipple(IOS27.glass(context, 18), 0x26FFFFFF)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { onClick() }
            IOS27.press(this)
        }
        actions.addView(actionChip("تماس مجدد", colEmerald) { onDial(item.number) })
        actions.addView(actionChip("پیامک", colCyan) { onSmsToNumber(item.number) })
        box.addView(actions)
        box.addView(TextView(context).apply {
            text = "حذف این تماس"
            textSize = 11.5f
            setTextColor(colRose)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, 0)
            setOnClickListener { confirmDelete(item) }
        })
        android.app.AlertDialog.Builder(context)
            .setView(box)
            .setNegativeButton("بستن", null)
            .show()
    }

    /** منوی لمس طولانی تماس — شبکهٔ دکمه‌های گرد به سبک تماس سامسونگ. */
    private fun showRowActions(item: CallItem) {
        val savedName = item.name.ifBlank { resolveContactName(item.number) ?: "" }
        val host = context as? android.app.Activity ?: return
        val blocked = BlockedNumbers.isBlocked(context, item.number)
        SamsungActionSheet.show(
            activity = host,
            title = savedName.ifBlank { "شماره ناشناس" },
            subtitle = "\u2066\u200E${formatLtrPhone(item.number)}\u2069",
            avatarText = savedName,
            actions = listOf(
                SamsungActionSheet.Action("📞", "تماس") { onDial(item.number) },
                SamsungActionSheet.Action("💬", "پیامک") { onSmsToNumber(item.number) },
                SamsungActionSheet.Action("📋", "کپی شماره") {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("SamenPro", item.number))
                    android.widget.Toast.makeText(context, "شماره کپی شد", android.widget.Toast.LENGTH_SHORT).show()
                },
                SamsungActionSheet.Action("📲", "سیم ۲") { onDialWithSim(item.number, 1) },
                SamsungActionSheet.Action("👤", "مخاطب") { onSaveContact(item.number) },
                SamsungActionSheet.Action("☑️", "انتخاب") { enterSelection(item) },
                SamsungActionSheet.Action("🗑️", "حذف") { confirmDelete(item) }
            ),
            rows = listOf(
                SamsungActionSheet.Row(
                    "🚫",
                    if (blocked) "رفع بلاک این شماره" else "بلاک کردن شماره",
                    danger = !blocked
                ) {
                    val nowBlocked = BlockedNumbers.toggle(context, item.number)
                    onToggleBlock(item.number, nowBlocked)
                }
            )
        )
    }

    private fun confirmDelete(item: CallItem) {
        android.app.AlertDialog.Builder(context)
            .setTitle("حذف سابقه تماس")
            .setMessage("آیا این تماس (${formatLtrPhone(item.number)}) حذف شود؟")
            .setPositiveButton("حذف") { _, _ ->
                onDeleteCallLog(item.number, item.date)
                allCalls.removeAll { it.number == item.number && it.date == item.date }
                renderCallList()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun showBulkDeleteCallsDialog() {
        if (allCalls.isEmpty()) {
            Toast.makeText(context, "سابقه تماسی برای حذف وجود ندارد", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = allCalls.map { item ->
            val savedName = item.name.ifBlank { resolveContactName(item.number) ?: "" }
            val title = if (savedName.isNotBlank()) "$savedName (${formatLtrPhone(item.number)})" else formatLtrPhone(item.number)
            "$title • ${formatTime(item.date)}"
        }.toTypedArray()
        val checked = BooleanArray(labels.size)
        android.app.AlertDialog.Builder(context)
            .setTitle("حذف دسته‌ای تماس‌ها")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton("حذف انتخاب‌شده‌ها") { _, _ ->
                val selected = mutableListOf<CallItem>()
                for (i in checked.indices) {
                    if (checked[i]) selected.add(allCalls[i])
                }
                if (selected.isNotEmpty()) {
                    onBulkDeleteCallLogs(selected, false)
                    allCalls.removeAll(selected.toSet())
                    renderCallList()
                    Toast.makeText(context, "${selected.size} تماس حذف شد", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("حذف همه") { _, _ ->
                val copy = allCalls.toList()
                onBulkDeleteCallLogs(copy, true)
                allCalls.clear()
                renderCallList()
                Toast.makeText(context, "تمام سابقه تماس‌ها حذف شد", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    /**
     * Wraps phone number with Unicode Left-to-Right Isolate (LRI ... PDI) + LRM
     * so '+' ALWAYS stays on the left side of the number.
     */
    private fun formatLtrPhone(raw: String): String {
        val clean = raw.trim()
        return "\u2066\u200E$clean\u2069"
    }

    private fun formatTime(ts: Long): String {
        if (ts <= 0L) return ""
        return SimpleDateFormat("MM/dd HH:mm", Locale.US).format(Date(ts))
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
