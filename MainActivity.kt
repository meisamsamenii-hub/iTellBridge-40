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
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

data class SmsItem(val address: String, val body: String, val timestamp: Long, val isOutgoing: Boolean, var status: String = "")
data class CallLogItem(val number: String, val name: String, val type: Int, val date: Long, val duration: Long)

class MainActivity : AppCompatActivity() {

    // پالت رنگی Samen Pro 9.0 — Midnight Glass (سرمه‌ای / مشکی / آبی)
    private val colBg = SamenGlass.BG
    private val colSurface = SamenGlass.SURFACE
    private val colCard = SamenGlass.CARD
    private val colCardLight = SamenGlass.CARD_HIGH
    private val colAccent = SamenGlass.ACCENT
    private val colGreen = SamenGlass.SUCCESS
    private val colRed = SamenGlass.DANGER
    private val colAmber = SamenGlass.WARNING
    private val colPurple = Color.parseColor("#8B5CF6")
    private val colText = SamenGlass.TEXT
    private val colSubText = SamenGlass.TEXT_MUTED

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

    // نشست تماس فعال (مستقل از رابط کاربری)
    private var callSessionActive = false
    private var callSessionIncoming = false
    private var callSessionNumber = ""
    private var callSessionName = ""
    private var incomingRingSilenced = false
    private var callOverlayMinimized = false

    // نوار تماس فعال (Persistent Active Call Bar)
    private lateinit var activeCallBar: LinearLayout
    private lateinit var callBarName: TextView
    private lateinit var callBarNumber: TextView
    private lateinit var callBarDuration: TextView
    private lateinit var callBarMute: TextView
    private lateinit var callBarSpeaker: TextView

    // ویوهای سراسری
    private lateinit var rootFrame: FrameLayout
    private lateinit var statusBadge: TextView
    private lateinit var contentContainer: FrameLayout
    private val navButtons = mutableListOf<LinearLayout>()
    private val navIcons = mutableListOf<IOS27.IconView>()
    private val navLabels = mutableListOf<TextView>()

    // صفحه تمام‌صفحه تماس (In-Call Screen)
    private lateinit var inCallOverlay: LinearLayout
    private lateinit var inCallAvatar: TextView
    private lateinit var inCallName: TextView
    private lateinit var inCallNumber: TextView
    private lateinit var inCallStatus: TextView
    private lateinit var btnInCallAnswer: TextView
    private lateinit var btnInCallRejectSms: TextView
    private lateinit var btnInCallEnd: TextView
    private lateinit var inCallAnswerRow: LinearLayout
    private lateinit var inCallActivePanel: LinearLayout
    private lateinit var inCallAvatarRing: View
    private var inCallVisualRinging = false
    private lateinit var btnInCallMute: TextView
    private lateinit var btnInCallEarpiece: TextView
    private lateinit var btnInCallSpeaker: TextView
    private lateinit var btnInCallBluetooth: TextView
    private lateinit var inCallQualityTv: TextView
    private lateinit var inCallDuplexTv: TextView
    private lateinit var inCallWaitingPanel: LinearLayout
    private lateinit var inCallWaitingName: TextView
    private lateinit var inCallWaitingNumber: TextView
    private lateinit var inCallWaitingActive: TextView
    private var selectedAudioRoute: Int = CallAudioRouter.ROUTE_EARPIECE

    // تب‌ها
    private lateinit var tabDashboard: View
    private lateinit var tabCalls: View
    private lateinit var tabDialer: View
    private lateinit var tabSms: View
    private lateinit var tabContacts: View
    private lateinit var tabLogs: View

    // کنترل‌های تب مخاطبین و گزارشات
    private lateinit var contactSearchInput: EditText
    private lateinit var contactsListContainer: LinearLayout
    private lateinit var contactsScroll: ScrollView
    private lateinit var contactIndexStrip: LinearLayout
    private lateinit var contactCountLabel: TextView
    private lateinit var contactSortChip: TextView
    private val contactFilterChips = mutableListOf<TextView>()
    private val contactsLetterTargets = LinkedHashMap<String, View>()
    private var contactsFilter = 0
    private var contactsSort = 0
    private var contactsLastSig = ""
    private lateinit var logText: TextView

    private val callTimerRunnable = object : Runnable {
        override fun run() {
            if (!isCallTimerRunning) return
            val elapsedSec = (System.currentTimeMillis() - callStartTimeMs) / 1000
            val min = elapsedSec / 60
            val sec = elapsedSec % 60
            inCallStatus.text = String.format(Locale.US, "در حال مکالمه • %02d:%02d", min, sec)
            refreshCallBar()
            uiHandler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sb = StringBuilder()
                sb.append("=== Samen Pro Crash ===\n")
                sb.append("time: ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.getDefault()).format(java.util.Date())}\n")
                sb.append("thread: ${thread.name}\n")
                sb.append(throwable.javaClass.name).append(": ").append(throwable.message).append('\n')
                for (el in throwable.stackTrace.take(40)) sb.append("    at ").append(el).append('\n')
                var cause = throwable.cause
                while (cause != null) {
                    sb.append("Caused by: ").append(cause.javaClass.name).append(": ").append(cause.message).append('\n')
                    for (el in cause.stackTrace.take(20)) sb.append("    at ").append(el).append('\n')
                    cause = cause.cause
                }
                getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit().putString("last_crash", sb.toString().take(3900)).apply()
                try {
                    val dir = applicationContext.getExternalFilesDir(null) ?: applicationContext.filesDir
                    java.io.File(dir, "SamenCrash.txt").writeText(sb.toString())
                } catch (_: Throwable) {}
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

        // در نسخهٔ گوشی اول، اگر روت در دسترس باشد، مسیر صدا به‌صورت پیش‌فرض
        // روی حالت HD (ضبط دیجیتال از مکالمه + تزریق ALSA) قرار می‌گیرد،
        // نه حالت هندزفری بلوتوث.
        if (Edition.IS_LITE) {
            Thread {
                try {
                    if (DownlinkCapture.hasRoot()) {
                        getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit()
                            .putBoolean("direct_wifi_voice_v96", true)
                            .apply()
                        runOnUiThread { bluetoothHeadsetMode = false }
                    }
                } catch (_: Exception) {}
            }.start()
        }

        SamenGlass.tuneWindow(this)
        rootFrame = FrameLayout(this).apply {
            if (ThemeManager.isDark(this@MainActivity)) {
                setBackground(SamenGlass.backdrop(this@MainActivity))
            } else {
                setBackgroundColor(ThemeManager.Light.BG)
            }
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        applySystemBarInsets(rootFrame)

        // قفل فعال‌سازی: تا وقتی کد درست وارد نشود، هیچ بخشی از برنامه باز نمی‌شود.
        if (!licenseManager.isActivated()) {
            val lock = buildLicenseLockOverlay()
            licenseLockOverlay = lock
            rootFrame.addView(lock)
            setContentView(rootFrame)
            CommercialThemeEngine.applyFontRecursively(this, rootFrame)
            return
        }

        // نقش را نسخهٔ نصب‌شده تعیین می‌کند: Bridge Lite فقط گوشی اول (Host) و
        // Main فقط گوشی دوم (Client). انتخاب دستی نقش حذف شد تا کاربر دو گوشی را
        // اشتباه نصب نکند. مقدار ذخیره‌شده هم همیشه با نسخه هم‌تراز می‌شود.
        deviceRole = roleManager.getEffectiveRole()
        roleManager.setRole(deviceRole)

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
        tabDialer = buildDialerTab()
        tabSms = buildSmsTabV6()
        tabContacts = buildContactsTab()
        tabLogs = buildMoreTabV9()

        contentContainer.addView(tabDashboard)
        contentContainer.addView(tabCalls)
        contentContainer.addView(tabDialer)
        contentContainer.addView(tabSms)
        contentContainer.addView(tabContacts)
        contentContainer.addView(tabLogs)
        mainLayout.addView(contentContainer)

        // نوار تماس فعال بین محتوا و ناوبری پایین قرار می‌گیرد تا دکمه‌ها را نپوشاند.
        activeCallBar = buildActiveCallBar()
        activeCallBar.visibility = View.GONE
        mainLayout.addView(activeCallBar)
        mainLayout.addView(buildBottomNav())

        rootFrame.addView(mainLayout)

        // صفحه تماس روی کل پنجره می‌نشیند (تماس تمام‌صفحه)؛ با کوچک‌کردن، نوار تماس
        // فعال نمایش داده می‌شود و هدر و ناوبری دوباره در دسترس قرار می‌گیرند.
        inCallOverlay = buildInCallOverlayV9()
        inCallOverlay.visibility = View.GONE
        rootFrame.addView(inCallOverlay)

        // فعال‌سازی لایسنس حذف شد؛ برنامه بدون محدودیت اجرا می‌شود.

        setContentView(rootFrame)
        CommercialThemeEngine.applyFontRecursively(this, rootFrame)
        switchTab(0)
        updateSmsNavBadge()

        HostBridgeService.onHostLog = { msg -> appendLog(msg) }
        bindClientServiceCallbacks()
        // گوشی میزبان: سرویس را همیشه فعال نگه دار تا بعد از تماس/کرش دوباره راه‌اندازی شود.
        if (deviceRole == RoleOnboardingManager.ROLE_HOST) {
            val intent = Intent(this, HostBridgeService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
        }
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
        if (callSessionActive && !callOverlayMinimized && ::inCallOverlay.isInitialized && inCallOverlay.visibility == View.VISIBLE) {
            minimizeCallScreen()
            return
        }
        if (activeTab == 3 && ::smsUiManager.isInitialized && smsUiManager.handleBackPress()) {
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

    /**
     * از اندروید ۱۵ به بعد (targetSdk 35+) پنجره تمام‌صفحه است و محتوا زیر
     * نوار وضعیت می‌رود. این تابع فضای نوارها را به‌صورت padding اضافه می‌کند.
     */
    private fun applySystemBarInsets(target: View) {
        ViewCompat.setOnApplyWindowInsetsListener(target) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            // When the soft keyboard is open, pad the bottom by the IME height so
            // the composer stays visible; otherwise use the navigation bar height.
            val bottom = if (ime.bottom > systemBars.bottom) ime.bottom else systemBars.bottom
            v.setPadding(0, systemBars.top, 0, bottom)
            insets
        }
        ViewCompat.requestApplyInsets(target)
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

    /**
     * دکمه فیزیکی کاهش صدا فقط در حالت «تماس ورودی در حال زنگ» مصرف می‌شود.
     * در مکالمه فعال مصرف نمی‌شود تا کنترل صدای مکالمه خراب نشود.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val isVolumeKey = event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || event.keyCode == KeyEvent.KEYCODE_VOLUME_UP
        if (isVolumeKey && callSessionActive && callSessionIncoming) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && !incomingRingSilenced) {
                silenceIncomingRingtone()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun silenceIncomingRingtone() {
        incomingRingSilenced = true
        ClientBridgeService.silenceRingtone()
        if (::inCallStatus.isInitialized) {
            inCallStatus.text = "زنگ قطع شد — تماس در انتظار پاسخ"
            inCallStatus.setTextColor(IOS27.WARNING)
        }
        refreshInCallVisualState()
        Toast.makeText(this, "زنگ تماس قطع شد (تماس رد نشد)", Toast.LENGTH_SHORT).show()
        refreshCallBar()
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
        if (openTab in 0..5) {
            intent?.removeExtra("OPEN_TAB_INDEX")
            // نقشه تب‌های نسخه‌های قبلی (بدون شماره‌گیر) به نوار جدید شش‌تبی
            val mappedTab = when (openTab) {
                2 -> 3
                3 -> 4
                4 -> 5
                else -> openTab
            }
            switchTab(mappedTab)
            val senderPhone = intent?.getStringExtra("OPEN_SMS_SENDER") ?: ""
            if (mappedTab == 3 && senderPhone.isNotBlank() && ::smsUiManager.isInitialized) {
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
                    val label = currentTransportLabel()
                    updateBadge("● متصل • $label", colGreen)
                    if (::dashboardPro.isInitialized) {
                        dashboardPro.updateConnectionState(true, label, "ارتباط امن با گوشی اول برقرار است ($ip) • $label", ip = ip)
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
        if (deviceRole == RoleOnboardingManager.ROLE_HOST) {
            val prefs = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
            if (!HostBridgeService.isRunning && prefs.getBoolean("was_host_running", true)) {
                val intent = Intent(this, HostBridgeService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
            }
            if (HostBridgeService.isRunning) {
                updateBadge("● میزبان فعال", colGreen)
                dashboardPro.updateConnectionState(
                    true,
                    "گوشی اول فعال",
                    "IP محلی: ${HostBridgeService.getLocalIpAddress()} • آماده اتصال گوشی دوم"
                )
            }
        } else if (isConnected) {
            updateBadge("● متصل • ${currentTransportLabel()}", colGreen)
            sendEncryptedToHost(JSONObject().put("type", "CMD_PING").toString())
            sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_SMS").toString())
            sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_CALLLOG").toString())
            if (contactsManager.getContacts().isEmpty()) {
                sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_CONTACTS").toString())
            }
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
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(18), dp(10), dp(18), dp(4))
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = if (Edition.IS_LITE) "Bridge Lite" else "Samen Pro"
            textSize = 17f
            setTextColor(colText)
            typeface = IOS27.fontTitle()
            letterSpacing = -0.01f
        })
        titleCol.addView(TextView(this).apply {
            text = if (deviceRole == RoleOnboardingManager.ROLE_HOST) "میزبان سیم‌کارت (J2)" else "گوشی دوم — کنترل کامل (S26)"
            textSize = 9.5f
            setTextColor(SamenGlass.TEXT_DIM)
            setPadding(0, dp(1), 0, 0)
        })

        statusBadge = TextView(this).apply {
            text = "آفلاین"
            textSize = 10.5f
            setTextColor(SamenGlass.TEXT)
            typeface = IOS27.fontTitle()
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = IOS27.tinted(this@MainActivity, colRed, 20, 0x24)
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
            isDark = ThemeManager.isDark(this),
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
                showPremiumSettings()
            },
            onOpenConnections = {
                showConnectionCenter()
            },
            onDisconnect = {
                userManuallyDisconnected = true
                disconnectClient()
                updateBadge("● آفلاین", colRed)
                if (::dashboardPro.isInitialized) {
                    dashboardPro.updateConnectionState(false, "آفلاین", "اتصال به صورت دستی قطع شد")
                }
            },
            onReconnect = {
                val savedIp = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).getString("host_ip", "") ?: ""
                val target = connectedHostIp.removePrefix("BT:").ifBlank { savedIp }
                userManuallyDisconnected = false
                if (target.isNotBlank()) {
                    connectToHost(target)
                } else {
                    showConnectionPickerDialog()
                }
            },
            onOpenTab = { tab -> switchTab(tab) },
            onSyncAll = {
                if (isConnected) {
                    sendEncryptedToHost(JSONObject().put("type", "CMD_PING").toString())
                    sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_SMS").toString())
                    sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_CALLLOG").toString())
                    sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_CONTACTS").toString())
                    Toast.makeText(this, "در حال همگام‌سازی پیامک، تماس و مخاطبین...", Toast.LENGTH_SHORT).show()
                } else {
                    showConnectionCenter()
                }
            }
        )
        return dashboardPro.buildRootView()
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
                if (Edition.IS_LITE) {
                    // مجوز REQUEST_IGNORE_BATTERY_OPTIMIZATIONS فقط در نسخهٔ گوشی اول است.
                    startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName")))
                } else {
                    // گوشی دوم این مجوز را ندارد؛ صفحهٔ فهرست برنامه‌ها باز می‌شود.
                    startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    Toast.makeText(this, "Samen Pro Main را پیدا کنید و «بدون محدودیت» را انتخاب کنید", Toast.LENGTH_LONG).show()
                }
            } catch (_: Exception) {}
        }
    }

    // ==================== تب ۲: تماس چپ‌چین نسخه ۶.۰ (+98 Fix + T9) ====================
    private fun buildCallsTabV6(): View {
        callLogPro = CallLogProManager(
            context = this,
            onDial = { num -> makeRemoteCall(num) },
            onSmsToNumber = { num ->
                switchTab(3)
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
            },
            onSaveContact = { num -> saveContactFromCallLog(num) },
            onDialWithSim = { num, sim -> makeRemoteCallWithSim(num, sim) },
            onToggleBlock = { num, blocked ->
                if (isConnected) {
                    sendEncryptedToHost(
                        JSONObject().put("type", "CMD_BLOCK_NUMBER")
                            .put("number", num)
                            .put("blocked", blocked)
                            .toString()
                    )
                }
                Toast.makeText(
                    this,
                    if (blocked) "$num بلاک شد" else "بلاک $num برداشته شد",
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
        return callLogPro.buildRootView()
    }

    // ==================== تب ۳: پیامک حبابی نسخه ۶.۰ (بدون قطع کیبورد + ماندگاری تیک) ====================
    private fun buildSmsTabV6(): View {
        smsUiManager = SmsUiManager(
            context = this,
            isDark = ThemeManager.isDark(this),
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
    // چیدمان این صفحه مستقل از RTL بقیهٔ برنامه، LTR است: آواتار در چپ، شماره‌ها
    // LTR و چپ‌چین. نام‌های فارسی با Bidi طبیعی خودشان راست‌به‌چپ دیده می‌شوند.
    private fun buildContactsTab(): View {
        contactsFilter = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
            .getInt("contacts_filter", 0)
        contactsSort = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
            .getInt("contacts_sort", 0)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(18), dp(8), dp(18), dp(6))
        }

        // ---------- Header: add button (top-left) + title + sync ----------
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        val addBtn = IOS27.iconButton(this, IOS27.Icon.PLUS, 18, IOS27.accent(this), IOS27.tinted(this, IOS27.ACCENT, 21, 0x26))
        addBtn.contentDescription = "افزودن مخاطب"
        addBtn.setOnClickListener { showAddContactDialog() }
        titleRow.addView(addBtn)
        titleRow.addView(IOS27.title(this, "مخاطبین", 26f).apply {
            textDirection = View.TEXT_DIRECTION_RTL
            gravity = Gravity.START
            setPadding(dp(10), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val syncChip = TextView(this).apply {
            text = "همگام‌سازی"
            textSize = 11f
            setTextColor(IOS27.accent(this@MainActivity))
            typeface = IOS27.fontTitle()
            background = IOS27.withRipple(IOS27.tinted(this@MainActivity, IOS27.ACCENT, 20, 0x1F), 0x26FFFFFF)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            isClickable = true
            textDirection = View.TEXT_DIRECTION_RTL
            setOnClickListener { showContactSyncSheet() }
            IOS27.press(this)
        }
        titleRow.addView(syncChip)
        root.addView(titleRow)

        // ---------- Search: full width glass, stays above the list ----------
        val searchBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
            background = IOS27.withRipple(IOS27.glass(this@MainActivity, 20), 0x14FFFFFF)
            setPadding(dp(12), dp(2), dp(12), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        searchBox.addView(IOS27.icon(this@MainActivity, IOS27.Icon.SEARCH, 17, IOS27.dim(this@MainActivity)).apply {
            layoutParams = LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(8) }
        })
        contactSearchInput = EditText(this).apply {
            hint = "جستجوی نام یا شماره"
            setHintTextColor(IOS27.dim(this@MainActivity))
            setTextColor(IOS27.text(this@MainActivity))
            textSize = 13.5f
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(4), dp(10), 0, dp(10))
            isSingleLine = true
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    contactsLastSig = ""
                    refreshContactsUI(s?.toString() ?: "")
                }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            })
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        searchBox.addView(contactSearchInput)
        root.addView(searchBox)

        // ---------- Compact glass filter + sort ----------
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        contactFilterChips.clear()
        fun filterChip(label: String, idx: Int): TextView = TextView(this).apply {
            text = label
            textSize = 11f
            typeface = IOS27.fontTitle()
            textDirection = View.TEXT_DIRECTION_RTL
            gravity = Gravity.CENTER
            isClickable = true
            setPadding(dp(4), dp(8), dp(4), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(3), 0, dp(3), 0)
            }
            setOnClickListener {
                contactsFilter = idx
                getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
                    .edit().putInt("contacts_filter", idx).apply()
                contactsLastSig = ""
                paintContactFilterChips()
                refreshContactsUI(contactSearchInput.text.toString())
            }
            contactFilterChips.add(this)
        }
        filterRow.addView(filterChip("همه", 0))
        filterRow.addView(filterChip("گوشی اول", 1))
        filterRow.addView(filterChip("این گوشی", 2))
        contactSortChip = TextView(this).apply {
            textSize = 11f
            setTextColor(IOS27.muted(this@MainActivity))
            typeface = IOS27.fontBody()
            textDirection = View.TEXT_DIRECTION_RTL
            gravity = Gravity.CENTER
            background = IOS27.withRipple(IOS27.glass(this@MainActivity, 16), 0x1FFFFFFF)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(4) }
            setOnClickListener { showContactSortMenu(this) }
            IOS27.press(this)
        }
        filterRow.addView(contactSortChip)
        root.addView(filterRow)
        paintContactFilterChips()

        // ---------- Count ----------
        contactCountLabel = TextView(this).apply {
            textSize = 11.5f
            setTextColor(IOS27.dim(this@MainActivity))
            letterSpacing = 0.03f
            textDirection = View.TEXT_DIRECTION_RTL
            gravity = Gravity.START
            setPadding(dp(4), 0, dp(4), dp(6))
        }
        root.addView(contactCountLabel)

        // ---------- List + alphabet index ----------
        val listHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        contactsScroll = ScrollView(this).apply {
            clipToPadding = false
            isVerticalScrollBarEnabled = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        contactsListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(0, 0, dp(14), dp(10))
        }
        contactsScroll.addView(contactsListContainer)
        listHost.addView(contactsScroll)

        contactIndexStrip = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(dp(16), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                marginEnd = dp(0)
            }
        }
        listHost.addView(contactIndexStrip)
        root.addView(listHost)

        // Fast first paint: skeleton rows, then the real list.
        showContactsSkeleton()
        uiHandler.postDelayed({ refreshContactsUI(if (::contactSearchInput.isInitialized) contactSearchInput.text.toString() else "") }, 180)
        return root
    }

    private fun paintContactFilterChips() {
        contactFilterChips.forEachIndexed { idx, chip ->
            val active = idx == contactsFilter
            chip.setTextColor(if (active) IOS27.TEXT else IOS27.muted(this))
            chip.background = IOS27.withRipple(
                if (active) IOS27.tinted(this, IOS27.ACCENT, 16, 0x3A) else IOS27.glass(this, 16, 0x14FFFFFF, 0x08FFFFFF),
                0x26FFFFFF
            )
        }
        if (::contactSortChip.isInitialized) {
            contactSortChip.text = when (contactsSort) {
                1 -> "⇅ ی→آ"
                2 -> "⇅ جدید"
                else -> "⇅ آ→ی"
            }
        }
    }

    private fun showContactSortMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 0, 0, "نام از آ تا ی")
        menu.menu.add(0, 1, 1, "نام از ی تا آ")
        menu.menu.add(0, 2, 2, "تازه‌ترین مخاطبین")
        menu.setOnMenuItemClickListener { item ->
            contactsSort = item.itemId
            getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
                .edit().putInt("contacts_sort", contactsSort).apply()
            contactsLastSig = ""
            paintContactFilterChips()
            refreshContactsUI(contactSearchInput.text.toString())
            true
        }
        menu.show()
    }

    /** همان سه عمل قبلی؛ فقط داخل یک شیت شیشه‌ای جمع شده تا فضا کم شود. */
    private fun showContactSyncSheet() {
        val items = arrayOf("افزودن مخاطب جدید", "دریافت مخاطبین این گوشی", "دریافت مخاطبین گوشی اول")
        AlertDialog.Builder(this)
            .setTitle("همگام‌سازی مخاطبین")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showAddContactDialog()
                    1 -> {
                        showContactsSkeleton()
                        Thread {
                            val c = try { contactsManager.importFromDevice() } catch (_: Exception) { 0 }
                            runOnUiThread {
                                contactsLastSig = ""
                                Toast.makeText(this, "$c مخاطب اضافه شد", Toast.LENGTH_SHORT).show()
                                refreshContactsUI(contactSearchInput.text.toString())
                            }
                        }.start()
                    }
                    2 -> {
                        showContactsSkeleton()
                        sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_CONTACTS").toString())
                        Toast.makeText(this, "در حال دریافت مخاطبین گوشی اول...", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("بستن", null)
            .show()
    }

    private fun showContactsSkeleton() {
        if (!::contactsListContainer.isInitialized) return
        contactsListContainer.removeAllViews()
        if (::contactIndexStrip.isInitialized) contactIndexStrip.visibility = View.GONE
        if (::contactCountLabel.isInitialized) contactCountLabel.text = "در حال بارگذاری..."
        val card = IOS27.group(this)
        val bar = if (ThemeManager.isDark(this)) 0x1FFFFFFF else 0x14000000
        for (i in 0 until 6) {
            if (i > 0) card.addView(IOS27.hairline(this))
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(14), dp(14), dp(14))
            }
            row.addView(View(this).apply {
                background = IOS27.solid(this@MainActivity, bar, 22)
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) }
            })
            val lines = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            lines.addView(View(this).apply {
                background = IOS27.solid(this@MainActivity, bar, 6)
                layoutParams = LinearLayout.LayoutParams(dp(if (i % 2 == 0) 130 else 96), dp(11)).apply { bottomMargin = dp(8) }
            })
            lines.addView(View(this).apply {
                background = IOS27.solid(this@MainActivity, bar, 5)
                layoutParams = LinearLayout.LayoutParams(dp(78), dp(9))
            })
            row.addView(lines)
            card.addView(row)
        }
        contactsListContainer.addView(card)
    }

    private fun showAddContactDialog(prefillPhone: String = "") {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(20), dp(14), dp(20), dp(6))
        }
        val nameEt = EditText(this).apply {
            hint = "نام مخاطب"
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        }
        val phoneEt = EditText(this).apply {
            hint = "شماره تلفن"
            textDirection = View.TEXT_DIRECTION_LTR
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            inputType = android.text.InputType.TYPE_CLASS_PHONE
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        if (prefillPhone.isNotBlank()) phoneEt.setText(prefillPhone)
        layout.addView(nameEt)
        layout.addView(phoneEt)
        AlertDialog.Builder(this)
            .setTitle("افزودن مخاطب جدید")
            .setView(layout)
            .setPositiveButton("ذخیره") { _, _ ->
                val n = nameEt.text.toString().trim()
                val p = phoneEt.text.toString().trim()
                if (n.isNotEmpty() && p.isNotEmpty()) {
                    contactsManager.addContact(n, p, false, "this")
                    contactsLastSig = ""
                    refreshContactsUI(contactSearchInput.text.toString())
                }
            }
            .setNegativeButton("لغو", null)
            .show()
    }

    /** نمایش LTR و ایزولهٔ شماره داخل متن راست‌به‌چپ. */
    private fun ltrText(s: String): String = "\u2066\u200E${s.trim()}\u2069"

    private fun contactDigits(phone: String): String = phone.filter { it.isDigit() }

    private fun contactMatchesQuery(name: String, phone: String, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        if (name.contains(q, true)) return true
        if (phone.contains(q, true)) return true
        val qDigits = contactDigits(q)
        val pDigits = contactDigits(phone)
        if (qDigits.isEmpty() || pDigits.isEmpty()) return false
        if (pDigits.contains(qDigits)) return true
        // Compare with or without the country code: +98 912... == 0912... == 912...
        val a = qDigits.removePrefix("00").removePrefix("98").removePrefix("0")
        val b = pDigits.removePrefix("00").removePrefix("98").removePrefix("0")
        return a.isNotEmpty() && (b == a || b.endsWith(a) || a.endsWith(b))
    }

    private val contactCollator: java.text.Collator by lazy {
        java.text.Collator.getInstance(Locale("fa", "IR")).apply { strength = java.text.Collator.PRIMARY }
    }

    private val persianAlphabet = "آابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهی"

    private fun persianInitial(name: String): String {
        val ch = name.trim().firstOrNull() ?: return "#"
        val norm = when (ch) {
            'ي' -> 'ی'
            'ك' -> 'ک'
            'أ', 'إ', 'ا' -> 'ا'
            'ة' -> 'ه'
            else -> ch
        }
        return if (persianAlphabet.contains(norm)) norm.toString() else "#"
    }

    private fun sortContactList(list: List<ContactItem>): List<ContactItem> {
        return when (contactsSort) {
            2 -> list // تازه‌ترین‌ها اول: addContact هر مخاطب تازه را در ابتدا می‌گذارد
            else -> {
                val byName = Comparator<ContactItem> { a, b ->
                    val ia = persianInitial(a.name)
                    val ib = persianInitial(b.name)
                    val ga = if (ia == "#") 1 else 0
                    val gb = if (ib == "#") 1 else 0
                    if (ga != gb) ga - gb else contactCollator.compare(a.name, b.name)
                }
                if (contactsSort == 1) list.sortedWith(byName.reversed()) else list.sortedWith(byName)
            }
        }
    }

    private fun refreshContactsUI(query: String) {
        runOnUiThread {
            if (!::contactsListContainer.isInitialized) return@runOnUiThread
            val all = contactsManager.getContacts()
            val filtered = all.filter { c ->
                val bySource = when (contactsFilter) {
                    1 -> c.source != "this"
                    2 -> c.source == "this"
                    else -> true
                }
                bySource && contactMatchesQuery(c.name, c.phone, query)
            }
            val list = sortContactList(filtered)
            val sig = "$query|$contactsFilter|$contactsSort|" + list.joinToString(";") {
                it.name + "," + it.phone + "," + it.isFavorite + "," + it.source
            }
            if (sig == contactsLastSig) return@runOnUiThread
            contactsLastSig = sig

            contactsListContainer.removeAllViews()
            contactsLetterTargets.clear()
            if (::contactIndexStrip.isInitialized) contactIndexStrip.removeAllViews()
            if (::contactCountLabel.isInitialized) {
                contactCountLabel.text = if (query.isBlank()) {
                    "همه مخاطبین • ${list.size}"
                } else {
                    "نتیجه جستجو • ${list.size}"
                }
            }
            if (list.isEmpty()) {
                if (::contactIndexStrip.isInitialized) contactIndexStrip.visibility = View.GONE
                val empty = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    gravity = Gravity.CENTER
                    background = IOS27.glass(this@MainActivity, 24)
                    setPadding(dp(20), dp(30), dp(20), dp(30))
                }
                empty.addView(IOS27.icon(this@MainActivity, IOS27.Icon.CONTACTS, 34, IOS27.dim(this@MainActivity)).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { gravity = Gravity.CENTER_HORIZONTAL }
                })
                empty.addView(TextView(this).apply {
                    text = if (query.isBlank()) "هنوز مخاطبی ثبت نشده است" else "مخاطبی پیدا نشد"
                    textSize = 13f
                    textDirection = View.TEXT_DIRECTION_RTL
                    setTextColor(IOS27.muted(this@MainActivity))
                    gravity = Gravity.CENTER
                    setPadding(0, dp(12), 0, 0)
                })
                contactsListContainer.addView(empty)
                return@runOnUiThread
            }

            val grouped = contactsSort != 2
            var card = IOS27.group(this)
            var currentLetter = ""
            list.forEachIndexed { index, c ->
                if (grouped) {
                    val letter = persianInitial(c.name)
                    if (letter != currentLetter) {
                        if (currentLetter.isNotEmpty()) contactsListContainer.addView(card)
                        currentLetter = letter
                        val header = TextView(this).apply {
                            text = letter
                            textSize = 11.5f
                            setTextColor(IOS27.accent(this@MainActivity))
                            typeface = IOS27.fontTitle()
                            textDirection = View.TEXT_DIRECTION_RTL
                            gravity = Gravity.START
                            setPadding(dp(6), dp(8), dp(6), dp(5))
                        }
                        contactsListContainer.addView(header)
                        contactsLetterTargets[letter] = header
                        card = IOS27.group(this)
                    } else {
                        card.addView(IOS27.hairline(this))
                    }
                } else if (index > 0) {
                    card.addView(IOS27.hairline(this))
                }
                card.addView(buildContactRow(c))
            }
            contactsListContainer.addView(card)
            buildContactIndexStrip(grouped)
        }
    }

    private fun buildContactRow(c: ContactItem): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(10), dp(10))
            isClickable = true
            setOnClickListener { showContactDetailDialog(c.name, c.phone) }
            background = IOS27.withRipple(
                GradientDrawable().apply { setColor(Color.TRANSPARENT) },
                0x14FFFFFF
            )
        }
        row.addView(IOS27.avatar(this, c.name, c.phone, 44).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) }
        })
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        info.addView(TextView(this).apply {
            text = c.name
            textSize = 14.5f
            setTextColor(IOS27.text(this@MainActivity))
            typeface = IOS27.fontTitle()
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            gravity = Gravity.START
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        info.addView(TextView(this).apply {
            text = ltrText(c.phone)
            textSize = 12f
            setTextColor(IOS27.dim(this@MainActivity))
            textDirection = View.TEXT_DIRECTION_LTR
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            gravity = Gravity.START
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        row.addView(info)

        // آیکون‌های پیامک و تماس از ردیف حذف شدند؛ همهٔ کارها با لمس طولانی باز می‌شود.
        row.setOnLongClickListener {
            row.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            showContactActions(c)
            true
        }
        IOS27.press(row)
        return row
    }

    private fun buildContactIndexStrip(grouped: Boolean) {
        if (!::contactIndexStrip.isInitialized) return
        contactIndexStrip.removeAllViews()
        val show = grouped && contactsLetterTargets.size >= 4 && contactsManager.getContacts().size >= 12
        if (!show) {
            contactIndexStrip.visibility = View.GONE
            return
        }
        contactIndexStrip.visibility = View.VISIBLE
        val order = persianAlphabet.map { it.toString() } + "#"
        for (letter in order) {
            if (!contactsLetterTargets.containsKey(letter)) continue
            val tv = TextView(this).apply {
                text = letter
                textSize = 7.5f
                setTextColor(IOS27.dim(this@MainActivity))
                typeface = IOS27.fontTitle()
                gravity = Gravity.CENTER
                isClickable = true
                setPadding(0, dp(1), 0, dp(1))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(12)
                )
                setOnClickListener { v ->
                    if (!::contactsScroll.isInitialized) return@setOnClickListener
                    val target = contactsLetterTargets[letter] ?: return@setOnClickListener
                    contactsScroll.smoothScrollTo(0, target.top)
                    (v as? TextView)?.setTextColor(IOS27.accent(this@MainActivity))
                }
            }
            contactIndexStrip.addView(tv)
        }
    }

    /** کارت جزئیات مخاطب به سبک iOS؛ تماس، پیامک، ویرایش و سوابق تماس. */
    private fun showContactDetailDialog(name: String, phone: String) {
        val store = contactsManager.getContacts()
        val phones = store.filter { it.name == name }.map { it.phone }.ifEmpty { listOf(phone) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(18), dp(16), dp(18), dp(8))
        }
        box.addView(IOS27.avatar(this, name, phone, 96))
        box.addView(TextView(this).apply {
            text = name
            textSize = 20f
            setTextColor(IOS27.text(this@MainActivity))
            typeface = IOS27.fontTitle()
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(6))
        })
        val phoneCard = IOS27.group(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        val uniquePhones = phones.distinct()
        for (i in uniquePhones.indices) {
            val p = uniquePhones[i]
            if (i > 0) phoneCard.addView(IOS27.hairline(this))
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            row.addView(TextView(this).apply {
                text = ltrText(p)
                textSize = 14f
                setTextColor(IOS27.text(this@MainActivity))
                textDirection = View.TEXT_DIRECTION_LTR
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                gravity = Gravity.START
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(IOS27.iconButton(this, IOS27.Icon.PHONE, 16, IOS27.success(this), IOS27.tinted(this, IOS27.SUCCESS, 18, 0x22)).apply {
                contentDescription = "تماس با $p"
                setOnClickListener { makeRemoteCall(p) }
            })
            phoneCard.addView(row)
        }
        box.addView(phoneCard)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(4))
        }
        actions.addView(IOS27.pill(this, "تماس", IOS27.successFill(this, 20), Color.WHITE, IOS27.Icon.PHONE) {
            makeRemoteCall(phone)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        })
        actions.addView(IOS27.pill(this, "پیامک", IOS27.fill(this, 20), Color.WHITE, IOS27.Icon.SMS) {
            switchTab(3)
            if (::smsUiManager.isInitialized) smsUiManager.openChatWith(phone)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        box.addView(actions)

        val secondary = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        }
        secondary.addView(IOS27.pill(this, "ویرایش", IOS27.glass(this, 20), IOS27.text(this), null) {
            showEditContactDialog(name, phone)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        })
        secondary.addView(IOS27.pill(this, "سوابق تماس", IOS27.glass(this, 20), IOS27.text(this), IOS27.Icon.CALLS) {
            showContactCallHistory(name, phone)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        box.addView(secondary)

        AlertDialog.Builder(this)
            .setView(box)
            .setNegativeButton("بستن", null)
            .show()
    }

    /** منوی لمس طولانی روی مخاطب — منوی گرد به سبک تماس سامسونگ. */
    private fun showContactActions(c: ContactItem) {
        val blocked = BlockedNumbers.isBlocked(this, c.phone)
        SamsungActionSheet.show(
            activity = this,
            title = c.name.ifBlank { "بدون نام" },
            subtitle = "\u2066\u200E${c.phone}\u2069",
            avatarText = c.name,
            actions = listOf(
                SamsungActionSheet.Action("📞", "تماس") { makeRemoteCall(c.phone) },
                SamsungActionSheet.Action("💬", "پیامک") {
                    switchTab(3)
                    if (::smsUiManager.isInitialized) smsUiManager.openChatWith(c.phone)
                },
                SamsungActionSheet.Action("📋", "کپی شماره") {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("SamenPro", c.phone))
                    Toast.makeText(this, "شماره کپی شد", Toast.LENGTH_SHORT).show()
                },
                SamsungActionSheet.Action("📲", "سیم ۲") { makeRemoteCallWithSim(c.phone, 1) },
                SamsungActionSheet.Action("✏️", "ویرایش") { showEditContactDialog(c.name, c.phone) },
                SamsungActionSheet.Action("☑️", "انتخاب") { showContactsBulkDelete(c) },
                SamsungActionSheet.Action("🗑️", "حذف") {
                    AlertDialog.Builder(this)
                        .setTitle("حذف مخاطب")
                        .setMessage("«${c.name}» حذف شود؟")
                        .setPositiveButton("حذف") { _, _ ->
                            contactsManager.deleteContact(c.phone)
                            contactsLastSig = ""
                            refreshContactsUI(if (::contactSearchInput.isInitialized) contactSearchInput.text.toString() else "")
                            Toast.makeText(this, "مخاطب حذف شد", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton("لغو", null)
                        .show()
                }
            ),
            rows = listOf(
                SamsungActionSheet.Row("🚫", if (blocked) "رفع بلاک این شماره" else "بلاک کردن شماره", danger = !blocked) {
                    toggleBlockNumber(c.phone)
                }
            )
        )
    }

    /** بلاک یا رفع بلاک یک شماره روی هر دو گوشی. */
    private fun toggleBlockNumber(number: String) {
        val nowBlocked = BlockedNumbers.toggle(this, number)
        if (isConnected) {
            sendEncryptedToHost(
                JSONObject().put("type", "CMD_BLOCK_NUMBER")
                    .put("number", number)
                    .put("blocked", nowBlocked)
                    .toString()
            )
        }
        Toast.makeText(
            this,
            if (nowBlocked) "$number بلاک شد. تماس و پیامک آن رد می‌شود" else "بلاک $number برداشته شد",
            Toast.LENGTH_SHORT
        ).show()
    }

    /** تماس با انتخاب صریح سیم‌کارت (۱ یا ۲) بدون تغییر تنظیم پیش‌فرض. */
    private fun makeRemoteCallWithSim(rawNumber: String, sim: Int) {
        val previous = selectedSimSlot
        selectedSimSlot = sim
        try {
            makeRemoteCall(rawNumber)
        } finally {
            selectedSimSlot = previous
        }
    }

    /** انتخاب چندتایی مخاطبین و حذف دسته‌ای. */
    private fun showContactsBulkDelete(current: ContactItem) {
        val list = contactsManager.getContacts()
        if (list.isEmpty()) {
            Toast.makeText(this, "مخاطبی برای انتخاب نیست", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = list.map { "${it.name}  •  ${it.phone}" }.toTypedArray()
        val checked = BooleanArray(list.size) { list[it].phone == current.phone }
        AlertDialog.Builder(this)
            .setTitle("انتخاب مخاطب برای حذف")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("حذف انتخاب‌شده‌ها") { _, _ ->
                var count = 0
                for (i in checked.indices) {
                    if (checked[i]) {
                        contactsManager.deleteContact(list[i].phone)
                        count++
                    }
                }
                contactsLastSig = ""
                refreshContactsUI(if (::contactSearchInput.isInitialized) contactSearchInput.text.toString() else "")
                Toast.makeText(this, "$count مخاطب حذف شد", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("لغو", null)
            .show()
    }

    /** ذخیره یا ویرایش شماره‌ای که از سابقه تماس آمده است. */
    private fun saveContactFromCallLog(number: String) {
        val existing = contactsManager.getContacts().lastOrNull { it.phone == number }
        if (existing != null) showEditContactDialog(existing.name, existing.phone) else showAddContactDialog(number)
    }

    private fun showEditContactDialog(name: String, phone: String) {
        val et = EditText(this).apply {
            setText(name)
            hint = "نام مخاطب"
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        layout.addView(TextView(this).apply {
            text = ltrText(phone)
            textSize = 12f
            setTextColor(IOS27.muted(this@MainActivity))
            textDirection = View.TEXT_DIRECTION_LTR
            gravity = Gravity.START
            setPadding(dp(2), 0, 0, dp(6))
        })
        layout.addView(et)
        AlertDialog.Builder(this)
            .setTitle("ویرایش مخاطب")
            .setView(layout)
            .setPositiveButton("ذخیره") { _, _ ->
                val newName = et.text.toString().trim()
                if (newName.isNotEmpty()) {
                    contactsManager.updateContactName(phone, newName)
                    contactsLastSig = ""
                    refreshContactsUI(if (::contactSearchInput.isInitialized) contactSearchInput.text.toString() else "")
                    Toast.makeText(this, "نام مخاطب به‌روز شد", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("لغو", null)
            .show()
    }

    private fun showContactCallHistory(name: String, phone: String) {
        val digits = contactDigits(phone).takeLast(9)
        val related = callLogs.filter { contactDigits(it.number).takeLast(9) == digits }.take(30)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(14), dp(10), dp(14), dp(6))
        }
        if (related.isEmpty()) {
            box.addView(TextView(this).apply {
                text = "سابقهٔ تماسی برای این مخاطب نیست."
                textSize = 13f
                textDirection = View.TEXT_DIRECTION_RTL
                setTextColor(IOS27.muted(this@MainActivity))
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(24), dp(6), dp(24))
            })
        } else {
            val card = IOS27.group(this)
            related.forEachIndexed { i, item ->
                if (i > 0) card.addView(IOS27.hairline(this))
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    isClickable = true
                    setOnClickListener { makeRemoteCall(item.number) }
                }
                val info = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                info.addView(TextView(this).apply {
                    text = when (item.type) {
                        android.provider.CallLog.Calls.INCOMING_TYPE,
                        android.provider.CallLog.Calls.MISSED_TYPE -> "تماس ورودی"
                        android.provider.CallLog.Calls.OUTGOING_TYPE -> "تماس خروجی"
                        else -> "تماس"
                    }
                    textSize = 13f
                    textDirection = View.TEXT_DIRECTION_RTL
                    gravity = Gravity.START
                    setTextColor(IOS27.text(this@MainActivity))
                    typeface = IOS27.fontTitle()
                })
                info.addView(TextView(this).apply {
                    text = ltrText(item.number)
                    textSize = 11f
                    setTextColor(IOS27.dim(this@MainActivity))
                    textDirection = View.TEXT_DIRECTION_LTR
                    gravity = Gravity.START
                })
                row.addView(info)
                row.addView(TextView(this).apply {
                    text = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US).format(Date(item.date))
                    textSize = 10.5f
                    setTextColor(IOS27.dim(this@MainActivity))
                    textDirection = View.TEXT_DIRECTION_LTR
                })
                card.addView(row)
            }
            box.addView(card)
        }
        AlertDialog.Builder(this)
            .setTitle("سوابق تماس • $name")
            .setView(box)
            .setNegativeButton("بستن", null)
            .show()
    }

    // ==================== تب ۵: گزارشات ====================
    private fun applyInCallAudioRoute(route: Int) {
        selectedAudioRoute = route
        isSpeakerOn = (route == CallAudioRouter.ROUTE_SPEAKER)
        CallQualityLog.addEvent(
            "مسیر صدا = " + when (route) {
                CallAudioRouter.ROUTE_SPEAKER -> "بلندگو"
                CallAudioRouter.ROUTE_BLUETOOTH -> "بلوتوث"
                else -> "گوشی"
            }
        )
        callAudioRouter?.setAudioRoute(route)
        if (::btnInCallEarpiece.isInitialized && ::btnInCallSpeaker.isInitialized && ::btnInCallBluetooth.isInitialized) {
            val activeBg = SamenGlass.accentFill(this, 16)
            val inactiveBg = SamenGlass.glass(this, 16, 0x12FFFFFF, 0x06FFFFFF)
            btnInCallEarpiece.background = if (route == CallAudioRouter.ROUTE_EARPIECE) activeBg else inactiveBg
            btnInCallEarpiece.setTextColor(Color.WHITE)
            btnInCallEarpiece.setTypeface(null, if (route == CallAudioRouter.ROUTE_EARPIECE) Typeface.BOLD else Typeface.NORMAL)

            btnInCallSpeaker.background = if (route == CallAudioRouter.ROUTE_SPEAKER) activeBg else inactiveBg
            btnInCallSpeaker.setTextColor(Color.WHITE)
            btnInCallSpeaker.setTypeface(null, if (route == CallAudioRouter.ROUTE_SPEAKER) Typeface.BOLD else Typeface.NORMAL)

            btnInCallBluetooth.background = if (route == CallAudioRouter.ROUTE_BLUETOOTH) activeBg else inactiveBg
            btnInCallBluetooth.setTextColor(Color.WHITE)
            btnInCallBluetooth.setTypeface(null, if (route == CallAudioRouter.ROUTE_BLUETOOTH) Typeface.BOLD else Typeface.NORMAL)
        }
        refreshCallBar()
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
        // جلوگیری از ساخت نشست تکراری؛ اگر تماسی فعال است فقط صفحه تماس بازیابی می‌شود.
        if (callSessionActive) {
            restoreCallScreen()
            return
        }
        callSessionActive = true
        callSessionIncoming = isIncoming
        callSessionNumber = number
        callSessionName = ""
        incomingRingSilenced = false
        callOverlayMinimized = false
        CallQualityLog.start(
            this,
            number,
            isIncoming,
            if (bluetoothHeadsetMode) "بلوتوث" else currentTransportLabel()
        )
        val recordingEnabled = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
            .getBoolean("call_recording_enabled", false)
        if (recordingEnabled) {
            val f = CallRecorder.start(this, number)
            if (f != null) Toast.makeText(this, "ضبط مکالمه شروع شد", Toast.LENGTH_SHORT).show()
        }
        acquireCallAudioFocus()
        MediaPlaybackGuard.onCallStarted(this)
        isMicMuted = false
        if (::btnInCallMute.isInitialized) {
            btnInCallMute.background = roundedBg(colCard, 40)
            btnInCallMute.text = "🎙️ میکروفون"
        }
        val resolved = contactsManager.resolveName(number)
        callSessionName = if (resolved == number) number else resolved
        if (::inCallName.isInitialized) inCallName.text = if (resolved == number) "\u2066\u200E$number\u2069" else resolved
        if (::inCallNumber.isInitialized) inCallNumber.text = "\u2066\u200E$number\u2069"
        if (::inCallAvatar.isInitialized) inCallAvatar.text = if (resolved.isNotEmpty() && resolved != number) resolved.take(1) else "📞"
        if (::inCallStatus.isInitialized) inCallStatus.text = if (isIncoming) "تماس ورودی از گوشی اول..." else "در حال شماره‌گیری..."
        if (::inCallStatus.isInitialized) inCallStatus.setTextColor(SamenGlass.ACCENT_SOFT)
        if (::btnInCallAnswer.isInitialized) btnInCallAnswer.visibility = if (isIncoming) View.VISIBLE else View.GONE
        if (::btnInCallRejectSms.isInitialized) btnInCallRejectSms.visibility = if (isIncoming) View.VISIBLE else View.GONE
        if (::inCallQualityTv.isInitialized) inCallQualityTv.text = "📶 اتصال J2: برقرار"
        if (::inCallDuplexTv.isInitialized) {
            inCallDuplexTv.text = if (bluetoothHeadsetMode) "🎧 حالت هندزفری بلوتوث" else "🎙️ صدای دوطرفه وای‌فای"
        }
        // پیش‌فرض تماس: صحبت از گوشی. اگر هندزفری بلوتوث وصل باشد، خودکار روی آن می‌رود.
        val startRoute = if (bluetoothHeadsetMode || callAudioRouter?.hasBluetoothHeadset() == true) {
            CallAudioRouter.ROUTE_BLUETOOTH
        } else {
            CallAudioRouter.ROUTE_EARPIECE
        }
        applyInCallAudioRoute(startRoute)
        if (::inCallWaitingPanel.isInitialized) inCallWaitingPanel.visibility = View.GONE
        if (::inCallOverlay.isInitialized) inCallOverlay.visibility = View.VISIBLE
        if (::activeCallBar.isInitialized) activeCallBar.visibility = View.GONE
        if (!isIncoming) startCallTimer()
        refreshInCallVisualState()
        refreshCallBar()
    }

    /** کوچک کردن صفحه تماس: مکالمه و صدا ادامه می‌یابد و نوار تماس فعال نمایش داده می‌شود. */
    private fun minimizeCallScreen() {
        if (!callSessionActive) return
        callOverlayMinimized = true
        if (::inCallOverlay.isInitialized) inCallOverlay.visibility = View.GONE
        refreshCallBar()
    }

    /** بازگشت به صفحه تماس همان نشست جاری، بدون ساخت تماس جدید. */
    private fun restoreCallScreen() {
        if (!callSessionActive) return
        callOverlayMinimized = false
        if (::inCallOverlay.isInitialized) inCallOverlay.visibility = View.VISIBLE
        if (::inCallStatus.isInitialized && !isCallTimerRunning && !callSessionIncoming) {
            inCallStatus.text = "در حال شماره‌گیری..."
        }
        refreshCallBar()
    }

    private fun callBarStateText(): String {
        if (!isCallTimerRunning) {
            return if (callSessionIncoming) "تماس ورودی • در انتظار پاسخ" else "در حال شماره‌گیری..."
        }
        val elapsed = ((System.currentTimeMillis() - callStartTimeMs) / 1000).coerceAtLeast(0)
        return String.format(Locale.US, "مکالمه فعال • %02d:%02d", elapsed / 60, elapsed % 60)
    }

    private fun refreshCallBar() {
        if (!::activeCallBar.isInitialized) return
        if (!callSessionActive) {
            activeCallBar.visibility = View.GONE
            return
        }
        activeCallBar.visibility = if (callOverlayMinimized) View.VISIBLE else View.GONE
        if (::callBarName.isInitialized) callBarName.text = callSessionName.ifBlank { callSessionNumber }
        if (::callBarNumber.isInitialized) callBarNumber.text = "\u2066\u200E$callSessionNumber\u2069"
        if (::callBarDuration.isInitialized) callBarDuration.text = callBarStateText()
        if (::callBarMute.isInitialized) {
            callBarMute.text = if (isMicMuted) "🔇" else "🎙"
            callBarMute.background = IOS27.withRipple(
                if (isMicMuted) IOS27.tinted(this, IOS27.DANGER, 30, 0x40)
                else IOS27.glass(this, 30), 0x26FFFFFF
            )
        }
        if (::callBarSpeaker.isInitialized) {
            callBarSpeaker.text = if (isSpeakerOn) "🔊" else "🔈"
            callBarSpeaker.background = IOS27.withRipple(
                if (isSpeakerOn) IOS27.tinted(this, IOS27.SUCCESS, 30, 0x40)
                else IOS27.glass(this, 30), 0x26FFFFFF
            )
        }
    }

    private fun toggleMicMute() {
        isMicMuted = !isMicMuted
        callAudioRouter?.isMuted = isMicMuted
        if (::btnInCallMute.isInitialized) {
            btnInCallMute.background = if (isMicMuted) {
                SamenGlass.withRipple(SamenGlass.tinted(this, colRed, 40, 0x40))
            } else {
                SamenGlass.withRipple(SamenGlass.glass(this, 40, 0x20FFFFFF, 0x0CFFFFFF, 0x30FFFFFF))
            }
            btnInCallMute.text = if (isMicMuted) "بی‌صدا" else "میکروفون"
        }
        refreshCallBar()
    }

    private fun endActiveCall() {
        ClientBridgeService.stopRingtone()
        sendEncryptedToHost(JSONObject().put("type", "CMD_END_CALL").toString())
        sendEncryptedToHost(JSONObject().put("type", "CMD_STOP_AUDIO").toString())
        hideInCallScreen()
    }

    /** نوار فشرده مکالمه که در همه بخش‌های برنامه دیده می‌شود. */
    private fun buildActiveCallBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = IOS27.glassPanel(this@MainActivity, 24)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            elevation = dp(8).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(12), dp(2), dp(12), dp(6)) }
        }
        val avatar = IOS27.avatar(this, "", "", 40)
        avatar.layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(10) }
        bar.addView(avatar)

        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(0, 0, dp(6), 0)
            isClickable = true
            setOnClickListener { restoreCallScreen() }
        }
        callBarName = TextView(this).apply {
            text = "مکالمه فعال"
            textSize = 13f
            setTextColor(IOS27.text(this@MainActivity))
            typeface = IOS27.fontTitle()
            maxLines = 1
        }
        val subRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, 0)
        }
        subRow.addView(View(this).apply {
            background = IOS27.circle(this@MainActivity, IOS27.SUCCESS)
            layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginEnd = dp(5) }
        })
        callBarDuration = TextView(this).apply {
            text = ""
            textSize = 10.5f
            setTextColor(IOS27.success(this@MainActivity))
            typeface = IOS27.fontTitle()
            textDirection = View.TEXT_DIRECTION_LTR
        }
        subRow.addView(callBarDuration)
        callBarNumber = TextView(this).apply {
            text = ""
            textSize = 10.5f
            setTextColor(SamenGlass.TEXT_MUTED)
            textDirection = View.TEXT_DIRECTION_LTR
            maxLines = 1
            setPadding(dp(8), 0, 0, 0)
        }
        subRow.addView(callBarNumber)
        info.addView(callBarName)
        info.addView(subRow)
        info.setOnClickListener { restoreCallScreen() }
        bar.addView(info)

        fun barChip(label: String, active: Boolean, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = IOS27.withRipple(
                if (active) IOS27.tinted(this@MainActivity, IOS27.accent(this@MainActivity), 30, 0x33)
                else IOS27.glass(this@MainActivity, 30),
                0x26FFFFFF
            )
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginStart = dp(5) }
            contentDescription = label
            setOnClickListener { onClick() }
            IOS27.press(this)
        }
        callBarMute = barChip("🎙", false) { toggleMicMute() }
        callBarSpeaker = barChip("🔊", false) {
            applyInCallAudioRoute(
                if (selectedAudioRoute == CallAudioRouter.ROUTE_SPEAKER) CallAudioRouter.ROUTE_EARPIECE
                else CallAudioRouter.ROUTE_SPEAKER
            )
        }
        bar.addView(callBarMute)
        bar.addView(callBarSpeaker)
        val endBtn = FrameLayout(this).apply {
            background = IOS27.withRipple(IOS27.dangerFill(this@MainActivity, 30), 0x40FFFFFF)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginStart = dp(5) }
            contentDescription = "پایان تماس"
            isClickable = true
            setOnClickListener { endActiveCall() }
        }
        endBtn.addView(IOS27.icon(this@MainActivity, IOS27.Icon.PHONE_DOWN, 18, Color.WHITE).apply {
            layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
        })
        IOS27.press(endBtn)
        bar.addView(endBtn)
        return bar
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
        callSessionActive = false
        callSessionIncoming = false
        incomingRingSilenced = false
        callOverlayMinimized = false
        CallQualityLog.stop(this)
        CallRecorder.stop()
        if (::inCallAvatarRing.isInitialized) IOS27.stopPulse(inCallAvatarRing)
        inCallVisualRinging = false
        stopLocalAudioBridge()
        if (::activeCallBar.isInitialized) activeCallBar.visibility = View.GONE
        if (::inCallOverlay.isInitialized) inCallOverlay.visibility = View.GONE
        releaseCallAudioFocusDelayed()
        MediaPlaybackGuard.onCallEnded(this)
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
                    getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit().putBoolean("was_host_running", false).apply()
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
        val myDeviceId = licenseManager.getDeviceId()
        card.addView(TextView(this).apply {
            text = "🔒 فعال‌سازی Samen Pro"; textSize = 20f; setTextColor(colText); setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
        })
        card.addView(TextView(this).apply {
            text = "تا فعال‌شدن، برنامه قفل است. شناسهٔ دستگاه را برای مدیر بفرستید و کد دریافتی را اینجا وارد کنید."
            textSize = 12f; setTextColor(colAmber); gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(10))
        })
        card.addView(TextView(this).apply {
            text = myDeviceId; textSize = 22f; setTextColor(colAccent); setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            gravity = Gravity.CENTER; textDirection = View.TEXT_DIRECTION_LTR
            background = roundedBg(colSurface, 12); setPadding(dp(16), dp(14), dp(16), dp(14))
        })
        card.addView(styledButton("📋 کپی شناسهٔ دستگاه", colCardLight) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("DeviceID", myDeviceId))
            Toast.makeText(this, "شناسه $myDeviceId کپی شد", Toast.LENGTH_SHORT).show()
        }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(10), 0, dp(12)) } })

        val statusTxt = TextView(this).apply {
            text = "کد فعال‌سازی را وارد کنید:"; textSize = 12f; setTextColor(colAmber); gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(10))
        }
        card.addView(statusTxt)

        val offlineInput = styledInput("کد فعال‌سازی (XXXXX-XXXXX)")
        offlineInput.textDirection = View.TEXT_DIRECTION_LTR
        offlineInput.gravity = Gravity.CENTER
        offlineInput.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        card.addView(offlineInput)

        card.addView(styledButton("🔑 فعال‌سازی برنامه", colGreen) {
            val typed = offlineInput.text.toString().trim()
            if (typed.isBlank()) {
                statusTxt.text = "کد فعال‌سازی را وارد کنید."
            } else if (licenseManager.activateWithOfflineKey(typed)) {
                statusTxt.text = "برنامه با موفقیت فعال شد."
                Toast.makeText(this, "برنامه با موفقیت فعال شد!", Toast.LENGTH_LONG).show()
                licenseLockOverlay = null
                recreate()
            } else {
                statusTxt.text = "کد نامعتبر است یا برای این دستگاه صادر نشده."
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
                    val label = currentTransportLabel()
                    updateBadge("● متصل • $label", colGreen)
                    if (::dashboardPro.isInitialized) {
                        dashboardPro.updateConnectionState(
                            true,
                            label,
                            "$model • اتصال از طریق $label • IP: $ip",
                            op,
                            bat,
                            ip = ip,
                            internet = dataOn || hotspotOn || btTetherOn
                        )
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
                if (BlockedNumbers.isBlocked(this, sender)) return
                val body = json.optString("body")
                val ts = json.optLong("timestamp", System.currentTimeMillis())
                allSms.add(0, SmsItem(sender, body, ts, false))
                val otp = OtpCopyReceiver.extractOtp(body)
                runOnUiThread {
                    if (::smsUiManager.isInitialized) smsUiManager.onNewIncomingSms(sender, body, ts)
                    if (::smsUiManager.isInitialized && smsUiManager.isChatOpenWith(sender)) {
                        clearUnreadCount(sender)
                    }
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
                    if (BlockedNumbers.isBlocked(this, sAddr)) continue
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
            "CALL_WAITING" -> {
                val number = json.optString("number")
                val name = json.optString("name")
                val activeNumber = json.optString("activeNumber")
                runOnUiThread {
                    val info = CallWaitingManager.WaitingInfo(number, name, activeNumber, System.currentTimeMillis())
                    SamenNotifier.showCallWaiting(this, info)
                    applyLockScreenFlags()
                    if (!::inCallOverlay.isInitialized) return@runOnUiThread
                    callOverlayMinimized = false
                    inCallOverlay.visibility = View.VISIBLE
                    refreshCallBar()
                    if (::inCallWaitingPanel.isInitialized) {
                        inCallWaitingName.text = if (name.isNotBlank()) name else number
                        inCallWaitingNumber.text = "\u2066\u200E$number\u2069"
                        if (::inCallWaitingActive.isInitialized) inCallWaitingActive.text = "مکالمه فعال: ${activeNumber.ifBlank { "مخاطب" }}"
                        inCallWaitingPanel.visibility = View.VISIBLE
                    }
                    if (::inCallStatus.isInitialized) {
                        inCallStatus.text = "تماس دوم در انتظار است — یکی را انتخاب کنید"
                    }
                }
            }
            "CALL_ACTIVE" -> runOnUiThread {
                callSessionIncoming = false
                incomingRingSilenced = false
                if (::inCallStatus.isInitialized) inCallStatus.setTextColor(SamenGlass.ACCENT_SOFT)
                startCallTimer()
                refreshInCallVisualState()
                refreshCallBar()
                if (::inCallWaitingPanel.isInitialized) inCallWaitingPanel.visibility = View.GONE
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
                    if (::inCallWaitingPanel.isInitialized) inCallWaitingPanel.visibility = View.GONE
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

    /** بررسی واقعی مجوزها/سرویس‌ها — بدون هیچ مقدار ساختگی. */
    private fun showSystemHealthDialog() {
        val sb = StringBuilder()
        sb.append("دستگاه: ${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
        sb.append("نقش فعال: ${if (deviceRole == RoleOnboardingManager.ROLE_HOST) "گوشی اول (Host)" else "گوشی دوم (Client)"}\n\n")

        sb.append("— مجوزها —\n")
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CAMERA
        )
        if (Edition.IS_LITE) {
            perms.addAll(listOf(
                Manifest.permission.READ_CALL_LOG,
                Manifest.permission.READ_SMS,
                Manifest.permission.SEND_SMS,
                Manifest.permission.RECEIVE_SMS
            ))
        }
        val missing = ArrayList<String>()
        for (p in perms) {
            val ok = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
            if (!ok) missing.add(p)
            sb.append(if (ok) "✓ " else "✗ ").append(p.substringAfterLast('.')).append('\n')
        }
        if (Build.VERSION.SDK_INT >= 33) {
            val ok = ContextCompat.checkSelfPermission(this, "android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED
            if (!ok) missing.add("android.permission.POST_NOTIFICATIONS")
            sb.append(if (ok) "✓ " else "✗ ").append("POST_NOTIFICATIONS\n")
        }
        if (Build.VERSION.SDK_INT >= 23) {
            val overlay = android.provider.Settings.canDrawOverlays(this)
            sb.append(if (overlay) "✓ " else "✗ ").append("SYSTEM_ALERT_WINDOW (نمایش روی برنامه‌ها)\n")
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val notif = nm.areNotificationsEnabled()
            sb.append(if (notif) "✓ " else "✗ ").append("اعلان‌ها فعال\n")
            val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            val batt = pm.isIgnoringBatteryOptimizations(packageName)
            sb.append(if (batt) "✓ " else "✗ ").append("معاف از بهینه‌سازی باتری\n")
        }

        sb.append("\n— سرویس‌ها —\n")
        sb.append(if (HostBridgeService.isRunning) "✓ " else "✗ ").append("HostBridgeService (گوشی اول)\n")
        sb.append(if (ClientBridgeService.isRunning) "✓ " else "✗ ").append("ClientBridgeService (گوشی دوم)\n")
        sb.append(if (isConnected) "✓ " else "✗ ").append("اتصال دو گوشی\n")

        sb.append("\n— لایسنس —\n")
        sb.append("✓ فعال (بدون محدودیت)").append('\n')

        val crash = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).getString("last_crash", "") ?: ""
        sb.append("\n— آخرین خطای ثبت‌شده —\n")
        sb.append(if (crash.isBlank()) "موردی ثبت نشده" else crash.take(700)).append('\n')

        val scroll = ScrollView(this).apply {
            setPadding(dp(16), dp(14), dp(16), dp(14))
            addView(TextView(this@MainActivity).apply {
                text = sb.toString()
                textSize = 11.5f
                setTextColor(SamenGlass.TEXT)
                setTextIsSelectable(true)
                typeface = Typeface.MONOSPACE
            })
        }

        val builder = AlertDialog.Builder(this)
            .setTitle("وضعیت سیستم")
            .setView(scroll)
            .setPositiveButton("کپی گزارش") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("SamenHealth", sb.toString()))
                Toast.makeText(this, "گزارش کپی شد", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("تنظیمات برنامه") { _, _ ->
                try {
                    startActivity(
                        Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            .setData(android.net.Uri.parse("package:$packageName"))
                    )
                } catch (_: Exception) {}
            }
            .setNegativeButton("بستن", null)
        if (missing.isNotEmpty()) {
            builder.setNeutralButton("اعطای مجوزهای باقی‌مانده") { _, _ ->
                try { ActivityCompat.requestPermissions(this, missing.toTypedArray(), 991) } catch (_: Exception) {}
            }
        }
        builder.show()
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
            text = "Samen Pro — نسخه ۱۰.۰ iOS 27 Inspired"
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
            ۱) پیش از نصب
            • روی گوشی اول «Bridge Lite» و روی گوشی دوم «Samen Pro Main» نصب می‌شود.
            • هر دو گوشی را به یک شبکهٔ وای‌فای وصل کنید. هات‌اسپات گوشی اول هم کار می‌کند.
            • روی گوشی اول، دادهٔ موبایل را روشن نگه دارید؛ تماس و پیامک از سیم‌کارت همان گوشی می‌رود.

            ۲) راه‌اندازی گوشی اول (Bridge Lite)
            • برنامه را باز کنید. نقش این نسخه ثابت است: میزبان سیم‌کارت.
            • مجوزهای پیامک، تماس، مخاطبین و میکروفون را Allow کنید.
            • برای کدهای USSD، در تنظیمات گوشی سرویس دسترس‌پذیری Samen Pro را روشن کنید.
            • دکمهٔ «شروع میزبانی» را بزنید. نشانی IP و کد اتصال روی صفحه می‌آید.

            ۳) اتصال گوشی دوم (Main)
            • برنامه را باز کنید و «اتصال به گوشی اول» را بزنید.
            • کد QR گوشی اول را اسکن کنید، یا IP و کد اتصال را دستی وارد کنید.
            • وقتی وضعیت «متصل» شد، تماس، پیامک و مخاطبین گوشی اول روی این گوشی می‌آید.

            ۴) تماس و صدا
            • پیش‌فرض هر تماس روی «گوشی» است؛ یعنی صدا از گوشِ گوشی می‌آید.
            • اگر هندزفری بلوتوث وصل شود، برنامه خودکار روی هندزفری می‌رود.
            • در صفحهٔ تماس، دکمه‌های «گوشی»، «بلندگو» و «بلوتوث» مسیر صدا را دستی عوض می‌کنند.

            ۵) اگر اتصال قطع شد
            • هر دو گوشی را روی یک شبکه نگه دارید و حالت خواب عمیق باتری را برای برنامه خاموش کنید.
            • در صفحهٔ اصلی دکمهٔ «اتصال مجدد» را بزنید.
            • اگر باز وصل نشد، هر دو برنامه را ببندید و دوباره باز کنید.

            ۶) نکتهٔ امنیتی
            • دادهٔ تماس و پیامک فقط بین دو گوشی خود شما جابه‌جا می‌شود.
            • رمز اتصال را به کسی ندهید. هر کسی آن را داشته باشد می‌تواند وصل شود.
        """.trimIndent()
        box.addView(TextView(this).apply {
            text = "پنج کار اصلی را به ترتیب انجام دهید. تصویر هر بخش به شما می‌گوید چه چیزی را ببینید."
            textSize = 12.5f
            setTextColor(SamenGlass.TEXT_MUTED)
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(0, 0, 0, dp(12))
        })
        box.addView(guideCard(
            "۱. اتصال دو گوشی",
            "Bridge Lite را روی گوشی اول و Main را روی گوشی دوم نصب کنید.\n" +
                "هر دو را به یک وای‌فای وصل کنید.\n" +
                "روی گوشی دوم «اتصال به گوشی اول» را بزنید و کد QR گوشی اول را اسکن کنید.",
            R.drawable.guide_step1
        ))
        box.addView(guideCard(
            "۲. صدا و هندزفری",
            "پیش‌فرض تماس روی گوشی است.\n" +
                "اگر هندزفری بلوتوث وصل شود، برنامه خودکار روی آن می‌رود.\n" +
                "برای وصل شدن هندزفری، آن را در تنظیمات بلوتوث گوشی Pair کنید.",
            R.drawable.guide_step2
        ))
        box.addView(guideCard(
            "۳. عوض کردن مسیر صدا در تماس",
            "در صفحهٔ تماس سه دکمه هست: گوشی، بلندگو، بلوتوث.\n" +
                "هر کدام را بزنید، صدا همان‌جا می‌آید.",
            R.drawable.guide_step3
        ))
        box.addView(guideCard(
            "۴. اگر اتصال قطع شد",
            "دکمه‌های باتری را برای هر دو برنامه روی «بدون محدودیت» بگذارید.\n" +
                "در صفحهٔ اصلی «اتصال مجدد» را بزنید. برنامه هر ۱ تا ۱۶ ثانیه خودش هم تلاش می‌کند.",
            null
        ))
        box.addView(guideCard(
            "۵. امنیت",
            "دادهٔ تماس و پیامک فقط بین دو گوشی خود شما می‌رود.\n" +
                "رمز اتصال را به کسی ندهید.",
            null
        ))
        scroll.addView(box)
        val dlg = AlertDialog.Builder(this)
            .setTitle("📖 راهنمای تصویری")
            .setView(scroll)
            .setPositiveButton("متوجه شدم", null)
            .show()
        CommercialThemeEngine.applyFontRecursively(this, dlg.window?.decorView)
    }

    /** یک کارت تصویری برای راهنمای کاربر. */
    private fun guideCard(title: String, body: String, imageRes: Int?): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = IOS27.glass(this@MainActivity, 20)
            setPadding(dp(14), dp(12), dp(14), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        card.addView(TextView(this).apply {
            text = title
            textSize = 14.5f
            setTextColor(SamenGlass.TEXT)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.START
        })
        if (imageRes != null) {
            card.addView(ImageView(this).apply {
                setImageResource(imageRes)
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(10)
                    bottomMargin = dp(10)
                }
            })
        }
        card.addView(TextView(this).apply {
            text = body
            textSize = 12.5f
            setTextColor(SamenGlass.TEXT_MUTED)
            setLineSpacing(dp(4).toFloat(), 1f)
        })
        return card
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
        val wrapper = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(12), dp(2), dp(12), dp(12))
        }
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = IOS27.glassPanel(this@MainActivity, 30)
            setPadding(dp(5), dp(6), dp(5), dp(6))
            elevation = dp(10).toFloat()
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val isHost = (deviceRole == RoleOnboardingManager.ROLE_HOST)
        val tabItems = if (isHost) {
            listOf(Triple(0, "داشبورد", IOS27.Icon.DASHBOARD), Triple(5, "بیشتر", IOS27.Icon.MORE))
        } else {
            listOf(
                Triple(0, "داشبورد", IOS27.Icon.DASHBOARD),
                Triple(1, "تماس‌ها", IOS27.Icon.CALLS),
                Triple(2, "شماره‌گیر", IOS27.Icon.DIALER),
                Triple(3, "پیامک", IOS27.Icon.SMS),
                Triple(4, "مخاطبین", IOS27.Icon.CONTACTS),
                Triple(5, "بیشتر", IOS27.Icon.MORE)
            )
        }
        navButtons.clear()
        navIcons.clear()
        navLabels.clear()
        for ((tabIdx, label, iconKind) in tabItems) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                tag = tabIdx
                setPadding(dp(2), dp(7), dp(2), dp(6))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(1), 0, dp(1), 0)
                }
                isClickable = true
                setOnClickListener { switchTab(tabIdx) }
                IOS27.press(this)
            }
            val iconView = IOS27.icon(this@MainActivity, iconKind, 21, SamenGlass.TEXT_MUTED)
            iconView.layoutParams = LinearLayout.LayoutParams(dp(21), dp(21)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            val labelView = TextView(this).apply {
                text = label
                textSize = if (isHost) 10.5f else 9.5f
                gravity = Gravity.CENTER
                setTextColor(SamenGlass.TEXT_MUTED)
                typeface = IOS27.fontBody()
                setPadding(0, dp(3), 0, 0)
                maxLines = 1
            }
            item.addView(iconView)
            item.addView(labelView)
            navButtons.add(item)
            navIcons.add(iconView)
            navLabels.add(labelView)
            nav.addView(item)
        }
        wrapper.addView(nav)
        return wrapper
    }

    private fun switchTab(index: Int) {
        // حرکت بین بخش‌ها، صفحه تماس را کوچک می‌کند؛ نشست مکالمه دست‌نخورده می‌ماند.
        if (callSessionActive) minimizeCallScreen()
        val isHost = deviceRole == RoleOnboardingManager.ROLE_HOST
        // میزبان نوار شش‌تبی ندارد: شماره‌گیر و مخاطبین محلی روی میزبان معنا ندارند.
        val safeIndex = if (isHost && (index == 2 || index == 4)) 0 else index
        activeTab = safeIndex
        if (safeIndex == 1) {
            ClientBridgeService.clearMissedCalls(this)
            ClientBridgeService.updateAppIconBadge(this)
            updateSmsNavBadge()
        } else if (safeIndex == 3) {
            if (::smsUiManager.isInitialized) smsUiManager.refreshThreads()
            updateSmsNavBadge()
        } else if (safeIndex == 4) {
            if (isConnected && contactsManager.getContacts().isEmpty()) {
                sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_CONTACTS").toString())
            }
            refreshContactsUI(if (::contactSearchInput.isInitialized) contactSearchInput.text.toString() else "")
        }
        tabDashboard.visibility = if (safeIndex == 0) View.VISIBLE else View.GONE
        tabCalls.visibility = if (safeIndex == 1) View.VISIBLE else View.GONE
        tabDialer.visibility = if (safeIndex == 2) View.VISIBLE else View.GONE
        tabSms.visibility = if (safeIndex == 3) View.VISIBLE else View.GONE
        tabContacts.visibility = if (safeIndex == 4) View.VISIBLE else View.GONE
        tabLogs.visibility = if (safeIndex == 5) View.VISIBLE else View.GONE

        CommercialThemeEngine.applyFontRecursively(this, contentContainer)
        navButtons.forEachIndexed { i, item ->
            val btnTabIdx = (item.tag as? Int) ?: -1
            val selected = btnTabIdx == safeIndex
            item.background = if (selected) {
                IOS27.tinted(this, IOS27.accent(this), 20, 0x26)
            } else {
                null
            }
            navIcons.getOrNull(i)?.iconColor = if (selected) IOS27.accent(this) else SamenGlass.TEXT_MUTED
            navLabels.getOrNull(i)?.let { label ->
                label.setTextColor(if (selected) IOS27.TEXT else SamenGlass.TEXT_MUTED)
                label.typeface = if (selected) IOS27.fontTitle() else IOS27.fontBody()
            }
        }
        when (safeIndex) {
            0 -> IOS27.appear(tabDashboard)
            1 -> IOS27.appear(tabCalls)
            2 -> IOS27.appear(tabDialer)
            3 -> IOS27.appear(tabSms)
            4 -> IOS27.appear(tabContacts)
            5 -> IOS27.appear(tabLogs)
        }
    }

    /** تب مستقل شماره‌گیر — شماره‌گیری از طریق همان مسیر CMD_DIAL امن انجام می‌شود. */
    private fun buildDialerTab(): View {
        val recent = callLogs.map { c ->
            val name = if (c.name.isNotBlank()) c.name else contactsManager.resolveName(c.number)
            name to c.number
        }.distinctBy { it.second }
        return IOS27Dialer(
            context = this,
            contactsProvider = {
                contactsManager.getContacts().map { it.name to it.phone }
            },
            recentProvider = { recent },
            simLabelProvider = {
                when (selectedSimSlot) {
                    0 -> sim1Label
                    1 -> sim2Label
                    else -> "سیم‌کارت خودکار"
                }
            },
            onSimClick = { showSimPickerDialog() },
            onCall = { number -> makeRemoteCall(normalizeDialString(number)) }
        ).buildView()
    }

    // ==================== اتصال شبکه و بلوتوث ====================

    /** برچسب نوع اتصال (بلوتوث / وای‌فای / هات‌اسپات) برای صفحه اصلی گوشی دوم. */
    private fun currentTransportLabel(): String {
        return when (ClientBridgeService.activeTransport) {
            "BT" -> "بلوتوث"
            "IP" -> {
                val ip = connectedHostIp.removePrefix("BT:").trim()
                val gw = wifiGatewayIp()
                if (gw.isNotBlank() && ip == gw) "هات‌اسپات" else "وای‌فای"
            }
            else -> "نامشخص"
        }
    }

    @Suppress("DEPRECATION")
    private fun wifiGatewayIp(): String {
        return try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
            val gw = wm.dhcpInfo?.gateway ?: 0
            if (gw != 0) "${gw and 0xFF}.${gw shr 8 and 0xFF}.${gw shr 16 and 0xFF}.${gw shr 24 and 0xFF}" else ""
        } catch (_: Exception) {
            ""
        }
    }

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
        CallNetworkGuard.beginCall(this, "audio-bridge")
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
            it.setVoiceAudioMode(
                getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
                    .getInt("audio_quality_mode", VoiceAudioProfile.MODE_NORMAL)
            )
            it.setEchoMode(getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
                .getInt("echo_mode", CallAudioRouter.ECHO_AUTO))
        }
    }

    private fun stopLocalAudioBridge() {
        callAudioRouter?.stopCallBridge()
        callAudioRouter = null
        CallNetworkGuard.endCall(this, "audio-bridge-stop")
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
        // خواندن روی گوشی دوم باید روی گوشی اول هم «خوانده‌شده» ثبت شود.
        if (isConnected) {
            sendEncryptedToHost(JSONObject().put("type", "CMD_SMS_READ").put("address", address).toString())
        }
    }

    /** نمایش گزارش کیفیت آخرین مکالمه برای تحلیل ایراد صدا. */
    private fun showCallQualityReport() {
        val fileText = try {
            CallQualityLog.lastReportFile()?.readText().orEmpty()
        } catch (_: Exception) {
            ""
        }
        val summary = CallQualityLog.lastReportText()
        if (summary.isBlank() && fileText.isBlank()) {
            Toast.makeText(this, "هنوز مکالمه‌ای ثبت نشده است. یک تماس بگیرید و دوباره ببینید.", Toast.LENGTH_LONG).show()
            return
        }
        val scroll = ScrollView(this)
        scroll.addView(TextView(this).apply {
            text = if (summary.isNotBlank()) summary else fileText.take(4000)
            textSize = 12.5f
            setTextColor(SamenGlass.TEXT)
            setTextIsSelectable(true)
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        })
        AlertDialog.Builder(this)
            .setTitle("🧪 گزارش کیفیت مکالمه")
            .setView(scroll)
            .setPositiveButton("کپی") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("SamenCallReport", fileText.ifBlank { summary }))
                Toast.makeText(this, "گزارش کپی شد", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("ارسال") { _, _ ->
                try {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "Samen Pro call report")
                        putExtra(Intent.EXTRA_TEXT, fileText.ifBlank { summary })
                    }
                    startActivity(Intent.createChooser(send, "ارسال گزارش مکالمه"))
                } catch (_: Exception) {
                }
            }
            .setNegativeButton("بستن", null)
            .show()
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
            val callLabelIdx = navButtons.indexOfFirst { (it.tag as? Int) == 1 }
            if (callLabelIdx >= 0) {
                val missed = ClientBridgeService.getMissedCallsCount(this)
                navLabels.getOrNull(callLabelIdx)?.text = if (missed > 0) "تماس‌ها ($missed)" else "تماس‌ها"
            }
            val smsLabelIdx = navButtons.indexOfFirst { (it.tag as? Int) == 3 }
            if (smsLabelIdx >= 0) {
                val totalSms = getTotalUnreadSmsCount()
                navLabels.getOrNull(smsLabelIdx)?.text = if (totalSms > 0) "پیامک ($totalSms)" else "پیامک"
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
            statusBadge.background = SamenGlass.tinted(this, color, 20, 0x26)
            statusBadge.setTextColor(color)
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

    // ==================== ابزارک‌های پایه (Midnight Glass) ====================
    private fun cardContainer(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = SamenGlass.glass(this@MainActivity, 24)
        setPadding(dp(16), dp(16), dp(16), dp(16))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, dp(12)) }
    }

    private fun styledInput(hintText: String): EditText = EditText(this).apply {
        hint = hintText; setHintTextColor(SamenGlass.TEXT_DIM); setTextColor(colText); textSize = 14f
        background = SamenGlass.glass(this@MainActivity, 18, 0x14FFFFFF, 0x08FFFFFF)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(8), 0, 0) }
    }

    private fun styledButton(label: String, bgColor: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label; textSize = 13f; setTextColor(Color.WHITE)
        setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); gravity = Gravity.CENTER
        setPadding(dp(14), dp(12), dp(14), dp(12))
        val fill = when (bgColor) {
            colGreen -> SamenGlass.successFill(this@MainActivity, 16)
            colRed -> SamenGlass.dangerFill(this@MainActivity, 16)
            colAccent -> SamenGlass.accentFill(this@MainActivity, 16)
            else -> SamenGlass.tinted(this@MainActivity, bgColor, 16, 0x2E)
        }
        background = SamenGlass.withRipple(fill, 0x40FFFFFF)
        setOnClickListener { onClick() }
    }

    private fun smallChip(label: String, bgColor: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label; textSize = 11f; setTextColor(Color.WHITE)
        setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
        setPadding(dp(12), dp(7), dp(12), dp(7))
        background = SamenGlass.withRipple(SamenGlass.tinted(this@MainActivity, bgColor, 14, 0x30))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(5), 0, 0, 0) }
        setOnClickListener { onClick() }
    }

    private fun circleActionBtn(label: String, bgColor: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label; textSize = 11.5f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        background = SamenGlass.withRipple(SamenGlass.glass(this@MainActivity, 40, 0x20FFFFFF, 0x0CFFFFFF, 0x30FFFFFF))
        layoutParams = LinearLayout.LayoutParams(dp(86), dp(86)).apply { setMargins(dp(8), 0, dp(8), 0) }
        setOnClickListener { onClick() }
    }

    private fun roundedBg(color: Int, radiusDp: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radiusDp).toFloat()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun requestAllPermissions() {
        // نسخهٔ Main مجوز SMS و Call Log ندارد (AndroidManifest.main.xml)؛
        // درخواست مجوزی که در manifest نیست فقط رد می‌شود و پیام اضافه نشان می‌دهد.
        val perms = mutableListOf(
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS, Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA
        )
        if (Edition.IS_LITE) {
            perms.addAll(listOf(
                Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS,
                Manifest.permission.READ_CALL_LOG, Manifest.permission.WRITE_CALL_LOG
            ))
        }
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
        if (!Edition.IS_LITE) {
            Toast.makeText(this, "پیامک روی گوشی اول مدیریت می‌شود؛ این گوشی به نقش برنامهٔ پیامک نیاز ندارد.", Toast.LENGTH_LONG).show()
            return
        }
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

    // ==================== Samen Pro 9.0 — صفحات Midnight Glass ====================

    private fun premiumSectionTitle(title: String): TextView = TextView(this).apply {
        text = title
        textSize = 12f
        setTextColor(SamenGlass.TEXT_DIM)
        letterSpacing = 0.06f
        setPadding(dp(4), dp(4), dp(4), dp(10))
    }

    private fun premiumCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = SamenGlass.glass(this@MainActivity, 24)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(16) }
    }

    private fun premiumDivider(): View = View(this).apply {
        setBackgroundColor(0x14FFFFFF)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
            setMargins(dp(16), 0, dp(16), 0)
        }
    }

    private fun premiumRow(
        title: String,
        subtitle: String,
        badge: String? = null,
        accent: Boolean = false,
        onClick: (() -> Unit)? = null
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        info.addView(TextView(this).apply {
            text = title
            textSize = 13.5f
            setTextColor(if (accent) colAccent else SamenGlass.TEXT)
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
        })
        info.addView(TextView(this).apply {
            text = subtitle
            textSize = 11.5f
            setTextColor(SamenGlass.TEXT_DIM)
            setPadding(0, dp(3), 0, 0)
        })
        row.addView(info)
        if (!badge.isNullOrBlank()) {
            row.addView(TextView(this).apply {
                text = badge
                textSize = 10.5f
                setTextColor(SamenGlass.ACCENT_SOFT)
                setTypeface(null, Typeface.BOLD)
                background = SamenGlass.tinted(this@MainActivity, SamenGlass.ACCENT, 12, 0x1F)
                setPadding(dp(9), dp(4), dp(9), dp(4))
            })
        }
        if (onClick != null) {
            SamenGlass.applyClickable(row, GradientDrawable().apply { setColor(Color.TRANSPARENT) })
            row.setOnClickListener { onClick() }
        }
        return row
    }

    private fun buildMoreTabV9(): View {
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            clipToPadding = false
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(28))
        }

        root.addView(TextView(this).apply {
            text = "بیشتر"
            textSize = 22f
            setTextColor(SamenGlass.TEXT)
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
            setPadding(dp(4), 0, dp(4), dp(6))
        })
        root.addView(TextView(this).apply {
            text = "مدیریت اتصال، تنظیمات، عیب‌یابی و درباره برنامه"
            textSize = 11.5f
            setTextColor(SamenGlass.TEXT_DIM)
            setPadding(dp(4), 0, dp(4), dp(16))
        })

        root.addView(premiumSectionTitle("اتصال و دستگاه‌ها"))
        val connCard = premiumCard()
        connCard.addView(premiumRow(
            "مدیریت اتصال دو گوشی",
            "وای‌فای، هات‌اسپات، بلوتوث، اسکن QR و IP دستی",
            badge = if (isConnected) "متصل" else "آفلاین",
            accent = true
        ) { showConnectionCenter() })
        connCard.addView(premiumDivider())
        connCard.addView(premiumRow("همگام‌سازی کامل", "پیامک، سابقه تماس و مخاطبین گوشی اول") {
            if (isConnected) {
                sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_SMS").toString())
                sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_CALLLOG").toString())
                sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_CONTACTS").toString())
                Toast.makeText(this, "همگام‌سازی آغاز شد", Toast.LENGTH_SHORT).show()
            } else {
                showConnectionCenter()
            }
        })
        root.addView(connCard)

        root.addView(premiumSectionTitle("برنامه"))
        val appCard = premiumCard()
        appCard.addView(premiumRow("تنظیمات", "صدا، شبکه، پیامک، لایسنس و ابزارهای سیستم", accent = true) { showPremiumSettings() })
        appCard.addView(premiumDivider())
        appCard.addView(premiumRow("وضعیت مجوزها و سرویس‌ها", "بررسی واقعی مجوزها، سرویس‌ها، باتری و آخرین خطا") { showSystemHealthDialog() })
        appCard.addView(premiumDivider())
        appCard.addView(premiumRow("ابزار تشخیص صدا", "آزمون منابع ضبط، مسیرهای Exynos و tinymix (فقط-خواندن)", badge = "Phase 3", accent = true) { AudioDiagnosticsUi.show(this) })
        appCard.addView(premiumDivider())
        appCard.addView(premiumRow("مرکز ارتباطات 9.3.3", "کیفیت صدا و اکو، مدیریت تماس، انتقال تماس، تماس ازدست‌رفته، پیامک گروهی، VPN", badge = "جدید", accent = true) {
            SamenPro93Ui.show(
                SamenPro93Ui.Ctx(
                    activity = this,
                    audioModeProvider = { getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).getInt("audio_quality_mode", VoiceAudioProfile.MODE_NORMAL) },
                    onAudioModeChanged = { mode ->
                        getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit().putInt("audio_quality_mode", mode).apply()
                        callAudioRouter?.setVoiceAudioMode(mode)
                    },
                    audioPathModeProvider = { getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).getString("audio_path_mode", "auto") ?: "auto" },
                    onAudioPathModeChanged = { mode ->
                        getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit().putString("audio_path_mode", mode).apply()
                        Toast.makeText(this, "مسیر صوتی ذخیره شد. در تماس بعدی اعمال می‌شود.", Toast.LENGTH_SHORT).show()
                    },
                    onReconnectAudio = {
                        startLocalAudioBridge()
                    },
                    peerIpProvider = { connectedHostIp.removePrefix("BT:").trim().ifBlank { "192.168.43.1" } },
                    isHost = (deviceRole == RoleOnboardingManager.ROLE_HOST),
                    hostSmsSender = { number, message ->
                        sendEncryptedToHost(
                            org.json.JSONObject()
                                .put("type", "CMD_SEND_SMS")
                                .put("to", number)
                                .put("body", message)
                                .put("simSlot", selectedSimSlot)
                                .toString()
                        )
                    }
                )
            )
        })
        appCard.addView(premiumDivider())
        appCard.addView(premiumRow("راهنمای راه‌اندازی", "آموزش گام‌به‌گام اتصال دو گوشی") { showBeginnerGuideDialog() })
        appCard.addView(premiumDivider())
        appCard.addView(premiumRow("درباره Samen Pro", "نسخه ۱۰.۰ • طراحی iOS 27 Inspired") { showAboutUsDialog() })
        root.addView(appCard)

        root.addView(premiumSectionTitle("گزارش زنده و عیب‌یابی"))
        val logCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = SamenGlass.glass(this@MainActivity, 24)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val logToolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        logToolbar.addView(TextView(this).apply {
            text = "رویدادهای سیستم"
            textSize = 12f
            setTextColor(SamenGlass.TEXT_MUTED)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        logToolbar.addView(smallChip("کپی", colAccent) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("SamenProLogs", logText.text.toString()))
            Toast.makeText(this, "گزارش کپی شد", Toast.LENGTH_SHORT).show()
        })
        logToolbar.addView(smallChip("پاک کردن", colRed) { logText.text = "" })
        logCard.addView(logToolbar)
        logText = TextView(this).apply {
            text = "Samen Pro 9.0 آماده است...\n"
            textSize = 11f
            setTextColor(SamenGlass.TEXT_MUTED)
            setLineSpacing(dp(4).toFloat(), 1f)
        }
        val logScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(160))
        }
        logScroll.addView(logText)
        logCard.addView(logScroll)
        root.addView(logCard)

        scroll.addView(root)
        return scroll
    }

    private fun buildInCallOverlayV9(): LinearLayout {
        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = IOS27.backdrop(this@MainActivity)
            setPadding(dp(22), dp(14), dp(22), dp(22))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            isClickable = true
            isFocusable = true
        }

        // ---------- Top status strip ----------
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val qualityBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = IOS27.glass(this@MainActivity, 18)
            setPadding(dp(11), dp(7), dp(11), dp(7))
        }
        qualityBox.addView(View(this).apply {
            background = IOS27.circle(this@MainActivity, IOS27.SUCCESS)
            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(6) }
        })
        inCallQualityTv = TextView(this).apply {
            text = "اتصال J2 برقرار"
            textSize = 11f
            setTextColor(IOS27.muted(this@MainActivity))
        }
        qualityBox.addView(inCallQualityTv)
        topRow.addView(qualityBox)
        inCallDuplexTv = TextView(this).apply {
            text = "صدای شبکه"
            textSize = 10.5f
            setTextColor(IOS27.dim(this@MainActivity))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        topRow.addView(inCallDuplexTv)
        val minimizeChip = FrameLayout(this).apply {
            background = IOS27.withRipple(IOS27.glass(this@MainActivity, 18), 0x26FFFFFF)
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
            isClickable = true
            contentDescription = "کوچک کردن تماس و ادامه استفاده از برنامه"
            setOnClickListener { minimizeCallScreen() }
        }
        minimizeChip.addView(IOS27.icon(this@MainActivity, IOS27.Icon.CHEVRON, 18, IOS27.text(this@MainActivity)).apply {
            rotation = 90f
            layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
        })
        IOS27.press(minimizeChip)
        topRow.addView(minimizeChip)
        overlay.addView(topRow)

        // ---------- Avatar ----------
        val avatarHolder = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(168), dp(168)).apply { topMargin = dp(22) }
        }
        val pulseRing = View(this).apply {
            background = IOS27.ring(this@MainActivity, 0x330A84FF, 2)
            layoutParams = FrameLayout.LayoutParams(dp(168), dp(168))
        }
        avatarHolder.addView(pulseRing)
        inCallAvatar = TextView(this).apply {
            text = "📞"
            textSize = 38f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = IOS27.glass(this@MainActivity, 66, 0x33FFFFFF, 0x14FFFFFF, 0x33FFFFFF)
            layoutParams = FrameLayout.LayoutParams(dp(132), dp(132), Gravity.CENTER)
        }
        avatarHolder.addView(inCallAvatar)
        overlay.addView(avatarHolder)
        inCallAvatarRing = pulseRing

        inCallName = TextView(this).apply {
            text = "مخاطب ناشناس"
            textSize = 27f
            setTextColor(IOS27.text(this@MainActivity))
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, dp(3))
            maxLines = 1
        }
        overlay.addView(inCallName)

        inCallNumber = TextView(this).apply {
            text = ""
            textSize = 14.5f
            setTextColor(IOS27.muted(this@MainActivity))
            textDirection = View.TEXT_DIRECTION_LTR
            gravity = Gravity.CENTER
            letterSpacing = 0.02f
        }
        overlay.addView(inCallNumber)

        inCallStatus = TextView(this).apply {
            text = "تماس ورودی"
            textSize = 13f
            setTextColor(IOS27.ACCENT_SOFT)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(7), dp(16), dp(7))
            background = IOS27.tinted(this@MainActivity, IOS27.accent(this@MainActivity), 18, 0x1F)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        overlay.addView(inCallStatus)

        overlay.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, 0, 1f) })

        // ---------- Ringing hint ----------
        overlay.addView(TextView(this).apply {
            text = "برای قطع زنگ، دکمه کاهش صدا را فشار دهید — تماس رد نمی‌شود"
            textSize = 10.5f
            setTextColor(IOS27.dim(this@MainActivity))
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(8), dp(6))
        })

        // ---------- Waiting panel ----------
        inCallWaitingPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = IOS27.tinted(this@MainActivity, IOS27.WARNING, 22, 0x26)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        inCallWaitingPanel.addView(TextView(this).apply {
            text = "تماس در انتظار"
            textSize = 11f
            setTextColor(IOS27.WARNING)
            typeface = IOS27.fontTitle()
        })
        inCallWaitingName = TextView(this).apply {
            text = ""
            textSize = 18f
            setTextColor(IOS27.text(this@MainActivity))
            typeface = IOS27.fontTitle()
            setPadding(0, dp(3), 0, 0)
        }
        inCallWaitingNumber = TextView(this).apply {
            text = ""
            textSize = 12.5f
            setTextColor(IOS27.muted(this@MainActivity))
            textDirection = View.TEXT_DIRECTION_LTR
        }
        inCallWaitingActive = TextView(this).apply {
            text = ""
            textSize = 11.5f
            setTextColor(IOS27.success(this@MainActivity))
            setPadding(0, dp(2), 0, dp(6))
        }
        inCallWaitingPanel.addView(inCallWaitingName)
        inCallWaitingPanel.addView(inCallWaitingNumber)
        inCallWaitingPanel.addView(inCallWaitingActive)
        val waitBtns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        fun waitBtn(label: String, color: Int, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label
            textSize = 12f
            setTextColor(Color.WHITE)
            typeface = IOS27.fontTitle()
            gravity = Gravity.CENTER
            background = IOS27.withRipple(IOS27.solid(this@MainActivity, color, 14), 0x33FFFFFF)
            setPadding(dp(4), dp(11), dp(4), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { onClick() }
            IOS27.press(this)
        }
        waitBtns.addView(waitBtn("انتظار و پاسخ", IOS27.SUCCESS) {
            ClientBridgeService.stopRingtone()
            sendEncryptedToHost(JSONObject().put("type", "CMD_ANSWER_CALL").toString())
            SamenNotifier.cancelWaiting(this)
            inCallWaitingPanel.visibility = View.GONE
            inCallStatus.text = "در حال اتصال به تماس دوم..."
        })
        waitBtns.addView(waitBtn("رد تماس", IOS27.DANGER) {
            sendEncryptedToHost(JSONObject().put("type", "CMD_REJECT_CALL").toString())
            SamenNotifier.cancelWaiting(this)
            inCallWaitingPanel.visibility = View.GONE
            inCallStatus.text = "تماس دوم رد شد"
        })
        waitBtns.addView(waitBtn("پایان و پاسخ", IOS27.WARNING) {
            sendEncryptedToHost(JSONObject().put("type", "CMD_END_CALL").toString())
            uiHandler.postDelayed({
                sendEncryptedToHost(JSONObject().put("type", "CMD_ANSWER_CALL").toString())
                ClientBridgeService.stopRingtone()
                SamenNotifier.cancelWaiting(this)
                inCallWaitingPanel.visibility = View.GONE
                inCallStatus.text = "در حال اتصال به تماس دوم..."
            }, 1300L)
        })
        inCallWaitingPanel.addView(waitBtns)
        overlay.addView(inCallWaitingPanel)

        // ---------- Active call controls ----------
        val activePanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        val routeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = IOS27.glass(this@MainActivity, 22, 0x16FFFFFF, 0x08FFFFFF)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        fun routeButton(label: String, route: Int): TextView = TextView(this).apply {
            text = label
            textSize = 11.5f
            gravity = Gravity.CENTER
            typeface = IOS27.fontBody()
            setPadding(dp(6), dp(11), dp(6), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            }
            setOnClickListener { applyInCallAudioRoute(route) }
        }
        btnInCallEarpiece = routeButton("گوشی", CallAudioRouter.ROUTE_EARPIECE)
        btnInCallSpeaker = routeButton("بلندگو", CallAudioRouter.ROUTE_SPEAKER)
        btnInCallBluetooth = routeButton("بلوتوث", CallAudioRouter.ROUTE_BLUETOOTH)
        routeRow.addView(btnInCallEarpiece)
        routeRow.addView(btnInCallSpeaker)
        routeRow.addView(btnInCallBluetooth)
        activePanel.addView(routeRow)

        val midRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, dp(4))
        }
        fun roundAction(label: String, color: Int, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label
            textSize = 9.5f
            setTextColor(IOS27.muted(this@MainActivity))
            gravity = Gravity.CENTER
            typeface = IOS27.fontBody()
            background = IOS27.withRipple(IOS27.glass(this@MainActivity, 34), 0x26FFFFFF)
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(64)).apply { setMargins(dp(9), 0, dp(9), 0) }
            contentDescription = label
            setOnClickListener { onClick() }
            IOS27.press(this)
        }
        btnInCallMute = roundAction("میکروفون", IOS27.CARD) { toggleMicMute() }
        val btnAudioSync = roundAction("صدای شبکه", IOS27.CARD) {
            if (callAudioRouter == null) {
                sendStartAudioCommandToHost()
                startLocalAudioBridge()
                Toast.makeText(this, "کانال صدای مکالمه فعال شد", Toast.LENGTH_SHORT).show()
            } else {
                sendEncryptedToHost(JSONObject().put("type", "CMD_STOP_AUDIO").toString())
                stopLocalAudioBridge()
                Toast.makeText(this, "کانال صدای مکالمه متوقف شد", Toast.LENGTH_SHORT).show()
            }
        }
        midRow.addView(btnInCallMute)
        midRow.addView(btnAudioSync)
        activePanel.addView(midRow)
        overlay.addView(activePanel)
        inCallActivePanel = activePanel

        // ---------- Answer / decline / end ----------
        inCallAnswerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(2))
        }
        btnInCallRejectSms = TextView(this).apply {
            text = "پیامک"
            textSize = 11f
            setTextColor(IOS27.WARNING)
            gravity = Gravity.CENTER
            typeface = IOS27.fontTitle()
            background = IOS27.withRipple(IOS27.tinted(this@MainActivity, IOS27.WARNING, 34, 0x2E), 0x33FFFFFF)
            layoutParams = LinearLayout.LayoutParams(dp(62), dp(62)).apply { setMargins(dp(8), 0, dp(8), 0) }
            contentDescription = "رد تماس با پیامک"
            setOnClickListener {
                val targetNum = inCallNumber.text.toString().replace("\u2066", "").replace("\u2069", "").trim()
                ClientBridgeService.stopRingtone()
                sendEncryptedToHost(JSONObject().put("type", "CMD_END_CALL").toString())
                sendEncryptedToHost(JSONObject().put("type", "CMD_STOP_AUDIO").toString())
                hideInCallScreen()
                if (targetNum.isNotBlank()) showQuickRejectSmsDialog(targetNum)
            }
            IOS27.press(this)
        }
        btnInCallAnswer = TextView(this).apply {
            text = "پاسخ"
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = IOS27.fontTitle()
            gravity = Gravity.CENTER
            background = IOS27.withRipple(IOS27.successFill(this@MainActivity, 40), 0x40FFFFFF)
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(84)).apply { setMargins(dp(10), 0, dp(10), 0) }
            contentDescription = "پاسخ به تماس"
            setOnClickListener {
                ClientBridgeService.stopRingtone()
                incomingRingSilenced = false
                callSessionIncoming = false
                sendEncryptedToHost(JSONObject().put("type", "CMD_ANSWER_CALL").toString())
                if (!bluetoothHeadsetMode) {
                    sendStartAudioCommandToHost()
                    startLocalAudioBridge()
                }
                startCallTimer()
                refreshInCallVisualState()
                refreshCallBar()
            }
            IOS27.press(this)
        }
        btnInCallEnd = TextView(this).apply {
            text = "رد"
            textSize = 14f
            setTextColor(Color.WHITE)
            typeface = IOS27.fontTitle()
            gravity = Gravity.CENTER
            background = IOS27.withRipple(IOS27.dangerFill(this@MainActivity, 34), 0x40FFFFFF)
            layoutParams = LinearLayout.LayoutParams(dp(62), dp(62)).apply { setMargins(dp(8), 0, dp(8), 0) }
            contentDescription = "پایان یا رد تماس"
            setOnClickListener {
                ClientBridgeService.stopRingtone()
                sendEncryptedToHost(JSONObject().put("type", "CMD_END_CALL").toString())
                sendEncryptedToHost(JSONObject().put("type", "CMD_STOP_AUDIO").toString())
                hideInCallScreen()
            }
            IOS27.press(this)
        }
        inCallAnswerRow.addView(btnInCallRejectSms)
        inCallAnswerRow.addView(btnInCallAnswer)
        inCallAnswerRow.addView(btnInCallEnd)
        overlay.addView(inCallAnswerRow)

        applyInCallAudioRoute(CallAudioRouter.ROUTE_EARPIECE)
        IOS27.appear(inCallAnswerRow, 60)
        return overlay
    }

    /** وضعیت ظاهری صفحه تماس را با تايمر و نوع تماس هم‌گام می‌کند (بدون تغییر منطق صدا). */
    private fun refreshInCallVisualState() {
        if (!::inCallOverlay.isInitialized) return
        val ringing = callSessionActive && !isCallTimerRunning
        if (::btnInCallAnswer.isInitialized) {
            btnInCallAnswer.visibility = if (ringing && callSessionIncoming) View.VISIBLE else View.GONE
            btnInCallRejectSms.visibility = if (ringing && callSessionIncoming) View.VISIBLE else View.GONE
        }
        if (::inCallActivePanel.isInitialized) {
            inCallActivePanel.visibility = if (isCallTimerRunning) View.VISIBLE else View.GONE
        }
        if (::btnInCallEnd.isInitialized) {
            btnInCallEnd.text = if (isCallTimerRunning) "پایان" else if (callSessionIncoming) "رد" else "لغو"
        }
        if (::inCallAvatarRing.isInitialized && ringing != inCallVisualRinging) {
            inCallVisualRinging = ringing
            if (ringing) IOS27.pulse(inCallAvatarRing) else IOS27.stopPulse(inCallAvatarRing)
        }
    }


    private fun showPremiumSettings() {
        SettingsProManager.show(
            activity = this,
            isHostRole = (deviceRole == RoleOnboardingManager.ROLE_HOST),
            isConnected = isConnected,
            transportLabel = ClientBridgeService.activeTransport,
            bluetoothHeadsetMode = bluetoothHeadsetMode,
            echoMode = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).getInt("echo_mode", CallAudioRouter.ECHO_AUTO),
            autoSwitchEnabled = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).getBoolean("auto_switch_enabled", true),
            sim1Label = sim1Label,
            sim2Label = sim2Label,
            onShowCallReport = { showCallQualityReport() },
            onToggleAudioMode = {
                bluetoothHeadsetMode = !bluetoothHeadsetMode
                getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit()
                    .putBoolean("bt_headset_mode", bluetoothHeadsetMode)
                    .putBoolean("direct_wifi_voice_v96", !bluetoothHeadsetMode).apply()
                if (isConnected) {
                    sendEncryptedToHost(
                        JSONObject().put("type", "CMD_SET_BT_HEADSET_MODE")
                            .put("enabled", bluetoothHeadsetMode).toString()
                    )
                }
                if (bluetoothHeadsetMode) {
                    stopLocalAudioBridge()
                    if (isConnected) sendEncryptedToHost(JSONObject().put("type", "CMD_STOP_AUDIO").toString())
                } else if (isConnected && callSessionActive && isCallTimerRunning) {
                    sendStartAudioCommandToHost()
                    startLocalAudioBridge()
                }
                Toast.makeText(this, if (bluetoothHeadsetMode) "حالت هندزفری بلوتوث فعال شد" else "حالت مکالمه روی شبکه فعال شد", Toast.LENGTH_SHORT).show()
            },
            onCycleEchoMode = {
                val prefs = getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
                val next = (prefs.getInt("echo_mode", CallAudioRouter.ECHO_AUTO) + 1) % 3
                prefs.edit().putInt("echo_mode", next).apply()
                val msg = when (next) {
                    CallAudioRouter.ECHO_STRONG -> "حذف اکو: قوی"
                    CallAudioRouter.ECHO_OFF -> "حذف اکو: خاموش"
                    else -> "حذف اکو: خودکار"
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            },
            onFindHost = {
                if (isConnected) {
                    sendEncryptedToHost(JSONObject().put("type", "CMD_FIND_HOST").toString())
                    Toast.makeText(this, "زنگ هشدار گوشی اول فعال شد", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "ابتدا به گوشی اول متصل شوید", Toast.LENGTH_SHORT).show()
                }
            },
            onSyncAll = {
                sendEncryptedToHost(JSONObject().put("type", "CMD_PING").toString())
                sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_SMS").toString())
                sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_CALLLOG").toString())
                sendEncryptedToHost(JSONObject().put("type", "CMD_SYNC_CONTACTS").toString())
            },
            onOpenQr = {
                if (deviceRole == RoleOnboardingManager.ROLE_HOST) {
                    QuickPairQrManager.showHostQrDialog(this)
                } else {
                    QuickPairQrManager.showClientScannerDialog(this) { ip, bt ->
                        if (ip.isNotBlank()) connectToHost(ip) else if (bt.isNotBlank()) connectToHostBluetooth(bt, "Host")
                    }
                }
            },
            onOpenConnectionPicker = { showConnectionCenter() },
            onOpenSimPicker = { showSimPickerDialog() },
            onToggleAutoSwitch = { toggleAutoSwitchSetting() },
            onRequestDefaultSms = { requestDefaultSmsRole() },
            onRequestCallRedirection = { requestCallRedirectionRole() },
            onRequestOverlay = { requestOverlayPerm() },
            onManualDisconnect = {
                userManuallyDisconnected = true
                disconnectClient()
                updateBadge("آفلاین", colRed)
            },
            onOpenAccessibility = {
                try { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) {}
            },
            onOpenNotificationAccess = {
                try { startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (_: Exception) {}
            },
            onBackupExport = { exportSmsAndContactsBackup() },
            onBatteryUnrestricted = { requestBatteryUnrestricted() },
            onSwitchRole = {
                Toast.makeText(
                    this,
                    "نقش این نصب ثابت است: ${Edition.LABEL}. روی گوشی دیگر ${Edition.OTHER_LABEL} را نصب کنید.",
                    Toast.LENGTH_LONG
                ).show()
            },
            onShowGuide = { showBeginnerGuideDialog() },
            onShowAbout = { showAboutUsDialog() }
        )
    }

    private fun showConnectionCenter() {
        val isHost = (deviceRole == RoleOnboardingManager.ROLE_HOST)
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(18))
            setBackground(SamenGlass.backdrop(this@MainActivity))
        }

        root.addView(TextView(this).apply {
            text = "مدیریت اتصال"
            textSize = 20f
            setTextColor(SamenGlass.TEXT)
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
        })
        root.addView(TextView(this).apply {
            text = if (isHost) "این گوشی میزبان سیم‌کارت است و گوشی دوم به آن متصل می‌شود." else "اتصال امن به گوشی اول از طریق وای‌فای، هات‌اسپات یا بلوتوث."
            textSize = 11.5f
            setTextColor(SamenGlass.TEXT_DIM)
            setPadding(0, dp(4), 0, dp(16))
        })

        val statusCard = premiumCard()
        statusCard.addView(premiumRow(
            if (isHost) "سرویس میزبان" else "گوشی اول (J2)",
            when {
                isHost -> "IP محلی: ${HostBridgeService.getLocalIpAddress()}"
                isConnected -> "متصل از طریق ${ClientBridgeService.activeTransport} • ${connectedHostIp}"
                else -> "در انتظار اتصال"
            },
            badge = when {
                isHost -> if (HostBridgeService.isRunning) "فعال" else "خاموش"
                isConnected -> "متصل"
                else -> "آفلاین"
            }
        ))
        statusCard.addView(premiumDivider())
        statusCard.addView(premiumRow(
            "این گوشی",
            if (isHost) "نقش: میزبان سیم‌کارت" else "نقش: گوشی اصلی",
            badge = if (isHost) "میزبان" else "کلاینت"
        ))
        root.addView(statusCard)

        if (!isHost) {
            root.addView(premiumSectionTitle("دستگاه‌های شناسایی‌شده"))
            val hostsCard = premiumCard()
            val hosts = discoveredHosts.values.toList()
            if (hosts.isEmpty()) {
                hostsCard.addView(premiumRow("دستگاهی پیدا نشد", "گوشی اول را روشن کنید یا با QR/IP دستی متصل شوید"))
            } else {
                hosts.forEachIndexed { index, host ->
                    if (index > 0) hostsCard.addView(premiumDivider())
                    hostsCard.addView(premiumRow(
                        host.name,
                        "وای‌فای • ${host.ip}",
                        badge = "اتصال",
                        accent = true
                    ) { connectToHost(host.ip) })
                }
            }
            root.addView(hostsCard)

            val btDevices = BluetoothBridgeHelper.getPairedDevices(this)
            if (btDevices.isNotEmpty()) {
                root.addView(premiumSectionTitle("بلوتوث (جفت‌شده)"))
                val btCard = premiumCard()
                btDevices.forEachIndexed { index, d ->
                    if (index > 0) btCard.addView(premiumDivider())
                    btCard.addView(premiumRow(d.name, d.address, badge = "اتصال", accent = true) {
                        connectToHostBluetooth(d.address, d.name)
                    })
                }
                root.addView(btCard)
            }

            root.addView(premiumSectionTitle("روش‌های دیگر"))
            val actionsCard = premiumCard()
            actionsCard.addView(premiumRow("اسکن کد QR", "اتصال سریع با دوربین گوشی اصلی", accent = true) {
                QuickPairQrManager.showClientScannerDialog(this) { ip, bt ->
                    if (ip.isNotBlank()) connectToHost(ip) else if (bt.isNotBlank()) connectToHostBluetooth(bt, "Host")
                }
            })
            actionsCard.addView(premiumDivider())
            actionsCard.addView(premiumRow("ورود دستی IP", "مثلاً 192.168.43.1", accent = true) { showManualIpDialog() })
            actionsCard.addView(premiumDivider())
            actionsCard.addView(premiumRow("قطع اتصال", "توقف ارتباط پس‌زمینه تا اتصال بعدی") {
                userManuallyDisconnected = true
                disconnectClient()
                updateBadge("آفلاین", colRed)
            })
            root.addView(actionsCard)
        } else {
            root.addView(premiumSectionTitle("اشتراک اتصال"))
            val hostActions = premiumCard()
            hostActions.addView(premiumRow("نمایش کد QR", "برای اسکن با دوربین گوشی دوم", accent = true) {
                QuickPairQrManager.showHostQrDialog(this)
            })
            hostActions.addView(premiumDivider())
            hostActions.addView(premiumRow("وضعیت سرویس", if (HostBridgeService.isRunning) "سرویس میزبان در حال اجراست" else "سرویس خاموش است"))
            root.addView(hostActions)
        }
        scroll.addView(root)

        val dlg = AlertDialog.Builder(this).setView(scroll).create()
        dlg.setOnShowListener {
            dlg.window?.setBackgroundDrawable(SamenGlass.glassPanel(this, 26))
        }
        dlg.show()
        dlg.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.94f).toInt(),
            (resources.displayMetrics.heightPixels * 0.86f).toInt()
        )
        CommercialThemeEngine.applyFontRecursively(this, dlg.window?.decorView)
    }

    private fun showCallWaitingPreview() {
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(20))
            setBackground(SamenGlass.backdrop(this@MainActivity))
        }
        root.addView(TextView(this).apply {
            text = "تماس پشت خطی"
            textSize = 20f
            setTextColor(SamenGlass.TEXT)
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
        })
        root.addView(TextView(this).apply {
            text = "پیش‌نمایش طراحی • هیچ عملکرد تماسی در این صفحه فعال نیست"
            textSize = 11.5f
            setTextColor(SamenGlass.WARNING)
            setPadding(0, dp(4), 0, dp(16))
        })

        fun callCard(title: String, badge: String, badgeColor: Int, subtitle: String, actions: List<String>): LinearLayout {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = SamenGlass.glass(this@MainActivity, 24)
                setPadding(dp(16), dp(14), dp(16), dp(14))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(14) }
            }
            val head = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            head.addView(TextView(this).apply {
                text = title
                textSize = 14f
                setTextColor(SamenGlass.TEXT)
                setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            head.addView(TextView(this).apply {
                text = badge
                textSize = 10.5f
                setTextColor(badgeColor)
                setTypeface(null, Typeface.BOLD)
                background = SamenGlass.tinted(this@MainActivity, badgeColor, 12, 0x22)
                setPadding(dp(9), dp(4), dp(9), dp(4))
            })
            card.addView(head)
            card.addView(TextView(this).apply {
                text = subtitle
                textSize = 12f
                setTextColor(SamenGlass.TEXT_MUTED)
                setPadding(0, dp(8), 0, dp(12))
            })
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            actions.forEach { label ->
                val chip = TextView(this).apply {
                    text = label
                    textSize = 10.5f
                    gravity = Gravity.CENTER
                    setTextColor(SamenGlass.TEXT_DIM)
                    background = SamenGlass.glass(this@MainActivity, 14, 0x10FFFFFF, 0x06FFFFFF)
                    setPadding(dp(4), dp(10), dp(4), dp(10))
                    alpha = 0.45f
                    isEnabled = false
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(6)
                    }
                }
                row.addView(chip)
            }
            card.addView(row)
            return card
        }

        root.addView(callCard(
            "تماس فعال",
            "در حال مکالمه",
            SamenGlass.SUCCESS,
            "شماره محفوظ در گوشی اول • ۰۲:۱۴",
            listOf("بی‌صدا", "بلندگو", "نگه‌داشتن", "پایان")
        ))
        root.addView(callCard(
            "تماس در انتظار",
            "به‌زودی",
            SamenGlass.WARNING,
            "شماره تماس دوم • پس از پیاده‌سازی منطق واقعی، شماره و نام مخاطب نمایش داده می‌شود",
            listOf("پاسخ + نگه‌داشتن اولی", "رد تماس دوم", "جابه‌جایی", "پایان دومی")
        ))

        root.addView(TextView(this).apply {
            text = "این صفحه فقط برای تأیید طراحی آماده شده است. دکمه‌ها غیرفعال‌اند و هیچ تماسی پاسخ داده یا قطع نمی‌شود تا منطق واقعی Call Waiting روی گوشی J2 پیاده و تأیید شود."
            textSize = 11.5f
            setTextColor(SamenGlass.TEXT_MUTED)
            setLineSpacing(dp(4).toFloat(), 1f)
        })
        scroll.addView(root)

        val dlg = AlertDialog.Builder(this).setView(scroll).create()
        dlg.setOnShowListener {
            dlg.window?.setBackgroundDrawable(SamenGlass.glassPanel(this, 26))
        }
        dlg.show()
        dlg.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.94f).toInt(),
            (resources.displayMetrics.heightPixels * 0.86f).toInt()
        )
        CommercialThemeEngine.applyFontRecursively(this, dlg.window?.decorView)
    }
}
