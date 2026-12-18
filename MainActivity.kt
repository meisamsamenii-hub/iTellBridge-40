package com.bridge.itell

import android.Manifest
import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

data class SmsItem(val address: String, val body: String, val timestamp: Long, val isOutgoing: Boolean, var status: String = "")
data class CallLogItem(val number: String, val name: String, val type: Int, val date: Long, val duration: Long)

class MainActivity : AppCompatActivity() {

    // پالت رنگی مدرن (Deep Slate & Neon Cyan/Emerald)
    private val colBg = Color.parseColor("#090E1A")
    private val colSurface = Color.parseColor("#111827")
    private val colCard = Color.parseColor("#1E293B")
    private val colCardLight = Color.parseColor("#273549")
    private val colAccent = Color.parseColor("#38BDF8")
    private val colGreen = Color.parseColor("#10B981")
    private val colRed = Color.parseColor("#EF4444")
    private val colAmber = Color.parseColor("#F59E0B")
    private val colPurple = Color.parseColor("#8B5CF6")
    private val colText = Color.parseColor("#F8FAFC")
    private val colSubText = Color.parseColor("#94A3B8")

    private lateinit var contactsManager: ContactsManager
    private lateinit var licenseManager: LicenseManager
    private lateinit var roleManager: RoleOnboardingManager
    private lateinit var dashboardPro: DashboardProManager
    private lateinit var callLogPro: CallLogProManager
    private lateinit var smsUiManager: SmsUiManager

    private var deviceRole: Int = RoleOnboardingManager.ROLE_CLIENT
    private var licenseLockOverlay: View? = null
    private var lastRevokeCheckMs: Long = 0L
    private val discoveryManager = DiscoveryManager()
    private val discoveredHosts = LinkedHashMap<String, DiscoveredHost>()

    @Volatile private var isConnected = false
    @Volatile private var userManuallyDisconnected = false
    private var bluetoothHeadsetMode = false
    private var connectedHostIp = ""
    private var callAudioRouter: CallAudioRouter? = null
    private var callAudioFocusReq: android.media.AudioFocusRequest? = null

    private val allSms = java.util.concurrent.CopyOnWriteArrayList<SmsItem>()
    private val callLogs = java.util.concurrent.CopyOnWriteArrayList<CallLogItem>()
    private var activeTab = 0
    private var selectedSimSlot = -1
    private var sim1Label = "سیم‌کارت ۱"
    private var sim2Label = "سیم‌کارت ۲"
    private var activeUssdDialog: AlertDialog? = null

    // تایمر تماس زنده
    private val uiHandler = Handler(Looper.getMainLooper())
    private var callStartTimeMs = 0L
    private var isCallTimerRunning = false
    private var isSpeakerOn = false
    private var isMicMuted = false

    // ویوهای سراسری
    private lateinit var rootFrame: FrameLayout
    private lateinit var statusBadge: TextView
    private lateinit var contentContainer: FrameLayout
    private val navButtons = mutableListOf<TextView>()

    // صفحه تمام‌صفحه تماس (In-Call Screen)
    private lateinit var inCallOverlay: LinearLayout
    private lateinit var inCallAvatar: TextView
    private lateinit var inCallName: TextView
    private lateinit var inCallNumber: TextView
    private lateinit var inCallStatus: TextView
    private lateinit var btnInCallAnswer: TextView
    private lateinit var btnInCallRejectSms: TextView
    private lateinit var btnInCallMute: TextView
    private lateinit var btnInCallEarpiece: TextView
    private lateinit var btnInCallSpeaker: TextView
    private lateinit var btnInCallBluetooth: TextView
    private lateinit var inCallQualityTv: TextView
    private lateinit var inCallDuplexTv: TextView
    private var selectedAudioRoute: Int = CallAudioRouter.ROUTE_EARPIECE

    // تب‌ها
    private lateinit var tabDashboard: View
    private lateinit var tabCalls: View
    private lateinit var tabSms: View
    private lateinit var tabContacts: View
    private lateinit var tabLogs: View

    // کنترل‌های تب مخاطبین و گزارشات
    private lateinit var contactSearchInput: EditText
    private lateinit var contactsListContainer: LinearLayout
    private lateinit var logText: TextView

    private val callTimerRunnable = object : Runnable {
        override fun run() {
            if (!isCallTimerRunning) return
            val elapsedSec = (System.currentTimeMillis() - callStartTimeMs) / 1000
            val min = elapsedSec / 60
            val sec = elapsedSec % 60
            inCallStatus.text = String.format(Locale.US, "در حال مکالمه • %02d:%02d", min, sec)
            uiHandler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val msg = "${throwable.javaClass.simpleName}: ${throwable.message} (${throwable.stackTrace.firstOrNull()})"
                getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit().putString("last_crash", msg).apply()
            } catch (_: Exception) {}
            prevHandler?.uncaughtException(thread, throwable)
        }

        applyLockScreenFlags()
        contactsManager = ContactsManager(this)
        licenseManager = LicenseManager(this)
        roleManager = RoleOnboardingManager(this)
        createNotificationChannels()
        requestAllPermissions()

        bluetoothHeadsetMode = !getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).getBoolean("direct_wifi_voice_v96", true)
        selectedSimSlot = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).getInt("selected_sim_slot", -1)

        rootFrame = FrameLayout(this).apply {
            setBackgroundColor(colBg)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        // اگر لایسنس فعال است ولی هنوز نقش گوشی انتخاب نشده، ویزارد انتخاب نقش نمایش داده شود
        val savedRole = roleManager.getSavedRole()
        if (licenseManager.isActivated() && savedRole == RoleOnboardingManager.ROLE_UNSET) {
            val obView = roleManager.buildOnboardingView { recreate() }
            rootFrame.addView(obView)
            setContentView(rootFrame)
            CommercialThemeEngine.applyFontRecursively(this, rootFrame)
            checkRemoteRevocationNow(force = true)
            return
        }

        deviceRole = if (savedRole == RoleOnboardingManager.ROLE_HOST) {
            RoleOnboardingManager.ROLE_HOST
        } else {
            RoleOnboardingManager.ROLE_CLIENT
        }

        val mainLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        mainLayout.addView(buildHeader())

        contentContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        tabDashboard = buildDashboardTabV6()
        tabCalls = buildCallsTabV6()
        tabSms = buildSmsTabV6()
        tabContacts = buildContactsTab()
        tabLogs = buildLogsTab()

        contentContainer.addView(tabDashboard)
        contentContainer.addView(tabCalls)
        contentContainer.addView(tabSms)
        contentContainer.addView(tabContacts)
        contentContainer.addView(tabLogs)
        mainLayout.addView(contentContainer)
        mainLayout.addView(buildBottomNav())

        rootFrame.addView(mainLayout)

        inCallOverlay = buildInCallOverlay()
        inCallOverlay.visibility = View.GONE
        rootFrame.addView(inCallOverlay)

        if (!licenseManager.isActivated()) {
            showLicenseLockScreen(null)
        } else {
            checkRemoteRevocationNow(force = true)
        }

        setContentView(rootFrame)
        CommercialThemeEngine.applyFontRecursively(this, rootFrame)
        switchTab(0)
        updateSmsNavBadge()

        HostBridgeService.onHostLog = { msg -> appendLog(msg) }
        bindClientServiceCallbacks()
        startAutoDiscovery()
        if (deviceRole == RoleOnboardingManager.ROLE_CLIENT && !ClientBridgeService.isRunning) {
            val prefs = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
            val savedIp = prefs.getString("host_ip", "") ?: ""
            val savedBt = prefs.getString("bt_mac", "") ?: ""
            if (savedIp.isNotBlank()) {
                connectToHost(savedIp)
            } else if (savedBt.isNotBlank()) {
                connectToHostBluetooth(savedBt, "Host")
            }
        }
        handleIncomingCallIntent(intent)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (activeTab == 2 && ::smsUiManager.isInitialized && smsUiManager.handleBackPress()) {
            return
        }
        if (activeTab == 1 && ::callLogPro.isInitialized && callLogPro.handleBackPress()) {
            return
        }
        if (activeTab != 0) {
            switchTab(0)
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    private fun applyLockScreenFlags() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingCallIntent(intent)
    }

    private fun handleIncomingCallIntent(intent: Intent?) {
        val directDial = intent?.getStringExtra("EXTRA_DIRECT_DIAL_NUMBER")
        if (!directDial.isNullOrBlank()) {
            intent.removeExtra("EXTRA_DIRECT_DIAL_NUMBER")
            showInCallScreen(directDial, isIncoming = false)
            if (!bluetoothHeadsetMode) {
                sendStartAudioCommandToHost()
                startLocalAudioBridge()
            }
            return
        }
        val number = intent?.getStringExtra(ClientBridgeService.EXTRA_INCOMING_CALL_NUMBER)
        if (!number.isNullOrBlank()) {
            applyLockScreenFlags()
            showInCallScreen(number, isIncoming = true)
            intent.removeExtra(ClientBridgeService.EXTRA_INCOMING_CALL_NUMBER)
            return
        }
        val openTab = intent?.getIntExtra("OPEN_TAB_INDEX", -1) ?: -1
        if (openTab in 0..4) {
            intent?.removeExtra("OPEN_TAB_INDEX")
            switchTab(openTab)
            val senderPhone = intent?.getStringExtra("OPEN_SMS_SENDER") ?: ""
            if (openTab == 2 && senderPhone.isNotBlank() && ::smsUiManager.isInitialized) {
                intent?.removeExtra("OPEN_SMS_SENDER")
                smsUiManager.openChatWith(senderPhone)
            }
        }
    }

    private fun bindClientServiceCallbacks() {
        ClientBridgeService.onEventReceived = { json -> handleHostEvent(json) }
        ClientBridgeService.onLog = { msg -> appendLog(msg) }
        ClientBridgeService.onStateChanged = { connected, ip ->
            isConnected = connected
            connectedHostIp = if (connected) ip else connectedHostIp
            runOnUiThread {
                if (connected) {
                    updateBadge("● متصل", colGreen)
                    if (::dashboardPro.isInitialized) {
                        dashboardPro.updateConnectionState(true, "متصل", "ارتباط امن با گوشی اول برقرار است ($ip)")
                        dashboardPro.showSelfHealingAlert(null)
                    }
                } else if (!ClientBridgeService.userManuallyDisconnected) {
                    updateBadge("● تلاش مجدد...", colAmber)
                    if (::dashboardPro.isInitialized) {
                        dashboardPro.updateConnectionState(false, "تلاش مجدد", "سرویس پس‌زمینه در حال اتصال مجدد خودکار...")
                    }
                } else {
                    updateBadge("● آفلاین", colRed)
                    if (::dashboardPro.isInitialized) {
                        dashboardPro.updateConnectionState(false, "آفلاین", "اتصال به صورت دستی قطع شده است.")
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::dashboardPro.isInitialized) return
        bindClientServiceCallbacks()
        updateSmsNavBadge()
        ClientBridgeService.updateAppIconBadge(this)
        if (::smsUiManager.isInitialized) smsUiManager.refreshThreads()
        isConnected = ClientBridgeService.isConnected
        connectedHostIp = ClientBridgeService.connectedHostIp
        if (deviceRole == RoleOnboardingManager.ROLE_HOST && HostBridgeService.isRunning) {
            updateBadge("● میزبان فعال", colGreen)
            dashboardPro.updateConnectionState(
                true,
                "گوشی اول فعال",
                "IP محلی: ${HostBridgeService.getLocalIpAddress()} • آماده اتصال گوشی دوم"
            )
        } else if (isConnected) {
            updateBadge("● متصل", colGreen)
            sendEncryptedToHost(JSONObject().put("type", "CMD_PING").toString())
            sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_SMS").toString())
            sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_CALLLOG").toString())
            if (contactsManager.getContacts().isEmpty()) {
                sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_CONTACTS").toString())
            }
        }
        if (licenseManager.isActivated()) {
            checkRemoteRevocationNow(force = false)
        }
    }

    override fun onDestroy() {
        discoveryManager.stopClientDiscovery()
        isCallTimerRunning = false
        super.onDestroy()
    }

    private fun startAutoDiscovery() {
        discoveryManager.startClientDiscovery { host ->
            val myIp = HostBridgeService.getLocalIpAddress()
            if (host.ip == myIp && HostBridgeService.isRunning) return@startClientDiscovery
            discoveredHosts[host.ip] = host
            if (deviceRole == RoleOnboardingManager.ROLE_CLIENT && !isConnected && !userManuallyDisconnected) {
                runOnUiThread {
                    connectToHost(host.ip)
                }
            }
        }
    }

    // ==================== هدر بالا ====================
    private fun buildHeader(): View {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(colSurface)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "Samen Pro"
            textSize = 18f
            setTextColor(colText)
            setTypeface(null, Typeface.BOLD)
        })
        titleCol.addView(TextView(this).apply {
            text = if (deviceRole == RoleOnboardingManager.ROLE_HOST) "گوشی اول • سیم‌کارت" else "گوشی دوم • اصلی"
            textSize = 11f
            setTextColor(colSubText)
        })

        statusBadge = TextView(this).apply {
            text = "● آفلاین"
            textSize = 11.5f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(12), dp(5), dp(12), dp(5))
            background = roundedBg(colRed, 20)
        }

        header.addView(titleCol)
        header.addView(statusBadge)
        return header
    }

    // ==================== تب ۱: داشبورد خلوت نسخه ۶.۰ + منوی تنظیمات ====================
    private fun buildDashboardTabV6(): View {
        val isHost = (deviceRole == RoleOnboardingManager.ROLE_HOST)
        dashboardPro = DashboardProManager(
            context = this,
            isHostRole = isHost,
            onToggleService = {
                if (isHost) {
                    val intent = Intent(this, HostBridgeService::class.java)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
                    else startService(intent)
                    updateBadge("● میزبان فعال", colGreen)
                    dashboardPro.updateConnectionState(
                        true,
                        "گوشی اول فعال",
                        "IP محلی: ${HostBridgeService.getLocalIpAddress()} • آماده اتصال گوشی دوم"
                    )
                    appendLog("سرویس میزبان (گوشی اول) فعال شد.")
                } else {
                    val firstHost = discoveredHosts.values.firstOrNull()?.ip
                    val savedIp = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).getString("host_ip", "") ?: ""
                    val targetIp = firstHost ?: savedIp
                    if (targetIp.isNotBlank()) {
                        connectToHost(targetIp)
                    } else {
                        showConnectionPickerDialog()
                    }
                }
            },
            onToggleHostData = { enable ->
                if (!isConnected) {
                    Toast.makeText(this, "ابتدا به گوشی اول متصل شوید", Toast.LENGTH_SHORT).show()
                } else {
                    sendEncryptedToHost(JSONObject().put("type", "CMD_SET_MOBILE_DATA").put("enable", enable).toString())
                    Toast.makeText(this, if (enable) "درخواست روشن کردن اینترنت گوشی اول ارسال شد..." else "درخواست خاموش کردن اینترنت گوشی اول ارسال شد...", Toast.LENGTH_SHORT).show()
                }
            },
            onToggleHostHotspot = { enable ->
                if (!isConnected) {
                    Toast.makeText(this, "ابتدا به گوشی اول متصل شوید", Toast.LENGTH_SHORT).show()
                } else {
                    sendEncryptedToHost(JSONObject().put("type", "CMD_SET_HOTSPOT").put("enable", enable).toString())
                    Toast.makeText(this, if (enable) "درخواست روشن کردن هات‌اسپات گوشی اول ارسال شد..." else "درخواست خاموش کردن هات‌اسپات گوشی اول ارسال شد...", Toast.LENGTH_SHORT).show()
                }
            },
            onToggleHostBtTether = { enable ->
                if (!isConnected) {
                    Toast.makeText(this, "ابتدا به گوشی اول متصل شوید", Toast.LENGTH_SHORT).show()
                } else {
                    sendEncryptedToHost(JSONObject().put("type", "CMD_SET_BT_TETHERING").put("enable", enable).toString())
                    val msg = if (enable) {
                        "اینترنت بلوتوث گوشی اول فعال شد 🔵 (در تنظیمات بلوتوث این گوشی گزینه Internet access را روشن کنید)"
                    } else {
                        "اشتراک اینترنت بلوتوث خاموش شد"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            },
            onOpenSettingsMenu = {
                showProSettingsDialog()
            }
        )
        return dashboardPro.buildRootView()
    }

    private val audioReportRequest = 26315
    private var audioScanRunning = false

    private fun showJ2AudioCheck() {
        if (audioScanRunning) {
            Toast.makeText(this, "بررسی در حال اجراست", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("بررسی سیستم صوتی J2")
            .setMessage("وضعیت فعلی را انتخاب کنید. با مجوز SuperSU فقط مشخصات سخت‌افزار و مسیرهای صدا خوانده می‌شود. هیچ صدایی ضبط یا ارسال نمی‌شود. هنگام بررسی برنامه را باز نگه دارید.")
            .setPositiveButton("حین تماس") { _, _ -> collectJ2Report("call") }
            .setNegativeButton("بدون تماس") { _, _ -> collectJ2Report("idle") }
            .setNeutralButton("لغو", null).show()
    }

    private fun collectJ2Report(stage: String) {
        audioScanRunning = true
        Toast.makeText(this, "در حال بررسی… در صورت درخواست، دسترسی SuperSU را تأیید کنید.", Toast.LENGTH_LONG).show()
        kotlin.concurrent.thread(name = "J2AudioCheck") {
            val result = runCatching {
                val script = """
                    PATH=/system/bin:/system/xbin:/vendor/bin
                    export PATH
                    id
                    getprop ro.board.platform
                    getprop ro.hardware
                    for f in /proc/asound/cards /proc/asound/pcm /proc/asound/card*/pcm*/sub*/hw_params; do
                        if [ -r "${'$'}f" ]; then echo "${'$'}f"; cat "${'$'}f"; fi
                    done
                    ls /dev/snd /system/lib/hw/audio* /system/etc/*mixer*
                    for f in /system/etc/audio_policy.conf /system/etc/*mixer*.xml /vendor/etc/*mixer*.xml; do
                        if [ -r "${'$'}f" ]; then
                            echo "${'$'}f"
                            grep -iE 'voice|telephony|incall|in.call|call.rec|modem' "${'$'}f"
                        fi
                    done
                    if command -v tinymix >/dev/null 2>&1; then tinymix; else echo 'tinymix unavailable'; fi
                    echo J2_SCAN_DONE
                """.trimIndent()
                val process = ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
                val watchdog = java.util.Timer(true)
                try {
                    watchdog.schedule(object : java.util.TimerTask() {
                        override fun run() { process.destroy() }
                    }, 45000L)
                    process.outputStream.close()
                    val output = process.inputStream.bufferedReader().use { it.readText() }
                    check(process.waitFor() == 0 && output.contains("uid=0") && output.contains("J2_SCAN_DONE")) {
                        "مجوز روت تأیید نشد یا بررسی کامل نشد. تنظیمات SuperSU را بررسی کنید."
                    }
                    val report = "J2 audio / manual stage=$stage\nModel=${Build.MODEL}\nBuild=${Build.DISPLAY}\nAndroid=${Build.VERSION.RELEASE}\n$output"
                    java.io.File(cacheDir, "j2-audio-report.txt").writeText(report)
                    report
                } finally {
                    watchdog.cancel()
                    process.destroy()
                }
            }
            runOnUiThread {
                audioScanRunning = false
                if (!isFinishing && !isDestroyed) {
                    result.onSuccess { report ->
                        AlertDialog.Builder(this)
                            .setTitle("گزارش صوتی J2")
                            .setMessage(report)
                            .setNegativeButton("بستن", null)
                            .setNeutralButton("کپی") { _, _ ->
                                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("J2", report))
                                Toast.makeText(this, "گزارش کپی شد", Toast.LENGTH_SHORT).show()
                            }
                            .setPositiveButton("ذخیره") { _, _ ->
                                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                    addCategory(Intent.CATEGORY_OPENABLE)
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TITLE, "J2-$stage.txt")
                                }
                                try {
                                    startActivityForResult(intent, audioReportRequest)
                                } catch (_: android.content.ActivityNotFoundException) {
                                    Toast.makeText(this, "انتخابگر فایل در دسترس نیست. از گزینه کپی استفاده کنید.", Toast.LENGTH_LONG).show()
                                }
                            }.show()
                    }.onFailure {
                        Toast.makeText(this, "خطای بررسی J2 — ${it.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    @Deprecated("Legacy document picker for the J2 report")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != audioReportRequest || resultCode != android.app.Activity.RESULT_OK) return
        val uri = data?.data ?: return
        kotlin.concurrent.thread(name = "J2ReportSave") {
            val message = try {
                val file = java.io.File(cacheDir, "j2-audio-report.txt")
                file.inputStream().use { input ->
                    checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { output -> input.copyTo(output) }
                }
                file.delete()
                "گزارش ذخیره شد"
            } catch (_: Exception) {
                "ذخیره انجام نشد. دوباره بررسی کنید یا از گزینه کپی استفاده کنید."
            }
            runOnUiThread { Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show() }
        }
    }

    private fun showProSettingsDialog() {
        val isHost = (deviceRole == RoleOnboardingManager.ROLE_HOST)
        val items = mutableListOf<String>()
        val echoNow = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).getInt("echo_mode", CallAudioRouter.ECHO_AUTO)
        val echoLabel = when (echoNow) {
            CallAudioRouter.ECHO_STRONG -> "قوی"
            CallAudioRouter.ECHO_OFF -> "خاموش"
            else -> "خودکار"
        }
        items.add("🎙️ حذف اکوی مکالمه: $echoLabel (برای تغییر لمس کنید)")
        if (!isHost) {
            val audioModeLabel = if (bluetoothHeadsetMode) "🎧 حالت صدا: هندزفری بلوتوث (تغییر به بدون هندزفری)" else "🔊 حالت صدا: مستقیم روی شبکه (تغییر به هندزفری)"
            items.add(audioModeLabel)
            items.add("🔔 پیدا کردن گوشی اول (زنگ هشدار)")
            items.add("🔄 همگام‌سازی کامل پیامک‌ها و تماس‌ها")
            items.add("📷 اسکن QR / وارد کردن کد اتصال سریع")
            items.add("📶 اتصال از طریق وای‌فای / بلوتوث / IP دستی")
            items.add("📱 انتخاب سیم‌کارت پیش‌فرض ($sim1Label / $sim2Label)")
            items.add("🔄 سوئیچ هوشمند وای‌فای ↔ بلوتوث")
            items.add("💬 همگام‌سازی کامل با اپ پیامک گوشی (Default SMS)")
            items.add("📞 اتصال به اپ تلفن گوشی (شماره‌گیری مستقیم)")
            items.add("🖼 مجوز نمایش تمام‌صفحه تماس")
            items.add("⛔ قطع دستی اتصال")
        } else {
            items.add("بررسی سیستم صوتی J2")
            items.add("📷 نمایش کد QR اتصال سریع برای گوشی دوم")
            items.add("📡 فعال‌سازی خواندن کدهای USSD (Accessibility)")
            items.add("🔔 مجوز پاسخ و قطع تماس (مخصوص اندروید ۵ تا ۸)")
        }
        if (!isHost) {
            items.add("💾 پشتیبان‌گیری و خروجی پیامک‌ها و مخاطبین")
        }
        items.add("🔓 رفع محدودیت باتری در قفل صفحه")
        items.add("🔁 تغییر نقش گوشی (گوشی اول ↔ گوشی دوم)")
        items.add("📖 راهنمای سریع راه‌اندازی")
        items.add("ℹ️ درباره ما و اطلاعات لایسنس")

        AlertDialog.Builder(this)
            .setTitle("⚙️ تنظیمات Samen Pro")
            .setItems(items.toTypedArray()) { _, which ->
                val chosen = items[which]
                when {
                    isHost && chosen == "بررسی سیستم صوتی J2" -> showJ2AudioCheck()
                    chosen.contains("حذف اکوی مکالمه") -> {
                        val prefs = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
                        val next = (prefs.getInt("echo_mode", CallAudioRouter.ECHO_AUTO) + 1) % 3
                        prefs.edit().putInt("echo_mode", next).apply()
                        val msg = when (next) {
                            CallAudioRouter.ECHO_STRONG -> "حذف اکو: قوی (از مکالمه بعدی اعمال می‌شود)"
                            CallAudioRouter.ECHO_OFF -> "حذف اکو: خاموش (از مکالمه بعدی اعمال می‌شود)"
                            else -> "حذف اکو: خودکار (از مکالمه بعدی اعمال می‌شود)"
                        }
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    }
                    chosen.contains("حالت صدا:") -> {
                        bluetoothHeadsetMode = !bluetoothHeadsetMode
                        getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit()
                            .putBoolean("bt_headset_mode", bluetoothHeadsetMode)
                            .putBoolean("direct_wifi_voice_v96", !bluetoothHeadsetMode).apply()
                        val label = if (bluetoothHeadsetMode) "🎧 حالت هندزفری بلوتوثی فعال شد" else "🔊 حالت مکالمه مستقیم روی شبکه فعال شد"
                        Toast.makeText(this, label, Toast.LENGTH_SHORT).show()
                    }
                    chosen.contains("پیدا کردن گوشی اول") -> {
                        if (isConnected) {
                            sendEncryptedToHost(JSONObject().put("type", "CMD_FIND_HOST").toString())
                            Toast.makeText(this, "زنگ هشدار گوشی اول فعال شد 🔔", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, "ابتدا به گوشی اول متصل شوید", Toast.LENGTH_SHORT).show()
                        }
                    }
                    chosen.contains("همگام‌سازی کامل") -> {
                        if (isConnected) {
                            sendEncryptedToHost(JSONObject().put("type", "CMD_PING").toString())
                            sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_SMS").toString())
                            sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_CALLLOG").toString())
                            Toast.makeText(this, "در حال همگام‌سازی کامل پیامک‌ها و تماس‌ها...", Toast.LENGTH_SHORT).show()
                        } else {
                            showConnectionPickerDialog()
                        }
                    }
                    chosen.contains("نمایش کد QR") -> QuickPairQrManager.showHostQrDialog(this)
                    chosen.contains("اسکن QR") -> QuickPairQrManager.showClientScannerDialog(this) { ip, bt ->
                        if (ip.isNotBlank()) connectToHost(ip)
                        else if (bt.isNotBlank()) connectToHostBluetooth(bt, "Host")
                    }
                    chosen.contains("اتصال از طریق") -> showConnectionPickerDialog()
                    chosen.contains("انتخاب سیم‌کارت") -> showSimPickerDialog()
                    chosen.contains("سوئیچ هوشمند") -> toggleAutoSwitchSetting()
                    chosen.contains("همگام‌سازی کامل با اپ پیامک") -> requestDefaultSmsRole()
                    chosen.contains("اتصال به اپ تلفن") -> requestCallRedirectionRole()
                    chosen.contains("نمایش تمام‌صفحه") -> requestOverlayPerm()
                    chosen.contains("قطع دستی") -> {
                        userManuallyDisconnected = true
                        disconnectClient()
                        updateBadge("● آفلاین", colRed)
                    }
                    chosen.contains("USSD") -> {
                        try { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) {}
                    }
                    chosen.contains("پاسخ و قطع تماس") -> {
                        try { startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (_: Exception) {}
                    }
                    chosen.contains("محدودیت باتری") -> requestBatteryUnrestricted()
                    chosen.contains("پشتیبان‌گیری") -> exportSmsAndContactsBackup()
                    chosen.contains("راهنمای سریع") -> showBeginnerGuideDialog()
                    chosen.contains("درباره ما") -> showAboutUsDialog()
                    chosen.contains("تغییر نقش") -> {
                        roleManager.resetRole()
                        recreate()
                    }
                }
            }
            .setNegativeButton("بستن", null)
            .show()
    }

    private fun showConnectionPickerDialog() {
        val options = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()

        for (h in discoveredHosts.values) {
            options.add("📶 وای‌فای: ${h.name} (${h.ip})")
            actions.add { connectToHost(h.ip) }
        }
        val btDevices = BluetoothBridgeHelper.getPairedDevices(this)
        for (d in btDevices) {
            options.add("🔵 بلوتوث: ${d.name}")
            actions.add { connectToHostBluetooth(d.address, d.name) }
        }
        options.add("📷 اسکن QR / کد اتصال سریع")
        actions.add {
            QuickPairQrManager.showClientScannerDialog(this) { ip, bt ->
                if (ip.isNotBlank()) connectToHost(ip)
                else if (bt.isNotBlank()) connectToHostBluetooth(bt, "Host")
            }
        }
        options.add("⌨️ وارد کردن دستی IP گوشی اول")
        actions.add { showManualIpDialog() }

        AlertDialog.Builder(this)
            .setTitle("انتخاب روش اتصال به گوشی اول")
            .setItems(options.toTypedArray()) { _, idx -> actions[idx].invoke() }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun showManualIpDialog() {
        val savedIp = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).getString("host_ip", "192.168.43.1") ?: "192.168.43.1"
        val et = EditText(this).apply {
            setText(savedIp)
            hint = "مثلاً 192.168.43.1"
            textDirection = View.TEXT_DIRECTION_LTR
            gravity = Gravity.LEFT
        }
        AlertDialog.Builder(this)
            .setTitle("اتصال دستی با IP")
            .setView(et)
            .setPositiveButton("اتصال") { _, _ ->
                val ip = et.text.toString().trim()
                if (ip.isNotEmpty()) connectToHost(ip)
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun showSimPickerDialog() {
        val labels = arrayOf("پیش‌فرض گوشی اول", sim1Label, sim2Label)
        val slots = intArrayOf(-1, 0, 1)
        val curIdx = slots.indexOf(selectedSimSlot).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("انتخاب سیم‌کارت تماس و پیامک")
            .setSingleChoiceItems(labels, curIdx) { dlg, which ->
                selectedSimSlot = slots[which]
                getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit()
                    .putInt("selected_sim_slot", selectedSimSlot).apply()
                Toast.makeText(this, "سیم‌کارت روی ${labels[which]} تنظیم شد", Toast.LENGTH_SHORT).show()
                dlg.dismiss()
            }
            .show()
    }

    private fun toggleAutoSwitchSetting() {
        val cur = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).getBoolean("auto_switch_enabled", true)
        val next = !cur
        getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit().putBoolean("auto_switch_enabled", next).apply()
        val svcIntent = Intent(this, ClientBridgeService::class.java).apply {
            action = ClientBridgeService.ACTION_SET_AUTO_SWITCH
            putExtra(ClientBridgeService.EXTRA_AUTO_SWITCH, next)
        }
        try { startService(svcIntent) } catch (_: Exception) {}
        Toast.makeText(this, if (next) "سوئیچ هوشمند وای‌فای ↔ بلوتوث روشن شد" else "سوئیچ هوشمند خاموش شد", Toast.LENGTH_SHORT).show()
    }

    private fun requestCallRedirectionRole() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val rm = getSystemService(android.app.role.RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_CALL_REDIRECTION)) {
                    if (rm.isRoleHeld(android.app.role.RoleManager.ROLE_CALL_REDIRECTION)) {
                        Toast.makeText(this, "شماره‌گیری از اپ تلفن گوشی قبلاً فعال است!", Toast.LENGTH_SHORT).show()
                    } else {
                        startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_CALL_REDIRECTION), 409)
                    }
                }
            } catch (_: Exception) {}
        } else {
            Toast.makeText(this, "نیازمند اندروید ۱۰ به بالا است", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestOverlayPerm() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:$packageName")))
            } catch (_: Exception) {}
        }
    }

    private fun requestBatteryUnrestricted() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName")))
            } catch (_: Exception) {}
        }
    }

    // ==================== تب ۲: تماس چپ‌چین نسخه ۶.۰ (+98 Fix + T9) ====================
    private fun buildCallsTabV6(): View {
        callLogPro = CallLogProManager(
            context = this,
            onDial = { num -> makeRemoteCall(num) },
            onSmsToNumber = { num ->
                switchTab(2)
                if (::smsUiManager.isInitialized) smsUiManager.openChatWith(num)
            },
            onEndCall = {
                sendEncryptedToHost(JSONObject().put("type", "CMD_END_CALL").toString())
                hideInCallScreen()
            },
            onDeleteCallLog = { number, date ->
                callLogs.removeAll { it.number == number && it.date == date }
                val prefs = getSharedPreferences("itell_deleted_v4", Context.MODE_PRIVATE)
                val set = (prefs.getStringSet("deleted_call_keys", emptySet()) ?: emptySet()).toMutableSet()
                set.add("$number|$date")
                prefs.edit().putStringSet("deleted_call_keys", set).apply()
                val arr = org.json.JSONArray().put(JSONObject().put("number", number).put("date", date))
                sendEncryptedToHost(JSONObject().put("type", "CMD_DELETE_CALLLOG").put("items", arr).toString())
            },
            onBulkDeleteCallLogs = { items, deleteAll ->
                val prefs = getSharedPreferences("itell_deleted_v4", Context.MODE_PRIVATE)
                val set = (prefs.getStringSet("deleted_call_keys", emptySet()) ?: emptySet()).toMutableSet()
                if (deleteAll) {
                    callLogs.forEach { set.add("${it.number}|${it.date}") }
                    items.forEach { set.add("${it.number}|${it.date}") }
                    callLogs.clear()
                    prefs.edit().putStringSet("deleted_call_keys", set).apply()
                    sendEncryptedToHost(JSONObject().put("type", "CMD_DELETE_CALLLOG").put("all", true).toString())
                } else {
                    val arr = org.json.JSONArray()
                    for (it in items) {
                        set.add("${it.number}|${it.date}")
                        callLogs.removeAll { c -> c.number == it.number && c.date == it.date }
                        arr.put(JSONObject().put("number", it.number).put("date", it.date))
                    }
                    prefs.edit().putStringSet("deleted_call_keys", set).apply()
                    sendEncryptedToHost(JSONObject().put("type", "CMD_DELETE_CALLLOG").put("items", arr).toString())
                }
            },
            onRequestSync = {
                sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_CALLLOG").toString())
            },
            resolveContactName = { phone ->
                val resolved = contactsManager.resolveName(phone)
                if (resolved == phone) null else resolved
            },
            searchContacts = { q ->
                contactsManager.getContacts()
                    .filter { it.name.contains(q, true) || it.phone.contains(q, true) }
                    .map { Pair(it.name, it.phone) }
            }
        )
        return callLogPro.buildRootView()
    }

    // ==================== تب ۳: پیامک حبابی نسخه ۶.۰ (بدون قطع کیبورد + ماندگاری تیک) ====================
    private fun buildSmsTabV6(): View {
        smsUiManager = SmsUiManager(
            context = this,
            onSendSms = { to, body, sim ->
                val effectiveSim = if (sim == -1) selectedSimSlot else sim
                val json = JSONObject().apply {
                    put("type", "CMD_SEND_SMS")
                    put("to", to)
                    put("body", body)
                    put("simSlot", effectiveSim)
                }
                sendEncryptedToHost(json.toString())
            },
            onDial = { num -> makeRemoteCall(num) },
            onDeleteSms = { addr, ts, body ->
                val norm = contactsManager.normalizePhone(addr).ifBlank { addr }
                val prefs = getSharedPreferences("itell_deleted_v4", Context.MODE_PRIVATE)
                val set = (prefs.getStringSet("deleted_sms_keys", emptySet()) ?: emptySet()).toMutableSet()
                set.add("$norm|$ts")
                prefs.edit().putStringSet("deleted_sms_keys", set).apply()
                allSms.removeAll { it.timestamp == ts && contactsManager.normalizePhone(it.address).ifBlank { it.address } == norm }
                NativeSmsMirror.deleteFromSystemSms(this, addr, ts, body)
                val cmd = JSONObject().apply {
                    put("type", "CMD_DELETE_SMS")
                    put("single", true)
                    put("address", addr)
                    put("timestamp", ts)
                    put("body", body)
                }
                sendEncryptedToHost(cmd.toString())
            },
            onDeleteThread = { addr, msgs ->
                val norm = contactsManager.normalizePhone(addr).ifBlank { addr }
                val prefs = getSharedPreferences("itell_deleted_v4", Context.MODE_PRIVATE)
                val set = (prefs.getStringSet("deleted_sms_keys", emptySet()) ?: emptySet()).toMutableSet()
                msgs.forEach { set.add("$norm|${it.timestamp}") }
                allSms.filter { contactsManager.normalizePhone(it.address).ifBlank { it.address } == norm }
                    .forEach { set.add("$norm|${it.timestamp}") }
                prefs.edit().putStringSet("deleted_sms_keys", set).apply()
                allSms.removeAll { contactsManager.normalizePhone(it.address).ifBlank { it.address } == norm }
                clearUnreadCount(addr)
                val arr = org.json.JSONArray().put(addr)
                sendEncryptedToHost(JSONObject().put("type", "CMD_DELETE_SMS").put("addresses", arr).toString())
            },
            onBulkDeleteThreads = { threadMap, deleteAll ->
                val prefs = getSharedPreferences("itell_deleted_v4", Context.MODE_PRIVATE)
                val set = (prefs.getStringSet("deleted_sms_keys", emptySet()) ?: emptySet()).toMutableSet()
                if (deleteAll) {
                    allSms.forEach {
                        val n = contactsManager.normalizePhone(it.address).ifBlank { it.address }
                        set.add("$n|${it.timestamp}")
                    }
                    threadMap.forEach { (addr, msgs) ->
                        val n = contactsManager.normalizePhone(addr).ifBlank { addr }
                        msgs.forEach { set.add("$n|${it.timestamp}") }
                    }
                    prefs.edit().putStringSet("deleted_sms_keys", set).apply()
                    allSms.clear()
                    getSharedPreferences("itell_unread_v4", Context.MODE_PRIVATE).edit().clear().apply()
                    updateSmsNavBadge()
                    ClientBridgeService.updateAppIconBadge(this)
                    sendEncryptedToHost(JSONObject().put("type", "CMD_DELETE_SMS").put("all", true).toString())
                } else {
                    val addrArr = org.json.JSONArray()
                    for ((addr, msgs) in threadMap) {
                        val n = contactsManager.normalizePhone(addr).ifBlank { addr }
                        msgs.forEach { set.add("$n|${it.timestamp}") }
                        allSms.removeAll { contactsManager.normalizePhone(it.address).ifBlank { it.address } == n }
                        clearUnreadCount(addr)
                        addrArr.put(addr)
                    }
                    prefs.edit().putStringSet("deleted_sms_keys", set).apply()
                    sendEncryptedToHost(JSONObject().put("type", "CMD_DELETE_SMS").put("addresses", addrArr).toString())
                }
            },
            onRequestSync = {
                sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_SMS").toString())
            },
            resolveContactName = { phone ->
                val resolved = contactsManager.resolveName(phone)
                if (resolved == phone) null else resolved
            },
            getUnreadCount = { addr -> getUnreadCount(addr) },
            onThreadOpened = { addr -> clearUnreadCount(addr) },
            searchContacts = { q ->
                contactsManager.getContacts()
                    .filter { q.isBlank() || it.name.contains(q, true) || it.phone.contains(q, true) }
                    .map { Pair(it.name, it.phone) }
            }
        )
        return smsUiManager.buildRootView()
    }

    // ==================== تب ۴: مخاطبین ====================
    private fun buildContactsTab(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val topCard = cardContainer()
        contactSearchInput = styledInput("جستجوی نام یا شماره مخاطب...").apply {
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) = refreshContactsUI(s?.toString() ?: "")
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            })
        }
        topCard.addView(contactSearchInput)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        btnRow.addView(styledButton("+ افزودن", colGreen) { showAddContactDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), 0, dp(3), 0) }
        })
        btnRow.addView(styledButton("از این گوشی", colAccent) {
            val c = contactsManager.importFromDevice()
            Toast.makeText(this, "$c مخاطب اضافه شد", Toast.LENGTH_SHORT).show()
            refreshContactsUI(contactSearchInput.text.toString())
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), 0, dp(3), 0) }
        })
        btnRow.addView(styledButton("از گوشی اول", colPurple) {
            sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_CONTACTS").toString())
            Toast.makeText(this, "در حال دریافت مخاطبین گوشی اول...", Toast.LENGTH_SHORT).show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(3), 0, dp(3), 0) }
        })
        topCard.addView(btnRow)
        root.addView(topCard)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        contactsListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(contactsListContainer)
        root.addView(scroll)

        refreshContactsUI("")
        return root
    }

    private fun showAddContactDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(6))
        }
        val nameEt = EditText(this).apply { hint = "نام مخاطب" }
        val phoneEt = EditText(this).apply { hint = "شماره تلفن"; textDirection = View.TEXT_DIRECTION_LTR }
        layout.addView(nameEt)
        layout.addView(phoneEt)
        AlertDialog.Builder(this)
            .setTitle("افزودن مخاطب جدید")
            .setView(layout)
            .setPositiveButton("ذخیره") { _, _ ->
                val n = nameEt.text.toString().trim()
                val p = phoneEt.text.toString().trim()
                if (n.isNotEmpty() && p.isNotEmpty()) {
                    contactsManager.addContact(n, p)
                    refreshContactsUI(contactSearchInput.text.toString())
                }
            }
            .setNegativeButton("لغو", null)
            .show()
    }

    private fun refreshContactsUI(query: String) {
        runOnUiThread {
            if (!::contactsListContainer.isInitialized) return@runOnUiThread
            contactsListContainer.removeAllViews()
            val list = contactsManager.getContacts().filter {
                query.isBlank() || it.name.contains(query, true) || it.phone.contains(query, true)
            }
            if (list.isEmpty()) {
                contactsListContainer.addView(TextView(this).apply {
                    text = "مخاطبی ثبت نشده است."
                    setTextColor(colSubText)
                    gravity = Gravity.CENTER
                    setPadding(dp(16), dp(24), dp(16), dp(24))
                })
                return@runOnUiThread
            }
            for (c in list) {
                val card = cardContainer()
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    gravity = Gravity.CENTER_VERTICAL
                }
                val info = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                info.addView(TextView(this).apply {
                    text = c.name
                    textSize = 14.5f
                    setTextColor(colText)
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.LEFT
                })
                info.addView(TextView(this).apply {
                    text = "\u2066\u200E${c.phone.trim()}\u2069"
                    textDirection = View.TEXT_DIRECTION_LTR
                    gravity = Gravity.LEFT
                    textSize = 12.5f
                    setTextColor(colSubText)
                })
                row.addView(info)
                row.addView(smallChip("پیامک", colAccent) {
                    switchTab(2)
                    if (::smsUiManager.isInitialized) smsUiManager.openChatWith(c.phone)
                })
                row.addView(smallChip("تماس", colGreen) { makeRemoteCall(c.phone) })
                card.addView(row)
                contactsListContainer.addView(card)
            }
        }
    }

    // ==================== تب ۵: گزارشات ====================
    private fun buildLogsTab(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(10))
        }
        topRow.addView(styledButton("🗑 پاک کردن", colRed) { logText.text = "گزارشات پاک شد.\n" }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(4), 0, 0, 0) }
        })
        topRow.addView(styledButton("📋 کپی", colAccent) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("SamenProLogs", logText.text.toString()))
            Toast.makeText(this, "گزارشات کپی شد", Toast.LENGTH_SHORT).show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, dp(4), 0) }
        })
        root.addView(topRow)

        val logCard = cardContainer().apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        logText = TextView(this).apply {
            text = "Samen Pro v11.0 آماده...\n"
            textSize = 11f
            setTextColor(colSubText)
            setLineSpacing(dp(4).toFloat(), 1f)
        }
        scroll.addView(logText)
        logCard.addView(scroll)
        root.addView(logCard)
        return root
    }

    // ==================== صفحه تمام‌صفحه تماس ====================
    private fun buildInCallOverlay(): LinearLayout {
        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#080E1E"))
            setPadding(dp(20), dp(42), dp(20), dp(32))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            isClickable = true
            isFocusable = true
        }

        // Top Connection & Duplex Voice Quality Pill Bar
        val topStatusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = roundedBg(Color.parseColor("#131E36"), 16)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(20) }
        }
        inCallQualityTv = TextView(this).apply {
            text = "📶 اتصال J2: آماده"
            textSize = 11.5f
            setTextColor(colGreen)
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        inCallDuplexTv = TextView(this).apply {
            text = "🎧 حالت هندزفری بلوتوث"
            textSize = 11.5f
            setTextColor(colAccent)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.END
        }
        topStatusRow.addView(inCallQualityTv)
        topStatusRow.addView(inCallDuplexTv)
        overlay.addView(topStatusRow)

        inCallAvatar = TextView(this).apply {
            text = "📞"; textSize = 34f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            background = roundedBg(colCardLight, 50)
            layoutParams = LinearLayout.LayoutParams(dp(88), dp(88))
        }
        overlay.addView(inCallAvatar)

        inCallName = TextView(this).apply {
            text = "مخاطب ناشناس"; textSize = 24f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(14), 0, dp(4))
        }
        overlay.addView(inCallName)

        inCallNumber = TextView(this).apply {
            text = ""; textSize = 15f; setTextColor(colSubText); textDirection = View.TEXT_DIRECTION_LTR
        }
        overlay.addView(inCallNumber)

        inCallStatus = TextView(this).apply {
            text = "تماس ورودی از گوشی اول..."; textSize = 15f; setTextColor(colAccent)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(10), 0, dp(22))
        }
        overlay.addView(inCallStatus)

        // 3-Way Audio Output Selector: بلندگوی مکالمه | بلندگوی داخلی | بلوتوث
        val routeLabel = TextView(this).apply {
            text = "مسیر خروجی صدا:"
            textSize = 12f
            setTextColor(colSubText)
            setPadding(0, 0, 0, dp(8))
        }
        overlay.addView(routeLabel)

        val routeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(18) }
        }
        btnInCallEarpiece = TextView(this).apply {
            text = "📱 بلندگوی مکالمه"
            textSize = 12f; gravity = Gravity.CENTER; setPadding(dp(8), dp(11), dp(8), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(4), 0, dp(4), 0) }
            setOnClickListener { applyInCallAudioRoute(CallAudioRouter.ROUTE_EARPIECE) }
        }
        btnInCallSpeaker = TextView(this).apply {
            text = "🔊 بلندگوی داخلی"
            textSize = 12f; gravity = Gravity.CENTER; setPadding(dp(8), dp(11), dp(8), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(4), 0, dp(4), 0) }
            setOnClickListener { applyInCallAudioRoute(CallAudioRouter.ROUTE_SPEAKER) }
        }
        btnInCallBluetooth = TextView(this).apply {
            text = "🎧 بلوتوث"
            textSize = 12f; gravity = Gravity.CENTER; setPadding(dp(8), dp(11), dp(8), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(4), 0, dp(4), 0) }
            setOnClickListener { applyInCallAudioRoute(CallAudioRouter.ROUTE_BLUETOOTH) }
        }
        routeRow.addView(btnInCallEarpiece)
        routeRow.addView(btnInCallSpeaker)
        routeRow.addView(btnInCallBluetooth)
        overlay.addView(routeRow)

        // Microphone Mute & Live Wi-Fi Voice Sync Row
        val midRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(20))
        }
        btnInCallMute = circleActionBtn("🎙️ میکروفون", colCard) {
            isMicMuted = !isMicMuted
            callAudioRouter?.isMuted = isMicMuted
            btnInCallMute.background = roundedBg(if (isMicMuted) colRed else colCard, 40)
            btnInCallMute.text = if (isMicMuted) "🔇 بی‌صدا" else "🎙️ میکروفون"
        }
        val btnAudioSync = circleActionBtn("🔄 صدای شبکه", colPurple) {
            if (callAudioRouter == null) {
                sendStartAudioCommandToHost()
                startLocalAudioBridge()
                Toast.makeText(this, "صدای مکالمه روی وای‌فای فعال شد", Toast.LENGTH_SHORT).show()
            } else {
                sendEncryptedToHost(JSONObject().put("type", "CMD_STOP_AUDIO").toString())
                stopLocalAudioBridge()
                Toast.makeText(this, "صدای شبکه متوقف شد", Toast.LENGTH_SHORT).show()
            }
        }
        midRow.addView(btnInCallMute)
        midRow.addView(btnAudioSync)
        overlay.addView(midRow)

        overlay.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, 0, 1f) })

        val bottomRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        btnInCallAnswer = TextView(this).apply {
            text = "📞 پاسخ"; textSize = 16f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
            background = roundedBg(colGreen, 45)
            layoutParams = LinearLayout.LayoutParams(dp(105), dp(62)).apply { setMargins(dp(5), 0, dp(5), 0) }
            setOnClickListener {
                ClientBridgeService.stopRingtone()
                sendEncryptedToHost(JSONObject().put("type", "CMD_ANSWER_CALL").toString())
                if (!bluetoothHeadsetMode) {
                    sendStartAudioCommandToHost()
                    startLocalAudioBridge()
                }
                startCallTimer()
                btnInCallAnswer.visibility = View.GONE
                btnInCallRejectSms.visibility = View.GONE
            }
        }
        val btnEnd = TextView(this).apply {
            text = "📵 پایان تماس"; textSize = 16f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
            background = roundedBg(colRed, 45)
            layoutParams = LinearLayout.LayoutParams(dp(120), dp(62)).apply { setMargins(dp(5), 0, dp(5), 0) }
            setOnClickListener {
                ClientBridgeService.stopRingtone()
                sendEncryptedToHost(JSONObject().put("type", "CMD_END_CALL").toString())
                sendEncryptedToHost(JSONObject().put("type", "CMD_STOP_AUDIO").toString())
                hideInCallScreen()
            }
        }
        btnInCallRejectSms = TextView(this).apply {
            text = "💬 رد+پیامک"; textSize = 14f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
            background = roundedBg(colAmber, 45)
            layoutParams = LinearLayout.LayoutParams(dp(105), dp(62)).apply { setMargins(dp(5), 0, dp(5), 0) }
            setOnClickListener {
                val targetNum = inCallNumber.text.toString().replace("⁦", "").replace("⁩", "").replace("‎", "").trim()
                ClientBridgeService.stopRingtone()
                sendEncryptedToHost(JSONObject().put("type", "CMD_END_CALL").toString())
                sendEncryptedToHost(JSONObject().put("type", "CMD_STOP_AUDIO").toString())
                hideInCallScreen()
                if (targetNum.isNotBlank()) showQuickRejectSmsDialog(targetNum)
            }
        }
        bottomRow.addView(btnInCallAnswer)
        bottomRow.addView(btnEnd)
        bottomRow.addView(btnInCallRejectSms)
        overlay.addView(bottomRow)

        applyInCallAudioRoute(CallAudioRouter.ROUTE_BLUETOOTH)
        return overlay
    }

    private fun applyInCallAudioRoute(route: Int) {
        selectedAudioRoute = route
        isSpeakerOn = (route == CallAudioRouter.ROUTE_SPEAKER)
        callAudioRouter?.setAudioRoute(route)
        if (::btnInCallEarpiece.isInitialized && ::btnInCallSpeaker.isInitialized && ::btnInCallBluetooth.isInitialized) {
            val activeBg = roundedBg(colAccent, 14)
            val inactiveBg = roundedBg(colCard, 14)
            btnInCallEarpiece.background = if (route == CallAudioRouter.ROUTE_EARPIECE) activeBg else inactiveBg
            btnInCallEarpiece.setTextColor(if (route == CallAudioRouter.ROUTE_EARPIECE) Color.BLACK else Color.WHITE)
            btnInCallEarpiece.setTypeface(null, if (route == CallAudioRouter.ROUTE_EARPIECE) Typeface.BOLD else Typeface.NORMAL)

            btnInCallSpeaker.background = if (route == CallAudioRouter.ROUTE_SPEAKER) activeBg else inactiveBg
            btnInCallSpeaker.setTextColor(if (route == CallAudioRouter.ROUTE_SPEAKER) Color.BLACK else Color.WHITE)
            btnInCallSpeaker.setTypeface(null, if (route == CallAudioRouter.ROUTE_SPEAKER) Typeface.BOLD else Typeface.NORMAL)

            btnInCallBluetooth.background = if (route == CallAudioRouter.ROUTE_BLUETOOTH) activeBg else inactiveBg
            btnInCallBluetooth.setTextColor(if (route == CallAudioRouter.ROUTE_BLUETOOTH) Color.BLACK else Color.WHITE)
            btnInCallBluetooth.setTypeface(null, if (route == CallAudioRouter.ROUTE_BLUETOOTH) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun sendStartAudioCommandToHost() {
        val payload = JSONObject()
            .put("type", "CMD_START_AUDIO")
            .put("ip", HostBridgeService.getLocalIpAddress())
            .toString()
        sendEncryptedToHost(payload)
    }

    private fun acquireCallAudioFocus() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val req = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(attrs)
                    .setOnAudioFocusChangeListener {}
                    .build()
                callAudioFocusReq = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(null, android.media.AudioManager.STREAM_VOICE_CALL, android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            }
        } catch (_: Exception) {}
    }

    private fun releaseCallAudioFocusDelayed() {
        uiHandler.postDelayed({
            try {
                val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    callAudioFocusReq?.let { am.abandonAudioFocusRequest(it) }
                    callAudioFocusReq = null
                } else {
                    @Suppress("DEPRECATION")
                    am.abandonAudioFocus(null)
                }
            } catch (_: Exception) {}
        }, 1800L)
    }

    private fun showInCallScreen(number: String, isIncoming: Boolean) {
        acquireCallAudioFocus()
        isMicMuted = false
        if (::btnInCallMute.isInitialized) {
            btnInCallMute.background = roundedBg(colCard, 40)
            btnInCallMute.text = "🎙️ میکروفون"
        }
        val resolved = contactsManager.resolveName(number)
        inCallName.text = if (resolved == number) "\u2066\u200E$number\u2069" else resolved
        inCallNumber.text = "\u2066\u200E$number\u2069"
        inCallAvatar.text = if (resolved.isNotEmpty() && resolved != number) resolved.take(1) else "📞"
        inCallStatus.text = if (isIncoming) "تماس ورودی از گوشی اول..." else "در حال شماره‌گیری..."
        btnInCallAnswer.visibility = if (isIncoming) View.VISIBLE else View.GONE
        btnInCallRejectSms.visibility = if (isIncoming) View.VISIBLE else View.GONE
        if (::inCallQualityTv.isInitialized) inCallQualityTv.text = "📶 اتصال J2: برقرار"
        if (::inCallDuplexTv.isInitialized) {
            inCallDuplexTv.text = if (bluetoothHeadsetMode) "🎧 حالت هندزفری بلوتوث" else "🎙️ صدای دوطرفه وای‌فای"
        }
        applyInCallAudioRoute(if (bluetoothHeadsetMode) CallAudioRouter.ROUTE_BLUETOOTH else CallAudioRouter.ROUTE_EARPIECE)
        inCallOverlay.visibility = View.VISIBLE
        if (!isIncoming) startCallTimer()
    }

    private fun startCallTimer() {
        callStartTimeMs = System.currentTimeMillis()
        isCallTimerRunning = true
        uiHandler.removeCallbacks(callTimerRunnable)
        uiHandler.post(callTimerRunnable)
    }

    private fun hideInCallScreen() {
        isCallTimerRunning = false
        uiHandler.removeCallbacks(callTimerRunnable)
        stopLocalAudioBridge()
        inCallOverlay.visibility = View.GONE
        releaseCallAudioFocusDelayed()
    }

    // ==================== لایسنس ====================
    private fun showLicenseLockScreen(reason: String?) {
        runOnUiThread {
            if (licenseLockOverlay != null) {
                try { rootFrame.removeView(licenseLockOverlay) } catch (_: Exception) {}
                licenseLockOverlay = null
            }
            val overlay = buildLicenseLockOverlay()
            licenseLockOverlay = overlay
            rootFrame.addView(overlay)
            if (!reason.isNullOrBlank()) Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
        }
    }

    private fun checkRemoteRevocationNow(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && (now - lastRevokeCheckMs) < 60_000L) return
        lastRevokeCheckMs = now
        licenseManager.verifyRemoteRevocation { msg ->
            runOnUiThread {
                try {
                    stopService(Intent(this, HostBridgeService::class.java))
                    stopService(Intent(this, ClientBridgeService::class.java))
                } catch (_: Exception) {}
                showLicenseLockScreen(msg)
            }
        }
    }

    private fun buildLicenseLockOverlay(): LinearLayout {
        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setBackgroundColor(colBg)
            setPadding(dp(24), dp(36), dp(24), dp(36))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            isClickable = true; isFocusable = true
        }
        val card = cardContainer()
        card.addView(TextView(this).apply {
            text = "🔒 فعال‌سازی Samen Pro"; textSize = 20f; setTextColor(colText); setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
        })
        val myDeviceId = licenseManager.getDeviceId()
        card.addView(TextView(this).apply {
            text = myDeviceId; textSize = 22f; setTextColor(colAccent); setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
            background = roundedBg(colSurface, 12); setPadding(dp(16), dp(14), dp(16), dp(14))
        })
        card.addView(styledButton("📋 کپی شناسه دستگاه", colCardLight) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("DeviceID", myDeviceId))
            Toast.makeText(this, "شناسه $myDeviceId کپی شد", Toast.LENGTH_SHORT).show()
        }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(10), 0, dp(12)) } })

        val statusTxt = TextView(this).apply { text = "پس از تایید مدیر، بررسی آنلاین را بزنید:"; textSize = 12f; setTextColor(colAmber); gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(10)) }
        card.addView(statusTxt)

        card.addView(styledButton("🌐 بررسی تایید آنلاین", colGreen) {
            statusTxt.text = "در حال استعلام..."
            licenseManager.checkOnlineApproval { approved, msg ->
                runOnUiThread {
                    statusTxt.text = msg
                    if (approved) {
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                        recreate()
                    }
                }
            }
        }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, dp(12)) } })

        val offlineInput = styledInput("یا کد فعال‌سازی آفلاین (XXXXX-XXXXX)")
        card.addView(offlineInput)
        card.addView(styledButton("🔑 فعال‌سازی با کد آفلاین", colPurple) {
            if (licenseManager.activateWithOfflineKey(offlineInput.text.toString().trim())) {
                Toast.makeText(this, "برنامه با موفقیت فعال شد!", Toast.LENGTH_LONG).show()
                recreate()
            } else {
                statusTxt.text = "کد فعال‌سازی نامعتبر است!"
            }
        }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(8), 0, 0) } })

        overlay.addView(card)
        return overlay
    }

    // ==================== پردازش رویدادهای گوشی اول ====================
    private fun handleHostEvent(json: JSONObject) {
        when (json.optString("type")) {
            "HOST_STATUS" -> {
                val bat = json.optInt("battery", 0)
                val op = json.optString("operator", "سیم‌کارت")
                val model = json.optString("model", "Host")
                val ip = json.optString("ip", connectedHostIp)
                val simsArr = json.optJSONArray("sims")
                if (simsArr != null && simsArr.length() > 0) {
                    for (i in 0 until simsArr.length()) {
                        val s = simsArr.optJSONObject(i) ?: continue
                        val slot = s.optInt("slot", -1)
                        val carrier = s.optString("carrier", "")
                        if (slot == 0 && carrier.isNotBlank()) sim1Label = "سیم ۱: ${carrier.take(10)}"
                        if (slot == 1 && carrier.isNotBlank()) sim2Label = "سیم ۲: ${carrier.take(10)}"
                    }
                }
                val dataOn = json.optBoolean("dataEnabled", false)
                val hotspotOn = json.optBoolean("hotspotEnabled", false)
                val btTetherOn = json.optBoolean("btTetherEnabled", false)
                runOnUiThread {
                    updateBadge("● متصل ($bat%)", colGreen)
                    if (::dashboardPro.isInitialized) {
                        dashboardPro.updateConnectionState(true, "متصل", "$model • IP: $ip", op, bat)
                        dashboardPro.updateHostNetworkState(dataOn, hotspotOn, btTetherOn)
                        if (bat in 1..15) dashboardPro.showSelfHealingAlert("شارژ گوشی اول کم است ($bat%)")
                    }
                }
            }
            "LOW_BATTERY" -> {
                val bat = json.optInt("battery", 15)
                showAlertNotification(402, "هشدار باتری گوشی اول", "شارژ گوشی میزبان به $bat% رسید!", "alert_channel", null)
            }
            "NEW_SMS" -> {
                val sender = json.optString("sender")
                val body = json.optString("body")
                val ts = json.optLong("timestamp", System.currentTimeMillis())
                allSms.add(0, SmsItem(sender, body, ts, false))
                val otp = OtpCopyReceiver.extractOtp(body)
                runOnUiThread {
                    if (::smsUiManager.isInitialized) smsUiManager.onNewIncomingSms(sender, body, ts)
                    if (!otp.isNullOrBlank()) {
                        OtpCopyReceiver.copyToClipboard(this, otp, showToast = true)
                        if (::dashboardPro.isInitialized) {
                            dashboardPro.updateLatestOtp(otp, contactsManager.resolveName(sender))
                        }
                    }
                    updateSmsNavBadge()
                }
                appendLog("پیامک جدید از ${contactsManager.resolveName(sender)}")
            }
            "SMS_LIST" -> {
                val arr = json.optJSONArray("items") ?: return
                allSms.clear()
                val hiddenSms = getSharedPreferences("itell_deleted_v4", Context.MODE_PRIVATE)
                    .getStringSet("deleted_sms_keys", emptySet()) ?: emptySet()
                val uiList = mutableListOf<SmsUiManager.SmsModel>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val sAddr = o.optString("sender")
                    val sBody = o.optString("body")
                    val sTs = o.optLong("timestamp", System.currentTimeMillis())
                    val out = o.optBoolean("outgoing", false)
                    val st = o.optString("status", "")
                    val key = "${contactsManager.normalizePhone(sAddr).ifBlank { sAddr }}|$sTs"
                    if (!hiddenSms.contains(key)) {
                        allSms.add(SmsItem(sAddr, sBody, sTs, out, st))
                        uiList.add(SmsUiManager.SmsModel(sAddr, sBody, sTs, out, st))
                    }
                }
                runOnUiThread {
                    if (::smsUiManager.isInitialized) smsUiManager.onSmsListReceived(uiList)
                }
            }
            "SMS_SENT_OK" -> {
                val to = json.optString("to")
                val body = json.optString("body")
                val ts = json.optLong("timestamp", System.currentTimeMillis())
                allSms.add(0, SmsItem(to, body, ts, true, "SENDING"))
                runOnUiThread {
                    if (::smsUiManager.isInitialized) smsUiManager.onSmsStatusUpdated(ts, "SENDING", to, body)
                }
            }
            "SMS_STATUS" -> {
                val msgId = json.optLong("msgId", 0L)
                val status = json.optString("status")
                if (msgId > 0L && status.isNotBlank()) {
                    runOnUiThread {
                        if (::smsUiManager.isInitialized) smsUiManager.onSmsStatusUpdated(msgId, status)
                    }
                    if (status == "DELIVERED") appendLog("دلیوری پیامک تایید شد (✓✓)")
                }
            }
            "CALLLOG_LIST" -> {
                val arr = json.optJSONArray("items") ?: return
                callLogs.clear()
                val hiddenCalls = getSharedPreferences("itell_deleted_v4", Context.MODE_PRIVATE)
                    .getStringSet("deleted_call_keys", emptySet()) ?: emptySet()
                val uiCalls = mutableListOf<CallLogProManager.CallItem>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val cNum = o.optString("number")
                    val cName = o.optString("name")
                    val cType = o.optInt("callType", 1)
                    val cDate = o.optLong("date", System.currentTimeMillis())
                    val cDur = o.optLong("duration", 0)
                    if (!hiddenCalls.contains("$cNum|$cDate")) {
                        callLogs.add(CallLogItem(cNum, cName, cType, cDate, cDur))
                        uiCalls.add(CallLogProManager.CallItem(cNum, cName, cType, cDate, cDur))
                    }
                }
                runOnUiThread {
                    if (::callLogPro.isInitialized) callLogPro.onCallLogsReceived(uiCalls)
                }
            }
            "CONTACTS_LIST" -> {
                val arr = json.optJSONArray("items") ?: return
                val added = contactsManager.mergeFromHostJson(arr)
                refreshContactsUI(contactSearchInput.text.toString())
                runOnUiThread { Toast.makeText(this, "$added مخاطب همگام‌سازی شد", Toast.LENGTH_SHORT).show() }
            }
            "INCOMING_CALL" -> {
                val number = json.optString("number")
                runOnUiThread { applyLockScreenFlags(); showInCallScreen(number, isIncoming = true) }
            }
            "CALL_ACTIVE" -> runOnUiThread {
                startCallTimer()
                if (::btnInCallRejectSms.isInitialized) btnInCallRejectSms.visibility = View.GONE
                if (!bluetoothHeadsetMode && callAudioRouter == null) {
                    sendStartAudioCommandToHost()
                    startLocalAudioBridge()
                }
            }
            "CALL_ENDED" -> {
                ClientBridgeService.stopRingtone()
                runOnUiThread {
                    acquireCallAudioFocus()
                    hideInCallScreen()
                    updateSmsNavBadge()
                }
                sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_CALLLOG").toString())
            }
            "USSD_RESPONSE" -> {
                val ussdText = json.optString("text")
                val interactive = json.optBoolean("interactive", false)
                runOnUiThread { showUssdResponseDialog(ussdText, interactive) }
            }
            "USSD_RESULT" -> {
                val code = json.optString("code")
                val response = json.optString("response")
                runOnUiThread {
                    AlertDialog.Builder(this).setTitle("پاسخ کد $code").setMessage(response).setPositiveButton("باشه", null).show()
                }
            }
            "SYSTEM_MSG" -> {
                val msg = json.optString("message")
                appendLog(msg)
                runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private fun showQuickRejectSmsDialog(phone: String) {
        val options = arrayOf(
            "در حال رانندگی هستم، بعداً تماس می‌گیرم.",
            "الان در جلسه هستم، لطفاً پیامک بدهید.",
            "امکان پاسخگویی ندارم، در اولین فرصت تماس می‌گیرم."
        )
        val dlg = AlertDialog.Builder(this)
            .setTitle("ارسال پیامک سریع به $phone")
            .setItems(options) { _, which ->
                val json = JSONObject().apply {
                    put("type", "CMD_SEND_SMS")
                    put("to", phone)
                    put("body", options[which])
                    put("simSlot", selectedSimSlot)
                }
                sendEncryptedToHost(json.toString())
                Toast.makeText(this, "پیامک رد تماس ارسال شد", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("انصراف", null)
            .show()
        CommercialThemeEngine.applyFontRecursively(this, dlg.window?.decorView)
    }

    private fun showAboutUsDialog() {
        val myId = licenseManager.getDeviceId()
        val scroll = ScrollView(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(16), dp(20), dp(12))
        }
        box.addView(TextView(this).apply {
            text = "Samen Pro — نسخه تجاری ۸.۲"
            textSize = 18f
            setTextColor(colAccent)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, dp(8))
        })
        box.addView(TextView(this).apply {
            text = "سامانه هوشمند پل ارتباطی دو گوشی موبایل (تماس، پیامک، کدهای USSD و انتقال امن شبکه و بلوتوث با رمزنگاری AES-256).\n\n" +
                    "• طراحی و توسعه: تیم مهندسی ثامن‌نت (میثم سامنی)\n" +
                    "• شناسه اختصاصی این دستگاه: $myId\n" +
                    "• پشتیبانی و فروش لایسنس: @malayernet"
            textSize = 13.5f
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(0, 0, 0, dp(14))
        })
        box.addView(styledButton("📖 مشاهده راهنمای قدم‌به‌قدم راه‌اندازی", colAccent) {
            showBeginnerGuideDialog()
        })
        scroll.addView(box)
        val dlg = AlertDialog.Builder(this)
            .setTitle("ℹ️ درباره ما و اطلاعات لایسنس")
            .setView(scroll)
            .setPositiveButton("بستن", null)
            .show()
        CommercialThemeEngine.applyFontRecursively(this, dlg.window?.decorView)
    }

    private fun showBeginnerGuideDialog() {
        val scroll = ScrollView(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(16), dp(20), dp(12))
        }
        val stepsText = """
            گام ۱ — راه‌اندازی گوشی اول (دارای سیم‌کارت):
            • برنامه را نصب کرده و نقش «گوشی اول (میزبان)» را انتخاب کنید.
            • تمام مجوزهای پیامک، تماس و مخاطبین را Allow کنید.
            • برای اجرای کدهای USSD، از منوی ⚙️ تنظیمات گزینه «فعال‌سازی خواندن کدهای USSD» را زده و تیک Samen Pro را روشن کنید.

            گام ۲ — اتصال سریع گوشی دوم (اصلی):
            • هر دو گوشی را به یک وای‌فای یا هات‌اسپات وصل کنید (یا بلوتوث دو گوشی را جفت کنید).
            • برنامه را در گوشی دوم باز کرده و نقش «گوشی دوم (اصلی)» را بزنید.
            • می‌توانید از ⚙️ تنظیمات ← «اسکن QR / کد اتصال سریع» در کمتر از ۲ ثانیه متصل شوید.

            گام ۳ — فعال‌سازی تماس از اپ تلفن خود گوشی:
            • در گوشی دوم (اندروید ۱۰ به بالا)، از ⚙️ تنظیمات گزینه «اتصال به اپ تلفن گوشی» را انتخاب کنید تا با شماره‌گیر خود گوشی هم تماس بگیرید.
        """.trimIndent()
        box.addView(TextView(this).apply {
            text = stepsText
            textSize = 13f
            setLineSpacing(dp(4).toFloat(), 1f)
        })
        scroll.addView(box)
        val dlg = AlertDialog.Builder(this)
            .setTitle("📖 راهنمای سریع کاربر")
            .setView(scroll)
            .setPositiveButton("متوجه شدم", null)
            .show()
        CommercialThemeEngine.applyFontRecursively(this, dlg.window?.decorView)
    }

    private fun exportSmsAndContactsBackup() {
        try {
            val sb = StringBuilder()
            sb.append("=== Samen Pro Backup ===\n")
            sb.append("Contacts (${contactsManager.getContacts().size}):\n")
            for (c in contactsManager.getContacts()) {
                sb.append("${c.name} : ${c.phone}\n")
            }
            sb.append("\nMessages (${allSms.size}):\n")
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
            for (m in allSms) {
                val dir = if (m.isOutgoing) "ارسالی" else "دریافتی"
                sb.append("[${fmt.format(Date(m.timestamp))}] ($dir) ${m.address}: ${m.body}\n")
            }
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "پشتیبان پیامک‌ها و مخاطبین Samen Pro")
                putExtra(Intent.EXTRA_TEXT, sb.toString())
            }
            startActivity(Intent.createChooser(sendIntent, "ذخیره یا ارسال فایل پشتیبان"))
        } catch (e: Exception) {
            Toast.makeText(this, "خطا در تهیه پشتیبان: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showUssdResponseDialog(ussdText: String, interactive: Boolean) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(14), dp(18), dp(8)) }
        box.addView(TextView(this).apply { text = ussdText; textSize = 14.5f; setTextIsSelectable(true); setPadding(0, 0, 0, dp(10)) })
        val replyInput = if (interactive) EditText(this).apply { hint = "پاسخ (مثلاً 1 یا 2)"; gravity = Gravity.CENTER }.also { box.addView(it) } else null
        val builder = AlertDialog.Builder(this).setTitle("📡 پاسخ USSD").setView(box)
        if (interactive && replyInput != null) {
            builder.setPositiveButton("ارسال پاسخ") { _, _ ->
                val ans = replyInput.text.toString().trim()
                if (ans.isNotBlank()) sendEncryptedToHost(JSONObject().put("type", "CMD_USSD_REPLY").put("reply", ans).toString())
            }
            builder.setNegativeButton("بستن") { _, _ -> sendEncryptedToHost(JSONObject().put("type", "CMD_USSD_CANCEL").toString()) }
        } else {
            builder.setPositiveButton("بستن") { _, _ -> sendEncryptedToHost(JSONObject().put("type", "CMD_USSD_CANCEL").toString()) }
        }
        try { activeUssdDialog?.dismiss() } catch (_: Exception) {}
        activeUssdDialog = builder.show()
    }

    // ==================== ناوبری پایین ====================
    private fun buildBottomNav(): View {
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(colSurface)
            setPadding(dp(4), dp(8), dp(4), dp(10))
        }
        val isHost = (deviceRole == RoleOnboardingManager.ROLE_HOST)
        val tabItems = if (isHost) {
            listOf(Pair(0, "داشبورد"), Pair(4, "گزارشات"))
        } else {
            listOf(Pair(0, "داشبورد"), Pair(1, "تماس"), Pair(2, "پیامک"), Pair(3, "مخاطبین"), Pair(4, "گزارشات"))
        }
        navButtons.clear()
        for ((tabIdx, label) in tabItems) {
            val tv = TextView(this).apply {
                text = label
                tag = tabIdx
                textSize = if (isHost) 13f else 11.5f
                gravity = Gravity.CENTER
                setPadding(dp(2), dp(10), dp(2), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(6), 0, dp(6), 0) }
                setOnClickListener { switchTab(tabIdx) }
            }
            navButtons.add(tv)
            nav.addView(tv)
        }
        return nav
    }

    private fun switchTab(index: Int) {
        val safeIndex = if (deviceRole == RoleOnboardingManager.ROLE_HOST && index in 1..3) 0 else index
        activeTab = safeIndex
        if (safeIndex == 1) {
            ClientBridgeService.clearMissedCalls(this)
            ClientBridgeService.updateAppIconBadge(this)
            updateSmsNavBadge()
        } else if (safeIndex == 2) {
            if (::smsUiManager.isInitialized) smsUiManager.refreshThreads()
            updateSmsNavBadge()
        } else if (safeIndex == 3) {
            if (isConnected && contactsManager.getContacts().isEmpty()) {
                sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_CONTACTS").toString())
            }
            refreshContactsUI(if (::contactSearchInput.isInitialized) contactSearchInput.text.toString() else "")
        }
        tabDashboard.visibility = if (safeIndex == 0) View.VISIBLE else View.GONE
        tabCalls.visibility = if (safeIndex == 1) View.VISIBLE else View.GONE
        tabSms.visibility = if (safeIndex == 2) View.VISIBLE else View.GONE
        tabContacts.visibility = if (safeIndex == 3) View.VISIBLE else View.GONE
        tabLogs.visibility = if (safeIndex == 4) View.VISIBLE else View.GONE

        CommercialThemeEngine.applyFontRecursively(this, contentContainer)
        navButtons.forEach { tv ->
            val btnTabIdx = (tv.tag as? Int) ?: -1
            if (btnTabIdx == safeIndex) {
                tv.setTextColor(Color.WHITE); tv.setTypeface(null, Typeface.BOLD); tv.background = roundedBg(colAccent, 12)
            } else {
                tv.setTextColor(colSubText); tv.setTypeface(null, Typeface.NORMAL); tv.background = null
            }
        }
    }

    // ==================== اتصال شبکه و بلوتوث ====================
    private fun connectToHost(hostIp: String) {
        if (hostIp.isBlank()) return
        userManuallyDisconnected = false
        getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit().putString("host_ip", hostIp).apply()
        val svcIntent = Intent(this, ClientBridgeService::class.java).apply {
            action = ClientBridgeService.ACTION_CONNECT
            putExtra(ClientBridgeService.EXTRA_HOST_IP, hostIp)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svcIntent) else startService(svcIntent)
        updateBadge("● در حال اتصال...", colAmber)
    }

    private fun connectToHostBluetooth(mac: String, name: String) {
        userManuallyDisconnected = false
        val svcIntent = Intent(this, ClientBridgeService::class.java).apply {
            action = ClientBridgeService.ACTION_CONNECT_BT
            putExtra(ClientBridgeService.EXTRA_BT_MAC, mac)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svcIntent) else startService(svcIntent)
        updateBadge("● اتصال بلوتوث...", colAmber)
        appendLog("اتصال بلوتوث به $name")
    }

    private fun normalizeDialString(raw: String): String {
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

    private fun makeRemoteCall(rawNumber: String) {
        if (!isConnected) {
            Toast.makeText(this, "ابتدا به گوشی اول متصل شوید", Toast.LENGTH_SHORT).show()
            return
        }
        val number = normalizeDialString(rawNumber)
        if (number.isBlank()) return
        sendEncryptedToHost(JSONObject().put("type", "CMD_DIAL").put("number", number).put("simSlot", selectedSimSlot).toString())
        val isUssd = number.endsWith("#") && (number.startsWith("*") || number.startsWith("#"))
        if (!isUssd) {
            showInCallScreen(number, isIncoming = false)
            if (!bluetoothHeadsetMode) {
                sendStartAudioCommandToHost()
                startLocalAudioBridge()
            }
        } else {
            Toast.makeText(this, "در حال اجرای کد دستوری $number ...", Toast.LENGTH_SHORT).show()
            appendLog("ارسال کد USSD: $number")
        }
    }

    private fun startLocalAudioBridge() {
        val targetIp = connectedHostIp.removePrefix("BT:").trim().ifBlank { "192.168.43.1" }
        callAudioRouter?.stopCallBridge()
        isMicMuted = false
        if (::btnInCallMute.isInitialized) {
            btnInCallMute.background = roundedBg(colCard, 40)
            btnInCallMute.text = "🎙️ میکروفون"
        }
        callAudioRouter = CallAudioRouter(
            context = this,
            initialRemoteIp = targetIp,
            isHostMode = false,
            onStatsUpdated = { rttMs, lossPct, rxPkts, txPkts ->
                runOnUiThread {
                    if (::inCallQualityTv.isInitialized && ::inCallDuplexTv.isInitialized) {
                        val qLabel = when {
                            lossPct <= 2 && rttMs <= 45 -> "عالی (${rttMs}ms)"
                            lossPct <= 8 -> "متوسط (${rttMs}ms)"
                            else -> "ضعیف (${lossPct}% افت)"
                        }
                        inCallQualityTv.text = "📶 اتصال J2: $qLabel"
                        inCallQualityTv.setTextColor(if (lossPct <= 5) colGreen else colAmber)

                        val duplexActive = rxPkts > 0 && txPkts > 0
                        inCallDuplexTv.text = if (duplexActive) "🎙️ صدای دوطرفه: فعال ✅" else "🎙️ در انتظار جریان صوت..."
                        inCallDuplexTv.setTextColor(if (duplexActive) colAccent else colAmber)
                    }
                }
            }
        ).also {
            it.startCallBridge()
            it.setAudioRoute(selectedAudioRoute)
        }
    }

    private fun stopLocalAudioBridge() {
        callAudioRouter?.stopCallBridge()
        callAudioRouter = null
    }

    private fun disconnectClient() {
        val svcIntent = Intent(this, ClientBridgeService::class.java).apply { action = ClientBridgeService.ACTION_DISCONNECT }
        try { startService(svcIntent) } catch (_: Exception) {}
        isConnected = false
    }

    private fun sendEncryptedToHost(plainJson: String) {
        ClientBridgeService.sendEncrypted(plainJson)
    }

    private fun getUnreadCount(address: String): Int {
        val norm = contactsManager.normalizePhone(address).ifBlank { address }
        return getSharedPreferences("itell_unread_v4", Context.MODE_PRIVATE).getInt(norm, 0)
    }

    private fun clearUnreadCount(address: String) {
        val norm = contactsManager.normalizePhone(address).ifBlank { address }
        getSharedPreferences("itell_unread_v4", Context.MODE_PRIVATE).edit().remove(norm).apply()
        updateSmsNavBadge()
        ClientBridgeService.updateAppIconBadge(this)
    }

    private fun getTotalUnreadSmsCount(): Int {
        val all = getSharedPreferences("itell_unread_v4", Context.MODE_PRIVATE).all
        var total = 0
        for (v in all.values) {
            if (v is Int && v > 0) total += v
        }
        return total
    }

    private fun updateSmsNavBadge() {
        if (deviceRole == RoleOnboardingManager.ROLE_HOST) return
        runOnUiThread {
            val callBtn = navButtons.firstOrNull { (it.tag as? Int) == 1 }
            if (callBtn != null) {
                val missed = ClientBridgeService.getMissedCallsCount(this)
                callBtn.text = if (missed > 0) "تماس ($missed)" else "تماس"
            }
            val smsBtn = navButtons.firstOrNull { (it.tag as? Int) == 2 }
            if (smsBtn != null) {
                val totalSms = getTotalUnreadSmsCount()
                smsBtn.text = if (totalSms > 0) "پیامک ($totalSms)" else "پیامک"
            }
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("call_channel", "تماس ورودی", NotificationManager.IMPORTANCE_HIGH))
            nm.createNotificationChannel(NotificationChannel("sms_channel", "پیامک جدید", NotificationManager.IMPORTANCE_HIGH))
            nm.createNotificationChannel(NotificationChannel("alert_channel", "هشدارهای سیستم", NotificationManager.IMPORTANCE_HIGH))
        }
    }

    private fun showAlertNotification(id: Int, title: String, content: String, channelId: String, otpCode: String?) {
        val builder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setContentTitle(title).setContentText(content)
            .setPriority(NotificationCompat.PRIORITY_MAX).setDefaults(NotificationCompat.DEFAULT_ALL).setAutoCancel(true)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(id, builder.build())
    }

    private fun updateBadge(text: String, color: Int) {
        if (::statusBadge.isInitialized) {
            statusBadge.text = text
            statusBadge.background = roundedBg(color, 20)
        }
    }

    private fun appendLog(msg: String) {
        val t = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        runOnUiThread {
            if (::logText.isInitialized) {
                if (logText.lineCount > 250) logText.text = "— پاکسازی خودکار —\n"
                logText.append("[$t] $msg\n")
            }
        }
    }

    // ==================== ابزارک‌های پایه ====================
    private fun cardContainer(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedBg(colCard, 16)
        setPadding(dp(14), dp(14), dp(14), dp(14))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, dp(10)) }
    }

    private fun styledInput(hintText: String): EditText = EditText(this).apply {
        hint = hintText; setHintTextColor(colSubText); setTextColor(colText); textSize = 14f
        background = roundedBg(colSurface, 10); setPadding(dp(12), dp(10), dp(12), dp(10))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(6), 0, 0) }
    }

    private fun styledButton(label: String, bgColor: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label; textSize = 13f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
        setPadding(dp(12), dp(11), dp(12), dp(11)); background = roundedBg(bgColor, 12); setOnClickListener { onClick() }
    }

    private fun smallChip(label: String, bgColor: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label; textSize = 11f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
        setPadding(dp(10), dp(6), dp(10), dp(6)); background = roundedBg(bgColor, 10)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(4), 0, 0, 0) }
        setOnClickListener { onClick() }
    }

    private fun circleActionBtn(label: String, bgColor: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label; textSize = 12f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        background = roundedBg(bgColor, 40)
        layoutParams = LinearLayout.LayoutParams(dp(84), dp(84)).apply { setMargins(dp(10), 0, dp(10), 0) }
        setOnClickListener { onClick() }
    }

    private fun roundedBg(color: Int, radiusDp: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radiusDp).toFloat()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun requestAllPermissions() {
        val perms = mutableListOf(
            Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS,
            Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.WRITE_CALL_LOG,
            Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS, Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) perms.add(Manifest.permission.ANSWER_PHONE_CALLS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
            perms.add(Manifest.permission.BLUETOOTH_SCAN)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        val needed = perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isNotEmpty()) ActivityCompat.requestPermissions(this, needed.toTypedArray(), 300)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !android.provider.Settings.canDrawOverlays(this)) {
            val askedOverlay = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).getBoolean("asked_overlay_perm", false)
            if (!askedOverlay) {
                getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit().putBoolean("asked_overlay_perm", true).apply()
                try {
                    android.app.AlertDialog.Builder(this)
                        .setTitle("مجوز نمایش تماس روی صفحه")
                        .setMessage("برای اینکه هنگام زنگ خوردن گوشی اول، صفحه تماس بلافاصله روی گوشی دوم باز شود، گزینه «نمایش روی سایر برنامه‌ها» (Appear on top) را برای Samen Pro روشن کنید.")
                        .setPositiveButton("فعال‌سازی") { _, _ ->
                            try {
                                val intent = Intent(
                                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    android.net.Uri.parse("package:$packageName")
                                )
                                startActivity(intent)
                            } catch (_: Exception) {}
                        }
                        .setNegativeButton("بعداً", null)
                        .show()
                } catch (_: Exception) {}
            }
        }
    }

    private fun requestDefaultSmsRole() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val rm = getSystemService(android.app.role.RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(android.app.role.RoleManager.ROLE_SMS)) {
                    if (!rm.isRoleHeld(android.app.role.RoleManager.ROLE_SMS)) {
                        @Suppress("DEPRECATION")
                        startActivityForResult(rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_SMS), 4091)
                    } else {
                        Toast.makeText(this, "همگام‌سازی کامل پیامک با سیستم از قبل فعال است ✅", Toast.LENGTH_SHORT).show()
                    }
                    return
                }
            }
            val intent = Intent(android.provider.Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT).apply {
                putExtra(android.provider.Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, packageName)
            }
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "وارد تنظیمات گوشی ← برنامه‌های پیش‌فرض (Default apps) شوید و برنامه پیامک را Samen Pro انتخاب کنید", Toast.LENGTH_LONG).show()
        }
    }
}
