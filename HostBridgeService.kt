package com.bridge.itell

import android.annotation.SuppressLint
import android.app.Activity
import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.KeyEvent
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Telephony
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlin.concurrent.thread

class HostBridgeService : Service() {

    private var offlineServer: LocalOfflineServer? = null
    private var btServer: BluetoothBridgeServer? = null
    private var httpProxy: LocalHttpProxy? = null
    private var callAudioRouter: CallAudioRouter? = null
    /** گوشی دوم اعلام کرده صدای تماس باید مستقیم روی هندزفری گوشی اول باشد. */
    @Volatile private var btHeadsetMode = false
    private val discoveryManager = DiscoveryManager()
    private val aesKey = "12345678901234567890123456789012".toByteArray()
    @Volatile private var statusLoopRunning = false
    private var lowBatteryAlertSent = false

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var dynamicSmsReceiver: SmsReceiver? = null
    private var dynamicCallReceiver: CallReceiver? = null
    private var smsStatusReceiver: BroadcastReceiver? = null
    private var smsObserver: ContentObserver? = null
    private var lastObservedSmsId: Long = -1L

    companion object {
        @Volatile var isRunning = false
        private var instance: HostBridgeService? = null
        var onHostLog: ((String) -> Unit)? = null
        private var lastSmsKey: String = ""
        private var lastSmsTime: Long = 0L
        private var lastCallNumber: String = ""
        private var lastCallTime: Long = 0L

        fun sendUssdResponseToClients(text: String, interactive: Boolean) {
            val svc = instance ?: return
            val json = JSONObject().apply {
                put("type", "USSD_RESPONSE")
                put("text", text)
                put("interactive", interactive)
                put("timestamp", System.currentTimeMillis())
            }
            svc.sendEncryptedToClients(json.toString())
            onHostLog?.invoke("پاسخ USSD به گوشی دوم ارسال شد.")
        }

        fun forwardEvent(plainJson: String) {
            try {
                val obj = JSONObject(plainJson)
                val now = System.currentTimeMillis()
                when (obj.optString("type")) {
                    "NEW_SMS" -> {
                        val key = "${obj.optString("sender")}|${obj.optString("body")}"
                        if (key == lastSmsKey && (now - lastSmsTime) < 10000L) {
                            return
                        }
                        lastSmsKey = key
                        lastSmsTime = now
                    }
                    "INCOMING_CALL" -> {
                        val num = obj.optString("number")
                        if (num == lastCallNumber && (now - lastCallTime) < 5000L) {
                            return
                        }
                        if (num == "شماره ناشناس" && lastCallNumber != "شماره ناشناس" && (now - lastCallTime) < 5000L) {
                            return
                        }
                        lastCallNumber = num
                        lastCallTime = now
                    }
                }
            } catch (_: Exception) {
            }
            instance?.sendEncryptedToClients(plainJson)
        }

        fun getLocalIpAddress(): String {
            try {
                val interfaces = NetworkInterface.getNetworkInterfaces()
                while (interfaces.hasMoreElements()) {
                    val intf = interfaces.nextElement()
                    val addrs = intf.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (!addr.isLoopbackAddress && addr is Inet4Address) {
                            val ip = addr.hostAddress ?: ""
                            if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                                return ip
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
            return "192.168.43.1"
        }
    }

    override fun onCreate() {
        super.onCreate()
        CrashLogger.install(this)
        instance = this
        isRunning = true
        getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit().putBoolean("was_host_running", true).apply()
        acquireLocks()
        registerDynamicSmsReceiver()
        registerDynamicCallReceiver()
        registerSmsContentObserver()
        registerSmsStatusReceiver()
    }

    private fun registerSmsStatusReceiver() {
        try {
            smsStatusReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent == null) return
                    val msgId = intent.getLongExtra("msgId", 0L)
                    val phone = intent.getStringExtra("phone") ?: ""
                    when (intent.action) {
                        "com.bridge.itell.SMS_SENT_STATUS" -> {
                            val st = if (resultCode == Activity.RESULT_OK) "SENT" else "FAILED"
                            sendSmsStatusUpdate(msgId, phone, st)
                        }
                        "com.bridge.itell.SMS_DELIVERED_STATUS" -> {
                            if (resultCode == Activity.RESULT_OK) {
                                sendSmsStatusUpdate(msgId, phone, "DELIVERED")
                                onHostLog?.invoke("دلیوری پیامک به $phone تایید شد (✓✓)")
                            }
                        }
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction("com.bridge.itell.SMS_SENT_STATUS")
                addAction("com.bridge.itell.SMS_DELIVERED_STATUS")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(smsStatusReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(smsStatusReceiver, filter)
            }
        } catch (_: Exception) {
        }
    }

    private fun sendSmsStatusUpdate(msgId: Long, phone: String, status: String) {
        val json = JSONObject().apply {
            put("type", "SMS_STATUS")
            put("msgId", msgId)
            put("to", phone)
            put("status", status)
        }
        sendEncryptedToClients(json.toString())
    }

    private fun registerDynamicCallReceiver() {
        try {
            dynamicCallReceiver = CallReceiver()
            val filter = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(dynamicCallReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(dynamicCallReceiver, filter)
            }
        } catch (_: Exception) {
        }
    }

    private fun registerSmsContentObserver() {
        try {
            // Initialize lastObservedSmsId to current latest SMS
            contentResolver.query(
                Uri.parse("content://sms/inbox"),
                arrayOf("_id"),
                null, null, "_id DESC LIMIT 1"
            )?.use {
                if (it.moveToFirst()) lastObservedSmsId = it.getLong(0)
            }

            smsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    super.onChange(selfChange)
                    thread {
                        try {
                            contentResolver.query(
                                Uri.parse("content://sms/inbox"),
                                arrayOf("_id", "address", "body", "date"),
                                null, null, "_id DESC LIMIT 1"
                            )?.use { c ->
                                if (c.moveToFirst()) {
                                    val id = c.getLong(0)
                                    if (id > lastObservedSmsId) {
                                        lastObservedSmsId = id
                                        val sender = c.getString(1) ?: "ناشناس"
                                        val body = c.getString(2) ?: ""
                                        val date = c.getLong(3)
                                        val payload = JSONObject().apply {
                                            put("type", "NEW_SMS")
                                            put("sender", sender)
                                            put("body", body)
                                            put("timestamp", date)
                                        }
                                        forwardEvent(payload.toString())
                                    }
                                }
                            }
                        } catch (_: Exception) {
                        }
                    }
                }
            }
            contentResolver.registerContentObserver(Uri.parse("content://sms"), true, smsObserver!!)
        } catch (_: Exception) {
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireLocks() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "iTellBridge::HostWakeLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
        }
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "iTellBridge::HostWifiLock").apply {
                setReferenceCounted(false)
                acquire()
            }
            multicastLock = wm.createMulticastLock("iTellBridge::HostMulticastLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
        }
    }

    private fun registerDynamicSmsReceiver() {
        try {
            dynamicSmsReceiver = SmsReceiver()
            val filter = IntentFilter(Telephony.Sms.Intents.SMS_RECEIVED_ACTION).apply {
                priority = 999
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(dynamicSmsReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(dynamicSmsReceiver, filter)
            }
        } catch (_: Exception) {
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        CrashLogger.lastServiceState = "HostBridgeService running"
        startForegroundNotification()
        getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit().putBoolean("was_host_running", true).apply()

        if (offlineServer == null) {
            offlineServer = LocalOfflineServer(
                port = 8888,
                onClientConnected = { clientIp ->
                    onHostLog?.invoke("گوشی دوم متصل شد: $clientIp • شناسهٔ کلید: ${CryptoHelper.keyId(aesKey)}")
                    sendHostStatus()
                },
                onPacketReceived = { encrypted, clientIp ->
                    handleIncomingCommand(encrypted, clientIp)
                },
                onLog = { m -> onHostLog?.invoke("TCP: $m") }
            ).also { it.start() }
        }

        if (btServer == null) {
            btServer = BluetoothBridgeServer(
                context = this,
                onClientConnected = { btName ->
                    onHostLog?.invoke("گوشی دوم از طریق بلوتوث مستقیم متصل شد: $btName")
                    sendHostStatus()
                },
                onPacketReceived = { encrypted, clientTag ->
                    handleIncomingCommand(encrypted, clientTag)
                }
            ).also { it.start() }
        }

        if (httpProxy == null) {
            httpProxy = LocalHttpProxy(8080).also { it.start() }
        }

        discoveryManager.startHostBroadcast(
            getBattery = { getBatteryLevel() },
            getOperator = { getOperatorName() },
            getIp = { getLocalIpAddress() }
        )

        startStatusMonitorLoop()
        onHostLog?.invoke("میزبان v11.0 روی ${getLocalIpAddress()}:8888 و پروکسی 8080 فعال شد.")
        return START_STICKY
    }

    private fun startStatusMonitorLoop() {
        if (statusLoopRunning) return
        statusLoopRunning = true
        thread {
            while (statusLoopRunning) {
                try {
                    val bat = getBatteryLevel()
                    sendHostStatus()
                    if (bat in 1..15 && !lowBatteryAlertSent) {
                        lowBatteryAlertSent = true
                        val alert = JSONObject().apply {
                            put("type", "LOW_BATTERY")
                            put("battery", bat)
                        }
                        sendEncryptedToClients(alert.toString())
                    } else if (bat > 20) {
                        lowBatteryAlertSent = false
                    }
                    Thread.sleep(12000)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun getBatteryLevel(): Int {
        return try {
            val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        } catch (_: Exception) {
            -1
        }
    }

    private fun getOperatorName(): String {
        return try {
            val tm = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            tm.networkOperatorName?.ifBlank { "سیم‌کارت" } ?: "سیم‌کارت"
        } catch (_: Exception) {
            "سیم‌کارت"
        }
    }

    @SuppressLint("MissingPermission")
    private fun getActiveSimsArray(): JSONArray {
        val arr = JSONArray()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            try {
                val sm = getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
                val list = sm?.activeSubscriptionInfoList ?: emptyList()
                for (info in list.sortedBy { it.simSlotIndex }) {
                    arr.put(JSONObject().apply {
                        put("slot", info.simSlotIndex)
                        put("subId", info.subscriptionId)
                        put("carrier", info.carrierName?.toString()?.ifBlank { "سیم‌کارت ${info.simSlotIndex + 1}" } ?: "سیم‌کارت ${info.simSlotIndex + 1}")
                    })
                }
            } catch (_: Exception) {
            }
        }
        return arr
    }

    @SuppressLint("MissingPermission")
    private fun getSubIdForSlot(simSlot: Int): Int {
        if (simSlot < 0 || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP_MR1) return -1
        return try {
            val sm = getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
            val info = sm?.activeSubscriptionInfoList?.firstOrNull { it.simSlotIndex == simSlot }
            info?.subscriptionId ?: -1
        } catch (_: Exception) {
            -1
        }
    }

    private fun isMobileDataEnabledHost(): Boolean {
        return try {
            val tm = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                tm.isDataEnabled
            } else {
                val m = Class.forName(tm.javaClass.name).getDeclaredMethod("getDataEnabled")
                m.isAccessible = true
                m.invoke(tm) as? Boolean ?: false
            }
        } catch (_: Exception) {
            try {
                android.provider.Settings.Global.getInt(contentResolver, "mobile_data", 0) == 1
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun isHotspotEnabledHost(): Boolean {
        return try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val m = wm.javaClass.getDeclaredMethod("isWifiApEnabled")
            m.isAccessible = true
            m.invoke(wm) as? Boolean ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun toggleHostMobileData(enable: Boolean) {
        var success = false
        try {
            val tm = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val m = tm.javaClass.getMethod("setDataEnabled", Boolean::class.javaPrimitiveType)
                m.invoke(tm, enable)
                success = true
            } else {
                val m = Class.forName(tm.javaClass.name).getDeclaredMethod("setDataEnabled", Boolean::class.javaPrimitiveType)
                m.isAccessible = true
                m.invoke(tm, enable)
                success = true
            }
        } catch (_: Exception) {}

        if (!success) {
            try {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
                val m = Class.forName(cm.javaClass.name).getDeclaredMethod("setMobileDataEnabled", Boolean::class.javaPrimitiveType)
                m.isAccessible = true
                m.invoke(cm, enable)
                success = true
            } catch (_: Exception) {}
        }

        if (!success) {
            try {
                val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", if (enable) "svc data enable" else "svc data disable"))
                if (proc.waitFor() == 0) success = true
            } catch (_: Exception) {}
        }

        if (success) {
            val label = if (enable) "اینترنت سیم‌کارت گوشی اول روشن شد ✅" else "اینترنت سیم‌کارت گوشی اول خاموش شد ⛔"
            onHostLog?.invoke(label)
            sendFeedback(label)
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ sendHostStatus() }, 800L)
            return
        }

        // روشن کردن موقت صفحه نمایش در صورت قفل بودن گوشی اول تا منوی تنظیمات سریع در دسترس قرار گیرد
        var tempWakeLock: PowerManager.WakeLock? = null
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            @Suppress("DEPRECATION")
            tempWakeLock = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                        PowerManager.ACQUIRE_CAUSES_WAKEUP or
                        PowerManager.ON_AFTER_RELEASE,
                "SamenPro::DataToggleWake"
            ).apply {
                setReferenceCounted(false)
                acquire(12_000L)
            }
        } catch (_: Exception) {}

        // روش بدون روت و کامپیوتر: لمس خودکار دکمه داده تلفن همراه در منوی تنظیمات سریع از طریق Accessibility
        val startedAcc = UssdAccessibilityService.toggleMobileDataViaQuickSettings { clickedOk ->
            try { if (tempWakeLock?.isHeld == true) tempWakeLock?.release() } catch (_: Exception) {}
            if (clickedOk) {
                val label = "وضعیت اینترنت سیم‌کارت گوشی اول از طریق منوی سریع تغییر کرد ✅"
                onHostLog?.invoke(label)
                sendFeedback(label)
            } else {
                val msg = "دکمه داده همراه در منوی سریع پیدا نشد؛ مطمئن شوید آیکون Mobile Data در ردیف اول پنل گوشی اول قرار دارد."
                onHostLog?.invoke(msg)
                sendFeedback(msg)
            }
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ sendHostStatus() }, 900L)
        }

        if (!startedAcc) {
            try { if (tempWakeLock?.isHeld == true) tempWakeLock?.release() } catch (_: Exception) {}
            val msg = "برای تغییر خودکار اینترنت بدون روت، سرویس دسترس‌پذیری (Accessibility) Samen Pro را در گوشی اول روشن کنید."
            onHostLog?.invoke(msg)
            sendFeedback(msg)
        }
    }

    private fun toggleHostHotspot(enable: Boolean) {
        var success = false
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            if (enable) {
                @Suppress("DEPRECATION")
                if (wm.isWifiEnabled) wm.isWifiEnabled = false
            }
            // روش ۱: متد کلاسیک setWifiApEnabled (اندروید ۵ تا ۷.۱ مثل J2)
            val getCfg = wm.javaClass.getMethod("getWifiApConfiguration")
            val apCfg = getCfg.invoke(wm)
            val setAp = wm.javaClass.getMethod("setWifiApEnabled", android.net.wifi.WifiConfiguration::class.java, Boolean::class.javaPrimitiveType)
            val res = setAp.invoke(wm, apCfg, enable) as? Boolean ?: false
            if (res) success = true
        } catch (_: Exception) {}

        // روش ۲: ConnectivityManager.startTethering / stopTethering (اندروید ۸ تا ۱۳+)
        if (!success) {
            try {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
                if (enable) {
                    val cbClass = Class.forName("android.net.ConnectivityManager\$OnStartTetheringCallback")
                    val startMethod = cm.javaClass.getMethod(
                        "startTethering",
                        Int::class.javaPrimitiveType,
                        Boolean::class.javaPrimitiveType,
                        cbClass
                    )
                    startMethod.invoke(cm, 0, false, null)
                    success = true
                } else {
                    val stopMethod = cm.javaClass.getMethod("stopTethering", Int::class.javaPrimitiveType)
                    stopMethod.invoke(cm, 0)
                    success = true
                }
            } catch (_: Exception) {}
        }

        // روش ۳: دستور سیستمی در صورت روت بودن
        if (!success) {
            try {
                val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", if (enable) "cmd wifi start-softap" else "cmd wifi stop-softap"))
                if (proc.waitFor() == 0) success = true
            } catch (_: Exception) {}
        }

        if (success) {
            val label = if (enable) "هات‌اسپات گوشی اول روشن شد 📶" else "هات‌اسپات گوشی اول خاموش شد ⛔"
            onHostLog?.invoke(label)
            sendFeedback(label)
        } else {
            val msg = "تغییر خودکار هات‌اسپات در این نسخه اندروید محدود شده است (مجوز WRITE_SETTINGS یا Root بررسی شود)."
            onHostLog?.invoke(msg)
            sendFeedback(msg)
        }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ sendHostStatus() }, 1200L)
    }

    private fun sendHostStatus() {
        val json = JSONObject().apply {
            put("type", "HOST_STATUS")
            put("battery", getBatteryLevel())
            put("operator", getOperatorName())
            put("ip", getLocalIpAddress())
            put("model", Build.MODEL ?: "Host")
            put("sims", getActiveSimsArray())
            put("dataEnabled", isMobileDataEnabledHost())
            put("hotspotEnabled", isHotspotEnabledHost())
            put("btTetherEnabled", isBluetoothTetheringEnabledHost())
        }
        sendEncryptedToClients(json.toString())
    }

    private fun handleIncomingCommand(encryptedPayload: String, clientIp: String) {
        try {
            val json = JSONObject(CryptoHelper.decrypt(encryptedPayload, aesKey))
            when (json.getString("type")) {
                "CMD_SEND_SMS" -> sendSmsCompat(json.getString("to"), json.getString("body"), json.optInt("simSlot", -1))
                "CMD_SYNC_SMS" -> syncAllSms()
                "CMD_SYNC_CALLLOG" -> syncCallLog()
                "CMD_SYNC_CONTACTS" -> syncHostContacts()
                "CMD_DIAL" -> {
                    CallNetworkGuard.beginCall(this, "host-dial")
                    val number = normalizeUssdOrNumber(json.getString("number"))
                    val simSlot = json.optInt("simSlot", -1)
                    if (number.endsWith("#") && (number.startsWith("*") || number.startsWith("#"))) {
                        runUssdCode(number, simSlot)
                    } else {
                        placeCallCompat(number, simSlot)
                    }
                }
                "CMD_ANSWER_CALL" -> answerCallCompat()
                "CMD_END_CALL" -> endCallCompat()
                "CMD_REJECT_CALL" -> rejectWaitingCallCompat()
                "CMD_HOLD_CALL" -> holdCallCompat()
                "CMD_SWAP_CALLS" -> swapCallsCompat()
                "CMD_DELETE_CALLLOG" -> deleteCallLogCompat(json)
                "CMD_DELETE_SMS" -> deleteSmsCompat(json)
                "CMD_SMS_READ" -> markSmsReadCompat(json)
                "CMD_BLOCK_NUMBER" -> blockNumberCompat(json)
                "CMD_FIND_HOST" -> ringHostLoudly()
                "CMD_SET_MOBILE_DATA" -> toggleHostMobileData(json.optBoolean("enable", true))
                "CMD_SET_HOTSPOT" -> toggleHostHotspot(json.optBoolean("enable", true))
                "CMD_SET_BT_TETHERING" -> toggleBluetoothTetheringHost(json.optBoolean("enable", true))
                "CMD_USSD_REPLY" -> {
                    val reply = json.optString("reply")
                    if (!UssdAccessibilityService.replyToUssd(reply)) {
                        sendFeedback("پنجره USSD روی گوشی اول فعال نیست یا مجوز Accessibility روشن نشده است.")
                    }
                }
                "CMD_USSD_CANCEL" -> UssdAccessibilityService.cancelUssd()
                "CMD_SET_BT_HEADSET_MODE" -> {
                    btHeadsetMode = json.optBoolean("enabled", false)
                    if (btHeadsetMode) {
                        callAudioRouter?.stopCallBridge()
                        callAudioRouter = null
                        routeCallToBluetoothHeadset()
                        sendFeedback("حالت هندزفری بلوتوث روی گوشی اول فعال شد.")
                    } else {
                        try {
                            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                            if (am.isBluetoothScoOn) {
                                am.stopBluetoothSco()
                                am.isBluetoothScoOn = false
                            }
                        } catch (_: Exception) {}
                        sendFeedback("حالت هندزفری بلوتوث خاموش شد.")
                    }
                }
                "CMD_START_AUDIO" -> {
                    CallNetworkGuard.beginCall(this, "host-audio")
                    // شروع پل صوتی یعنی حالت هندزفری مستقیم گوشی اول باید کنار برود.
                    btHeadsetMode = false
                    val targetIp = json.optString("ip", clientIp).ifBlank { clientIp }
                    callAudioRouter?.stopCallBridge()
                    callAudioRouter = CallAudioRouter(this, targetIp, isHostMode = true).also { it.startCallBridge() }
                    sendFeedback("کانال صوتی مکالمه متصل شد.")
                }
                "CMD_STOP_AUDIO" -> {
                    callAudioRouter?.stopCallBridge()
                    callAudioRouter = null
                }
                "CMD_PING" -> sendHostStatus()
            }
        } catch (e: Exception) {
            // اگر رمزگشایی شکست بخورد، رمز کلید دو گوشی یکی نیست یا بسته خراب رسیده است.
            onHostLog?.invoke(
                "خطا در دستور از $clientIp: ${e.javaClass.simpleName}" +
                    " • طول بسته=${encryptedPayload.length} • شناسهٔ کلید=${CryptoHelper.keyId(aesKey)}"
            )
            sendFeedback("خطا در اجرای دستور: ${e.message}")
        }
    }

    private fun normalizeUssdOrNumber(raw: String): String {
        val sb = StringBuilder()
        for (ch in raw.trim()) {
            when (ch) {
                in '۰'..'۹' -> sb.append(('0'.code + (ch.code - '۰'.code)).toChar())
                in '٠'..'٩' -> sb.append(('0'.code + (ch.code - '٠'.code)).toChar())
                '\u200E', '\u200F', '\u2066', '\u2069', ' ' -> {}
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    @SuppressLint("MissingPermission")
    private fun runUssdCode(rawUssd: String, simSlot: Int = -1) {
        val ussd = normalizeUssdOrNumber(rawUssd)
        if (ussd.isBlank()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val baseTm = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
                val subId = getSubIdForSlot(simSlot)
                val tm = if (subId >= 0) baseTm.createForSubscriptionId(subId) else baseTm
                tm.sendUssdRequest(
                    ussd,
                    object : TelephonyManager.UssdResponseCallback() {
                        override fun onReceiveUssdResponse(
                            telephonyManager: TelephonyManager?,
                            request: String?,
                            response: CharSequence?
                        ) {
                            val res = JSONObject().apply {
                                put("type", "USSD_RESULT")
                                put("code", ussd)
                                put("response", response?.toString() ?: "پاسخی دریافت نشد")
                            }
                            sendEncryptedToClients(res.toString())
                        }

                        override fun onReceiveUssdResponseFailed(
                            telephonyManager: TelephonyManager?,
                            request: String?,
                            failureCode: Int
                        ) {
                            val res = JSONObject().apply {
                                put("type", "USSD_RESULT")
                                put("code", ussd)
                                put("response", "اجرای کد USSD ناموفق بود (کد خطا: $failureCode)")
                            }
                            sendEncryptedToClients(res.toString())
                        }
                    },
                    Handler(Looper.getMainLooper())
                )
                return
            } catch (_: Exception) {
            }
        }
        try {
            // بستن پنجره USSD قبلی در صورت باز ماندن روی صفحه گوشی اول
            try { UssdAccessibilityService.cancelUssd() } catch (_: Exception) {}
            // حفظ کاراکتر * و کدگذاری فقط # به %23 (استاندارد اندروید ۵ برای اجرای صحیح USSD)
            val encoded = ussd.replace("#", Uri.encode("#"))
            val uri = Uri.parse("tel:$encoded")
            val callIntent = Intent(Intent.ACTION_CALL, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (simSlot >= 0) {
                    putExtra("com.android.phone.extra.slot", simSlot)
                    putExtra("simSlot", simSlot)
                    putExtra("slot_id", simSlot)
                }
            }
            Handler(Looper.getMainLooper()).postDelayed({
                try {
                    startActivity(callIntent)
                    onHostLog?.invoke("اجرای کد USSD: $ussd")
                } catch (e: Exception) {
                    sendFeedback("خطا در اجرای USSD: ${e.message}")
                }
            }, 250L)
        } catch (e: Exception) {
            sendFeedback("خطا در اجرای USSD: ${e.message}")
        }
    }

    private fun sendSmsCompat(phone: String, message: String, simSlot: Int = -1) {
        try {
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
                val err = "مجوز ارسال پیامک (SEND_SMS) روی گوشی اول فعال نیست! از تنظیمات گوشی اول ← Apps ← Samen Pro ← Permissions ← SMS را روی Allow بگذارید."
                onHostLog?.invoke(err)
                sendFeedback(err)
                return
            }
            val subId = getSubIdForSlot(simSlot)
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val baseMgr = getSystemService(SmsManager::class.java)
                if (subId >= 0) baseMgr.createForSubscriptionId(subId) else baseMgr
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1 && subId >= 0) {
                @Suppress("DEPRECATION")
                SmsManager.getSmsManagerForSubscriptionId(subId)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            val msgId = System.currentTimeMillis()
            val parts = smsManager.divideMessage(message)
            val sentIntents = ArrayList<PendingIntent>()
            val deliveryIntents = ArrayList<PendingIntent>()
            val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            for (idx in parts.indices) {
                val reqCode = ((msgId % 100000).toInt() * 10) + idx
                val sIntent = Intent("com.bridge.itell.SMS_SENT_STATUS").apply {
                    setPackage(packageName)
                    putExtra("msgId", msgId)
                    putExtra("phone", phone)
                }
                val dIntent = Intent("com.bridge.itell.SMS_DELIVERED_STATUS").apply {
                    setPackage(packageName)
                    putExtra("msgId", msgId)
                    putExtra("phone", phone)
                }
                sentIntents.add(PendingIntent.getBroadcast(this, reqCode, sIntent, piFlags))
                deliveryIntents.add(PendingIntent.getBroadcast(this, reqCode + 500000, dIntent, piFlags))
            }
            smsManager.sendMultipartTextMessage(phone, null, parts, sentIntents, deliveryIntents)
            onHostLog?.invoke("پیامک به $phone در حال ارسال (با گزارش دلیوری)...")
            val res = JSONObject().apply {
                put("type", "SMS_SENT_OK")
                put("to", phone)
                put("body", message)
                put("timestamp", msgId)
                put("msgId", msgId)
            }
            sendEncryptedToClients(res.toString())
        } catch (e: Exception) {
            sendFeedback("خطا در ارسال پیامک: ${e.message}")
        }
    }

    private fun syncAllSms() {
        try {
            val arr = JSONArray()
            val cursor = contentResolver.query(
                Uri.parse("content://sms"),
                arrayOf("address", "body", "date", "type", "status"),
                null, null, "date DESC"
            )
            cursor?.use {
                var count = 0
                while (it.moveToNext() && count < 80) {
                    val smsType = it.getInt(3)
                    val rawStatus = try { it.getInt(4) } catch (_: Exception) { -1 }
                    val isOut = (smsType == 2)
                    val stStr = when {
                        !isOut -> ""
                        rawStatus == 0 -> "DELIVERED"
                        rawStatus >= 64 -> "FAILED"
                        else -> "SENT"
                    }
                    val item = JSONObject().apply {
                        put("sender", it.getString(0) ?: "ناشناس")
                        put("body", it.getString(1) ?: "")
                        put("timestamp", it.getLong(2))
                        put("outgoing", isOut)
                        put("status", stStr)
                    }
                    arr.put(item)
                    count++
                }
            }
            val res = JSONObject().apply {
                put("type", "SMS_LIST")
                put("items", arr)
            }
            sendEncryptedToClients(res.toString())
        } catch (e: Exception) {
            sendFeedback("خطا در خواندن پیامک‌ها: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun syncCallLog() {
        try {
            val arr = JSONArray()
            val cursor = contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(
                    CallLog.Calls.NUMBER,
                    CallLog.Calls.CACHED_NAME,
                    CallLog.Calls.TYPE,
                    CallLog.Calls.DATE,
                    CallLog.Calls.DURATION
                ),
                null, null, CallLog.Calls.DATE + " DESC"
            )
            cursor?.use {
                var count = 0
                while (it.moveToNext() && count < 40) {
                    val item = JSONObject().apply {
                        put("number", it.getString(0) ?: "ناشناس")
                        put("name", it.getString(1) ?: "")
                        put("callType", it.getInt(2))
                        put("date", it.getLong(3))
                        put("duration", it.getLong(4))
                    }
                    arr.put(item)
                    count++
                }
            }
            val res = JSONObject().apply {
                put("type", "CALLLOG_LIST")
                put("items", arr)
            }
            sendEncryptedToClients(res.toString())
        } catch (e: Exception) {
            sendFeedback("خطا در خواندن سابقه تماس: ${e.message}")
        }
    }

    private fun syncHostContacts() {
        try {
            val arr = JSONArray()
            val seen = HashSet<String>()
            val cursor = contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
            )
            cursor?.use {
                val nIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val pIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (it.moveToNext() && arr.length() < 300) {
                    val name = if (nIdx >= 0) it.getString(nIdx) ?: "" else ""
                    val num = if (pIdx >= 0) it.getString(pIdx) ?: "" else ""
                    if (name.isNotBlank() && num.isNotBlank() && seen.add(num)) {
                        arr.put(JSONObject().put("name", name).put("phone", num))
                    }
                }
            }
            val res = JSONObject().apply {
                put("type", "CONTACTS_LIST")
                put("items", arr)
            }
            sendEncryptedToClients(res.toString())
        } catch (e: Exception) {
            sendFeedback("خطا در همگام‌سازی مخاطبین: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun placeCallCompat(number: String, simSlot: Int = -1) {
        try {
            val uri = Uri.parse("tel:" + Uri.encode(number))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                try {
                    val tm = getSystemService(Context.TELECOM_SERVICE) as TelecomManager
                    val extras = Bundle()
                    if (simSlot >= 0) {
                        val accounts = tm.callCapablePhoneAccounts
                        if (accounts != null && simSlot < accounts.size) {
                            extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, accounts[simSlot])
                        }
                    }
                    tm.placeCall(uri, extras)
                    val simLabel = if (simSlot >= 0) " (سیم‌کارت ${simSlot + 1})" else ""
                    onHostLog?.invoke("شماره‌گیری مستقیم$simLabel: $number")
                    scheduleBluetoothHeadsetRouting()
                    return
                } catch (_: Exception) {
                }
            }
            val callIntent = Intent(Intent.ACTION_CALL, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (simSlot >= 0) {
                    putExtra("com.android.phone.extra.slot", simSlot)
                    putExtra("simSlot", simSlot)
                }
            }
            startActivity(callIntent)
            onHostLog?.invoke("شماره‌گیری: $number")
            scheduleBluetoothHeadsetRouting()
        } catch (e: Exception) {
            sendFeedback("خطا در شماره‌گیری: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun answerCallCompat() {
        var answered = false
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) {
                    sendFeedback("مجوز پاسخ به تماس (Phone) روی گوشی اول فعال نیست! از تنظیمات گوشی اول مجوز Phone را Allow کنید.")
                } else {
                    val tm = getSystemService(Context.TELECOM_SERVICE) as TelecomManager
                    tm.acceptRingingCall()
                    answered = true
                }
            }
        } catch (_: Exception) {
        }

        if (!answered && Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            try {
                val tm = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
                val m = tm.javaClass.getDeclaredMethod("getITelephony")
                m.isAccessible = true
                val telephony = m.invoke(tm)
                val answerMethod = Class.forName(telephony.javaClass.name).getDeclaredMethod("answerRingingCall")
                answerMethod.isAccessible = true
                answerMethod.invoke(telephony)
                answered = true
            } catch (_: Exception) {
            }
        }

        if (!answered) {
            if (CallNotificationHelper.answerCall(this)) {
                answered = true
            } else if (!CallNotificationHelper.isConnected() && Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                sendFeedback("در گوشی اول (اندروید ۵) دکمه «فعال‌سازی پاسخ و قطع تماس» را در داشبورد بزنید و تیک Samen Pro را روشن کنید.")
            }
        }

        if (!answered) {
            try {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val now = SystemClock.uptimeMillis()
                am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HEADSETHOOK, 0))
                am.dispatchMediaKeyEvent(KeyEvent(now, now + 50, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_HEADSETHOOK, 0))
                answered = true
            } catch (e: Exception) {
                sendFeedback("خطا در پاسخ تماس: ${e.message}")
            }
        }

        if (answered) {
            if (callAudioRouter == null) {
                // در حالت هندزفری، مسیر بلوتوث عمداً فعال است و تزریق ALSA اجرا نمی‌شود.
                // فقط وقتی پل صوتی شبکه فعال است، بلوتوث خاموش می‌شود تا با ALSA تداخل نکند.
                if (DownlinkCapture.hasRoot() && !btHeadsetMode) {
                    onHostLog?.invoke("تماس پاسخ داده شد (مسیر داخلی، بلوتوث غیرفعال)")
                    Handler(Looper.getMainLooper()).postDelayed({
                        try {
                            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                            if (am.isBluetoothScoOn) {
                                am.stopBluetoothSco()
                                am.isBluetoothScoOn = false
                            }
                            am.isSpeakerphoneOn = false
                        } catch (_: Exception) {}
                    }, 600)
                } else {
                    onHostLog?.invoke("تماس پاسخ داده شد (هدایت صدا به هندزفری بلوتوثی)")
                    scheduleBluetoothHeadsetRouting()
                    Handler(Looper.getMainLooper()).postDelayed({
                        if (callAudioRouter == null) routeCallToBluetoothHeadset()
                    }, 600)
                }
            } else {
                onHostLog?.invoke("تماس پاسخ داده شد (کانال صوتی وای‌فای/هات‌اسپات فعال است)")
            }
        }
    }

    /**
     * در حالت هندزفری، مسیر صدا را چند بار بعد از شماره‌گیری/پاسخ دوباره به هندزفری می‌برد.
     * تماس در اندروید ۵ کمی دیر فعال می‌شود؛ اگر یک بار صدا را بفرستیم، ممکن است SCO وصل نشود.
     */
    private fun scheduleBluetoothHeadsetRouting() {
        if (!btHeadsetMode) return
        val h = Handler(Looper.getMainLooper())
        for (delay in longArrayOf(800L, 2000L, 3500L)) {
            h.postDelayed({
                if (btHeadsetMode && callAudioRouter == null) routeCallToBluetoothHeadset()
            }, delay)
        }
    }

    private fun routeCallToBluetoothHeadset() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.isSpeakerphoneOn = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val btDevice = am.availableCommunicationDevices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
                if (btDevice != null) {
                    am.setCommunicationDevice(btDevice)
                }
            } else {
                @Suppress("DEPRECATION")
                if (am.isBluetoothScoAvailableOffCall) {
                    am.startBluetoothSco()
                    am.isBluetoothScoOn = true
                }
            }
        } catch (_: Exception) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun endCallCompat() {
        try {
            val tm = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            if (tm.callState == TelephonyManager.CALL_STATE_IDLE) {
                onHostLog?.invoke("تماس از قبل پایان یافته است.")
                try { callAudioRouter?.stopCallBridge() } catch (_: Exception) {}
                callAudioRouter = null
                CallNetworkGuard.endCall(this, "host-end-call")
                return
            }
            var ended = false
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED) {
                        val telecom = getSystemService(Context.TELECOM_SERVICE) as TelecomManager
                        @Suppress("DEPRECATION")
                        ended = telecom.endCall()
                    }
                }
            } catch (_: Exception) {
            }

            if (!ended) {
                try {
                    val m = Class.forName(tm.javaClass.name).getDeclaredMethod("getITelephony")
                    m.isAccessible = true
                    val telephonyInterface = m.invoke(tm)
                    val endMethod = Class.forName(telephonyInterface.javaClass.name).getDeclaredMethod("endCall")
                    endMethod.invoke(telephonyInterface)
                    ended = true
                } catch (_: Exception) {
                }
            }

            // Samsung/Exynos fallback: invoke ITelephony via service call transaction.
            if (!ended) {
                try {
                    val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "service call phone 5"))
                    p.waitFor()
                    if (tm.callState == TelephonyManager.CALL_STATE_IDLE) ended = true
                } catch (_: Exception) {
                }
            }

            if (!ended && tm.callState != TelephonyManager.CALL_STATE_IDLE) {
                if (CallNotificationHelper.endCall(this)) {
                    ended = true
                } else {
                    sendFeedback("برای قطع تماس در اندروید ۵، در تنظیمات گوشی اول مجوز پاسخ و قطع تماس را روشن کنید.")
                }
            }

            // Always tear down the audio bridge and reset state, even if the
            // carrier-level call could not be ended, to avoid a stuck/crashing host.
            try { callAudioRouter?.stopCallBridge() } catch (_: Exception) {}
            callAudioRouter = null
            CallNetworkGuard.endCall(this, "host-end-call")
            if (ended) {
                onHostLog?.invoke("تماس از گوشی دوم قطع شد.")
            } else {
                onHostLog?.invoke("قطع تماس از گوشی دوم انجام نشد؛ پل صوتی بسته شد.")
            }
        } catch (e: Exception) {
            try { callAudioRouter?.stopCallBridge() } catch (_: Exception) {}
            callAudioRouter = null
            try { CallNetworkGuard.endCall(this, "host-end-call") } catch (_: Exception) {}
            sendFeedback("خطا در قطع تماس: ${e.javaClass.simpleName}: ${e.message?.take(80)}")
        }
    }

    private fun rejectWaitingCallCompat() {
        val ok = try { CallNotificationHelper.rejectRingingCall() } catch (_: Exception) { false }
        if (ok) {
            CallWaitingManager.clearWaiting(this)
            sendFeedback("تماس دوم رد شد. تماس اول ادامه دارد.")
        } else {
            sendFeedback("رد تماس دوم ممکن نشد. مجوز Notification Listener گوشی اول را بررسی کنید.")
        }
    }

    private fun holdCallCompat() {
        // نگه‌داشتن تماس روی Android 5.1 بدون نقش Dialer عمومی نیست؛
        // شبکه هنگام پاسخ به تماس دوم معمولاً تماس اول را خودکار Hold می‌کند.
        sendFeedback("پاسخ به تماس دوم انجام شد. اگر اپراتور از Call Waiting پشتیبانی کند، تماس اول در انتظار می‌ماند.")
    }

    private fun swapCallsCompat() {
        sendFeedback("جابه‌جایی بین تماس‌ها در این نسخه نیازمند نقش Dialer پیش‌فرض روی گوشی اول است.")
    }

    /**
     * فقط ستون/مقدارهای امن را می‌پذیرد تا whereClause ارسالی از گوشی دوم
     * نتواند به دستور shell تزریق شود. اگر نامعتبر بود، عملیات Root اجرا نمی‌شود.
     */
    private fun safeWhereClause(where: String?): String? {
        if (where.isNullOrBlank()) return null
        if (where.length > 120) return null
        return if (where.matches(Regex("^[0-9A-Za-z_ .='+*#-]+$"))) where else null
    }

    @SuppressLint("MissingPermission")
    private fun rootContentDelete(uriStr: String, whereClause: String? = null) {
        try {
            val cmd = if (whereClause.isNullOrBlank()) {
                "content delete --uri $uriStr"
            } else {
                val safe = safeWhereClause(whereClause) ?: run {
                    onHostLog?.invoke("درخواست حذف نامعتبر رد شد (whereClause غیرمجاز).")
                    return
                }
                "content delete --uri $uriStr --where \"$safe\""
            }
            Runtime.getRuntime().exec(arrayOf("su", "-c", cmd)).waitFor()
        } catch (_: Exception) {}
    }

    private fun deleteCallLogCompat(json: JSONObject) {
        try {
            if (json.optBoolean("all", false)) {
                var del = 0
                try { del = contentResolver.delete(CallLog.Calls.CONTENT_URI, null, null) } catch (_: Exception) {}
                if (del == 0) rootContentDelete("content://call_log/calls")
                onHostLog?.invoke("تمام سابقه تماس‌ها روی گوشی اول پاک شد.")
            } else {
                val arr = json.optJSONArray("items")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val num = obj.optString("number")
                        val date = obj.optLong("date", 0L)
                        var del = 0
                        if (date > 0L) {
                            try {
                                del = contentResolver.delete(
                                    CallLog.Calls.CONTENT_URI,
                                    "${CallLog.Calls.NUMBER}=? AND ${CallLog.Calls.DATE}=?",
                                    arrayOf(num, date.toString())
                                )
                            } catch (_: Exception) {}
                            if (del == 0) rootContentDelete("content://call_log/calls", "date=$date")
                        } else if (num.isNotBlank()) {
                            try {
                                del = contentResolver.delete(
                                    CallLog.Calls.CONTENT_URI,
                                    "${CallLog.Calls.NUMBER}=?",
                                    arrayOf(num)
                                )
                            } catch (_: Exception) {}
                            if (del == 0) rootContentDelete("content://call_log/calls", "number='$num'")
                        }
                    }
                    onHostLog?.invoke("تماس‌های انتخاب‌شده روی گوشی اول حذف شدند.")
                }
            }
        } catch (e: Exception) {
            onHostLog?.invoke("خطا در حذف سابقه تماس: ${e.message}")
        }
    }

    private fun deleteCallLogCompatLegacyUnused(json: JSONObject) {
        try {
            if (json.optBoolean("all", false)) {
                contentResolver.delete(CallLog.Calls.CONTENT_URI, null, null)
                onHostLog?.invoke("تمام سابقه تماس‌ها روی گوشی اول پاک شد.")
            } else {
                val arr = json.optJSONArray("items")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val num = obj.optString("number")
                        val date = obj.optLong("date", 0L)
                        if (date > 0L) {
                            contentResolver.delete(
                                CallLog.Calls.CONTENT_URI,
                                "${CallLog.Calls.NUMBER}=? AND ${CallLog.Calls.DATE}=?",
                                arrayOf(num, date.toString())
                            )
                        } else if (num.isNotBlank()) {
                            contentResolver.delete(
                                CallLog.Calls.CONTENT_URI,
                                "${CallLog.Calls.NUMBER}=?",
                                arrayOf(num)
                            )
                        }
                    }
                    onHostLog?.invoke("تماس‌های انتخاب‌شده روی گوشی اول حذف شدند.")
                }
            }
        } catch (e: Exception) {
            onHostLog?.invoke("خطا در حذف سابقه تماس: ${e.message}")
        }
    }

    private var rootSmsAppOpGranted = false

    private fun ensureRootWriteSmsPermission() {
        if (rootSmsAppOpGranted) return
        try {
            val pkg = packageName
            val cmd = "appops set $pkg 15 allow; appops set $pkg WRITE_SMS allow"
            Runtime.getRuntime().exec(arrayOf("su", "-c", cmd)).waitFor()
            rootSmsAppOpGranted = true
        } catch (_: Exception) {}
    }

    private fun rootDeleteSmsIds(ids: List<Long>) {
        if (ids.isEmpty()) return
        try {
            val cmds = ids.joinToString("; ") { id -> "content delete --uri content://sms/$id" }
            Runtime.getRuntime().exec(arrayOf("su", "-c", cmds)).waitFor()
        } catch (_: Exception) {}
    }

    /** ذخیره یا برداشتن بلاک یک شماره؛ روی گوشی اول اعمال می‌شود. */
    private fun blockNumberCompat(json: JSONObject) {
        try {
            val number = json.optString("number")
            if (number.isBlank()) return
            val blocked = json.optBoolean("blocked", true)
            if (blocked) BlockedNumbers.block(this, number) else BlockedNumbers.unblock(this, number)
            onHostLog?.invoke(if (blocked) "شماره $number بلاک شد" else "بلاک $number برداشته شد")
        } catch (_: Exception) {}
    }

    /** «خوانده‌شده» کردن پیامک‌های یک شماره روی گوشی اول. */
    private fun markSmsReadCompat(json: JSONObject) {
        try {
            val addr = json.optString("address").trim()
            if (addr.isBlank()) return
            val tail = addr.filter { it.isDigit() }.let { if (it.length >= 7) it.takeLast(10) else addr }
            val values = android.content.ContentValues().apply { put("read", 1) }
            val smsUri = Uri.parse("content://sms")
            var updated = 0
            try {
                updated = contentResolver.update(smsUri, values, "address LIKE ? AND read = 0", arrayOf("%$tail%"))
            } catch (_: Exception) {}
            if (updated == 0) {
                ensureRootWriteSmsPermission()
                val ids = mutableListOf<Long>()
                try {
                    contentResolver.query(
                        smsUri, arrayOf("_id"),
                        "address LIKE ? AND read = 0", arrayOf("%$tail%"), null
                    )?.use { c ->
                        while (c.moveToNext()) ids.add(c.getLong(0))
                    }
                } catch (_: Exception) {}
                for (id in ids) {
                    try {
                        contentResolver.update(
                            android.content.ContentUris.withAppendedId(smsUri, id), values, null, null
                        )
                        updated++
                    } catch (_: Exception) {}
                }
            }
            // Fallback via root shell if content provider did not update anything.
            if (updated == 0) {
                try {
                    val escapedTail = tail.replace("'", "")
                    val cmd = "content update --uri content://sms --bind read:i:1 --where \"address LIKE '%$escapedTail%' AND read=0\""
                    Runtime.getRuntime().exec(arrayOf("su", "-c", cmd)).waitFor()
                    updated = 1
                } catch (_: Exception) {}
            }
            onHostLog?.invoke("خوانده‌شده شد: $updated پیامک از $addr")
        } catch (_: Exception) {}
    }

    private fun deleteSmsCompat(json: JSONObject) {
        try {
            ensureRootWriteSmsPermission()
            val smsUri = Uri.parse("content://sms")
            if (json.optBoolean("all", false)) {
                var deleted = 0
                try { deleted = contentResolver.delete(smsUri, null, null) } catch (_: Exception) {}
                if (deleted == 0) {
                    val allIds = mutableListOf<Long>()
                    contentResolver.query(smsUri, arrayOf("_id"), null, null, null)?.use { c ->
                        while (c.moveToNext()) allIds.add(c.getLong(0))
                    }
                    if (allIds.isNotEmpty()) {
                        rootDeleteSmsIds(allIds)
                    } else {
                        rootContentDelete("content://sms")
                    }
                }
                onHostLog?.invoke("تمام پیامک‌ها از گوشی اول حذف شدند")
                return
            }

            if (json.optBoolean("single", false)) {
                val addr = json.optString("address")
                val ts = json.optLong("timestamp", 0L)
                val body = json.optString("body", "")
                val tail = addr.filter { it.isDigit() }.let { if (it.length >= 7) it.takeLast(10) else addr }
                var deletedCount = 0
                val matchedIds = mutableListOf<Long>()

                if (ts > 0L) {
                    val minTs = ts - 20_000L
                    val maxTs = ts + 20_000L
                    contentResolver.query(
                        smsUri,
                        arrayOf("_id", "address", "body", "date"),
                        "date BETWEEN ? AND ?",
                        arrayOf(minTs.toString(), maxTs.toString()),
                        null
                    )?.use { c ->
                        while (c.moveToNext()) {
                            val id = c.getLong(0)
                            val rowAddr = c.getString(1) ?: ""
                            val rowBody = c.getString(2) ?: ""
                            val rowTail = rowAddr.filter { it.isDigit() }.let { if (it.length >= 7) it.takeLast(10) else rowAddr }
                            if ((rowAddr == addr || (tail.isNotEmpty() && rowTail == tail)) &&
                                (body.isBlank() || rowBody.trim() == body.trim())
                            ) {
                                matchedIds.add(id)
                                try {
                                    deletedCount += contentResolver.delete(Uri.parse("content://sms/$id"), null, null)
                                } catch (_: Exception) {}
                            }
                        }
                    }
                }
                if (matchedIds.isEmpty() && body.isNotBlank() && tail.isNotEmpty()) {
                    contentResolver.query(smsUri, arrayOf("_id", "address", "body"), null, null, "date DESC LIMIT 150")?.use { c ->
                        while (c.moveToNext()) {
                            val id = c.getLong(0)
                            val rowAddr = c.getString(1) ?: ""
                            val rowBody = c.getString(2) ?: ""
                            val rowTail = rowAddr.filter { it.isDigit() }.let { if (it.length >= 7) it.takeLast(10) else rowAddr }
                            if (rowTail == tail && rowBody.trim() == body.trim()) {
                                matchedIds.add(id)
                                try {
                                    deletedCount += contentResolver.delete(Uri.parse("content://sms/$id"), null, null)
                                } catch (_: Exception) {}
                                break
                            }
                        }
                    }
                }
                if (deletedCount == 0 && matchedIds.isNotEmpty()) {
                    rootDeleteSmsIds(matchedIds)
                }
                onHostLog?.invoke("حذف پیامک تکی از گوشی اول انجام شد (${matchedIds.size} مورد)")
                return
            }

            val arr = json.optJSONArray("addresses")
            if (arr != null) {
                var totalDeleted = 0
                val fallbackIds = mutableListOf<Long>()
                for (i in 0 until arr.length()) {
                    val addr = arr.optString(i)
                    if (addr.isBlank()) continue
                    val digits = addr.filter { it.isDigit() }
                    val tail = if (digits.length >= 7) digits.takeLast(10) else addr

                    val threadIds = mutableListOf<Long>()
                    contentResolver.query(smsUri, arrayOf("_id", "address"), null, null, null)?.use { c ->
                        while (c.moveToNext()) {
                            val id = c.getLong(0)
                            val rowAddr = c.getString(1) ?: ""
                            val rowDigits = rowAddr.filter { it.isDigit() }
                            val rowTail = if (rowDigits.length >= 7) rowDigits.takeLast(10) else rowAddr
                            if (rowAddr == addr || (tail.isNotEmpty() && rowTail == tail)) {
                                threadIds.add(id)
                            }
                        }
                    }

                    for (id in threadIds) {
                        var d = 0
                        try { d = contentResolver.delete(Uri.parse("content://sms/$id"), null, null) } catch (_: Exception) {}
                        if (d > 0) totalDeleted += d else fallbackIds.add(id)
                    }
                }
                if (fallbackIds.isNotEmpty()) {
                    rootDeleteSmsIds(fallbackIds)
                }
                onHostLog?.invoke("گفت‌وگوهای انتخاب‌شده از گوشی اول حذف شدند")
            }
        } catch (e: Exception) {
            onHostLog?.invoke("خطا در حذف پیامک روی گوشی اول: ${e.message}")
        }
    }

    private fun ringHostLoudly() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            am.setStreamVolume(AudioManager.STREAM_ALARM, maxVol, 0)
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val mp = MediaPlayer().apply {
                setDataSource(this@HostBridgeService, uri)
                @Suppress("DEPRECATION")
                setAudioStreamType(AudioManager.STREAM_ALARM)
                isLooping = true
                prepare()
                start()
            }
            onHostLog?.invoke("زنگ پیدا کردن گوشی اول فعال شد (۸ ثانیه)")
            sendFeedback("گوشی اول به مدت ۸ ثانیه با حداکثر صدا زنگ می‌زند...")
            Handler(Looper.getMainLooper()).postDelayed({
                try {
                    mp.stop()
                    mp.release()
                } catch (_: Exception) {
                }
            }, 8000L)
        } catch (e: Exception) {
            sendFeedback("خطا در پخش زنگ گوشی اول: ${e.message}")
        }
    }

    private fun sendFeedback(message: String) {
        val res = JSONObject().apply {
            put("type", "SYSTEM_MSG")
            put("message", message)
        }
        sendEncryptedToClients(res.toString())
    }

    fun sendEncryptedToClients(plainJson: String) {
        try {
            val encrypted = CryptoHelper.encrypt(plainJson, aesKey)
            offlineServer?.sendToAllClients(encrypted)
            btServer?.sendToAllClients(encrypted)
        } catch (_: Exception) {
        }
    }

    private fun startForegroundNotification() {
        val channelId = "bridge_service_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Samen Pro Host", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setContentTitle("Samen Pro v11.0 (میزبان فعال)")
            .setContentText("IP: ${getLocalIpAddress()} | پورت 8888 | پروکسی 8080")
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .build()
        startForeground(101, notification)
    }

    /**
     * اگر کاربر برنامه را از تب‌های اخیر حذف کند، سرویس میزبان نباید خاموش شود.
     * این کار باعث می‌شد پس از مدتی اتصال گوشی دوم قطع و سرویس کاشته شود.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        try {
            val restart = Intent(applicationContext, HostBridgeService::class.java)
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pi = PendingIntent.getService(this, 9901, restart, flags)
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.set(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 1500L, pi)
        } catch (_: Exception) {
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        statusLoopRunning = false
        discoveryManager.stopHostBroadcast()
        offlineServer?.stop()
        offlineServer = null
        btServer?.stop()
        btServer = null
        httpProxy?.stop()
        httpProxy = null
        callAudioRouter?.stopCallBridge()
        try { dynamicSmsReceiver?.let { unregisterReceiver(it) } } catch (_: Exception) {}
        try { dynamicCallReceiver?.let { unregisterReceiver(it) } } catch (_: Exception) {}
        try { smsStatusReceiver?.let { unregisterReceiver(it) } } catch (_: Exception) {}
        try { smsObserver?.let { contentResolver.unregisterContentObserver(it) } } catch (_: Exception) {}
        try { if (multicastLock?.isHeld == true) multicastLock?.release() } catch (_: Exception) {}
        try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (_: Exception) {}
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        isRunning = false
        // Do not clear was_host_running here: if Android kills the service during a call,
        // we still want BootReceiver/MainActivity/CallReceiver to restart it.
        // was_host_running is cleared only when the user explicitly stops the service.
        try {
            if (getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).getBoolean("was_host_running", false)) {
                val restart = Intent(applicationContext, HostBridgeService::class.java)
                val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                } else {
                    PendingIntent.FLAG_UPDATE_CURRENT
                }
                val pi = PendingIntent.getService(this, 9902, restart, flags)
                val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
                am.set(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 2000L, pi)
            }
        } catch (_: Exception) {}
        instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private var btTetheringActive = false

    private fun isBluetoothTetheringEnabledHost(): Boolean = btTetheringActive

    @android.annotation.SuppressLint("MissingPermission")
    private fun toggleBluetoothTetheringHost(enable: Boolean) {
        var success = false
        try {
            val adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
            if (adapter != null) {
                if (enable && !adapter.isEnabled) adapter.enable()
                adapter.getProfileProxy(this, object : android.bluetooth.BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: android.bluetooth.BluetoothProfile) {
                        try {
                            val m = proxy.javaClass.getMethod("setBluetoothTethering", Boolean::class.javaPrimitiveType)
                            m.invoke(proxy, enable)
                            btTetheringActive = enable
                        } catch (_: Exception) {}
                        adapter.closeProfileProxy(profile, proxy)
                    }
                    override fun onServiceDisconnected(profile: Int) {}
                }, 5) // BluetoothProfile.PAN = 5
                success = true
                btTetheringActive = enable
            }
        } catch (_: Exception) {}

        if (!success) {
            try {
                val cmd = if (enable) {
                    "service call connectivity 33 i32 2 s16 com.bridge.itell"
                } else {
                    "service call connectivity 34 i32 2 s16 com.bridge.itell"
                }
                Runtime.getRuntime().exec(arrayOf("su", "-c", cmd)).waitFor()
                btTetheringActive = enable
            } catch (_: Exception) {}
        }

        val label = if (enable) "اشتراک اینترنت بلوتوث گوشی اول روشن شد 🔵" else "اشتراک اینترنت بلوتوث خاموش شد ⛔"
        onHostLog?.invoke(label)
        sendFeedback(label)
        sendHostStatus()
    }
}
