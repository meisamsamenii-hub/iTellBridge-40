package com.bridge.itell

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Samen Pro 9.0 — Midnight Glass dashboard.
 * Same public API as the previous dashboard, visually rebuilt with the glass design system.
 */
class DashboardProManager(
    private val context: Context,
    private val isHostRole: Boolean,
    private val isDark: Boolean = true,
    private val onToggleService: () -> Unit,
    private val onToggleHostData: (Boolean) -> Unit = {},
    private val onToggleHostHotspot: (Boolean) -> Unit = {},
    private val onToggleHostBtTether: (Boolean) -> Unit = {},
    private val onOpenSettingsMenu: () -> Unit,
    private val onOpenConnections: () -> Unit = {},
    private val onSyncAll: () -> Unit = {},
    private val onDisconnect: () -> Unit = {},
    private val onReconnect: () -> Unit = {},
    private val onOpenTab: (Int) -> Unit = {}
) {

    private lateinit var statusDot: View
    private lateinit var statusTitleTv: TextView
    private lateinit var statusSubTv: TextView
    private lateinit var transportBadgeTv: TextView
    private lateinit var statsRowTv: TextView
    private lateinit var alertBannerTv: TextView
    private lateinit var mainActionBtn: TextView
    private lateinit var latestOtpTv: TextView
    private lateinit var hostDeviceStateTv: TextView
    private lateinit var thisDeviceStateTv: TextView
    private lateinit var linkFlow: LinkFlowView
    private lateinit var metaIpTv: TextView
    private lateinit var metaBatteryTv: TextView
    private lateinit var metaNetTv: TextView
    private lateinit var metaDurationTv: TextView
    private lateinit var secondaryRow: LinearLayout
    private lateinit var btnDisconnect: TextView
    private lateinit var btnReconnect: TextView

    private var connectedNow = false
    private var sessionStartMs = 0L
    private val uiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val sessionTicker = object : Runnable {
        override fun run() {
            if (!connectedNow || sessionStartMs <= 0L) return
            updateDuration()
            uiHandler.postDelayed(this, 1000)
        }
    }

    private var hostDataTileIcon: TextView? = null
    private var hostDataTileLabel: TextView? = null
    private var hostHotspotTileIcon: TextView? = null
    private var hostHotspotTileLabel: TextView? = null
    private var hostBtTileIcon: TextView? = null
    private var hostBtTileLabel: TextView? = null

    private var isHostDataOn: Boolean = false
    private var isHostHotspotOn: Boolean = false
    private var isHostBtTetherOn: Boolean = false

    private val accent = if (isDark) SamenGlass.ACCENT else ThemeManager.Light.ACCENT
    private val emerald = if (isDark) SamenGlass.SUCCESS else ThemeManager.Light.SUCCESS
    private val amber = if (isDark) SamenGlass.WARNING else ThemeManager.Light.WARNING
    private val rose = if (isDark) SamenGlass.DANGER else ThemeManager.Light.DANGER
    private val cyan = if (isDark) SamenGlass.ACCENT_SOFT else ThemeManager.Light.ACCENT_SOFT
    private val muted = if (isDark) SamenGlass.TEXT_MUTED else ThemeManager.Light.TEXT_MUTED
    private val textColor = if (isDark) SamenGlass.TEXT else ThemeManager.Light.TEXT
    private val textDim = if (isDark) SamenGlass.TEXT_DIM else ThemeManager.Light.TEXT_DIM
    private val bgColor = if (isDark) SamenGlass.BG else ThemeManager.Light.BG
    private val surfaceColor = if (isDark) SamenGlass.SURFACE else ThemeManager.Light.SURFACE

    fun buildRootView(): View {
        val scroll = ScrollView(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            isFillViewport = true
            clipToPadding = false
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(10), dp(18), dp(28))
        }

        // ---------- Header ----------
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(14))
        }
        val brandCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        brandCol.addView(TextView(context).apply {
            text = "Samen Pro"
            textSize = 24f
            setTextColor(textColor)
            typeface = IOS27.fontTitle()
            letterSpacing = -0.01f
        })
        brandCol.addView(TextView(context).apply {
            text = if (isHostRole) "میزبان سیم‌کارت • نسخه ۱۰.۰" else "گوشی همراه • نسخه ۱۰.۰"
            textSize = 11.5f
            setTextColor(textDim)
            setPadding(0, dp(2), 0, 0)
        })

        val themeBtn = IOS27.iconButton(
            context,
            if (ThemeManager.isDark(context)) IOS27.Icon.DASHBOARD else IOS27.Icon.DASHBOARD,
            18,
            IOS27.muted(context),
            IOS27.glass(context, 22)
        ).apply {
            contentDescription = "تغییر تم روشن و تاریک"
            setOnClickListener {
                val next = if (ThemeManager.isDark(context)) ThemeManager.MODE_LIGHT else ThemeManager.MODE_DARK
                ThemeManager.setMode(context, next)
                Toast.makeText(context, if (next == ThemeManager.MODE_DARK) "تم تاریک فعال شد" else "تم روشن فعال شد", Toast.LENGTH_SHORT).show()
                (context as? android.app.Activity)?.recreate()
            }
        }
        val settingsBtn = IOS27.iconButton(
            context, IOS27.Icon.MORE, 18, IOS27.text(context), IOS27.glass(context, 22)
        ).apply {
            contentDescription = "تنظیمات"
            setOnClickListener { onOpenSettingsMenu() }
        }
        header.addView(brandCol)
        header.addView(themeBtn)
        header.addView(settingsBtn)
        root.addView(header)

        // ---------- Hero connection card ----------
        val hero = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = IOS27.glass(context, 30, 0x24FFFFFF, 0x0AFFFFFF, 0x26FFFFFF)
            setPadding(dp(20), dp(18), dp(20), dp(18))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }

        val heroTop = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDot = View(context).apply {
            background = IOS27.ring(context, rose, 2)
            layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(8) }
        }
        val heroLabel = TextView(context).apply {
            text = "وضعیت اتصال"
            textSize = 11f
            setTextColor(textDim)
            letterSpacing = 0.06f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        transportBadgeTv = TextView(context).apply {
            text = "آفلاین"
            textSize = 10.5f
            setTextColor(IOS27.ACCENT_SOFT)
            typeface = IOS27.fontTitle()
            background = IOS27.tinted(context, IOS27.ACCENT, 20, 0x22)
            setPadding(dp(11), dp(4), dp(11), dp(4))
        }
        heroTop.addView(statusDot)
        heroTop.addView(heroLabel)
        heroTop.addView(transportBadgeTv)

        statusTitleTv = TextView(context).apply {
            text = if (isHostRole) "سرویس میزبان خاموش است" else "در حال جستجوی گوشی اول..."
            textSize = 22f
            setTextColor(textColor)
            typeface = IOS27.fontTitle()
            setPadding(0, dp(12), 0, dp(3))
        }
        statusSubTv = TextView(context).apply {
            text = "ارتباط محلی و امن بین دو گوشی • اولویت خودکار شبکه"
            textSize = 12.5f
            setTextColor(muted)
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        statsRowTv = TextView(context).apply {
            text = "اپراتور: -   •   باتری: -%"
            textSize = 11.5f
            setTextColor(IOS27.muted(context))
            background = IOS27.glass(context, 14, 0x12FFFFFF, 0x06FFFFFF)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        alertBannerTv = TextView(context).apply {
            textSize = 11.5f
            setTextColor(amber)
            background = IOS27.tinted(context, IOS27.WARNING, 14, 0x1F)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(9) }
        }
        mainActionBtn = TextView(context).apply {
            text = if (isHostRole) "روشن کردن سرویس گوشی اول" else "اتصال هوشمند به گوشی اول"
            textSize = 14f
            setTextColor(Color.WHITE)
            typeface = IOS27.fontTitle()
            gravity = Gravity.CENTER
            background = if (isHostRole) {
                IOS27.withRipple(IOS27.successFill(context, 20), 0x40FFFFFF)
            } else {
                IOS27.withRipple(IOS27.fill(context, 20), 0x40FFFFFF)
            }
            setPadding(dp(16), dp(15), dp(16), dp(15))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
            setOnClickListener { onToggleService() }
        }

        hero.addView(heroTop)
        hero.addView(statusTitleTv)
        hero.addView(statusSubTv)

        // ---------- Two-device link panel (animated flow) ----------
        val linkPanel = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(16), 0, dp(2))
        }
        val thisTile = linkDevice(
            tag = if (isHostRole) "SIM HOST" else "CLIENT",
            model = if (Build.MODEL.isNullOrBlank()) "این گوشی" else Build.MODEL,
            role = if (isHostRole) "گوشی اول • میزبان" else "گوشی دوم",
            stateText = "فعال",
            stateColor = emerald
        )
        thisDeviceStateTv = thisTile.second
        linkFlow = LinkFlowView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(50), dp(78))
        }
        val otherTile = linkDevice(
            tag = if (isHostRole) "CLIENT" else "SIM HOST",
            model = if (isHostRole) "گوشی دوم" else "گوشی اول",
            role = if (isHostRole) "کلاینت متصل" else "میزبان سیم‌کارت",
            stateText = "آفلاین",
            stateColor = muted
        )
        hostDeviceStateTv = otherTile.second
        linkPanel.addView(thisTile.first)
        linkPanel.addView(linkFlow)
        linkPanel.addView(otherTile.first)
        hero.addView(linkPanel)

        // ---------- Live link metadata ----------
        val metaA = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        metaIpTv = metaCell(metaA, IOS27.Icon.WIFI, "IP دستگاه اول", "—")
        metaBatteryTv = metaCell(metaA, IOS27.Icon.BATTERY, "باتری گوشی اول", "—")
        val metaB = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        metaNetTv = metaCell(metaB, IOS27.Icon.WIFI, "اینترنت گوشی اول", "—")
        metaDurationTv = metaCell(metaB, IOS27.Icon.CHECK, "مدت اتصال", "—")
        hero.addView(metaA)
        hero.addView(metaB)
        hero.addView(statsRowTv)
        hero.addView(alertBannerTv)
        hero.addView(mainActionBtn)

        secondaryRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }
        btnDisconnect = heroChip("قطع اتصال", rose, 0x1FF43F5E) { onDisconnect() }
        btnReconnect = heroChip("اتصال مجدد", IOS27.ACCENT_SOFT, 0x221677F9) { onReconnect() }
        secondaryRow.addView(btnDisconnect)
        secondaryRow.addView(btnReconnect)
        hero.addView(secondaryRow)
        root.addView(hero)

        // ---------- Remote network tiles ----------
        if (!isHostRole) {
            root.addView(sectionHeader("شبکه گوشی اول"))
            val netRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(16) }
            }

            fun createUniformTile(
                labelText: String,
                valueText: String,
                onClick: () -> Unit
            ): Pair<LinearLayout, Pair<TextView, TextView>> {
                val tile = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = IOS27.withRipple(IOS27.glass(context, 22))
                    setPadding(dp(6), dp(15), dp(6), dp(13))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                    setOnClickListener { onClick() }
                    IOS27.press(this)
                }
                val valueTv = TextView(context).apply {
                    text = valueText
                    textSize = 12f
                    setTextColor(rose)
                    typeface = IOS27.fontTitle()
                    gravity = Gravity.CENTER
                    maxLines = 2
                }
                val labelTv = TextView(context).apply {
                    text = labelText
                    textSize = 10f
                    setTextColor(textDim)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(7), 0, 0)
                    maxLines = 1
                }
                tile.addView(valueTv)
                tile.addView(labelTv)
                return Pair(tile, Pair(valueTv, labelTv))
            }

            val dataTile = createUniformTile("اینترنت", "خاموش") {
                isHostDataOn = !isHostDataOn
                onToggleHostData(isHostDataOn)
            }
            hostDataTileIcon = dataTile.second.first
            hostDataTileLabel = dataTile.second.second
            val hotspotTile = createUniformTile("هات‌اسپات", "خاموش") {
                isHostHotspotOn = !isHostHotspotOn
                onToggleHostHotspot(isHostHotspotOn)
            }
            hostHotspotTileIcon = hotspotTile.second.first
            hostHotspotTileLabel = hotspotTile.second.second
            val btTile = createUniformTile("بلوتوث", "خاموش") {
                isHostBtTetherOn = !isHostBtTetherOn
                onToggleHostBtTether(isHostBtTetherOn)
            }
            hostBtTileIcon = btTile.second.first
            hostBtTileLabel = btTile.second.second
            hostBtTileLabel?.setPadding(0, dp(7), 0, 0)

            netRow.addView(dataTile.first)
            netRow.addView(hotspotTile.first)
            netRow.addView(btTile.first)
            root.addView(netRow)
        }

        // ---------- Latest OTP ----------
        latestOtpTv = TextView(context).apply {
            textSize = 11.5f
            setTextColor(emerald)
            background = IOS27.tinted(context, IOS27.SUCCESS, 16, 0x1C)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        root.addView(latestOtpTv)

        // ---------- Quick actions ----------
        root.addView(sectionHeader("دسترسی سریع"))
        val quickScroll = android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }
        val quickRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        quickRow.addView(quickAction("تماس‌ها", "سابقه تماس", IOS27.Icon.CALLS) { onOpenTab(1) })
        quickRow.addView(quickAction("شماره‌گیر", "تماس و USSD", IOS27.Icon.DIALER) { onOpenTab(2) })
        quickRow.addView(quickAction("پیامک", "گفتگو و گروهی", IOS27.Icon.SMS) { onOpenTab(3) })
        quickRow.addView(quickAction("مخاطبین", "همگام‌سازی و جستجو", IOS27.Icon.CONTACTS) { onOpenTab(4) })
        quickRow.addView(quickAction("تنظیمات", "صدا، شبکه و نمایش", IOS27.Icon.MORE) { onOpenSettingsMenu() })
        quickScroll.addView(quickRow)
        root.addView(quickScroll)

        scroll.addView(root)
        return scroll
    }

    /** Compact device tile for the two-phone link card. */
    private fun linkDevice(
        tag: String,
        model: String,
        role: String,
        stateText: String,
        stateColor: Int
    ): Pair<LinearLayout, TextView> {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = IOS27.glass(context, 20, 0x1FFFFFFF, 0x08FFFFFF)
            setPadding(dp(8), dp(12), dp(8), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        card.addView(TextView(context).apply {
            text = tag
            textSize = 8.5f
            setTextColor(IOS27.ACCENT_SOFT)
            letterSpacing = 0.08f
            typeface = IOS27.fontTitle()
            gravity = Gravity.CENTER
        })
        card.addView(IOS27.avatar(context, model, model, 36).apply {
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(8)
            }
        })
        card.addView(TextView(context).apply {
            text = model
            textSize = 11.5f
            setTextColor(textColor)
            typeface = IOS27.fontTitle()
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(7), 0, 0)
        })
        card.addView(TextView(context).apply {
            text = role
            textSize = 9.5f
            setTextColor(textDim)
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(0, dp(2), 0, 0)
        })
        val state = TextView(context).apply {
            text = stateText
            textSize = 10f
            setTextColor(stateColor)
            typeface = IOS27.fontTitle()
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        }
        card.addView(state)
        return Pair(card, state)
    }

    /** Small glass cell with icon, label and live value. */
    private fun metaCell(parent: LinearLayout, icon: IOS27.Icon, label: String, value: String): TextView {
        val cell = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = IOS27.glass(context, 14, 0x14FFFFFF, 0x06FFFFFF)
            setPadding(dp(9), dp(8), dp(9), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }
        cell.addView(IOS27.icon(context, icon, 13, IOS27.dim(context)).apply {
            layoutParams = LinearLayout.LayoutParams(dp(13), dp(13)).apply { marginEnd = dp(6) }
        })
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(context).apply {
            text = label
            textSize = 8.5f
            setTextColor(textDim)
            maxLines = 1
        })
        val valueTv = TextView(context).apply {
            text = value
            textSize = 11.5f
            setTextColor(textColor)
            typeface = IOS27.fontTitle()
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        col.addView(valueTv)
        cell.addView(col)
        parent.addView(cell)
        return valueTv
    }

    /** Secondary action chip under the primary connect button. */
    private fun heroChip(label: String, fg: Int, bgAlpha: Int, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            textSize = 12.5f
            setTextColor(fg)
            typeface = IOS27.fontTitle()
            gravity = Gravity.CENTER
            background = IOS27.withRipple(IOS27.tinted(context, fg, 16, bgAlpha), 0x26FFFFFF)
            setPadding(dp(10), dp(11), dp(10), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { onClick() }
            IOS27.press(this)
        }

    /**
     * Animated link between the two phone tiles. Three soft dots travel along a
     * hairline when the session is live. Motion can be switched off globally
     * (low power mode), and then the view stays static.
     */
    inner class LinkFlowView(context: Context) : View(context) {
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1).toFloat()
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private var phase = 0f
        private var active = false
        private val step = object : Runnable {
            override fun run() {
                if (!active || !IOS27.motionEnabled(context)) return
                phase = (phase + 0.02f) % 1f
                invalidate()
                postDelayed(this, 40)
            }
        }

        fun setActive(value: Boolean) {
            if (active == value) return
            active = value
            removeCallbacks(step)
            phase = 0f
            if (active && IOS27.motionEnabled(context)) post(step)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val cy = height / 2f
            val left = width * 0.12f
            val right = width * 0.88f
            linePaint.color = if (active) 0x551677F9 else 0x22FFFFFF
            canvas.drawLine(left, cy, right, cy, linePaint)
            if (active) {
                for (i in 0..2) {
                    val t = (phase + i / 3f) % 1f
                    val x = left + (right - left) * t
                    dotPaint.color = if (i == 0) IOS27.SUCCESS else IOS27.ACCENT_SOFT
                    canvas.drawCircle(x, cy, dp(2.5f.toInt()).toFloat(), dotPaint)
                }
            } else {
                dotPaint.color = 0x44FFFFFF
                canvas.drawCircle((left + right) / 2f, cy, dp(2).toFloat(), dotPaint)
            }
        }
    }


    // ---------- Public state API ----------
    fun updateHostNetworkState(
        dataEnabled: Boolean,
        hotspotEnabled: Boolean,
        btTetherEnabled: Boolean = isHostBtTetherOn
    ) {
        isHostDataOn = dataEnabled
        isHostHotspotOn = hotspotEnabled
        isHostBtTetherOn = btTetherEnabled

        if (::metaNetTv.isInitialized) {
            metaNetTv.text = when {
                dataEnabled -> "اینترنت روشن"
                hotspotEnabled -> "هات‌اسپات روشن"
                btTetherEnabled -> "بلوتوث روشن"
                else -> "خاموش"
            }
            metaNetTv.setTextColor(if (dataEnabled || hotspotEnabled || btTetherEnabled) emerald else muted)
        }

        hostDataTileIcon?.text = if (dataEnabled) "روشن" else "خاموش"
        hostDataTileIcon?.setTextColor(if (dataEnabled) emerald else rose)
        hostDataTileLabel?.text = "اینترنت"

        hostHotspotTileIcon?.text = if (hotspotEnabled) "روشن" else "خاموش"
        hostHotspotTileIcon?.setTextColor(if (hotspotEnabled) emerald else amber)
        hostHotspotTileLabel?.text = "هات‌اسپات"

        hostBtTileIcon?.text = if (btTetherEnabled) "روشن" else "خاموش"
        hostBtTileIcon?.setTextColor(if (btTetherEnabled) emerald else muted)
        hostBtTileLabel?.text = "اینترنت بلوتوث"
    }

    fun updateConnectionState(
        connected: Boolean,
        transportLabel: String,
        subtitle: String,
        operatorName: String = "-",
        battery: Int = -1,
        ip: String = "",
        internet: Boolean? = null
    ) {
        connectedNow = connected
        statusDot.background = SamenGlass.ring(context, if (connected) emerald else rose, 2)
        statusTitleTv.text = if (connected) "متصل و آماده" else if (isHostRole) "سرویس متوقف" else "در حال جستجوی خودکار..."
        transportBadgeTv.text = transportLabel
        statusSubTv.text = subtitle
        if (::hostDeviceStateTv.isInitialized) {
            hostDeviceStateTv.text = if (connected) "متصل" else "آفلاین"
            hostDeviceStateTv.setTextColor(if (connected) emerald else muted)
        }
        if (::linkFlow.isInitialized) linkFlow.setActive(connected)
        if (::metaIpTv.isInitialized) {
            metaIpTv.text = ip.ifBlank { "—" }
            metaBatteryTv.text = if (battery >= 0) "$battery%" else "—"
            metaBatteryTv.setTextColor(if (battery in 0..20) amber else textColor)
            metaNetTv.text = when (internet) {
                true -> "متصل"
                false -> "قطع"
                null -> if (connected) "نامشخص" else "—"
            }
            metaNetTv.setTextColor(if (internet == false) rose else if (internet == true) emerald else muted)
        }
        if (connected) {
            if (sessionStartMs <= 0L) {
                sessionStartMs = System.currentTimeMillis()
                uiHandler.removeCallbacks(sessionTicker)
                uiHandler.post(sessionTicker)
            }
            updateDuration()
        } else {
            sessionStartMs = 0L
            uiHandler.removeCallbacks(sessionTicker)
            if (::metaDurationTv.isInitialized) metaDurationTv.text = "—"
        }
        if (::secondaryRow.isInitialized) {
            secondaryRow.visibility = View.VISIBLE
            btnDisconnect.visibility = if (connected) View.VISIBLE else View.GONE
            btnReconnect.visibility = if (connected) View.GONE else View.VISIBLE
        }
        if (connected && battery >= 0) {
            statsRowTv.text = "اپراتور: $operatorName   •   باتری گوشی اول: $battery%"
            statsRowTv.visibility = View.VISIBLE
        } else {
            statsRowTv.visibility = View.GONE
        }
    }

    private fun updateDuration() {
        if (!::metaDurationTv.isInitialized) return
        if (sessionStartMs <= 0L) {
            metaDurationTv.text = "—"
            return
        }
        val sec = ((System.currentTimeMillis() - sessionStartMs) / 1000).coerceAtLeast(0)
        metaDurationTv.text = if (sec >= 3600) {
            String.format(java.util.Locale.US, "%d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60)
        } else {
            String.format(java.util.Locale.US, "%02d:%02d", sec / 60, sec % 60)
        }
    }

    fun showSelfHealingAlert(message: String?) {
        if (message.isNullOrBlank()) {
            alertBannerTv.visibility = View.GONE
        } else {
            alertBannerTv.text = message
            alertBannerTv.visibility = View.VISIBLE
        }
    }

    fun updateLatestOtp(code: String, sender: String) {
        if (::latestOtpTv.isInitialized) {
            latestOtpTv.text = "کد تایید $code از $sender — کپی شد"
            latestOtpTv.setTextColor(emerald)
            latestOtpTv.visibility = View.VISIBLE
        }
    }

    // ---------- Builders ----------
    private fun sectionHeader(title: String): TextView = TextView(context).apply {
        text = title
        textSize = 12f
        setTextColor(textDim)
        letterSpacing = 0.06f
        setPadding(dp(4), 0, dp(4), dp(10))
    }

    private fun divider(): View = View(context).apply {
        setBackgroundColor(0x14FFFFFF)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
            setMargins(dp(16), 0, dp(16), 0)
        }
    }

    private fun deviceRow(title: String, subtitle: String, dotColor: Int): Pair<LinearLayout, TextView> {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val dot = View(context).apply {
            background = SamenGlass.ring(context, dotColor, 2)
            layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(10) }
        }
        val info = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        info.addView(TextView(context).apply {
            text = title
            textSize = 13.5f
            setTextColor(textColor)
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
        })
        info.addView(TextView(context).apply {
            text = subtitle
            textSize = 11.5f
            setTextColor(textDim)
            setPadding(0, dp(3), 0, 0)
        })
        val state = TextView(context).apply {
            text = "آفلاین"
            textSize = 11.5f
            setTextColor(muted)
            setTypeface(null, Typeface.BOLD)
        }
        row.addView(dot)
        row.addView(info)
        row.addView(state)
        return Pair(row, state)
    }

    private fun actionRow(title: String, subtitle: String, onClick: () -> Unit): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            SamenGlass.applyClickable(this, GradientDrawable().apply { setColor(Color.TRANSPARENT) })
            setOnClickListener { onClick() }
        }
        val info = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        info.addView(TextView(context).apply {
            text = title
            textSize = 13.5f
            setTextColor(accent)
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
        })
        info.addView(TextView(context).apply {
            text = subtitle
            textSize = 11.5f
            setTextColor(textDim)
            setPadding(0, dp(3), 0, 0)
        })
        row.addView(info)
        row.addView(TextView(context).apply {
            text = "‹"
            textSize = 18f
            setTextColor(textDim)
        })
        return row
    }

    private fun quickAction(title: String, subtitle: String, kind: IOS27.Icon, onClick: () -> Unit): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = IOS27.withRipple(IOS27.glass(context, 22))
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(dp(104), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            }
            setOnClickListener { onClick() }
            IOS27.press(this)
        }
        card.addView(IOS27.icon(context, kind, 20, IOS27.accent(context)))
        card.addView(TextView(context).apply {
            text = title
            textSize = 12.5f
            setTextColor(textColor)
            typeface = IOS27.fontTitle()
            setPadding(0, dp(9), 0, 0)
        })
        card.addView(TextView(context).apply {
            text = subtitle
            textSize = 9.5f
            setTextColor(textDim)
            setPadding(0, dp(3), 0, 0)
            maxLines = 2
        })
        return card
    }


    private fun dp(v: Int): Int = SamenGlass.dp(context, v)
}
