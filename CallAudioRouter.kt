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

/**
 * Samen Pro v10.0 - Crystal-Clear Direct-Modem Voice Engine
 * - Native 8kHz cellular voice sample rate (320 bytes / 20ms) to eliminate resampling & bathroom reverb
 * - Disables redundant AEC/NS/AGC on Host Root VOICE_CALL so modem audio stays natural & crisp
 * - Tight 1-frame low-latency jitter buffer (20ms)
 * - Keeps J2 rear speaker muted (volume 0 + earpiece route) in Root mode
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

        private const val MAGIC_HEADER = 0x534D4E39 // "SMN9"
        private const val HEADER_BYTES = 12
        private const val SAMPLE_RATE = 8000
        private const val FRAME_BYTES = 320 // 20ms @ 8kHz 16-bit mono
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

    private var sharedSocket: DatagramSocket? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var prevHostVoiceVolume: Int = -1
    private var rootAudioInjected: Boolean = false

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun startCallBridge() {
        if (isStreaming) return
        isStreaming = true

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

    private fun createBestRecorder(hasRoot: Boolean, minRecBuf: Int): AudioRecord? {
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
                    return rec
                } else {
                    rec.release()
                }
            } catch (_: Exception) {}
        }
        return null
    }

    private fun applyCleanAudioProcessing(pcm: ByteArray, len: Int, gain: Float, hasRoot: Boolean) {
        val now = System.currentTimeMillis()
        val timeSinceDownlink = now - lastDownlinkSpeechMs

        // در حالت روت از قطع‌وصل تند (0.02f) پرهیز می‌شود تا صدای حمومی ایجاد نشود؛ فقط ملایم‌سازی نرم انجام می‌گیرد
        val echoFactor = when {
            isHostMode && hasRoot && timeSinceDownlink < 180L && downlinkEnergyRms > 450 -> 0.45f
            isHostMode && !hasRoot && timeSinceDownlink < 220L && downlinkEnergyRms > 300 -> 0.25f
            !isHostMode && timeSinceDownlink < 140L && downlinkEnergyRms > 420 -> 0.30f
            else -> 1.0f
        }
        val effectiveGain = gain * echoFactor
        if (effectiveGain == 1.0f) return

        var i = 0
        while (i + 1 < len) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            var sample = (hi shl 8) or lo

            if (abs(sample) < 80) {
                sample = 0
            } else {
                var scaled = (sample * effectiveGain).toInt()
                if (scaled > 29000) scaled = 29000 + ((scaled - 29000) / 4)
                if (scaled < -29000) scaled = -29000 + ((scaled + 29000) / 4)
                sample = scaled.coerceIn(-32767, 32767)
            }

            pcm[i] = (sample and 0xFF).toByte()
            pcm[i + 1] = ((sample shr 8) and 0xFF).toByte()
            i += 2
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
        return kotlin.math.sqrt((sumSq / count).toDouble()).toInt()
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

            recorder = createBestRecorder(hasRoot, minRecBuf) ?: return@thread

            // غیرفعال کردن AEC/NS/AGC روی خط روت میزبان برای جلوگیری از صدای لوله‌ای و حمومی
            if (!(isHostMode && hasRoot)) {
                if (AcousticEchoCanceler.isAvailable()) {
                    aec = AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
                }
                if (NoiseSuppressor.isAvailable()) {
                    ns = NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
                }
                if (AutomaticGainControl.isAvailable()) {
                    agc = AutomaticGainControl.create(recorder.audioSessionId)?.apply { enabled = true }
                }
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
                val targetAddr = learnedRemoteAddress ?: continue

                headerWrapper.clear()
                headerWrapper.putInt(MAGIC_HEADER)
                headerWrapper.putInt(seqNum++)
                headerWrapper.putInt((System.currentTimeMillis() and 0x7FFFFFFF).toInt())

                if (isMuted) {
                    java.util.Arrays.fill(packetBuf, HEADER_BYTES, HEADER_BYTES + FRAME_BYTES, 0.toByte())
                } else {
                    applyCleanAudioProcessing(pcmFrame, FRAME_BYTES, uplinkGain, hasRoot)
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

    private fun startDownlinkWithJitterBuffer() = thread(name = "SamenVoiceRx", priority = Thread.MAX_PRIORITY) {
        var player: AudioTrack? = null
        try {
            val minPlayBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(FRAME_BYTES * 2)

            player = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val fmt = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
                AudioTrack(attrs, fmt, minPlayBuf, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE)
            } else {
                @Suppress("DEPRECATION")
                AudioTrack(
                    AudioManager.STREAM_VOICE_CALL, SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    minPlayBuf, AudioTrack.MODE_STREAM
                )
            }

            val rxBuf = ByteArray(HEADER_BYTES + FRAME_BYTES + 64)
            val packet = DatagramPacket(rxBuf, rxBuf.size)
            val jitterBuffer = TreeMap<Int, ByteArray>()
            var nextExpectedSeq = -1
            var lastRxWallTime = System.currentTimeMillis()

            player.play()

            while (isStreaming) {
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

                        if (nextExpectedSeq == -1) {
                            nextExpectedSeq = seq
                        }
                        if (seq >= nextExpectedSeq) {
                            jitterBuffer[seq] = payload
                        }

                        // بافر کوتاه ۱ فریمی (20ms) برای جلوگیری از طنین صدا
                        while (jitterBuffer.size > 1) {
                            val oldestEntry = jitterBuffer.pollFirstEntry() ?: break
                            if (oldestEntry.key > nextExpectedSeq) {
                                lostPacketsCount += (oldestEntry.key - nextExpectedSeq)
                            }
                            player.write(oldestEntry.value, 0, oldestEntry.value.size)
                            nextExpectedSeq = oldestEntry.key + 1
                        }

                        while (jitterBuffer.containsKey(nextExpectedSeq)) {
                            val frame = jitterBuffer.remove(nextExpectedSeq) ?: break
                            player.write(frame, 0, frame.size)
                            nextExpectedSeq++
                        }
                    }
                } else if (packet.length > 0) {
                    player.write(packet.data, 0, packet.length)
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
