package com.bridge.itell

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Samen Pro 9.3 — Software Acoustic Echo Canceller (AEC).
 *
 * چرا لازم است: صدای مخاطب از بلندگو/گوشی S26 پخش می‌شود و همان صدا با تأخیر
 * کوتاه توسط میکروفون S26 دوباره برداشته می‌شود. آن نسخهٔ تأخیردار دوباره به
 * J2 و از آنجا به مسیر Uplink تماس تزریق می‌شود؛ نتیجه: مخاطب صدای خودش را
 * با تأخیر می‌شنود (اکو).
 *
 * این کلاس یک فیلتر تطبیقی NLMS در حوزهٔ زمان است:
 *   1) مرجع (reference) دقیقاً همان فریم‌هایی است که روی AudioTrack پخش می‌شود.
 *   2) تأخیر مسیر آکوستیک با همبستگی انرژی فریم‌ها تخمین زده می‌شود.
 *   3) فیلتر ۳۲ میلی‌ثانیه‌ای (۵۱۲ تپ @16kHz) مسیر پژواک را مدل و از سیگنال
 *      میکروفون کم می‌کند.
 *   4) آشکارساز Double-Talk تطبیق فیلتر را در هنگام صحبت هم‌زمان متوقف می‌کند
 *      تا صدای کاربر حذف/خراب نشود.
 *   5) سرکوب‌کنندهٔ پژواک باقی‌مانده (Residual Echo Suppressor) با کاهش نرم
 *      به‌جای قطع ناگهانی، اثر اکوی باقی‌مانده را کم می‌کند.
 *
 * کلاس کاملاً Kotlin خالص است تا روی Android 5.1 (J2) و S26 یکسان کار کند و
 * هیچ وابستگی NDK/سخت‌افزاری نداشته باشد.
 */
class EchoCanceller(
    private val sampleRate: Int = 16000,
    private val frameSamples: Int = 320,
    filterTaps: Int = 512,
    private val maxDelaySamples: Int = 4800,
    strength: Int = STRENGTH_AUTO
) {
    companion object {
        const val STRENGTH_AUTO = 1
        const val STRENGTH_STRONG = 2
    }

    private val taps = filterTaps.coerceAtLeast(64)

    /** طول بافر مرجع: کل پنجرهٔ جست‌وجوی تأخیر + طول فیلتر، با گرد کردن به توان دو. */
    private val capacity: Int = run {
        var c = 1
        val need = maxDelaySamples + taps + frameSamples * 2
        while (c < need) c = c shl 1
        c
    }
    private val mask = capacity - 1
    private val refRing = FloatArray(capacity)
    private var refTotal: Long = 0L

    private val weights = FloatArray(taps)
    private val xLine = FloatArray(taps)
    private var delaySamples = 0

    // تخمین تأخیر در سطح فریم (۲۰ms) — ارزان و پایدار
    private val histLen = 48
    private val micEnergyHist = FloatArray(histLen)
    private val refEnergyHist = FloatArray(histLen)
    private var histPos = 0
    private var framesSeen = 0
    private var refAccum = 0.0
    private var refAccumCount = 0

    private val mu = if (strength == STRENGTH_STRONG) 0.55f else 0.32f
    private val residualMinGain = if (strength == STRENGTH_STRONG) 0.10f else 0.28f
    private val residualAggression = if (strength == STRENGTH_STRONG) 1.25f else 0.85f

    /** آخرین مقدار ERLE (میزان کاهش پژواک) به دسی‌بل — برای نمایش در UI. */
    @Volatile var lastErleDb: Float = 0f
        private set

    /** آیا فیلتر در این فریم به‌روزرسانی شد (Double-Talk نبود). */
    @Volatile var lastDoubleTalk: Boolean = false
        private set

    @Volatile var lastDelayMs: Int = 0
        private set

    /** میانگین سطح پژواک تخمینی (RMS) برای لاگ/UI. */
    @Volatile var lastEchoRms: Int = 0
        private set

    /** فریم مرجع را اضافه می‌کند؛ باید دقیقاً یک فریم (frameSamples) باشد. */
    fun pushReference(pcm: ByteArray, len: Int) {
        val count = min(len / 2, frameSamples)
        var i = 0
        while (i < count) {
            val lo = pcm[i * 2].toInt() and 0xFF
            val hi = pcm[i * 2 + 1].toInt()
            val s = ((hi shl 8) or lo).toShort().toFloat()
            refRing[(refTotal and mask.toLong()).toInt()] = s
            refTotal++
            refAccum += (s * s).toDouble()
            refAccumCount++
            i++
        }
        if (refAccumCount >= frameSamples) {
            refEnergyHist[histPos] = sqrt(refAccum / refAccumCount).toFloat()
            refAccum = 0.0
            refAccumCount = 0
        }
    }

    /**
     * فریم میکروفون را در محل (in-place) تصحیح می‌کند.
     * خروجی همان len بایت ورودی است ولی بدون مؤلفهٔ پژواک بلندگو.
     */
    fun process(micPcm: ByteArray, len: Int) {
        val count = min(len / 2, frameSamples)
        if (count <= 0) return

        var echoSum = 0.0
        var micSum = 0.0
        var outSum = 0.0

        // --- پاس اول: تخمین پژواک و خطا ---
        var n = 0
        while (n < count) {
            val lo = micPcm[n * 2].toInt() and 0xFF
            val hi = micPcm[n * 2 + 1].toInt()
            val mic = ((hi shl 8) or lo).toShort().toFloat()

            val base = refTotal - delaySamples - 1L - n
            var y = 0f
            var energy = 0f
            var j = 0
            while (j < taps) {
                val p = base - j
                val v = if (p < 0L || (refTotal - p) > capacity) 0f else refRing[(p and mask.toLong()).toInt()]
                xLine[j] = v
                y += weights[j] * v
                energy += v * v
                j++
            }

            lastErleDb = lastErleDb // no-op برای خوانایی
            echoSum += (y * y).toDouble()
            micSum += (mic * mic).toDouble()

            val e = mic - y
            outSum += (e * e).toDouble()

            // --- به‌روزرسانی NLMS (فقط اگر Double-Talk نباشد) ---
            val muEff = if (lastDoubleTalk) mu * 0.05f else mu
            if (energy > 1f) {
                val step = (muEff / (energy + 1f))
                var k = 0
                while (k < taps) {
                    weights[k] += step * e * xLine[k]
                    k++
                }
            }
            n++
        }

        val micRms = sqrt(micSum / count)
        val echoRms = sqrt(echoSum / count)
        val residualRms = sqrt(outSum / count)

        // --- آشکارساز Double-Talk: میکروفون بسیار بلندتر از پژواک تخمینی ---
        lastDoubleTalk = micRms > (echoRms * 2.6f + 220f)
        lastEchoRms = echoRms.toInt()

        // ERLE: چه مقدار از انرژی میکروفون با فیلتر توضیح داده شد
        lastErleDb = if (micRms > 1f && echoRms > 1f) {
            val erle = 20.0 * Math.log10((micRms / Math.max(1.0, residualRms)).toDouble())
            erle.toFloat().coerceIn(0f, 45f)
        } else 0f

        // --- سرکوب پژواک باقی‌مانده ---
        val gain: Float = if (lastDoubleTalk || micRms < 40f) {
            1f
        } else {
            val ratio = (echoRms / (micRms + 1.0)).toFloat().coerceIn(0f, 1f)
            (1f - residualAggression * ratio).coerceIn(residualMinGain, 1f)
        }

        // --- پاس دوم: نوشتن خروجی نهایی ---
        n = 0
        while (n < count) {
            val lo = micPcm[n * 2].toInt() and 0xFF
            val hi = micPcm[n * 2 + 1].toInt()
            val mic = ((hi shl 8) or lo).toShort().toFloat()

            // بازسازی تخمین پژواک برای همین نمونه (بدون به‌روزرسانی وزن‌ها)
            val base = refTotal - delaySamples - 1L - n
            var y = 0f
            var j = 0
            while (j < taps) {
                val p = base - j
                val v = if (p < 0L || (refTotal - p) > capacity) 0f else refRing[(p and mask.toLong()).toInt()]
                y += weights[j] * v
                j++
            }

            var s = (mic - y) * gain
            if (s in -26f..26f) s = 0f
            var out = s.toInt().coerceIn(-32767, 32767)
            if (out > 30000) out = 30000
            if (out < -30000) out = -30000
            micPcm[n * 2] = (out and 0xFF).toByte()
            micPcm[n * 2 + 1] = ((out shr 8) and 0xFF).toByte()
            n++
        }
    }

    /** پس از یک فریم پردازش، همبستگی انرژی فریم‌ها را برای تخمین تأخیر به‌روز می‌کند. */
    fun updateDelayEstimate(micPcm: ByteArray, len: Int) {
        val count = min(len / 2, frameSamples)
        var sum = 0.0
        var i = 0
        while (i < count) {
            val lo = micPcm[i * 2].toInt() and 0xFF
            val hi = micPcm[i * 2 + 1].toInt()
            val s = ((hi shl 8) or lo).toShort().toFloat()
            sum += (s * s).toDouble()
            i++
        }
        micEnergyHist[histPos] = sqrt(sum / max(1, count)).toFloat()
        histPos = (histPos + 1) % histLen
        framesSeen++

        if (framesSeen % 25 != 0) return

        var bestLag = delaySamples / frameSamples
        var bestScore = -1.0
        var totalMic = 0.0
        var t = 0
        while (t < histLen) {
            totalMic += micEnergyHist[t].toDouble()
            t++
        }
        if (totalMic < 800.0) return

        var lag = 0
        val maxLagFrames = min(histLen / 2, maxDelaySamples / frameSamples)
        while (lag <= maxLagFrames) {
            var score = 0.0
            t = 0
            while (t < histLen) {
                val m = micEnergyHist[t]
                val r = refEnergyHist[(t - lag + histLen * 2) % histLen]
                score += (m * r).toDouble()
                t++
            }
            if (score > bestScore) {
                bestScore = score
                bestLag = lag
            }
            lag++
        }
        if (bestScore > 0) {
            delaySamples = (bestLag * frameSamples).coerceIn(0, maxDelaySamples)
            lastDelayMs = (delaySamples * 1000) / sampleRate
        }
    }

    fun reset() {
        java.util.Arrays.fill(weights, 0f)
        java.util.Arrays.fill(refRing, 0f)
        java.util.Arrays.fill(micEnergyHist, 0f)
        java.util.Arrays.fill(refEnergyHist, 0f)
        refTotal = 0
        refAccum = 0.0
        refAccumCount = 0
        histPos = 0
        framesSeen = 0
        delaySamples = 0
        lastErleDb = 0f
        lastDoubleTalk = false
        lastDelayMs = 0
        lastEchoRms = 0
    }
}

/**
 * دروازهٔ نویز ساده و پایدار: کف نویز محیط را با حداقل‌های متحرک یاد می‌گیرد و
 * فریم‌هایی که فقط نویز هستند را نرم کم می‌کند (بدون خش‌دار کردن صدا).
 */
class VoiceNoiseGate(private val frameSamples: Int = 320) {
    private var noiseFloor = 60f
    private var gateGain = 1f
    private var primed = 0

    @Volatile var lastGain: Float = 1f
        private set

    fun process(pcm: ByteArray, len: Int) {
        val count = len / 2
        if (count <= 0) return
        var sum = 0.0
        var i = 0
        while (i < count) {
            val lo = pcm[i * 2].toInt() and 0xFF
            val hi = pcm[i * 2 + 1].toInt()
            val s = ((hi shl 8) or lo).toShort().toFloat()
            sum += (s * s).toDouble()
            i++
        }
        val rms = sqrt(sum / count).toFloat()

        if (primed < 12) {
            primed++
            noiseFloor = if (primed == 1) rms else noiseFloor * 0.8f + rms * 0.2f
            return
        }
        if (rms < noiseFloor) noiseFloor = noiseFloor * 0.94f + rms * 0.06f
        val floor = max(noiseFloor, 25f)
        val target = when {
            rms > floor * 3.2f -> 1.0f      // صحبت واضح
            rms > floor * 1.9f -> 0.85f     // صحبت ضعیف
            rms > floor * 1.15f -> 0.5f     // مرز
            else -> 0.12f                    // فقط نویز
        }
        val coeff = if (target < gateGain) 0.35f else 0.12f
        gateGain += (target - gateGain) * coeff
        lastGain = gateGain
        if (gateGain >= 0.995f) return

        i = 0
        while (i < count) {
            var s = (((pcm[i * 2 + 1].toInt() shl 8) or (pcm[i * 2].toInt() and 0xFF)).toShort().toInt() * gateGain).toInt()
            s = s.coerceIn(-32767, 32767)
            pcm[i * 2] = (s and 0xFF).toByte()
            pcm[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
            i++
        }
    }

    fun reset() {
        noiseFloor = 60f
        gateGain = 1f
        primed = 0
        lastGain = 1f
    }
}

/**
 * پروفایل‌های کیفیت صدا (بخش ۱.۲ درخواست).
 * همهٔ حالت‌ها روی همان موتور موجود سوار می‌شوند و چیزی را حذف نمی‌کنند.
 */
object VoiceAudioProfile {
    const val MODE_NORMAL = 0
    const val MODE_ECHO_STRONG = 1
    const val MODE_NOISE_REDUCE = 2
    const val MODE_HIGH_QUALITY = 3

    class Config(
        val useAec: Boolean,
        val aecStrength: Int,
        val usePlatformNs: Boolean,
        val useNoiseGate: Boolean,
        val pureEchoFloor: Float,
        val doubleTalkGain: Float,
        val holdMs: Int,
        val txGain: Float,
        val jitterFrames: Int
    )

    fun label(mode: Int): String = when (mode) {
        MODE_ECHO_STRONG -> "حذف اکو قوی"
        MODE_NOISE_REDUCE -> "کاهش نویز محیط"
        MODE_HIGH_QUALITY -> "کیفیت صدای بالا"
        else -> "مکالمه عادی"
    }

    fun describe(mode: Int): String = when (mode) {
        MODE_ECHO_STRONG -> "AEC تهاجمی + سرکوب پژواک باقی‌مانده؛ مناسب بلندگو و محیط پژواکی"
        MODE_NOISE_REDUCE -> "دروازهٔ نویز و فیلتر نویز؛ مناسب محیط شلوغ و ماشین"
        MODE_HIGH_QUALITY -> "بدون کاهش مصنوعی؛ تمام‌دوطرفه کامل برای صدای طبیعی"
        else -> "تعادل تأخیر، حذف اکو و طبیعی‌بودن صدا"
    }

    fun config(mode: Int): Config = when (mode) {
        MODE_ECHO_STRONG -> Config(
            useAec = true,
            aecStrength = EchoCanceller.STRENGTH_STRONG,
            usePlatformNs = true,
            useNoiseGate = false,
            pureEchoFloor = 0.03f,
            doubleTalkGain = 0.5f,
            holdMs = 240,
            txGain = 1.0f,
            jitterFrames = 3
        )
        MODE_NOISE_REDUCE -> Config(
            useAec = true,
            aecStrength = EchoCanceller.STRENGTH_AUTO,
            usePlatformNs = true,
            useNoiseGate = true,
            pureEchoFloor = 0.10f,
            doubleTalkGain = 0.7f,
            holdMs = 170,
            txGain = 1.05f,
            jitterFrames = 3
        )
        MODE_HIGH_QUALITY -> Config(
            useAec = true,
            aecStrength = EchoCanceller.STRENGTH_AUTO,
            usePlatformNs = false,
            useNoiseGate = false,
            pureEchoFloor = 1.0f,
            doubleTalkGain = 1.0f,
            holdMs = 0,
            txGain = 1.0f,
            jitterFrames = 2
        )
        else -> Config(
            useAec = true,
            aecStrength = EchoCanceller.STRENGTH_AUTO,
            usePlatformNs = true,
            useNoiseGate = false,
            pureEchoFloor = 0.14f,
            doubleTalkGain = 0.72f,
            holdMs = 140,
            txGain = 1.0f,
            jitterFrames = 2
        )
    }
}
