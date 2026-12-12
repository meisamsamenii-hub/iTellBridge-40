package com.bridge.itell

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Samen Pro 10.0 — "iOS 27" inspired design system.
 *
 * This is a pure Android re-creation of the modern iOS visual language:
 * deep black / ink surfaces, layered translucent glass, hairline borders,
 * soft blue accents, continuous corner radii and quiet motion.
 *
 * No iOS runtime is used or emulated. Everything here is framework drawing
 * (Canvas + drawables + view animations) so API 22 (Galaxy J2) renders the
 * same layout without blur, and API 31+ phones (S26 Ultra) get richer light
 * layers. Real Gaussian blur is not used on purpose: it is costly and drops
 * audio frames on low-end devices, so translucency + gradients simulate it.
 */
object IOS27 {

    // ---------- Dark palette (default) — SIGNATURE LIQUID GLASS ----------
    const val BG = 0xFF05070D.toInt()
    const val BG_NAVY = 0xFF0B1220.toInt()
    const val SURFACE = 0xFF101724.toInt()
    const val CARD = 0xFF161C28.toInt()
    const val CARD_HIGH = 0xFF252A35.toInt()
    const val GLASS_SURFACE = 0xFF252A35.toInt()
    const val STROKE = 0x1FFFFFFF
    const val STROKE_SOFT = 0x12FFFFFF

    const val ACCENT = 0xFF1677F9.toInt()
    const val ACCENT_DEEP = 0xFF0B57C2.toInt()
    const val ACCENT_SOFT = 0xFF6FA9FF.toInt()
    const val SUCCESS = 0xFF25D979.toInt()
    const val WARNING = 0xFFFFB547.toInt()
    const val DANGER = 0xFFFF5268.toInt()

    const val TEXT = 0xFFFFFFFF.toInt()
    const val TEXT_MUTED = 0xFF9299A8.toInt()
    const val TEXT_DIM = 0xFF646C7C.toInt()

    // ---------- Light palette ----------
    const val L_BG = 0xFFF2F3F7.toInt()
    const val L_SURFACE = 0xFFFFFFFF.toInt()
    const val L_CARD = 0xFFFFFFFF.toInt()
    const val L_CARD_HIGH = 0xFFF5F6FA.toInt()
    const val L_STROKE = 0x14000000
    const val L_TEXT = 0xFF0B0D12.toInt()
    const val L_TEXT_MUTED = 0xFF5F6672.toInt()
    const val L_TEXT_DIM = 0xFF9AA0AB.toInt()

    // ---------- Design tokens (One UI 9 style) ----------
    const val RADIUS_KEY = 20
    const val RADIUS_CARD = 16
    const val RADIUS_SHEET = 24
    const val TEXT_TITLE = 17f
    const val TEXT_BODY = 14f
    const val TEXT_CAPTION = 12.5f
    const val TEXT_LABEL = 11f

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun isDark(context: Context): Boolean = ThemeManager.isDark(context)

    fun text(context: Context): Int = if (isDark(context)) TEXT else L_TEXT
    fun muted(context: Context): Int = if (isDark(context)) TEXT_MUTED else L_TEXT_MUTED
    fun dim(context: Context): Int = if (isDark(context)) TEXT_DIM else L_TEXT_DIM
    fun accent(context: Context): Int = ACCENT
    fun success(context: Context): Int = if (isDark(context)) SUCCESS else 0xFF0E9F4F.toInt()
    fun danger(context: Context): Int = if (isDark(context)) DANGER else 0xFFE5342A.toInt()
    fun warning(context: Context): Int = if (isDark(context)) WARNING else 0xFFB26A00.toInt()
    fun stroke(context: Context): Int = if (isDark(context)) STROKE else L_STROKE
    fun strokeSoft(context: Context): Int = if (isDark(context)) STROKE_SOFT else 0x0D000000

    // ---------- Typography ----------
    private val SANS = "sans-serif"
    private val SANS_MEDIUM = "sans-serif-medium"

    fun fontTitle(): Typeface = Typeface.create(SANS_MEDIUM, Typeface.NORMAL)
    fun fontBody(): Typeface = Typeface.create(SANS, Typeface.NORMAL)
    fun fontRounded(): Typeface = Typeface.create("sans-serif", Typeface.NORMAL)

    fun label(context: Context, text: String, sizeSp: Float = 12f, color: Int = dim(context)): TextView =
        TextView(context).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            letterSpacing = 0.06f
            typeface = fontBody()
            setPadding(dp(context, 2), 0, dp(context, 2), dp(context, 8))
        }

    fun title(context: Context, text: String, sizeSp: Float = 26f): TextView =
        TextView(context).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(IOS27.text(context))
            typeface = fontTitle()
            letterSpacing = -0.01f
        }

    // ---------- Backdrop ----------
    /** Layered ink gradient with two very soft aurora glows. */
    fun backdrop(context: Context): Drawable = Backdrop(context)

    class Backdrop(private val context: Context) : Drawable() {
        private val base = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
        private var lw = -1
        private var lh = -1
        private var dark = true

        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return
            val nowDark = isDark(context)
            if (w.toInt() != lw || h.toInt() != lh || nowDark != dark) {
                lw = w.toInt(); lh = h.toInt(); dark = nowDark
                if (nowDark) {
                    base.shader = LinearGradient(
                        0f, 0f, w * 0.35f, h,
                        intArrayOf(0xFF0B1220.toInt(), 0xFF05070D.toInt(), 0xFF070C16.toInt()),
                        floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
                    )
                    glow.shader = RadialGradient(
                        w * 0.92f, h * 0.02f, w * 1.05f,
                        intArrayOf(0x331677F9, 0x0005070D), null, Shader.TileMode.CLAMP
                    )
                } else {
                    base.shader = LinearGradient(
                        0f, 0f, w * 0.35f, h,
                        intArrayOf(0xFFF7F8FB.toInt(), 0xFFF1F2F6.toInt(), 0xFFECEFF5.toInt()),
                        floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
                    )
                    glow.shader = RadialGradient(
                        w * 0.95f, 0f, w,
                        intArrayOf(0x331677F9, 0x00FFFFFF), null, Shader.TileMode.CLAMP
                    )
                }
            }
            canvas.drawRect(bounds, base)
            canvas.drawRect(bounds, glow)
            if (dark) {
                glow.shader = RadialGradient(
                    w * 0.02f, h * 0.95f, w * 0.8f,
                    intArrayOf(0x1A25D979, 0x0005070D), null, Shader.TileMode.CLAMP
                )
            } else {
                glow.shader = RadialGradient(
                    w * 0.02f, h * 0.95f, w * 0.8f,
                    intArrayOf(0x140066D6, 0x00FFFFFF), null, Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(bounds, glow)
        }

        override fun setAlpha(alpha: Int) { base.alpha = alpha; glow.alpha = alpha }
        override fun setColorFilter(cf: android.graphics.ColorFilter?) { base.colorFilter = cf; glow.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
    }

    // ---------- Materials ----------
    /** Translucent charcoal glass card. */
    fun glass(
        context: Context,
        radiusDp: Int = 26,
        topAlpha: Int = 0x1FFFFFFF,
        bottomAlpha: Int = 0x0DFFFFFF,
        strokeAlpha: Int = 0x1FFFFFFF
    ): GradientDrawable {
        val dark = isDark(context)
        if (!dark) {
            return GradientDrawable().apply {
                setColor(L_CARD)
                cornerRadius = dp(context, radiusDp).toFloat()
                setStroke(maxOf(1, dp(context, 1)), L_STROKE)
            }
        }
        return GradientDrawable().apply {
            gradientType = GradientDrawable.LINEAR_GRADIENT
            orientation = GradientDrawable.Orientation.TOP_BOTTOM
            colors = intArrayOf(topAlpha, bottomAlpha)
            cornerRadius = dp(context, radiusDp).toFloat()
            setStroke(maxOf(1, dp(context, 1)), strokeAlpha)
        }
    }

    /** Denser floating panel: navigation bar, sheets, mini call bar. */
    fun glassPanel(context: Context, radiusDp: Int = 30): GradientDrawable {
        if (!isDark(context)) {
            return GradientDrawable().apply {
                setColor(0xFFFFFFFF.toInt())
                cornerRadius = dp(context, radiusDp).toFloat()
                setStroke(maxOf(1, dp(context, 1)), 0x14000000)
            }
        }
        return GradientDrawable().apply {
            gradientType = GradientDrawable.LINEAR_GRADIENT
            orientation = GradientDrawable.Orientation.TOP_BOTTOM
            colors = intArrayOf(0xF2141822.toInt(), 0xF20A0D14.toInt())
            cornerRadius = dp(context, radiusDp).toFloat()
            setStroke(maxOf(1, dp(context, 1)), 0x26FFFFFF)
        }
    }

    fun sheet(context: Context): GradientDrawable = glassPanel(context, 34)

    fun fill(context: Context, radiusDp: Int = 18): GradientDrawable = GradientDrawable().apply {
        gradientType = GradientDrawable.LINEAR_GRADIENT
        orientation = GradientDrawable.Orientation.TOP_BOTTOM
        colors = intArrayOf(0xFF3FA0FF.toInt(), ACCENT_DEEP)
        cornerRadius = dp(context, radiusDp).toFloat()
    }

    fun successFill(context: Context, radiusDp: Int = 18): GradientDrawable = GradientDrawable().apply {
        gradientType = GradientDrawable.LINEAR_GRADIENT
        orientation = GradientDrawable.Orientation.TOP_BOTTOM
        colors = intArrayOf(0xFF5BE077.toInt(), 0xFF1FB44A.toInt())
        cornerRadius = dp(context, radiusDp).toFloat()
    }

    fun dangerFill(context: Context, radiusDp: Int = 18): GradientDrawable = GradientDrawable().apply {
        gradientType = GradientDrawable.LINEAR_GRADIENT
        orientation = GradientDrawable.Orientation.TOP_BOTTOM
        colors = intArrayOf(0xFFFF6B60.toInt(), 0xFFD9342B.toInt())
        cornerRadius = dp(context, radiusDp).toFloat()
    }

    fun tinted(context: Context, color: Int, radiusDp: Int = 18, alpha: Int = 0x24): GradientDrawable =
        GradientDrawable().apply {
            setColor(Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color)))
            cornerRadius = dp(context, radiusDp).toFloat()
            setStroke(maxOf(1, dp(context, 1)), Color.argb(minOf(0x66, alpha + 0x22), Color.red(color), Color.green(color), Color.blue(color)))
        }

    fun solid(context: Context, color: Int, radiusDp: Int = 18, strokeAlpha: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(context, radiusDp).toFloat()
            if (strokeAlpha != 0) setStroke(maxOf(1, dp(context, 1)), strokeAlpha)
        }

    fun ring(context: Context, color: Int, widthDp: Int = 2): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.TRANSPARENT)
        setStroke(dp(context, widthDp), color)
    }

    fun circle(context: Context, color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    fun hairline(context: Context): View = View(context).apply {
        setBackgroundColor(if (isDark(context)) 0x14FFFFFF else 0x0F000000)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 1
        ).apply { setMargins(dp(context, 18), 0, dp(context, 18), 0) }
    }

    fun withRipple(background: Drawable, rippleColor: Int = 0x26FFFFFF): Drawable =
        RippleDrawable(ColorStateList.valueOf(rippleColor), background, null)

    fun clickable(view: View, background: Drawable) {
        view.background = withRipple(background)
        view.isClickable = true
        view.isFocusable = true
    }

    // ---------- Motion ----------
    /** 1 = standard motion, 0 = low power (J2 friendly). */
    const val MOTION_STANDARD = 1
    const val MOTION_LOW = 0
    const val MOTION_PREF = "samen_motion"

    fun motionMode(context: Context): Int =
        context.getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
            .getInt(MOTION_PREF, MOTION_STANDARD)

    fun motionEnabled(context: Context): Boolean = motionMode(context) != MOTION_LOW

    fun setMotionMode(context: Context, mode: Int) {
        context.getSharedPreferences("itell_cfg", Context.MODE_PRIVATE)
            .edit().putInt(MOTION_PREF, mode).apply()
    }

    /** Light spring-like press feedback. No allocation after the first touch. */
    fun press(view: View) {
        if (!motionEnabled(view.context)) return
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.965f).scaleY(0.965f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
            }
            false
        }
    }

    fun appear(view: View, delayMs: Long = 0L) {
        if (!motionEnabled(view.context)) {
            view.alpha = 1f
            view.translationY = 0f
            return
        }
        view.alpha = 0f
        view.translationY = dp(view.context, 14).toFloat()
        view.animate().alpha(1f).translationY(0f).setStartDelay(delayMs).setDuration(240).start()
    }

    /** Slow breathing ring used on incoming / outgoing call avatars. */
    fun pulse(view: View) {
        if (!motionEnabled(view.context)) return
        view.animate().cancel()
        view.animate().scaleX(1.06f).scaleY(1.06f).setDuration(1100).withEndAction {
            view.animate().scaleX(1f).scaleY(1f).setDuration(1100).withEndAction {
                if (view.isAttachedToWindow) pulse(view)
            }.start()
        }.start()
    }

    fun stopPulse(view: View) {
        try {
            view.animate().cancel()
            view.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
        } catch (_: Exception) {
        }
    }

    // ---------- Avatar ----------
    private val AVATAR_GRADIENTS = arrayOf(
        intArrayOf(0xFF3FA0FF.toInt(), 0xFF0A5BD6.toInt()),
        intArrayOf(0xFF7C6BFF.toInt(), 0xFF4A3AD6.toInt()),
        intArrayOf(0xFF34D399.toInt(), 0xFF0E9F6E.toInt()),
        intArrayOf(0xFFFF9F6B.toInt(), 0xFFD9532B.toInt()),
        intArrayOf(0xFF64D2FF.toInt(), 0xFF0A84FF.toInt()),
        intArrayOf(0xFFFF7AB6.toInt(), 0xFFD6337E.toInt())
    )

    fun avatarSeed(key: String): Int {
        var h = 7
        for (ch in key) h = (h * 31 + ch.code) and 0x7FFFFFFF
        return h
    }

    fun avatarColors(key: String): IntArray = AVATAR_GRADIENTS[avatarSeed(key) % AVATAR_GRADIENTS.size]

    fun initial(name: String, number: String): String {
        val n = name.trim()
        if (n.isNotEmpty() && n != number.trim()) return n.take(1)
        val digits = number.filter { it.isDigit() }
        return if (digits.isNotEmpty()) digits.takeLast(2) else "؟"
    }

    /**
     * Circular avatar with a soft two-stop gradient. Returns a FrameLayout so
     * callers can swap the placeholder for a contact photo later without layout
     * changes.
     */
    fun avatar(context: Context, name: String, number: String, sizeDp: Int = 52): FrameLayout {
        val key = if (name.isNotBlank() && name != number) name else number
        val colors = avatarColors(key)
        val holder = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, sizeDp), dp(context, sizeDp))
        }
        val circle = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            gradientType = GradientDrawable.LINEAR_GRADIENT
            orientation = GradientDrawable.Orientation.TL_BR
            this.colors = colors
        }
        holder.background = circle
        holder.addView(TextView(context).apply {
            text = initial(name, number)
            textSize = sizeDp * 0.36f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            typeface = fontTitle()
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        })
        return holder
    }

    // ---------- Icons ----------
    enum class Icon { DASHBOARD, CALLS, DIALER, SMS, CONTACTS, MORE, PHONE, PHONE_DOWN, BACKSPACE, SEARCH, MIC, SPEAKER, BLUETOOTH, CHEVRON, PLUS, CHECK, KEYPAD, WIFI, BATTERY }

    class IconView(context: Context, private val kind: Icon, sizeDp: Int = 22, color: Int = TEXT) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            this.color = color
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            this.color = color
        }
        var iconColor: Int
            get() = paint.color
            set(value) { paint.color = value; fillPaint.color = value; invalidate() }

        init {
            layoutParams = LinearLayout.LayoutParams(
                dp(context, sizeDp), dp(context, sizeDp)
            )
        }

        override fun onDraw(canvas: Canvas) {
            val s = minOf(width, height).toFloat()
            val pad = s * 0.16f
            val w = s - pad * 2
            paint.strokeWidth = s * 0.075f
            val x = pad
            val y = pad
            when (kind) {
                Icon.DASHBOARD -> {
                    val g = w / 2 - s * 0.04f
                    canvas.drawRoundRect(x, y, x + g, y + g, s * 0.09f, s * 0.09f, paint)
                    canvas.drawRoundRect(x + g + s * 0.09f, y, x + w, y + g, s * 0.09f, s * 0.09f, paint)
                    canvas.drawRoundRect(x, y + g + s * 0.09f, x + g, y + w, s * 0.09f, s * 0.09f, paint)
                    canvas.drawRoundRect(x + g + s * 0.09f, y + g + s * 0.09f, x + w, y + w, s * 0.09f, s * 0.09f, paint)
                }
                Icon.CALLS, Icon.PHONE -> {
                    val p = Path()
                    p.moveTo(x + w * 0.18f, y + w * 0.10f)
                    p.cubicTo(x + w * 0.06f, y + w * 0.28f, x + w * 0.30f, y + w * 0.62f, x + w * 0.58f, y + w * 0.80f)
                    p.cubicTo(x + w * 0.78f, y + w * 0.92f, x + w * 0.92f, y + w * 0.90f, x + w * 0.94f, y + w * 0.70f)
                    p.lineTo(x + w * 0.66f, y + w * 0.60f)
                    p.lineTo(x + w * 0.54f, y + w * 0.70f)
                    p.cubicTo(x + w * 0.42f, y + w * 0.62f, x + w * 0.34f, y + w * 0.52f, x + w * 0.28f, y + w * 0.38f)
                    p.lineTo(x + w * 0.40f, y + w * 0.28f)
                    p.lineTo(x + w * 0.30f, y + w * 0.02f)
                    p.cubicTo(x + w * 0.16f, y + w * 0.00f, x + w * 0.22f, y + w * 0.02f, x + w * 0.18f, y + w * 0.10f)
                    canvas.drawPath(p, fillPaint)
                }
                Icon.PHONE_DOWN -> {
                    val p = Path()
                    p.moveTo(x, y + w * 0.30f)
                    p.cubicTo(x + w * 0.30f, y + w * 0.10f, x + w * 0.70f, y + w * 0.10f, x + w, y + w * 0.30f)
                    p.lineTo(x + w * 0.86f, y + w * 0.48f)
                    p.cubicTo(x + w * 0.72f, y + w * 0.38f, x + w * 0.58f, y + w * 0.33f, x + w * 0.50f, y + w * 0.33f)
                    p.cubicTo(x + w * 0.42f, y + w * 0.33f, x + w * 0.28f, y + w * 0.38f, x + w * 0.14f, y + w * 0.48f)
                    p.close()
                    canvas.drawPath(p, fillPaint)
                }
                Icon.DIALER -> {
                    val r = s * 0.085f
                    for (row in 0..3) {
                        for (col in 0..2) {
                            canvas.drawCircle(x + col * (w / 2.4f) + r, y + row * (w / 2.7f) + r, r, fillPaint)
                        }
                    }
                }
                Icon.SMS -> {
                    val rect = android.graphics.RectF(x, y + w * 0.08f, x + w, y + w * 0.76f)
                    canvas.drawRoundRect(rect, s * 0.22f, s * 0.22f, paint)
                    val tail = Path()
                    tail.moveTo(x + w * 0.26f, y + w * 0.72f)
                    tail.lineTo(x + w * 0.22f, y + w * 0.96f)
                    tail.lineTo(x + w * 0.48f, y + w * 0.76f)
                    canvas.drawPath(tail, fillPaint)
                }
                Icon.CONTACTS -> {
                    canvas.drawCircle(x + w * 0.5f, y + w * 0.30f, w * 0.19f, paint)
                    val p = Path()
                    p.moveTo(x + w * 0.14f, y + w * 0.92f)
                    p.cubicTo(x + w * 0.18f, y + w * 0.60f, x + w * 0.82f, y + w * 0.60f, x + w * 0.86f, y + w * 0.92f)
                    canvas.drawPath(p, paint)
                }
                Icon.MORE -> {
                    for (i in 0..2) canvas.drawCircle(x + w * (0.16f + i * 0.34f), y + w * 0.5f, s * 0.06f, fillPaint)
                }
                Icon.BACKSPACE -> {
                    val p = Path()
                    p.moveTo(x + w * 0.34f, y + w * 0.18f)
                    p.lineTo(x + w * 0.94f, y + w * 0.18f)
                    p.lineTo(x + w * 0.94f, y + w * 0.82f)
                    p.lineTo(x + w * 0.34f, y + w * 0.82f)
                    p.lineTo(x + w * 0.02f, y + w * 0.5f)
                    p.close()
                    canvas.drawPath(p, paint)
                    canvas.drawLine(x + w * 0.48f, y + w * 0.36f, x + w * 0.78f, y + w * 0.64f, paint)
                    canvas.drawLine(x + w * 0.78f, y + w * 0.36f, x + w * 0.48f, y + w * 0.64f, paint)
                }
                Icon.SEARCH -> {
                    canvas.drawCircle(x + w * 0.42f, y + w * 0.42f, w * 0.30f, paint)
                    canvas.drawLine(x + w * 0.64f, y + w * 0.64f, x + w * 0.96f, y + w * 0.96f, paint)
                }
                Icon.MIC -> {
                    canvas.drawRoundRect(android.graphics.RectF(x + w * 0.34f, y + w * 0.04f, x + w * 0.66f, y + w * 0.58f), w * 0.16f, w * 0.16f, paint)
                    val p = Path()
                    p.moveTo(x + w * 0.16f, y + w * 0.42f)
                    p.cubicTo(x + w * 0.16f, y + w * 0.86f, x + w * 0.84f, y + w * 0.86f, x + w * 0.84f, y + w * 0.42f)
                    canvas.drawPath(p, paint)
                    canvas.drawLine(x + w * 0.5f, y + w * 0.74f, x + w * 0.5f, y + w * 0.96f, paint)
                }
                Icon.SPEAKER -> {
                    val p = Path()
                    p.moveTo(x, y + w * 0.34f)
                    p.lineTo(x + w * 0.24f, y + w * 0.34f)
                    p.lineTo(x + w * 0.52f, y + w * 0.06f)
                    p.lineTo(x + w * 0.52f, y + w * 0.94f)
                    p.lineTo(x + w * 0.24f, y + w * 0.66f)
                    p.lineTo(x, y + w * 0.66f)
                    p.close()
                    canvas.drawPath(p, fillPaint)
                    canvas.drawArc(x + w * 0.46f, y + w * 0.22f, w * 0.72f, w * 0.56f, -50f, 100f, false, paint)
                }
                Icon.BLUETOOTH -> {
                    val p = Path()
                    p.moveTo(x + w * 0.5f, y)
                    p.lineTo(x + w * 0.5f, y + w)
                    p.moveTo(x + w * 0.5f, y)
                    p.lineTo(x + w * 0.82f, y + w * 0.26f)
                    p.lineTo(x + w * 0.18f, y + w * 0.74f)
                    p.moveTo(x + w * 0.5f, y + w)
                    p.lineTo(x + w * 0.82f, y + w * 0.74f)
                    p.lineTo(x + w * 0.18f, y + w * 0.26f)
                    canvas.drawPath(p, paint)
                }
                Icon.CHEVRON -> {
                    val p = Path()
                    p.moveTo(x + w * 0.34f, y + w * 0.16f)
                    p.lineTo(x + w * 0.68f, y + w * 0.5f)
                    p.lineTo(x + w * 0.34f, y + w * 0.84f)
                    canvas.drawPath(p, paint)
                }
                Icon.PLUS -> {
                    canvas.drawLine(x + w * 0.5f, y + w * 0.12f, x + w * 0.5f, y + w * 0.88f, paint)
                    canvas.drawLine(x + w * 0.12f, y + w * 0.5f, x + w * 0.88f, y + w * 0.5f, paint)
                }
                Icon.CHECK -> {
                    val p = Path()
                    p.moveTo(x + w * 0.12f, y + w * 0.54f)
                    p.lineTo(x + w * 0.40f, y + w * 0.82f)
                    p.lineTo(x + w * 0.90f, y + w * 0.18f)
                    canvas.drawPath(p, paint)
                }
                Icon.KEYPAD -> {
                    for (row in 0..2) for (col in 0..2)
                        canvas.drawCircle(x + col * (w / 2.2f) + w * 0.1f, y + row * (w / 2.2f) + w * 0.1f, s * 0.045f, fillPaint)
                }
                Icon.WIFI -> {
                    canvas.drawArc(x, y + w * 0.18f, w, w * 0.9f, -135f, 90f, false, paint)
                    canvas.drawArc(x + w * 0.18f, y + w * 0.36f, w * 0.64f, w * 0.6f, -135f, 90f, false, paint)
                    canvas.drawCircle(x + w * 0.5f, y + w * 0.80f, s * 0.05f, fillPaint)
                }
                Icon.BATTERY -> {
                    canvas.drawRoundRect(android.graphics.RectF(x, y + w * 0.3f, x + w * 0.86f, y + w * 0.7f), s * 0.06f, s * 0.06f, paint)
                    canvas.drawRoundRect(android.graphics.RectF(x + w * 0.88f, y + w * 0.42f, x + w, y + w * 0.58f), s * 0.03f, s * 0.03f, fillPaint)
                }
            }
        }
    }

    fun icon(context: Context, kind: Icon, sizeDp: Int = 22, color: Int = text(context)): IconView =
        IconView(context, kind, sizeDp, color)

    fun iconButton(context: Context, kind: Icon, sizeDp: Int = 22, tint: Int = text(context), bg: Drawable? = null): FrameLayout {
        val box = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 42), dp(context, 42))
            if (bg != null) background = withRipple(bg)
            isClickable = true
        }
        box.addView(icon(context, kind, sizeDp, tint).apply {
            layoutParams = FrameLayout.LayoutParams(dp(context, sizeDp), dp(context, sizeDp), Gravity.CENTER)
        })
        press(box)
        return box
    }

    /** iOS style pill button with optional icon. */
    fun pill(
        context: Context,
        label: String,
        bg: Drawable,
        fg: Int = Color.WHITE,
        iconKind: Icon? = null,
        onClick: () -> Unit
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = withRipple(bg, 0x33FFFFFF)
            setPadding(dp(context, 20), dp(context, 14), dp(context, 20), dp(context, 14))
            isClickable = true
            setOnClickListener { onClick() }
        }
        if (iconKind != null) {
            row.addView(icon(context, iconKind, 18, fg).apply {
                layoutParams = LinearLayout.LayoutParams(dp(context, 18), dp(context, 18)).apply { marginEnd = dp(context, 8) }
            })
        }
        row.addView(TextView(context).apply {
            text = label
            textSize = 15f
            setTextColor(fg)
            typeface = fontTitle()
            gravity = Gravity.CENTER
        })
        press(row)
        return row
    }

    /** Grouped settings card: rounded container with hairline dividers. */
    fun group(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = glass(context, 22)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(context, 18) }
    }
}
