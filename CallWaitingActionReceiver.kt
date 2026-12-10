package com.bridge.itell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * دکمه‌های اعلان «تماس پشت خطی»: پاسخ یا رد تماس دوم.
 */
class CallWaitingActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            CallWaitingManager.ACTION_ANSWER -> {
                CallWaitingManager.answer(context)
            }
            CallWaitingManager.ACTION_REJECT -> {
                CallWaitingManager.rejectWaiting(context)
                SamenNotifier.cancelWaiting(context)
            }
        }
    }
}
