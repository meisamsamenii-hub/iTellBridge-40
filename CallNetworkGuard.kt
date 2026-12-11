package com.bridge.itell

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import kotlin.concurrent.thread

/**
 * نگهبان شبکهٔ دو گوشی در طول تماس.
 *
 * مشکل واقعی: روی J2 (اندروید ۵.۱) و بعضی مدل‌ها، سیستم هنگام زنگ خوردن یا
 * برقراری تماس، برای آزاد کردن رادیو، وای‌فای یا هات‌اسپات را خاموش می‌کند.
 * نتیجه: اتصال دو گوشی قطع می‌شود و بعد از پایان تماس برمی‌گردد.
 *
 * این نگهبان در طول تماس:
 *   • قفل وای‌فای با توان بالا نگه می‌دارد تا رادیو خواب نرود (هر ثانیه دوباره چک می‌کند)؛
 *   • وضعیت هات‌اسپات/وای‌فای را مرتب بررسی می‌کند و اگر خاموش شد، روشنش می‌کند؛
 *   • ذخیرهٔ توان وای‌فای را با روت خاموش می‌کند (فقط یک بار در هر تماس).
 *
 * اگر سیستم هات‌اسپات را با مجوز سیستمی خاموش کند و روت هم اجازهٔ روشن کردن ندهد،
 * لایهٔ اتصال برنامه خودش را سریع بازسازی می‌کند (ClientBridgeService و
 * LocalOfflineServer) تا قطعی کوتاه به قطعی کامل تبدیل نشود.
 */
object CallNetworkGuard {

    @Volatile var callActive = false
        private set

    /** آخرین کاری که نگهبان انجام داد؛ برای نمایش در لاگ برنامه. */
    @Volatile var lastAction = ""
        private set

    private const val FAST_CHECK_MS = 700L
    private const val SLOW_CHECK_MS = 3000L
    private const val FAST_WINDOW_MS = 30_000L

    private var wifiLock: WifiManager.WifiLock? = null
    private var worker: Thread? = null
    @Volatile private var running = false
    @Volatile private var keepHotspot = false
    @Volatile private var keepWifiOn = false
    @Volatile private var rootTuned = false
    private var appContext: Context? = null
    var onLog: ((String) -> Unit)? = null

    @Synchronized
    fun beginCall(context: Context, tag: String = "") {
        val app = context.applicationContext
        appContext = app
        callActive = true
        val wm = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (!running) {
            keepHotspot = isHotspotOn(wm)
            keepWifiOn = try { wm?.isWifiEnabled == true } catch (_: Exception) { false }
            rootTuned = false
        }
        acquireHoldLock(app)
        ensureNetwork(forceRoot = !rootTuned)
        rootTuned = true
        if (running) return
        running = true
        worker = thread(name = "SamenCallNetGuard") { guardLoop() }
        log("نگهبان شبکه فعال شد ($tag)")
    }

    @Synchronized
    fun endCall(context: Context, tag: String = "") {
        if (!callActive && !running) return
        callActive = false
        running = false
        worker?.interrupt()
        worker = null
        log("نگهبان شبکه در پایان تماس خاموش شد ($tag)")
        // قفل چند ثانیه بعد آزاد می‌شود تا شبکه فرصت برگشت داشته باشد.
        thread(name = "SamenCallNetRelease") {
            try { Thread.sleep(4000L) } catch (_: Exception) {}
            releaseHoldLock()
        }
    }

    /** وضعیت کوتاه برای لاگ/تشخیص. */
    fun status(context: Context): String {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val ap = isHotspotOn(wm)
        val wifi = try { wm?.isWifiEnabled == true } catch (_: Exception) { false }
        return "تماس=${if (callActive) "فعال" else "غیرفعال"} هات‌اسپات=${if (ap) "روشن" else "خاموش"} وای‌فای=${if (wifi) "روشن" else "خاموش"} | $lastAction"
    }

    // ------------------------------------------------------------------ loop

    private fun guardLoop() {
        val started = System.currentTimeMillis()
        while (running) {
            try {
                ensureNetwork(forceRoot = false)
            } catch (_: Exception) {
            }
            val elapsed = System.currentTimeMillis() - started
            val sleep = if (elapsed < FAST_WINDOW_MS || !callActive) FAST_CHECK_MS else SLOW_CHECK_MS
            try { Thread.sleep(if (callActive) sleep else FAST_CHECK_MS) } catch (_: InterruptedException) { break }
        }
    }

    private fun ensureNetwork(forceRoot: Boolean) {
        val app = appContext ?: return
        val wm = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        acquireHoldLock(app)
        if (keepHotspot) {
            if (!isHotspotOn(wm)) {
                if (enableHotspot(app, wm, allowRoot = true)) {
                    log("هات‌اسپات در طول تماس دوباره روشن شد")
                } else {
                    log("هات‌اسپات خاموش شد و روشن کردن خودکار ممکن نشد؛ اتصال به‌سرعت بازسازی می‌شود")
                }
            }
        } else if (keepWifiOn) {
            val on = try { wm?.isWifiEnabled == true } catch (_: Exception) { true }
            if (!on) {
                if (enableWifi(wm)) log("وای‌فای در طول تماس دوباره روشن شد")
            }
        }
        if (forceRoot) {
            closeWifiPowerSave()
            if (keepHotspot) disableWifiClientWhileAp()
        }
    }

    // ------------------------------------------------------------------ locks

    private fun acquireHoldLock(context: Context) {
        if (wifiLock?.isHeld == true) return
        try {
            val wm = context.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "SamenPro::CallNetHold").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseHoldLock() {
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {
        }
        wifiLock = null
    }

    // ------------------------------------------------------------- toggles

    private fun isHotspotOn(wm: WifiManager?): Boolean {
        if (wm == null) return false
        return try {
            val m = wm.javaClass.getDeclaredMethod("isWifiApEnabled")
            m.isAccessible = true
            m.invoke(wm) as? Boolean ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun enableWifi(wm: WifiManager?): Boolean {
        if (wm == null) return false
        try {
            @Suppress("DEPRECATION")
            if (!wm.isWifiEnabled) wm.isWifiEnabled = true
            @Suppress("DEPRECATION")
            return wm.isWifiEnabled
        } catch (_: Exception) {
        }
        return rootExec("svc wifi enable")
    }

    private fun enableHotspot(context: Context, wm: WifiManager?, allowRoot: Boolean): Boolean {
        if (wm == null) return false
        // ۱) متد کلاسیک اندروید ۵ تا ۷ (J2)
        try {
            val getCfg = wm.javaClass.getMethod("getWifiApConfiguration")
            val apCfg = getCfg.invoke(wm)
            val setAp = wm.javaClass.getMethod(
                "setWifiApEnabled",
                android.net.wifi.WifiConfiguration::class.java,
                Boolean::class.javaPrimitiveType
            )
            val res = setAp.invoke(wm, apCfg, true) as? Boolean ?: false
            if (res || isHotspotOn(wm)) return true
        } catch (_: Exception) {
        }
        if (!allowRoot) return false
        // ۲) دستور سیستمی روی اندروید ۸+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (rootExec("cmd wifi start-softap") && waitForHotspot(wm, 2500L)) return true
        }
        return isHotspotOn(wm)
    }

    private fun waitForHotspot(wm: WifiManager?, timeoutMs: Long): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (isHotspotOn(wm)) return true
            try { Thread.sleep(200L) } catch (_: Exception) { return isHotspotOn(wm) }
        }
        return isHotspotOn(wm)
    }

    private fun disableWifiClientWhileAp() {
        // اگر هات‌اسپات روشن است، روشن کردن وای‌فای کلاینت آن را خاموش می‌کند؛ پس دست نمی‌زنیم.
    }

    /** ذخیرهٔ توان وای‌فای را در طول تماس کم می‌کند تا بسته‌ها دیر نرسند. */
    private fun closeWifiPowerSave() {
        rootExec("iwconfig wlan0 power off")
    }

    private fun rootExec(command: String): Boolean {
        return try {
            val proc = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            try { proc.inputStream.bufferedReader().readText() } catch (_: Exception) { }
            proc.waitFor() == 0
        } catch (_: Exception) {
            false
        }
    }

    private fun log(message: String) {
        lastAction = message
        try { onLog?.invoke(message) } catch (_: Exception) {}
        try { android.util.Log.i("SamenNet", message) } catch (_: Exception) {}
    }
}
