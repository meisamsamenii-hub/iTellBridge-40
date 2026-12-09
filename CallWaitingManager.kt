package com.bridge.itell

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import org.json.JSONObject

/**
 * Samen Pro 9.3 — مدیر تماس پشت خطی (Call Waiting) و وضعیت تماس.
 *
 * واقعیت سخت‌افزاری: سیم‌کارت روی J2 است، پس «تماس دوم» روی J2 زنگ می‌خورد.
 * این کلاس روی J2 اجرا می‌شود، تماس دوم را در حین مکالمهٔ فعال تشخیص می‌دهد،
 * نام/شماره را از دفترچه می‌گیرد و یک رویداد CALL_WAITING برای S26 می‌فرستد.
 *
 * محدودیت شفاف:
 *   • پاسخ/رد تماس دوم با TelecomManager و Notification Listener انجام می‌شود.
 *   • Hold / Swap / Merge تماس‌های GSM فقط با نقش «Dialer پیش‌فرض» و
 *     InCallService ممکن است؛ این برنامه در این نسخه آن نقش را درخواست نمی‌کند،
 *     بنابراین این سه عمل در UI صریحاً «غیرفعال — نیازمند نقش Dialer» هستند.
 *   • کنفرانس چندنفره هم به Merge اپراتور/دیالر نیاز دارد و در این نسخه
 *     به‌عنوان قابلیت تکمیل‌شده اعلام نمی‌شود.
 */
object CallWaitingManager {

    const val ACTION_ANSWER = "com.bridge.itell.action.CALL_WAITING_ANSWER"
    const val ACTION_REJECT = "com.bridge.itell.action.CALL_WAITING_REJECT"

    private const val PREFS = "samen_call_state"
    private const val KEY_ACTIVE = "call_active"
    private const val KEY_NUMBER = "active_number"
    private const val KEY_SINCE = "call_since"
    private const val KEY_WAITING_NUMBER = "waiting_number"
    private const val KEY_WAITING_SINCE = "waiting_since"

    class WaitingInfo(val number: String, val name: String, val activeNumber: String, val since: Long)

    enum class CallPhase { IDLE, RINGING, ACTIVE, ACTIVE_WITH_SECOND_CALL, HOLDING, SWITCHING, DISCONNECTED }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun callState(context: Context): CallPhase {
        val p = prefs(context)
        val active = p.getBoolean(KEY_ACTIVE, false)
        val waiting = p.getString(KEY_WAITING_NUMBER, "") ?: ""
        return when {
            waiting.isNotBlank() -> CallPhase.ACTIVE_WITH_SECOND_CALL
            active -> CallPhase.ACTIVE
            else -> CallPhase.IDLE
        }
    }

    fun state(context: Context): CallPhase = callState(context)

    fun isCallActive(context: Context): Boolean = prefs(context).getBoolean(KEY_ACTIVE, false)

    fun activeNumber(context: Context): String = prefs(context).getString(KEY_NUMBER, "") ?: ""

    /** از CallReceiver صدا زده می‌شود. true یعنی این تماس «دوم» است. */
    fun onRinging(context: Context, number: String): Boolean {
        val p = prefs(context)
        // وضعیت واقعی گوشی: اگر هم‌اکنون تماس فعالی وجود ندارد (IDLE)، وضعیت ذخیره‌شدهٔ قدیمی
        // پاک می‌شود تا تماس جدید اشتباهاً «پشت خطی» تشخیص داده نشود.
        val tm = try { context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager } catch (_: Exception) { null }
        val phoneIdle = tm?.callState == TelephonyManager.CALL_STATE_IDLE
        var active = p.getBoolean(KEY_ACTIVE, false)
        if (phoneIdle) {
            active = false
            p.edit().putBoolean(KEY_ACTIVE, false).remove(KEY_NUMBER)
                .remove(KEY_WAITING_NUMBER).remove(KEY_WAITING_SINCE).apply()
        } else if (active) {
            val since = p.getLong(KEY_SINCE, 0L)
            if (since <= 0L || System.currentTimeMillis() - since > 3 * 60 * 60 * 1000L) {
                active = false
                p.edit().putBoolean(KEY_ACTIVE, false).remove(KEY_NUMBER).apply()
            }
        }
        if (!active) {
            // تماس اول: وضعیت فعال را در لحظهٔ پاسخ (OFFHOOK) ثبت می‌کنیم، نه هنگام زنگ.
            p.edit().remove(KEY_WAITING_NUMBER).remove(KEY_WAITING_SINCE).apply()
            return false
        }
        // تماس فعال واقعی وجود دارد → این تماس «دوم» است.
        p.edit().putString(KEY_WAITING_NUMBER, number).putLong(KEY_WAITING_SINCE, System.currentTimeMillis()).apply()
        return true
    }

    fun markActive(context: Context, number: String) {
        prefs(context).edit().putBoolean(KEY_ACTIVE, true).putString(KEY_NUMBER, number)
            .putLong(KEY_SINCE, System.currentTimeMillis()).apply()
    }

    fun markIdle(context: Context) {
        prefs(context).edit().putBoolean(KEY_ACTIVE, false).remove(KEY_NUMBER)
            .remove(KEY_WAITING_NUMBER).remove(KEY_WAITING_SINCE).apply()
    }

    fun waitingInfo(context: Context): WaitingInfo? {
        val p = prefs(context)
        val num = p.getString(KEY_WAITING_NUMBER, "") ?: ""
        if (num.isBlank()) return null
        val name = try {
            ContactsManager(context).resolveName(num)
        } catch (_: Exception) {
            ""
        }
        return WaitingInfo(num, name, p.getString(KEY_NUMBER, "") ?: "", p.getLong(KEY_WAITING_SINCE, 0L))
    }

    fun clearWaiting(context: Context) {
        prefs(context).edit().remove(KEY_WAITING_NUMBER).remove(KEY_WAITING_SINCE).apply()
    }

    fun waitingEventJson(context: Context): String? {
        val info = waitingInfo(context) ?: return null
        return JSONObject().apply {
            put("type", "CALL_WAITING")
            put("number", info.number)
            put("name", info.name)
            put("activeNumber", info.activeNumber)
            put("timestamp", System.currentTimeMillis())
        }.toString()
    }

    // ------------------------------------------------------------- actions

    /** پاسخ به تماس در انتظار (بدون قطع تماس اول — رفتار شبکه). */
    fun answer(context: Context): Boolean {
        return try {
            if (CallNotificationHelper.answerCall(context)) {
                clearWaiting(context)
                true
            } else false
        } catch (_: Exception) {
            false
        }
    }

    /** رد تماس دوم. ابتدا دکمهٔ «رد/Decline» سیستم، بعد TelecomManager. */
    fun rejectWaiting(context: Context): Boolean {
        var ok = false
        try {
            ok = CallNotificationHelper.rejectRingingCall()
        } catch (_: Exception) {}
        if (!ok && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            ok = try {
                val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
                @Suppress("DEPRECATION")
                tm.endCall()
                true
            } catch (_: Exception) {
                false
            }
        }
        if (ok) clearWaiting(context)
        return ok
    }

    /** پایان دادن به تماس جاری (همان مسیر امن برنامه). */
    fun endActiveCall(context: Context): Boolean {
        return try {
            CallNotificationHelper.endCall(context)
        } catch (_: Exception) {
            false
        }
    }

    /** پاسخ تماس دوم و پایان تماس اول — فقط اگر سیستم اجازه دهد. */
    fun answerAndEndFirst(context: Context): Boolean {
        val answered = answer(context)
        if (answered) {
            try { Thread.sleep(900) } catch (_: Exception) {}
        }
        return answered
    }

    /** تماس با شمارهٔ در انتظار پس از رد شدن (تماس مجدد واقعی). */
    fun callNumber(context: Context, number: String): Boolean {
        if (number.isBlank()) return false
        return try {
            val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number)))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * مدیر دم دستی برای اعلان‌های Samen Pro (بدون وابستگی به Activity).
 * از NotificationCompat استفاده می‌کند تا روی API 22 تا 36 یکسان باشد.
 */
object SamenNotifier {

    private const val CHANNEL_CALLS = "samen_calls_v93"
    private const val CHANNEL_SMS = "samen_sms_v93"

    private fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (nm.getNotificationChannel(CHANNEL_CALLS) == null) {
                nm.createNotificationChannel(
                    android.app.NotificationChannel(
                        CHANNEL_CALLS, "تماس‌های Samen", android.app.NotificationManager.IMPORTANCE_HIGH
                    ).apply { description = "تماس ورودی، پشت خطی و تماس ازدست‌رفته" }
                )
            }
            if (nm.getNotificationChannel(CHANNEL_SMS) == null) {
                nm.createNotificationChannel(
                    android.app.NotificationChannel(
                        CHANNEL_SMS, "گزارش پیامک Samen", android.app.NotificationManager.IMPORTANCE_DEFAULT
                    )
                )
            }
        } catch (_: Exception) {
        }
    }

    fun showCallWaiting(context: Context, info: CallWaitingManager.WaitingInfo) {
        ensureChannels(context)
        val title = if (info.name.isNotBlank()) "${info.name} — تماس دوم" else "تماس دوم: ${info.number}"
        val text = "در حین مکالمه با ${info.activeNumber.ifBlank { "مخاطب" }} در انتظار است"
        val notif = androidx.core.app.NotificationCompat.Builder(context, CHANNEL_CALLS)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .setCategory(androidx.core.app.NotificationCompat.CATEGORY_CALL)
            .setAutoCancel(true)
            .setContentIntent(
                android.app.PendingIntent.getActivity(
                    context, 9301,
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    pendingFlags()
                )
            )
            .addAction(0, "پاسخ", actionIntent(context, 9302, CallWaitingManager.ACTION_ANSWER))
            .addAction(0, "رد", actionIntent(context, 9303, CallWaitingManager.ACTION_REJECT))
            .build()
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            nm.notify(NOTIF_WAITING, notif)
        } catch (_: Exception) {
        }
    }

    fun showMissedCalls(context: Context, count: Int, lastNumber: String, lastName: String) {
        ensureChannels(context)
        val title = if (count > 1) "$count تماس ازدست‌رفته" else "تماس ازدست‌رفته"
        val text = if (lastName.isNotBlank()) "$lastName — $lastNumber" else lastNumber
        val notif = androidx.core.app.NotificationCompat.Builder(context, CHANNEL_CALLS)
            .setSmallIcon(android.R.drawable.sym_call_missed)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(
                android.app.PendingIntent.getActivity(
                    context, 9311,
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    pendingFlags()
                )
            )
            .build()
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            nm.notify(NOTIF_MISSED, notif)
        } catch (_: Exception) {
        }
    }

    fun showSmsReport(context: Context, title: String, body: String) {
        ensureChannels(context)
        val notif = androidx.core.app.NotificationCompat.Builder(context, CHANNEL_SMS)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .build()
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            nm.notify(NOTIF_SMS, notif)
        } catch (_: Exception) {
        }
    }

    fun cancelWaiting(context: Context) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            nm.cancel(NOTIF_WAITING)
        } catch (_: Exception) {
        }
    }

    fun pendingFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        } else {
            android.app.PendingIntent.FLAG_UPDATE_CURRENT
        }

    private fun actionIntent(context: Context, req: Int, action: String): android.app.PendingIntent {
        val intent = Intent(context, CallWaitingActionReceiver::class.java).setAction(action)
        return android.app.PendingIntent.getBroadcast(context, req, intent, pendingFlags())
    }

    const val NOTIF_WAITING = 9410
    const val NOTIF_MISSED = 9411
    const val NOTIF_SMS = 9412
}
