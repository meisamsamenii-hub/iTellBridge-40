package com.bridge.itell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import kotlin.concurrent.thread

/**
 * گزارش ارسال/تحویل پیامک گروهی و اجرای کمپین زمان‌بندی‌شده.
 */
class BulkSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val campaignId = intent.getStringExtra("campaignId") ?: ""
        val number = intent.getStringExtra("number") ?: ""
        when (action) {
            BulkSmsManager.ACTION_SMS_SENT -> {
                val ok = resultCode == android.app.Activity.RESULT_OK
                if (!ok) {
                    try {
                        val p = context.getSharedPreferences("samen_bulk_sms", Context.MODE_PRIVATE)
                        val key = "sendfail_$campaignId"
                        p.edit().putInt(key, p.getInt(key, 0) + 1).apply()
                    } catch (_: Exception) {}
                }
            }
            BulkSmsManager.ACTION_SMS_DELIVERED -> {
                BulkSmsManager.onDeliveryStatus(context, campaignId, number, resultCode == android.app.Activity.RESULT_OK)
            }
            BulkSmsManager.ACTION_SCHEDULED_RUN -> {
                val payload = BulkSmsManager.pendingSchedule(context) ?: return
                val numbers = mutableListOf<String>()
                val arr: JSONArray? = payload.optJSONArray("numbers")
                if (arr != null) for (i in 0 until arr.length()) numbers.add(arr.optString(i))
                val message = payload.optString("message")
                val simSlot = payload.optInt("simSlot", -1)
                val label = payload.optString("label", "کمپین زمان‌بندی‌شده")
                try {
                    context.getSharedPreferences("samen_bulk_sms", Context.MODE_PRIVATE)
                        .edit().remove("schedule").apply()
                } catch (_: Exception) {}
                val pending = goAsync()
                thread(name = "SamenBulkSmsScheduled") {
                    try {
                        BulkSmsManager.sendLocal(context, numbers, message, simSlot, label)
                    } catch (_: Exception) {
                    } finally {
                        try { pending.finish() } catch (_: Exception) {}
                    }
                }
            }
        }
    }
}
