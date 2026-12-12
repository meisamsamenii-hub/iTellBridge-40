package com.bridge.itell

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.provider.Settings
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Samen Pro v12.0 - Categorized Commercial Settings Sheet
 */
object SettingsProManager {

    private val colBg = SamenGlass.BG
    private val colCard = SamenGlass.CARD
    private val colBorder = 0x24FFFFFF
    private val colCyan = SamenGlass.ACCENT
    private val colEmerald = SamenGlass.SUCCESS
    private val colAmber = SamenGlass.WARNING
    private val colRose = SamenGlass.DANGER
    private val colMuted = SamenGlass.TEXT_MUTED

    data class SettingRow(
        val icon: String,
        val title: String,
        val subtitle: String,
        val badgeText: String? = null,
        val badgeColor: Int = colCyan,
        /** اگر مقدار داشته باشد، کنار ردیف یک کلید روشن/خاموش نمایش داده می‌شود. */
        val switchOn: Boolean? = null,
        val onClick: () -> Unit
    )

    fun show(
        activity: Activity,
        isHostRole: Boolean,
        isConnected: Boolean,
        transportLabel: String,
        bluetoothHeadsetMode: Boolean,
        echoMode: Int,
        autoSwitchEnabled: Boolean,
        sim1Label: String,
        sim2Label: String,
        onShowCallReport: () -> Unit,
        onToggleAudioMode: () -> Unit,
        onCycleEchoMode: () -> Unit,
        onFindHost: () -> Unit,
        onSyncAll: () -> Unit,
        onOpenQr: () -> Unit,
        onOpenConnectionPicker: () -> Unit,
        onOpenSimPicker: () -> Unit,
        onToggleAutoSwitch: () -> Unit,
        onRequestDefaultSms: () -> Unit,
        onRequestCallRedirection: () -> Unit,
        onRequestOverlay: () -> Unit,
        onManualDisconnect: () -> Unit,
        onOpenAccessibility: () -> Unit,
        onOpenNotificationAccess: () -> Unit,
        onBackupExport: () -> Unit,
        onBatteryUnrestricted: () -> Unit,
        onSwitchRole: () -> Unit,
        onShowGuide: () -> Unit,
        onShowAbout: () -> Unit
    ) {
        var dialogRef: AlertDialog? = null

        fun dp(v: Int): Int = (v * activity.resources.displayMetrics.density).toInt()

        fun rounded(color: Int, radiusDp: Int, strokeColor: Int = Color.TRANSPARENT): GradientDrawable {
            if (color == colCard) return SamenGlass.glass(activity, radiusDp, 0x1AFFFFFF, 0x08FFFFFF)
            return GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(radiusDp).toFloat()
                if (strokeColor != Color.TRANSPARENT) setStroke(dp(1), strokeColor)
            }
        }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colBg)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        // Top Bar
        val topBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(12))
            setBackgroundColor(Color.TRANSPARENT)
        }
        val titleBox = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(activity).apply {
            text = "⚙️ تنظیمات حرفه‌ای Samen Pro"
            textSize = 17f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
        }
        val subStatusTv = TextView(activity).apply {
            text = if (isHostRole) {
                "نقش دستگاه: گوشی اول (میزبان سیم‌کارت)"
            } else if (isConnected) {
                "وضعیت: متصل از طریق $transportLabel"
            } else {
                "وضعیت: در حال جستجوی خودکار..."
            }
            textSize = 11.5f
            setTextColor(if (isConnected || isHostRole) colEmerald else colAmber)
            setPadding(0, dp(3), 0, 0)
        }
        titleBox.addView(titleTv)
        titleBox.addView(subStatusTv)

        val closeBtn = TextView(activity).apply {
            text = "✕"
            textSize = 15f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = rounded(colCard, 12, colBorder)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener { dialogRef?.dismiss() }
        }
        topBar.addView(titleBox)
        topBar.addView(closeBtn)
        root.addView(topBar)

        val scroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (activity.resources.displayMetrics.heightPixels * 0.76f).toInt()
            )
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(22))
        }

        fun addCategory(headerTitle: String, rows: List<SettingRow>) {
            val sectionLabel = TextView(activity).apply {
                text = headerTitle
                textSize = 12.5f
                setTextColor(colCyan)
                setTypeface(null, Typeface.BOLD)
                setPadding(dp(4), dp(6), dp(4), dp(8))
            }
            content.addView(sectionLabel)

            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(colCard, 18, colBorder)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(14) }
            }

            rows.forEachIndexed { index, r ->
                val rowView = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(13), dp(14), dp(13))
                    setOnClickListener {
                        dialogRef?.dismiss()
                        r.onClick()
                    }
                }
                val iconTv = TextView(activity).apply {
                    text = r.icon
                    textSize = 19f
                    gravity = Gravity.CENTER
                    background = rounded(Color.parseColor("#0B1120"), 12)
                    layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(12) }
                }
                val textCol = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val rowTitle = TextView(activity).apply {
                    text = r.title
                    textSize = 13.5f
                    setTextColor(Color.WHITE)
                    setTypeface(null, Typeface.BOLD)
                }
                val rowSub = TextView(activity).apply {
                    text = r.subtitle
                    textSize = 11.5f
                    setTextColor(colMuted)
                    setPadding(0, dp(2), 0, 0)
                }
                textCol.addView(rowTitle)
                textCol.addView(rowSub)

                rowView.addView(iconTv)
                rowView.addView(textCol)

                if (r.switchOn != null) {
                    val sw = android.widget.Switch(activity).apply {
                        isChecked = r.switchOn!!
                        setOnCheckedChangeListener { _, _ ->
                            dialogRef?.dismiss()
                            r.onClick()
                        }
                    }
                    rowView.addView(sw)
                } else if (!r.badgeText.isNullOrBlank()) {
                    val badge = TextView(activity).apply {
                        text = r.badgeText
                        textSize = 11f
                        setTextColor(r.badgeColor)
                        setTypeface(null, Typeface.BOLD)
                        background = rounded(Color.parseColor("#0B1120"), 10)
                        setPadding(dp(9), dp(5), dp(9), dp(5))
                    }
                    rowView.addView(badge)
                }

                card.addView(rowView)
                if (index < rows.size - 1) {
                    card.addView(View(activity).apply {
                        setBackgroundColor(Color.parseColor("#20304C"))
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                    })
                }
            }
            content.addView(card)
        }

        if (!isHostRole) {
            addCategory(
                "🌐 اتصال و شبکه هوشمند",
                listOf(
                    SettingRow(
                        icon = "⚡",
                        title = "اتصال خودکار هوشمند (اولویت وای‌فای/هات‌اسپات)",
                        subtitle = "انتخاب خودکار بهترین مسیر بین هات‌اسپات، وای‌فای و بلوتوث",
                        badgeColor = if (autoSwitchEnabled) colEmerald else colAmber,
                        switchOn = autoSwitchEnabled,
                        onClick = onToggleAutoSwitch
                    ),
                    SettingRow(
                        icon = "📷",
                        title = "اسکنر زنده کد QR و اتصال فوری",
                        subtitle = "اسکن خودکار کد QR گوشی اول یا ورود سریع IP",
                        badgeText = "دوربین",
                        badgeColor = colCyan,
                        onClick = onOpenQr
                    ),
                    SettingRow(
                        icon = "📶",
                        title = "انتخاب دستی شبکه / بلوتوث / IP",
                        subtitle = "مشاهده لیست دستگاه‌های شناسایی‌شده و اتصال دستی",
                        onClick = onOpenConnectionPicker
                    ),
                    SettingRow(
                        icon = "⛔",
                        title = "قطع دستی ارتباط",
                        subtitle = "توقف اتصال پس‌زمینه تا زمان اتصال مجدد شما",
                        badgeText = "قطع",
                        badgeColor = colRose,
                        onClick = onManualDisconnect
                    )
                )
            )

            val echoBadge = when (echoMode) {
                CallAudioRouter.ECHO_STRONG -> "قوی (Strong)"
                CallAudioRouter.ECHO_OFF -> "خاموش"
                else -> "خودکار (Auto)"
            }
            addCategory(
                "🎙️ صدا، ضد اکو و تماس",
                listOf(
                    SettingRow(
                        icon = if (bluetoothHeadsetMode) "🎧" else "🔊",
                        title = "مسیر انتقال صدای مکالمه",
                        subtitle = if (bluetoothHeadsetMode)
                            "هندزفری به گوشی اول وصل است؛ صدا مستقیم از سیم‌کارت گوشی اول"
                        else
                            "مکالمه تمام‌دوطرفه روی شبکه؛ هندزفری گوشی دوم خودکار انتخاب می‌شود",
                        badgeColor = colEmerald,
                        switchOn = bluetoothHeadsetMode,
                        onClick = onToggleAudioMode
                    ),
                    SettingRow(
                        icon = "🧪",
                        title = "گزارش کیفیت و ایراد مکالمه",
                        subtitle = "مشاهده، کپی و ارسال گزارش کامل مکالمه برای تحلیل دقیق",
                        badgeText = "گزارش",
                        badgeColor = colCyan,
                        onClick = onShowCallReport
                    ),
                    SettingRow(
                        icon = "🎙️",
                        title = "ضبط مکالمه",
                        subtitle = "ضبط خودکار صدای تماس در گوشی دوم (استریو: طرف مقابل + شما)",
                        switchOn = activity.getSharedPreferences("itell_cfg", android.content.Context.MODE_PRIVATE)
                            .getBoolean("call_recording_enabled", false),
                        onClick = {
                            val prefs = activity.getSharedPreferences("itell_cfg", android.content.Context.MODE_PRIVATE)
                            val now = !prefs.getBoolean("call_recording_enabled", false)
                            prefs.edit().putBoolean("call_recording_enabled", now).apply()
                            Toast.makeText(activity, if (now) "ضبط مکالمه روشن شد" else "ضبط مکالمه خاموش شد", Toast.LENGTH_SHORT).show()
                        }
                    ),
                    SettingRow(
                        icon = "📁",
                        title = "ضبط‌های مکالمه",
                        subtitle = "فهرست و اشتراک‌گذاری فایل‌های ضبط‌شده",
                        badgeText = "فهرست",
                        badgeColor = colCyan,
                        onClick = { showRecordingsList(activity) }
                    ),
                    SettingRow(
                        icon = "🛡️",
                        title = "فیلتر ضد اکو و مکالمه هم‌زمان (Double-Talk)",
                        subtitle = "تغییر بین حالت خودکار، قوی و خاموش برای حذف کامل برگشت صدا",
                        badgeText = echoBadge,
                        badgeColor = colCyan,
                        onClick = onCycleEchoMode
                    ),
                    SettingRow(
                        icon = "📱",
                        title = "انتخاب سیم‌کارت پیش‌فرض تماس و پیامک",
                        subtitle = "$sim1Label  |  $sim2Label",
                        badgeText = "تغییر",
                        badgeColor = colCyan,
                        onClick = onOpenSimPicker
                    ),
                    SettingRow(
                        icon = "📞",
                        title = "اتصال به شماره‌گیر اصلی گوشی",
                        subtitle = "هدایت تماس‌های شماره‌گیری‌شده گوشی دوم از طریق سیم‌کارت اول",
                        onClick = onRequestCallRedirection
                    ),
                    SettingRow(
                        icon = "🖼",
                        title = "مجوز نمایش تمام‌صفحه تماس ورودی",
                        subtitle = "باز شدن فوری صفحه تماس روی صفحه قفل (Appear on top)",
                        onClick = onRequestOverlay
                    )
                )
            )

            addCategory(
                "💬 پیامک و همگام‌سازی",
                listOf(
                    SettingRow(
                        icon = "🔄",
                        title = "همگام‌سازی کامل پیامک‌ها و تماس‌ها",
                        subtitle = "دریافت آخرین وضعیت پیامک‌ها، سابقه تماس و مخاطبین گوشی اول",
                        badgeText = "بروزرسانی",
                        badgeColor = colEmerald,
                        onClick = onSyncAll
                    ),
                    SettingRow(
                        icon = "💬",
                        title = "همگام‌سازی با اپ پیامک سیستم (Default SMS)",
                        subtitle = "ثبت پیامک‌ها در اپ پیامک گوشی دوم و حذف دوطرفه",
                        onClick = onRequestDefaultSms
                    ),
                    SettingRow(
                        icon = "💾",
                        title = "پشتیبان‌گیری و خروجی فایل",
                        subtitle = "ذخیره نسخه پشتیبان پیامک‌ها و مخاطبین در حافظه گوشی",
                        onClick = onBackupExport
                    )
                )
            )
        } else {
            addCategory(
                "📡 تنظیمات گوشی اول (میزبان)",
                listOf(
                    SettingRow(
                        icon = "📷",
                        title = "نمایش کد QR اتصال سریع",
                        subtitle = "نمایش کد QR استاندارد برای اسکن با دوربین گوشی دوم",
                        badgeText = "نمایش QR",
                        badgeColor = colCyan,
                        onClick = onOpenQr
                    ),
                    SettingRow(
                        icon = "📟",
                        title = "فعال‌سازی خواندن کدهای دستوری (USSD)",
                        subtitle = "باز کردن تنظیمات Accessibility برای پاسخ خودکار USSD",
                        onClick = onOpenAccessibility
                    ),
                    SettingRow(
                        icon = "🔔",
                        title = "مجوز پاسخ و قطع تماس (اندروید ۵ تا ۸)",
                        subtitle = "فعال‌سازی دسترسی اعلان برای کنترل تماس در Galaxy J2",
                        onClick = onOpenNotificationAccess
                    )
                )
            )
        }

        // Appearance, motion and notifications work on both roles.
        val isDarkNow = ThemeManager.isDark(activity)
        val motionStandard = IOS27.motionEnabled(activity)
        addCategory(
            "🎨 نمایش، انیمیشن و اعلان‌ها",
            listOf(
                SettingRow(
                    icon = if (isDarkNow) "🌙" else "☀️",
                    title = "حالت نمایش",
                    subtitle = "تم تاریک شیشه‌ای پیش‌فرض است؛ تم روشن هم پشتیبانی می‌شود",
                    badgeText = if (isDarkNow) "تیره" else "روشن",
                    badgeColor = colCyan,
                    onClick = {
                        ThemeManager.setMode(
                            activity,
                            if (isDarkNow) ThemeManager.MODE_LIGHT else ThemeManager.MODE_DARK
                        )
                        activity.recreate()
                    }
                ),
                SettingRow(
                    icon = "✨",
                    title = "انیمیشن رابط کاربری",
                    subtitle = "حالت کم‌مصرف برای Galaxy J2؛ حالت استاندارد برای S26 Ultra",
                    badgeText = if (motionStandard) "استاندارد" else "کم‌مصرف",
                    badgeColor = if (motionStandard) colEmerald else colAmber,
                    onClick = {
                        IOS27.setMotionMode(
                            activity,
                            if (motionStandard) IOS27.MOTION_LOW else IOS27.MOTION_STANDARD
                        )
                        activity.recreate()
                    }
                ),
                SettingRow(
                    icon = "🔔",
                    title = "تنظیمات اعلان‌ها",
                    subtitle = "کانال تماس ورودی، پیامک جدید و هشدارهای سیستم",
                    badgeText = "سیستم",
                    badgeColor = colCyan,
                    onClick = {
                        try {
                            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
                            } else {
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                    .setData(android.net.Uri.parse("package:" + activity.packageName))
                            }
                            activity.startActivity(intent)
                        } catch (_: Exception) {
                        }
                    }
                )
            )
        )

        val systemRows = mutableListOf<SettingRow>()
        if (!isHostRole) {
            systemRows.add(
                SettingRow(
                    icon = "🔔",
                    title = "پیدا کردن گوشی اول (زنگ هشدار)",
                    subtitle = "پخش زنگ هشدار ۸ ثانیه‌ای با حداکثر صدا روی گوشی اول",
                    badgeText = "پخش زنگ",
                    badgeColor = colAmber,
                    onClick = onFindHost
                )
            )
        }
        systemRows.add(
            SettingRow(
                icon = "🔓",
                title = "رفع محدودیت باتری در پس‌زمینه",
                subtitle = "جلوگیری از قطع شدن سرویس هنگام خاموش بودن صفحه نمایش",
                onClick = onBatteryUnrestricted
            )
        )
        systemRows.add(
            SettingRow(
                icon = "🔁",
                title = "تغییر نقش گوشی (گوشی اول ↔ گوشی دوم)",
                subtitle = "بازگشت به صفحه انتخاب نقش میزبان یا کلاینت",
                onClick = onSwitchRole
            )
        )
        systemRows.add(
            SettingRow(
                icon = "📖",
                title = "راهنمای سریع راه‌اندازی",
                subtitle = "آموزش گام‌به‌گام تنظیمات دو گوشی و رفع مشکلات احتمالی",
                onClick = onShowGuide
            )
        )
        systemRows.add(
            SettingRow(
                icon = "ℹ️",
                title = "درباره Samen Pro و وضعیت لایسنس",
                subtitle = "نسخه ۱۰.۰ • iOS 27 Inspired • ارتباط محلی امن",
                onClick = onShowAbout
            )
        )
        addCategory("🛡️ ابزارهای گوشی اول و سیستم", systemRows)

        scroll.addView(content)
        root.addView(scroll)

        val dlg = AlertDialog.Builder(activity)
            .setView(root)
            .create()
        dialogRef = dlg
        dlg.show()
        dlg.window?.setBackgroundDrawable(GradientDrawable().apply { setColor(colBg) })
        CommercialThemeEngine.applyFontRecursively(activity, dlg.window?.decorView)
    }

    private fun showRecordingsList(activity: Activity) {
        val dir = CallRecorder.recordingsDir(activity)
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()
        if (files.isEmpty()) {
            Toast.makeText(activity, "هنوز ضبطی وجود ندارد", Toast.LENGTH_SHORT).show()
            return
        }
        val names = files.map { it.name }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle("ضبط‌های مکالمه")
            .setItems(names) { _, which ->
                val f = files[which]
                try {
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        activity, "${activity.packageName}.fileprovider", f
                    )
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "audio/wav"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    activity.startActivity(Intent.createChooser(share, "اشتراک‌گذاری ضبط"))
                } catch (_: Exception) {
                    Toast.makeText(activity, f.absolutePath, Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("بستن", null)
            .show()
    }
}
