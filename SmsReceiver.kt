package com.bridge.itell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import org.json.JSONObject

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            val action = intent.action
            if (action == Telephony.Sms.Intents.SMS_RECEIVED_ACTION ||
                action == Telephony.Sms.Intents.SMS_DELIVER_ACTION
            ) {
                val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
                val fullMessage = StringBuilder()
                var sender = ""

                for (sms in messages) {
                    sender = sms.displayOriginatingAddress ?: "ناشناس"
                    fullMessage.append(sms.messageBody)
                }

                val ts = System.currentTimeMillis()
                val bodyStr = fullMessage.toString()
                if (sender.isBlank() && bodyStr.isBlank()) return

                val payload = JSONObject().apply {
                    put("type", "NEW_SMS")
                    put("sender", sender.ifBlank { "ناشناس" })
                    put("body", bodyStr)
                    put("timestamp", ts)
                }

                HostBridgeService.onHostLog?.invoke("SMS دریافت شد از $sender — ارسال به گوشی دوم")
                HostBridgeService.forwardEvent(payload.toString())
                if (action == Telephony.Sms.Intents.SMS_DELIVER_ACTION) {
                    NativeSmsMirror.mirrorIncomingSmsToSystem(context, sender, bodyStr, ts)
                }
            }
        } catch (e: Exception) {
            try { HostBridgeService.onHostLog?.invoke("خطا در SmsReceiver: ${e.javaClass.simpleName}: ${e.message}") } catch (_: Exception) {}
        }
    }
}
