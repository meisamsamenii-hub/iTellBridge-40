package com.bridge.itell

import android.content.Context
import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.net.wifi.WifiManager
import android.os.Build
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.TreeMap
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * حذف‌کننده اکوی نرم‌افزاری (NLMS دو‌مسیره + تشخیص هم‌صحبتی Geigel)
 * - سیگنال مرجع: صدایی که همین گوشی از طرف مقابل پخش می‌کند
 * - هر فریم ۲۰ میلی‌ثانیه (۱۶۰ نمونه در ۸kHz)
 */
class EchoCanceller(private val taps: Int) {
    private companion object {
        const val RING = 16384
        const val MASK = RING - 1
        const val FRAME = 160
        const val MU = 0.4f
        const val GEIGEL = 0.9f
        const val HANG_SAMPLES = 1200
        const val MIN_POWER = 500000f
    }

    private val ring = FloatArray(RING)
    @Volatile private var writePos = 0L
    private val wf = FloatArray(taps)
    private val wb = FloatArray(taps)
    private val win = FloatArray(taps + FRAME)
    private var hang = 0

    /** صدای پخش‌شده (مرجع) را ثبت می‌کند. از ترد پخش صدا صدا زده می‌شود. */
    fun pushReference(pcm: ByteArray, off: Int, len: Int) {
        var pos = writePos
        var i = off
        while (i + 1 < off + len) {
            val s = (pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)
            ring[(pos and MASK.toLong()).toInt()] = s.toFloat()
            pos++
            i += 2
        }
        writePos = pos
    }

    /** یک فریم ۳۲۰ بایتی میکروفون را درجا پردازش می‌کند. */
    fun process(pcm: ByteArray, len: Int) {
        if (len != FRAME * 2) return
        val p = writePos
        if (p < (taps + FRAME).toLong()) return

        val total = taps + FRAME - 1
        val startPos = p - FRAME - taps + 1
        var maxRef = 0f
        for (j in 0 until total) {
            val v = ring[((startPos + j) and MASK.toLong()).toInt()]
            win[j] = v
            val a = abs(v)
            if (a > maxRef) maxRef = a
        }

        var pw = 0f
        for (j in 0 until taps) pw += win[j] * win[j]

        var em = 0f
        var ef2 = 0f
        var eb2 = 0f

        for (i in 0 until FRAME) {
            val base = taps - 1 + i
            var yf = 0f
            var yb = 0f
            var k = 0
            while (k < taps) {
                val x = win[base - k]
                yf += wf[k] * x
                yb += wb[k] * x
                k++
            }

            val s = ((pcm[2 * i + 1].toInt() shl 8) or (pcm[2 * i].toInt() and 0xFF)).toFloat()
            val ef = s - yf
            val eb = s - yb

            if (abs(s) > GEIGEL * maxRef) hang = HANG_SAMPLES
            if (hang > 0) {
                hang--
            } else if (pw > MIN_POWER) {
                val g = MU * eb / (pw + 1000f)
                var m = 0
                while (m < taps) {
                    wb[m] += g * win[base - m]
                    m++
                }
            }

            em += s * s
            ef2 += ef * ef
            eb2 += eb * eb

            var o = ef.toInt()
            if (o > 32767) o = 32767
            if (o < -32768) o = -32768
            pcm[2 * i] = (o and 0xFF).toByte()
            pcm[2 * i + 1] = ((o shr 8) and 0xFF).toByte()

            if (i + 1 < FRAME) {
                val add = win[taps + i]
                val sub = win[i]
                pw += add * add - sub * sub
                if (pw < 0f) pw = 0f
            }
        }

        if (eb2 < 0.7f * ef2 && em > 100000f) {
            System.arraycopy(wb, 0, wf, 0, taps)
        } else if (eb2 > 2f * ef2) {
            System.arraycopy(wf, 0, wb, 0, taps)
        }
    }
}

/**
 * Samen Pro v11.1 - موتور صدای مکالمه (نسخه ضد اکو)
 *
 * اصلاحات این نسخه:
 * 1) میزبان روت: فقط از VOICE_DOWNLINK ضبط می‌شود (صدای طرف مقابل، بدون صدای خودِ شما)؛
 *    در صورت نبودن، VOICE_CALL با حذف اکوی نرم‌افزاری استفاده می‌شود
 * 2) حذف اکوی نرم‌افزاری روی گوشی دوم (S26) علاوه بر AEC خود اندروید
 * 3) کنترل تأخیر: صفِ پخش محدود + کوچک بودن بافر سوکت (دیگر تأخیر در طول مکالمه جمع نمی‌شود)
 * 4) همگام‌سازی مجدد شماره‌ی بسته‌ها (قبلاً اگر یک طرف ریست می‌شد، صدا یک‌طرفه می‌ماند)
 * 5) حذف نویزگیت و کاهش‌دهنده‌ی تند صدا که باعث بریده‌بریده شدن صدا می‌شد
 */
class CallAudioRouter(
    private val context: Context,
    private val initialRemoteIp: String,
    private val isHostMode: Boolean,
    private val udpPort: Int = 50005,
    private val onStatsUpdated: ((rttMs: Int, lossPct: Int, rxPackets: Long, txPackets: Long) -> Unit)? = null
) {
    companion object {
        const val ROUTE_EARPIECE = 0
        const val ROUTE_SPEAKER = 1
        const val ROUTE_BLUETOOTH = 2

        const val ECHO_AUTO = 0
        const val ECHO_STRONG = 1
        const val ECHO_OFF = 2

        private const val MAGIC_HEADER = 0x534D4E39 // "SMN9"
        private const val HEADER_BYTES = 12
        private const val SAMPLE_RATE = 8000
        private const val FRAME_BYTES = 320 // 20ms @ 8kHz 16-bit mono
        private const val MAX_QUEUED_SAMPLES = 480 // حداکثر ۶۰ میلی‌ثانیه صدا در صف پخش
    }

    @Volatile private var isStreaming = false
    @Volatile var isMuted = false
    @Volatile var currentRoute = ROUTE_EARPIECE
    @Volatile private var learnedRemoteAddress: InetAddress? = null
    @Volatile private var learnedRemotePort: Int = udpPort

    @Volatile private var txPacketsCount: Long = 0L
    @Volatile private var rxPacketsCount: Long = 0L
    @Volatile private var lostPacketsCount: Long = 0L
    @Volatile private var lastRttMs: Int = 14

    @Volatile private var lastDownlinkSpeechMs: Long = 0L
    @Volatile private var downlinkEnergyRms: Int = 0
    @Volatile private var samplesWritten: Long = 0L

    private var sharedSocket: DatagramSocket? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var prevHostVoiceVolume: Int = -1
    private var rootAudioInjected: Boolean = false

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val echoMode: Int = try {
        context.getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).getInt("echo_mode", ECHO_AUTO)
    } catch (_: Exception) { ECHO_AUTO }

    private val echoCanceller = EchoCanceller(if (isHostMode) 1024 else 1536)
    @Volatile private var swAecActive = false
    private var suppressGain = 1.0f

    fun startCallBridge() {
        if (isStreaming) return
        isStreaming = true
        samplesWritten = 0L

        if (initialRemoteIp.isNotBlank() && initialRemoteIp != "0.0.0.0") {
            try {
                learnedRemoteAddress = InetAddress.getByName(initialRemoteIp)
            } catch (_: Exception) {}
        }

        try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "SamenPro::VoiceWifiLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {}

        val hasRoot = isHostMode && checkRootAccess()
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION

        if (isHostMode) {
            if (hasRoot) {
                setAudioRoute(ROUTE_EARPIECE)
                try {
                    prevHostVoiceVolume = audioManager.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
                    audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, 0, 0)
                } catch (_: Exception) {}
                enableRootIncallInjection(true)
            } else {
                setAudioRoute(ROUTE_SPEAKER)
                try {
                    prevHostVoiceVolume = audioManager.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
                    audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, 1, 0)
                } catch (_: Exception) {}
            }
        } else {
            setAudioRoute(ROUTE_EARPIECE)
        }

        try {
            sharedSocket = DatagramSocket(null).apply {
                reuseAddress = true
                trafficClass = 0xB8
                // بافر کوچک: بسته‌های کهنه جمع نمی‌شوند و تأخیر/اکو بالا نمی‌رود
                try { receiveBufferSize = 8192 } catch (_: Exception) {}
                bind(InetSocketAddress(udpPort))
                soTimeout = 1000
            }
        } catch (_: Exception) {
            try {
                sharedSocket = DatagramSocket().apply { soTimeout = 1000 }
            } catch (_: Exception) {}
        }

        startUplink(hasRoot)
        startDownlinkWithJitterBuffer()
        startStatsMonitor()
    }

    private fun enableRootIncallInjection(enable: Boolean) {
        thread(name = "SamenRootMixer") {
            try {
                val cmds = if (enable) {
                    arrayOf(
                        "tinymix 'Incall_Music Audio Mixer MultiMedia1' 1",
                        "tinymix 'Incall_Music_2 Audio Mixer MultiMedia2' 1",
                        "tinymix 'Voice Tx Mixer SLIM_0_TX_Voice' 1",
                        "tinymix 'Speaker Function' 0"
                    )
                } else {
                    arrayOf(
                        "tinymix 'Incall_Music Audio Mixer MultiMedia1' 0",
                        "tinymix 'Incall_Music_2 Audio Mixer MultiMedia2' 0",
                        "tinymix 'Voice Tx Mixer SLIM_0_TX_Voice' 0",
                        "tinymix 'Speaker Function' 1"
                    )
                }
                val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", cmds.joinToString("; ")))
                proc.waitFor()
                rootAudioInjected = enable
            } catch (_: Exception) {}
        }
    }

    fun setAudioRoute(route: Int) {
        currentRoute = route
        try {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = audioManager.availableCommunicationDevices
                val targetDevice = when (route) {
                    ROUTE_SPEAKER -> devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    ROUTE_BLUETOOTH -> devices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                    }
                    else -> devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                }
                if (targetDevice != null) {
                    audioManager.setCommunicationDevice(targetDevice)
                } else {
                    audioManager.clearCommunicationDevice()
                    @Suppress("DEPRECATION")
                    audioManager.isSpeakerphoneOn = (route == ROUTE_SPEAKER)
                }
            } else {
                @Suppress("DEPRECATION")
                when (route) {
                    ROUTE_SPEAKER -> {
                        if (audioManager.isBluetoothScoOn) {
                            audioManager.stopBluetoothSco()
                            audioManager.isBluetoothScoOn = false
                        }
                        audioManager.isSpeakerphoneOn = true
                    }
                    ROUTE_BLUETOOTH -> {
                        audioManager.isSpeakerphoneOn = false
                        audioManager.startBluetoothSco()
                        audioManager.isBluetoothScoOn = true
                    }
                    else -> {
                        if (audioManager.isBluetoothScoOn) {
                            audioManager.stopBluetoothSco()
                            audioManager.isBluetoothScoOn = false
                        }
                        audioManager.isSpeakerphoneOn = false
                    }
                }
            }
        } catch (_: Exception) {}
    }

    fun setSpeaker(enabled: Boolean) {
        setAudioRoute(if (enabled) ROUTE_SPEAKER else ROUTE_EARPIECE)
    }

    /** منبع ضبطی که واقعاً باز شد را همراه با خودِ recorder برمی‌گرداند. */
    private fun createBestRecorder(hasRoot: Boolean, minRecBuf: Int): Pair<AudioRecord, Int>? {
        val candidates = if (hasRoot) {
            intArrayOf(
                MediaRecorder.AudioSource.VOICE_DOWNLINK,
                MediaRecorder.AudioSource.VOICE_CALL,
                MediaRecorder.AudioSource.VOICE_COMMUNICATION
            )
        } else {
            intArrayOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
        }

        for (src in candidates) {
            try {
                val rec = AudioRecord(
                    src, SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minRecBuf
                )
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    return Pair(rec, src)
                } else {
                    rec.release()
                }
            } catch (_: Exception) {}
        }
        return null
    }

    private fun applyGain(pcm: ByteArray, len: Int, gain: Float) {
        if (gain == 1.0f) return
        var i = 0
        while (i + 1 < len) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = (hi shl 8) or lo
            var scaled = (sample * gain).toInt()
            if (scaled > 29000) scaled = 29000 + ((scaled - 29000) / 4)
            if (scaled < -29000) scaled = -29000 + ((scaled + 29000) / 4)
            scaled = scaled.coerceIn(-32767, 32767)
            pcm[i] = (scaled and 0xFF).toByte()
            pcm[i + 1] = ((scaled shr 8) and 0xFF).toByte()
            i += 2
        }
    }

    /**
     * سرکوب نرم اکوی باقی‌مانده: وقتی طرف مقابل در حال صحبت است و انرژی میکروفون
     * خیلی کمتر از آن است، احتمالاً فقط اکو است. تغییر بهره به‌صورت تدریجی انجام می‌شود (بدون تق‌تق).
     */
    private fun applyResidualSuppressor(pcm: ByteArray, len: Int) {
        val now = System.currentTimeMillis()
        val farActive = (now - lastDownlinkSpeechMs) < 250L && downlinkEnergyRms > 600
        val outRms = computeFrameRms(pcm, 0, len)
        val strong = echoMode == ECHO_STRONG
        val ratio = if (strong) 0.45f else 0.25f
        val floor = if (strong) 0.15f else 0.35f
        val target = if (farActive && outRms < downlinkEnergyRms * ratio) floor else 1.0f
        val start = suppressGain
        val end = start + (target - start) * 0.5f
        suppressGain = end
        if (start >= 0.999f && end >= 0.999f) return

        val samples = len / 2
        var i = 0
        while (i < samples) {
            val g = start + (end - start) * (i.toFloat() / samples)
            val lo = pcm[2 * i].toInt() and 0xFF
            val hi = pcm[2 * i + 1].toInt()
            val s = ((hi shl 8) or lo)
            val o = (s * g).toInt().coerceIn(-32768, 32767)
            pcm[2 * i] = (o and 0xFF).toByte()
            pcm[2 * i + 1] = ((o shr 8) and 0xFF).toByte()
            i++
        }
    }

    private fun computeFrameRms(pcm: ByteArray, offset: Int, len: Int): Int {
        var sumSq = 0L
        var count = 0
        var i = offset
        while (i + 1 < offset + len) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toLong()
            sumSq += sample * sample
            count++
            i += 2
        }
        if (count == 0) return 0
        return sqrt((sumSq / count).toDouble()).toInt()
    }

    private fun startUplink(hasRoot: Boolean) = thread(name = "SamenVoiceTx", priority = Thread.MAX_PRIORITY) {
        var recorder: AudioRecord? = null
        var aec: AcousticEchoCanceler? = null
        var ns: NoiseSuppressor? = null
        var agc: AutomaticGainControl? = null
        try {
            val minRecBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(FRAME_BYTES * 2)

            val created = createBestRecorder(hasRoot, minRecBuf) ?: return@thread
            recorder = created.first
            val source = created.second

            // VOICE_DOWNLINK فقط صدای طرف مقابل است؛ هیچ مسیر اکویی ندارد و نباید پردازش شود
            val cleanDownlink = isHostMode && source == MediaRecorder.AudioSource.VOICE_DOWNLINK
            val sourceHasEffects = source == MediaRecorder.AudioSource.VOICE_COMMUNICATION ||
                    source == MediaRecorder.AudioSource.MIC

            var platformAecOn = false
            if (!cleanDownlink && sourceHasEffects) {
                try {
                    if (AcousticEchoCanceler.isAvailable()) {
                        aec = AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
                        platformAecOn = aec?.enabled == true
                    }
                } catch (_: Exception) {}
                try {
                    if (NoiseSuppressor.isAvailable()) {
                        ns = NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
                    }
                } catch (_: Exception) {}
                // AGC عمداً خاموش است: با تقویت ناگهانی اکوی ضعیف باعث شنیده شدن اکو می‌شد
                if (echoMode == ECHO_OFF && AutomaticGainControl.isAvailable()) {
                    try { agc = AutomaticGainControl.create(recorder.audioSessionId)?.apply { enabled = false } } catch (_: Exception) {}
                }
            }

            // تصمیم‌گیری برای حذف‌کننده نرم‌افزاری
            swAecActive = when {
                echoMode == ECHO_OFF -> false
                cleanDownlink -> false
                echoMode == ECHO_STRONG -> true
                !isHostMode -> true // گوشی دوم: همیشه روشن (بلندگو/گوشی ← میکروفون)
                else -> true        // میزبان با VOICE_CALL یا میکروفون
            }

            val pcmFrame = ByteArray(FRAME_BYTES)
            val packetBuf = ByteArray(HEADER_BYTES + FRAME_BYTES)
            val headerWrapper = ByteBuffer.wrap(packetBuf)
            var seqNum = 0

            val uplinkGain = if (isHostMode && !hasRoot) 2.15f else 1.0f

            recorder.startRecording()

            while (isStreaming) {
                var totalRead = 0
                while (totalRead < FRAME_BYTES && isStreaming) {
                    val r = recorder.read(pcmFrame, totalRead, FRAME_BYTES - totalRead)
                    if (r > 0) totalRead += r else break
                }
                if (!isStreaming) break
                if (totalRead < FRAME_BYTES) {
                    // خطای خواندن؛ فریم ناقص ارسال نمی‌شود (باعث خرخر/اکو می‌شد)
                    try { Thread.sleep(5) } catch (_: Exception) {}
                    continue
                }
                val targetAddr = learnedRemoteAddress ?: continue

                headerWrapper.clear()
                headerWrapper.putInt(MAGIC_HEADER)
                headerWrapper.putInt(seqNum++)
                headerWrapper.putInt((System.currentTimeMillis() and 0x7FFFFFFF).toInt())

                if (isMuted) {
                    java.util.Arrays.fill(packetBuf, HEADER_BYTES, HEADER_BYTES + FRAME_BYTES, 0.toByte())
                } else {
                    if (swAecActive) {
                        echoCanceller.process(pcmFrame, FRAME_BYTES)
                        applyResidualSuppressor(pcmFrame, FRAME_BYTES)
                    }
                    applyGain(pcmFrame, FRAME_BYTES, uplinkGain)
                    System.arraycopy(pcmFrame, 0, packetBuf, HEADER_BYTES, FRAME_BYTES)
                }

                try {
                    sharedSocket?.send(DatagramPacket(packetBuf, packetBuf.size, targetAddr, learnedRemotePort))
                    txPacketsCount++
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {
        } finally {
            try { aec?.release() } catch (_: Exception) {}
            try { ns?.release() } catch (_: Exception) {}
            try { agc?.release() } catch (_: Exception) {}
            try { recorder?.stop() } catch (_: Exception) {}
            try { recorder?.release() } catch (_: Exception) {}
        }
    }

    private fun buildPlayer(): AudioTrack {
        val minPlayBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val bufSize = maxOf(minPlayBuf, FRAME_BYTES * 5)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val fmt = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(bufSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            AudioTrack(attrs, fmt, bufSize, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE)
        } else {
            @Suppress("DEPRECATION")
            AudioTrack(
                AudioManager.STREAM_VOICE_CALL, SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                bufSize, AudioTrack.MODE_STREAM
            )
        }
    }

    /** یک فریم را پخش می‌کند؛ اگر صف پخش از حد مجاز بیشتر شده باشد فریم دور ریخته می‌شود تا تأخیر جمع نشود. */
    private fun playFrame(player: AudioTrack, frame: ByteArray) {
        try {
            val head = player.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            val queued = (samplesWritten and 0xFFFFFFFFL) - head
            if (head > 0L && queued in (MAX_QUEUED_SAMPLES.toLong() + 1)..40000L) {
                return // خیلی عقب هستیم؛ این فریم را رد می‌کنیم
            }
        } catch (_: Exception) {}
        player.write(frame, 0, frame.size)
        samplesWritten += (frame.size / 2)
        echoCanceller.pushReference(frame, 0, frame.size)
    }

    private fun startDownlinkWithJitterBuffer() = thread(name = "SamenVoiceRx", priority = Thread.MAX_PRIORITY) {
        var player: AudioTrack? = null
        try {
            player = buildPlayer()

            val rxBuf = ByteArray(HEADER_BYTES + FRAME_BYTES + 64)
            val packet = DatagramPacket(rxBuf, rxBuf.size)
            val jitterBuffer = TreeMap<Int, ByteArray>()
            var nextExpectedSeq = -1
            var lastRxWallTime = System.currentTimeMillis()

            player.play()

            while (isStreaming) {
                packet.setLength(rxBuf.size)
                try {
                    sharedSocket?.receive(packet) ?: break
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    break
                }

                if (packet.address != null) {
                    learnedRemoteAddress = packet.address
                    if (packet.port > 0) learnedRemotePort = packet.port
                }

                if (packet.length >= HEADER_BYTES + FRAME_BYTES) {
                    val bb = ByteBuffer.wrap(packet.data, 0, HEADER_BYTES)
                    val magic = bb.int
                    if (magic == MAGIC_HEADER) {
                        val seq = bb.int
                        val now = System.currentTimeMillis()
                        val gap = (now - lastRxWallTime).toInt().coerceIn(5, 250)
                        lastRttMs = ((lastRttMs * 3) + gap) / 4
                        lastRxWallTime = now
                        rxPacketsCount++

                        val payload = ByteArray(FRAME_BYTES)
                        System.arraycopy(packet.data, HEADER_BYTES, payload, 0, FRAME_BYTES)

                        val rms = computeFrameRms(payload, 0, FRAME_BYTES)
                        downlinkEnergyRms = rms
                        if (rms > 240) {
                            lastDownlinkSpeechMs = now
                        }

                        // اگر طرف مقابل بریج را ریست کرده (شماره‌ی بسته از صفر شروع شده)، دوباره همگام شو
                        if (nextExpectedSeq != -1 && seq < nextExpectedSeq - 50) {
                            jitterBuffer.clear()
                            nextExpectedSeq = seq
                        }
                        if (nextExpectedSeq == -1) {
                            nextExpectedSeq = seq
                        }
                        if (seq >= nextExpectedSeq) {
                            jitterBuffer[seq] = payload
                        }

                        // بافر کوتاه ۱ فریمی (۲۰ms)
                        while (jitterBuffer.size > 1) {
                            val oldestEntry = jitterBuffer.pollFirstEntry() ?: break
                            if (oldestEntry.key > nextExpectedSeq) {
                                lostPacketsCount += (oldestEntry.key - nextExpectedSeq)
                            }
                            playFrame(player, oldestEntry.value)
                            nextExpectedSeq = oldestEntry.key + 1
                        }

                        while (jitterBuffer.containsKey(nextExpectedSeq)) {
                            val frame = jitterBuffer.remove(nextExpectedSeq) ?: break
                            playFrame(player, frame)
                            nextExpectedSeq++
                        }
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            try { player?.stop() } catch (_: Exception) {}
            try { player?.release() } catch (_: Exception) {}
        }
    }

    private fun startStatsMonitor() = thread(name = "SamenVoiceStats") {
        while (isStreaming) {
            try {
                Thread.sleep(1000L)
                if (!isStreaming) break
                val total = rxPacketsCount + lostPacketsCount
                val lossPct = if (total > 0) ((lostPacketsCount * 100L) / total).toInt().coerceIn(0, 100) else 0
                onStatsUpdated?.invoke(lastRttMs, lossPct, rxPacketsCount, txPacketsCount)
            } catch (_: Exception) {}
        }
    }

    fun stopCallBridge() {
        isStreaming = false
        try { sharedSocket?.close() } catch (_: Exception) {}
        sharedSocket = null
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {}
        wifiLock = null

        if (rootAudioInjected) {
            enableRootIncallInjection(false)
        }

        if (isHostMode && prevHostVoiceVolume >= 0) {
            try {
                audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, prevHostVoiceVolume, 0)
            } catch (_: Exception) {}
            prevHostVoiceVolume = -1
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                if (audioManager.isBluetoothScoOn) {
                    audioManager.stopBluetoothSco()
                    audioManager.isBluetoothScoOn = false
                }
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = false
            }
            audioManager.mode = AudioManager.MODE_NORMAL
        } catch (_: Exception) {}
    }

    private fun checkRootAccess(): Boolean {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
            process.waitFor() == 0
        } catch (_: Exception) {
            false
        }
    }
}
