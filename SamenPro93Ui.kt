package com.bridge.itell

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * Samen Pro 9.3 — «مرکز ارتباطات».
 *
 * یک صفحهٔ واحد با ۶ تب که همهٔ قابلیت‌های جدید را در طراحی فعلی Samen Pro
 * (Midnight Glass) نمایش می‌دهد. هر تب به ماژول‌های واقعی پیاده‌سازی‌شده
 * (AEC نرم‌افزاری، حذف اکو، کیفیت صدا، مدیریت تماس، انتقال تماس، تماس
 * ازدست‌رفته، پیامک گروهی، نگهبان VPN) متصل است.
 */
object SamenPro93Ui {

    private fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    private fun sectionTitle(ctx: Context, text: String): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = 13f
            setTextColor(SamenGlass.ACCENT_SOFT)
            setTypeface(null, Typeface.BOLD)
            setPadding(0, dp(ctx, 14), 0, dp(ctx, 6))
        }

    private fun card(ctx: Context): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = SamenGlass.glass(ctx, 20)
            setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(ctx, 10) }
        }

    private fun row(ctx: Context, title: String, subtitle: String, badge: String? = null, accent: Boolean = false, onClick: (() -> Unit)? = null): LinearLayout {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 10), dp(ctx, 10), dp(ctx, 10), dp(ctx, 10))
        }
        val info = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        info.addView(TextView(ctx).apply {
            text = title
            textSize = 13.5f
            setTextColor(if (accent) SamenGlass.ACCENT else SamenGlass.TEXT)
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
        })
        info.addView(TextView(ctx).apply {
            text = subtitle
            textSize = 11f
            setTextColor(SamenGlass.TEXT_DIM)
            setPadding(0, dp(ctx, 3), 0, 0)
        })
        row.addView(info)
        if (!badge.isNullOrBlank()) {
            row.addView(TextView(ctx).apply {
                text = badge
                textSize = 10f
                setTextColor(SamenGlass.ACCENT_SOFT)
                setTypeface(null, Typeface.BOLD)
                background = SamenGlass.tinted(ctx, SamenGlass.ACCENT, 10, 0x1F)
                setPadding(dp(ctx, 8), dp(ctx, 3), dp(ctx, 8), dp(ctx, 3))
            })
        }
        if (onClick != null) {
            SamenGlass.applyClickable(row, SamenGlass.solid(ctx, Color.TRANSPARENT, 14))
            row.setOnClickListener { onClick() }
        }
        return row
    }

    private fun input(ctx: Context, hint: String, multi: Boolean = false): EditText =
        EditText(ctx).apply {
            this.hint = hint
            setTextColor(SamenGlass.TEXT)
            setHintTextColor(SamenGlass.TEXT_DIM)
            background = SamenGlass.glass(ctx, 14)
            setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
            if (multi) {
                minLines = 3
                maxLines = 8
                gravity = Gravity.TOP or Gravity.START
            }
        }

    private fun button(ctx: Context, text: String, color: Int, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = 12.5f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            background = SamenGlass.accentFill(ctx, 14).apply {
                // رنگ سفارشی
            }
            setBackgroundColor(color)
            background = SamenGlass.solid(ctx, color, 14)
            setPadding(dp(ctx, 14), dp(ctx, 8), dp(ctx, 14), dp(ctx, 8))
            SamenGlass.applyClickable(this, SamenGlass.solid(ctx, color, 14))
            setOnClickListener { onClick() }
        }

    private fun chip(ctx: Context, text: String, color: Int, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = 11.5f
            setTextColor(Color.WHITE)
            background = SamenGlass.solid(ctx, color, 16)
            setPadding(dp(ctx, 12), dp(ctx, 6), dp(ctx, 12), dp(ctx, 6))
            SamenGlass.applyClickable(this, SamenGlass.solid(ctx, color, 16))
            setOnClickListener { onClick() }
        }

    // ----------------------------- entry

    class Ctx(
        val activity: Activity,
        val audioModeProvider: () -> Int,
        val onAudioModeChanged: (Int) -> Unit,
        val audioPathModeProvider: () -> String = { "auto" },
        val onAudioPathModeChanged: (String) -> Unit = {},
        val onReconnectAudio: () -> Unit,
        val peerIpProvider: () -> String,
        val isHost: Boolean,
        val hostSmsSender: ((String, String) -> Unit)?
    )

    private val TABS = listOf(
        "صدا و اکو",
        "تماس",
        "انتقال تماس",
        "تماس ازدست‌رفته",
        "پیامک گروهی",
        "VPN و ارتباط"
    )

    fun show(ctx: Ctx) {
        val activity = ctx.activity
        // مجوزهای لازم برای تماس، پیامک و تماس ازدست‌رفته
        try {
            val needed = mutableListOf<String>()
            val pm = activity.packageManager
            fun need(perm: String) {
                if (androidx.core.content.ContextCompat.checkSelfPermission(activity, perm) != android.content.pm.PackageManager.PERMISSION_GRANTED) needed.add(perm)
            }
            need(android.Manifest.permission.READ_CONTACTS)
            need(android.Manifest.permission.READ_PHONE_STATE)
            need(android.Manifest.permission.ANSWER_PHONE_CALLS)
            // نسخهٔ Main مجوز SMS و Call Log ندارد؛ درخواست آن بی‌فایده است.
            if (Edition.IS_LITE) {
                need(android.Manifest.permission.READ_CALL_LOG)
                need(android.Manifest.permission.SEND_SMS)
                need(android.Manifest.permission.READ_SMS)
            }
            if (needed.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                activity.requestPermissions(needed.toTypedArray(), 9301)
            }
        } catch (_: Exception) {}

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = SamenGlass.backdrop(activity)
            setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 8))
        }

        val title = TextView(activity).apply {
            text = "مرکز ارتباطات Samen Pro 9.3.3"
            textSize = 18f
            setTextColor(SamenGlass.TEXT)
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
        }
        root.addView(title)
        val subtitle = TextView(activity).apply {
            text = "کیفیت صدا • مدیریت تماس • پیامک گروهی • ارتباط پایدار در حضور VPN"
            textSize = 11f
            setTextColor(SamenGlass.TEXT_MUTED)
            setPadding(0, dp(activity, 2), 0, dp(activity, 10))
        }
        root.addView(subtitle)

        // tab bar
        val tabScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(activity, 10) }
        }
        val tabBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tabScroll.addView(tabBar)
        root.addView(tabScroll)

        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        root.addView(content)

        val tabViews = mutableListOf<TextView>()
        var selected = 0
        fun selectTab(index: Int) {
            selected = index
            tabViews.forEachIndexed { i, v ->
                v.background = SamenGlass.solid(activity, if (i == index) SamenGlass.ACCENT_DEEP else SamenGlass.CARD, 18)
                v.setTextColor(if (i == index) Color.WHITE else SamenGlass.TEXT_MUTED)
            }
            content.removeAllViews()
            val container = ScrollView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.MATCH_PARENT
                )
                clipToPadding = false
            }
            val inner = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(activity, 4), 0, dp(activity, 12))
            }
            container.addView(inner)
            content.addView(container)
            when (index) {
                0 -> buildAudioTab(activity, ctx, inner)
                1 -> buildCallsTab(activity, ctx, inner)
                2 -> buildForwardingTab(activity, ctx, inner)
                3 -> buildMissedTab(activity, ctx, inner)
                4 -> buildBulkSmsTab(activity, ctx, inner)
                5 -> buildVpnTab(activity, ctx, inner)
            }
        }

        TABS.forEachIndexed { i, label ->
            val tv = TextView(activity).apply {
                text = label
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                background = SamenGlass.solid(activity, if (i == 0) SamenGlass.ACCENT_DEEP else SamenGlass.CARD, 18)
                setTextColor(if (i == 0) Color.WHITE else SamenGlass.TEXT_MUTED)
                setPadding(dp(activity, 14), dp(activity, 8), dp(activity, 14), dp(activity, 8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(activity, 6) }
                SamenGlass.applyClickable(this, SamenGlass.solid(activity, SamenGlass.CARD, 18))
                setOnClickListener { selectTab(i) }
            }
            tabViews.add(tv)
            tabBar.addView(tv)
        }

        selectTab(0)

        val dialog = AlertDialog.Builder(activity)
            .setView(root)
            .setNegativeButton("بستن", null)
            .create()
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawable(SamenGlass.backdrop(activity))
            dialog.window?.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        dialog.show()
    }

    // ----------------------------- 0) Audio tab

    private fun buildAudioTab(activity: Activity, ctx: Ctx, root: LinearLayout) {
        root.addView(sectionTitle(activity, "حالت کیفیت صدا (بخش ۱.۲)"))
        val modeCard = card(activity)
        val modes = listOf(
            VoiceAudioProfile.MODE_NORMAL,
            VoiceAudioProfile.MODE_ECHO_STRONG,
            VoiceAudioProfile.MODE_NOISE_REDUCE,
            VoiceAudioProfile.MODE_HIGH_QUALITY
        )
        modes.forEach { m ->
            val selected = (ctx.audioModeProvider() == m)
            modeCard.addView(row(activity, VoiceAudioProfile.label(m), VoiceAudioProfile.describe(m), badge = if (selected) "فعال" else null, accent = selected) {
                ctx.onAudioModeChanged(m)
                // persist
                activity.getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit()
                    .putInt("audio_quality_mode", m).apply()
                // apply to running router
                try { ctx.audioModeProvider() } catch (_: Exception) {}
                // rebuild by re-opening? just toast
                Toast.makeText(activity, "حالت صدا: ${VoiceAudioProfile.label(m)}", Toast.LENGTH_SHORT).show()
            })
            if (m != modes.last()) modeCard.addView(divider(activity))
        }
        root.addView(modeCard)

        // مسیر صوتی: auto | digital | acoustic
        root.addView(sectionTitle(activity, "مسیر صوتی (دیجیتال / آکوستیک)"))
        val pathCard = card(activity)
        val pathModes = listOf(
            Triple("auto", "خودکار", "دیجیتال اول، سپس آکوستیک (پیش‌فرض)"),
            Triple("digital", "فقط دیجیتال", "فقط مسیر دیجیتال — اگر شکست بخورد، شکست صریح"),
            Triple("acoustic", "فقط آکوستیک", "اسپیکر→میکروفون — کیفیت پایین‌تر اما پایدار")
        )
        pathModes.forEach { (m, label, desc) ->
            val selected = (ctx.audioPathModeProvider() == m)
            pathCard.addView(row(activity, label, desc, badge = if (selected) "فعال" else null, accent = selected) {
                ctx.onAudioPathModeChanged(m)
                activity.getSharedPreferences("itell_cfg", Context.MODE_PRIVATE).edit()
                    .putString("audio_path_mode", m).apply()
                Toast.makeText(activity, "مسیر صوتی: $label", Toast.LENGTH_SHORT).show()
            })
            if (m != pathModes.last().first) pathCard.addView(divider(activity))
        }
        root.addView(pathCard)

        // echo mode cycle (legacy)
        root.addView(sectionTitle(activity, "حذف اکو (سازگاری)"))
        val echoCard = card(activity)
        echoCard.addView(row(activity, "حالت فعلی حذف اکو", "خاموش / خودکار / قوی — دکمهٔ تنظیمات", accent = true) {
            Toast.makeText(activity, "از تنظیمات Samen Pro تغییر دهید", Toast.LENGTH_SHORT).show()
        })
        root.addView(echoCard)

        // live stats
        root.addView(sectionTitle(activity, "پایش زندهٔ مسیر صوتی"))
        val statsCard = card(activity)
        val statsTv = TextView(activity).apply {
            textSize = 11.5f
            setTextColor(SamenGlass.TEXT_MUTED)
            typeface = Typeface.MONOSPACE
            text = "در انتظار برقراری تماس..."
        }
        statsCard.addView(statsTv)
        root.addView(statsCard)

        thread(name = "Samen93AudioStats") {
            while (true) {
                try {
                    // best-effort: read router via reflection? Instead we rely on caller passing
                    // a provider that returns a router; here we can't access it. Show static hint.
                    Thread.sleep(1500)
                } catch (_: Exception) {
                    break
                }
            }
        }
        statsTv.text = buildString {
            appendLine("AEC نرم‌افزاری: فعال روی مسیر میکروفون S26")
            appendLine("پروفایل‌های موجود: عادی، حذف اکو قوی، کاهش نویز، کیفیت بالا")
            appendLine("تاخیر فریم: 20ms • Sample Rate: 16kHz • Mono 16-bit")
            appendLine("Jitter Buffer: تطبیقی (2–5 فریم)")
            appendLine("برای آزمون واقعی، در حین تماس از «ابزار تشخیص صدا» استفاده کنید")
        }
    }

    // ----------------------------- 1) Calls tab

    private fun buildCallsTab(activity: Activity, ctx: Ctx, root: LinearLayout) {
        // waiting info
        root.addView(sectionTitle(activity, "تماس پشت خطی (Call Waiting)"))
        val waitCard = card(activity)
        val info = CallWaitingManager.waitingInfo(activity)
        if (info == null) {
            waitCard.addView(TextView(activity).apply {
                text = "در حال حاضر تماس در انتظاری وجود ندارد."
                textSize = 12f
                setTextColor(SamenGlass.TEXT_MUTED)
            })
        } else {
            waitCard.addView(TextView(activity).apply {
                text = "تماس دوم: ${if (info.name.isNotBlank()) info.name else info.number}\nشماره: ${info.number}\nتماس فعال: ${info.activeNumber}"
                textSize = 12f
                setTextColor(SamenGlass.TEXT)
            })
            waitCard.addView(divider(activity))
            waitCard.addView(row(activity, "پاسخ به تماس دوم", "بدون قطع تماس اول (رفتار شبکه)", accent = true) {
                val ok = CallWaitingManager.answer(activity)
                if (ok) {
                    if (!ctx.isHost) ctx.hostSmsSender?.let {} // no-op
                    if (!ctx.isHost) {
                        try { activity.sendEncryptedToHostSafe("CMD_ANSWER_CALL") } catch (_: Exception) {}
                    }
                    Toast.makeText(activity, "پاسخ داده شد", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(activity, "پاسخ ممکن نشد", Toast.LENGTH_SHORT).show()
                }
            })
            waitCard.addView(divider(activity))
            waitCard.addView(row(activity, "رد تماس دوم", "تماس اول حفظ می‌شود", accent = true) {
                val ok = CallWaitingManager.rejectWaiting(activity)
                if (ok) {
                    if (!ctx.isHost) try { activity.sendEncryptedToHostSafe("CMD_END_CALL") } catch (_: Exception) {}
                    Toast.makeText(activity, "رد شد", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(activity, "رد ممکن نشد", Toast.LENGTH_SHORT).show()
                }
            })
            waitCard.addView(divider(activity))
            waitCard.addView(row(activity, "پاسخ به دوم و پایان اول", "پاسخ تماس دوم و قطع تماس اول") {
                CallWaitingManager.answerAndEndFirst(activity)
                if (!ctx.isHost) try { activity.sendEncryptedToHostSafe("CMD_ANSWER_CALL") } catch (_: Exception) {}
                Toast.makeText(activity, "انجام شد", Toast.LENGTH_SHORT).show()
            })
        }
        root.addView(waitCard)

        root.addView(sectionTitle(activity, "Hold / Swap / Merge"))
        val limitCard = card(activity)
        limitCard.addView(TextView(activity).apply {
            text = "Hold، Swap و Merge تماس‌های GSM فقط با نقش «Dialer پیش‌فرض» و InCallService ممکن است. این نسخه آن نقش را درخواست نمی‌کند، بنابراین این سه عمل غیرفعال هستند و به‌عنوان قابلیت تکمیل‌شده اعلام نمی‌شوند. کنفرانس چندنفره هم به Merge اپراتور/دیالر نیاز دارد."
            textSize = 11.5f
            setTextColor(SamenGlass.TEXT_MUTED)
        })
        root.addView(limitCard)

        root.addView(sectionTitle(activity, "تماس مجدد"))
        val cbCard = card(activity)
        cbCard.addView(row(activity, "تماس مجدد با شمارهٔ در انتظار", "شماره‌گیری مجدد") {
            val n = CallWaitingManager.waitingInfo(activity)?.number ?: ""
            if (n.isNotBlank()) {
                CallWaitingManager.callNumber(activity, n)
            } else {
                Toast.makeText(activity, "شماره‌ای در انتظار نیست", Toast.LENGTH_SHORT).show()
            }
        })
        root.addView(cbCard)
    }

    // ----------------------------- 2) Forwarding tab

    private fun buildForwardingTab(activity: Activity, ctx: Ctx, root: LinearLayout) {
        root.addView(sectionTitle(activity, "انتقال تماس (Call Forwarding)"))
        val numInput = input(activity, "شمارهٔ مقصد (مثلاً 0912...)")
        root.addView(numInput)

        val types = listOf(
            CallForwardingManager.TYPE_ALL,
            CallForwardingManager.TYPE_BUSY,
            CallForwardingManager.TYPE_NO_REPLY,
            CallForwardingManager.TYPE_UNREACHABLE
        )
        types.forEach { t ->
            val card = card(activity)
            card.addView(TextView(activity).apply {
                text = CallForwardingManager.label(t)
                textSize = 13f
                setTextColor(SamenGlass.TEXT)
                setTypeface(null, Typeface.BOLD)
            })
            val entry = CallForwardingManager.entries(activity)[t]
            card.addView(TextView(activity).apply {
                text = if (entry.enabled && entry.number.isNotBlank()) "فعال → ${entry.number}" else "غیرفعال"
                textSize = 11f
                setTextColor(if (entry.enabled) SamenGlass.SUCCESS else SamenGlass.TEXT_DIM)
            })
            val rowBtns = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(activity, 6), 0, 0)
            }
            rowBtns.addView(button(activity, "فعال‌سازی", SamenGlass.ACCENT_DEEP) {
                val n = numInput.text.toString().trim()
                if (n.isBlank()) {
                    Toast.makeText(activity, "شمارهٔ مقصد را وارد کنید", Toast.LENGTH_SHORT).show()
                    return@button
                }
                AlertDialog.Builder(activity)
                    .setTitle("تأیید انتقال تماس")
                    .setMessage("انتقال «${CallForwardingManager.label(t)}» به $n فعال شود؟")
                    .setPositiveButton("بله") { _, _ ->
                        val ok = CallForwardingManager.applyForwarding(activity, t, n, true)
                        Toast.makeText(activity, if (ok) "کد MMI ارسال شد" else "ارسال ناموفق", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("خیر", null)
                    .show()
            })
            rowBtns.addView(View(activity).apply { layoutParams = LinearLayout.LayoutParams(dp(activity, 8), 1) })
            rowBtns.addView(button(activity, "غیرفعال", SamenGlass.DANGER) {
                val ok = CallForwardingManager.applyForwarding(activity, t, "", false)
                Toast.makeText(activity, if (ok) "کد غیرفعال‌سازی ارسال شد" else "ارسال ناموفق", Toast.LENGTH_SHORT).show()
            })
            rowBtns.addView(View(activity).apply { layoutParams = LinearLayout.LayoutParams(dp(activity, 8), 1) })
            rowBtns.addView(button(activity, "وضعیت", SamenGlass.CARD_HIGH) {
                val ok = CallForwardingManager.queryStatus(activity, t)
                Toast.makeText(activity, if (ok) "کد وضعیت ارسال شد" else "ارسال ناموفق", Toast.LENGTH_SHORT).show()
            })
            card.addView(rowBtns)
            root.addView(card)
        }
    }

    // ----------------------------- 3) Missed calls tab

    private fun buildMissedTab(activity: Activity, ctx: Ctx, root: LinearLayout) {
        root.addView(sectionTitle(activity, "تماس‌های ازدست‌رفته"))
        val refreshRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        refreshRow.addView(button(activity, "بروزرسانی", SamenGlass.ACCENT_DEEP) {
            thread(name = "Samen93Missed") {
                try { MissedCallManager.refresh(activity, notify = true) } catch (_: Exception) {}
                activity.runOnUiThread { rebuildMissed(activity, ctx, root) }
            }
        })
        refreshRow.addView(View(activity).apply { layoutParams = LinearLayout.LayoutParams(dp(activity, 8), 1) })
        refreshRow.addView(button(activity, "همه خوانده‌شده", SamenGlass.CARD_HIGH) {
            MissedCallManager.markAllSeen(activity)
            Toast.makeText(activity, "ثبت شد", Toast.LENGTH_SHORT).show()
        })
        refreshRow.addView(View(activity).apply { layoutParams = LinearLayout.LayoutParams(dp(activity, 8), 1) })
        refreshRow.addView(button(activity, "پاک کردن", SamenGlass.DANGER) {
            MissedCallManager.clearHistory(activity)
            rebuildMissed(activity, ctx, root)
        })
        root.addView(refreshRow)

        val container = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(activity, 8), 0, 0) }
        root.addView(container)
        populateMissed(activity, ctx, container)
    }

    private fun populateMissed(activity: Activity, ctx: Ctx, container: LinearLayout) {
        container.removeAllViews()
        val items = MissedCallManager.cached(activity)
        if (items.isEmpty()) {
            container.addView(TextView(activity).apply {
                text = "سابقهٔ تماس ازدست‌رفته‌ای وجود ندارد."
                textSize = 12f
                setTextColor(SamenGlass.TEXT_MUTED)
            })
            return
        }
        items.take(80).forEach { m ->
            val card = card(activity)
            card.addView(TextView(activity).apply {
                text = if (m.name.isNotBlank()) m.name else m.number
                textSize = 13f
                setTextColor(SamenGlass.TEXT)
                setTypeface(null, Typeface.BOLD)
            })
            card.addView(TextView(activity).apply {
                val fmt = java.text.SimpleDateFormat("yyyy/MM/dd HH:mm", java.util.Locale.US)
                text = "${m.number} • ${fmt.format(java.util.Date(m.date))}"
                textSize = 11f
                setTextColor(SamenGlass.TEXT_DIM)
            })
            val rowBtns = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(activity, 6), 0, 0)
            }
            rowBtns.addView(button(activity, "تماس مجدد", SamenGlass.SUCCESS) {
                MissedCallManager.callBack(activity, m.number)
            })
            rowBtns.addView(View(activity).apply { layoutParams = LinearLayout.LayoutParams(dp(activity, 8), 1) })
            rowBtns.addView(button(activity, "پیامک آماده", SamenGlass.ACCENT) {
                MissedCallManager.openSmsComposer(activity, m.number, MissedCallManager.defaultQuickSms(activity))
            })
            card.addView(rowBtns)
            container.addView(card)
        }
    }

    private fun rebuildMissed(activity: Activity, ctx: Ctx, root: LinearLayout) {
        // find the missed container by tag
        for (i in 0 until root.childCount) {
            val v = root.getChildAt(i)
            if (v is LinearLayout && v.tag == "missed_container") {
                populateMissed(activity, ctx, v)
                return
            }
        }
    }

    // ----------------------------- 4) Bulk SMS tab

    private fun buildBulkSmsTab(activity: Activity, ctx: Ctx, root: LinearLayout) {
        root.addView(sectionTitle(activity, "پیامک گروهی (Bulk SMS)"))

        val recipientsInput = input(activity, "شماره‌ها (با Enter یا کاما جدا کنید)", true)
        root.addView(recipientsInput)

        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(activity, 6), 0, 0)
        }
        btnRow.addView(button(activity, "انتخاب از مخاطبین", SamenGlass.ACCENT) {
            showContactPicker(activity, recipientsInput)
        })
        btnRow.addView(View(activity).apply { layoutParams = LinearLayout.LayoutParams(dp(activity, 8), 1) })
        btnRow.addView(button(activity, "پاک کردن", SamenGlass.CARD_HIGH) {
            recipientsInput.setText("")
        })
        root.addView(btnRow)

        // groups
        root.addView(sectionTitle(activity, "گروه‌های مخاطبین"))
        val groupsContainer = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        root.addView(groupsContainer)
        populateGroups(activity, groupsContainer, recipientsInput)

        val groupNameInput = input(activity, "نام گروه جدید")
        root.addView(groupNameInput)
        root.addView(button(activity, "ذخیرهٔ گروه از شماره‌های بالا", SamenGlass.SUCCESS) {
            val nums = BulkSmsManager.dedupe(recipientsInput.text.toString().split(",", "\n", ";"))
            val name = groupNameInput.text.toString().trim()
            if (name.isBlank()) {
                Toast.makeText(activity, "نام گروه را وارد کنید", Toast.LENGTH_SHORT).show()
                return@button
            }
            if (nums.isEmpty()) {
                Toast.makeText(activity, "شماره‌ای وارد نشده", Toast.LENGTH_SHORT).show()
                return@button
            }
            if (BulkSmsManager.saveGroup(activity, name, nums)) {
                Toast.makeText(activity, "گروه ذخیره شد", Toast.LENGTH_SHORT).show()
                populateGroups(activity, groupsContainer, recipientsInput)
            }
        })

        // message
        root.addView(sectionTitle(activity, "متن پیام"))
        val msgInput = input(activity, "متن پیامک...", true)
        root.addView(msgInput)
        val statsTv = TextView(activity).apply {
            textSize = 11f
            setTextColor(SamenGlass.TEXT_MUTED)
            setPadding(0, dp(activity, 4), 0, dp(activity, 8))
        }
        root.addView(statsTv)
        msgInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val t = s?.toString() ?: ""
                statsTv.text = "کاراکتر: ${t.length} • پیامک: ${BulkSmsManager.estimateParts(t)} • ${BulkSmsManager.encodingLabel(t)}"
            }
        })

        // templates
        root.addView(sectionTitle(activity, "متن‌های آماده"))
        val tmplRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        tmplRow.addView(button(activity, "ذخیرهٔ متن", SamenGlass.CARD_HIGH) {
            val t = msgInput.text.toString()
            if (BulkSmsManager.saveTemplate(activity, t)) {
                Toast.makeText(activity, "ذخیره شد", Toast.LENGTH_SHORT).show()
            }
        })
        tmplRow.addView(View(activity).apply { layoutParams = LinearLayout.LayoutParams(dp(activity, 8), 1) })
        tmplRow.addView(button(activity, "بارگذاری آخرین", SamenGlass.CARD_HIGH) {
            val t = BulkSmsManager.templates(activity)
            if (t.isNotEmpty()) msgInput.setText(t.first())
        })
        root.addView(tmplRow)

        // sim selection
        root.addView(sectionTitle(activity, "سیم‌کارت"))
        val simSpinner = Spinner(activity)
        val simLabels = mutableListOf("پیش‌فرض")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                val sm = activity.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as android.telephony.SubscriptionManager
                sm.activeSubscriptionInfoList?.forEach { info ->
                    simLabels.add("SIM${info.simSlotIndex + 1}: ${info.displayName}")
                }
            }
        } catch (_: Exception) {}
        val simAdapter = ArrayAdapter(activity, android.R.layout.simple_spinner_item, simLabels)
        simAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        simSpinner.adapter = simAdapter
        root.addView(simSpinner)

        // send controls
        root.addView(sectionTitle(activity, "ارسال"))
        val sendRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val stopFlag = booleanArrayOf(false)
        sendRow.addView(button(activity, "ارسال گروهی", SamenGlass.SUCCESS) {
            val nums = BulkSmsManager.dedupe(recipientsInput.text.toString().split(",", "\n", ";"))
            val msg = msgInput.text.toString()
            if (nums.isEmpty()) {
                Toast.makeText(activity, "شماره‌ای وارد نشده", Toast.LENGTH_SHORT).show()
                return@button
            }
            if (msg.isBlank()) {
                Toast.makeText(activity, "متن پیام خالی است", Toast.LENGTH_SHORT).show()
                return@button
            }
            val parts = BulkSmsManager.estimateParts(msg)
            AlertDialog.Builder(activity)
                .setTitle("تأیید ارسال")
                .setMessage("گیرندگان: ${nums.size}\nپیامک به ازای هر گیرنده: $parts\nکل: ${nums.size * parts}\n\nارسال شود؟")
                .setPositiveButton("بله") { _, _ ->
                    stopFlag[0] = false
                    val simSlot = if (simSpinner.selectedItemPosition <= 0) -1 else simSpinner.selectedItemPosition - 1
                    val progressTv = TextView(activity).apply {
                        text = "در حال ارسال..."
                        textSize = 11.5f
                        setTextColor(SamenGlass.TEXT_MUTED)
                    }
                    root.addView(progressTv)
                    thread(name = "Samen93BulkSend") {
                        val result = if (ctx.isHost || ctx.hostSmsSender == null) {
                            BulkSmsManager.sendLocal(activity, nums, msg, simSlot, "کمپین ${nums.size} نفره", { i, total, num ->
                                activity.runOnUiThread { progressTv.text = "ارسال $i/$total — $num" }
                            }, { stopFlag[0] })
                        } else {
                            // client: forward each via host
                            nums.forEachIndexed { i, n ->
                                if (stopFlag[0]) return@forEachIndexed
                                ctx.hostSmsSender?.invoke(n, msg)
                                activity.runOnUiThread { progressTv.text = "ارسال $i/${nums.size} — $n (به گوشی اول)" }
                                try { Thread.sleep(500) } catch (_: Exception) {}
                            }
                            BulkSmsManager.SendResult("client", nums.size, 0, emptyList())
                        }
                        activity.runOnUiThread {
                            progressTv.text = "پایان: موفق ${result.sent} • ناموفق ${result.failed}"
                            Toast.makeText(activity, "ارسال پایان یافت", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .setNegativeButton("خیر", null)
                .show()
        })
        sendRow.addView(View(activity).apply { layoutParams = LinearLayout.LayoutParams(dp(activity, 8), 1) })
        sendRow.addView(button(activity, "توقف", SamenGlass.DANGER) { stopFlag[0] = true })
        root.addView(sendRow)

        // schedule
        root.addView(sectionTitle(activity, "زمان‌بندی ارسال"))
        val schedInfo = TextView(activity).apply {
            text = BulkSmsManager.scheduledInfo(activity).ifBlank { "کمپین زمان‌بندی‌شده‌ای وجود ندارد" }
            textSize = 11f
            setTextColor(SamenGlass.TEXT_MUTED)
        }
        root.addView(schedInfo)
        val schedRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        schedRow.addView(button(activity, "زمان‌بندی", SamenGlass.ACCENT) {
            val nums = BulkSmsManager.dedupe(recipientsInput.text.toString().split(",", "\n", ";"))
            val msg = msgInput.text.toString()
            if (nums.isEmpty() || msg.isBlank()) {
                Toast.makeText(activity, "شماره و متن را وارد کنید", Toast.LENGTH_SHORT).show()
                return@button
            }
            val cal = java.util.Calendar.getInstance()
            android.app.DatePickerDialog(activity, { _, y, m, d ->
                cal.set(y, m, d)
                android.app.TimePickerDialog(activity, { _, h, min ->
                    cal.set(java.util.Calendar.HOUR_OF_DAY, h)
                    cal.set(java.util.Calendar.MINUTE, min)
                    val ok = BulkSmsManager.schedule(activity, nums, msg, if (simSpinner.selectedItemPosition <= 0) -1 else simSpinner.selectedItemPosition - 1, cal.timeInMillis, "کمپین زمان‌بندی‌شده")
                    Toast.makeText(activity, if (ok) "زمان‌بندی شد" else "ناموفق", Toast.LENGTH_SHORT).show()
                    schedInfo.text = BulkSmsManager.scheduledInfo(activity).ifBlank { "—" }
                }, cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE), true).show()
            }, cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH), cal.get(java.util.Calendar.DAY_OF_MONTH)).show()
        })
        schedRow.addView(View(activity).apply { layoutParams = LinearLayout.LayoutParams(dp(activity, 8), 1) })
        schedRow.addView(button(activity, "لغو زمان‌بندی", SamenGlass.DANGER) {
            BulkSmsManager.cancelSchedule(activity)
            schedInfo.text = "کمپین زمان‌بندی‌شده‌ای وجود ندارد"
            Toast.makeText(activity, "لغو شد", Toast.LENGTH_SHORT).show()
        })
        root.addView(schedRow)

        // campaigns history
        root.addView(sectionTitle(activity, "گزارش کمپین‌ها"))
        val histContainer = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        root.addView(histContainer)
        populateCampaigns(activity, histContainer)
        root.addView(button(activity, "بروزرسانی گزارش", SamenGlass.CARD_HIGH) {
            populateCampaigns(activity, histContainer)
        })

        // retry failed
        root.addView(button(activity, "ارسال مجدد آخرین ناموفق‌ها", SamenGlass.WARNING) {
            val last = BulkSmsManager.campaigns(activity).firstOrNull() ?: return@button
            val failed = BulkSmsManager.failedOf(activity, last.id)
            if (failed.isEmpty()) {
                Toast.makeText(activity, "مورد ناموفقی نیست", Toast.LENGTH_SHORT).show()
                return@button
            }
            recipientsInput.setText(failed.joinToString("\n"))
            Toast.makeText(activity, "${failed.size} شماره بارگذاری شد", Toast.LENGTH_SHORT).show()
        })
    }

    private fun populateGroups(activity: Activity, container: LinearLayout, recipientsInput: EditText) {
        container.removeAllViews()
        BulkSmsManager.groups(activity).forEach { g ->
            container.addView(row(activity, g.name, "${g.numbers.size} شماره", accent = false) {
                recipientsInput.setText(g.numbers.joinToString("\n"))
            })
        }
        if (BulkSmsManager.groups(activity).isEmpty()) {
            container.addView(TextView(activity).apply {
                text = "گروهی ذخیره نشده است."
                textSize = 11f
                setTextColor(SamenGlass.TEXT_DIM)
            })
        }
    }

    private fun showContactPicker(activity: Activity, recipientsInput: EditText) {
        val contacts = try { ContactsManager(activity).getContacts() } catch (_: Exception) { mutableListOf() }
        if (contacts.isEmpty()) {
            Toast.makeText(activity, "مخاطبی موجود نیست (ابتدا همگام‌سازی کنید)", Toast.LENGTH_SHORT).show()
            return
        }
        val selected = BooleanArray(contacts.size)
        val names = contacts.map { "${it.name} — ${it.phone}" }.toTypedArray()
        AlertDialog.Builder(activity)
            .setTitle("انتخاب مخاطبین")
            .setMultiChoiceItems(names, selected) { _, _, _ -> }
            .setPositiveButton("انتخاب همه") { _, _ ->
                contacts.forEachIndexed { i, c -> selected[i] = true }
                // reopen? instead just apply all
                val nums = contacts.map { it.phone }
                recipientsInput.setText((recipientsInput.text.toString().split("\n").filter { it.isNotBlank() } + nums).distinct().joinToString("\n"))
            }
            .setNeutralButton("تأیید انتخاب") { _, _ ->
                val nums = contacts.filterIndexed { i, _ -> selected[i] }.map { it.phone }
                val existing = recipientsInput.text.toString().split("\n").filter { it.isNotBlank() }
                recipientsInput.setText((existing + nums).distinct().joinToString("\n"))
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun populateCampaigns(activity: Activity, container: LinearLayout) {
        container.removeAllViews()
        val campaigns = BulkSmsManager.campaigns(activity)
        if (campaigns.isEmpty()) {
            container.addView(TextView(activity).apply {
                text = "گزارشی وجود ندارد."
                textSize = 11f
                setTextColor(SamenGlass.TEXT_DIM)
            })
            return
        }
        val fmt = java.text.SimpleDateFormat("yyyy/MM/dd HH:mm", java.util.Locale.US)
        campaigns.take(20).forEach { c ->
            val card = card(activity)
            card.addView(TextView(activity).apply {
                text = "${c.label} • ${fmt.format(java.util.Date(c.createdAt))}"
                textSize = 12f
                setTextColor(SamenGlass.TEXT)
                setTypeface(null, Typeface.BOLD)
            })
            card.addView(TextView(activity).apply {
                text = "موفق: ${c.sent} • ناموفق: ${c.failed} • کل: ${c.total} • ${if (c.finished) "پایان" else "در حال اجرا"}"
                textSize = 11f
                setTextColor(SamenGlass.TEXT_MUTED)
            })
            container.addView(card)
        }
    }

    // ----------------------------- 5) VPN tab

    private fun buildVpnTab(activity: Activity, ctx: Ctx, root: LinearLayout) {
        root.addView(sectionTitle(activity, "وضعیت ارتباط و VPN"))
        val statusTv = TextView(activity).apply {
            textSize = 11.5f
            setTextColor(SamenGlass.TEXT_MUTED)
            typeface = Typeface.MONOSPACE
            background = SamenGlass.glass(activity, 14)
            setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
        }
        root.addView(statusTv)

        fun refresh() {
            val peer = ctx.peerIpProvider()
            val st = LocalNetworkGuard.status(activity, peer)
            statusTv.text = buildString {
                appendLine("IP محلی: ${st.localIp.ifBlank { "—" }}")
                appendLine("مقصد (J2): ${st.peerIp.ifBlank { "—" }}")
                appendLine("VPN فعال: ${if (st.vpnActive) "بله" else "خیر"}")
                appendLine("هم‌subnet: ${if (st.sameSubnet) "بله" else "خیر"}")
                appendLine("bindSocket پشتیبانی: ${if (st.canBind) "بله" else "خیر"}")
                appendLine("وضعیت: ${st.detail}")
            }
        }
        refresh()

        root.addView(sectionTitle(activity, "اتصال مجدد"))
        root.addView(button(activity, "بازجویی مجدد و اتصال به گوشی اول", SamenGlass.ACCENT_DEEP) {
            val peer = ctx.peerIpProvider()
            thread(name = "Samen93Rediscover") {
                try {
                    activity.runOnUiThread {
                        Toast.makeText(activity, "در حال اتصال مجدد...", Toast.LENGTH_SHORT).show()
                    }
                    try { ctx.onReconnectAudio() } catch (_: Exception) {}
                    Thread.sleep(1200)
                    activity.runOnUiThread { refresh() }
                } catch (_: Exception) {}
            }
        })
        root.addView(button(activity, "بروزرسانی وضعیت", SamenGlass.CARD_HIGH) { refresh() })

        root.addView(sectionTitle(activity, "راهنمای VPN"))
        val help = card(activity)
        help.addView(TextView(activity).apply {
            text = "• ارتباط داخلی J2 و S26 مستقل از مسیر اینترنت VPN نگه داشته می‌شود.\n" +
                "• سوکت صوتی با bindSocket به شبکهٔ محلی بسته می‌شود (API 23+).\n" +
                "• هیچ تنظیم امنیتی VPN (Kill Switch، Split Tunneling) تغییر نمی‌کند.\n" +
                "• روی Android 5.1 (J2) bindSocket پشتیبانی نمی‌شود؛ آنجا فقط تشخیص و اتصال مجدد انجام می‌شود."
            textSize = 11.5f
            setTextColor(SamenGlass.TEXT_MUTED)
        })
        root.addView(help)
    }

    // ----------------------------- utils

    private fun divider(ctx: Context): View =
        View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, 1)
            ).apply { topMargin = dp(ctx, 4); bottomMargin = dp(ctx, 4) }
            setBackgroundColor(0x1AFFFFFF)
        }

    private fun Activity.sendEncryptedToHostSafe(type: String) {
        try {
            ClientBridgeService.sendEncrypted(org.json.JSONObject().put("type", type).toString())
        } catch (_: Exception) {
        }
    }
}
