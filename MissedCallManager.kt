package com.bridge.itell

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CallLog
import org.json.JSONArray
import org.json.JSONObject

/**
 * Samen Pro 9.3 — تماس‌های ازدست‌رفته (بخش پنجم).
 *
 * سابقهٔ واقعی از CallLog اندروید خوانده می‌شود (MISSED + REJECTED)، در فایل
 * محلی ذخیره می‌شود تا در تاریخچهٔ برنامه بماند، و برای موارد جدید اعلان
 * با نام/شماره/زمان و امکان «تماس مجدد» و «پیامک آماده» ساخته می‌شود.
 */
object MissedCallManager {

    private const val PREFS = "samen_missed_calls"
    private const val KEY_LIST = "items_json"
    private const val KEY_LAST_SEEN = "last_seen_ts"

    class MissedItem(val number: String, val name: String, val date: Long, val duration: Long, val type: Int)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun cached(context: Context): List<MissedItem> {
        val raw = prefs(context).getString(KEY_LIST, "[]") ?: "[]"
        val out = mutableListOf<MissedItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    MissedItem(
                        o.optString("number"),
                        o.optString("name"),
                        o.optLong("date", 0L),
                        o.optLong("duration", 0L),
                        o.optInt("type", CallLog.Calls.MISSED_TYPE)
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out.sortedByDescending { it.date }
    }

    /** خواندن واقعی CallLog و به‌روزرسانی حافظهٔ محلی. */
    fun refresh(context: Context, notify: Boolean): List<MissedItem> {
        val items = mutableListOf<MissedItem>()
        try {
            val projection = arrayOf(
                CallLog.Calls.NUMBER,
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.DATE,
                CallLog.Calls.DURATION,
                CallLog.Calls.TYPE
            )
            val since = System.currentTimeMillis() - 30L * 24 * 3600 * 1000
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                "${CallLog.Calls.TYPE} IN (?,?) AND ${CallLog.Calls.DATE} > ?",
                arrayOf(
                    CallLog.Calls.MISSED_TYPE.toString(),
                    (if (android.os.Build.VERSION.SDK_INT >= 24) CallLog.Calls.REJECTED_TYPE else CallLog.Calls.MISSED_TYPE).toString(),
                    since.toString()
                ),
                "${CallLog.Calls.DATE} DESC"
            )?.use { c ->
                val contacts = ContactsManager(context)
                var guard = 0
                val seen = HashSet<String>()
                while (c.moveToNext() && guard < 200) {
                    guard++
                    val number = c.getString(0) ?: ""
                    if (number.isBlank()) continue
                    val cachedName = c.getString(1) ?: ""
                    val date = c.getLong(2)
                    val duration = c.getLong(3)
                    val type = c.getInt(4)
                    val key = "$number|$date"
                    if (!seen.add(key)) continue
                    val name = cachedName.ifBlank {
                        try { contacts.resolveName(number) } catch (_: Exception) { "" }
                    }
                    items.add(MissedItem(number, name, date, duration, type))
                }
            }
        } catch (_: SecurityException) {
            return cached(context)
        } catch (_: Exception) {
            return cached(context)
        }

        // موارد قدیمی‌تر از یک ماه حفظ می‌شوند تا تاریخچه پاک نشود
        val previous = cached(context)
        val byKey = LinkedHashMap<String, MissedItem>()
        items.forEach { byKey["${it.number}|${it.date}"] = it }
        previous.forEach { byKey.putIfAbsent("${it.number}|${it.date}", it) }
        val merged = byKey.values.sortedByDescending { it.date }.take(300)
        persist(context, merged)

        val lastSeen = prefs(context).getLong(KEY_LAST_SEEN, 0L)
        val fresh = merged.filter { it.date > lastSeen }
        if (notify && fresh.isNotEmpty()) {
            try {
                val top = fresh.first()
                SamenNotifier.showMissedCalls(context, fresh.size, top.number, top.name)
            } catch (_: Exception) {
            }
        }
        return merged
    }

    private fun persist(context: Context, list: List<MissedItem>) {
        try {
            val arr = JSONArray()
            list.forEach { m ->
                arr.put(
                    JSONObject().apply {
                        put("number", m.number)
                        put("name", m.name)
                        put("date", m.date)
                        put("duration", m.duration)
                        put("type", m.type)
                    }
                )
            }
            prefs(context).edit().putString(KEY_LIST, arr.toString()).apply()
        } catch (_: Exception) {
        }
    }

    fun unseenCount(context: Context): Int {
        val lastSeen = prefs(context).getLong(KEY_LAST_SEEN, 0L)
        return cached(context).count { it.date > lastSeen }
    }

    fun markAllSeen(context: Context) {
        prefs(context).edit().putLong(KEY_LAST_SEEN, System.currentTimeMillis()).apply()
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            nm.cancel(SamenNotifier.NOTIF_MISSED)
        } catch (_: Exception) {
        }
    }

    fun callBack(context: Context, number: String): Boolean {
        if (number.isBlank()) return false
        return try {
            context.startActivity(
                Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number)))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    fun openSmsComposer(context: Context, number: String, text: String): Boolean {
        if (number.isBlank()) return false
        return try {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number)))
                .putExtra("sms_body", text)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun clearHistory(context: Context) {
        prefs(context).edit().remove(KEY_LIST).apply()
    }

    fun defaultQuickSms(context: Context): String =
        prefs(context).getString("quick_sms", "")?.takeIf { it.isNotBlank() }
            ?: "سلام، الان نمی‌توانم پاسخ دهم. تماس شما را دیدم و به‌زودی تماس می‌گیرم."
}
