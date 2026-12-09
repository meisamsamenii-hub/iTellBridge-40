package com.bridge.itell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.telephony.TelephonyManager
import org.json.JSONObject

class CallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            // فقط گوشی اول (میزبان سیم‌کارت) وضعیت تماس را پردازش می‌کند.
            // این کار از نمایش رابط تکراری روی گوشی دوم جلوگیری می‌کند.
            val role = context.getSharedPreferences("samen_pro_role_v6", Context.MODE_PRIVATE).getInt("device_role", RoleOnboardingManager.ROLE_CLIENT)
            if (role != RoleOnboardingManager.ROLE_HOST) return
            if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return

            val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
            CrashLogger.lastCallState = state
            @Suppress("DEPRECATION")
            val incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)

            when (state) {
                TelephonyManager.EXTRA_STATE_RINGING -> {
                    val num = if (!incomingNumber.isNullOrBlank()) incomingNumber else "شماره ناشناس"
                    val isSecond = CallWaitingManager.onRinging(context, num)
                    if (isSecond) {
                        val waiting = JSONObject().apply {
                            put("type", "CALL_WAITING")
                            put("number", num)
                            put("name", try { ContactsManager(context).resolveName(num) } catch (_: Exception) { "" })
                            put("activeNumber", CallWaitingManager.activeNumber(context))
                            put("timestamp", System.currentTimeMillis())
                        }
                        HostBridgeService.forwardEvent(waiting.toString())
                        CallWaitingManager.waitingInfo(context)?.let { SamenNotifier.showCallWaiting(context, it) }
                    } else {
                        val payload = JSONObject().apply {
                            put("type", "INCOMING_CALL")
                            put("number", num)
                            put("timestamp", System.currentTimeMillis())
                        }
                        HostBridgeService.forwardEvent(payload.toString())
                    }
                }
                TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                    val waiting = CallWaitingManager.waitingInfo(context)
                    if (waiting != null) {
                        CallWaitingManager.markActive(context, waiting.number)
                        CallWaitingManager.clearWaiting(context)
                        SamenNotifier.cancelWaiting(context)
                    } else if (!CallWaitingManager.isCallActive(context)) {
                        CallWaitingManager.markActive(context, incomingNumber ?: "")
                    }
                    val payload = JSONObject().apply {
                        put("type", "CALL_ACTIVE")
                        put("number", incomingNumber ?: "")
                    }
                    HostBridgeService.forwardEvent(payload.toString())
                }
                TelephonyManager.EXTRA_STATE_IDLE -> {
                    val wasActive = CallWaitingManager.isCallActive(context)
                    CallWaitingManager.markIdle(context)
                    SamenNotifier.cancelWaiting(context)
                    val payload = JSONObject().apply {
                        put("type", "CALL_ENDED")
                    }
                    HostBridgeService.forwardEvent(payload.toString())
                    if (wasActive) {
                        try { MissedCallManager.refresh(context, notify = true) } catch (_: Throwable) {}
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }
}