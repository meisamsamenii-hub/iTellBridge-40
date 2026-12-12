package com.bridge.itell

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ثبت خودکار کیفیت هر مکالمه.
 *
 * هر ثانیه وضعیت مسیر صدا، حذف اکو، تاخیر پخش، فریم‌های ازدست‌رفته و وضعیت
 * لینک را ذخیره می‌کند و در پایان یک فایل JSON می‌سازد. آن فایل را می‌توان
 * برای بررسی دقیق به هوش مصنوعی داد.
 */
object CallQualityLog {

    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var startedAt = 0L
    private var number = ""
    private var incoming = false
    private var transport = ""
    private var samples = JSONArray()
    private var events = JSONArray()
    private var lastSummary = ""
    private var lastFile: File? = null

    fun start(context: Context, number: String, isIncoming: Boolean, transportLabel: String) {
        running = true
        startedAt = System.currentTimeMillis()
        this.number = number
        this.incoming = isIncoming
        this.transport = transportLabel
        samples = JSONArray()
        events = JSONArray()
        addEvent("شروع مکالمه — ورودی=$isIncoming، مسیر=$transportLabel، شماره=$number")
        handler.removeCallbacksAndMessages(null)
        handler.post(object : Runnable {
            override fun run() {
                if (!running) return
                sample()
                handler.postDelayed(this, 1000L)
            }
        })
    }

    fun addEvent(text: String) {
        if (!running) return
        try {
            events.put(
                JSONObject()
                    .put("t", (System.currentTimeMillis() - startedAt) / 1000)
                    .put("msg", text)
            )
        } catch (_: Exception) {
        }
    }

    private fun routeName(route: Int): String = when (route) {
        CallAudioRouter.ROUTE_SPEAKER -> "بلندگو"
        CallAudioRouter.ROUTE_BLUETOOTH -> "بلوتوث"
        CallAudioRouter.ROUTE_EARPIECE -> "گوشی"
        else -> "نامشخص"
    }

    private fun sample() {
        try {
            val r = CallAudioRouter.lastActiveRouter
            samples.put(
                JSONObject()
                    .put("t", (System.currentTimeMillis() - startedAt) / 1000)
                    .put("route", routeName(r?.currentRoute ?: -1))
                    .put("echoMode", r?.echoMode ?: -1)
                    .put("muted", r?.isMuted ?: false)
                    .put("aecActive", r?.aecActive ?: false)
                    .put("aecErleDb", (r?.aecErleDb ?: 0f).toDouble())
                    .put("aecDelayMs", r?.aecDelayMs ?: 0)
                    .put("playoutLatencyMs", r?.playoutLatencyMs ?: 0)
                    .put("jitterFrames", r?.jitterTargetFrames ?: 0)
                    .put("uplinkPackets", r?.uplinkRxPacketsFromPeer ?: 0L)
                    .put("uplinkFrames", r?.uplinkPlayoutFramesWritten ?: 0L)
                    .put("uplinkStarted", r?.uplinkPlayoutStarted ?: false)
                    .put("link", r?.linkStateLabel ?: "—")
                    .put("downlink", r?.downlinkMode ?: "—")
            )
        } catch (_: Exception) {
        }
    }

    /** پایان مکالمه: گزارش را می‌سازد، در فایل ذخیره می‌کند و خلاصه را برمی‌گرداند. */
    fun stop(context: Context?): String {
        if (!running) return lastSummary
        running = false
        handler.removeCallbacksAndMessages(null)
        sample()
        val durationSec = ((System.currentTimeMillis() - startedAt) / 1000).coerceAtLeast(1)
        return try {
            val report = JSONObject()
            report.put("app", "Samen Pro")
            report.put("version", "10.6.5")
            report.put("number", number)
            report.put("incoming", incoming)
            report.put("transport", transport)
            report.put("startedAt", SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(startedAt)))
            report.put("durationSec", durationSec)
            report.put("events", events)
            report.put("samples", samples)

            val diagnosis = diagnose(durationSec)
            report.put("diagnosis", diagnosis)

            val text = report.toString(2)
            if (context != null) {
                val dir = File(context.filesDir, "call-logs")
                dir.mkdirs()
                val f = File(dir, "call_${startedAt}.json")
                f.writeText(text)
                lastFile = f
            }
            lastSummary = summaryText(durationSec, diagnosis)
            lastSummary
        } catch (e: Exception) {
            lastSummary = "ساخت گزارش ناموفق بود: ${e.message}"
            lastSummary
        }
    }

    private fun diagnose(durationSec: Long): JSONArray {
        val out = JSONArray()
        var uplinkEver = false
        var minErle = 99f
        var maxDelay = 0
        var maxLatency = 0
        var routes = linkedSetOf<String>()
        for (i in 0 until samples.length()) {
            val s = samples.optJSONObject(i) ?: continue
            if (s.optBoolean("uplinkStarted")) uplinkEver = true
            val erle = s.optDouble("aecErleDb", 0.0).toFloat()
            if (erle > 0f && erle < minErle) minErle = erle
            maxDelay = maxOf(maxDelay, s.optInt("aecDelayMs"))
            maxLatency = maxOf(maxLatency, s.optInt("playoutLatencyMs"))
            routes.add(s.optString("route"))
        }
        if (!uplinkEver) out.put("صدای شما به گوشی اول نرسید (Uplink شروع نشد) — علت نشنیدن صدای شما توسط طرف مقابل")
        if (minErle < 6f && samples.length() > 3) out.put("حذف اکو ضعیف بود (کمترین ERLE ${"%.1f".format(minErle)} dB) — احتمال شنیدن صدای خودتان")
        if (maxLatency > 220) out.put("تاخیر پخش بالا بود (تا ${maxLatency} میلی‌ثانیه) — احتمال تاخیر در مکالمه")
        if (maxDelay > 120) out.put("تاخیر تخمینی اکو بالا بود (تا ${maxDelay} میلی‌ثانیه)")
        if (routes.size > 1) out.put("مسیر صدا وسط مکالمه عوض شد: ${routes.joinToString(" ← ")}")
        if (durationSec > 5 && samples.length() < 3) out.put("نمونه‌های کیفیت کم ثبت شد — احتمال قطعی لینک")
        if (events.length() > 0) out.put("${events.length()} رویداد در طول مکالمه ثبت شد")
        if (out.length() == 0) out.put("ایراد مشخصی در داده‌ها دیده نشد")
        return out
    }

    private fun summaryText(durationSec: Long, diagnosis: JSONArray): String {
        val sb = StringBuilder()
        sb.append("گزارش مکالمه با $number\n")
        sb.append("مدت: $durationSec ثانیه • مسیر اولیه: $transport\n")
        sb.append("نمونه‌ها: ${samples.length()} • رویدادها: ${events.length()}\n\n")
        for (i in 0 until diagnosis.length()) {
            sb.append("• ").append(diagnosis.optString(i)).append('\n')
        }
        return sb.toString()
    }

    fun lastReportText(): String = lastSummary
    fun lastReportFile(): File? = lastFile
}
