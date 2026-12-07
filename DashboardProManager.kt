package com.bridge.itell

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Samen Pro v12.0 - Clean Commercial Dashboard
 * Equal-sized 3-column remote network control tiles (Mobile Data, Hotspot, Bluetooth Tethering)
 */
class DashboardProManager(
    private val context: Context,
    private val isHostRole: Boolean,
    private val onToggleService: () -> Unit,
    private val onToggleHostData: (Boolean) -> Unit = {},
    private val onToggleHostHotspot: (Boolean) -> Unit = {},
    private val onToggleHostBtTether: (Boolean) -> Unit = {},
    private val onOpenSettingsMenu: () -> Unit
) {
    private lateinit var statusDot: View
    private lateinit var statusTitleTv: TextView
    private lateinit var statusSubTv: TextView
    private lateinit var transportBadgeTv: TextView
    private lateinit var statsRowTv: TextView
    private lateinit var alertBannerTv: TextView
    private lateinit var mainActionBtn: TextView
    private lateinit var latestOtpTv: TextView
    private var hostDataTileIcon: TextView? = null
    private var hostDataTileLabel: TextView? = null
    private var hostHotspotTileIcon: TextView? = null
    private var hostHotspotTileLabel: TextView? = null
    private var hostBtTileIcon: TextView? = null
    private var hostBtTileLabel: TextView? = null
    private var isHostDataOn: Boolean = false
    private var isHostHotspotOn: Boolean = false
    private var isHostBtTetherOn: Boolean = false

    private val colBg = Color.parseColor("#0B1120")
    private val colCard = Color.parseColor("#162036")
    private val colCyan = Color.parseColor("#38BDF8")
    private val colEmerald = Color.parseColor("#10B981")
    private val colAmber = Color.parseColor("#F59E0B")
    private val colRose = Color.parseColor("#F43F5E")
    private val colMuted = Color.parseColor("#94A3B8")

    fun buildRootView(): View {
        val scroll = ScrollView(context).apply {
            setBackgroundColor(colBg)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            isFillViewport = true
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(24))
        }

        // Top Header: Brand + Settings Gear (⚙️)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(14))
        }
        val brand = TextView(context).apply {
            text = if (isHostRole) "Samen Pro • گوشی اول" else "Samen Pro"
            textSize = 21f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val settingsBtn = TextView(context).apply {
            text = "⚙️ تنظیمات"
            textSize = 13f
            setTextColor(colCyan)
            setTypeface(null, Typeface.BOLD)
            background = GradientDrawable().apply {
                setColor(colCard)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#263554"))
            }
            setPadding(dp(14), dp(9), dp(14), dp(9))
            setOnClickListener { onOpenSettingsMenu() }
        }
        header.addView(brand)
        header.addView(settingsBtn)
        root.addView(header)

        // 1. Hero Status Card
        val hero = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(colCard)
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.parseColor("#263554"))
            }
            setPadding(dp(18), dp(18), dp(18), dp(18))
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
            background = roundedBg(colRose, 6)
            layoutParams = LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(8) }
        }
        statusTitleTv = TextView(context).apply {
            text = if (isHostRole) "سرویس میزبان خاموش است" else "در حال جستجوی خودکار گوشی اول..."
            textSize = 16f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        transportBadgeTv = TextView(context).apply {
            text = "آفلاین"
            textSize = 11.5f
            setTextColor(colCyan)
            background = roundedBg(Color.parseColor("#0B1120"), 10)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        heroTop.addView(statusDot)
        heroTop.addView(statusTitleTv)
        heroTop.addView(transportBadgeTv)

        statusSubTv = TextView(context).apply {
            text = "اتصال امن AES-256 • اولویت خودکار شبکه"
            textSize = 12.5f
            setTextColor(colMuted)
            setPadding(0, dp(6), 0, dp(10))
        }

        statsRowTv = TextView(context).apply {
            text = "اپراتور: -   •   باتری: -%"
            textSize = 13f
            setTextColor(Color.parseColor("#E2E8F0"))
            visibility = View.GONE
        }

        alertBannerTv = TextView(context).apply {
            textSize = 12f
            setTextColor(colAmber)
            background = roundedBg(Color.parseColor("#F59E0B22"), 10)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        mainActionBtn = TextView(context).apply {
            text = if (isHostRole) "▶ روشن کردن سرویس گوشی اول" else "🔄 اتصال هوشمند به گوشی اول"
            textSize = 14f
            setTextColor(Color.BLACK)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = roundedBg(colEmerald, 14)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
            setOnClickListener { onToggleService() }
        }

        hero.addView(heroTop)
        hero.addView(statusSubTv)
        hero.addView(statsRowTv)
        hero.addView(alertBannerTv)
        hero.addView(mainActionBtn)
        root.addView(hero)

        // 2. Equal-Sized 3-Column Remote Host Network Controls
        if (!isHostRole) {
            val netRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                isBaselineAligned = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(14) }
            }

            fun createUniformTile(
                iconText: String,
                labelText: String,
                labelColor: Int,
                onClick: () -> Unit
            ): Pair<LinearLayout, Pair<TextView, TextView>> {
                val tile = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        setColor(colCard)
                        cornerRadius = dp(16).toFloat()
                        setStroke(dp(1), Color.parseColor("#24324D"))
                    }
                    setPadding(dp(6), dp(14), dp(6), dp(14))
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        1f
                    ).apply {
                        setMargins(dp(4), 0, dp(4), 0)
                    }
                    setOnClickListener { onClick() }
                }
                val iconTv = TextView(context).apply {
                    text = iconText
                    textSize = 20f
                    gravity = Gravity.CENTER
                }
                val lblTv = TextView(context).apply {
                    text = labelText
                    textSize = 11.5f
                    setTextColor(labelColor)
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    minLines = 2
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(6), 0, 0)
                }
                tile.addView(iconTv)
                tile.addView(lblTv)
                return Pair(tile, Pair(iconTv, lblTv))
            }

            val (dataTile, dataViews) = createUniformTile("🌐", "اینترنت\nگوشی اول", colCyan) {
                onToggleHostData(!isHostDataOn)
            }
            hostDataTileIcon = dataViews.first
            hostDataTileLabel = dataViews.second

            val (hotspotTile, hotspotViews) = createUniformTile("📡", "هات‌اسپات\nگوشی اول", colEmerald) {
                onToggleHostHotspot(!isHostHotspotOn)
            }
            hostHotspotTileIcon = hotspotViews.first
            hostHotspotTileLabel = hotspotViews.second

            val (btTetherTile, btViews) = createUniformTile("🔵", "اینترنت\nبلوتوث", colCyan) {
                onToggleHostBtTether(!isHostBtTetherOn)
            }
            hostBtTileIcon = btViews.first
            hostBtTileLabel = btViews.second

            netRow.addView(dataTile)
            netRow.addView(hotspotTile)
            netRow.addView(btTetherTile)
            root.addView(netRow)
        }

        scroll.addView(root)
        return scroll
    }

    fun updateHostNetworkState(
        dataEnabled: Boolean,
        hotspotEnabled: Boolean,
        btTetherEnabled: Boolean = isHostBtTetherOn
    ) {
        isHostDataOn = dataEnabled
        isHostHotspotOn = hotspotEnabled
        isHostBtTetherOn = btTetherEnabled

        hostDataTileLabel?.text = if (dataEnabled) "اینترنت اول\nروشن ✅" else "اینترنت اول\nخاموش ⛔"
        hostDataTileLabel?.setTextColor(if (dataEnabled) colEmerald else colRose)

        hostHotspotTileLabel?.text = if (hotspotEnabled) "هات‌اسپات\nروشن 📶" else "هات‌اسپات\nخاموش ⛔"
        hostHotspotTileLabel?.setTextColor(if (hotspotEnabled) colEmerald else colAmber)

        hostBtTileLabel?.text = if (btTetherEnabled) "نت بلوتوث\nروشن 🔵" else "نت بلوتوث\nخاموش ⛔"
        hostBtTileLabel?.setTextColor(if (btTetherEnabled) colEmerald else colCyan)
    }

    fun updateConnectionState(
        connected: Boolean,
        transportLabel: String,
        subtitle: String,
        operatorName: String = "-",
        battery: Int = -1
    ) {
        statusDot.background = roundedBg(if (connected) colEmerald else colRose, 6)
        statusTitleTv.text = if (connected) "متصل و آماده" else if (isHostRole) "سرویس متوقف" else "در حال جستجوی خودکار..."
        transportBadgeTv.text = transportLabel
        statusSubTv.text = subtitle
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
            alertBannerTv.text = "⚠️ $message"
            alertBannerTv.visibility = View.VISIBLE
        }
    }

    fun updateLatestOtp(code: String, sender: String) {
        if (::latestOtpTv.isInitialized) {
            latestOtpTv.text = "🔑 کد تایید: $code  (از طرف $sender — کپی شد)"
            latestOtpTv.setTextColor(colEmerald)
        }
    }

    private fun roundedBg(color: Int, radiusDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()
}
