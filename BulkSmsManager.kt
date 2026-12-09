package com.bridge.itell

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Samen Pro 9.3 — پیامک گروهی (Bulk SMS).
 *
 * این ماژول واقعاً پیامک می‌فرستد: هر گیرنده به‌صورت جداگانه، پیام‌های بلند به
 * صورت چندبخشی (UCS-2 برای فارسی خودکار توسط SmsManager)، انتخاب سیم‌کارت،
 * گزارش ارسال/تحویل، توقف کمپین، ارسال مجدد ناموفق‌ها، زمان‌بندی و تاریخچهٔ
 * کمپین‌ها. هیچ لیست یا شمارهٔ ساختگی در کد وجود ندارد.
 *
 * نکتهٔ معماری: سیم‌کارت روی گوشی اول (J2) است؛ ارسال محلی روی همان گوشی انجام
 * می‌شود. روی S26 (بدون سیم‌کارت) همین UI از مسیر پل موجود
 * (CMD_SEND_SMS به گوشی اول) استفاده می‌کند و نتیجه را در گزارش کمپین ثبت می‌کند.
 */
object BulkSmsManager {

    private const val PREFS = "samen_bulk_sms"
    private const val KEY_CAMPAIGNS = "campaigns"
    private const val KEY_GROUPS = "groups"
    private const val KEY_TEMPLATES = "templates"
    private const val KEY_SCHEDULE = "schedule"

    const val ACTION_SMS_SENT = "com.bridge.itell.action.BULK_SMS_SENT"
    const val ACTION_SMS_DELIVERED = "com.bridge.itell.action.BULK_SMS_DELIVERED"
    const val ACTION_SCHEDULED_RUN = "com.bridge.itell.action.BULK_SMS_SCHEDULED"

    // ------------------------------------------------------------ utilities

    fun normalize(number: String): String {
        var n = number.trim().replace(" ", "").replace("-", "").replace("(", "").replace(")", "")
        if (n.startsWith("+98")) n = "0" + n.substring(3)
        if (n.startsWith("0098")) n = "0" + n.substring(4)
        if (n.startsWith("98") && n.length == 12) n = "0" + n.substring(2)
        return n
    }

    fun dedupe(numbers: List<String>): List<String> {
        val seen = LinkedHashSet<String>()
        numbers.forEach { raw ->
            val n = normalize(raw)
            if (n.isNotBlank() && n.count { it.isDigit() } >= 3) seen.add(n)
        }
        return seen.toList()
    }

    fun isPersian(text: String): Boolean = text.any { it.code in 0x0600..0x06FF || it.code in 0xFB50..0xFDFF }

    /** تخمین تعداد پیامک: GSM-7 (160/153) یا UCS-2 (70/67) برای فارسی. */
    fun estimateParts(message: String): Int {
        if (message.isEmpty()) return 0
        val unicode = message.any { it.code > 127 }
        val single = if (unicode) 70 else 160
        val multi = if (unicode) 67 else 153
        return if (message.length <= single) 1 else (message.length + multi - 1) / multi
    }

    fun encodingLabel(message: String): String =
        if (message.any { it.code > 127 }) "UCS-2 (فارسی/یونیکد)" else "GSM-7 (انگلیسی)"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // -------------------------------------------------------------- groups

    class Group(val name: String, val numbers: List<String>)

    fun groups(context: Context): List<Group> {
        val raw = prefs(context).getString(KEY_GROUPS, "[]") ?: "[]"
        val out = mutableListOf<Group>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val nums = mutableListOf<String>()
                val na = o.optJSONArray("numbers")
                if (na != null) for (k in 0 until na.length()) nums.add(na.optString(k))
                out.add(Group(o.optString("name"), nums))
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun saveGroup(context: Context, name: String, numbers: List<String>): Boolean {
        if (name.isBlank() || numbers.isEmpty()) return false
        val list = groups(context).toMutableList()
        list.removeAll { it.name == name }
        list.add(Group(name, dedupe(numbers)))
        val arr = JSONArray()
        list.forEach { g ->
            arr.put(
                JSONObject().apply {
                    put("name", g.name)
                    put("numbers", JSONArray(g.numbers))
                }
            )
        }
        prefs(context).edit().putString(KEY_GROUPS, arr.toString()).apply()
        return true
    }

    fun deleteGroup(context: Context, name: String) {
        val list = groups(context).filterNot { it.name == name }
        val arr = JSONArray()
        list.forEach { g ->
            arr.put(JSONObject().apply { put("name", g.name); put("numbers", JSONArray(g.numbers)) })
        }
        prefs(context).edit().putString(KEY_GROUPS, arr.toString()).apply()
    }

    // ----------------------------------------------------------- templates

    fun templates(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_TEMPLATES, "[]") ?: "[]"
        val out = mutableListOf<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) out.add(arr.optString(i))
        } catch (_: Exception) {
        }
        return out
    }

    fun saveTemplate(context: Context, text: String): Boolean {
        if (text.isBlank()) return false
        val list = templates(context).toMutableList()
        if (!list.contains(text)) list.add(0, text)
        prefs(context).edit().putString(KEY_TEMPLATES, JSONArray(list.take(20)).toString()).apply()
        return true
    }

    // ------------------------------------------------------------ campaigns

    class Campaign(
        val id: String,
        val message: String,
        val createdAt: Long,
        val total: Int,
        val sent: Int,
        val failed: Int,
        val simSlot: Int,
        val label: String,
        val finished: Boolean
    )

    fun campaigns(context: Context): List<Campaign> {
        val raw = prefs(context).getString(KEY_CAMPAIGNS, "[]") ?: "[]"
        val out = mutableListOf<Campaign>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    Campaign(
                        o.optString("id"),
                        o.optString("message"),
                        o.optLong("createdAt"),
                        o.optInt("total"),
                        o.optInt("sent"),
                        o.optInt("failed"),
                        o.optInt("simSlot", -1),
                        o.optString("label"),
                        o.optBoolean("finished", false)
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out.sortedByDescending { it.createdAt }
    }

    private fun persistCampaign(context: Context, campaign: JSONObject) {
        try {
            val arr = JSONArray()
            arr.put(campaign)
            campaigns(context).forEach { c ->
                if (c.id != campaign.optString("id")) {
                    arr.put(
                        JSONObject().apply {
                            put("id", c.id); put("message", c.message); put("createdAt", c.createdAt)
                            put("total", c.total); put("sent", c.sent); put("failed", c.failed)
                            put("simSlot", c.simSlot); put("label", c.label); put("finished", c.finished)
                        }
                    )
                }
            }
            prefs(context).edit().putString(KEY_CAMPAIGNS, JSONArray(arr.toString()).let { arr }.toString()).apply()
        } catch (_: Exception) {
        }
    }

    private fun rewriteCampaign(context: Context, campaign: JSONObject, failedNumbers: List<String>) {
        try {
            val list = campaigns(context).toMutableList()
            list.removeAll { it.id == campaign.optString("id") }
            list.add(
                0,
                Campaign(
                    campaign.optString("id"),
                    campaign.optString("message"),
                    campaign.optLong("createdAt"),
                    campaign.optInt("total"),
                    campaign.optInt("sent"),
                    campaign.optInt("failed"),
                    campaign.optInt("simSlot", -1),
                    campaign.optString("label"),
                    campaign.optBoolean("finished", false)
                )
            )
            val arr = JSONArray()
            list.take(40).forEach { c ->
                arr.put(
                    JSONObject().apply {
                        put("id", c.id); put("message", c.message); put("createdAt", c.createdAt)
                        put("total", c.total); put("sent", c.sent); put("failed", c.failed)
                        put("simSlot", c.simSlot); put("label", c.label); put("finished", c.finished)
                    }
                )
            }
            prefs(context).edit().putString(KEY_CAMPAIGNS, arr.toString()).apply()
            if (failedNumbers.isNotEmpty()) {
                prefs(context).edit()
                    .putString("last_failed_${campaign.optString("id")}", JSONArray(failedNumbers).toString())
                    .apply()
            }
        } catch (_: Exception) {
        }
    }

    fun failedOf(context: Context, campaignId: String): List<String> {
        val raw = prefs(context).getString("last_failed_$campaignId", "[]") ?: "[]"
        val out = mutableListOf<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) out.add(arr.optString(i))
        } catch (_: Exception) {
        }
        return out
    }

    // --------------------------------------------------------------- sender

    class SendResult(val campaignId: String, val sent: Int, val failed: Int, val failedNumbers: List<String>)

    /** ارسال واقعی و ترتیبی؛ روی رشتهٔ پس‌زمینه صدا زده می‌شود. */
    fun sendLocal(
        context: Context,
        recipients: List<String>,
        message: String,
        simSlot: Int,
        label: String,
        onProgress: ((index: Int, total: Int, number: String) -> Unit)? = null,
        shouldStop: (() -> Boolean)? = null
    ): SendResult {
        val numbers = dedupe(recipients)
        val campaignId = "c${System.currentTimeMillis()}"
        val campaign = JSONObject().apply {
            put("id", campaignId)
            put("message", message)
            put("createdAt", System.currentTimeMillis())
            put("total", numbers.size)
            put("sent", 0)
            put("failed", 0)
            put("simSlot", simSlot)
            put("label", label)
            put("finished", false)
        }

        val sms = smsManagerFor(context, simSlot)
        val parts = try {
            sms.divideMessage(message)
        } catch (_: Exception) {
            arrayListOf(message)
        }
        var sent = 0
        var failed = 0
        val failedNumbers = mutableListOf<String>()

        numbers.forEachIndexed { index, number ->
            if (shouldStop?.invoke() == true) return@forEachIndexed
            onProgress?.invoke(index, numbers.size, number)
            try {
                if (parts.size <= 1) {
                    sms.sendTextMessage(
                        number, null, message,
                        buildIntent(context, ACTION_SMS_SENT, campaignId, number),
                        buildIntent(context, ACTION_SMS_DELIVERED, campaignId, number)
                    )
                } else {
                    val sentIntents = ArrayList<PendingIntent>()
                    val deliveredIntents = ArrayList<PendingIntent>()
                    parts.forEach {
                        sentIntents.add(buildIntent(context, ACTION_SMS_SENT, campaignId, number))
                        deliveredIntents.add(buildIntent(context, ACTION_SMS_DELIVERED, campaignId, number))
                    }
                    sms.sendMultipartTextMessage(number, null, parts, sentIntents, deliveredIntents)
                }
                sent++
            } catch (t: Throwable) {
                failed++
                failedNumbers.add(number)
            }
            campaign.put("sent", sent)
            campaign.put("failed", failed)
            try { Thread.sleep(420) } catch (_: Exception) {}
        }

        campaign.put("finished", true)
        rewriteCampaign(context, campaign, failedNumbers)
        try {
            SamenNotifier.showSmsReport(
                context,
                "گزارش کمپین پیامک",
                "ارسال موفق: $sent • ناموفق: $failed • کل: ${numbers.size}"
            )
        } catch (_: Exception) {}
        return SendResult(campaignId, sent, failed, failedNumbers)
    }

    private fun buildIntent(context: Context, action: String, campaignId: String, number: String): PendingIntent {
        val intent = Intent(context, BulkSmsReceiver::class.java).apply {
            this.action = action
            putExtra("campaignId", campaignId)
            putExtra("number", number)
        }
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags = flags or PendingIntent.FLAG_IMMUTABLE
        val req = (campaignId.hashCode() * 31 + number.hashCode() * 7 + action.hashCode()).and(0x7FFFFFFF)
        return PendingIntent.getBroadcast(context, req, intent, flags)
    }

    fun smsManagerFor(context: Context, simSlot: Int): SmsManager {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            try {
                val sm = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager
                val subs = sm.activeSubscriptionInfoList
                if (subs != null && subs.isNotEmpty()) {
                    val target = if (simSlot >= 0) {
                        subs.firstOrNull { it.simSlotIndex == simSlot } ?: subs.first()
                    } else {
                        subs.firstOrNull { SubscriptionManager.getDefaultSmsSubscriptionId() == it.subscriptionId }
                            ?: subs.first()
                    }
                    return SmsManager.getSmsManagerForSubscriptionId(target.subscriptionId)
                }
            } catch (_: Exception) {
            }
        }
        return SmsManager.getDefault()
    }

    // ----------------------------------------------------------- scheduling

    fun schedule(
        context: Context,
        recipients: List<String>,
        message: String,
        simSlot: Int,
        atMillis: Long,
        label: String
    ): Boolean {
        if (recipients.isEmpty() || message.isBlank()) return false
        try {
            val payload = JSONObject().apply {
                put("numbers", JSONArray(dedupe(recipients)))
                put("message", message)
                put("simSlot", simSlot)
                put("at", atMillis)
                put("label", label)
            }
            prefs(context).edit().putString(KEY_SCHEDULE, payload.toString()).apply()

            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, BulkSmsReceiver::class.java).setAction(ACTION_SCHEDULED_RUN).setPackage(context.packageName)
            var flags = PendingIntent.FLAG_UPDATE_CURRENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags = flags or PendingIntent.FLAG_IMMUTABLE
            val pi = PendingIntent.getBroadcast(context, 9601, intent, flags)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
            } else {
                am.setExact(AlarmManager.RTC_WAKEUP, atMillis, pi)
            }
            return true
        } catch (_: Exception) {
            return false
        }
    }

    fun scheduledInfo(context: Context): String {
        val raw = prefs(context).getString(KEY_SCHEDULE, "") ?: ""
        if (raw.isBlank()) return ""
        return try {
            val o = JSONObject(raw)
            val n = o.optJSONArray("numbers")?.length() ?: 0
            val at = o.optLong("at", 0L)
            val fmt = java.text.SimpleDateFormat("yyyy/MM/dd HH:mm", java.util.Locale.US)
            "${o.optString("label", "کمپین")} • $n گیرنده • ${fmt.format(java.util.Date(at))}"
        } catch (_: Exception) {
            ""
        }
    }

    fun cancelSchedule(context: Context) {
        try {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, BulkSmsReceiver::class.java).setAction(ACTION_SCHEDULED_RUN).setPackage(context.packageName)
            var flags = PendingIntent.FLAG_UPDATE_CURRENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags = flags or PendingIntent.FLAG_IMMUTABLE
            val pi = PendingIntent.getBroadcast(context, 9601, intent, flags)
            am.cancel(pi)
        } catch (_: Exception) {
        }
        prefs(context).edit().remove(KEY_SCHEDULE).apply()
    }

    fun pendingSchedule(context: Context): JSONObject? {
        val raw = prefs(context).getString(KEY_SCHEDULE, "") ?: ""
        if (raw.isBlank()) return null
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            null
        }
    }

    // ------------------------------------------------------------ CSV import

    /** خواندن شماره‌ها از یک فایل CSV/متنی انتخاب‌شده با SAF (ستون اول). */
    fun importFromUri(context: Context, uri: Uri): List<String> {
        val numbers = mutableListOf<String>()
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                BufferedReader(InputStreamReader(input)).use { reader ->
                    var line: String?
                    var guard = 0
                    while (reader.readLine().also { line = it } != null && guard < 20000) {
                        guard++
                        val raw = line ?: continue
                        val first = raw.split(',', ';', '\t').firstOrNull() ?: continue
                        val candidate = normalize(first.trim().trim('"'))
                        if (candidate.count { it.isDigit() } >= 7) numbers.add(candidate)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return dedupe(numbers)
    }

    // ------------------------------------------------------------ delivering

    fun onDeliveryStatus(context: Context, campaignId: String, number: String, ok: Boolean) {
        if (campaignId.isBlank()) return
        try {
            val key = "delivered_$campaignId"
            val p = prefs(context)
            val delivered = (p.getInt(key, 0)) + if (ok) 1 else 0
            p.edit().putInt(key, delivered).apply()
        } catch (_: Exception) {
        }
    }

    fun deliveredCount(context: Context, campaignId: String): Int =
        prefs(context).getInt("delivered_$campaignId", 0)
}
