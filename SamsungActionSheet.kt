package com.bridge.itell

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * منوی پایین‌صفحه به سبک تماس سامسونگ.
 *
 * بالای صفحه سربرگ مخاطب است، بعد یک شبکه از دکمه‌های گرد، و پایین آن ردیف‌های
 * کامل مثل «بلاک کردن» و «بستن».
 */
object SamsungActionSheet {

    data class Action(val icon: String, val label: String, val onClick: () -> Unit)
    data class Row(val icon: String, val label: String, val danger: Boolean = false, val onClick: () -> Unit)

    fun show(
        activity: Activity,
        title: String,
        subtitle: String,
        avatarText: String,
        actions: List<Action>,
        rows: List<Row> = emptyList()
    ) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val sheet = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#111827"))
                cornerRadii = floatArrayOf(
                    dp(28).toFloat(), dp(28).toFloat(),
                    dp(28).toFloat(), dp(28).toFloat(),
                    0f, 0f, 0f, 0f
                )
            }
            setPadding(dp(16), dp(8), dp(16), dp(14))
        }

        // دستگیرهٔ بالای صفحه
        sheet.addView(View(activity).apply {
            setBackgroundColor(Color.parseColor("#33FFFFFF"))
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(4)
                bottomMargin = dp(14)
            }
        })

        // سربرگ مخاطب
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(14))
        }
        val avatar = TextView(activity).apply {
            text = avatarText.take(1).ifBlank { "؟" }
            textSize = 22f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#1E3A8A"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52)).apply { marginEnd = dp(14) }
        }
        val headText = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        headText.addView(TextView(activity).apply {
            text = title
            textSize = 17f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
        })
        headText.addView(TextView(activity).apply {
            text = subtitle
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(3), 0, 0)
        })
        header.addView(avatar)
        header.addView(headText)
        sheet.addView(header)

        // شبکهٔ دکمه‌های گرد
        val grid = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#18213A"))
                cornerRadius = dp(22).toFloat()
            }
            setPadding(dp(8), dp(12), dp(8), dp(10))
        }
        var index = 0
        while (index < actions.size) {
            val rowView = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                setPadding(0, dp(4), 0, dp(4))
            }
            for (i in 0 until 3) {
                val action = actions.getOrNull(index + i)
                val cell = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    isClickable = action != null
                    if (action != null) {
                        setOnClickListener {
                            dialog.dismiss()
                            action.onClick()
                        }
                    }
                }
                val circle = TextView(activity).apply {
                    text = action?.icon ?: ""
                    textSize = 20f
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor("#24304D"))
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(54), dp(54)).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                    }
                }
                val label = TextView(activity).apply {
                    text = action?.label ?: ""
                    textSize = 11.5f
                    setTextColor(Color.parseColor("#E2E8F0"))
                    gravity = Gravity.CENTER
                    maxLines = 2
                    setPadding(0, dp(6), 0, 0)
                }
                cell.addView(circle)
                cell.addView(label)
                rowView.addView(cell)
            }
            grid.addView(rowView)
            index += 3
        }
        sheet.addView(grid)

        // ردیف‌های کامل
        rows.forEach { row ->
            val rowView = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(15), dp(16), dp(15))
                background = GradientDrawable().apply {
                    setColor(if (row.danger) Color.parseColor("#3B1120") else Color.parseColor("#18213A"))
                    cornerRadius = dp(18).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
                isClickable = true
                setOnClickListener {
                    dialog.dismiss()
                    row.onClick()
                }
            }
            rowView.addView(TextView(activity).apply {
                text = row.icon
                textSize = 16f
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(10) }
            })
            rowView.addView(TextView(activity).apply {
                text = row.label
                textSize = 14f
                setTextColor(if (row.danger) Color.parseColor("#F87171") else Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            sheet.addView(rowView)
        }

        // بستن
        val close = TextView(activity).apply {
            text = "بستن"
            textSize = 14f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
            isClickable = true
            setOnClickListener { dialog.dismiss() }
        }
        sheet.addView(close)

        dialog.setContentView(sheet)
        dialog.window?.let { win ->
            win.setBackgroundDrawableResource(android.R.color.transparent)
            win.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            win.setGravity(Gravity.BOTTOM)
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            win.setDimAmount(0.55f)
            win.setWindowAnimations(android.R.style.Animation_Dialog)
        }
        dialog.show()
    }
}
