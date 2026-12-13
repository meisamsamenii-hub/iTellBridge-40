package com.bridge.itell

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.sqrt

/** Process.isAlive() only exists since Java 8 (API 26). On older Android (API 22) it throws NoSuchMethodError. */
private fun Process.isAliveCompat(): Boolean {
    return try {
        exitValue()
        false
    } catch (_: IllegalThreadStateException) {
        true
    }
}

/**
 * Samen Pro 9.1 — ضبط واقعی صدای مخاطب (Downlink) روی گوشی اول.
 *
 * چرا این فایل لازم است؟
 *   روی اندروید، ضبط صدای تماس (VOICE_DOWNLINK / VOICE_CALL) نیازمند مجوز سیستمی
 *   CAPTURE_AUDIO_OUTPUT است. یک برنامه معمولی این مجوز را نمی‌گیرد؛ AudioRecord
 *   یا اصلاً INITIALIZED نمی‌شود یا بدون خطا «سکوت کامل» برمی‌گرداند. نتیجه:
 *   کد قبلی بی‌صدا به VOICE_COMMUNICATION (میکروفون خود J2) برمی‌گشت و گوشی دوم
 *   به‌جای صدای مخاطب، سکوت/اکوی میکروفون J2 را می‌شنید.
 *
 * راه‌حل:
 *   1) یک کلاس کمکی (RootAudioHelper) داخل همین APK وجود دارد.
 *   2) با Root، همان APK از طریق app_process به‌صورت uid=0 اجرا می‌شود.
 *      سیاست صوتی اندروید برای uid=0 مجوز CAPTURE_AUDIO_OUTPUT را می‌پذیرد،
 *      بنابراین HAL واقعی دستگاه (Exynos 3475 روی J2) جریان Downlink را می‌دهد.
 *   3) PCM خام از stdout همان پروسه خوانده می‌شود؛ هیچ فایل موقتی روی حافظه
 *      نوشته نمی‌شود و هیچ کنترل میکسری تغییر نمی‌کند.
 *   4) اگر Root موجود نباشد یا همه منابع ساکت باشند، صریحاً MIC اعلام می‌شود
 *      (نه Downlink) تا هیچ‌وقت مسیر جایگزین به‌عنوان موفقیت گزارش نشود.
 */
class DownlinkCapture(
    private val context: Context,
    /** وقتی مسیر دیجیتال شکست و به آکوستیک (اسپیکر→میکروفون) برمی‌گردیم صدا زده می‌شود. */
    private val onAcousticFallback: (() -> Unit)? = null,
    private val onState: ((String) -> Unit)? = null,
    /** حالت مسیر صوتی: "auto" (پیش‌فرض: دیجیتال اول، سپس آکوستیک) | "digital" (فقط دیجیتال) | "acoustic" (فقط آکوستیک). */
    private val forcedMode: String = "auto"
) {

    /** حالت ضبط: "digital" | "acoustic" | "none". */
    @Volatile var captureMode: String = "none"
        private set

    companion object {
        const val RATE = 16000
        const val FRAME_BYTES = 640 // 20ms @ 16kHz 16-bit mono

        private const val PROBE_MS = 1200L
        private const val HELPER_READY_MS = 4500L

        @Volatile private var rootChecked = false
        @Volatile private var rootGranted = false

        /** بررسی یک‌باره Root؛ نتیجه کش می‌شود تا هر بار پنجره SuperSU باز نشود. */
        fun hasRoot(): Boolean {
            if (rootChecked) return rootGranted
            synchronized(this) {
                if (rootChecked) return rootGranted
                var ok = false
                var proc: Process? = null
                try {
                    proc = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
                    val reader = BufferedReader(InputStreamReader(proc.inputStream))
                    val deadline = SystemClock.elapsedRealtime() + 6000
                    val sb = StringBuilder()
                    while (SystemClock.elapsedRealtime() < deadline) {
                        val line = try { reader.readLine() } catch (_: Throwable) { null } ?: break
                        sb.append(line)
                        if (line.contains("uid=0")) break
                    }
                    ok = sb.contains("uid=0")
                    try { proc.waitFor() } catch (_: Throwable) {}
                } catch (_: Throwable) {
                    ok = false
                } finally {
                    try { proc?.destroy() } catch (_: Throwable) {}
                }
                rootGranted = ok
                rootChecked = true
                return ok
            }
        }

        fun resetRootCache() {
            rootChecked = false
            rootGranted = false
        }
    }

    /** برچسب منبع فعال؛ برای نمایش در UI و گزارش‌ها. */
    @Volatile var activeLabel: String = "غیرفعال"
        private set

    /** true فقط اگر جریان از مسیر واقعی تماس (نه میکروفون) آمده باشد. */
    @Volatile var isRealDownlink: Boolean = false
        private set

        @Volatile var lastPeak: Int = 0
        private set
    @Volatile var lastRms: Int = 0
        private set
    @Volatile var lastDbFs: Double = -90.0
        private set
    @Volatile var lastSilenceRatio: Double = 1.0
        private set
    @Volatile var lastPeakStdDev: Double = 0.0
        private set
    @Volatile var lastClippingRatio: Double = 0.0
        private set
    private val peakWindow = IntArray(100)
    private var peakWindowIdx = 0
    private var peakWindowFilled = 0

    @Volatile private var running = false
    @Volatile var lastHelperDiagnostic: String = ""
    @Volatile var lastProbePeak: Int = 0
    @Volatile var lastProbeRms: Int = 0

    /**
     * فایل توقف برای پروسهٔ Root.
     *
     * چرا لازم است: وقتی تماس تمام می‌شود، بستن لولهٔ su همیشه فرزند را نمی‌کشد.
     * helper رهاشده به ضبط ادامه می‌دهد، دستگاه صوتی را اشغال نگه می‌دارد و همین
     * باعث بسته‌شدن/ناپایداری برنامه پس از پایان تماس می‌شود. اکنون برنامه پیش از
     * بستن، این فایل را می‌سازد و helper در نگهبان خودش آن را می‌بیند و خارج می‌شود.
     * مسیر داخل پوشهٔ خود برنامه است، پس خود برنامه بدون Root می‌تواند بنویسد.
     */
    private val stopFile = File(context.filesDir, ".dl_stop")
    @Volatile var lastCandidateResults: String = ""
    @Volatile var lastFullCommand: String = ""
    @Volatile private var currentSource: Source? = null
    private var worker: Thread? = null
    private val queue = ArrayBlockingQueue<ByteArray>(16)

    private fun state(msg: String) {
        activeLabel = msg
        try { onState?.invoke(msg) } catch (_: Throwable) {}
    }

    fun start() {
        if (running) return
        peakWindowIdx = 0
        peakWindowFilled = 0
        try { if (stopFile.exists()) stopFile.delete() } catch (_: Throwable) {}
        running = true
        worker = thread(name = "SamenDownlinkCap", priority = Thread.MAX_PRIORITY) {
            try {
                pump()
            } catch (_: Throwable) {
                state("خطای ضبط: متوقف شد")
            }
        }
    }

    /**
     * خواندن یک فریم ۲۰ میلی‌ثانیه‌ای.
     * @return تعداد بایت نوشته‌شده در dst، یا ۰ اگر در بازه timeout داده‌ای نرسید.
     */
    fun readFrame(dst: ByteArray, timeoutMs: Long = 300L): Int {
        val frame = queue.poll(timeoutMs, TimeUnit.MILLISECONDS) ?: return 0
        val n = minOf(dst.size, frame.size)
        System.arraycopy(frame, 0, dst, 0, n)
        return n
    }

    fun release() {
        running = false
        // اول علامت توقف را می‌گذاریم تا helper حتماً خارج شود، بعد لوله را می‌بندیم.
        try { stopFile.createNewFile() } catch (_: Throwable) {}
        try { worker?.interrupt() } catch (_: Throwable) {}
        val src = currentSource
        currentSource = null
        try { src?.close() } catch (_: Throwable) {}
        queue.clear()
        activeLabel = "غیرفعال"
    }

    // ------------------------------------------------------------------ pump

    private data class Cand(val label: String, val source: Int, val viaRoot: Boolean, val viaAlsa: Boolean = false)

    private fun candidates(): List<Cand> {
        val list = ArrayList<Cand>(4)
        // حالت "acoustic": فقط میکروفون، هیچ کاندید دیجیتالی.
        if (forcedMode == "acoustic") {
            list += Cand("MIC (آکوستیک — کیفیت پایین)", MediaRecorder.AudioSource.MIC, false)
            return list
        }
        if (hasRoot() && forcedMode != "acoustic") {
            list += Cand("ALSA voice call PCM (Root)", 0, true, true)
            list += Cand("VOICE_DOWNLINK (Root)", 3, true)   // MediaRecorder.AudioSource.VOICE_DOWNLINK
            list += Cand("VOICE_CALL (Root)", 4, true)       // هر دو جهت
            list += Cand("VOICE_UPLINK (Root)", 2, true)     // فقط صدای مودم
        }
        // در حالت "digital"، MIC fallback را اضافه نمی‌کنیم.
        if (forcedMode != "digital") {
            list += Cand("MIC (بدون Downlink)", MediaRecorder.AudioSource.VOICE_COMMUNICATION, false)
        }
        return list
    }

    private fun pump() {
        lastProbePeak = 0
        var attempt = 0
        while (running) {
            attempt++
            var active: Source? = null
            var activeCand: Cand? = null
            val candResults = StringBuilder()

            // Probe ALL candidates and pick the one with the highest peak (not the first with any signal).
            // On Exynos, VOICE_DOWNLINK may pass with noise (peak~11) and hide a better source.
            var bestPeak = 0
            var bestSrc: Source? = null
            var bestCand: Cand? = null
            for (cand in candidates()) {
                if (!running) break
                state(if (attempt == 1) "در حال آزمون: ${cand.label}" else "تلاش مجدد: ${cand.label}")
                // هر منبع جدا سنجیده می‌شود؛ مقدار اندازه‌گیری منبع قبلی پاک می‌شود.
                lastProbePeak = 0
                lastProbeRms = 0
                val src = openCandidate(cand)
                if (src == null) {
                    candResults.appendLine("[${cand.label}] open=FAIL diag=${lastHelperDiagnostic.take(200)}")
                    continue
                }
                val probeOk = probe(src)
                if (src is HelperSource) {
                    lastFullCommand = src.fullCommand
                    val base = (src.failure ?: if (probeOk) "READY, سیگنال دارد" else "READY ولی سکوت (peak=${lastProbePeak})")
                    lastHelperDiagnostic = if (src.fullStderr.isNotBlank()) "$base\n--- stderr ---\n${src.fullStderr}" else base
                    candResults.appendLine("[${cand.label}] open=OK probe=${probeOk} peak=${lastProbePeak} rms=${lastProbeRms} diag=${src.failure ?: "OK"}")
                    if (src.fullStderr.isNotBlank()) candResults.appendLine("  stderr: ${src.fullStderr.take(500)}")
                    if (src.fullCommand.isNotBlank()) candResults.appendLine("  cmd: ${src.fullCommand}")
                }
                if (src is AlsaSource) {
                    val base = (src.failure ?: if (probeOk) "ALSA READY, سیگنال دارد" else "ALSA READY ولی سکوت (peak=${lastProbePeak})")
                    lastHelperDiagnostic = if (src.alsaStderr.isNotBlank()) "$base\n--- stderr ---\n${src.alsaStderr}" else base
                    candResults.appendLine("[${cand.label}] open=OK probe=${probeOk} peak=${lastProbePeak} rms=${lastProbeRms} diag=${src.failure ?: "OK"}")
                    if (src.alsaStderr.isNotBlank()) candResults.appendLine("  stderr: ${src.alsaStderr.take(500)}")
                }
                if (src is LocalSource) {
                    candResults.appendLine("[${cand.label}] open=OK probe=${probeOk} peak=${lastProbePeak} rms=${lastProbeRms}")
                }
                // فقط سیگنال واقعی (پیک و RMS هر دو بالای آستانه) کاندید می‌شود.
                val realSignal = probeOk
                if (realSignal && lastProbePeak > bestPeak) {
                    bestPeak = lastProbePeak
                    try { bestSrc?.close() } catch (_: Throwable) {}
                    bestSrc = src
                    bestCand = cand
                } else {
                    // منبع را می‌بندیم مگر اینکه هنوز هیچ منبع واقعی نداشته باشیم و این بهترین نویز باشد
                    // (برای گزارش). در عمل برای downlink واقعی نیاز به >=100 داریم.
                    src.close()
                }
            }
            if (bestSrc != null) {
                active = bestSrc
                activeCand = bestCand
                lastProbePeak = bestPeak
            }
            lastCandidateResults = candResults.toString()

            // اگر هیچ منبع دیجیتالی سیگنال واقعی نداد، به حالت آکوستیک (اسپیکر→میکروفون) برمی‌گردیم.
            // این حالت کیفیت پایین دارد اما حداقل صدای طرف مقابل را منتقل می‌کند.
            // در حالت "digital" فیکس نمی‌کنیم و شکست را صریح اعلام می‌کنیم.
            if (active == null && running && forcedMode != "digital") {
                captureMode = "acoustic"
                try { onAcousticFallback?.invoke() } catch (_: Throwable) {}
                val fallback = LocalSource(MediaRecorder.AudioSource.MIC, "MIC (آکوستیک — کیفیت پایین)")
                if (fallback.open()) {
                    active = fallback
                    activeCand = Cand(fallback.label, MediaRecorder.AudioSource.MIC, false)
                    state("هشدار: Downlink دیجیتال ناموفق؛ حالت آکوستیک (اسپیکر→میکروفون)")
                }
            } else if (active != null && activeCand?.viaRoot == true) {
                captureMode = "digital"
            }

            if (active == null) {
                if (!running) break
                state("هیچ منبع ضبطی باز نشد؛ تلاش دوباره…")
                sleepQuiet(1500)
                continue
            }

            currentSource = active
            isRealDownlink = activeCand?.viaRoot == true || activeCand?.viaAlsa == true
            captureMode = if (isRealDownlink) "digital" else "acoustic"
            if (!isRealDownlink) {
                try { onAcousticFallback?.invoke() } catch (_: Throwable) {}
            }
            state(
                if (isRealDownlink) "فعال: ${activeCand?.label}"
                else "فعال (جایگزین): ${activeCand?.label}"
            )

            stream(active)

            currentSource = null
            try { active.close() } catch (_: Throwable) {}
            if (running) sleepQuiet(400)
        }
        state("غیرفعال")
    }

    private fun openCandidate(c: Cand): Source? {
        val src: Source = when {
            c.viaAlsa -> AlsaSource()
            c.viaRoot -> HelperSource(c.source, c.label)
            else -> LocalSource(c.source, c.label)
        }
        val opened = when (src) {
            is AlsaSource -> src.open()
            is HelperSource -> src.open()
            is LocalSource -> src.open()
            else -> false
        }
        if (!opened) {
            if (src is HelperSource) {
                val diag = src.failure ?: "Helper باز نشد (READY نرسید)"
                lastHelperDiagnostic = if (src.fullStderr.isNotBlank()) "$diag\n--- stderr ---\n${src.fullStderr}" else diag
                // store for candidate tracking
                (src as? HelperSource)?.let { /* failure already in src.failure */ }
            }
            if (src is AlsaSource) {
                val base = src.failure ?: "ALSA باز نشد"
                lastHelperDiagnostic = if (src.alsaStderr.isNotBlank()) "$base\n--- stderr ---\n${src.alsaStderr}" else base
            }
            try { src.close() } catch (_: Throwable) {}
            return null
        }
        return src
    }

    /**
     * آیا این منبع سیگنال واقعی می‌دهد؟
     *
     * نکتهٔ مهم (باگ نسخهٔ قبل): معیار «یک نمونهٔ غیرصفر» بود و مقدار peak هم پیش از
     * هر منبع صفر نمی‌شد. نتیجه: گزارش «probe=true peak=166» صادر می‌شد در حالی که
     * جریان واقعی همان منبع تماماً صفر بود (silenceRatio=1.00 و peakStdDev=0.0).
     * حالا هر منبع جدا سنجیده می‌شود و معیار، انرژی کل بازه (RMS) است نه یک نمونه.
     */
    private fun probe(src: Source): Boolean {
        val buf = ByteArray(FRAME_BYTES)
        val deadline = SystemClock.elapsedRealtime() + PROBE_MS
        var peak = 0
        var sumSq = 0.0
        var samples = 0L
        while (running && SystemClock.elapsedRealtime() < deadline) {
            val n = src.read(buf)
            if (n <= 0) break
            var i = 0
            while (i + 1 < n) {
                val s = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort().toInt()
                val a = abs(s)
                if (a > peak) peak = a
                sumSq += s.toDouble() * s
                samples++
                i += 2
            }
        }
        lastProbePeak = peak
        lastProbeRms = if (samples > 0) sqrt(sumSq / samples).toInt() else 0
        return peak >= 100 && lastProbeRms >= 40
    }

    private fun stream(src: Source) {
        val buf = ByteArray(FRAME_BYTES)
        var deadReads = 0
        while (running) {
            val n = src.read(buf)
            if (n <= 0) {
                deadReads++
                if (deadReads > 20) return
                sleepQuiet(50)
                continue
            }
            deadReads = 0
            val peak = peakOf(buf, n)
            lastPeak = peak
            var sum = 0.0
            var clipCount = 0
            var i = 0
            while (i + 1 < n) {
                val s = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort().toInt()
                sum += s.toDouble() * s
                if (abs(s) >= 32760) clipCount++
                i += 2
            }
            val sampleCount = (n / 2).coerceAtLeast(1)
            val rms = if (n > 0) sqrt(sum / sampleCount).toInt() else 0
            lastRms = rms
            lastDbFs = if (rms < 1) -90.0 else 20.0 * Math.log10(rms / 32768.0)
            lastClippingRatio = clipCount.toDouble() / sampleCount.toDouble()
            // Rolling 100-frame window for silence ratio and peak variance.
            peakWindow[peakWindowIdx] = peak
            peakWindowIdx = (peakWindowIdx + 1) % peakWindow.size
            if (peakWindowFilled < peakWindow.size) peakWindowFilled++
            var silent = 0
            var pSum = 0.0
            var pSq = 0.0
            for (k in 0 until peakWindowFilled) {
                val pk = peakWindow[k]
                if (pk < 50) silent++
                pSum += pk.toDouble()
                pSq += pk.toDouble() * pk
            }
            lastSilenceRatio = if (peakWindowFilled > 0) silent.toDouble() / peakWindowFilled else 1.0
            val mean = if (peakWindowFilled > 0) pSum / peakWindowFilled else 0.0
            val variance = if (peakWindowFilled > 0) (pSq / peakWindowFilled) - (mean * mean) else 0.0
            lastPeakStdDev = if (variance > 0) sqrt(variance) else 0.0

            val copy = ByteArray(n)
            System.arraycopy(buf, 0, copy, 0, n)
            if (!queue.offer(copy)) {
                queue.poll()
                queue.offer(copy)
            }
        }
    }

    private fun peakOf(buf: ByteArray, len: Int): Int {
        var peak = 0
        var i = 0
        while (i + 1 < len) {
            val s = ((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xFF)).toShort().toInt()
            val a = abs(s)
            if (a > peak) peak = a
            i += 2
        }
        return peak
    }

    private fun sleepQuiet(ms: Long) {
        try { Thread.sleep(ms) } catch (_: Throwable) {}
    }

    // ---------------------------------------------------------------- sources

    private interface Source {
        fun read(buf: ByteArray): Int
        fun close()
    }

    /** خواندن PCM از پروسه Root (app_process) — مسیر واقعی Downlink. */
    private inner class HelperSource(private val source: Int, val label: String) : Source {
        private var proc: Process? = null
        private var stdout: InputStream? = null
        @Volatile private var ready = false
        @Volatile var failure: String? = null
        @Volatile var fullStderr: String = ""
        @Volatile private var stderrThread: Thread? = null

        @Volatile var fullCommand: String = ""
        @Volatile var exitCode: Int = -999

        fun open(): Boolean {
            val apk = context.applicationInfo.sourceDir
            if (apk.isNullOrBlank()) { failure = "APK path blank"; return false }
            // بررسی دسترسی روت به APK قبل از اجرای helper
            try {
                val check = ProcessBuilder("su", "-c", "test -r '$apk' && echo OK || echo NO").start()
                val out = check.inputStream.bufferedReader().readText().trim()
                check.waitFor()
                if (out != "OK") { failure = "APK not readable by root: $apk (got: $out)"; return false }
            } catch (t: Throwable) { failure = "apk check failed: ${t.javaClass.simpleName}: ${t.message}"; return false }

            val safeApk = apk.replace("'", "'\\''")
            // لیست راه‌اندازها: app_process (مختلف)، dalvikvm (اندروید قدیمی)
            data class Launcher(val name: String, val bin: String, val buildCmd: (String) -> String)
            val launchers = ArrayList<Launcher>()
            for (bin in listOf("app_process32", "app_process", "app_process64")) {
                val exists = try {
                    val pc = ProcessBuilder("su", "-c", "test -x /system/bin/$bin && echo OK").start()
                    val r = pc.inputStream.bufferedReader().readText().trim()
                    pc.waitFor(); r == "OK"
                } catch (_: Throwable) { false }
                if (exists) launchers += Launcher(bin, bin) { execPrefix ->
                    "${execPrefix}$bin -Djava.class.path='$safeApk' /system/bin com.bridge.itell.RootAudioHelper $source $RATE $FRAME_BYTES '${stopFile.absolutePath}'"
                }
            }
            // dalvikvm (در برخی دستگاه‌های قدیمی)
            val dvExists = try {
                val pc = ProcessBuilder("su", "-c", "test -x /system/bin/dalvikvm && echo OK").start()
                val r = pc.inputStream.bufferedReader().readText().trim()
                pc.waitFor(); r == "OK"
            } catch (_: Throwable) { false }
            if (dvExists) launchers += Launcher("dalvikvm", "dalvikvm") { execPrefix ->
                                    "${execPrefix}dalvikvm -cp '$safeApk' com.bridge.itell.RootAudioHelper $source $RATE $FRAME_BYTES '${stopFile.absolutePath}'"
            }

            for (launcher in launchers) {
                for (useExec in listOf(true, false)) {
                    val execPrefix = if (useExec) "exec " else ""
                    val cmd = launcher.buildCmd(execPrefix)
                    fullCommand = "su -c \"$cmd\""
                    val res = tryOpen(fullCommand, cmd, launcher.name)
                    if (res == true) return true
                }
            }
            // همچنین شکل su 0 را امتحان کن
            if (launchers.isNotEmpty()) {
                val launcher = launchers.first()
                val cmd = launcher.buildCmd("")
                val altCmd = "su 0 sh -c '$cmd'"
                fullCommand = altCmd
                val res = tryOpenAlt(altCmd, cmd, launcher.name)
                if (res == true) return true
            }
            if (failure == null) failure = "no launcher worked. lastCmd=${fullCommand}"
            return false
        }

    private fun tryOpen(fullCmd: String, innerCmd: String, label: String): Boolean? {
        fullStderr = ""
        failure = null
        ready = false
        exitCode = -999
        var p: Process? = null
        return try {
            p = ProcessBuilder("su", "-c", innerCmd).start()
            proc = p
            stdout = p.inputStream
            // stderr reader thread
            stderrThread = thread(name = "SamenDownlinkCapErr", isDaemon = true) {
                val sb = StringBuilder()
                try {
                    val reader = BufferedReader(InputStreamReader(p.errorStream))
                    var line = reader.readLine()
                    while (line != null) {
                        sb.append(line).append('\n')
                        fullStderr = sb.toString()
                        when {
                            line.contains("SAMEN-DL READY") -> ready = true
                            line.contains("SAMEN-DL BOOT") -> {} // just log
                            line.contains("SAMEN-DL EXIT") ||
                                line.contains("SAMEN-DL INIT_FAIL") ||
                                line.contains("SAMEN-DL START_FAIL") ||
                                line.contains("SAMEN-DL READ_FAIL") -> failure = line
                        }
                        line = reader.readLine()
                    }
                } catch (_: Throwable) {}
            }
            val deadline = SystemClock.elapsedRealtime() + HELPER_READY_MS
            while (SystemClock.elapsedRealtime() < deadline) {
                if (ready) return true
                if (failure != null) break
                if (!p.isAliveCompat()) {
                    // process exited; wait a bit for stderr to be captured
                    try { Thread.sleep(200) } catch (_: Throwable) {}
                    break
                }
                // Also check if stdout has data (binary PCM) - indicates helper started
                try {
                    if ((stdout?.available() ?: 0) > 0) {
                        // Could be binary data; treat as ready
                        ready = true
                    }
                } catch (_: Throwable) {}
                sleepQuiet(50)
            }
            if (ready) true else {
                try { Thread.sleep(200) } catch (_: Throwable) {}
                try { exitCode = p.exitValue() } catch (_: Throwable) { exitCode = -1 }
                if (failure == null) {
                    if (fullStderr.isNotBlank()) {
                        failure = fullStderr.trim().split("\n").lastOrNull()
                    } else if (exitCode >= 0) {
                        failure = "process exited (code=$exitCode) with no output. cmd=$innerCmd"
                    } else {
                        failure = "READY not reached (no output). cmd=$innerCmd"
                    }
                }
                try { p.destroy() } catch (_: Throwable) {}
                proc = null
                stdout = null
                null
            }
        } catch (t: Throwable) {
            failure = "${t.javaClass.simpleName}: ${t.message}. cmd=$innerCmd"
            try { p?.destroy() } catch (_: Throwable) {}
            null
        }
    }

    /** شکل جایگزین su (su 0 sh -c ...) برای دستگاه‌هایی که su -c را درست اجرا نمی‌کنند. */
    private fun tryOpenAlt(fullCmd: String, innerCmd: String, label: String): Boolean? {
        fullStderr = ""
        failure = null
        ready = false
        exitCode = -999
        var p: Process? = null
        return try {
            p = ProcessBuilder("su", "0", "sh", "-c", innerCmd).start()
            proc = p
            stdout = p.inputStream
            stderrThread = thread(name = "SamenDownlinkCapErr2", isDaemon = true) {
                val sb = StringBuilder()
                try {
                    val reader = BufferedReader(InputStreamReader(p.errorStream))
                    var line = reader.readLine()
                    while (line != null) {
                        sb.append(line).append('\n')
                        fullStderr = sb.toString()
                        when {
                            line.contains("SAMEN-DL READY") -> ready = true
                            line.contains("SAMEN-DL EXIT") || line.contains("SAMEN-DL INIT_FAIL") ||
                                line.contains("SAMEN-DL START_FAIL") || line.contains("SAMEN-DL READ_FAIL") -> failure = line
                        }
                        line = reader.readLine()
                    }
                } catch (_: Throwable) {}
            }
            val deadline = SystemClock.elapsedRealtime() + HELPER_READY_MS
            while (SystemClock.elapsedRealtime() < deadline) {
                if (ready) return true
                if (failure != null) break
                if (!p.isAliveCompat()) {
                    try { Thread.sleep(200) } catch (_: Throwable) {}
                    break
                }
                try { if ((stdout?.available() ?: 0) > 0) ready = true } catch (_: Throwable) {}
                sleepQuiet(50)
            }
            if (ready) true else {
                try { Thread.sleep(200) } catch (_: Throwable) {}
                try { exitCode = p.exitValue() } catch (_: Throwable) { exitCode = -1 }
                if (failure == null) {
                    if (fullStderr.isNotBlank()) failure = fullStderr.trim().split("\n").lastOrNull()
                    else if (exitCode >= 0) failure = "process exited (code=$exitCode) with no output. cmd=$innerCmd"
                    else failure = "READY not reached (no output). cmd=$innerCmd"
                }
                try { p.destroy() } catch (_: Throwable) {}
                proc = null; stdout = null
                null
            }
        } catch (t: Throwable) {
            failure = "${t.javaClass.simpleName}: ${t.message}. cmd=$innerCmd"
            try { p?.destroy() } catch (_: Throwable) {}
            null
        }
    }

        override fun read(buf: ByteArray): Int {
            val input = stdout ?: return -1
            return try {
                var total = 0
                while (total < buf.size) {
                    val n = input.read(buf, total, buf.size - total)
                    if (n <= 0) {
                        if (total == 0) return -1
                        break
                    }
                    total += n
                }
                total
            } catch (_: Throwable) {
                -1
            }
        }

        override fun close() {
            try { stdout?.close() } catch (_: Throwable) {}
            try { proc?.destroy() } catch (_: Throwable) {}
            try {
                val p = proc
                if (p != null && p.isAliveCompat()) {
                    val dl = System.currentTimeMillis() + 300
                    while (p.isAliveCompat() && System.currentTimeMillis() < dl) { Thread.sleep(20) }
                    if (p.isAliveCompat()) p.destroy()
                }
            } catch (_: Throwable) {}
            stdout = null
            proc = null
        }
    }

    /** ضبط از PCM تماس ALSA (Exynos): tinycap روی دستگاه ضبط واقعی کارت صدا. */
    private inner class AlsaSource : Source {
        private var proc: Process? = null
        private var stdout: InputStream? = null
        @Volatile private var ready = false
        @Volatile var failure: String? = null
        @Volatile var alsaStderr: String = ""
        @Volatile var pcmLabel: String = ""
        @Volatile private var stderrThread: Thread? = null

        /**
         * کارت/دستگاه ضبط از /proc/asound/pcm خوانده می‌شود، نه از شمارهٔ ثابت.
         * روی J2 یک کارت و یک خط I2S/AIF2 وجود دارد؛ خط تماس همان AIF2 است.
         * ترتیب اولویت: voice/call/modem، سپس aif2، سپس بقیه؛ dummy/bluetooth آخر.
         */
        private fun resolveCapturePcm(): Pair<Int, Int> {
            val txt = try {
                File("/proc/asound/pcm").readText()
            } catch (_: Throwable) {
                try {
                    val p = ProcessBuilder("su", "-c", "cat /proc/asound/pcm")
                        .redirectErrorStream(true).start()
                    val t = p.inputStream.bufferedReader().use { it.readText() }
                    try { p.waitFor() } catch (_: Throwable) {}
                    t
                } catch (_: Throwable) { "" }
            }
            var bestScore = Int.MAX_VALUE
            var bestCard = -1
            var bestDev = -1
            for (line in txt.lineSequence()) {
                val m = Regex("^(\\d+)-(\\d+):\\s*(.*)$").find(line.trim()) ?: continue
                val card = m.groupValues[1].toIntOrNull() ?: continue
                val dev = m.groupValues[2].toIntOrNull() ?: continue
                val rest = m.groupValues[3].lowercase()
                if (!rest.contains("capture")) continue
                val score = when {
                    rest.contains("dummy") || rest.contains("bluetooth") || rest.contains(" bt") -> 90
                    rest.contains("voice") || rest.contains("call") || rest.contains("modem") -> 0
                    rest.contains("aif2") -> 5
                    else -> 20
                }
                if (score < bestScore) {
                    bestScore = score
                    bestCard = card
                    bestDev = dev
                }
            }
            if (bestCard >= 0) {
                pcmLabel = "hw:$bestCard,$bestDev"
                return bestCard to bestDev
            }
            // /proc/asound/pcm خوانده نشد: همان مسیر پیش‌فرض قبلی، با برچسب صریح.
            pcmLabel = "hw:0,2 (fallback)"
            return 0 to 2
        }

        fun open(): Boolean {
            val bin = "/data/local/tmp/tinycap"
            val (card, dev) = resolveCapturePcm()
            // tinycap به stdout فقط وقتی نام فایل "--" باشد می‌نویسد، اما آنگاه گزینه‌ها نادیده گرفته می‌شوند.
            // پس از /dev/stdout استفاده می‌کنیم تا گزینه‌های کارت/دستگاه هم اعمال شوند.
            val cmd = "$bin /dev/stdout -D $card -d $dev -c 1 -r $RATE -b 16 -p 320 -n 4"
            return try {
                val p = ProcessBuilder("su", "-c", cmd).start()
                proc = p
                stdout = p.inputStream
                stderrThread = thread(name = "SamenAlsaCapErr", isDaemon = true) {
                    val sb = StringBuilder()
                    alsaStderr = "pcm=$pcmLabel\n"
                    try {
                        val reader = BufferedReader(InputStreamReader(p.errorStream))
                        var line = reader.readLine()
                        while (line != null) {
                            sb.append(line).append('\n')
                            if (line.contains("fail", true) || line.contains("error", true) ||
                                line.contains("unable", true) || line.contains("no such", true)) {
                                failure = line
                            }
                            line = reader.readLine()
                        }
                    } catch (_: Throwable) {}
                    if (failure == null && sb.isNotBlank()) {
                        // keep full stderr for diagnostics
                        failure = null
                    }
                    // store stderr in a field for diagnostics
                    alsaStderr = "pcm=$pcmLabel\n" + sb.toString()
                }
                Thread.sleep(300)
                if (!p.isAliveCompat()) {
                    failure = failure ?: "فرآیند tinycap خارج شد"
                    false
                } else {
                    ready = true
                    true
                }
            } catch (t: Throwable) {
                failure = "${t.javaClass.simpleName}: ${t.message}"
                false
            }
        }

        override fun read(buf: ByteArray): Int {
            val input = stdout ?: return -1
            return try {
                var total = 0
                while (total < buf.size) {
                    val n = input.read(buf, total, buf.size - total)
                    if (n <= 0) {
                        if (total == 0) return -1
                        break
                    }
                    total += n
                }
                total
            } catch (_: Throwable) {
                -1
            }
        }

        override fun close() {
            try { stdout?.close() } catch (_: Throwable) {}
            try { proc?.destroy() } catch (_: Throwable) {}
            try {
                val p = proc
                if (p != null && p.isAliveCompat()) {
                    val dl = System.currentTimeMillis() + 300
                    while (p.isAliveCompat() && System.currentTimeMillis() < dl) { Thread.sleep(20) }
                    if (p.isAliveCompat()) p.destroy()
                }
            } catch (_: Throwable) {}
            stdout = null
            proc = null
        }
    }

    /** ضبط درون‌برنامه‌ای (میکروفون یا هر منبعی که مجوزش را داریم). */
    private inner class LocalSource(private val source: Int, val label: String) : Source {
        private var rec: AudioRecord? = null

        fun open(): Boolean {
            return try {
                val min = AudioRecord.getMinBufferSize(
                    RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                )
                val bufBytes = maxOf(if (min > 0) min else FRAME_BYTES * 4, FRAME_BYTES * 4)
                val r = AudioRecord(
                    source, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufBytes
                )
                if (r.state != AudioRecord.STATE_INITIALIZED) {
                    try { r.release() } catch (_: Throwable) {}
                    return false
                }
                r.startRecording()
                if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    try { r.release() } catch (_: Throwable) {}
                    return false
                }
                rec = r
                true
            } catch (_: Throwable) {
                false
            }
        }

        override fun read(buf: ByteArray): Int {
            val r = rec ?: return -1
            return try {
                var total = 0
                while (total < buf.size) {
                    val n = r.read(buf, total, buf.size - total)
                    if (n <= 0) {
                        if (total == 0) return -1
                        break
                    }
                    total += n
                }
                total
            } catch (_: Throwable) {
                -1
            }
        }

        override fun close() {
            val r = rec
            rec = null
            try { r?.stop() } catch (_: Throwable) {}
            try { r?.release() } catch (_: Throwable) {}
        }
    }
}

/**
 * کلاس کمکی که با app_process و uid=0 اجرا می‌شود.
 * فقط PCM خام را روی stdout می‌نویسد و وضعیت را روی stderr اعلام می‌کند.
 */
object RootAudioHelper {

    @JvmStatic
    fun main(args: Array<String>) {
        val source = args.getOrNull(0)?.toIntOrNull() ?: 3
        val rate = args.getOrNull(1)?.toIntOrNull() ?: DownlinkCapture.RATE
        val frame = (args.getOrNull(2)?.toIntOrNull() ?: DownlinkCapture.FRAME_BYTES).coerceIn(320, 8192)
        val stopPath = args.getOrNull(3)

        val out = BufferedOutputStream(FileOutputStream(FileDescriptor.out), 8192)
        startParentWatchdog(stopPath)
        try { System.err.println("SAMEN-DL BOOT uid=${android.os.Process.myUid()} cp=${System.getProperty("java.class.path")}") } catch (_: Throwable) {}
        System.err.flush()

        // Samsung Exynos: به HAL بگوییم تماس وصل است تا مسیر صوتی تماس (VOICE_DOWNLINK و غیره)
        // فعال شود. بدون این پارامتر، AudioRecord باز می‌شود اما صفر برمی‌گرداند.
        try {
            val ctx = try {
                Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication").invoke(null) as? android.content.Context
            } catch (_: Throwable) { null }
            if (ctx != null) {
                val am = ctx.getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager
                am?.mode = android.media.AudioManager.MODE_IN_CALL
                try { am?.setParameters("l_call_ril_state_connected=true") } catch (_: Throwable) {}
                try { am?.setParameters("g_call_state=1") } catch (_: Throwable) {}
                System.err.println("SAMEN-DL AUDIOMODE set (ctx available)")
            } else {
                System.err.println("SAMEN-DL AUDIOMODE no ctx (will rely on main app)")
            }
        } catch (t: Throwable) {
            System.err.println("SAMEN-DL AUDIOMODE err: ${t.javaClass.simpleName}: ${t.message}")
        }
        System.err.flush()

        var rec: AudioRecord? = null
        try {
            val min = AudioRecord.getMinBufferSize(
                rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val bufBytes = maxOf(if (min > 0) min else frame * 4, frame * 4)
            rec = AudioRecord(
                source, rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, bufBytes
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                System.err.println("SAMEN-DL INIT_FAIL state=${rec.state}")
                return
            }
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                System.err.println("SAMEN-DL START_FAIL state=${rec.recordingState}")
                return
            }
            System.err.println("SAMEN-DL READY src=$source rate=$rate frame=$frame")
            System.err.flush()

            val buf = ByteArray(frame)
            while (true) {
                var got = 0
                while (got < frame) {
                    val n = rec.read(buf, got, frame - got)
                    if (n <= 0) {
                        System.err.println("SAMEN-DL READ_FAIL n=$n got=$got")
                        return
                    }
                    got += n
                }
                out.write(buf)
                out.flush()
            }
        } catch (t: Throwable) {
            System.err.println("SAMEN-DL EXIT ${t.javaClass.simpleName}: ${t.message}")
        } finally {
            try { rec?.stop() } catch (_: Throwable) {}
            try { rec?.release() } catch (_: Throwable) {}
            System.err.println("SAMEN-DL STOPPED")
            System.err.flush()
            try { out.flush() } catch (_: Throwable) {}
            try { out.close() } catch (_: Throwable) {}
        }
    }

    /**
     * اگر برنامه اصلی بسته شود، ppid این پروسه ۱ می‌شود؛ آن‌وقت خودش خارج می‌شود
     * تا ضبط در پس‌زمینه رها نشود.
     */
    private fun startParentWatchdog(stopPath: String?) {
        val t = Thread {
            while (true) {
                try {
                    Thread.sleep(1000)
                    // فایل توقف: برنامهٔ اصلی هنگام پایان تماس آن را می‌سازد.
                    if (stopPath != null && stopPath.isNotBlank() && File(stopPath).exists()) {
                        System.err.println("SAMEN-DL STOP_FILE")
                        try { File(stopPath).delete() } catch (_: Throwable) {}
                        Runtime.getRuntime().halt(0)
                    }
                    val stat = File("/proc/self/stat").readText()
                    val close = stat.lastIndexOf(')')
                    if (close > 0) {
                        val parts = stat.substring(close + 2).trim().split(' ')
                        val ppid = parts.getOrNull(1)?.toIntOrNull() ?: -1
                        if (ppid <= 1) {
                            System.err.println("SAMEN-DL ORPHAN")
                            Runtime.getRuntime().halt(0)
                        }
                    }
                } catch (_: Throwable) {
                    // اگر /proc در دسترس نبود، فقط ادامه بده.
                }
            }
        }
        t.isDaemon = true
        t.start()
    }
}
