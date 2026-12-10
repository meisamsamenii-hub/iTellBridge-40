package com.bridge.itell

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.View
import android.view.WindowManager

/**
 * Samen Pro 9.0 — "Midnight Glass" design language.
 *
 * Dark navy / black base with glass surfaces, electric blue accents and a soft
 * aurora backdrop. Everything here is plain Android framework drawing so the
 * exact same UI runs on the Android 5.1 Galaxy J2 (API 22) and on the S26 Ultra.
 */
object SamenGlass {

    // ---------- Palette (10.0 "iOS 27" system colors) ----------
    const val BG = IOS27.BG
    const val BG_NAVY = IOS27.BG_NAVY
    const val SURFACE = IOS27.SURFACE
    const val CARD = IOS27.CARD
    const val CARD_HIGH = IOS27.CARD_HIGH
    const val STROKE = IOS27.STROKE
    const val STROKE_SOFT = IOS27.STROKE_SOFT

    const val ACCENT = IOS27.ACCENT
    const val ACCENT_DEEP = IOS27.ACCENT_DEEP
    const val ACCENT_SOFT = IOS27.ACCENT_SOFT
    const val SUCCESS = IOS27.SUCCESS
    const val WARNING = IOS27.WARNING
    const val DANGER = IOS27.DANGER

    const val TEXT = IOS27.TEXT
    const val TEXT_MUTED = IOS27.TEXT_MUTED
    const val TEXT_DIM = IOS27.TEXT_DIM

    const val GLASS_TOP = 0x1CFFFFFF
    const val GLASS_BOTTOM = 0x0AFFFFFF

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    // ---------- Backdrop ----------
    /** Deep gradient with two soft aurora glows — used as the root window background. */
    fun backdrop(context: Context): Drawable = SamenBackdrop(context)

    class SamenBackdrop(private val context: Context) : Drawable() {
        private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var lastW = 0
        private var lastH = 0

        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return
            if (w.toInt() != lastW || h.toInt() != lastH) {
                lastW = w.toInt()
                lastH = h.toInt()
                basePaint.shader = LinearGradient(
                    0f, 0f, w * 0.35f, h,
                    intArrayOf(0xFF070A10.toInt(), 0xFF050608.toInt(), 0xFF0A0E16.toInt()),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
                glowPaint.shader = RadialGradient(
                    w * 0.92f, h * 0.02f, w * 1.05f,
                    intArrayOf(0x330A84FF, 0x00050609),
                    null, Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(bounds, basePaint)
            canvas.drawRect(bounds, glowPaint)
            glowPaint.shader = RadialGradient(
                w * 0.02f, h * 0.95f, w * 0.8f,
                intArrayOf(0x1A30D158, 0x00050609),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawRect(bounds, glowPaint)
        }

        override fun setAlpha(alpha: Int) {
            basePaint.alpha = alpha
            glowPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
            basePaint.colorFilter = colorFilter
            glowPaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
    }

    // ---------- Surfaces ----------
    fun glass(
        context: Context,
        radiusDp: Int = 26,
        topAlpha: Int = GLASS_TOP,
        bottomAlpha: Int = GLASS_BOTTOM,
        strokeAlpha: Int = 0x22FFFFFF
    ): GradientDrawable = GradientDrawable().apply {
        gradientType = GradientDrawable.LINEAR_GRADIENT
        orientation = GradientDrawable.Orientation.TL_BR
        colors = intArrayOf(topAlpha, bottomAlpha)
        cornerRadius = dp(context, radiusDp).toFloat()
        setStroke(maxOf(1, dp(context, 1)), strokeAlpha)
    }

    /** Slightly denser glass used for floating navigation / dialogs. */
    fun glassPanel(context: Context, radiusDp: Int = 30): GradientDrawable = GradientDrawable().apply {
        gradientType = GradientDrawable.LINEAR_GRADIENT
        orientation = GradientDrawable.Orientation.TOP_BOTTOM
        colors = intArrayOf(0xF2141822.toInt(), 0xF20A0D14.toInt())
        cornerRadius = dp(context, radiusDp).toFloat()
        setStroke(maxOf(1, dp(context, 1)), 0x26FFFFFF)
    }

    fun accentFill(context: Context, radiusDp: Int = 16): GradientDrawable = GradientDrawable().apply {
        gradientType = GradientDrawable.LINEAR_GRADIENT
        orientation = GradientDrawable.Orientation.LEFT_RIGHT
        colors = intArrayOf(ACCENT_DEEP, 0xFF3FA0FF.toInt(), ACCENT_SOFT)
        cornerRadius = dp(context, radiusDp).toFloat()
    }

    fun successFill(context: Context, radiusDp: Int = 16): GradientDrawable = GradientDrawable().apply {
        gradientType = GradientDrawable.LINEAR_GRADIENT
        orientation = GradientDrawable.Orientation.LEFT_RIGHT
        colors = intArrayOf(0xFF16A34A.toInt(), SUCCESS)
        cornerRadius = dp(context, radiusDp).toFloat()
    }

    fun dangerFill(context: Context, radiusDp: Int = 16): GradientDrawable = GradientDrawable().apply {
        gradientType = GradientDrawable.LINEAR_GRADIENT
        orientation = GradientDrawable.Orientation.LEFT_RIGHT
        colors = intArrayOf(0xFFDC2626.toInt(), DANGER)
        cornerRadius = dp(context, radiusDp).toFloat()
    }

    /** Tinted translucent pill, used for status badges and chips. */
    fun tinted(context: Context, color: Int, radiusDp: Int = 20, alpha: Int = 0x26): GradientDrawable =
        GradientDrawable().apply {
            setColor(Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color)))
            cornerRadius = dp(context, radiusDp).toFloat()
            setStroke(maxOf(1, dp(context, 1)), Color.argb(0x55, Color.red(color), Color.green(color), Color.blue(color)))
        }

    fun solid(context: Context, color: Int, radiusDp: Int = 16, strokeAlpha: Int = 0): GradientDrawable =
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

    /** Adds a restrained white ripple on top of any background drawable. */
    fun withRipple(background: Drawable, rippleColor: Int = 0x33FFFFFF): Drawable =
        RippleDrawable(ColorStateList.valueOf(rippleColor), background, null)

    fun applyClickable(view: View, background: Drawable) {
        view.background = withRipple(background)
        view.isClickable = true
        view.isFocusable = true
    }

    // ---------- Window ----------
    fun tuneWindow(activity: Activity) {
        try {
            val window = activity.window
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                window.statusBarColor = BG
                window.navigationBarColor = BG
            }
        } catch (_: Exception) {
        }
    }
}
