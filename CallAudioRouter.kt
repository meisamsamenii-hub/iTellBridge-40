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

        /** آخرین CallAudioRouter فعال (برای تشخیص). */
        @Volatile var lastActiveRouter: CallAudioRouter? = null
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
    private var lastRebindAttemptMs: Long = 0L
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
    @Volatile private var tinyMixResolved: Boolean = false
    @Volatile private var tinyMixPath: String? = null
    /** تشخیص: آخرین خروجی su -c tinymix (برای ارسال به توسعه‌دهنده). */
    @Volatile var lastTinymixListing: String = ""
        private set
    /** تشخیص: probe سخت‌افزاری (مسیر tinymix، ابزارهای tiny/alsa، ALSA، HAL، SELinux). */
    @Volatile var lastHardwareProbe: String = ""
        private set
    /** تشخیص: بسته‌های صوتی دریافت‌شده روی J2 از S26 (میکروفون طرف مقابل). */
    @Volatile var uplinkRxPacketsFromPeer: Long = 0L
        private set
    /** تشخیص: دستگاهی که برای تزریق Uplink انتخاب شد. */
    @Volatile var uplinkAlsaDevice: Int = -1
        private set
    /** تشخیص: فریم‌های نوشته‌شده در AudioTrack روی J2 (مسیر Uplink). */
    @Volatile var uplinkPlayoutFramesWritten: Long = 0L
        private set
    /** تشخیص: آیا AudioTrack پخش روی J2 با موفقیت ساخته و play() شد؟ */
    @Volatile var uplinkPlayoutStarted: Boolean = false
        private set
    /** روی گوشی اول با Root صدای رسانه به Uplink می‌رود، پس ترک پخش باید Media باشد. */
    @Volatile private var hostUplinkMediaMode: Boolean = false
    /** روی گوشی اول با Root تزریق مستقیم به PCM تماس (ALSA) انجام می‌شود. */
    @Volatile private var hostUplinkAlsaMode: Boolean = false
    /** آیا گوشی اول (J2) دسترسی Root دارد؟ برای جلوگیری از مسیر بلوتوث (که باعث هنگ می‌شود). */
    @Volatile private var hostHasRoot: Boolean = false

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
        Companion.lastActiveRouter = this
        uplinkRxPacketsFromPeer = 0L
        uplinkPlayoutFramesWritten = 0L
        uplinkPlayoutStarted = false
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
        // حالت مسیر صوتی: auto | digital | acoustic
        val audioPathMode = try {
            context.getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
                .getString("audio_path_mode", "auto") ?: "auto"
        } catch (_: Exception) { "auto" }
        if (!isHostMode) {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        }

        // موتور حذف اکو فقط جایی ساخته می‌شود که میکروفون محلی ضبط می‌شود.
        // روی J2 با Root صدا از ضبط Downlink می‌آید، پس AEC لازم نیست.
        // استثنا: حالت آکوستیک (اسپیکر→میکروفون) نیاز به AEC قوی دارد تا feedback را کاهش دهد.
        if (!isHostMode || !hasRoot || audioPathMode == "acoustic") {
            createVoiceEngines()
        }

        if (isHostMode) {
            if (hasRoot) {
                hostHasRoot = true
                // بلوتوث روی J2 با تزریق مستقیم ALSA تداخل می‌کند و باعث هنگ/خاموشی می‌شود.
                try {
                    if (audioManager.isBluetoothScoOn) {
                        audioManager.stopBluetoothSco()
                        audioManager.isBluetoothScoOn = false
                    }
                } catch (_: Exception) {}
                setAudioRoute(ROUTE_EARPIECE)
                try {
                    prevHostVoiceVolume = audioManager.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
                    val maxV = audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL).coerceAtLeast(2)
                    audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, 2.coerceAtMost(maxV), 0)
                } catch (_: Exception) {}
                try { ensureTinyCapBinary() } catch (_: Exception) {}
                try { ensureTinyPlayBinary() } catch (_: Exception) {}
                // Samsung Exynos: HAL را از اتصال تماس آگاه کن تا مسیرهای صوتی تماس (VOICE_DOWNLINK و غیره) فعال شوند.
                try {
                    audioManager.mode = AudioManager.MODE_IN_CALL
                    audioManager.setParameters("l_call_ril_state_connected=true")
                } catch (_: Exception) {}
                try { audioManager.setParameters("g_call_state=1") } catch (_: Exception) {}
                // اگر حالت آکوستیک انتخاب شده، تزریق را کاملاً رد می‌کنیم.
                if (audioPathMode == "acoustic") {
                    hostUplinkAlsaMode = false
                    hostUplinkMediaMode = false
                    injectionStatus = "حالت آکوستیک: صدای S26 از بلندگوی J2 پخش می‌شود و میکروفون تماس آن را می‌شنود"
                } else {
                // اول کنترل‌های میکسر را امتحان می‌کنیم (AudioTrack + USAGE_MEDIA).
                // اگر هیچ کنترلی اعمال نشد، از ALSA PCM استفاده می‌کنیم؛ کارت/دستگاه از
                // /proc/asound/pcm خوانده می‌شود، نه از شمارهٔ ثابت.
                try { enableRootIncallInjection(true) } catch (_: Exception) {}
                if (rootAudioInjected) {
                    hostUplinkAlsaMode = false
                    hostUplinkMediaMode = true
                    injectionStatus = "تزریق Uplink: AudioTrack + میکسر (${appliedMixerControls.size} کنترل)"
                    try { startInjectionWatchdog() } catch (_: Exception) {}
                } else {
                    hostUplinkAlsaMode = true
                    hostUplinkMediaMode = false
                    injectionStatus = "تزریق Uplink: ALSA PCM (دستگاه از /proc/asound/pcm انتخاب می‌شود)"
                }
                }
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
            downlinkCapture = DownlinkCapture(
                context,
                onAcousticFallback = {
                    // حالت آکوستیک: اسپیکر را روشن می‌کنیم تا میکروفون صدای طرف مقابل را بگیرد.
                    try { audioManager.isSpeakerphoneOn = true } catch (_: Exception) {}
                    try { setAudioRoute(ROUTE_SPEAKER) } catch (_: Exception) {}
                },
                onState = { msg -> downlinkMode = msg },
                forcedMode = audioPathMode
            ).also { it.start() }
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
        try {
                if (enable) {
                    val tm = resolveTinyMixPath()
                    val raw = if (tm != null) (try { suExec("$tm") } catch (_: Exception) { "" }) else ""
                    lastTinymixListing = (if (raw.isNotBlank()) raw else "(tinymix در هیچ مسیری یافت نشد)") + "\n" + hardwareProbe()

                    if (tm == null) {
                        appliedMixerControls = emptyList()
                        rootAudioInjected = false
                        injectionStatus = "tinymix روی این گوشی یافت نشد. probe ارسال شد."
                        try {
                            android.util.Log.i("SamenAudio", "tinymix NOT FOUND on device")
                            android.util.Log.i("SamenAudio", lastHardwareProbe.take(2000))
                        } catch (_: Exception) {}
                        return
                    }

                    val discovered = discoverIncallRouteControls(raw)

                    val broadKnown = arrayOf(
                        "Incall_Music Audio Mixer MultiMedia1",
                        "Incall_Music Audio Mixer MultiMedia2",
                        "Incall_Music_2 Audio Mixer MultiMedia2",
                        "Voice Tx Mixer SLIM_0_TX_Voice",
                        "MultiMedia1 Mixer VOICE_UPLINK",
                        "MultiMedia2 Mixer VOICE_UPLINK",
                        "Incall_Music Audio Mixer MultiMedia3",
                        "Incall_Music Audio Mixer MultiMedia4",
                        "SLIM_0_TX Audio Mixer MultiMedia1",
                        "SLIM_0_TX Audio Mixer MultiMedia2",
                        "Voice_Tx Mixer MultiMedia1",
                        "Voice_Tx Mixer MultiMedia2",
                        "MultiMedia1 Mixer TX1",
                        "MultiMedia1 Mixer TX2",
                        "Voice Call Tx Mixer MultiMedia1",
                        "Voice Call Tx Mixer MultiMedia2"
                    )
                    val candidates = (discovered + FALLBACK_INCALL_CONTROLS.toList() + broadKnown.toList())
                        .map { it.trim() }.filter { it.isNotBlank() }.distinct()

                    val valuesToTry = listOf("1", "On", "Enabled", "on")
                    val applied = ArrayList<String>()
                    val failed = ArrayList<String>()
                    for (name in candidates) {
                        var ok = false
                        for (v in valuesToTry) {
                            if (setMixerValue(name, v)) { ok = true; break }
                        }
                        if (ok) applied.add(name) else failed.add(name)
                    }

                    appliedMixerControls = applied
                    rootAudioInjected = applied.isNotEmpty()
                    injectionStatus = if (rootAudioInjected)
                        "تزریق صوت به Uplink فعال (${applied.size} کنترل)"
                    else {
                        "کنترل میکسر Incall روی این گوشی پیدا نشد. " +
                            "candidate امتحان‌شده: ${candidates.size}. " +
                            "candidate اول: ${candidates.firstOrNull() ?: "-"}"
                    }

                    try {
                        android.util.Log.i("SamenAudio", "tinymix raw (first 2000): ${raw.take(2000)}")
                        android.util.Log.i("SamenAudio", "discovered=$discovered")
                        android.util.Log.i("SamenAudio", "applied=$applied")
                        android.util.Log.i("SamenAudio", "failed=${failed.take(10)}")
                    } catch (_: Exception) {}
                } else {
                    for (name in appliedMixerControls) setMixerValue(name, "0")
                    appliedMixerControls = emptyList()
                    rootAudioInjected = false
                    injectionStatus = "تزریق Uplink خاموش"
                }
            } catch (e: Exception) {
                injectionStatus = "خطا در تزریق Uplink: ${e.javaClass.simpleName}: ${e.message?.take(80)}"
            }
    }

    /** نام کنترل‌های میکسری که صدای رسانه را به مسیر ارسال تماس می‌برند. */
    private fun discoverIncallRouteControls(rawListing: String = ""): List<String> {
        val listing = if (rawListing.isNotBlank()) rawListing else try {
            val tm = resolveTinyMixPath()
            if (tm != null) suExec("$tm") else ""
        } catch (_: Exception) { "" }
        if (listing.isBlank()) return emptyList()
        val names = ArrayList<String>()
        for (line in listing.lineSequence()) {
            val quoted = Regex("\"([^\"]{3,80})\"").findAll(line).map { it.groupValues[1] }.toList()
            val candidates = if (quoted.isNotEmpty()) quoted else
                line.split(Regex("[\\t|]{1,}|\\s{2,}")).map { it.trim() }.filter { it.length in 3..80 }
            for (raw in candidates) {
                val name = raw.trim('"', ' ')
                val low = name.lowercase()
                val isIncall = low.contains("incall")
                val isUplink = low.contains("uplink")
                val isVoiceTx = low.contains("voice") && (low.contains("tx") || low.contains("uplink"))
                val isMultiMediaMixer = low.contains("multimedia") && low.contains("mixer")
                if (isIncall || isUplink || isVoiceTx || isMultiMediaMixer) {
                    names.add(name)
                }
            }
        }
        return names.distinct().take(16)
    }

    private fun setMixerValue(controlName: String, value: Any): Boolean {
        val tm = resolveTinyMixPath() ?: return false
        val safe = controlName.replace("\"", "")
        return try {
            val out = suExec("$tm \"$safe\" $value")
            val bad = out.contains("error", true) || out.contains("fail", true) || out.contains("not found", true) || out.contains("No such", true) || out.contains("FAIL", true)
            val good = out.contains("OK", true)
            good || (!bad && out.trim().isEmpty())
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

    /** استخراج باینری tinymix بسته‌بندی‌شده (assets) به مسیر قابل اجرا. */
    private fun ensureTinyMixBinary(): String? {
        val appBin = java.io.File(context.filesDir, "tinymix")
        try {
            // همیشه باینری جدید را از assets استخراج می‌کنیم تا نسخهٔ قدیمی (غیر-PIE) جایگزین شود.
            context.assets.open("tinymix").use { input ->
                java.io.FileOutputStream(appBin).use { output -> input.copyTo(output) }
            }
            appBin.setExecutable(true, false)
        } catch (_: Exception) {}
        try {
            if (appBin.exists()) {
                suExec("chmod 755 ${appBin.absolutePath}")
                suExec("cp ${appBin.absolutePath} /data/local/tmp/tinymix && chmod 755 /data/local/tmp/tinymix")
            }
        } catch (_: Exception) {}
        val candidates = ArrayList<String>()
        if (java.io.File("/data/local/tmp/tinymix").exists()) candidates.add("/data/local/tmp/tinymix")
        if (appBin.exists()) candidates.add(appBin.absolutePath)
        return candidates.firstOrNull()
    }

    /** استخراج باینری tinycap بسته‌بندی‌شده (assets) به مسیر قابل اجرا. */
    private fun ensureTinyCapBinary(): String? {
        val appBin = java.io.File(context.filesDir, "tinycap")
        try {
            context.assets.open("tinycap").use { input ->
                java.io.FileOutputStream(appBin).use { output -> input.copyTo(output) }
            }
            appBin.setExecutable(true, false)
        } catch (_: Exception) {}
        try {
            if (appBin.exists()) {
                suExec("chmod 755 ${appBin.absolutePath}")
                suExec("cp ${appBin.absolutePath} /data/local/tmp/tinycap && chmod 755 /data/local/tmp/tinycap")
            }
        } catch (_: Exception) {}
        val candidates = ArrayList<String>()
        if (java.io.File("/data/local/tmp/tinycap").exists()) candidates.add("/data/local/tmp/tinycap")
        if (appBin.exists()) candidates.add(appBin.absolutePath)
        return candidates.firstOrNull()
    }

    /** استخراج باینری tinyplay بسته‌بندی‌شده (assets) به مسیر قابل اجرا. */
    private fun ensureTinyPlayBinary(): String? {
        val appBin = java.io.File(context.filesDir, "tinyplay")
        try {
            context.assets.open("tinyplay").use { input ->
                java.io.FileOutputStream(appBin).use { output -> input.copyTo(output) }
            }
            appBin.setExecutable(true, false)
        } catch (_: Exception) {}
        try {
            if (appBin.exists()) {
                suExec("chmod 755 ${appBin.absolutePath}")
                suExec("cp ${appBin.absolutePath} /data/local/tmp/tinyplay && chmod 755 /data/local/tmp/tinyplay")
            }
        } catch (_: Exception) {}
        val candidates = ArrayList<String>()
        if (java.io.File("/data/local/tmp/tinyplay").exists()) candidates.add("/data/local/tmp/tinyplay")
        if (appBin.exists()) candidates.add(appBin.absolutePath)
        return candidates.firstOrNull()
    }

    /** جستجوی مسیر واقعی باینری tinymix روی دستگاه (PATH محدود su ممکن است آن را نبیند). */
    private fun resolveTinyMixPath(): String? {
        if (tinyMixResolved) return tinyMixPath
        try { ensureTinyMixBinary() } catch (_: Exception) {}
        tinyMixResolved = true
        // 1) PATH
        try {
            val out = suExec("command -v tinymix 2>&1").trim()
            if (out.isNotBlank() && !out.contains("not found", true) && !out.contains("No such", true)) {
                tinyMixPath = out.split("\n").firstOrNull { it.isNotBlank() }?.trim()
                if (!tinyMixPath.isNullOrBlank()) return tinyMixPath
            }
        } catch (_: Exception) {}
        // 2) مسیرهای شناخته‌شده
        val paths = listOf(
            "/system/bin/tinymix", "/system/xbin/tinymix", "/vendor/bin/tinymix", "/sbin/tinymix",
            "/data/local/tmp/tinymix", context.filesDir.absolutePath + "/tinymix", "/data/data/com.bridge.itell/files/tinymix"
        )
        for (p in paths) {
            try {
                val out = suExec("ls -l $p 2>&1").trim()
                if (!out.contains("No such file", true) && !out.contains("not found", true) && out.contains("tinymix")) {
                    tinyMixPath = p
                    return p
                }
            } catch (_: Exception) {}
        }
        // 3) جستجوی کامل
        try {
            val out = suExec("find / -name 'tinymix' 2>/dev/null").trim()
            val first = out.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
            if (!first.isNullOrBlank()) {
                tinyMixPath = first
                return first
            }
        } catch (_: Exception) {}
        tinyMixPath = null
        return null
    }

    /** جمع‌آوری اطلاعات سخت‌افزاری/نرم‌افزاری برای تشخیص (فقط-خواندن). */
    private fun hardwareProbe(): String {
        try { ensureTinyCapBinary() } catch (_: Exception) {}
        try { ensureTinyPlayBinary() } catch (_: Exception) {}
        val sb = StringBuilder()
        sb.appendLine("=== hardware probe ===")
        sb.appendLine("tinyMixPath=${tinyMixPath ?: "(null)"}")
        fun run(label: String, cmd: String) {
            try { sb.appendLine("$label: ${suExec(cmd).trim().replace("\n", " | ").take(1200)}") }
            catch (_: Exception) { sb.appendLine("$label: (خطا)") }
        }
        run("command -v tinymix", "command -v tinymix 2>&1")
        run("ls /system/bin tiny", "ls /system/bin 2>/dev/null | grep -i tiny")
        run("ls /system/xbin tiny", "ls /system/xbin 2>/dev/null | grep -i tiny")
        run("find tinymix", "find / -name 'tinymix' 2>/dev/null")
        run("find tiny*", "find / -name 'tiny*' -type f 2>/dev/null")
        run("amixer/tiny tools", "command -v amixer 2>&1; command -v tinyplay 2>&1; command -v tinycap 2>&1; command -v tinypcminfo 2>&1; ls /system/bin 2>/dev/null | grep -iE 'tiny|amixer|alsamixer'")
        run("asound cards", "cat /proc/asound/cards 2>&1")
        run("asound pcm", "cat /proc/asound/pcm 2>&1")
        run("/dev/snd", "ls -l /dev/snd 2>&1")
        run("HAL audio", "ls /system/lib/hw 2>/dev/null | grep -i audio")
        run("getenforce", "getenforce 2>&1")
        run("pm path", "pm path com.bridge.itell 2>&1")
        run("mixer_paths files", "find / -name 'mixer_paths*.xml' 2>/dev/null")
        run("mixer_paths voice", "grep -rl 'incall' /vendor/etc /system/etc 2>/dev/null")
        run("mixer_paths content (incall lines)", "grep -rni 'incall' /system/etc/mixer_paths.xml /vendor/etc/mixer_paths*.xml 2>/dev/null | head -100")
        run("mixer_paths all xml", "find / -name 'mixer_paths*.xml' 2>/dev/null")
        run("filtered tinymix", "(/data/local/tmp/tinymix 2>/dev/null || tinymix) | grep -iE 'voice|call|uplink|downlink|incall|multimedia|music|slim|aif|tx|rx|mixer'")
        run("tinycap probe (1s) dev2", "timeout 2 /data/local/tmp/tinycap -- -D 0 -d 2 -c 1 -r 16000 -b 16 -t 1 2>&1")
        run("tinycap probe (1s) dev0", "timeout 2 /data/local/tmp/tinycap /dev/stdout -D 0 -d 0 -c 1 -r 16000 -b 16 -p 320 -n 4 2>&1 | head -c 200")
        run("tinycap probe (1s) dev3", "timeout 2 /data/local/tmp/tinycap /dev/stdout -D 0 -d 3 -c 1 -r 16000 -b 16 -p 320 -n 4 2>&1 | head -c 200")
        // بررسی همهٔ دستگاه‌های PCM (0-10) برای ضبط و پخش
        for (d in 0..10) {
            run("tinycap dev$d", "timeout 1 /data/local/tmp/tinycap /dev/stdout -D 0 -d $d -c 1 -r 16000 -b 16 -p 320 -n 2 2>&1 | head -c 64 | xxd 2>/dev/null | head -2")
            run("tinyplay dev$d", "echo -n '' | timeout 1 /data/local/tmp/tinyplay - -D 0 -d $d -c 1 -r 16000 -b 16 2>&1 | head -c 120")
        }
        run("AudioRecord sources", "echo 'AudioRecord sources: 0..7 (see app-side probe)'")
        val s = sb.toString()
        lastHardwareProbe = s
        return s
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
        // روی گوشی اول با Root، مسیر بلوتوث ممنوع است (تداخل با ALSA → هنگ).
        val safeRoute = if (isHostMode && hostHasRoot && route == ROUTE_BLUETOOTH) ROUTE_EARPIECE else route
        val effectiveRoute = if (
            !isHostMode &&
            safeRoute == ROUTE_EARPIECE &&
            (System.currentTimeMillis() - bridgeStartTimeMs) < 1200L &&
            isBluetoothHeadsetConnected()
        ) {
            ROUTE_BLUETOOTH
        } else {
            safeRoute
        }
        if (isHostMode && hostHasRoot) {
            try {
                if (audioManager.isBluetoothScoOn) {
                    audioManager.stopBluetoothSco()
                    audioManager.isBluetoothScoOn = false
                }
            } catch (_: Exception) {}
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

    /** آیا هندزفری بلوتوث برای مکالمه وصل است؟ (برای انتخاب خودکار مسیر صدا) */
    fun hasBluetoothHeadset(): Boolean = isBluetoothHeadsetConnected()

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

    /**
     * وقتی رابط شبکه بعد از تماس/قطعی تغییر می‌کند، سوکت UDP صوتی را روی شبکهٔ
     * محلی جدید بازسازی می‌کند تا صدا دوباره جریان یابد.
     */
    private fun rebindSharedSocketIfNeeded() {
        val now = System.currentTimeMillis()
        if (now - lastRebindAttemptMs < 2000L) return
        lastRebindAttemptMs = now
        try {
            val fresh = DatagramSocket(null).apply {
                reuseAddress = true
                trafficClass = 0xB8
                receiveBufferSize = 16384
                sendBufferSize = 16384
                bind(InetSocketAddress(udpPort))
                soTimeout = 1000
            }
            try { LocalNetworkGuard.bindSocket(context, fresh, initialRemoteIp) } catch (_: Exception) {}
            val old = sharedSocket
            sharedSocket = fresh
            try { old?.close() } catch (_: Exception) {}
            linkStateLabel = "سوکت صوتی پس از تغییر شبکه بازسازی شد"
        } catch (_: Exception) {
            // اگر بستن/بازسازی نشد، تلاش بعدی در چرخهٔ بعدی انجام می‌شود.
        }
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
                // تکرار بسته برای جبران گم‌شدن در شبکه (FEC ساده).
                sharedSocket?.send(DatagramPacket(packetBuf, packetBuf.size, target, learnedRemotePort))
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

                CallRecorder.writeUplink(pcmFrame)

                try {
                    sharedSocket?.send(DatagramPacket(packetBuf, packetBuf.size, targetAddr, learnedRemotePort))
                    txPacketsCount++
                    // تکرار بسته برای جبران گم‌شدن در شبکه (FEC ساده).
                    sharedSocket?.send(DatagramPacket(packetBuf, packetBuf.size, targetAddr, learnedRemotePort))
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
        var nextExpectedSinceMs = System.currentTimeMillis()
        var lastRxWallTime = System.currentTimeMillis()
        var jitterMs = 0.0

        while (isStreaming) {
            try {
                sharedSocket?.receive(packet) ?: break
            } catch (_: java.net.SocketTimeoutException) {
                // اگر چند ثانیه هیچ بسته‌ای نرسید، ممکن است رابط شبکه بعد از
                // تماس دوباره تغییر کرده باشد. تلاش برای بازسازی سوکت صوتی.
                if (System.currentTimeMillis() - lastRxWallMs > 2500L) {
                    rebindSharedSocketIfNeeded()
                    pending.clear()
                    haveAnchor = false
                }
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
            uplinkRxPacketsFromPeer++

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

            CallRecorder.writeDownlink(payload)

            val rms = computeFrameRms(payload, 0, FRAME_BYTES)
            downlinkEnergyRms = rms
            if (rms > 150) lastDownlinkSpeechMs = now

            if (!haveAnchor) {
                nextExpected = seq
                haveAnchor = true
                nextExpectedSinceMs = now
            }

            val diff = seq - nextExpected
            when {
                diff in 0..64 -> pending[seq] = payload
                diff > 64 -> {
                    // جهش بزرگ (اتصال دوباره یا شماره‌گذاری از نو) → همگام‌سازی مجدد
                    pending.clear()
                    nextExpected = seq
                    nextExpectedSinceMs = now
                    pending[seq] = payload
                }
                // بستهٔ تکراری (ارسال دوباره برای جبران گم‌شدن): نادیده گرفته می‌شود،
                // نه شمرده به‌عنوان گم‌شده.
                diff in -4..-1 -> {}
                else -> lostPacketsCount++
            }

            // محدود کردن اندازهٔ بافر pending برای جلوگیری از رشد نامحدود حافظه
            // در شرایط ازدحام/ازدست‌رفتن شدید.
            if (pending.size > 100) {
                pending.clear()
                nextExpected = seq
                nextExpectedSinceMs = now
                pending[seq] = payload
            }

            // جبران گم‌شدن بسته: اگر بستهٔ مورد انتظار نرسیده اما بسته‌های بعدی
            // در بافر موجودند و مدتی از مهلت رسیدنش گذشته، آن را گم‌شده حساب
            // کرده و از رویش می‌گذریم تا پخش متوقف نشود. (پیش از این بندبازی
            // باعث می‌شد با یک بستهٔ گم‌شده، کل جریان صدا متوقف شود.)
            var skipGuard = 0
            while (pending.isNotEmpty() && !pending.containsKey(nextExpected) && skipGuard < 8) {
                val minKey = pending.keys.minOrNull() ?: break
                if (minKey <= nextExpected) break
                if (minKey - nextExpected > 64) break
                if (now - nextExpectedSinceMs < 40L) break
                lostPacketsCount++
                nextExpected++
                nextExpectedSinceMs = now
                skipGuard++
            }

            while (pending.isNotEmpty()) {
                val frame = pending.remove(nextExpected) ?: break
                if (!playbackQueue.offer(frame)) {
                    playbackQueue.poll()
                    playbackQueue.offer(frame)
                    lostPacketsCount++
                }
                nextExpected++
                nextExpectedSinceMs = System.currentTimeMillis()
            }
        }
    }

    private fun playoutLoopAlsa() {
        var proc: Process? = null
        try {
            val tp = ensureTinyPlayBinary() ?: run { injectionStatus = "tinyplay باینری یافت نشد"; return }
            // مسیر Uplink: ترتیب دستگاه‌ها از /proc/asound/pcm خوانده می‌شود تا
            // دستگاه «تماس/Voice» قبل از دستگاه‌های dummy/bluetooth امتحان شود.
            // در نسخهٔ قبل ترتیب ثابت (8,0,1,2…) بود و روی J2 اولین دستگاهی که
            // زنده می‌ماند یک دستگاه بی‌مصرف بود؛ صدا هرگز به مودم نمی‌رسید.
            // اکنون فقط باز ماندن پروسه معیار نیست: باید داده را بپذیرد و خطا ندهد.
            val triedResults = ArrayList<String>()
            var chosenCard = 0
            var chosenDev = -1
            var chosenRate = SAMPLE_RATE
            var writeError = false
            outer@ for ((card, dev) in rankedPcmPlaybackDevices()) {
                for (rate in listOf(SAMPLE_RATE, 8000)) {
                    var p: Process? = null
                    try {
                        val cmd = "$tp - -D $card -d $dev -c 1 -r $rate -b 16"
                        p = ProcessBuilder("su", "-c", cmd).start()
                        writeError = false
                        val captured = p
                        thread(name = "SamenAlsaProbeErr", isDaemon = true) {
                            try {
                                val reader = java.io.BufferedReader(java.io.InputStreamReader(captured.errorStream))
                                var line = reader.readLine()
                                while (line != null) {
                                    if (line.contains("error", true) || line.contains("fail", true) ||
                                        line.contains("Unable", true) || line.contains("busy", true)) {
                                        writeError = true
                                        android.util.Log.w("SamenAudio", "era tinyplay dev$dev: $line")
                                    }
                                    line = reader.readLine()
                                }
                            } catch (_: Exception) {}
                        }
                        val probeBuf = ByteArray(FRAME_BYTES * 5)
                        var writeOk = true
                        try {
                            p.outputStream.write(probeBuf)
                            p.outputStream.flush()
                        } catch (_: Exception) { writeOk = false }
                        Thread.sleep(250)
                        val alive = try { p.exitValue(); false } catch (_: IllegalThreadStateException) { true }
                        if (alive && writeOk && !writeError) {
                            chosenCard = card
                            chosenDev = dev
                            chosenRate = rate
                            proc = p
                            triedResults.add("hw:$card,$dev@$rate=USABLE")
                            break@outer
                        }
                        triedResults.add(
                            "hw:$card,$dev@$rate=" + when {
                                !alive -> "EXITED"
                                !writeOk -> "WRITE_FAIL"
                                else -> "BUSY"
                            }
                        )
                        try { p.destroy() } catch (_: Exception) {}
                    } catch (e: Exception) {
                        triedResults.add("dev$dev@$rate=ERR:${e.javaClass.simpleName}")
                        try { p?.destroy() } catch (_: Exception) {}
                    }
                }
            }
            if (proc == null || chosenDev < 0) {
                injectionStatus = "شکست Uplink (ALSA): هیچ دستگاه PCM تزریق را نپذیرفت. tried=${triedResults.joinToString(",")}"
                android.util.Log.w("SamenAudio", injectionStatus)
                return
            }
            uplinkAlsaDevice = chosenDev
            injectionStatus = "تزریق Uplink: ALSA PCM (hw:$chosenCard,$chosenDev @ ${chosenRate}Hz) [tried=${triedResults.joinToString(",")}]"
            val out = proc!!.outputStream
            // نگهبان گرفتگی: اگر نوشتن روی دستگاه قفل شود (نه خطا بدهد)، پروسه را
            // می‌بندیم تا نخ اصلی در write گیر نکند. این حالت روی J2 دیده شد:
            // uplinkPlayoutFramesWritten فقط ۱۰ مانده بود در حالی که ۲۴۲۸ بسته رسیده بود.
            val lastWriteAt = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
            var stalled = false
            thread(name = "SamenAlsaStallWatch", isDaemon = true) {
                while (isStreaming) {
                    try { Thread.sleep(500) } catch (_: Exception) { break }
                    if (System.currentTimeMillis() - lastWriteAt.get() > 2500L) {
                        stalled = true
                        injectionStatus = "تزریق Uplink متوقف شد: دستگاه ALSA داده را مصرف نمی‌کند (hw:$chosenCard,$chosenDev)"
                        try { proc?.destroy() } catch (_: Exception) {}
                        break
                    }
                }
            }
            uplinkPlayoutStarted = true
            val silence = ByteArray(if (chosenRate == SAMPLE_RATE) FRAME_BYTES else FRAME_BYTES / 2)
            var lastFrame: ByteArray? = null
            var plcCount = 0
            var primed = false
            var consecutiveErrors = 0
            while (isStreaming) {
                if (!primed) {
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
                    // اگر دستگاه فقط ۸ کیلوهرتز قبول کند، نرخ را نصف می‌کنیم؛
                    // فرستادن 16k به دستگاه 8k صدای تند و ناخوانا می‌دهد.
                    val payload = if (chosenRate == SAMPLE_RATE) frame else downsample2(frame)
                    try {
                        out.write(payload); out.flush()
                        lastWriteAt.set(System.currentTimeMillis())
                        consecutiveErrors = 0
                    } catch (e: Exception) {
                        consecutiveErrors++
                        android.util.Log.w("SamenAudio", "tinyplay write fail: ${e.javaClass.simpleName}: ${e.message}")
                        if (consecutiveErrors > 5) break
                        continue
                    }
                    uplinkPlayoutFramesWritten++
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
                        try { out.write(faded); out.flush() } catch (_: Exception) { break }
                        if (plcCount >= 4) lastFrame = null
                    } else {
                        try { out.write(silence); out.flush() } catch (_: Exception) { break }
                    }
                    lostPacketsCount++
                }
            }
        } catch (_: Exception) {
        } finally {
            try { proc?.outputStream?.close() } catch (_: Exception) {}
            try { proc?.destroy() } catch (_: Exception) {}
        }
    }

    /** تبدیل فریم 16 کیلوهرتز به ۸ کیلوهرتز (میانگین هر دو نمونه). */
    private fun downsample2(frame: ByteArray): ByteArray {
        val n = frame.size / 4
        val outBuf = ByteArray(n * 2)
        var i = 0
        var o = 0
        while (i + 3 < frame.size && o + 1 < outBuf.size) {
            val a = ((frame[i + 1].toInt() shl 8) or (frame[i].toInt() and 0xFF)).toShort().toInt()
            val b = ((frame[i + 3].toInt() shl 8) or (frame[i + 2].toInt() and 0xFF)).toShort().toInt()
            val s = (a + b) / 2
            outBuf[o] = (s and 0xFF).toByte()
            outBuf[o + 1] = ((s shr 8) and 0xFF).toByte()
            i += 4
            o += 2
        }
        return outBuf
    }

    /**
     * کارت/دستگاه‌های PCM پخش از /proc/asound/pcm، مرتب‌شده بر اساس احتمال مسیر تماس.
     * شمارهٔ کارت و دستگاه هر دو از خود دستگاه خوانده می‌شود؛ هیچ شماره‌ای حدس زده نمی‌شود.
     * نام دستگاه واقعیت را می‌گوید: dummy/bluetooth مصرف نمی‌شوند؛ voice/call/modem اول.
     * روی J2 (Exynos 3475) یک کارت و یک خط I2S وجود دارد، پس همهٔ PCMها روی کارت ۰ هستند.
     */
    private fun rankedPcmPlaybackDevices(): List<Pair<Int, Int>> {
        val ranked = ArrayList<Triple<Int, Int, Int>>()
        try {
            val txt = try {
                java.io.File("/proc/asound/pcm").readText()
            } catch (_: Throwable) {
                suExec("cat /proc/asound/pcm")
            }
            for (line in txt.lineSequence()) {
                val m = Regex("^(\\d+)-(\\d+):\\s*(.*)$").find(line.trim()) ?: continue
                val card = m.groupValues[1].toIntOrNull() ?: continue
                val dev = m.groupValues[2].toIntOrNull() ?: continue
                val rest = m.groupValues[3].lowercase()
                if (!rest.contains("playback")) continue
                val score = when {
                    rest.contains("dummy") || rest.contains("bluetooth") || rest.contains(" bt") -> 90
                    rest.contains("voice") || rest.contains("call") || rest.contains("modem") -> 0
                    rest.contains("aif2") -> 5
                    else -> 20
                }
                ranked += Triple(card, dev, score)
            }
        } catch (_: Throwable) {}
        val explicit = ranked.sortedBy { it.third }.map { it.first to it.second }
        if (explicit.isNotEmpty()) return explicit
        // فقط وقتی /proc/asound/pcm خوانده نشد: کارت ۰، دستگاه‌های ۰..۴
        return (0..4).map { 0 to it }
    }

    private fun playoutLoop() {
        if (hostUplinkAlsaMode) {
            playoutLoopAlsa()
            return
        }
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
            uplinkPlayoutStarted = true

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
                    uplinkPlayoutFramesWritten++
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

    fun audioDiagnosticSnapshot(): String {
        return buildString {
            appendLine("=== Samen Pro Audio Diagnostic ===")
            appendLine("isHostMode=$isHostMode")
            appendLine("hasRoot-cached check done at start")
            appendLine("hostUplinkMediaMode=$hostUplinkMediaMode")
            appendLine("rootAudioInjected=$rootAudioInjected")
            appendLine("injectionStatus=$injectionStatus")
            appendLine("appliedMixerControls=$appliedMixerControls")
            appendLine("uplinkRxPacketsFromPeer=$uplinkRxPacketsFromPeer")
            appendLine("uplinkPlayoutFramesWritten=$uplinkPlayoutFramesWritten")
            appendLine("uplinkPlayoutStarted=$uplinkPlayoutStarted")
            appendLine("downlinkMode=$downlinkMode")
            appendLine("downlinkCaptureMode=${downlinkCapture?.captureMode}")
            appendLine("downlinkHelperDiagnostic=${downlinkCapture?.lastHelperDiagnostic}")
            appendLine("downlinkCandidateResults=${downlinkCapture?.lastCandidateResults}")
            appendLine("downlinkFullCommand=${downlinkCapture?.lastFullCommand}")
            appendLine("downlinkProbePeak=${downlinkCapture?.lastProbePeak}")
            appendLine("learnedRemoteAddress=${learnedRemoteAddress?.hostAddress}")
            appendLine("learnedRemotePort=$learnedRemotePort")
            appendLine("initialRemoteIp=$initialRemoteIp")
            appendLine("rxPacketsCount=$rxPacketsCount")
            appendLine("lostPacketsCount=$lostPacketsCount")
            appendLine("--- tinymix listing (first 3000) ---")
            appendLine(lastTinymixListing.take(3000))
            appendLine("--- hardware probe (first 3000) ---")
            appendLine(lastHardwareProbe.take(3000))
        }
    }

    fun stopCallBridge() {
        isStreaming = false
        uplinkPlayoutStarted = false
        if (Companion.lastActiveRouter === this) Companion.lastActiveRouter = null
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
            try { enableRootIncallInjection(false) } catch (_: Exception) {}
        }
        rootAudioInjected = false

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
