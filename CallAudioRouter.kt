package com.bridge.itell

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.util.TreeMap
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Samen Pro v12.0 - Low-Latency Full-Duplex Double-Talk Voice Engine
 * - Ultra-low latency buffers (60ms hardware buffer + PERFORMANCE_MODE_LOW_LATENCY + immediate packet-loss skip)
 * - True Full-Duplex Double-Talk Detection (DTD): allows both parties to speak simultaneously without cutting out
 * - Auto-Bluetooth Headset Switching on Client (connects/disconnects seamlessly)
 * - Preserves MODE_IN_CALL on Host (J2) with silent Earpiece volume 2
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

        const val ECHO_OFF = 0
        const val ECHO_AUTO = 1
        const val ECHO_STRONG = 2

        private const val MAGIC_HEADER = 0x534D4E39 // "SMN9"
        private const val HEADER_BYTES = 12
        private const val SAMPLE_RATE = 16000
        private const val FRAME_BYTES = 640 // 20ms @ 16kHz 16-bit mono
    }

    @Volatile private var isStreaming = false
    @Volatile var isMuted = false
    @Volatile var currentRoute = ROUTE_EARPIECE
    @Volatile var echoMode: Int = ECHO_AUTO
    @Volatile private var learnedRemoteAddress: InetAddress? = null
    @Volatile private var learnedRemotePort: Int = udpPort

    @Volatile private var txPacketsCount: Long = 0L
    @Volatile private var rxPacketsCount: Long = 0L
    @Volatile private var lostPacketsCount: Long = 0L
    @Volatile private var lastRttMs: Int = 14

    @Volatile private var lastDownlinkSpeechMs: Long = 0L
    @Volatile private var downlinkEnergyRms: Int = 0
    private var smoothDuckGain: Float = 1.0f

    // High-pass filter state (Host only: removes hollow low-frequency room boom)
    private var hpPrevIn: Float = 0f
    private var hpPrevOut: Float = 0f

    private var sharedSocket: DatagramSocket? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var prevHostVoiceVolume: Int = -1
    private var rootAudioInjected: Boolean = false
    private var lastNonBluetoothRoute: Int = ROUTE_EARPIECE
    private var bridgeStartTimeMs: Long = 0L
    private var btAudioDeviceCallback: AudioDeviceCallback? = null
    private var btStateReceiver: BroadcastReceiver? = null

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun startCallBridge() {
        if (isStreaming) return
        isStreaming = true
        smoothDuckGain = 1.0f
        hpPrevIn = 0f
        hpPrevOut = 0f
        lastDownlinkSpeechMs = 0L
        downlinkEnergyRms = 0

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
        if (!isHostMode) {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        }

        if (isHostMode) {
            if (hasRoot) {
                setAudioRoute(ROUTE_EARPIECE)
                try {
                    prevHostVoiceVolume = audioManager.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
                    val maxV = audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL).coerceAtLeast(2)
                    audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, 2.coerceAtMost(maxV), 0)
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
            bridgeStartTimeMs = System.currentTimeMillis()
            lastNonBluetoothRoute = ROUTE_EARPIECE
            if (isBluetoothHeadsetConnected()) {
                setAudioRoute(ROUTE_BLUETOOTH)
            } else {
                setAudioRoute(ROUTE_EARPIECE)
            }
            registerBluetoothAutoSwitch()
        }

        try {
            sharedSocket = DatagramSocket(null).apply {
                reuseAddress = true
                trafficClass = 0xB8 // Expedited Forwarding (EF) low-latency QoS
                receiveBufferSize = 16384
                sendBufferSize = 16384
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
        val effectiveRoute = if (
            !isHostMode &&
            route == ROUTE_EARPIECE &&
            (System.currentTimeMillis() - bridgeStartTimeMs) < 1200L &&
            isBluetoothHeadsetConnected()
        ) {
            ROUTE_BLUETOOTH
        } else {
            route
        }
        if (effectiveRoute != ROUTE_BLUETOOTH) {
            lastNonBluetoothRoute = effectiveRoute
        }
        currentRoute = effectiveRoute
        try {
            if (!isHostMode) {
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = audioManager.availableCommunicationDevices
                val targetDevice = when (effectiveRoute) {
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
                    audioManager.isSpeakerphoneOn = (effectiveRoute == ROUTE_SPEAKER)
                }
            } else {
                @Suppress("DEPRECATION")
                when (effectiveRoute) {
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

    private fun isBluetoothHeadsetConnected(): Boolean {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val hasCommBt = audioManager.availableCommunicationDevices.any {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
                if (hasCommBt) return true
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val hasOutBt = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
                if (hasOutBt) return true
            }
            @Suppress("DEPRECATION")
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter != null && adapter.isEnabled) {
                if (adapter.getProfileConnectionState(BluetoothProfile.HEADSET) == BluetoothProfile.STATE_CONNECTED) {
                    return true
                }
            }
        } catch (_: Exception) {}
        return false
    }

    private fun registerBluetoothAutoSwitch() {
        unregisterBluetoothAutoSwitch()
        val mainHandler = Handler(Looper.getMainLooper())

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                val cb = object : AudioDeviceCallback() {
                    override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                        if (!isStreaming || isHostMode) return
                        val btAdded = addedDevices?.any {
                            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                        } == true
                        if (btAdded && currentRoute != ROUTE_BLUETOOTH) {
                            mainHandler.postDelayed({
                                if (isStreaming && isBluetoothHeadsetConnected()) {
                                    setAudioRoute(ROUTE_BLUETOOTH)
                                }
                            }, 350L)
                        }
                    }

                    override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                        if (!isStreaming || isHostMode) return
                        val btRemoved = removedDevices?.any {
                            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                        } == true
                        if (btRemoved && currentRoute == ROUTE_BLUETOOTH && !isBluetoothHeadsetConnected()) {
                            mainHandler.post {
                                if (isStreaming) {
                                    setAudioRoute(lastNonBluetoothRoute)
                                }
                            }
                        }
                    }
                }
                audioManager.registerAudioDeviceCallback(cb, mainHandler)
                btAudioDeviceCallback = cb
            } catch (_: Exception) {}
        }

        try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    if (!isStreaming || isHostMode || intent == null) return
                    when (intent.action) {
                        BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED -> {
                            val state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED)
                            if (state == BluetoothProfile.STATE_CONNECTED) {
                                mainHandler.postDelayed({
                                    if (isStreaming) setAudioRoute(ROUTE_BLUETOOTH)
                                }, 400L)
                            } else if (state == BluetoothProfile.STATE_DISCONNECTED && currentRoute == ROUTE_BLUETOOTH) {
                                mainHandler.post {
                                    if (isStreaming && !isBluetoothHeadsetConnected()) {
                                        setAudioRoute(lastNonBluetoothRoute)
                                    }
                                }
                            }
                        }
                        BluetoothAdapter.ACTION_STATE_CHANGED -> {
                            val btState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_OFF)
                            if (btState == BluetoothAdapter.STATE_OFF && currentRoute == ROUTE_BLUETOOTH) {
                                mainHandler.post {
                                    if (isStreaming) setAudioRoute(lastNonBluetoothRoute)
                                }
                            }
                        }
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
            btStateReceiver = receiver
        } catch (_: Exception) {}
    }

    private fun unregisterBluetoothAutoSwitch() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                btAudioDeviceCallback?.let { audioManager.unregisterAudioDeviceCallback(it) }
            } catch (_: Exception) {}
            btAudioDeviceCallback = null
        }
        try {
            btStateReceiver?.let { context.unregisterReceiver(it) }
        } catch (_: Exception) {}
        btStateReceiver = null
    }

    fun setSpeaker(enabled: Boolean) {
        setAudioRoute(if (enabled) ROUTE_SPEAKER else ROUTE_EARPIECE)
    }

    @JvmName("updateEchoMode")
    fun setEchoMode(mode: Int) {
        echoMode = mode
    }

    private data class RecorderResult(val recorder: AudioRecord, val source: Int)

    private fun createBestRecorder(hasRoot: Boolean, recBufSize: Int): RecorderResult? {
        val candidates = if (isHostMode && hasRoot) {
            intArrayOf(
                MediaRecorder.AudioSource.VOICE_DOWNLINK,
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                MediaRecorder.AudioSource.VOICE_CALL
            )
        } else {
            intArrayOf(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
        }

        for (src in candidates) {
            try {
                val rec = AudioRecord(
                    src, SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, recBufSize
                )
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    return RecorderResult(rec, src)
                } else {
                    rec.release()
                }
            } catch (_: Exception) {}
        }
        return null
    }

    /**
     * Full-Duplex Double-Talk-Aware Voice & Anti-Echo Processor:
     * - Measures outgoing frame RMS (txRms) vs incoming frame RMS (rxRms)
     * - If both parties talk simultaneously (Double-Talk), opens gain smoothly so neither voice is blocked
     * - Suppresses pure far-end echo quickly (150ms hold) without cutting off words
     */
    private fun applyProVoiceProcessing(pcm: ByteArray, len: Int, baseGain: Float) {
        val now = System.currentTimeMillis()
        val timeSinceDownlink = now - lastDownlinkSpeechMs
        val rxRms = downlinkEnergyRms
        val txRms = computeFrameRms(pcm, 0, len)

        // تشخیص مکالمه هم‌زمان (Double-Talk): وقتی انرژی صدای طرف مقابل از سطح اکو بالاتر است
        val isDoubleTalk = (txRms > rxRms * 0.72f && txRms > 360)

        val targetDuck = when {
            echoMode == ECHO_OFF -> 1.0f
            isHostMode -> {
                val holdMs = if (echoMode == ECHO_STRONG) 220L else 150L
                val pureEchoDuck = if (echoMode == ECHO_STRONG) 0.03f else 0.08f
                val doubleTalkGain = if (echoMode == ECHO_STRONG) 0.52f else 0.74f
                when {
                    timeSinceDownlink < holdMs && rxRms > 150 -> {
                        if (isDoubleTalk) doubleTalkGain else pureEchoDuck
                    }
                    timeSinceDownlink < (holdMs + 80L) && rxRms > 150 -> {
                        if (isDoubleTalk) 0.85f else 0.35f
                    }
                    else -> 1.0f
                }
            }
            else -> {
                // روی گوشی دوم (S26 Ultra): در حالت گوشی مکالمه و بلوتوث، AEC سخت‌افزاری فعال است و صدای کاربر قطع نمی‌شود
                when {
                    currentRoute == ROUTE_SPEAKER && timeSinceDownlink < 150L && rxRms > 300 -> {
                        if (isDoubleTalk) 0.65f else 0.16f
                    }
                    echoMode == ECHO_STRONG && timeSinceDownlink < 150L && rxRms > 350 -> {
                        if (isDoubleTalk) 0.75f else 0.22f
                    }
                    else -> 1.0f
                }
            }
        }

        // سرعت واکنش بالا (Attack = 0.22f, Release = 0.06f) برای جلوگیری از تأخیر و بریدگی در مکالمه دوطرفه
        val coeff = if (targetDuck < smoothDuckGain) 0.22f else 0.06f
        val hpAlpha = 0.91f

        var i = 0
        while (i + 1 < len) {
            smoothDuckGain += (targetDuck - smoothDuckGain) * coeff
            val effectiveGain = baseGain * smoothDuckGain

            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val rawSample = ((hi shl 8) or lo).toFloat()

            var sample = if (isHostMode) {
                val hpOut = hpAlpha * (hpPrevOut + rawSample - hpPrevIn)
                hpPrevIn = rawSample
                hpPrevOut = hpOut
                hpOut.toInt()
            } else {
                rawSample.toInt()
            }
            if (abs(sample) < 40) {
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
        try {
            val hwMin = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            // بافر فشرده ۶۰ میلی‌ثانیه‌ای برای ارسال بدون تأخیر
            val lowLatencyRecBuf = (FRAME_BYTES * 3).coerceAtLeast(if (hwMin > 0) minOf(hwMin, FRAME_BYTES * 4) else FRAME_BYTES * 3)

            val created = createBestRecorder(hasRoot, lowLatencyRecBuf) ?: return@thread
            recorder = created.recorder

            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
            }
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
            }

            val pcmFrame = ByteArray(FRAME_BYTES)
            val packetBuf = ByteArray(HEADER_BYTES + FRAME_BYTES)
            val headerWrapper = ByteBuffer.wrap(packetBuf)
            var seqNum = 0

            val uplinkGain = when {
                isHostMode && !hasRoot -> 1.8f
                !isHostMode -> 1.45f
                else -> 1.0f
            }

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
                    applyProVoiceProcessing(pcmFrame, FRAME_BYTES, uplinkGain)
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
            try { recorder?.stop() } catch (_: Exception) {}
            try { recorder?.release() } catch (_: Exception) {}
        }
    }

    private fun startDownlinkWithJitterBuffer() = thread(name = "SamenVoiceRx", priority = Thread.MAX_PRIORITY) {
        var player: AudioTrack? = null
        try {
            val hwMin = AudioTrack.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val lowLatencyPlayBuf = (FRAME_BYTES * 3).coerceAtLeast(if (hwMin > 0) minOf(hwMin, FRAME_BYTES * 4) else FRAME_BYTES * 3)

            player = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val fmt = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
                AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(lowLatencyPlayBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val fmt = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
                AudioTrack(attrs, fmt, lowLatencyPlayBuf, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE)
            } else {
                @Suppress("DEPRECATION")
                AudioTrack(
                    AudioManager.STREAM_VOICE_CALL, SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    lowLatencyPlayBuf, AudioTrack.MODE_STREAM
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
                        if (rms > 150) {
                            lastDownlinkSpeechMs = now
                        }

                        if (nextExpectedSeq == -1) {
                            nextExpectedSeq = seq
                        }
                        if (seq >= nextExpectedSeq) {
                            jitterBuffer[seq] = payload
                        }

                        // حذف فوری بسته‌های انباشته‌شده (>2 فریم) برای جلوگیری از ایجاد تأخیر
                        while (jitterBuffer.size > 2) {
                            val dropped = jitterBuffer.pollFirstEntry() ?: break
                            lostPacketsCount++
                            nextExpectedSeq = dropped.key + 1
                        }

                        // اگر بسته مورد انتظار گم شده ولی ۲ بسته بعدی رسیده، بدون مکث از بسته گم‌شده عبور کن
                        if (!jitterBuffer.containsKey(nextExpectedSeq) && jitterBuffer.size >= 2) {
                            val firstAvail = jitterBuffer.firstKey()
                            lostPacketsCount += (firstAvail - nextExpectedSeq).coerceAtLeast(1)
                            nextExpectedSeq = firstAvail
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
        unregisterBluetoothAutoSwitch()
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
