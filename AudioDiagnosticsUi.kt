package com.bridge.itell

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Phase 3 — ابزار تشخیص صوتی (فقط-خواندن).
 *
 * این ابزار هیچ کنترل Mixer را تغییر نمی‌دهد، هیچ تنظیم سیستمی را عوض نمی‌کند و
 * هیچ صدایی را به مسیر تماس تزریق نمی‌کند. فقط:
 *   1) محیط صوتی دستگاه را گزارش می‌کند.
 *   2) برای هر منبع AudioRecord تلاش می‌کند ۱ ثانیه ضبط کند و سطح سیگنال را می‌سنجد.
 *   3) در صورت وجود Root، خروجی tinymix / /proc/asound / رشته‌های HAL / SELinux را می‌خواند.
 *
 * نتایج برای تشخیص مسیر واقعی Downlink روی J2 (Exynos 3475) استفاده می‌شوند.
 */
object AudioDiagnosticsUi {

    private val SOURCES = listOf(
        Triple("VOICE_DOWNLINK", MediaRecorder.AudioSource.VOICE_DOWNLINK, "صدای مخاطب (نیازمند CAPTURE_AUDIO_OUTPUT)"),
        Triple("VOICE_UPLINK", MediaRecorder.AudioSource.VOICE_UPLINK, "صدای میکروفون سمت مودم"),
        Triple("VOICE_CALL", MediaRecorder.AudioSource.VOICE_CALL, "هر دو جهت با هم"),
        Triple("VOICE_COMMUNICATION", MediaRecorder.AudioSource.VOICE_COMMUNICATION, "میکروفون با پردازش تماس"),
        Triple("MIC", MediaRecorder.AudioSource.MIC, "میکروفون خام"),
        Triple("DEFAULT", MediaRecorder.AudioSource.DEFAULT, "منبع پیش‌فرض")
    )

    fun show(activity: Activity) {
        val ctx = activity
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = SamenGlass.backdrop(ctx)
            setPadding(dp(ctx, 16), dp(ctx, 16), dp(ctx, 16), dp(ctx, 12))
        }

        val title = TextView(ctx).apply {
            text = "ابزار تشخیص صدا"
            textSize = 18f
            setTextColor(SamenGlass.TEXT)
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
        }
        root.addView(title)

        val subtitle = TextView(ctx).apply {
            text = "فقط-خواندن • هیچ Mixer یا تنظیمی تغییر نمی‌کند\nبرای نتیجه معتبر، روی J2 و در حین تماس واقعی اجرا کنید."
            textSize = 11f
            setTextColor(SamenGlass.TEXT_MUTED)
            setPadding(0, dp(ctx, 4), 0, dp(ctx, 10))
        }
        root.addView(subtitle)

        val output = TextView(ctx).apply {
            textSize = 10.5f
            setTextColor(SamenGlass.TEXT_MUTED)
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            text = "آماده.\n"
        }
        val scroll = ScrollView(ctx).apply {
            background = SamenGlass.glass(ctx, 16)
            setPadding(dp(ctx, 10), dp(ctx, 10), dp(ctx, 10), dp(ctx, 10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(output)
        }
        output.movementMethod = ScrollingMovementMethod()
        root.addView(scroll)

        val main = Handler(Looper.getMainLooper())
        val buffer = StringBuilder()

        fun append(line: String) {
            buffer.append(line).append('\n')
            main.post {
                output.text = buffer.toString()
                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            }
        }

        val buttonRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(ctx, 10), 0, 0)
        }

        val runBtn = chip(ctx, "شروع تست", SamenGlass.ACCENT) {
            buffer.setLength(0)
            append("=== Samen Pro Audio Diagnostics ===")
            append("device=${Build.MANUFACTURER} ${Build.MODEL} • API ${Build.VERSION.SDK_INT}")
            Thread {
                try {
                    probeEnvironment(ctx, ::append)
                    probeSources(ctx, ::append)
                    probeRoot(ctx, ::append)
                } catch (t: Throwable) {
                    append("!! خطای غیرمنتظره: ${t.javaClass.simpleName}: ${t.message}")
                }
                append("=== پایان. این خروجی را کپی و ارسال کنید. ===")
            }.start()
        }
        buttonRow.addView(runBtn)

        buttonRow.addView(chip(ctx, "تست خروجی صدا", SamenGlass.ACCENT_SOFT) {
            append("در حال پخش تُن ۴۴۰ هرتز از مسیر STREAM_VOICE_CALL...")
            Thread {
                val ok = playTestTone(ctx)
                append("AudioTrack(16k, VOICE_CALL): " + if (ok) "پخش شد — اگر صدا را شنیدید مسیر خروجی سالم است" else "ناموفق (دستگاه/مسیر اجازه نداد)")
            }.start()
        })

        buttonRow.addView(chip(ctx, "تست کامل Root", SamenGlass.ACCENT_SOFT) {
            buffer.setLength(0)
            append("در حال اجرای تست کامل Root — گزارش در فایل نوشته می‌شود (تا ۶۰ ثانیه)…")
            Thread {
                try {
                    runRootSelfTest(ctx, ::append)
                } catch (t: Throwable) {
                    append("!! خطا در تست Root: ${t.javaClass.simpleName}: ${t.message}")
                }
            }.start()
        })

        buttonRow.addView(chip(ctx, "تست Downlink", SamenGlass.ACCENT_SOFT) {
            append("در حال آزمون ضبط Downlink (۸ ثانیه) — این تست فقط می‌خواند و چیزی را تغییر نمی‌دهد...")
            Thread {
                try {
                    runDownlinkTest(ctx, ::append)
                } catch (t: Throwable) {
                    append("!! خطا در آزمون Downlink: ${t.javaClass.simpleName}: ${t.message}")
                }
            }.start()
        })

        buttonRow.addView(chip(ctx, "تشخیص Uplink", SamenGlass.ACCENT_SOFT) {
            val r = CallAudioRouter.lastActiveRouter
            if (r == null) {
                append("هیچ تماس فعالی نیست. ابتدا تماس بگیرید، سپس این گزینه را بزنید.")
            } else {
                append(r.audioDiagnosticSnapshot())
            }
        })

        buttonRow.addView(chip(ctx, "کپی", SamenGlass.TEXT_DIM) {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("SamenAudioDiag", buffer.toString()))
            Toast.makeText(ctx, "خروجی کپی شد", Toast.LENGTH_SHORT).show()
        })

        root.addView(buttonRow)

        val dialog = AlertDialog.Builder(ctx)
            .setView(root)
            .setNegativeButton("بستن", null)
            .create()
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(SamenGlass.backdrop(ctx))
            dialog.window?.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        }
        dialog.show()
    }

    // ---------------------------------------------------------------- probes

    private fun probeEnvironment(ctx: Context, out: (String) -> Unit) {
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            out("-- محیط صوتی --")
            out("mode=${modeName(am.mode)} speakerphone=${am.isSpeakerphoneOn} micMute=${am.isMicrophoneMute}")
            out("volVoiceCall=${am.getStreamVolume(AudioManager.STREAM_VOICE_CALL)}/${am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)} volMusic=${am.getStreamVolume(AudioManager.STREAM_MUSIC)}/${am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}")
            out("sampleRate=${am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)} framesPerBuffer=${am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)}")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val devs = am.getDevices(AudioManager.GET_DEVICES_ALL)
                val text = devs.joinToString(", ") { "${typeName(it.type)}#${it.id}" }
                out("devices=[$text]")
            } else {
                out("devices: API<23 (فقط speakerphone=$am.isSpeakerphoneOn)")
            }
        } catch (t: Throwable) {
            out("!! محیط صوتی: ${t.message}")
        }
    }

    private fun probeSources(ctx: Context, out: (String) -> Unit) {
        out("-- آزمون منابع ضبط (۱ ثانیه هر منبع) --")
        if (!hasRecordPermission(ctx)) {
            out("بدون مجوز RECORD_AUDIO — ابتدا مجوز را از تنظیمات بدهید")
            return
        }
        for ((name, source, desc) in SOURCES) {
            val result = captureOnce(source)
            out("$name ($source) [$desc] → $result")
        }
    }

    private fun captureOnce(source: Int): String {
        var rec: AudioRecord? = null
        return try {
            val rate = 16000
            val minBuf = AudioRecord.getMinBufferSize(
                rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) return "getMinBufferSize نامعتبر ($minBuf)"
            val bufSize = maxOf(minBuf, rate) // ~0.5s
            rec = AudioRecord(
                source, rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, bufSize * 2
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                "ساخت شد اما INITIALIZED نیست (state=${rec.state}) — احتمالاً مجوز/مسیر موجود نیست"
            } else {
                rec.startRecording()
                if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    "startRecording ناموفق (state=${rec.recordingState})"
                } else {
                    val samples = ShortArray(rate) // 1s
                    var read = 0
                    val deadline = System.currentTimeMillis() + 1500
                    while (read < samples.size && System.currentTimeMillis() < deadline) {
                        val n = rec.read(samples, read, samples.size - read)
                        if (n <= 0) break
                        read += n
                    }
                    rec.stop()
                    if (read <= 0) "ضبط شد اما داده‌ای برنگشت (read<=0)"
                    else level(samples, read)
                }
            }
        } catch (t: Throwable) {
            "خطا: ${t.javaClass.simpleName}: ${t.message}"
        } finally {
            try { rec?.release() } catch (_: Throwable) {}
        }
    }

    private fun level(s: ShortArray, count: Int): String {
        var sum = 0.0
        var peak = 0
        var clip = 0
        for (i in 0 until count) {
            val v = s[i].toInt()
            sum += v.toDouble() * v
            if (abs(v) > peak) peak = abs(v)
            if (abs(v) >= 32760) clip++
        }
        val rms = sqrt(sum / count)
        val dbfs = if (rms < 1.0) -90.0 else 20 * log10(rms / 32768.0)
        // نسبت نمونه‌های saturated (برای تشخیص clipping/نویز)
        val clipRatio = clip.toDouble() / count.toDouble()
        val verdict = when {
            peak == 0 -> "سکوت کامل (همه صفر) — مسیر داده نمی‌دهد"
            dbfs < -50 -> "سیگنال بسیار ضعیف"
            clipRatio > 0.05 -> "سیگنال با clipping بالا — احتمال نویز/اشباع"
            else -> "سیگنال دارد"
        }
        return String.format(
            java.util.Locale.US,
            "OK • read=%d • peak=%d • RMS=%.1f dBFS • clip=%.3f • %s", count, peak, dbfs, clipRatio, verdict
        )
    }

    private fun probeRoot(ctx: Context, out: (String) -> Unit) {
        out("-- بررسی Root --")
        val id = runSu("id", 5000)
        out("su -c id → ${id.trim().ifEmpty { "(بدون خروجی)" }}")
        if (!id.contains("uid=0")) {
            out("Root در دسترس نیست؛ بخش HAL/میکسر رد شد. (روی J2 باید SuperSU اجازه بدهد)")
            return
        }
        out("-- tinymix (جستجوی مسیرها) --")
        out(
            runSu(
                "command -v tinymix 2>&1; " +
                    "for p in /system/bin/tinymix /system/xbin/tinymix /vendor/bin/tinymix /sbin/tinymix /data/local/tmp/tinymix; do " +
                    "if [ -e \"\$p\" ]; then echo \"FOUND: \$p\"; ls -l \"\$p\"; fi; done; " +
                    "echo '--find--'; find / -name 'tinymix' 2>/dev/null; " +
                    "echo '--tiny*--'; find / -name 'tiny*' -type f 2>/dev/null",
                12000
            ).take(4000)
        )
        out("-- tinymix (اجرا اگر موجود باشد) --")
        out(runSu("/data/local/tmp/tinymix 2>&1 || tinymix 2>&1 || echo '(tinymix موجود نیست)'", 8000).take(4000))
        out("-- amixer / ابزارهای tiny --")
        out(
            runSu(
                "command -v amixer 2>&1; command -v tinyplay 2>&1; command -v tinycap 2>&1; command -v tinypcminfo 2>&1; " +
                    "ls /system/bin 2>/dev/null | grep -iE 'tiny|amixer|alsamixer'",
                6000
            ).take(2000)
        )
        out("-- ALSA / PCM --")
        out(runSu("cat /proc/asound/cards 2>&1; echo '---PCM---'; cat /proc/asound/pcm 2>&1; echo '---DEV---'; ls -l /dev/snd 2>&1", 8000).take(4000))
        out("-- HAL صوتی --")
        out(runSu("ls /system/lib/hw | grep -i audio", 6000).take(2000))
        out("-- رشته‌های مسیر در HAL --")
        out(
            runSu(
                "for f in /system/lib/hw/audio.primary.*.so; do echo \"# \$f\"; grep -aioE 'incall|voice|downlink|uplink|slim|mixer|multimedia' \"\$f\" 2>/dev/null; done",
                15000
            ).take(4000)
        )
        out("-- SELinux --")
        out(runSu("getenforce 2>&1", 4000).trim())
    }

    /**
     * تست کامل Root — نتیجه در فایل روی خود گوشی نوشته می‌شود (نه فقط روی لوله).
     *
     * چرا فایل: در تست‌های قبلی خروجی helper روی لولهٔ su گم می‌شد و «exit code 0
     * بدون خروجی» گزارش شد. آن گزارش قابل اعتماد نبود. با نوشتن در فایل، اگر ابزاری
     * اجرا نشود یا timeout بخورد خودش در همان فایل ثبت می‌شود.
     */
    private fun runRootSelfTest(ctx: Context, out: (String) -> Unit) {
        val d = "$"
        val script = """
T=/data/local/tmp/samen_selftest.txt
: > $d T
echo "=== platform ===" >> $d T
getprop ro.product.model >> $d T 2>&1
getprop ro.build.version.release >> $d T 2>&1
uname -a >> $d T 2>&1
id >> $d T 2>&1
getenforce >> $d T 2>&1
echo "=== asound cards ===" >> $d T
cat /proc/asound/cards >> $d T 2>&1
echo "=== asound pcm ===" >> $d T
cat /proc/asound/pcm >> $d T 2>&1
echo "=== asound devices ===" >> $d T
cat /proc/asound/devices >> $d T 2>&1
echo "=== dev snd ===" >> $d T
ls -l /dev/snd >> $d T 2>&1
echo "=== tinymix ===" >> $d T
(/data/local/tmp/tinymix 2>&1 || tinymix 2>&1) | head -400 >> $d T
echo "=== tools ===" >> $d T
for b in tinymix tinycap tinyplay tinypcminfo timeout od dd head; do echo -n "$d b=" >> $d T; command -v $d b >> $d T 2>&1 || echo "(none)" >> $d T; done
echo "=== audio flinger ===" >> $d T
dumpsys media.audio_flinger 2>&1 | head -50 >> $d T
echo "=== capture probe ===" >> $d T
for dev in 0 1 2 3 4 5 8; do
  F=/data/local/tmp/cap$d dev.pcm
  rm -f $d F
  timeout 2 /data/local/tmp/tinycap $d F -D 0 -d $d dev -c 1 -r 16000 -b 16 >> $d T 2>&1
  if [ -f $d F ]; then
    echo "dev$d dev size=$d (wc -c < $d F)" >> $d T
    od -An -v -td2 $d F 2>/dev/null | head -3 >> $d T
  else
    echo "dev$d dev no-file" >> $d T
  fi
done
echo "=== playback probe ===" >> $d T
for dev in 0 1 2 3 4 5 8; do
  dd if=/dev/zero bs=320 count=10 2>/dev/null | timeout 2 /data/local/tmp/tinyplay - -D 0 -d $d dev -c 1 -r 16000 -b 16 >> $d T 2>&1
  echo "dev$d dev exit=$d ?" >> $d T
done
echo "=== end ===" >> $d T
cat $d T
"""
        val text = runSu(script, 60000)
        out(text.take(12000))
        try {
            val f = java.io.File(ctx.getExternalFilesDir(null), "SamenSelfTest.txt")
            f.writeText(text)
            out("")
            out("گزارش کامل در این فایل ذخیره شد: ${f.absolutePath}")
            out("این فایل را برای بررسی بفرستید.")
        } catch (t: Throwable) {
            out("ذخیره در فایل ناموفق: ${t.javaClass.simpleName}")
        }
    }

    private fun runSu(cmd: String, timeoutMs: Long): String {        var proc: Process? = null
        return try {
            val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
            proc = p
            val sb = StringBuilder()
            val reader = BufferedReader(InputStreamReader(p.inputStream))
            val drain = Thread {
                try {
                    var line = reader.readLine()
                    var chars = 0
                    while (line != null && chars < 20000) {
                        sb.append(line).append('\n')
                        chars += line.length + 1
                        line = reader.readLine()
                    }
                } catch (_: Throwable) {}
            }
            drain.isDaemon = true
            drain.start()
            val deadline = System.currentTimeMillis() + timeoutMs
            var finished = false
            while (System.currentTimeMillis() < deadline) {
                try {
                    p.exitValue()
                    finished = true
                    break
                } catch (_: IllegalThreadStateException) {
                    try { Thread.sleep(50) } catch (_: InterruptedException) { break }
                }
            }
            if (!finished) {
                try { p.destroy() } catch (_: Throwable) {}
                drain.join(1000)
                return (sb.toString() + "\n(زمان تمام شد)").trim()
            }
            drain.join(1500)
            sb.toString().trim()
        } catch (t: Throwable) {
            "خطا: ${t.javaClass.simpleName}: ${t.message}"
        } finally {
            try { proc?.destroy() } catch (_: Throwable) {}
        }
    }

    // ------------------------------------------------------------ downlink

    /**
     * آزمون واقعی موتور ضبط Downlink: منبع را انتخاب می‌کند، سطح سیگنال را نشان می‌دهد
     * و صریح می‌گوید که آیا از مسیر تماس ضبط شده یا از میکروفون.
     */
    private fun runDownlinkTest(ctx: Context, out: (String) -> Unit) {
        out("-- آزمون Downlink (۸ ثانیه) --")
        out("Root: " + if (DownlinkCapture.hasRoot()) "در دسترس" else "در دسترس نیست (فقط میکروفون)")
        val mode = ctx.getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).getString("audio_path_mode", "auto") ?: "auto"
        val cap = DownlinkCapture(ctx, onState = { msg -> out("وضعیت: $msg") }, forcedMode = mode)
        var bestPeak = 0
        var lastLog = 0L
        try {
            cap.start()
            val deadline = System.currentTimeMillis() + 8000
            val buf = ByteArray(DownlinkCapture.FRAME_BYTES)
            while (System.currentTimeMillis() < deadline) {
                val n = cap.readFrame(buf, 200)
                if (n <= 0) continue
                if (cap.lastPeak > bestPeak) bestPeak = cap.lastPeak
                val now = System.currentTimeMillis()
                if (now - lastLog >= 500) {
                    lastLog = now
                    out(
                        String.format(
                            java.util.Locale.US,
                            "  %s • peak=%d • %.1f dBFS",
                            cap.activeLabel, cap.lastPeak, cap.lastDbFs
                        )
                    )
                }
            }
            out("منبع نهایی: ${cap.activeLabel}")
            out(
                if (cap.isRealDownlink) "نتیجه: ضبط از مسیر واقعی تماس (Downlink) انجام شد ✅"
                else "نتیجه: مسیر واقعی تماس به دست نیامد؛ جریان فعلی جایگزین است ❌"
            )
            out(if (bestPeak > 0) "سیگنال دیده شد (peak=$bestPeak)" else "همه نمونه‌ها صفر بودند")
            out("اندازه‌گیری نهایی هر منبع: peak=${cap.lastProbePeak} rms=${cap.lastProbeRms}")
            out(String.format(java.util.Locale.US, "指標: silenceRatio=%.2f peakStdDev=%.1f clippingRatio=%.3f (آخرین فریم)", cap.lastSilenceRatio, cap.lastPeakStdDev, cap.lastClippingRatio))
            val verdict = when {
                cap.isRealDownlink && cap.lastPeakStdDev > 200 && cap.lastSilenceRatio < 0.9 -> "احتمال بالا: صدای واقعی مخاطب (پیک متغیر، نه نویز ثابت)"
                cap.isRealDownlink && cap.lastPeakStdDev <= 200 -> "احتمال پایین: پیک تقریباً ثابت — احتمالاً نویز کف، نه صدا"
                !cap.isRealDownlink -> "بدون مسیر دیجیتال — فقط جایگزین/آکوستیک"
                else -> "نامشخص"
            }
            out("ارزیابی: $verdict")
            out("--- تشخیص Helper ---")
            out("lastHelperDiagnostic=${cap.lastHelperDiagnostic}")
            out("lastCandidateResults=${cap.lastCandidateResults}")
            out("lastFullCommand=${cap.lastFullCommand}")
            out("برای نتیجه معتبر باید در حین تماس واقعی و با صحبت مخاطب اجرا شود.")
        } finally {
            cap.release()
        }
    }

    // ---------------------------------------------------------------- tone

    private fun playTestTone(ctx: Context): Boolean {
        var track: AudioTrack? = null
        return try {
            val rate = 16000
            val seconds = 1.5
            val count = (rate * seconds).toInt()
            val samples = ShortArray(count)
            for (i in 0 until count) {
                samples[i] = (kotlin.math.sin(2 * Math.PI * 440.0 * i / rate) * 8000).toInt().toShort()
            }
            val minBuf = AudioTrack.getMinBufferSize(
                rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) return false
            track = AudioTrack(
                AudioManager.STREAM_VOICE_CALL, rate,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, samples.size * 2), AudioTrack.MODE_STREAM
            )
            if (track.state != AudioTrack.STATE_INITIALIZED) return false
            track.play()
            var written = 0
            while (written < samples.size) {
                val n = track.write(samples, written, minOf(1600, samples.size - written))
                if (n <= 0) break
                written += n
            }
            Thread.sleep((seconds * 1000).toLong())
            true
        } catch (t: Throwable) {
            false
        } finally {
            try { track?.stop() } catch (_: Throwable) {}
            try { track?.release() } catch (_: Throwable) {}
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun hasRecordPermission(ctx: Context): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(
            ctx, android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun modeName(mode: Int): String = when (mode) {
        AudioManager.MODE_NORMAL -> "NORMAL"
        AudioManager.MODE_RINGTONE -> "RINGTONE"
        AudioManager.MODE_IN_CALL -> "IN_CALL"
        AudioManager.MODE_IN_COMMUNICATION -> "IN_COMMUNICATION"
        else -> "MODE_$mode"
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.M)
    private fun typeName(type: Int): String = when (type) {
        android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "EARPIECE"
        android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "SPEAKER"
        android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET -> "WIRED_HEADSET"
        android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "HEADPHONE"
        android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "BT_SCO"
        android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "BT_A2DP"
        android.media.AudioDeviceInfo.TYPE_USB_HEADSET -> "USB_HEADSET"
        android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC -> "BUILTIN_MIC"
        android.media.AudioDeviceInfo.TYPE_TELEPHONY -> "TELEPHONY"
        else -> "DEV_$type"
    }

    private fun dp(ctx: Context, v: Int) = SamenGlass.dp(ctx, v)

    private fun chip(ctx: Context, label: String, color: Int, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            text = label
            textSize = 11.5f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = SamenGlass.tinted(ctx, color, 14, 0x40)
            setPadding(dp(ctx, 12), dp(ctx, 9), dp(ctx, 12), dp(ctx, 9))
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ).apply { rightMargin = dp(ctx, 6) }
            setOnClickListener { onClick() }
        }
}
