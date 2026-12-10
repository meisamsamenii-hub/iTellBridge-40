package com.bridge.itell

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONObject

/**
 * Samen Pro 9.3 — انتقال تماس (Call Forwarding) با کدهای استاندارد GSM/MMI.
 *
 * این روش روی هر دو دستگاه کار می‌کند چون کدهای MMI توسط خود شبکهٔ اپراتور
 * اجرا می‌شوند (همان کاری که وقتی کاربر *21*شماره# را شماره‌گیری می‌کند رخ می‌دهد):
 *   • همهٔ تماس‌ها         : *21*شماره#      غیرفعال: #21#      وضعیت: *#21#
 *   • هنگام اشغال بودن     : *67*شماره#      غیرفعال: #67#      وضعیت: *#67#
 *   • هنگام عدم پاسخ       : *61*شماره#      غیرفعال: #61#      وضعیت: *#61#
 *   • خارج از دسترس        : *62*شماره#      غیرفعال: #62#      وضعیت: *#62#
 *
 * محدودیت شفاف: پشتیبانی هر کد به اپراتور و نوع سرویس (Voice/SMS) بستگی دارد؛
 * برنامه پیش از اجرا تأیید کاربر می‌گیرد و نتیجهٔ شبکه در لاگ نمایش داده می‌شود.
 */
object CallForwardingManager {

    const val TYPE_ALL = 0
    const val TYPE_BUSY = 1
    const val TYPE_NO_REPLY = 2
    const val TYPE_UNREACHABLE = 3

    private const val PREFS = "samen_call_forwarding"

    fun label(type: Int): String = when (type) {
        TYPE_BUSY -> "هنگام اشغال بودن خط"
        TYPE_NO_REPLY -> "هنگام عدم پاسخ"
        TYPE_UNREACHABLE -> "خارج از دسترس"
        else -> "همهٔ تماس‌های ورودی"
    }

    fun activationCode(type: Int, number: String): String {
        val base = when (type) {
            TYPE_BUSY -> "*67*"
            TYPE_NO_REPLY -> "*61*"
            TYPE_UNREACHABLE -> "*62*"
            else -> "*21*"
        }
        return "$base$number#"
    }

    fun deactivationCode(type: Int): String = when (type) {
        TYPE_BUSY -> "#67#"
        TYPE_NO_REPLY -> "#61#"
        TYPE_UNREACHABLE -> "#62#"
        else -> "#21#"
    }

    fun statusCode(type: Int): String = when (type) {
        TYPE_BUSY -> "*#67#"
        TYPE_NO_REPLY -> "*#61#"
        TYPE_UNREACHABLE -> "*#62#"
        else -> "*#21#"
    }

    /**
     * اجرای کد MMI. کد به‌صورت تماس خروجی به دیالر سیستم داده می‌شود؛ خود شبکه
     * کد را تفسیر می‌کند. هیچ تنظیم دیگری تغییر نمی‌کند.
     */
    fun execute(context: Context, code: String): Boolean {
        if (code.isBlank()) return false
        return try {
            val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(code)))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            try {
                val dial = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(code)))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(dial)
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    fun applyForwarding(context: Context, type: Int, number: String, enable: Boolean): Boolean {
        val code = if (enable) {
            if (number.isBlank()) return false
            activationCode(type, number)
        } else {
            deactivationCode(type)
        }
        if (!execute(context, code)) return false
        save(context, type, number, enable)
        return true
    }

    fun queryStatus(context: Context, type: Int): Boolean = execute(context, statusCode(type))

    fun save(context: Context, type: Int, number: String, enabled: Boolean) {
        try {
            val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            p.edit()
                .putString("num_$type", number)
                .putBoolean("en_$type", enabled)
                .putLong("ts_$type", System.currentTimeMillis())
                .apply()
        } catch (_: Exception) {
        }
    }

    class Entry(val type: Int, val number: String, val enabled: Boolean, val updatedAt: Long)

    fun entries(context: Context): List<Entry> {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return (0..3).map { t ->
            Entry(
                t,
                p.getString("num_$t", "") ?: "",
                p.getBoolean("en_$t", false),
                p.getLong("ts_$t", 0L)
            )
        }
    }

    fun stateJson(context: Context): JSONObject {
        val arr = org.json.JSONArray()
        entries(context).forEach { e ->
            arr.put(
                JSONObject().apply {
                    put("type", e.type)
                    put("label", label(e.type))
                    put("number", e.number)
                    put("enabled", e.enabled)
                    put("updatedAt", e.updatedAt)
                }
            )
        }
        return JSONObject().put("items", arr)
    }
}
