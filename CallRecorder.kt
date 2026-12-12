package com.bridge.itell

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread

/**
 * ضبط مکالمهٔ پل (گوشی دوم).
 *
 * صدای طرف مقابل (Downlink) در کانال چپ و صدای کاربر (Uplink) در کانال راست
 * یک فایل WAV استریو ذخیره می‌شود. بسته‌ها از دو رشتهٔ جدا می‌رسند و در یک
 * رشتهٔ میکس‌کننده با گام ۲۰ میلی‌ثانیه هم‌زمان می‌شوند.
 */
object CallRecorder {

    private const val SAMPLE_RATE = 16000
    private const val FRAME_BYTES = 640 // 20ms mono 16-bit

    private var outFile: File? = null
    private var fos: FileOutputStream? = null
    @Volatile private var running = false
    private val downlinkQueue = ConcurrentLinkedQueue<ByteArray>()
    private val uplinkQueue = ConcurrentLinkedQueue<ByteArray>()
    private var mixerThread: Thread? = null

    val recordingsDir: (Context) -> File = { ctx -> File(ctx.filesDir, "call-recordings").apply { mkdirs() } }

    fun start(ctx: Context, number: String): File? {
        stop()
        val dir = recordingsDir(ctx)
        val safe = number.replace(Regex("[^0-9+]"), "")
        val file = File(dir, "call_${System.currentTimeMillis()}_${safe}.wav")
        return try {
            fos = FileOutputStream(file)
            writeWavHeaderPlaceholder(fos!!)
            outFile = file
            running = true
            downlinkQueue.clear()
            uplinkQueue.clear()
            mixerThread = thread(name = "SamenCallRecorder", priority = Thread.NORM_PRIORITY) { mixLoop() }
            file
        } catch (_: Exception) {
            try { file.delete() } catch (_: Exception) {}
            null
        }
    }

    fun writeDownlink(frame: ByteArray) {
        if (!running) return
        val copy = ByteArray(FRAME_BYTES)
        System.arraycopy(frame, 0, copy, 0, minOf(frame.size, FRAME_BYTES))
        downlinkQueue.offer(copy)
    }

    fun writeUplink(frame: ByteArray) {
        if (!running) return
        val copy = ByteArray(FRAME_BYTES)
        System.arraycopy(frame, 0, copy, 0, minOf(frame.size, FRAME_BYTES))
        uplinkQueue.offer(copy)
    }

    fun stop() {
        running = false
        try { mixerThread?.join(1000) } catch (_: Exception) {}
        mixerThread = null
        val f = fos
        fos = null
        val file = outFile
        outFile = null
        if (f != null && file != null) {
            try {
                f.flush()
                f.close()
                finalizeWavHeader(file)
            } catch (_: Exception) {}
        }
        downlinkQueue.clear()
        uplinkQueue.clear()
    }

    private fun mixLoop() {
        val silence = ByteArray(FRAME_BYTES)
        val out = ByteArray(FRAME_BYTES * 2) // stereo interleaved 16-bit
        while (running) {
            val dl = downlinkQueue.poll() ?: silence
            val ul = uplinkQueue.poll() ?: silence
            var i = 0
            var j = 0
            var k = 0
            while (k + 3 < out.size) {
                out[k] = dl[i]; out[k + 1] = dl[i + 1]
                out[k + 2] = ul[j]; out[k + 3] = ul[j + 1]
                i += 2; j += 2; k += 4
            }
            val f = fos ?: break
            try { f.write(out); f.flush() } catch (_: Exception) { break }
            try { Thread.sleep(18) } catch (_: Exception) {}
        }
    }

    private fun writeWavHeaderPlaceholder(f: FileOutputStream) {
        val header = ByteArray(44)
        // RIFF
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte(); header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        // placeholder size
        // WAVE
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte(); header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
        // fmt
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte(); header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        // subchunk size 16
        header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0
        // audio format PCM = 1
        header[20] = 1; header[21] = 0
        // channels = 2
        header[22] = 2; header[23] = 0
        // sample rate
        writeInt(header, 24, SAMPLE_RATE)
        // byte rate = sampleRate * channels * bitsPerSample/8
        writeInt(header, 28, SAMPLE_RATE * 2 * 2)
        // block align
        header[32] = 4; header[33] = 0
        // bits per sample
        header[34] = 16; header[35] = 0
        // data
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte(); header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        f.write(header)
    }

    private fun finalizeWavHeader(file: File) {
        val dataSize = (file.length() - 44).toInt().coerceAtLeast(0)
        val raf = java.io.RandomAccessFile(file, "rw")
        // RIFF size = dataSize + 36
        raf.seek(4); writeIntRaf(raf, dataSize + 36)
        // data size
        raf.seek(40); writeIntRaf(raf, dataSize)
        raf.close()
    }

    private fun writeInt(buf: ByteArray, off: Int, v: Int) {
        buf[off] = (v and 0xFF).toByte()
        buf[off + 1] = ((v shr 8) and 0xFF).toByte()
        buf[off + 2] = ((v shr 16) and 0xFF).toByte()
        buf[off + 3] = ((v shr 24) and 0xFF).toByte()
    }

    private fun writeIntRaf(raf: java.io.RandomAccessFile, v: Int) {
        raf.write(v and 0xFF); raf.write((v shr 8) and 0xFF)
        raf.write((v shr 16) and 0xFF); raf.write((v shr 24) and 0xFF)
    }
}
