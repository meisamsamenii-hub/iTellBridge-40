package com.bridge.itell

import android.annotation.SuppressLint
import android.app.*
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.net.wifi.WifiManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.content.ContextCompat
import android.os.Build
import android.os.IBinder
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

class ClientBridgeService : Service() {

    private val aesKey = "12345678901234567890123456789012".toByteArray()
    private var clientSocket: Socket? = null
    private var btSocket: BluetoothSocket? = null
    private var clientWriter: PrintWriter? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var ringtonePlayer: MediaPlayer? = null
    private var fallbackRingtone: android.media.Ringtone? = null
    private var ringRestoreVolume = -1
    private var callVibrator: Vibrator? = null
    private var serviceAudioFocusReq: android.media.AudioFocusRequest? = null
    @Volatile private var hasPendingIncomingCall = false
    @Volatile private var pendingIncomingNumber = ""
    @Volatile private var ringtoneSilencedForCall = false
    private var wifiLock: WifiManager.WifiLock? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var outgoingSmsObserver: ContentObserver? = null
    private var lastObservedOutgoingId: Long = -1L
    private val forwardedOutgoingIds = HashSet<Long>()
    private var lastForwardedOutKey: String = ""
    private var lastForwardedOutTime: Long = 0L
    @Volatile private var loopRunning = false
    @Volatile private var decryptFailCount = 0
    @Volatile private var connecting = false
    @Volatile private var preferIpSwitch = false
    private var vpnCallback: ConnectivityManager.NetworkCallback? = null
    private val bgDiscovery = DiscoveryManager()

    companion object {
        const val ACTION_CONNECT = "com.bridge.itell.ACTION_CONNECT"
        const val ACTION_CONNECT_BT = "com.bridge.itell.ACTION_CONNECT_BT"
        const val ACTION_AUTO_CONNECT = "com.bridge.itell.ACTION_AUTO_CONNECT"
        const val ACTION_DISCONNECT = "com.bridge.itell.ACTION_DISCONNECT"
        const val ACTION_SET_AUTO_SWITCH = "com.bridge.itell.ACTION_SET_AUTO_SWITCH"
        const val EXTRA_HOST_IP = "extra_host_ip"
        const val EXTRA_BT_MAC = "extra_bt_mac"
        const val EXTRA_AUTO_SWITCH = "extra_auto_switch"
        const val EXTRA_INCOMING_CALL_NUMBER = "extra_incoming_call_number"

        @Volatile var isRunning = false
        @Volatile var isConnected = false
        @Volatile var connectedHostIp = ""
        @Volatile var targetHostIp = ""
        @Volatile var targetBtMac = ""
        @Volatile var connectionMode = "AUTO"
        @Volatile var activeTransport = "NONE"
        @Volatile var autoSwitchEnabled = true
        @Volatile var userManuallyDisconnected = false

        private var instance: ClientBridgeService? = null
        var onEventReceived: ((JSONObject) -> Unit)? = null
        var onStateChanged: ((Boolean, String) -> Unit)? = null
        var onLog: ((String) -> Unit)? = null

        fun sendEncrypted(plainJson: String) {
            instance?.sendEncryptedInternal(plainJson)
        }

        fun sendCommand(plainJson: String) {
            sendEncrypted(plainJson)
        }

        fun stopRingtone() {
            instance?.stopRingtoneInternal()
        }

        /**
         * فقط زنگ و لرزش تماس ورودی را خاموش می‌کند. تماس رد نمی‌شود،
         * میکروفون و صدای مکالمه تغییر نمی‌کنند و تنظیمات صدای گوشی دست‌نخورده می‌ماند.
         */
        fun silenceRingtone() {
            instance?.silenceRingtoneInternal()
        }

        fun getTotalUnreadSms(context: Context): Int {
            val all = context.getSharedPreferences("itell_unread_v4", Context.MODE_PRIVATE).all
            var total = 0
            for (v in all.values) {
                if (v is Int && v > 0) total += v
            }
            return total
        }

        fun getMissedCallsCount(context: Context): Int {
            return context.getSharedPreferences("itell_missed_v4", Context.MODE_PRIVATE).getInt("count", 0)
        }

        fun clearMissedCalls(context: Context) {
            context.getSharedPreferences("itell_missed_v4", Context.MODE_PRIVATE).edit().putInt("count", 0).apply()
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(302)
            updateAppIconBadge(context)
        }

        fun updateAppIconBadge(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val unreadSms = getTotalUnreadSms(context)
            val missedCalls = getMissedCallsCount(context)
            if (unreadSms <= 0) {
                nm.cancel(200)
                nm.cancel(201)
                for (id in 2000..2705) {
                    try { nm.cancel(id) } catch (_: Exception) {}
                }
            } else {
                try {
                    val openIntent = Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        putExtra("OPEN_TAB_INDEX", 2)
                    }
                    val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    } else {
                        PendingIntent.FLAG_UPDATE_CURRENT
                    }
                    val openPi = PendingIntent.getActivity(context, 200, openIntent, piFlags)
                    val summaryNotif = NotificationCompat.Builder(context, "sms_channel_v2")
                        .setSmallIcon(android.R.drawable.sym_action_chat)
                        .setContentTitle("پیامک‌های خوانده‌نشده ($unreadSms)")
                        .setContentText("شما $unreadSms پیامک خوانده‌نشده دارید")
                        .setNumber(unreadSms)
                        .setSilent(true)
                        .setOnlyAlertOnce(true)
                        .setGroup("samen_sms_group")
                        .setGroupSummary(true)
                        .setContentIntent(openPi)
                        .build()
                    nm.notify(200, summaryNotif)
                } catch (_: Exception) {}
            }
            if (missedCalls <= 0) {
                nm.cancel(302)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        CrashLogger.install(this)
        instance = this
        isRunning = true
        createNotificationChannels()
        acquireLocks()
        val prefs = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
        autoSwitchEnabled = prefs.getBoolean("auto_switch_enabled", true)
        targetHostIp = prefs.getString("host_ip", "") ?: ""
        targetBtMac = prefs.getString("bt_mac", "") ?: ""
        startBackgroundHostDiscovery()
        startWifiUpgradeMonitor()
        startVpnMonitor()
        registerOutgoingSmsInterceptor()
        ConnectionManager.onLog = { m -> onLog?.invoke("CM: $m") }
        ConnectionManager.setPingSender { sendEncryptedInternal(JSONObject().put("type", "CMD_PING").toString()) }
        ConnectionManager.setHeartbeatFailedHandler { onLog?.invoke("CM heartbeat failed -> disconnectSocket"); disconnectSocket() }
        // بدون این اتصال‌دهنده، پس از قطع شدن هیچ تلاشی برای برگشت انجام نمی‌شد.
        ConnectionManager.setReconnectAttempter {
            if (!isRunning || userManuallyDisconnected) {
                ConnectionManager.cancelReconnect()
                return@setReconnectAttempter
            }
            thread(name = "SamenReconnect") {
                onLog?.invoke("تلاش اتصال مجدد (IP=${targetHostIp.ifBlank { "—" }}) • ${localNetSummary()}")
                val ipOk = targetHostIp.isNotBlank() && try { connectOnce(targetHostIp) } catch (_: Exception) { false }
                if (!ipOk) {
                    if (targetBtMac.isNotBlank() && !CallNetworkGuard.callActive) {
                        try { connectOnceBluetooth(targetBtMac) } catch (_: Exception) {}
                    }
                    if (!isConnected) ConnectionManager.onReconnectFailure()
                }
            }
        }
    }

    private fun startBackgroundHostDiscovery() {
        bgDiscovery.startClientDiscovery(this) { host ->
            if (HostBridgeService.isRunning && host.ip == HostBridgeService.getLocalIpAddress()) {
                return@startClientDiscovery
            }
            if (host.ip.isBlank()) return@startClientDiscovery
            val prevIp = targetHostIp
            targetHostIp = host.ip
            if (prevIp != host.ip) {
                getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit()
                    .putString("host_ip", host.ip).apply()
            }
            // اگر الان روی بلوتوث هستیم و وای‌فای/هات‌اسپات گوشی اول پیدا شد، خودکار به وای‌فای سوئیچ کن
            if (autoSwitchEnabled && !userManuallyDisconnected && isConnected && activeTransport == "BT") {
                // اتصال فعال نباید قطع شود؛ فقط IP را برای اتصال بعدی ذخیره می‌کنیم.
                targetHostIp = host.ip
                getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit()
                    .putString("host_ip", host.ip).apply()
                onLog?.invoke("وای‌فای/هات‌اسپات گوشی اول (${host.ip}) پیدا شد ← برای اتصال بعدی ذخیره شد (اتصال فعلی حفظ می‌شود)")
            }
        }
    }

    private fun startWifiUpgradeMonitor() {
        thread(name = "SamenWifiUpgradeProbe") {
            while (isRunning) {
                try {
                    Thread.sleep(4000L)
                    if (!isRunning || userManuallyDisconnected || !autoSwitchEnabled) continue
                    if (isConnected && activeTransport == "BT") {
                        val wifiNet = DiscoveryManager.findWifiNetwork(this)
                        if (wifiNet != null) {
                            val probeIps = buildCandidateIps(targetHostIp)
                            for (ip in probeIps) {
                                try {
                                    val testSock = openBoundWifiSocket(ip, 8888, 900)
                                    testSock.close()
                                    targetHostIp = ip
                                    getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit()
                                        .putString("host_ip", ip).apply()
                                    targetHostIp = ip
                                    getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit()
                                        .putString("host_ip", ip).apply()
                                    onLog?.invoke("شبکه وای‌فای/هات‌اسپات ($ip) در دسترس شد ← برای اتصال بعدی ذخیره شد (اتصال فعلی حفظ می‌شود)")
                                    break
                                } catch (_: Exception) {}
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireLocks() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "iTellBridge::ClientWakeLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
        }
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "iTellBridge::ClientWifiLock").apply {
                setReferenceCounted(false)
                acquire()
            }
            multicastLock = wm.createMulticastLock("iTellBridge::ClientMulticastLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        CrashLogger.lastServiceState = "ClientBridgeService running"
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    102,
                    buildForegroundNotification("در حال اتصال به گوشی میزبان..."),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(102, buildForegroundNotification("در حال اتصال به گوشی میزبان..."))
            }
        } catch (_: Exception) {
            try {
                startForeground(102, buildForegroundNotification("در حال اتصال به گوشی میزبان..."))
            } catch (_: Exception) {
            }
        }

        when (intent?.action) {
            ACTION_SET_AUTO_SWITCH -> {
                autoSwitchEnabled = intent.getBooleanExtra(EXTRA_AUTO_SWITCH, true)
                getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit()
                    .putBoolean("auto_switch_enabled", autoSwitchEnabled).apply()
                onLog?.invoke(if (autoSwitchEnabled) "سوئیچ هوشمند وای‌فای ↔ بلوتوث فعال شد" else "سوئیچ هوشمند غیرفعال شد")
            }
            ACTION_DISCONNECT -> {
                userManuallyDisconnected = true
                disconnectSocket()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CONNECT -> {
                val ip = intent.getStringExtra(EXTRA_HOST_IP)?.trim() ?: ""
                if (ip.isNotBlank()) {
                    userManuallyDisconnected = false
                    connectionMode = "IP"
                    targetHostIp = ip
                    getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit()
                        .putString("conn_mode", "IP")
                        .putString("host_ip", ip).apply()
                    disconnectSocket()
                    startConnectionLoop()
                }
            }
            ACTION_CONNECT_BT -> {
                val mac = intent.getStringExtra(EXTRA_BT_MAC)?.trim() ?: ""
                if (mac.isNotBlank()) {
                    userManuallyDisconnected = false
                    connectionMode = "BT"
                    targetBtMac = mac
                    getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit()
                        .putString("conn_mode", "BT")
                        .putString("bt_mac", mac).apply()
                    disconnectSocket()
                    startConnectionLoop()
                }
            }
            ACTION_AUTO_CONNECT, null -> {
                val prefs = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
                connectionMode = prefs.getString("conn_mode", "AUTO") ?: "AUTO"
                targetHostIp = prefs.getString("host_ip", "") ?: ""
                targetBtMac = prefs.getString("bt_mac", "") ?: ""
                if (!userManuallyDisconnected) {
                    startConnectionLoop()
                }
            }
        }
        return START_STICKY
    }

    private fun buildCandidateBtMacs(): List<String> {
        val list = LinkedHashSet<String>()
        if (targetBtMac.isNotBlank()) list.add(targetBtMac)
        for (dev in BluetoothBridgeHelper.getPairedDevices(this)) {
            if (dev.address.isNotBlank()) list.add(dev.address)
        }
        return list.toList()
    }

    private fun startConnectionLoop() {
        if (loopRunning) return
        loopRunning = true
        thread(name = "SamenSmartConnLoop") {
            while (loopRunning && !userManuallyDisconnected) {
                if (!isConnected) {
                    if (autoSwitchEnabled || connectionMode == "AUTO") {
                        preferIpSwitch = false
                        val wifiConnected = connectOnce(targetHostIp, 1800)
                        if (!wifiConnected && !userManuallyDisconnected && !preferIpSwitch) {
                            // در طول تماس، سوییچ به بلوتوث باعث قطع/پرش صدا می‌شود؛ فقط وای‌فای را تلاش می‌کنیم.
                            if (!CallNetworkGuard.callActive) {
                                for (mac in buildCandidateBtMacs()) {
                                    if (isConnected || userManuallyDisconnected || preferIpSwitch) break
                                    connectOnceBluetooth(mac)
                                }
                            }
                        }
                    } else if (connectionMode == "BT") {
                        for (mac in buildCandidateBtMacs()) {
                            if (isConnected || userManuallyDisconnected) break
                            connectOnceBluetooth(mac)
                        }
                    } else {
                        connectOnce(targetHostIp, 3000)
                    }
                }
                try {
                    val sleepMs = if (CallNetworkGuard.callActive) {
                        if (preferIpSwitch) 150 else 250
                    } else if (preferIpSwitch) {
                        400
                    } else {
                        2500
                    }
                    Thread.sleep(sleepMs.toLong())
                } catch (_: Exception) {
                }
            }
            loopRunning = false
            bgDiscovery.stopClientDiscovery()
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectOnceBluetooth(btMac: String) {
        if (btMac.isBlank()) return
        // وای‌فای فعال است: اجازهٔ تخریب آن برای تلاش بلوتوث خودکار داده نمی‌شود.
        if (isConnected && activeTransport == "IP" && connectionMode != "BT") {
            onLog?.invoke("BT تلاش نادیده گرفته شد: وای‌فای فعال است")
            return
        }
        if (isConnected && activeTransport == "BLUETOOTH") return
        if (connecting) return
        connecting = true
        try {
            disconnectSocket()
            val adapter = BluetoothBridgeHelper.getAdapter(this) ?: return
            if (!adapter.isEnabled) return
            val device = adapter.getRemoteDevice(btMac)
            val sock = device.createRfcommSocketToServiceRecord(BluetoothBridgeHelper.APP_UUID)
            sock.connect()

            btSocket = sock
            clientWriter = PrintWriter(sock.outputStream, true)
            isConnected = true
            activeTransport = "BT"
            ConnectionManager.onConnected(ConnectionManager.Endpoint(btMac = connectedHostIp.removePrefix("BT:")), ConnectionManager.TransportType.BLUETOOTH)
            connectedHostIp = "BT:$btMac"

            updateForegroundNotification("متصل از طریق بلوتوث مستقیم (وای‌فای آزاد)")
            onStateChanged?.invoke(true, "بلوتوث مستقیم")
            onLog?.invoke("اتصال بلوتوث مستقیم به $btMac برقرار شد")
            bgDiscovery.stopClientDiscovery()

            sendEncryptedInternal(JSONObject().put("type", "CMD_PING").toString())
            sendEncryptedInternal(JSONObject().put("type", "CMD_SYNC_SMS").toString())
            sendEncryptedInternal(JSONObject().put("type", "CMD_SYNC_CALLLOG").toString())
            sendBtHeadsetModeToHost()

            val reader = BufferedReader(InputStreamReader(sock.inputStream))
            while (true) {
                val line = try {
                    reader.readLine()
                } catch (e: java.net.SocketTimeoutException) {
                    ConnectionManager.onPongReceived()
                    onLog?.invoke("read timeout (kept alive)")
                    continue
                } catch (e: Exception) {
                    onLog?.invoke("read ended: ${e.javaClass.simpleName}: ${e.message}")
                    null
                }
                if (line == null) {
                    onLog?.invoke("socket EOF (remote closed)")
                    break
                }
                try {
                    val plain = CryptoHelper.decrypt(line, aesKey)
                    val json = JSONObject(plain)
                    decryptFailCount = 0
                    ConnectionManager.onPongReceived()
                    handleBackgroundEvent(json)
                    onEventReceived?.invoke(json)
                } catch (e: Exception) {
                    decryptFailCount++
                    onLog?.invoke(
                        "handle error: ${e.javaClass.simpleName} • طول=${line.length}" +
                            " • شروع=${line.take(10)} • کلید ما=${CryptoHelper.keyId(aesKey)}"
                    )
                    if (decryptFailCount == 3) {
                        onLog?.invoke(
                            "پیام‌های گوشی اول رمزگشایی نمی‌شود → کلید رمز یا نسخهٔ دو برنامه یکی نیست. " +
                                "هر دو گوشی باید همین نسخه را داشته باشند."
                        )
                    }
                }
            }
        } catch (_: Exception) {
            onLog?.invoke("تلاش مجدد برای اتصال بلوتوث مستقیم...")
        } finally {
            connecting = false
            val wasConnected = isConnected
            val switchingToWifi = preferIpSwitch
            isConnected = false
            activeTransport = "NONE"
            ConnectionManager.onDisconnected()
            disconnectSocket()
            if (!userManuallyDisconnected && !switchingToWifi) {
                updateForegroundNotification("بلوتوث قطع شد • تلاش خودکار برای اتصال مجدد...")
                onStateChanged?.invoke(false, "بلوتوث")
                if (wasConnected) {
                    showSimpleAlert(401, "قطع ارتباط بلوتوث", "در حال تلاش خودکار برای اتصال مجدد...", "alert_channel", null)
                }
            }
            if (!userManuallyDisconnected) {
                startBackgroundHostDiscovery()
            }
        }
    }

    private fun getWifiGatewayIp(): String {
        return try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val gw = wm.dhcpInfo?.gateway ?: 0
            if (gw != 0) {
                "${gw and 0xFF}.${gw shr 8 and 0xFF}.${gw shr 16 and 0xFF}.${gw shr 24 and 0xFF}"
            } else {
                "192.168.43.1"
            }
        } catch (_: Exception) {
            "192.168.43.1"
        }
    }

    /**
     * خلاصهٔ شبکهٔ این گوشی برای عیب‌یابی اتصال: IP خودش، نام شبکه و گیت‌وی.
     * اگر IP و گیت‌وی خالی باشند، گوشی به هات‌اسپات گوشی اول وصل نیست.
     */
    private fun localNetSummary(): String {
        val ownIp = try {
            var found = ""
            val interfaces = java.net.NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements() && found.isBlank()) {
                val intf = interfaces.nextElement()
                if (!intf.isUp || intf.isLoopback) continue
                val addrs = intf.inetAddresses
                while (addrs.hasMoreElements()) {
                    val a = addrs.nextElement()
                    val ip = a.hostAddress ?: ""
                    if (a is java.net.Inet4Address && (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172."))) {
                        found = ip
                        break
                    }
                }
            }
            found
        } catch (_: Exception) { "" }
        val ssid = try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            wm.connectionInfo?.ssid?.trim('"') ?: ""
        } catch (_: Exception) { "" }
        return "این گوشی: ${ownIp.ifBlank { "بدون وای‌فای" }} • شبکه: ${ssid.ifBlank { "—" }} • گیت‌وی: ${getWifiGatewayIp()}"
    }

    private fun openBoundWifiSocket(ip: String, port: Int, timeoutMs: Int): Socket {
        // اولویت با شبکهٔ محلی واقعی (بدون VPN). findWifiNetwork در حضور VPN
        // ممکن است شبکهٔ درست را برنگرداند، بنابراین LocalNetworkGuard استفاده می‌شود.
        val net = LocalNetworkGuard.pickLocalNetwork(this, ip) ?: DiscoveryManager.findWifiNetwork(this)
        val sock = if (net != null) {
            try {
                net.socketFactory.createSocket()
            } catch (_: Exception) {
                Socket().also { s ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                        try { net.bindSocket(s) } catch (_: Exception) {}
                    }
                }
            }
        } else {
            Socket()
        }
        if (net != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try { net.bindSocket(sock) } catch (_: Exception) {}
        }
        sock.connect(InetSocketAddress(ip, port), timeoutMs)
        return sock
    }

    /**
     * پایش VPN: وقتی VPN روشن/خاموش می‌شود، اتصال محلی بازسازی می‌شود تا صوت
     * از تونل VPN عبور نکند. اگر وای‌فای/هات‌اسپات در دسترس نباشد، حلقهٔ اتصال
     * خودکار به بلوتوث سوییچ می‌کند.
     */
    private fun startVpnMonitor() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return
        if (vpnCallback != null) return
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    onLog?.invoke("VPN روشن شد ← بازسازی اتصال محلی برای حفظ مکالمه...")
                    if (!userManuallyDisconnected && isConnected) {
                        thread(name = "SamenVpnRebind") {
                            try {
                                Thread.sleep(700L)
                                disconnectSocket()
                            } catch (_: Exception) {}
                        }
                    }
                }

                override fun onLost(network: Network) {
                    onLog?.invoke("VPN خاموش شد ← بررسی دوبارهٔ شبکهٔ محلی...")
                    if (!userManuallyDisconnected && autoSwitchEnabled) preferIpSwitch = true
                }
            }
            cm.registerNetworkCallback(request, cb)
            vpnCallback = cb
        } catch (_: Exception) {
        }
    }

    private fun buildCandidateIps(primaryIp: String): List<String> {
        val candidates = LinkedHashSet<String>()
        val gwIp = getWifiGatewayIp()
        if (gwIp.isNotBlank() && gwIp != "0.0.0.0") candidates.add(gwIp)
        if (primaryIp.isNotBlank()) candidates.add(primaryIp)
        candidates.add("192.168.43.1")
        candidates.add("192.168.137.1")
        return candidates.toList()
    }

    private fun connectOnce(hostIp: String, timeoutMs: Int = 2500): Boolean {
        if (isConnected && activeTransport == "IP") return true
        if (connecting) return false
        connecting = true
        var didConnect = false
        try {
            disconnectSocket()
            val localNet = LocalNetworkGuard.pickLocalNetwork(this, hostIp)
                ?: DiscoveryManager.findWifiNetwork(this)
            if (localNet == null && hostIp.isBlank()) return false

            val candidates = buildCandidateIps(hostIp)

            var connectedSock: Socket? = null
            var effectiveIp = hostIp
            for (candIp in candidates) {
                try {
                    connectedSock = openBoundWifiSocket(candIp, 8888, timeoutMs)
                    effectiveIp = candIp
                    break
                } catch (_: Exception) {}
            }
            val socket = connectedSock ?: throw java.io.IOException("Unable to reach host over Wi-Fi/Hotspot")
            socket.soTimeout = 0
            socket.tcpNoDelay = true
            socket.keepAlive = true

            clientSocket = socket
            clientWriter = PrintWriter(socket.getOutputStream(), true)
            isConnected = true
            didConnect = true
            activeTransport = "IP"
            ConnectionManager.onConnected(ConnectionManager.Endpoint(ip = effectiveIp), ConnectionManager.TransportType.WIFI)
            connectedHostIp = effectiveIp
            if (effectiveIp != targetHostIp) {
                targetHostIp = effectiveIp
                getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit()
                    .putString("host_ip", effectiveIp).apply()
            }

            updateForegroundNotification("متصل روی وای‌فای/هات‌اسپات ($hostIp)")
            onStateChanged?.invoke(true, "وای‌فای ($hostIp)")
            onLog?.invoke("سرویس پایدار به $hostIp متصل شد • شناسهٔ کلید ما: ${CryptoHelper.keyId(aesKey)}")
            bgDiscovery.stopClientDiscovery()

            sendEncryptedInternal(JSONObject().put("type", "CMD_PING").toString())
            sendEncryptedInternal(JSONObject().put("type", "CMD_SYNC_SMS").toString())
            sendEncryptedInternal(JSONObject().put("type", "CMD_SYNC_CALLLOG").toString())
            sendBtHeadsetModeToHost()

            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            while (true) {
                val line = try {
                    reader.readLine()
                } catch (e: java.net.SocketTimeoutException) {
                    ConnectionManager.onPongReceived()
                    onLog?.invoke("read timeout (kept alive)")
                    continue
                } catch (e: Exception) {
                    onLog?.invoke("read ended: ${e.javaClass.simpleName}: ${e.message}")
                    null
                }
                if (line == null) {
                    onLog?.invoke("socket EOF (remote closed)")
                    break
                }
                try {
                    val plain = CryptoHelper.decrypt(line, aesKey)
                    val json = JSONObject(plain)
                    decryptFailCount = 0
                    ConnectionManager.onPongReceived()
                    handleBackgroundEvent(json)
                    onEventReceived?.invoke(json)
                } catch (e: Exception) {
                    decryptFailCount++
                    onLog?.invoke(
                        "handle error: ${e.javaClass.simpleName} • طول=${line.length}" +
                            " • شروع=${line.take(10)} • کلید ما=${CryptoHelper.keyId(aesKey)}"
                    )
                    if (decryptFailCount == 3) {
                        onLog?.invoke(
                            "پیام‌های گوشی اول رمزگشایی نمی‌شود → کلید رمز یا نسخهٔ دو برنامه یکی نیست. " +
                                "هر دو گوشی باید همین نسخه را داشته باشند."
                        )
                    }
                }
            }
        } catch (e: Exception) {
            // نوع خطا مهم است: timeout یعنی گوشی روی همان شبکه نیست، refused یعنی میزبان گوش نمی‌دهد.
            onLog?.invoke("اتصال به $hostIp ناموفق: ${e.javaClass.simpleName}${e.message?.let { ": $it" } ?: ""}")
        } finally {
            connecting = false
            val wasConnected = isConnected
            isConnected = false
            activeTransport = "NONE"
            ConnectionManager.onDisconnected()
            disconnectSocket()
            if (!userManuallyDisconnected) {
                val hasBtFallback = autoSwitchEnabled && targetBtMac.isNotBlank()
                if (hasBtFallback) {
                    updateForegroundNotification("وای‌فای قطع شد • سوئیچ خودکار به بلوتوث...")
                    onStateChanged?.invoke(false, hostIp)
                    if (wasConnected) {
                        onLog?.invoke("وای‌فای/هات‌اسپات قطع شد ← انتقال خودکار به بلوتوث مستقیم...")
                    }
                } else {
                    updateForegroundNotification("اتصال قطع شد • تلاش خودکار برای اتصال مجدد...")
                    onStateChanged?.invoke(false, hostIp)
                    if (wasConnected && !CallNetworkGuard.callActive) {
                        showSimpleAlert(401, "قطع ارتباط با گوشی اول", "در حال تلاش خودکار برای اتصال مجدد...", "alert_channel", null)
                    } else if (wasConnected && CallNetworkGuard.callActive) {
                        updateForegroundNotification("تماس در حال برقراری • اتصال به‌سرعت بازسازی می‌شود...")
                    }
                }
            }
            if (!userManuallyDisconnected) {
                startBackgroundHostDiscovery()
            }
        }
        return didConnect
    }

    private fun acquireRingAudioFocus() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val req = android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(attrs)
                    .setOnAudioFocusChangeListener {}
                    .build()
                serviceAudioFocusReq = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(null, AudioManager.STREAM_RING, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            }
        } catch (_: Exception) {}
    }

    private fun releaseRingAudioFocusDelayed() {
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            try {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    serviceAudioFocusReq?.let { am.abandonAudioFocusRequest(it) }
                    serviceAudioFocusReq = null
                } else {
                    @Suppress("DEPRECATION")
                    am.abandonAudioFocus(null)
                }
            } catch (_: Exception) {}
        }, 2000L)
    }

    /**
     * صدای زنگ روی گوشی دوم.
     * اگر گوشی در حالت بی‌صدا یا لرزان باشد، زنگ روی مسیر آلارم پخش می‌شود تا شنیده شود.
     * اگر صدای مسیر زنگ صفر باشد، تا وقتی زنگ تمام نشده بالا برده می‌شود و بعد برمی‌گردد.
     */
    private fun startRingtoneInternal() {
        if (ringtoneSilencedForCall) return
        stopRingtoneInternal()
        acquireRingAudioFocus()
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val ringerMode = try { am?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL } catch (_: Exception) { AudioManager.RINGER_MODE_NORMAL }
        val silentPhone = ringerMode != AudioManager.RINGER_MODE_NORMAL
        val usage = if (silentPhone) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_NOTIFICATION_RINGTONE
        val streamType = if (silentPhone) AudioManager.STREAM_ALARM else AudioManager.STREAM_RING

        if (!silentPhone && am != null) {
            try {
                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_RING)
                val curVol = am.getStreamVolume(AudioManager.STREAM_RING)
                if (curVol <= 0 && maxVol > 0) {
                    ringRestoreVolume = 0
                    am.setStreamVolume(AudioManager.STREAM_RING, (maxVol * 6) / 10, 0)
                }
            } catch (_: Exception) {}
        }

        val uris = ArrayList<Uri>()
        fun addUri(u: Uri?) { if (u != null && !uris.contains(u)) uris.add(u) }
        try {
            addUri(RingtoneManager.getDefaultUri(if (silentPhone) RingtoneManager.TYPE_ALARM else RingtoneManager.TYPE_RINGTONE))
            addUri(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))
            addUri(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
            addUri(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
        } catch (_: Exception) {}

        for (uri in uris) {
            try {
                val player = MediaPlayer()
                player.setDataSource(this, uri)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    player.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(usage)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                } else {
                    @Suppress("DEPRECATION")
                    player.setAudioStreamType(streamType)
                }
                player.isLooping = true
                player.setVolume(1f, 1f)
                player.prepare()
                player.start()
                if (player.isPlaying) {
                    ringtonePlayer = player
                    break
                }
                player.release()
            } catch (_: Exception) {}
        }

        if (ringtonePlayer == null && uris.isNotEmpty()) {
            try {
                val r = RingtoneManager.getRingtone(this, uris[0])
                @Suppress("DEPRECATION")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    r.audioAttributes = AudioAttributes.Builder()
                        .setUsage(usage)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                } else {
                    @Suppress("DEPRECATION")
                    r.streamType = streamType
                }
                r?.play()
                fallbackRingtone = r
            } catch (_: Exception) {}
        }
        try {
            @Suppress("DEPRECATION")
            val vib = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            callVibrator = vib
            val pattern = longArrayOf(0, 800, 600)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib?.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vib?.vibrate(pattern, 0)
            }
        } catch (_: Exception) {
        }
    }

    private fun silenceRingtoneInternal() {
        ringtoneSilencedForCall = true
        stopRingtoneInternal()
        releaseRingAudioFocusDelayed()
    }

    private fun stopRingtoneInternal() {
        try {
            ringtonePlayer?.stop()
            ringtonePlayer?.release()
        } catch (_: Exception) {
        }
        ringtonePlayer = null
        try {
            fallbackRingtone?.stop()
        } catch (_: Exception) {
        }
        fallbackRingtone = null
        try {
            callVibrator?.cancel()
        } catch (_: Exception) {
        }
        callVibrator = null
        if (ringRestoreVolume >= 0) {
            try {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.setStreamVolume(AudioManager.STREAM_RING, ringRestoreVolume, 0)
            } catch (_: Exception) {}
            ringRestoreVolume = -1
        }
    }

    private fun handleBackgroundEvent(json: JSONObject) {
        val cm = ContactsManager(this)
        when (json.optString("type")) {
            "INCOMING_CALL" -> {
                val number = json.optString("number")
                val name = cm.resolveName(number)
                hasPendingIncomingCall = true
                pendingIncomingNumber = number
                ringtoneSilencedForCall = false
                CallNetworkGuard.beginCall(this, "incoming-ring")
                startRingtoneInternal()
                wakeScreenAndLaunchInCall(number, name)
            }
            "HOST_STATUS" -> {
                ConnectionManager.onPongReceived()
            }
            "CALL_ACTIVE" -> {
                hasPendingIncomingCall = false
                ringtoneSilencedForCall = false
                CallNetworkGuard.beginCall(this, "call-active")
                stopRingtoneInternal()
            }
            "CALL_ENDED" -> {
                CallNetworkGuard.endCall(this, "call-ended")
                stopRingtoneInternal()
                releaseRingAudioFocusDelayed()
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(301)
                if (hasPendingIncomingCall) {
                    hasPendingIncomingCall = false
                    val missedPrefs = getSharedPreferences("itell_missed_v4", Context.MODE_PRIVATE)
                    val newMissed = missedPrefs.getInt("count", 0) + 1
                    missedPrefs.edit().putInt("count", newMissed).apply()
                    val name = cm.resolveName(pendingIncomingNumber)
                    showSimpleAlert(302, "تماس از دست رفته ($newMissed)", "$name ($pendingIncomingNumber)", "call_channel_v2", null, newMissed, targetTab = 1)
                }
            }
            "NEW_SMS" -> {
                val sender = json.optString("sender")
                val body = json.optString("body")
                val ts = json.optLong("timestamp", System.currentTimeMillis())
                NativeSmsMirror.mirrorIncomingSmsToSystem(this, sender, body, ts)
                val norm = cm.normalizePhone(sender).ifBlank { sender }
                val unreadPrefs = getSharedPreferences("itell_unread_v4", Context.MODE_PRIVATE)
                val prev = unreadPrefs.getInt(norm, 0)
                unreadPrefs.edit().putInt(norm, prev + 1).apply()
                val totalUnread = getTotalUnreadSms(this)
                val name = cm.resolveName(sender)
                val otp = OtpCopyReceiver.extractOtp(body)
                if (!otp.isNullOrBlank()) {
                    OtpCopyReceiver.copyToClipboard(this, otp, showToast = true)
                }
                val notifId = 2000 + ((System.currentTimeMillis() % 700).toInt())
                showSimpleAlert(notifId, "پیامک از $name", body, "sms_channel_v2", otp, totalUnread, targetTab = 2, senderPhone = sender)
            }
            "LOW_BATTERY" -> {
                val bat = json.optInt("battery", 15)
                showSimpleAlert(402, "هشدار باتری گوشی اول", "شارژ گوشی میزبان به $bat% رسید!", "alert_channel", null)
            }
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun wakeScreenAndLaunchInCall(number: String, displayName: String) {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            @Suppress("DEPRECATION")
            val screenLock = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
                "iTellBridge::IncomingCallWake"
            )
            screenLock.acquire(15000L)
        } catch (_: Exception) {
        }

        val fullScreenIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_INCOMING_CALL_NUMBER, number)
        }

        val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val fullScreenPi = PendingIntent.getActivity(this, 3010, fullScreenIntent, piFlags)

        val notif = NotificationCompat.Builder(this, "call_channel_v2")
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentTitle("📞 تماس ورودی: $displayName")
            .setContentText(number)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setVibrate(longArrayOf(0, 800, 500, 800))
            .setOngoing(true)
            .setAutoCancel(true)
            .setFullScreenIntent(fullScreenPi, true)
            .setContentIntent(fullScreenPi)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(301, notif)

        try {
            startActivity(fullScreenIntent)
        } catch (_: Exception) {
        }
    }

    private fun showSimpleAlert(
        id: Int,
        title: String,
        content: String,
        channelId: String,
        otpCode: String?,
        badgeCount: Int = 1,
        targetTab: Int = 0,
        senderPhone: String = ""
    ) {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("OPEN_TAB_INDEX", targetTab)
            if (senderPhone.isNotBlank()) putExtra("OPEN_SMS_SENDER", senderPhone)
        }
        val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val openPi = PendingIntent.getActivity(this, id + 500, openIntent, piFlags)

        val builder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentTitle(title)
            .setContentText(content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setVibrate(longArrayOf(0, 350, 200, 350))
            .setOnlyAlertOnce(false)
            .setContentIntent(openPi)
            .setNumber(badgeCount)
            .setGroup(if (channelId == "sms_channel_v2") "samen_sms_group" else null)
            .setAutoCancel(true)

        if (!otpCode.isNullOrBlank()) {
            val copyIntent = Intent(this, OtpCopyReceiver::class.java).putExtra("OTP_CODE", otpCode)
            val copyPi = PendingIntent.getBroadcast(this, id + 1000, copyIntent, piFlags)
            builder.addAction(android.R.drawable.ic_menu_edit, "کپی کد ($otpCode)", copyPi)
        }

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(id, builder.build())
    }

    private fun sendEncryptedInternal(plainJson: String) = thread {
        try {
            val encrypted = CryptoHelper.encrypt(plainJson, aesKey)
            clientWriter?.println(encrypted)
        } catch (_: Exception) {
        }
    }

    /** اعلام حالت هندزفری به گوشی اول تا مسیر صوتی درست انتخاب شود. */
    private fun sendBtHeadsetModeToHost() {
        val headsetMode = !getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
            .getBoolean("direct_wifi_voice_v96", true)
        sendEncryptedInternal(
            JSONObject().put("type", "CMD_SET_BT_HEADSET_MODE").put("enabled", headsetMode).toString()
        )
    }

    private fun disconnectSocket() {
        try { clientSocket?.close() } catch (_: Exception) {}
        try { btSocket?.close() } catch (_: Exception) {}
        btSocket = null
        clientSocket = null
        clientWriter = null
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("client_service_channel", "اتصال پایدار کلاینت", NotificationManager.IMPORTANCE_LOW))

            val callCh = NotificationChannel("call_channel_v2", "تماس‌های ورودی فوری", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "اعلان تمام‌صفحه و زنگ تماس ورودی از گوشی اول"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 800, 500, 800)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setBypassDnd(true)
            }
            nm.createNotificationChannel(callCh)

            val smsCh = NotificationChannel("sms_channel_v2", "پیامک‌ها و رمزهای پویا", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "نمایش فوری پیامک‌های دریافتی و کپی خودکار رمز پویا"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 350, 200, 350)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(smsCh)

            nm.createNotificationChannel(NotificationChannel("alert_channel", "هشدارهای سیستم", NotificationManager.IMPORTANCE_HIGH))
        }
    }

    private fun buildForegroundNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getActivity(this, 1020, openIntent, piFlags)
        return NotificationCompat.Builder(this, "client_service_channel")
            .setContentTitle("Samen Pro (متصل به میزبان)")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    private fun updateForegroundNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(102, buildForegroundNotification(text))
    }

    private fun registerOutgoingSmsInterceptor() {
        try {
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
                return
            }
            val smsUri = Uri.parse("content://sms")
            // ثبت آخرین شناسه موجود تا پیامک‌های قدیمی و ناموفق قبلی هرگز دوباره ارسال نشوند
            contentResolver.query(
                smsUri,
                arrayOf("_id"),
                "type IN (4, 5, 6)",
                null,
                "_id DESC LIMIT 1"
            )?.use { c ->
                if (c.moveToFirst()) {
                    lastObservedOutgoingId = c.getLong(0)
                }
            }

            outgoingSmsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    super.onChange(selfChange)
                    thread {
                        checkAndForwardOutgoingSms()
                    }
                }
            }
            contentResolver.registerContentObserver(smsUri, true, outgoingSmsObserver!!)
        } catch (_: Exception) {}
    }

    private fun checkAndForwardOutgoingSms() {
        try {
            if (!isConnected) return
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
                return
            }
            val smsUri = Uri.parse("content://sms")
            contentResolver.query(
                smsUri,
                arrayOf("_id", "address", "body", "date", "type"),
                "type IN (4, 5, 6)",
                null,
                "_id DESC LIMIT 5"
            )?.use { c ->
                val cm = ContactsManager(this)
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val addr = c.getString(1) ?: ""
                    val body = c.getString(2) ?: ""
                    val date = c.getLong(3)

                    val isFreshValid = (id > lastObservedOutgoingId) &&
                        addr.isNotBlank() &&
                        body.isNotBlank() &&
                        (System.currentTimeMillis() - date <= 60_000L)

                    if (isFreshValid) {
                        var shouldSend = false
                        synchronized(forwardedOutgoingIds) {
                            if (!forwardedOutgoingIds.contains(id)) {
                                val key = "$addr|$body"
                                val now = System.currentTimeMillis()
                                forwardedOutgoingIds.add(id)
                                if (id > lastObservedOutgoingId) lastObservedOutgoingId = id
                                if (!(key == lastForwardedOutKey && (now - lastForwardedOutTime) < 15_000L)) {
                                    lastForwardedOutKey = key
                                    lastForwardedOutTime = now
                                    shouldSend = true
                                }
                            }
                        }

                        if (shouldSend) {
                            val cmd = JSONObject().apply {
                                put("type", "CMD_SEND_SMS")
                                put("to", addr)
                                put("body", body)
                            }.toString()
                            sendEncryptedInternal(cmd)

                            val displayName = cm.resolveName(addr)
                            onLog?.invoke("پیامک خروجی اپ پیامک گوشی به $displayName از طریق گوشی اول ارسال شد ✅")
                            Handler(Looper.getMainLooper()).post {
                                Toast.makeText(
                                    applicationContext,
                                    "✅ پیامک به $displayName از طریق گوشی اول ارسال شد",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        loopRunning = false
        bgDiscovery.stopClientDiscovery()
        isConnected = false
        isRunning = false
        disconnectSocket()
        try { if (multicastLock?.isHeld == true) multicastLock?.release() } catch (_: Exception) {}
        try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (_: Exception) {}
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        try { outgoingSmsObserver?.let { contentResolver.unregisterContentObserver(it) } } catch (_: Exception) {}
        try {
            val cb = vpnCallback
            if (cb != null) {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(cb)
            }
        } catch (_: Exception) {}
        vpnCallback = null
        instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
