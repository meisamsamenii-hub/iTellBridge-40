package com.bridge.itell

import android.content.Context
import android.content.res.Configuration

/**
 * مدیریت تم Dark/Light.
 * حالت در SharedPreferences ("itell_cfg", "theme_mode") ذخیره می‌شود:
 * 0 = auto (پیرو سیستم), 1 = light, 2 = dark.
 */
object ThemeManager {

    const val MODE_AUTO = 0
    const val MODE_LIGHT = 1
    const val MODE_DARK = 2

    fun getMode(context: Context): Int =
        context.getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
            .getInt("theme_mode", MODE_AUTO)

    fun setMode(context: Context, mode: Int) {
        context.getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
            .edit().putInt("theme_mode", mode).apply()
    }

    fun isDark(context: Context): Boolean {
        return when (getMode(context)) {
            MODE_DARK -> true
            MODE_LIGHT -> false
            else -> {
                val uiMode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                uiMode == Configuration.UI_MODE_NIGHT_YES
            }
        }
    }

    // ---------- Light palette (10.0) ----------
    object Light {
        const val BG = IOS27.L_BG
        const val SURFACE = IOS27.L_SURFACE
        const val CARD = IOS27.L_CARD
        const val CARD_HIGH = IOS27.L_CARD_HIGH
        const val STROKE = IOS27.L_STROKE
        const val ACCENT = IOS27.ACCENT
        const val ACCENT_DEEP = IOS27.ACCENT_DEEP
        const val ACCENT_SOFT = IOS27.ACCENT_SOFT
        const val SUCCESS = IOS27.SUCCESS
        const val WARNING = IOS27.WARNING
        const val DANGER = IOS27.DANGER
        const val TEXT = IOS27.L_TEXT
        const val TEXT_MUTED = IOS27.L_TEXT_MUTED
        const val TEXT_DIM = IOS27.L_TEXT_DIM
    }
}
