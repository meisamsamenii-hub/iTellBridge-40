package com.bridge.itell

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Samen Pro v6.0 - Clean Commercial Dashboard
 * Moves all technical/one-time setup buttons into a dedicated Settings (⚙️) dialog,
 * leaving only 3 clean sections on the home screen:
 * 1. Hero Connection Status Card (+ VPN / Low-Battery Self-Healing Banner)
 * 2. 3 Daily Quick Actions (Find Host, Audio Mode, Sync)
 * 3. Latest Activity / OTP Quick Glance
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
            background = roundedBg(colCard, 14)
            setPadding(dp(12), dp(8), dp(12), dp(8))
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
            text = if (isHostRole) "سرویس میزبان خاموش است" else "در حال جستجوی گوشی اول..."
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
            text = "اتصال امن AES-256"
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
            text = if (isHostRole) "▶ روشن کردن سرویس گوشی اول" else "🔄 اتصال خودکار به گوشی اول"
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

        // 2. Clean Remote Host Network Controls on Home Screen (Actions moved to Settings ⚙️)
        if (!isHostRole) {
            // Remote Host Network Controls (Mobile Data & Wi-Fi Hotspot)
            val netRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(14) }
            }

            val dataTile = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = roundedBg(colCard, 16)
                setPadding(dp(8), dp(14), dp(8), dp(14))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(4), 0, dp(4), 0)
                }
                setOnClickListener {
                    val targetState = !isHostDataOn
                    onToggleHostData(targetState)
                }
            }
            hostDataTileIcon = TextView(context).apply {
                text = "🌐"
                textSize = 20f
                gravity = Gravity.CENTER
            }
            hostDataTileLabel = TextView(context).apply {
                text = "اینترنت گوشی اول"
                textSize = 11.5f
                setTextColor(colCyan)
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, 0)
            }
            dataTile.addView(hostDataTileIcon)
            dataTile.addView(hostDataTileLabel)

            val hotspotTile = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = roundedBg(colCard, 16)
                setPadding(dp(8), dp(14), dp(8), dp(14))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(4), 0, dp(4), 0)
                }
                setOnClickListener {
                    val targetState = !isHostHotspotOn
                    onToggleHostHotspot(targetState)
                }
            }
            hostHotspotTileIcon = TextView(context).apply {
                text = "📡"
                textSize = 20f
                gravity = Gravity.CENTER
            }
            hostHotspotTileLabel = TextView(context).apply {
                text = "هات‌اسپات گوشی اول"
                textSize = 11.5f
                setTextColor(colEmerald)
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, 0)
            }
            hotspotTile.addView(hostHotspotTileIcon)
            hotspotTile.addView(hostHotspotTileLabel)

            val btTetherTile = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = roundedBg(colCard, 16)
                setPadding(dp(6), dp(14), dp(6), dp(14))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
                setOnClickListener {
                    val targetState = !isHostBtTetherOn
                    onToggleHostBtTether(targetState)
                }
            }
            hostBtTileIcon = TextView(context).apply {
                text = "🔵"
                textSize = 19f
                gravity = Gravity.CENTER
            }
            hostBtTileLabel = TextView(context).apply {
                text = "اینترنت بلوتوث"
                textSize = 11f
                setTextColor(colCyan)
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, 0)
            }
            btTetherTile.addView(hostBtTileIcon)
            btTetherTile.addView(hostBtTileLabel)

            netRow.addView(dataTile)
            netRow.addView(hotspotTile)
            netRow.addView(btTetherTile)
            root.addView(netRow)

            // بخش نمایش رمز پویا روی داشبورد به درخواست کاربر برای امنیت بیشتر حذف شد
        }

        scroll.addView(root)
        return scroll
    }

    fun updateHostNetworkState(dataEnabled: Boolean, hotspotEnabled: Boolean, btTetherEnabled: Boolean = isHostBtTetherOn) {
        isHostDataOn = dataEnabled
        isHostHotspotOn = hotspotEnabled
        isHostBtTetherOn = btTetherEnabled
        hostDataTileLabel?.text = if (dataEnabled) "اینترنت اول: روشن ✅" else "اینترنت اول: خاموش ⛔"
        hostDataTileLabel?.setTextColor(if (dataEnabled) colEmerald else colRose)
        hostHotspotTileLabel?.text = if (hotspotEnabled) "هات‌اسپات: روشن 📶" else "هات‌اسپات: خاموش ⛔"
        hostHotspotTileLabel?.setTextColor(if (hotspotEnabled) colEmerald else colAmber)
        hostBtTileLabel?.text = if (btTetherEnabled) "نت بلوتوث: روشن 🔵" else "اینترنت بلوتوث"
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
        statusTitleTv.text = if (connected) "متصل و آماده" else if (isHostRole) "سرویس متوقف" else "در حال جستجو..."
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

    private fun quickTile(icon: String, label: String, accent: Int, onClick: () -> Unit): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = roundedBg(colCard, 16)
            setPadding(dp(8), dp(14), dp(8), dp(14))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(4), 0, dp(4), 0)
            }
            setOnClickListener { onClick() }

            addView(TextView(context).apply {
                text = icon
                textSize = 20f
                gravity = Gravity.CENTER
            })
            addView(TextView(context).apply {
                text = label
                textSize = 11.5f
                setTextColor(accent)
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, 0)
            })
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
