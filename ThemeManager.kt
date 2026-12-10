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

    // ---------- Light palette ----------
    object Light {
        const val BG = 0xFFF2F2F7.toInt()
        const val SURFACE = 0xFFFFFFFF.toInt()
        const val CARD = 0xFFFFFFFF.toInt()
        const val CARD_HIGH = 0xFFF8F8FC.toInt()
        const val STROKE = 0x1A000000
        const val ACCENT = 0xFF0284C7.toInt()
        const val ACCENT_DEEP = 0xFF0369A1.toInt()
        const val ACCENT_SOFT = 0xFF38BDF8.toInt()
        const val SUCCESS = 0xFF059669.toInt()
        const val WARNING = 0xFFD97706.toInt()
        const val DANGER = 0xFFDC2626.toInt()
        const val TEXT = 0xFF111827.toInt()
        const val TEXT_MUTED = 0xFF6B7280.toInt()
        const val TEXT_DIM = 0xFF9CA3AF.toInt()
    }
}
