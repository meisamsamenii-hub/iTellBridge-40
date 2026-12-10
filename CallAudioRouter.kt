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

    // Phase 4 — ضبط واقعی Downlink روی گوشی اول (Root) و صف پخش جدا از دریافت شبکه
    private var downlinkCapture: DownlinkCapture? = null
    private val playbackQueue = java.util.concurrent.ArrayBlockingQueue<ByteArray>(8)

    // Phase 9.3 — حذف اکو نرم‌افزاری، پروفایل کیفیت صدا، بافر تطبیقی و نگهبان VPN
    @Volatile var audioMode: Int = VoiceAudioProfile.MODE_NORMAL
    private var echoCanceller: EchoCanceller? = null
    private var noiseGate: VoiceNoiseGate? = null

    @Volatile var aecActive: Boolean = false
        private set
    @Volatile var aecErleDb: Float = 0f
        private set
    @Volatile var aecDelayMs: Int = 0
        private set
    @Volatile var linkStateLabel: String = "آماده"
        private set
    @Volatile var localBindLabel: String = "—"
        private set
    @Volatile var jitterTargetFrames: Int = 2
        private set
    @Volatile var playoutLatencyMs: Int = 0
        private set
    @Volatile private var lastRxWallMs: Long = 0L
    @Volatile private var linkLostNotified: Boolean = false
    private var linkMonitorToken: Any? = null
    var onLinkLost: (() -> Unit)? = null

    @Volatile var downlinkMode: String = "غیرفعال"
        private set

    @Volatile var injectionStatus: String = "تزریق Uplink غیرفعال"
        private set

    @Volatile private var appliedMixerControls: List<String> = emptyList()
    /** روی گوشی اول با Root صدای رسانه به Uplink می‌رود، پس ترک پخش باید Media باشد. */
    @Volatile private var hostUplinkMediaMode: Boolean = false

    private val FALLBACK_INCALL_CONTROLS = arrayOf(
        "Incall_Music Audio Mixer MultiMedia1",
        "Incall_Music Audio Mixer MultiMedia2",
        "Incall_Music_2 Audio Mixer MultiMedia2",
        "Voice Tx Mixer SLIM_0_TX_Voice",
        "MultiMedia1 Mixer VOICE_UPLINK",
        "MultiMedia2 Mixer VOICE_UPLINK"
    )
    @Volatile var downlinkIsRealCall: Boolean = false
        private set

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

        // بررسی Root کش می‌شود تا هر تماس پنجرهٔ SuperSU باز نکند و رشتهٔ اصلی بلاک نشود.
        val hasRoot = isHostMode && DownlinkCapture.hasRoot()
        if (!isHostMode) {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        }

        // موتور حذف اکو فقط جایی ساخته می‌شود که میکروفون محلی ضبط می‌شود.
        // روی J2 با Root صدا از ضبط Downlink می‌آید، پس AEC لازم نیست.
        if (!isHostMode || !hasRoot) {
            createVoiceEngines()
        }

        if (isHostMode) {
            if (hasRoot) {
                setAudioRoute(ROUTE_EARPIECE)
                try {
                    prevHostVoiceVolume = audioManager.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
                    val maxV = audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL).coerceAtLeast(2)
                    audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, 2.coerceAtMost(maxV), 0)
                } catch (_: Exception) {}
                hostUplinkMediaMode = true
                enableRootIncallInjection(true)
                startInjectionWatchdog()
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
                trafficClass = 0xB8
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

        // بستن سوکت صوتی به شبکهٔ محلی تا ترافیک تماس از تونل VPN عبور نکند
        try {
            localBindLabel = LocalNetworkGuard.bindSocket(context, sharedSocket, initialRemoteIp)
            linkStateLabel = LocalNetworkGuard.status(context, initialRemoteIp).detail
        } catch (_: Exception) {}
        linkMonitorToken = LocalNetworkGuard.startMonitor(
            context,
            { st -> linkStateLabel = st.detail },
            initialRemoteIp
        )

        if (isHostMode) {
            downlinkCapture = DownlinkCapture(context) { msg -> downlinkMode = msg }.also { it.start() }
        }

        lastRxWallMs = System.currentTimeMillis()
        startUplink(hasRoot)
        startDownlinkWithJitterBuffer()
        startStatsMonitor()
    }

    /**
     * تزریق صدای گوشی دوم به مسیر ارسال تماس (Uplink) روی گوشی اول.
     *
     * نکتهٔ کلیدی که در نسخهٔ قبل شکسته بود: کنترل‌های میکسر «Incall_Music» فقط
     * جریان MultiMedia (استریم موسیقی) را به Uplink می‌برند. پخش صدا با
     * USAGE_VOICE_COMMUNICATION صدای طرف مقابل را به Downlink/گوشی می‌فرستد و
     * هرگز وارد مسیر ارسال نمی‌شود. پس هم ترک پخش باید USAGE_MEDIA باشد و هم
     * نام واقعی کنترل‌ها از خود دستگاه خوانده شود، نه از یک لیست ثابت.
     */
    private fun enableRootIncallInjection(enable: Boolean) {
        thread(name = "SamenRootMixer") {
            try {
                if (enable) {
                    val found = discoverIncallRouteControls()
                    val applied = ArrayList<String>()
                    for (name in found) if (setMixerValue(name, 1)) applied.add(name)
                    if (applied.isEmpty()) {
                        for (name in FALLBACK_INCALL_CONTROLS) if (setMixerValue(name, 1)) applied.add(name)
                    }
                    appliedMixerControls = applied
                    rootAudioInjected = applied.isNotEmpty()
                    injectionStatus = if (rootAudioInjected)
                        "تزریق صوت به Uplink فعال (${applied.size} کنترل)"
                    else "کنترل میکسر Incall روی این گوشی پیدا نشد؛ صدا به Uplink نمی‌رسد"
                } else {
                    for (name in appliedMixerControls) setMixerValue(name, 0)
                    appliedMixerControls = emptyList()
                    rootAudioInjected = false
                    injectionStatus = "تزریق Uplink خاموش"
                }
            } catch (_: Exception) {}
        }
    }

    /** نام کنترل‌های میکسری که صدای رسانه را به مسیر ارسال تماس می‌برند. */
    private fun discoverIncallRouteControls(): List<String> {
        val listing = try { suExec("tinymix") } catch (_: Exception) { return emptyList() }
        val names = ArrayList<String>()
        for (line in listing.lineSequence()) {
            val quoted = Regex("\"([^\"]{3,60})\"").findAll(line).map { it.groupValues[1] }.toList()
            val candidates = if (quoted.isNotEmpty()) quoted else
                line.split(Regex("[\\t|]{1,}|\\s{2,}")).map { it.trim() }.filter { it.length in 3..60 }
            for (raw in candidates) {
                val name = raw.trim('"', ' ')
                val low = name.lowercase()
                if (low.contains("incall") && (low.contains("music") || low.contains("mixer"))) names.add(name)
                else if (low.contains("voice") && low.contains("tx") && low.contains("mixer")) names.add(name)
                else if (low.contains("uplink") && low.contains("mixer")) names.add(name)
            }
        }
        return names.distinct().take(8)
    }

    private fun setMixerValue(controlName: String, value: Int): Boolean {
        val safe = controlName.replace("\"", "")
        return try {
            val out = suExec("tinymix \"$safe\" $value")
            val bad = out.contains("error", true) || out.contains("fail", true) || out.contains("not found", true)
            !bad
        } catch (_: Exception) {
            false
        }
    }

    private fun suExec(command: String): String {
        val proc = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        val out = try { proc.inputStream.bufferedReader().readText() } catch (_: Exception) { "" }
        try { proc.waitFor() } catch (_: Exception) {}
        return out
    }

    /** برخی HALها هنگام برقراری تماس کنترل‌های میکسر را ریست می‌کنند؛ دوباره اعمال می‌شود. */
    private fun startInjectionWatchdog() = thread(name = "SamenInjectWatch") {
        while (isStreaming) {
            try { Thread.sleep(2500L) } catch (_: Exception) { break }
            if (!isStreaming) break
            if (!isHostMode || !rootAudioInjected) continue
            val applied = appliedMixerControls
            for (name in applied) setMixerValue(name, 1)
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
        reconfigureVoiceEngines()
    }

    /** حالت کیفیت صدا (بخش ۱.۲): عادی، حذف اکو قوی، کاهش نویز، کیفیت بالا. */
    fun setVoiceAudioMode(mode: Int) {
        audioMode = mode.coerceIn(0, 3)
        reconfigureVoiceEngines()
    }

    fun currentAudioMode(): Int = effectiveAudioMode()

    private fun effectiveAudioMode(): Int = when (echoMode) {
        ECHO_OFF -> VoiceAudioProfile.MODE_HIGH_QUALITY
        ECHO_STRONG -> VoiceAudioProfile.MODE_ECHO_STRONG
        else -> audioMode
    }

    private fun createVoiceEngines() {
        val cfg = VoiceAudioProfile.config(effectiveAudioMode())
        try { echoCanceller?.reset() } catch (_: Exception) {}
        echoCanceller = if (cfg.useAec) {
            val taps = if (Runtime.getRuntime().availableProcessors() >= 6) 512 else 320
            EchoCanceller(SAMPLE_RATE, FRAME_BYTES / 2, taps, 4800, cfg.aecStrength)
        } else null
        noiseGate = if (cfg.useNoiseGate) VoiceNoiseGate(FRAME_BYTES / 2) else null
        aecActive = cfg.useAec
    }

    private fun reconfigureVoiceEngines() {
        if (!isStreaming) return
        try {
            createVoiceEngines()
        } catch (_: Exception) {}
    }

    /** تغییر مقصد صوتی هنگام تغییر IP گوشی اول (اتصال مجدد). */
    fun updateRemotePeer(ip: String) {
        if (ip.isBlank()) return
        try {
            learnedRemoteAddress = InetAddress.getByName(ip)
            linkLostNotified = false
            linkStateLabel = "مقصد صوتی به $ip تغییر کرد"
            playbackQueue.clear()
        } catch (_: Exception) {}
    }

    fun remotePeerIp(): String = try {
        learnedRemoteAddress?.hostAddress ?: initialRemoteIp
    } catch (_: Exception) {
        initialRemoteIp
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

    private fun applyProVoiceProcessing(pcm: ByteArray, len: Int, baseGain: Float) {
        val now = System.currentTimeMillis()
        val cfg = VoiceAudioProfile.config(effectiveAudioMode())
        val timeSinceDownlink = now - lastDownlinkSpeechMs
        val rxRms = downlinkEnergyRms
        val txRms = computeFrameRms(pcm, 0, len)

        // Full-Duplex Double-Talk Detection
        val isDoubleTalk = (txRms > rxRms * 0.72f && txRms > 360)

        // در حالت «کیفیت بالا» هیچ کاهش مصنوعی اعمال نمی‌شود؛ فقط AEC کار می‌کند.
        val targetDuck = when {
            cfg.holdMs <= 0 -> 1.0f
            timeSinceDownlink < cfg.holdMs && rxRms > 150 ->
                if (isDoubleTalk) cfg.doubleTalkGain else cfg.pureEchoFloor
            timeSinceDownlink < (cfg.holdMs + 90L) && rxRms > 150 ->
                if (isDoubleTalk) 0.88f else 0.40f
            currentRoute == ROUTE_SPEAKER && timeSinceDownlink < 120L && rxRms > 300 ->
                if (isDoubleTalk) 0.7f else 0.20f
            else -> 1.0f
        }

        val coeff = if (targetDuck < smoothDuckGain) 0.22f else 0.06f
        val hpAlpha = 0.91f
        val profileGain = cfg.txGain

        var i = 0
        while (i + 1 < len) {
            smoothDuckGain += (targetDuck - smoothDuckGain) * coeff
            val effectiveGain = baseGain * profileGain * smoothDuckGain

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

    /** ارسال صدای واقعی مسیر تماس (Downlink) از گوشی اول به گوشی دوم. */
    private fun streamCapturedDownlink(capture: DownlinkCapture) {
        val pcmFrame = ByteArray(FRAME_BYTES)
        val packetBuf = ByteArray(HEADER_BYTES + FRAME_BYTES)
        val header = ByteBuffer.wrap(packetBuf)
        var seq = 0
        while (isStreaming) {
            val n = capture.readFrame(pcmFrame, 300L)
            downlinkIsRealCall = capture.isRealDownlink
            if (capture.activeLabel.isNotBlank()) downlinkMode = capture.activeLabel
            if (n < FRAME_BYTES) continue
            val target = learnedRemoteAddress ?: continue
            header.clear()
            header.putInt(MAGIC_HEADER)
            header.putInt(seq++)
            header.putInt((System.currentTimeMillis() and 0x7FFFFFFF).toInt())
            System.arraycopy(pcmFrame, 0, packetBuf, HEADER_BYTES, FRAME_BYTES)
            try {
                sharedSocket?.send(DatagramPacket(packetBuf, packetBuf.size, target, learnedRemotePort))
                txPacketsCount++
            } catch (_: Exception) {}
        }
    }

    private fun startUplink(hasRoot: Boolean) = thread(name = "SamenVoiceTx", priority = Thread.MAX_PRIORITY) {
        // روی گوشی اول صدا از موتور ضبط Downlink می‌آید، نه از میکروفون محلی.
        val capturedDownlink = downlinkCapture
        if (capturedDownlink != null) {
            streamCapturedDownlink(capturedDownlink)
            return@thread
        }
        var recorder: AudioRecord? = null
        var aec: AcousticEchoCanceler? = null
        var ns: NoiseSuppressor? = null
        try {
            val hwMin = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val lowLatencyRecBuf = (FRAME_BYTES * 3).coerceAtLeast(if (hwMin > 0) minOf(hwMin, FRAME_BYTES * 4) else FRAME_BYTES * 3)

            val created = createBestRecorder(hasRoot, lowLatencyRecBuf) ?: return@thread
            recorder = created.recorder

            val fx = AudioEffectsHelper.enable(recorder)
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
            }
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
            }
            // AGC via AudioEffectsHelper (سخت‌افزاری)
            android.util.Log.d("SamenAudio", "Audio effects: ${fx.summary()}")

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
                    // ۱) حذف اکوی آکوستیک با فیلتر تطبیقی (مرجع = صدای پخش‌شده)
                    val aecEngine = echoCanceller
                    if (aecEngine != null) {
                        try {
                            aecEngine.process(pcmFrame, FRAME_BYTES)
                            aecEngine.updateDelayEstimate(pcmFrame, FRAME_BYTES)
                            aecErleDb = aecEngine.lastErleDb
                            aecDelayMs = aecEngine.lastDelayMs
                        } catch (_: Exception) {}
                    }
                    // ۲) دروازهٔ نویز (فقط در حالت کاهش نویز)
                    try { noiseGate?.process(pcmFrame, FRAME_BYTES) } catch (_: Exception) {}
                    // ۳) گین، های‌پس و کنترل دوطرفهٔ باقی‌مانده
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

    /**
     * Phase 4 — مسیر دریافت و پخش صدا در گوشی دوم.
     *
     * دریافت شبکه و پخش صدا از هم جدا شده‌اند: اگر write روی AudioTrack کمی بلاک شود،
     * سوکت از دست نمی‌رود و بسته‌ها گم نمی‌شوند. برای بسته‌های گم‌شده، پخش‌کننده فریم
     * قبلی را با کاهش تدریجی تکرار می‌کند (PLC) تا صدا بریده و تکه‌تکه نشود.
     */
    private fun startDownlinkWithJitterBuffer() {
        thread(name = "SamenVoiceRx", priority = Thread.MAX_PRIORITY) { receiveLoop() }
        thread(name = "SamenVoicePlay", priority = Thread.MAX_PRIORITY) { playoutLoop() }
    }

    private fun receiveLoop() {
        val rxBuf = ByteArray(HEADER_BYTES + FRAME_BYTES + 64)
        val packet = DatagramPacket(rxBuf, rxBuf.size)
        val pending = HashMap<Int, ByteArray>()
        var nextExpected = 0
        var haveAnchor = false
        var lastRxWallTime = System.currentTimeMillis()
        var jitterMs = 0.0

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

            if (packet.length < HEADER_BYTES + FRAME_BYTES) continue

            val bb = ByteBuffer.wrap(packet.data, 0, HEADER_BYTES)
            if (bb.int != MAGIC_HEADER) continue

            val seq = bb.int
            val now = System.currentTimeMillis()
            val gap = (now - lastRxWallTime).toInt().coerceIn(5, 250)
            lastRttMs = ((lastRttMs * 3) + gap) / 4
            lastRxWallTime = now
            lastRxWallMs = now
            linkLostNotified = false
            rxPacketsCount++

            // بافر جیتر تطبیقی: هرچه نوسان ورود بسته‌ها بیشتر، بافر کمی بزرگ‌تر
            jitterMs = jitterMs * 0.9 + kotlin.math.abs(gap - 20) * 0.1
            jitterTargetFrames = when {
                jitterMs > 60 -> 5
                jitterMs > 34 -> 4
                jitterMs > 16 -> 3
                else -> 2
            }

            val payload = ByteArray(FRAME_BYTES)
            System.arraycopy(packet.data, HEADER_BYTES, payload, 0, FRAME_BYTES)

            val rms = computeFrameRms(payload, 0, FRAME_BYTES)
            downlinkEnergyRms = rms
            if (rms > 150) lastDownlinkSpeechMs = now

            if (!haveAnchor) {
                nextExpected = seq
                haveAnchor = true
            }

            val diff = seq - nextExpected
            when {
                diff in 0..64 -> pending[seq] = payload
                diff > 64 -> {
                    // جهش بزرگ (اتصال دوباره یا شماره‌گذاری از نو) → همگام‌سازی مجدد
                    pending.clear()
                    nextExpected = seq
                    pending[seq] = payload
                }
                else -> lostPacketsCount++
            }

            while (pending.isNotEmpty()) {
                val frame = pending.remove(nextExpected) ?: break
                if (!playbackQueue.offer(frame)) {
                    playbackQueue.poll()
                    playbackQueue.offer(frame)
                    lostPacketsCount++
                }
                nextExpected++
            }
        }
    }

    private fun playoutLoop() {
        var player: AudioTrack? = null
        try {
            val hwMin = AudioTrack.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val bufBytes = (FRAME_BYTES * 6).coerceAtLeast(
                if (hwMin > 0) minOf(hwMin, FRAME_BYTES * 8) else FRAME_BYTES * 6
            )
            player = createPlayoutTrack(bufBytes, hostUplinkMediaMode) ?: return
            if (player.state != AudioTrack.STATE_INITIALIZED) return

            try { player.setVolume(1.0f) } catch (_: Exception) {}
            player.play()

            val silence = ByteArray(FRAME_BYTES)
            var lastFrame: ByteArray? = null
            var plcCount = 0
            var primed = false

            while (isStreaming) {
                if (!primed) {
                    // کمی پیش‌بافر تا شروع پخش با کمبود داده همراه نشود
                    val need = jitterTargetFrames.coerceIn(2, 5)
                    if (playbackQueue.size < need) {
                        try { Thread.sleep(10) } catch (_: Exception) {}
                        continue
                    }
                    primed = true
                }

                playoutLatencyMs = (playbackQueue.size + 4) * 20
                val frame = playbackQueue.poll(24, java.util.concurrent.TimeUnit.MILLISECONDS)
                if (frame != null) {
                    player.write(frame, 0, frame.size)
                    // مرجع AEC دقیقاً همان چیزی است که به بلندگو/گوشی می‌رود
                    try { echoCanceller?.pushReference(frame, frame.size) } catch (_: Exception) {}
                    lastFrame = frame
                    plcCount = 0
                } else {
                    val prev = lastFrame
                    if (prev != null && plcCount < 4) {
                        plcCount++
                        val att = 1.0f - 0.22f * plcCount
                        val faded = ByteArray(FRAME_BYTES)
                        var i = 0
                        while (i + 1 < prev.size && i + 1 < FRAME_BYTES) {
                            val s = (((prev[i + 1].toInt() shl 8) or (prev[i].toInt() and 0xFF)).toShort().toInt() * att).toInt()
                            faded[i] = (s and 0xFF).toByte()
                            faded[i + 1] = ((s shr 8) and 0xFF).toByte()
                            i += 2
                        }
                        player.write(faded, 0, faded.size)
                        if (plcCount >= 4) lastFrame = null
                    } else {
                        player.write(silence, 0, silence.size)
                    }
                    lostPacketsCount++
                }
            }
        } catch (_: Exception) {
        } finally {
            try { player?.pause() } catch (_: Exception) {}
            try { player?.flush() } catch (_: Exception) {}
            try { player?.release() } catch (_: Exception) {}
        }
    }

    private fun createPlayoutTrack(bufBytes: Int, uplinkInjection: Boolean = false): AudioTrack? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                // روی گوشی اول باید از مسیر Media استفاده شود تا کنترل میکسر Incall_Music
                // آن را وارد Uplink تماس کند. USAGE_VOICE_COMMUNICATION فقط به Downlink می‌رود.
                val attrs = AudioAttributes.Builder()
                    .setUsage(if (uplinkInjection) AudioAttributes.USAGE_MEDIA else AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val fmt = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    AudioTrack.Builder()
                        .setAudioAttributes(attrs)
                        .setAudioFormat(fmt)
                        .setBufferSizeInBytes(bufBytes)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                        .build()
                } else {
                    AudioTrack(
                        attrs, fmt, bufBytes, AudioTrack.MODE_STREAM,
                        AudioManager.AUDIO_SESSION_ID_GENERATE
                    )
                }
            } else {
                @Suppress("DEPRECATION")
                AudioTrack(
                    if (uplinkInjection) AudioManager.STREAM_MUSIC else AudioManager.STREAM_VOICE_CALL,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    bufBytes, AudioTrack.MODE_STREAM
                )
            }
        } catch (_: Exception) {
            null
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

                // نگهبان پیوند: اگر بیش از ۲.۵ ثانیه هیچ بستهٔ صوتی نرسد، قطع اعلام می‌شود
                val silentMs = System.currentTimeMillis() - lastRxWallMs
                if (silentMs > 2500L && rxPacketsCount > 0 && !linkLostNotified) {
                    linkLostNotified = true
                    linkStateLabel = "قطع جریان صوت (${silentMs / 1000}s) — تلاش برای اتصال مجدد"
                    try { onLinkLost?.invoke() } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
        }
    }

    fun stopCallBridge() {
        isStreaming = false
        unregisterBluetoothAutoSwitch()
        try { echoCanceller?.reset() } catch (_: Exception) {}
        echoCanceller = null
        noiseGate = null
        aecActive = false
        aecErleDb = 0f
        try { LocalNetworkGuard.stopMonitor(context, linkMonitorToken) } catch (_: Exception) {}
        linkMonitorToken = null
        try { LocalNetworkGuard.releaseProcess(context) } catch (_: Exception) {}
        try { downlinkCapture?.release() } catch (_: Exception) {}
        downlinkCapture = null
        playbackQueue.clear()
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
