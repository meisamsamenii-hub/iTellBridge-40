package com.bridge.itell

import android.content.Context
import android.graphics.Color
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
    private val onSyncAll: () -> Unit = {}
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
            setPadding(dp(18), dp(10), dp(18), dp(28))
        }

        // ---------- Header ----------
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(16))
        }
        val brandCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        brandCol.addView(TextView(context).apply {
            text = "Samen Pro"
            textSize = 22f
            setTextColor(textColor)
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
            letterSpacing = 0.01f
        })
        brandCol.addView(TextView(context).apply {
            text = if (isHostRole) "میزبان سیم‌کارت • نسخه ۹.۳.۳" else "گوشی اصلی • نسخه ۹.۳.۳"
            textSize = 11.5f
            setTextColor(textDim)
            setPadding(0, dp(3), 0, 0)
        })

        val settingsBtn = TextView(context).apply {
            text = "تنظیمات"
            textSize = 12f
            setTextColor(textColor)
            gravity = Gravity.CENTER
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
            setPadding(dp(16), dp(9), dp(16), dp(9))
            SamenGlass.applyClickable(this, SamenGlass.glass(context, 18, 0x14FFFFFF, 0x08FFFFFF))
            setOnClickListener { onOpenSettingsMenu() }
        }

        val themeBtn = TextView(context).apply {
            text = if (ThemeManager.isDark(context)) "🌙" else "☀️"
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(9), dp(10), dp(9))
            SamenGlass.applyClickable(this, SamenGlass.glass(context, 18, 0x14FFFFFF, 0x08FFFFFF))
            setOnClickListener {
                val next = if (ThemeManager.isDark(context)) ThemeManager.MODE_LIGHT else ThemeManager.MODE_DARK
                ThemeManager.setMode(context, next)
                Toast.makeText(context, if (next == ThemeManager.MODE_DARK) "تم تاریک فعال شد" else "تم روشن فعال شد", Toast.LENGTH_SHORT).show()
                (context as? android.app.Activity)?.recreate()
            }
        }
        header.addView(brandCol)
        header.addView(themeBtn)
        header.addView(settingsBtn)
        root.addView(header)

        // ---------- Hero status card ----------
        val hero = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SamenGlass.glass(context, 28, 0x24FFFFFF, 0x0AFFFFFF, 0x2EFFFFFF)
            setPadding(dp(20), dp(18), dp(20), dp(18))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }

        val heroTop = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDot = View(context).apply {
            background = SamenGlass.ring(context, rose, 2)
            layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(8) }
        }
        val heroLabel = TextView(context).apply {
            text = "وضعیت اتصال"
            textSize = 11.5f
            setTextColor(textDim)
            letterSpacing = 0.06f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        transportBadgeTv = TextView(context).apply {
            text = "آفلاین"
            textSize = 10.5f
            setTextColor(SamenGlass.ACCENT_SOFT)
            setTypeface(null, Typeface.BOLD)
            background = SamenGlass.tinted(context, SamenGlass.ACCENT, 20, 0x22)
            setPadding(dp(11), dp(4), dp(11), dp(4))
        }
        heroTop.addView(statusDot)
        heroTop.addView(heroLabel)
        heroTop.addView(transportBadgeTv)

        statusTitleTv = TextView(context).apply {
            text = if (isHostRole) "سرویس میزبان خاموش است" else "در حال جستجوی گوشی اول..."
            textSize = 20f
            setTextColor(textColor)
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
            setPadding(0, dp(12), 0, dp(4))
        }
        statusSubTv = TextView(context).apply {
            text = "ارتباط محلی و امن بین دو گوشی • اولویت خودکار شبکه"
            textSize = 12.5f
            setTextColor(muted)
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        statsRowTv = TextView(context).apply {
            text = "اپراتور: -   •   باتری: -%"
            textSize = 12f
            setTextColor(0xFFC9DAF5.toInt())
            background = SamenGlass.tinted(context, SamenGlass.ACCENT, 12, 0x14)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        alertBannerTv = TextView(context).apply {
            textSize = 12f
            setTextColor(amber)
            background = SamenGlass.tinted(context, SamenGlass.WARNING, 12, 0x1F)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        mainActionBtn = TextView(context).apply {
            text = if (isHostRole) "روشن کردن سرویس گوشی اول" else "اتصال هوشمند به گوشی اول"
            textSize = 14f
            setTextColor(Color.WHITE)
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
            gravity = Gravity.CENTER
            background = SamenGlass.withRipple(
                if (isHostRole) SamenGlass.successFill(context, 16) else SamenGlass.accentFill(context, 16),
                0x40FFFFFF
            )
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
            setOnClickListener { onToggleService() }
        }

        hero.addView(heroTop)
        hero.addView(statusTitleTv)
        hero.addView(statusSubTv)
        hero.addView(statsRowTv)
        hero.addView(alertBannerTv)
        hero.addView(mainActionBtn)
        root.addView(hero)

        // بخش «دستگاه‌ها» طبق درخواست کاربر حذف شد.

        // ---------- Remote network tiles ----------
        if (!isHostRole) {
            root.addView(sectionHeader("شبکه گوشی اول"))
            val netRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(18) }
            }

            fun createUniformTile(
                labelText: String,
                valueText: String,
                onClick: () -> Unit
            ): Pair<LinearLayout, Pair<TextView, TextView>> {
                val tile = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = SamenGlass.withRipple(SamenGlass.glass(context, 20))
                    setPadding(dp(6), dp(16), dp(6), dp(14))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                    setOnClickListener { onClick() }
                }
                val valueTv = TextView(context).apply {
                    text = valueText
                    textSize = 12f
                    setTextColor(rose)
                    setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
                    gravity = Gravity.CENTER
                    maxLines = 2
                }
                val labelTv = TextView(context).apply {
                    text = labelText
                    textSize = 10.5f
                    setTextColor(textDim)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(8), 0, 0)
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
            val btTile = createUniformTile("اینترنت بلوتوث", "خاموش") {
                isHostBtTetherOn = !isHostBtTetherOn
                onToggleHostBtTether(isHostBtTetherOn)
            }
            hostBtTileIcon = btTile.second.first
            hostBtTileLabel = btTile.second.second
            hostBtTileLabel?.setPadding(0, 0, 0, 0)

            netRow.addView(dataTile.first)
            netRow.addView(hotspotTile.first)
            netRow.addView(btTile.first)
            root.addView(netRow)
        }

        // ---------- Latest OTP ----------
        latestOtpTv = TextView(context).apply {
            textSize = 12f
            setTextColor(emerald)
            background = SamenGlass.tinted(context, emerald, 14, 0x1C)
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
        val quickRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        quickRow.addView(quickAction("همگام‌سازی", "پیامک، تماس، مخاطبین") { onSyncAll() })
        quickRow.addView(quickAction("تنظیمات", "صدا، شبکه، لایسنس") { onOpenSettingsMenu() })
        root.addView(quickRow)

        scroll.addView(root)
        return scroll
    }

    // ---------- Public state API (unchanged) ----------
    fun updateHostNetworkState(
        dataEnabled: Boolean,
        hotspotEnabled: Boolean,
        btTetherEnabled: Boolean = isHostBtTetherOn
    ) {
        isHostDataOn = dataEnabled
        isHostHotspotOn = hotspotEnabled
        isHostBtTetherOn = btTetherEnabled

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
        battery: Int = -1
    ) {
        statusDot.background = SamenGlass.ring(context, if (connected) emerald else rose, 2)
        statusTitleTv.text = if (connected) "متصل و آماده" else if (isHostRole) "سرویس متوقف" else "در حال جستجوی خودکار..."
        transportBadgeTv.text = transportLabel
        statusSubTv.text = subtitle
        if (::hostDeviceStateTv.isInitialized) {
            hostDeviceStateTv.text = if (connected) "متصل" else "آفلاین"
            hostDeviceStateTv.setTextColor(if (connected) emerald else muted)
        }
        if (connected && battery >= 0) {
            statsRowTv.text = "اپراتور: $operatorName   •   باتری گوشی اول: $battery%"
            statsRowTv.visibility = View.VISIBLE
        } else {
            statsRowTv.visibility = View.GONE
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

    private fun quickAction(title: String, subtitle: String, onClick: () -> Unit): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = SamenGlass.withRipple(SamenGlass.glass(context, 20))
            setPadding(dp(14), dp(13), dp(14), dp(13))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
            setOnClickListener { onClick() }
        }
        card.addView(TextView(context).apply {
            text = title
            textSize = 13f
            setTextColor(textColor)
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
        })
        card.addView(TextView(context).apply {
            text = subtitle
            textSize = 10.5f
            setTextColor(textDim)
            setPadding(0, dp(4), 0, 0)
        })
        return card
    }

    private fun dp(v: Int): Int = SamenGlass.dp(context, v)
}
