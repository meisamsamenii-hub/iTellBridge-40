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
 * Samen Pro v8.2 - First-Launch Role Selection Wizard (Host vs Client)
 * Separates Phone 1 (SIM Host) from Phone 2 (Main/Unregistered Client) so beginners are never confused.
 */
class RoleOnboardingManager(private val context: Context) {

    companion object {
        const val ROLE_UNSET = 0
        const val ROLE_HOST = 1   // گوشی اول (دارای سیم‌کارت)
        const val ROLE_CLIENT = 2 // گوشی دوم (اصلی / رجیسترنشده)
    }

    private val prefs = context.getSharedPreferences("samen_pro_role_v6", Context.MODE_PRIVATE)

    fun getSavedRole(): Int = prefs.getInt("device_role", ROLE_UNSET)

    /**
     * نقش این نصب را نسخهٔ ساخت تعیین می‌کند، نه کاربر:
     * Bridge Lite همیشه گوشی اول (Host) و Main همیشه گوشی دوم (Client) است.
     */
    fun getEffectiveRole(): Int = if (Edition.IS_LITE) ROLE_HOST else ROLE_CLIENT

    fun setRole(role: Int) {
        prefs.edit().putInt("device_role", role).apply()
    }

    fun resetRole() {
        prefs.edit().remove("device_role").apply()
    }

    fun buildOnboardingView(onRoleSelected: (Int) -> Unit): View {
        val colBg = Color.TRANSPARENT
        val colCard = SamenGlass.CARD
        val colCyan = SamenGlass.ACCENT
        val colEmerald = SamenGlass.SUCCESS
        val colMuted = SamenGlass.TEXT_MUTED

        val scroll = ScrollView(context).apply {
            setBackgroundColor(colBg)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            isFillViewport = true
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(36), dp(22), dp(36))
        }

        val badge = TextView(context).apply {
            text = Edition.LABEL
            textSize = 13f
            setTextColor(colCyan)
            setTypeface(null, Typeface.BOLD)
            background = SamenGlass.tinted(context, SamenGlass.ACCENT, 20, 0x1C)
            setPadding(dp(16), dp(6), dp(16), dp(6))
        }

        val title = TextView(context).apply {
            text = "نقش این گوشی را انتخاب کنید"
            textSize = 23f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, dp(8))
        }

        val subtitle = TextView(context).apply {
            text = "با انتخاب نقش، فقط امکانات و مجوزهای مربوط به همین گوشی نمایش داده می‌شود تا راه‌اندازی در کمتر از ۲ دقیقه انجام شود."
            textSize = 13.5f
            setTextColor(colMuted)
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(8), dp(26))
        }

        val hostCard = buildRoleCard(
            icon = "📡",
            title = "این گوشی اول است (دارای سیم‌کارت)",
            desc = "سیم‌کارت داخل این گوشی قرار دارد و تماس، پیامک و USSD را به گوشی دوم می‌فرستد.",
            accentColor = colEmerald,
            cardBg = colCard
        ) {
            setRole(ROLE_HOST)
            onRoleSelected(ROLE_HOST)
        }

        val clientCard = buildRoleCard(
            icon = "💎",
            title = "این گوشی دوم است (گوشی اصلی / رجیسترنشده)",
            desc = "شماره‌گیری، پیامک با دلیوری، کدهای بانکی و مدیریت تماس‌ها روی این گوشی انجام می‌شود.",
            accentColor = colCyan,
            cardBg = colCard
        ) {
            setRole(ROLE_CLIENT)
            onRoleSelected(ROLE_CLIENT)
        }

        val note = TextView(context).apply {
            text = "هر زمان بخواهید می‌توانید از بخش تنظیمات (⚙️) نقش گوشی را تغییر دهید."
            textSize = 12f
            setTextColor(colMuted)
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, 0)
        }

        root.addView(badge)
        root.addView(title)
        root.addView(subtitle)
        root.addView(hostCard)
        root.addView(clientCard)
        root.addView(note)
        scroll.addView(root)
        return scroll
    }

    private fun buildRoleCard(
        icon: String,
        title: String,
        desc: String,
        accentColor: Int,
        cardBg: Int,
        onClick: () -> Unit
    ): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(cardBg)
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), accentColor)
            }
            setPadding(dp(18), dp(18), dp(18), dp(18))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
            setOnClickListener { onClick() }

            val head = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val ic = TextView(context).apply {
                text = icon
                textSize = 26f
                setPadding(0, 0, dp(12), 0)
            }
            val tvTitle = TextView(context).apply {
                text = title
                textSize = 16f
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
            }
            head.addView(ic)
            head.addView(tvTitle)

            val tvDesc = TextView(context).apply {
                text = desc
                textSize = 13f
                setTextColor(SamenGlass.TEXT_MUTED)
                setPadding(0, dp(10), 0, dp(10))
            }

            val cta = TextView(context).apply {
                text = "انتخاب و ادامه ←"
                textSize = 13f
                setTextColor(accentColor)
                setTypeface(null, Typeface.BOLD)
            }

            addView(head)
            addView(tvDesc)
            addView(cta)
        }
    }

    private fun roundedBg(color: Int, radiusDp: Int): GradientDrawable {
        if (color == SamenGlass.CARD) return SamenGlass.glass(context, radiusDp)
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()
}
