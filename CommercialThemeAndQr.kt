package com.bridge.itell

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.*
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Base64
import android.view.*
import android.view.animation.LinearInterpolator
import android.widget.*
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.EncodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Samen Pro v12.0 Commercial Edition
 * 1. Global Persian Typography Engine (Vazirmatn auto-loader with offline cache)
 * 2. ISO/IEC 18004 QR Code Generator (Version 4-L + Reed-Solomon ECC) & Real-Time Camera QR Scanner
 */
object CommercialThemeEngine {

    private var cachedTypeface: Typeface? = null
    private var downloadStarted = false

    private val VAZIR_URLS = listOf(
        "https://cdn.jsdelivr.net/gh/rastikerdar/vazirmatn@v33.003/fonts/ttf/Vazirmatn-Regular.ttf",
        "https://raw.githubusercontent.com/rastikerdar/vazirmatn/master/fonts/ttf/Vazirmatn-Regular.ttf"
    )

    fun getPersianTypeface(context: Context): Typeface {
        cachedTypeface?.let { return it }
        try {
            val assetTf = Typeface.createFromAsset(context.assets, "fonts/Vazirmatn.ttf")
            cachedTypeface = assetTf
            return assetTf
        } catch (_: Exception) {}

        val fontFile = File(context.filesDir, "vazirmatn_pro_v8.ttf")
        if (fontFile.exists() && fontFile.length() > 20_000L) {
            try {
                val tf = Typeface.createFromFile(fontFile)
                cachedTypeface = tf
                return tf
            } catch (_: Exception) {
                try { fontFile.delete() } catch (_: Exception) {}
            }
        }

        if (!downloadStarted) {
            downloadStarted = true
            thread {
                for (urlStr in VAZIR_URLS) {
                    try {
                        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 6000
                            readTimeout = 8000
                        }
                        if (conn.responseCode == 200) {
                            val bytes = conn.inputStream.use { it.readBytes() }
                            if (bytes.size > 20_000) {
                                FileOutputStream(fontFile).use { it.write(bytes) }
                                cachedTypeface = Typeface.createFromFile(fontFile)
                                break
                            }
                        }
                        conn.disconnect()
                    } catch (_: Exception) {}
                }
            }
        }
        return Typeface.create("sans-serif", Typeface.NORMAL)
    }

    fun applyFontRecursively(context: Context, root: View?) {
        if (root == null) return
        val tf = getPersianTypeface(context)
        fun walk(v: View) {
            if (v is TextView) {
                val style = v.typeface?.style ?: Typeface.NORMAL
                v.setTypeface(tf, style)
            } else if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i))
                }
            }
        }
        walk(root)
    }
}

internal object SamenQrCodec {
    private const val SIZE = 33
    private const val DATA_CW = 80
    private const val EC_CW = 20

    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if ((x and 0x100) != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) {
            GF_EXP[i] = GF_EXP[i - 255]
        }
    }

    private fun gfMul(a: Int, b: Int): Int = if (a == 0 || b == 0) 0 else GF_EXP[GF_LOG[a] + GF_LOG[b]]
    private fun gfDiv(a: Int, b: Int): Int = if (a == 0) 0 else GF_EXP[(GF_LOG[a] - GF_LOG[b] + 255) % 255]

    private fun gfPolyMulLow(p: IntArray, q: IntArray): IntArray {
        val r = IntArray(p.size + q.size - 1)
        for (i in p.indices) {
            for (j in q.indices) {
                r[i + j] = r[i + j] xor gfMul(p[i], q[j])
            }
        }
        return r
    }

    private fun gfPolyEvalLow(p: IntArray, x: Int): Int {
        var y = 0
        for (i in p.size - 1 downTo 0) {
            y = gfMul(y, x) xor p[i]
        }
        return y
    }

    private fun rsGen(nsym: Int): IntArray {
        var g = intArrayOf(1)
        for (i in 0 until nsym) {
            val ng = IntArray(g.size + 1)
            for (j in g.indices) {
                ng[j] = ng[j] xor g[j]
                ng[j + 1] = ng[j + 1] xor gfMul(g[j], GF_EXP[i])
            }
            g = ng
        }
        return g
    }

    private fun rsEncode(data: IntArray, nsym: Int): IntArray {
        val gen = rsGen(nsym)
        val res = IntArray(data.size + nsym)
        System.arraycopy(data, 0, res, 0, data.size)
        for (i in data.indices) {
            val c = res[i]
            if (c != 0) {
                for (j in 1 until gen.size) {
                    res[i + j] = res[i + j] xor gfMul(gen[j], c)
                }
            }
        }
        return res.copyOfRange(data.size, res.size)
    }

    private fun rsDecode(msgIn: IntArray, nsym: Int): IntArray? {
        val n = msgIn.size
        fun evalHigh(poly: IntArray, x: Int): Int {
            var y = poly[0]
            for (i in 1 until poly.size) y = gfMul(y, x) xor poly[i]
            return y
        }

        val synd = IntArray(nsym) { i -> evalHigh(msgIn, GF_EXP[i]) }
        if (synd.all { it == 0 }) return msgIn.copyOfRange(0, n - nsym)

        var cPoly = intArrayOf(1)
        var bPoly = intArrayOf(1)
        var lVal = 0
        var mVal = 1
        var bVal = 1

        for (nStep in 0 until nsym) {
            var d = synd[nStep]
            for (i in 1..lVal) {
                d = d xor gfMul(cPoly[i], synd[nStep - i])
            }
            if (d == 0) {
                mVal++
            } else if (2 * lVal <= nStep) {
                val tPoly = cPoly.copyOf()
                val coef = gfDiv(d, bVal)
                if (cPoly.size < bPoly.size + mVal) cPoly = cPoly.copyOf(bPoly.size + mVal)
                for (i in bPoly.indices) cPoly[i + mVal] = cPoly[i + mVal] xor gfMul(coef, bPoly[i])
                lVal = nStep + 1 - lVal
                bPoly = tPoly
                bVal = d
                mVal = 1
            } else {
                val coef = gfDiv(d, bVal)
                if (cPoly.size < bPoly.size + mVal) cPoly = cPoly.copyOf(bPoly.size + mVal)
                for (i in bPoly.indices) cPoly[i + mVal] = cPoly[i + mVal] xor gfMul(coef, bPoly[i])
                mVal++
            }
        }
        if (lVal * 2 > nsym) return null

        val errPos = mutableListOf<Int>()
        for (idx in 0 until n) {
            val power = n - 1 - idx
            val xInv = GF_EXP[(255 - (power % 255)) % 255]
            if (gfPolyEvalLow(cPoly, xInv) == 0) errPos.add(idx)
        }
        if (errPos.size != lVal) return null

        val omega = gfPolyMulLow(synd, cPoly).copyOf(nsym)
        val cPrime = IntArray((cPoly.size - 1).coerceAtLeast(1)) { idx ->
            val deg = idx + 1
            if (deg % 2 == 1) cPoly[deg] else 0
        }

        val msg = msgIn.copyOf()
        for (idx in errPos) {
            val power = n - 1 - idx
            val xPow = GF_EXP[power % 255]
            val xInv = GF_EXP[(255 - (power % 255)) % 255]
            val num = gfPolyEvalLow(omega, xInv)
            val den = gfPolyEvalLow(cPrime, xInv)
            if (den == 0) return null
            msg[idx] = msg[idx] xor gfMul(xPow, gfDiv(num, den))
        }
        if (synd.indices.any { i -> evalHigh(msg, GF_EXP[i]) != 0 }) return null
        return msg.copyOfRange(0, n - nsym)
    }

    private fun buildFunctionMask(): Array<BooleanArray> {
        val isFunc = Array(SIZE) { BooleanArray(SIZE) }
        fun mark(x: Int, y: Int) {
            if (x in 0 until SIZE && y in 0 until SIZE) isFunc[y][x] = true
        }
        fun markFinder(cx: Int, cy: Int) {
            for (dy in -4..4) for (dx in -4..4) mark(cx + dx, cy + dy)
        }
        markFinder(3, 3)
        markFinder(SIZE - 4, 3)
        markFinder(3, SIZE - 4)
        for (dy in -2..2) for (dx in -2..2) mark(26 + dx, 26 + dy)
        for (i in 8 until SIZE - 8) {
            mark(i, 6)
            mark(6, i)
        }
        mark(8, SIZE - 8)
        for (i in 0..8) {
            mark(8, i)
            mark(i, 8)
        }
        for (i in 0 until 8) mark(SIZE - 1 - i, 8)
        for (i in 8 until 15) mark(8, SIZE - 15 + i)
        return isFunc
    }

    /**
     * تولید کد QR استاندارد با کتابخانهٔ ZXing. هر طول داده‌ای پشتیبانی می‌شود،
     * برخلاف نسخهٔ قبلی که داده را در ۷۸ بایت می‌برید.
     */
    fun encodeQrMatrix(text: String): Array<IntArray> {
        return try {
            val hints = mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 1
            )
            val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
            Array(m.height) { y -> IntArray(m.width) { x -> if (m.get(x, y)) 1 else 0 } }
        } catch (_: Exception) {
            legacyEncodeQrMatrix(text)
        }
    }

    /** پیاده‌سازی قدیمی؛ فقط به‌عنوان پشتیبان نگه داشته شده است. */
    private fun legacyEncodeQrMatrix(text: String): Array<IntArray> {
        val raw = text.toByteArray(Charsets.UTF_8).let { if (it.size > 78) it.copyOf(78) else it }
        val bits = ArrayList<Int>(DATA_CW * 8)
        fun pushBits(value: Int, count: Int) {
            for (b in count - 1 downTo 0) bits.add((value shr b) and 1)
        }
        pushBits(0b0100, 4) // Byte mode
        pushBits(raw.size, 8)
        for (b in raw) pushBits(b.toInt() and 0xFF, 8)
        pushBits(0, min(4, DATA_CW * 8 - bits.size))
        while (bits.size % 8 != 0) bits.add(0)

        val dataCw = IntArray(DATA_CW)
        var cwIdx = 0
        var i = 0
        while (i < bits.size && cwIdx < DATA_CW) {
            var v = 0
            for (b in 0 until 8) v = (v shl 1) or bits[i + b]
            dataCw[cwIdx++] = v
            i += 8
        }
        val padBytes = intArrayOf(0xEC, 0x11)
        var padI = 0
        while (cwIdx < DATA_CW) {
            dataCw[cwIdx++] = padBytes[padI % 2]
            padI++
        }
        val ecCw = rsEncode(dataCw, EC_CW)
        val allCw = IntArray(DATA_CW + EC_CW)
        System.arraycopy(dataCw, 0, allCw, 0, DATA_CW)
        System.arraycopy(ecCw, 0, allCw, DATA_CW, EC_CW)

        val modules = Array(SIZE) { IntArray(SIZE) }
        val isFunc = buildFunctionMask()

        fun setFunc(x: Int, y: Int, v: Boolean) {
            if (x in 0 until SIZE && y in 0 until SIZE) modules[y][x] = if (v) 1 else 0
        }
        fun drawFinder(cx: Int, cy: Int) {
            for (dy in -4..4) {
                for (dx in -4..4) {
                    val dist = max(abs(dx), abs(dy))
                    setFunc(cx + dx, cy + dy, dist != 2 && dist != 4)
                }
            }
        }
        drawFinder(3, 3)
        drawFinder(SIZE - 4, 3)
        drawFinder(3, SIZE - 4)

        for (dy in -2..2) {
            for (dx in -2..2) {
                setFunc(26 + dx, 26 + dy, max(abs(dx), abs(dy)) != 1)
            }
        }
        for (k in 8 until SIZE - 8) {
            setFunc(k, 6, k % 2 == 0)
            setFunc(6, k, k % 2 == 0)
        }
        setFunc(8, SIZE - 8, true)
        val fmt = 0x77C4 // Level L + Mask 0
        for (k in 0..5) setFunc(8, k, ((fmt shr k) and 1) == 1)
        setFunc(8, 7, ((fmt shr 6) and 1) == 1)
        setFunc(8, 8, ((fmt shr 7) and 1) == 1)
        setFunc(7, 8, ((fmt shr 8) and 1) == 1)
        for (k in 9..14) setFunc(14 - k, 8, ((fmt shr k) and 1) == 1)
        for (k in 0..7) setFunc(SIZE - 1 - k, 8, ((fmt shr k) and 1) == 1)
        for (k in 8..14) setFunc(8, SIZE - 15 + k, ((fmt shr k) and 1) == 1)

        val stream = IntArray(allCw.size * 8)
        var sIdx = 0
        for (cw in allCw) {
            for (b in 7 downTo 0) stream[sIdx++] = (cw shr b) and 1
        }
        var bitPtr = 0
        var up = true
        var col = SIZE - 1
        while (col >= 1) {
            if (col == 6) col--
            for (step in 0 until SIZE) {
                val y = if (up) (SIZE - 1 - step) else step
                for (dx in 0 downTo -1) {
                    val xx = col + dx
                    if (!isFunc[y][xx]) {
                        var bit = if (bitPtr < stream.size) stream[bitPtr++] else 0
                        if ((xx + y) % 2 == 0) bit = bit xor 1
                        modules[y][xx] = bit
                    }
                }
            }
            up = !up
            col -= 2
        }
        return modules
    }

    fun decodeMatrix(modules: Array<IntArray>): String? {
        return try {
            val isFunc = buildFunctionMask()
            val bits = IntArray((DATA_CW + EC_CW) * 8)
            var bitPtr = 0
            var up = true
            var col = SIZE - 1
            while (col >= 1 && bitPtr < bits.size) {
                if (col == 6) col--
                for (step in 0 until SIZE) {
                    val y = if (up) (SIZE - 1 - step) else step
                    for (dx in 0 downTo -1) {
                        val xx = col + dx
                        if (!isFunc[y][xx] && bitPtr < bits.size) {
                            var bit = modules[y][xx] and 1
                            if ((xx + y) % 2 == 0) bit = bit xor 1
                            bits[bitPtr++] = bit
                        }
                    }
                }
                up = !up
                col -= 2
            }
            val cws = IntArray(DATA_CW + EC_CW)
            for (c in cws.indices) {
                var v = 0
                for (b in 0 until 8) v = (v shl 1) or bits[c * 8 + b]
                cws[c] = v
            }
            val corrected = rsDecode(cws, EC_CW) ?: return null
            val mode = (corrected[0] shr 4) and 0xF
            if (mode != 4) return null
            val len = ((corrected[0] and 0xF) shl 4) or ((corrected[1] shr 4) and 0xF)
            if (len <= 0 || len > 78) return null
            val out = ByteArray(len)
            for (i in 0 until len) {
                out[i] = (((corrected[i + 1] and 0xF) shl 4) or ((corrected[i + 2] shr 4) and 0xF)).toByte()
            }
            String(out, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    /** خواندن کد QR استاندارد از تصویر دوربین با ZXing. */
    fun decodeFromLumaPlane(yBytes: ByteArray, width: Int, height: Int, rowStride: Int): String? {
        return try {
            if (width <= 0 || height <= 0) return null
            val packed = ByteArray(width * height)
            for (y in 0 until height) {
                System.arraycopy(yBytes, y * rowStride, packed, y * width, width)
            }
            val source = PlanarYUVLuminanceSource(packed, width, height, 0, 0, width, height, false)
            QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text
        } catch (_: Exception) {
            legacyDecodeFromLumaPlane(yBytes, width, height, rowStride)
        }
    }

    private fun legacyDecodeFromLumaPlane(yBytes: ByteArray, width: Int, height: Int, rowStride: Int): String? {
        return try {
            val x0 = width / 8
            val x1 = width - x0
            val y0 = height / 8
            val y1 = height - y0
            var sum = 0L
            var cnt = 0
            var sy = y0
            while (sy < y1) {
                val rowOff = sy * rowStride
                var sx = x0
                while (sx < x1) {
                    sum += (yBytes[rowOff + sx].toInt() and 0xFF)
                    cnt++
                    sx += 4
                }
                sy += 4
            }
            if (cnt == 0) return null
            val thresh = (sum / cnt).toInt().coerceIn(45, 210)

            data class FinderCandidate(val cx: Float, val cy: Float, val modSize: Float)
            val candidates = ArrayList<FinderCandidate>()

            fun matchesRatio(c0: Int, c1: Int, c2: Int, c3: Int, c4: Int): Boolean {
                val total = c0 + c1 + c2 + c3 + c4
                if (total < 7) return false
                val unit = total / 7.0f
                val maxVar = unit * 0.55f
                return abs(c0 - unit) < maxVar &&
                    abs(c1 - unit) < maxVar &&
                    abs(c2 - 3f * unit) < maxVar * 1.5f &&
                    abs(c3 - unit) < maxVar &&
                    abs(c4 - unit) < maxVar
            }

            fun verifyVertical(cx: Int, cy: Int, estUnit: Float): Float? {
                val maxSpan = (estUnit * 5.5f).toInt().coerceAtLeast(10)
                var y = cy
                var c2 = 0
                while (y >= 0 && (yBytes[y * rowStride + cx].toInt() and 0xFF) < thresh && c2 < maxSpan) { c2++; y-- }
                var c1 = 0
                while (y >= 0 && (yBytes[y * rowStride + cx].toInt() and 0xFF) >= thresh && c1 < maxSpan) { c1++; y-- }
                var c0 = 0
                while (y >= 0 && (yBytes[y * rowStride + cx].toInt() and 0xFF) < thresh && c0 < maxSpan) { c0++; y-- }

                y = cy + 1
                var c2b = 0
                while (y < height && (yBytes[y * rowStride + cx].toInt() and 0xFF) < thresh && c2b < maxSpan) { c2b++; y++ }
                var c3 = 0
                while (y < height && (yBytes[y * rowStride + cx].toInt() and 0xFF) >= thresh && c3 < maxSpan) { c3++; y++ }
                var c4 = 0
                while (y < height && (yBytes[y * rowStride + cx].toInt() and 0xFF) < thresh && c4 < maxSpan) { c4++; y++ }

                val fullC2 = c2 + c2b
                if (!matchesRatio(c0, c1, fullC2, c3, c4)) return null
                return (y - c4 - c3 - fullC2 / 2.0f)
            }

            var scanY = y0
            while (scanY < y1) {
                val rowOff = scanY * rowStride
                val runs = IntArray(5)
                var state = 0
                for (x in x0 until x1) {
                    val isDark = (yBytes[rowOff + x].toInt() and 0xFF) < thresh
                    if (isDark) {
                        if (state == 1 || state == 3) state++
                        runs[state]++
                    } else {
                        if (state == 0 || state == 2) {
                            state++
                            runs[state] = 1
                        } else if (state == 4) {
                            if (matchesRatio(runs[0], runs[1], runs[2], runs[3], runs[4])) {
                                val totalW = runs[0] + runs[1] + runs[2] + runs[3] + runs[4]
                                val cx = x - runs[4] - runs[3] - runs[2] / 2.0f
                                val estUnit = totalW / 7.0f
                                val exactCy = verifyVertical(cx.roundToInt().coerceIn(0, width - 1), scanY, estUnit)
                                if (exactCy != null) {
                                    val merged = candidates.indexOfFirst {
                                        hypot((it.cx - cx).toDouble(), (it.cy - exactCy).toDouble()) < estUnit * 2.5
                                    }
                                    if (merged >= 0) {
                                        val old = candidates[merged]
                                        candidates[merged] = FinderCandidate(
                                            (old.cx + cx) * 0.5f,
                                            (old.cy + exactCy) * 0.5f,
                                            (old.modSize + estUnit) * 0.5f
                                        )
                                    } else {
                                        candidates.add(FinderCandidate(cx, exactCy, estUnit))
                                    }
                                }
                            }
                            runs[0] = runs[2]
                            runs[1] = runs[3]
                            runs[2] = runs[4]
                            runs[3] = 1
                            runs[4] = 0
                            state = 3
                        } else {
                            runs[state]++
                        }
                    }
                }
                scanY += 3
            }

            if (candidates.size < 3) return null

            val top = candidates.take(6)
            for (i in top.indices) {
                for (j in top.indices) {
                    if (j == i) continue
                    for (k in top.indices) {
                        if (k == i || k == j) continue
                        val tl = top[i]
                        val tr = top[j]
                        val bl = top[k]
                        val vxX = (tr.cx - tl.cx) / 26.0f
                        val vxY = (tr.cy - tl.cy) / 26.0f
                        val vyX = (bl.cx - tl.cx) / 26.0f
                        val vyY = (bl.cy - tl.cy) / 26.0f

                        val lenX = hypot(vxX.toDouble(), vxY.toDouble()).toFloat()
                        val lenY = hypot(vyX.toDouble(), vyY.toDouble()).toFloat()
                        if (lenX < 2.0f || lenY < 2.0f) continue
                        val ratio = lenX / lenY
                        if (ratio !in 0.78f..1.28f) continue

                        val cross = vxX * vyY - vxY * vyX
                        if (cross <= 0f) continue

                        val sampled = Array(SIZE) { IntArray(SIZE) }
                        var outOfBounds = false
                        for (my in 0 until SIZE) {
                            val dy = my - 3.0f
                            for (mx in 0 until SIZE) {
                                val dx = mx - 3.0f
                                val px = (tl.cx + dx * vxX + dy * vyX).roundToInt()
                                val py = (tl.cy + dx * vxY + dy * vyY).roundToInt()
                                if (px !in 0 until width || py !in 0 until height) {
                                    outOfBounds = true
                                    break
                                }
                                sampled[my][mx] = if ((yBytes[py * rowStride + px].toInt() and 0xFF) < thresh) 1 else 0
                            }
                            if (outOfBounds) break
                        }
                        if (!outOfBounds) {
                            val decoded = decodeMatrix(sampled)
                            if (!decoded.isNullOrBlank()) return decoded
                        }
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }
}

internal class QrScanOverlayView(context: Context) : View(context) {
    private val maskPaint = Paint().apply { color = Color.parseColor("#88060B16") }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 9f
        strokeCap = Paint.Cap.ROUND
    }
    private val laserPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#10B981")
        strokeWidth = 5f
    }
    private var scanFraction = 0.1f
    private val animator = ValueAnimator.ofFloat(0.08f, 0.92f).apply {
        duration = 1700L
        repeatMode = ValueAnimator.REVERSE
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            scanFraction = it.animatedValue as Float
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val boxSize = min(w, h) * 0.68f
        val left = (w - boxSize) / 2f
        val top = (h - boxSize) / 2f
        val right = left + boxSize
        val bottom = top + boxSize

        canvas.drawRect(0f, 0f, w, top, maskPaint)
        canvas.drawRect(0f, bottom, w, h, maskPaint)
        canvas.drawRect(0f, top, left, bottom, maskPaint)
        canvas.drawRect(right, top, w, bottom, maskPaint)

        val cLen = boxSize * 0.16f
        canvas.drawLine(left, top, left + cLen, top, cornerPaint)
        canvas.drawLine(left, top, left, top + cLen, cornerPaint)

        canvas.drawLine(right, top, right - cLen, top, cornerPaint)
        canvas.drawLine(right, top, right, top + cLen, cornerPaint)

        canvas.drawLine(left, bottom, left + cLen, bottom, cornerPaint)
        canvas.drawLine(left, bottom, left, bottom - cLen, cornerPaint)

        canvas.drawLine(right, bottom, right - cLen, bottom, cornerPaint)
        canvas.drawLine(right, bottom, right, bottom - cLen, cornerPaint)

        val ly = top + boxSize * scanFraction
        canvas.drawLine(left + 12f, ly, right - 12f, ly, laserPaint)
    }
}

object QuickPairQrManager {

    fun buildHostPairingCode(context: Context): String {
        val ip = HostBridgeService.getLocalIpAddress()
        val btMac = try {
            @Suppress("DEPRECATION")
            android.bluetooth.BluetoothAdapter.getDefaultAdapter()?.address ?: ""
        } catch (_: Exception) { "" }
        val cleanBt = if (btMac == "02:00:00:00:00:00") "" else btMac
        val json = JSONObject().apply {
            put("ip", ip)
            if (cleanBt.isNotBlank()) put("bt", cleanBt)
        }
        return "SP8-" + Base64.encodeToString(json.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    }

    fun parsePairingCode(raw: String): Pair<String, String>? {
        return try {
            val clean = raw.trim()
            if (clean.startsWith("SP8-")) {
                val decoded = String(Base64.decode(clean.removePrefix("SP8-"), Base64.DEFAULT), Charsets.UTF_8)
                val obj = JSONObject(decoded)
                Pair(obj.optString("ip", ""), obj.optString("bt", ""))
            } else if (clean.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$"))) {
                Pair(clean, "")
            } else if (clean.matches(Regex("^\\d{1,3}\\.\\d{1,3}$"))) {
                Pair("192.168.$clean", "")
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun generatePairingMatrixBitmap(payload: String, sizePx: Int = 540): Bitmap {
        val modules = SamenQrCodec.encodeQrMatrix(payload)
        val grid = modules.size
        val quiet = 3
        val totalModules = grid + quiet * 2
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        val darkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0B1120")
            style = Paint.Style.FILL
        }

        val cell = sizePx.toFloat() / totalModules
        for (y in 0 until grid) {
            for (x in 0 until grid) {
                if (modules[y][x] == 1) {
                    val l = (x + quiet) * cell
                    val t = (y + quiet) * cell
                    canvas.drawRect(l, t, l + cell + 0.4f, t + cell + 0.4f, darkPaint)
                }
            }
        }
        return bmp
    }

    fun showHostQrDialog(context: Context) {
        val code = buildHostPairingCode(context)
        val ip = HostBridgeService.getLocalIpAddress()
        val bmp = generatePairingMatrixBitmap(code, 540)

        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(Color.parseColor("#0B1120"))
            setPadding(40, 32, 40, 20)
        }

        val qrCard = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = 28f
            }
            setPadding(24, 24, 24, 24)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 20 }
        }
        val img = ImageView(context).apply {
            setImageBitmap(bmp)
            layoutParams = FrameLayout.LayoutParams(450, 450)
        }
        qrCard.addView(img)

        val info = TextView(context).apply {
            text = "آدرس شبکه گوشی اول: $ip\nدوربین گوشی دوم را مقابل کد QR بگیرید:"
            textSize = 13.5f
            setTextColor(Color.parseColor("#E2E8F0"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 14)
        }

        val codeBox = TextView(context).apply {
            text = code
            textSize = 11f
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
            setPadding(16, 12, 16, 12)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#162036"))
                cornerRadius = 14f
            }
        }

        box.addView(qrCard)
        box.addView(info)
        box.addView(codeBox)

        val dlg = AlertDialog.Builder(context)
            .setTitle("📷 کد QR اتصال سریع گوشی اول")
            .setView(box)
            .setPositiveButton("📋 کپی کد اتصال") { _, _ ->
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("SamenPairCode", code))
                Toast.makeText(context, "کد اتصال کپی شد", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("بستن", null)
            .show()
        CommercialThemeEngine.applyFontRecursively(context, dlg.window?.decorView)
    }

    fun showClientScannerDialog(activity: Activity, onPaired: (ip: String, btMac: String) -> Unit) {
        val mainHandler = Handler(Looper.getMainLooper())
        val alreadyPaired = AtomicBoolean(false)
        var torchOn = false
        var cameraDevice: CameraDevice? = null
        var captureSession: CameraCaptureSession? = null
        var previewRequestBuilder: CaptureRequest.Builder? = null
        var imageReader: ImageReader? = null
        var scanThread: HandlerThread? = null
        var dialogRef: AlertDialog? = null

        fun cleanupCamera() {
            try { captureSession?.close() } catch (_: Exception) {}
            captureSession = null
            try { cameraDevice?.close() } catch (_: Exception) {}
            cameraDevice = null
            try { imageReader?.close() } catch (_: Exception) {}
            imageReader = null
            try { scanThread?.quitSafely() } catch (_: Exception) {}
            scanThread = null
        }

        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(Color.parseColor("#0B1120"))
            setPadding(32, 24, 32, 16)
        }

        val previewFrame = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                520
            ).apply { bottomMargin = 16 }
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#060B16"))
                cornerRadius = 28f
                setStroke(3, Color.parseColor("#263554"))
            }
            clipToOutline = true
        }

        val textureView = TextureView(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val reticleOverlay = QrScanOverlayView(activity).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val torchBtn = TextView(activity).apply {
            text = "🔦 چراغ قوه"
            textSize = 11.5f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#99162036"))
                cornerRadius = 18f
            }
            setPadding(22, 12, 22, 12)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply { setMargins(20, 20, 20, 20) }
            setOnClickListener {
                val sess = captureSession ?: return@setOnClickListener
                val reqB = previewRequestBuilder ?: return@setOnClickListener
                torchOn = !torchOn
                try {
                    reqB.set(
                        CaptureRequest.FLASH_MODE,
                        if (torchOn) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF
                    )
                    sess.setRepeatingRequest(reqB.build(), null, null)
                    text = if (torchOn) "💡 چراغ روشن" else "🔦 چراغ قوه"
                    setTextColor(if (torchOn) Color.parseColor("#F59E0B") else Color.WHITE)
                } catch (_: Exception) {}
            }
        }
        val scanStatusPill = TextView(activity).apply {
            text = "📷 کد QR گوشی اول را داخل کادر قرار دهید (تشخیص خودکار)"
            textSize = 11.5f
            setTextColor(Color.parseColor("#38BDF8"))
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#B30B1120"))
            setPadding(16, 12, 16, 12)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }

        previewFrame.addView(textureView)
        previewFrame.addView(reticleOverlay)
        previewFrame.addView(torchBtn)
        previewFrame.addView(scanStatusPill)
        box.addView(previewFrame)

        val quickRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 14 }
        }
        val codeInput = EditText(activity).apply {
            hint = "کد اتصال (SP8-...) یا IP دستی"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            textSize = 13f
            textDirection = View.TEXT_DIRECTION_LTR
            gravity = Gravity.LEFT
            setSingleLine(true)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#162036"))
                cornerRadius = 16f
                setStroke(2, Color.parseColor("#263554"))
            }
            setPadding(24, 18, 24, 18)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val pasteChip = TextView(activity).apply {
            text = "📋 جای‌گذاری کد"
            textSize = 12f
            setTextColor(Color.parseColor("#38BDF8"))
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#162036"))
                cornerRadius = 14f
            }
            setPadding(16, 14, 16, 14)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = 8
            }
            setOnClickListener {
                try {
                    val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    val clip = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim() ?: ""
                    if (clip.isNotBlank()) {
                        codeInput.setText(clip)
                        val parsed = parsePairingCode(clip)
                        if (parsed != null && (parsed.first.isNotBlank() || parsed.second.isNotBlank()) && alreadyPaired.compareAndSet(false, true)) {
                            cleanupCamera()
                            dialogRef?.dismiss()
                            onPaired(parsed.first, parsed.second)
                        }
                    } else {
                        Toast.makeText(activity, "کدی در حافظه کپی نشده است", Toast.LENGTH_SHORT).show()
                    }
                } catch (_: Exception) {}
            }
        }
        val hotspotChip = TextView(activity).apply {
            text = "📶 اتصال سریع هات‌اسپات"
            textSize = 12f
            setTextColor(Color.parseColor("#10B981"))
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#162036"))
                cornerRadius = 14f
            }
            setPadding(16, 14, 16, 14)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = 8
            }
            setOnClickListener {
                if (alreadyPaired.compareAndSet(false, true)) {
                    cleanupCamera()
                    dialogRef?.dismiss()
                    onPaired("192.168.43.1", "")
                }
            }
        }
        quickRow.addView(pasteChip)
        quickRow.addView(hotspotChip)
        box.addView(quickRow)
        box.addView(codeInput)

        try {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val clipText = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim() ?: ""
            if (clipText.startsWith("SP8-")) codeInput.setText(clipText)
        } catch (_: Exception) {}

        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            val ht = HandlerThread("SamenQrAnalyzer").also { it.start() }
            scanThread = ht
            val bgHandler = Handler(ht.looper)
            var lastAnalyzedMs = 0L

            textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    try {
                        val mgr = activity.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                        val camId = mgr.cameraIdList.firstOrNull { id ->
                            mgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                        } ?: mgr.cameraIdList.firstOrNull() ?: return

                        val reader = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 2)
                        imageReader = reader
                        reader.setOnImageAvailableListener({ r ->
                            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                            try {
                                val now = System.currentTimeMillis()
                                if (alreadyPaired.get() || now - lastAnalyzedMs < 180L) return@setOnImageAvailableListener
                                lastAnalyzedMs = now

                                val plane = img.planes[0]
                                val buf = plane.buffer
                                val bytes = ByteArray(buf.remaining())
                                buf.get(bytes)

                                val decoded = SamenQrCodec.decodeFromLumaPlane(
                                    bytes, img.width, img.height, plane.rowStride
                                )
                                if (!decoded.isNullOrBlank()) {
                                    val parsed = parsePairingCode(decoded)
                                    if (parsed != null && (parsed.first.isNotBlank() || parsed.second.isNotBlank())) {
                                        if (alreadyPaired.compareAndSet(false, true)) {
                                            mainHandler.post {
                                                try {
                                                    @Suppress("DEPRECATION")
                                                    val vib = activity.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                                        vib?.vibrate(VibrationEffect.createOneShot(90L, VibrationEffect.DEFAULT_AMPLITUDE))
                                                    } else {
                                                        @Suppress("DEPRECATION")
                                                        vib?.vibrate(90L)
                                                    }
                                                } catch (_: Exception) {}
                                                scanStatusPill.text = "✅ کد QR شناسایی شد! در حال اتصال..."
                                                scanStatusPill.setTextColor(Color.parseColor("#10B981"))
                                                cleanupCamera()
                                                dialogRef?.dismiss()
                                                onPaired(parsed.first, parsed.second)
                                            }
                                        }
                                    }
                                }
                            } catch (_: Exception) {
                            } finally {
                                img.close()
                            }
                        }, bgHandler)

                        @Suppress("MissingPermission")
                        mgr.openCamera(camId, object : CameraDevice.StateCallback() {
                            override fun onOpened(cam: CameraDevice) {
                                cameraDevice = cam
                                surface.setDefaultBufferSize(640, 480)
                                val previewSurf = Surface(surface)
                                val readerSurf = reader.surface
                                val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                    addTarget(previewSurf)
                                    addTarget(readerSurf)
                                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                                }
                                previewRequestBuilder = req
                                @Suppress("DEPRECATION")
                                cam.createCaptureSession(listOf(previewSurf, readerSurf), object : CameraCaptureSession.StateCallback() {
                                    override fun onConfigured(session: CameraCaptureSession) {
                                        captureSession = session
                                        try { session.setRepeatingRequest(req.build(), null, null) } catch (_: Exception) {}
                                    }
                                    override fun onConfigureFailed(session: CameraCaptureSession) {}
                                }, null)
                            }
                            override fun onDisconnected(cam: CameraDevice) { cam.close() }
                            override fun onError(cam: CameraDevice, error: Int) { cam.close() }
                        }, null)
                    } catch (_: Exception) {}
                }
                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}
                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                    cleanupCamera()
                    return true
                }
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
            }
        } else {
            scanStatusPill.text = "برای اسکن خودکار مجوز دوربین را تایید کنید یا کد را پایین بزنید"
        }

        val dlg = AlertDialog.Builder(activity)
            .setTitle("📷 اسکنر هوشمند QR و اتصال سریع")
            .setView(box)
            .setPositiveButton("اتصال با کد / IP") { _, _ ->
                cleanupCamera()
                val parsed = parsePairingCode(codeInput.text.toString())
                if (parsed != null && (parsed.first.isNotBlank() || parsed.second.isNotBlank())) {
                    if (alreadyPaired.compareAndSet(false, true)) {
                        onPaired(parsed.first, parsed.second)
                    }
                } else {
                    Toast.makeText(activity, "کد اتصال یا آدرس IP معتبر نیست", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("بستن") { _, _ -> cleanupCamera() }
            .setOnDismissListener { cleanupCamera() }
            .show()
        dialogRef = dlg
        CommercialThemeEngine.applyFontRecursively(activity, dlg.window?.decorView)
    }
}
