package com.bridge.itell

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Samen Pro 10.0 — dedicated iOS inspired dialer tab.
 *
 * Keeps every behaviour of the old in-log dialer (LTR numbers, +98, long press
 * 0 for "+", long press backspace to clear, T9 suggestions, recent numbers,
 * SIM choice and USSD) but presents it as its own bottom tab.
 *
 * The dialer only builds the number. It never touches audio or sockets; the
 * activity sends the finished string to the existing CMD_DIAL path.
 */
class IOS27Dialer(
    private val context: Context,
    private val contactsProvider: () -> List<Pair<String, String>>,
    private val recentProvider: () -> List<Pair<String, String>>,
    private val simLabelProvider: () -> String,
    private val onSimClick: () -> Unit,
    private val onCall: (String) -> Unit
) {

    private val numberBuffer = StringBuilder()
    private lateinit var numberBufferTv: TextView
    private lateinit var suggestionRow: LinearLayout
    private lateinit var recentsBox: LinearLayout
    private lateinit var keypad: LinearLayout
    private lateinit var deleteBtn: FrameLayout
    private lateinit var root: LinearLayout

    fun buildView(): View {
        val scroll = ScrollView(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isFillViewport = true
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // The keypad is always left-to-right (1 2 3 / 4 5 6 ...), like a phone keypad.
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(20), dp(8), dp(20), dp(26))
        }

        // ---------- Title + SIM ----------
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        topRow.addView(IOS27.title(context, "شماره‌گیر", 26f).apply {
            textDirection = View.TEXT_DIRECTION_RTL
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val simChip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = IOS27.withRipple(IOS27.glass(context, 18))
            setPadding(dp(12), dp(7), dp(12), dp(7))
            isClickable = true
            setOnClickListener { onSimClick() }
        }
        simChip.addView(IOS27.icon(context, IOS27.Icon.SMS, 14, IOS27.accent(context)).apply {
            layoutParams = LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(6) }
        })
        simChip.addView(TextView(context).apply {
            text = simLabelProvider()
            textSize = 11.5f
            setTextColor(IOS27.muted(context))
            maxLines = 1
        })
        IOS27.press(simChip)
        topRow.addView(simChip)
        root.addView(topRow)

        root.addView(TextView(context).apply {
            text = "تماس از سیم‌کارت گوشی اول"
            textSize = 12f
            setTextColor(IOS27.dim(context))
            textDirection = View.TEXT_DIRECTION_RTL
            gravity = Gravity.START
            setPadding(dp(2), 0, dp(2), dp(10))
        })

        // ---------- Number numberBuffer ----------
        numberBufferTv = TextView(context).apply {
            text = ""
            textSize = 34f
            setTextColor(IOS27.text(context))
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            // Left aligned LTR box: the first digit appears on the left and the
            // cursor grows to the right, so +98 numbers keep their order.
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            textDirection = View.TEXT_DIRECTION_LTR
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            letterSpacing = 0.03f
            minHeight = dp(56)
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.START
            setPadding(dp(6), dp(8), dp(6), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        root.addView(numberBufferTv)

        root.addView(TextView(context).apply {
            text = "شماره را وارد کنید یا از پیشنهادها انتخاب کنید"
            textSize = 11.5f
            setTextColor(IOS27.dim(context))
            textDirection = View.TEXT_DIRECTION_RTL
            gravity = Gravity.START
            setPadding(dp(6), 0, 0, dp(10))
            id = View.generateViewId()
        })

        // ---------- T9 suggestions ----------
        // ارتفاع ثابت برای ردیف پیشنهادها: وقتی پیشنهاد ظاهر می‌شود،
        // صفحه‌کلید به پایین هل داده نمی‌شود (مثل شماره‌گیر خود گوشی).
        val suggestionScroll = android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)
            )
        }
        suggestionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER
            setPadding(dp(2), 0, dp(2), dp(6))
        }
        suggestionScroll.addView(suggestionRow)
        root.addView(suggestionScroll)

        // ---------- Keypad ----------
        keypad = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(2), 0, dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) }
        }
        val keys = listOf(
            listOf(Key("1", ""), Key("2", "ABC"), Key("3", "DEF")),
            listOf(Key("4", "GHI"), Key("5", "JKL"), Key("6", "MNO")),
            listOf(Key("7", "PQRS"), Key("8", "TUV"), Key("9", "WXYZ")),
            listOf(Key("*", ""), Key("0", "+"), Key("#", ""))
        )
        for (row in keys) {
            val rowView = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                gravity = Gravity.CENTER
                setPadding(0, dp(5), 0, dp(5))
            }
            for (key in row) {
                rowView.addView(buildKey(key))
            }
            keypad.addView(rowView)
        }
        root.addView(keypad)

        // ---------- Call + delete (fixed bottom bar, never scrolls under bottom nav) ----------
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(12))
        }
        val callBtn = FrameLayout(context).apply {
            background = IOS27.withRipple(IOS27.successFill(context, 40), 0x40FFFFFF)
            layoutParams = LinearLayout.LayoutParams(dp(74), dp(74)).apply { setMargins(dp(28), 0, dp(28), 0) }
            isClickable = true
            setOnClickListener { placeCall() }
            contentDescription = "برقراری تماس"
        }
        callBtn.addView(IOS27.icon(context, IOS27.Icon.PHONE, 30, Color.WHITE).apply {
            layoutParams = FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER)
        })
        IOS27.press(callBtn)

        deleteBtn = FrameLayout(context).apply {
            background = IOS27.withRipple(IOS27.glass(context, 22), 0x26FFFFFF)
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
            isClickable = true
            isLongClickable = true
            setOnClickListener { backspace() }
            setOnLongClickListener {
                numberBuffer.setLength(0)
                refreshDisplay()
                true
            }
            contentDescription = "پاک کردن رقم (نگه‌داشتن: پاک کردن همه)"
        }
        deleteBtn.addView(IOS27.icon(context, IOS27.Icon.BACKSPACE, 22, IOS27.muted(context)).apply {
            layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
        })
        IOS27.press(deleteBtn)

        // iPhone keypad order: empty slot on the left, call in the centre, delete on the right.
        actionRow.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
        })
        actionRow.addView(callBtn)
        actionRow.addView(deleteBtn)

        // ---------- Recents ----------
        root.addView(IOS27.label(context, "شماره‌های اخیر").apply {
            textDirection = View.TEXT_DIRECTION_RTL
            gravity = Gravity.START
        })
        recentsBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        root.addView(recentsBox)

        scroll.addView(root)

        // Keep the call/delete buttons in a fixed bar at the bottom so they
        // never scroll under the app's bottom navigation bar.
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        scroll.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        )
        container.addView(scroll)
        container.addView(actionRow)
        refreshDisplay()
        refreshRecents()
        return container
    }

    private data class Key(val digit: String, val letters: String)

    private fun buildKey(key: Key): FrameLayout {
        val holder = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(72), 1f).apply {
                setMargins(dp(10), 0, dp(10), 0)
            }
            isClickable = true
            isLongClickable = true
            background = IOS27.withRipple(IOS27.glass(context, IOS27.RADIUS_KEY), 0x33FFFFFF)
            setOnClickListener { append(key.digit) }
            if (key.digit == "0") {
                setOnLongClickListener {
                    if (!numberBuffer.endsWith("+")) append("+")
                    true
                }
            }
            contentDescription = key.digit
        }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            )
        }
        col.addView(TextView(context).apply {
            text = key.digit
            textSize = 25f
            setTextColor(IOS27.text(context))
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            gravity = Gravity.CENTER
        })
        if (key.letters.isNotEmpty()) {
            col.addView(TextView(context).apply {
                text = key.letters
                textSize = 8.5f
                letterSpacing = 0.16f
                setTextColor(IOS27.dim(context))
                gravity = Gravity.CENTER
            })
        }
        holder.addView(col)
        IOS27.press(holder)
        return holder
    }

    private fun append(ch: String) {
        if (numberBuffer.length >= 24) return
        numberBuffer.append(ch)
        refreshDisplay()
    }

    private fun backspace() {
        if (numberBuffer.isEmpty()) return
        numberBuffer.deleteCharAt(numberBuffer.length - 1)
        refreshDisplay()
    }

    private fun refreshDisplay() {
        if (!::numberBufferTv.isInitialized) return
        val raw = numberBuffer.toString()
        // Bidi isolation (LRI ... PDI + LRM) keeps +98 numbers stable inside an RTL app.
        numberBufferTv.text = if (raw.isEmpty()) "" else "\u2066\u200E$raw\u2069"
        numberBufferTv.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        refreshSuggestions(raw)
    }

    private fun placeCall() {
        val number = numberBuffer.toString().trim()
        if (number.isEmpty()) return
        onCall(number)
    }

    private fun refreshSuggestions(query: String) {
        if (!::suggestionRow.isInitialized) return
        suggestionRow.removeAllViews()
        val digits = query.filter { it.isDigit() }
        val matches = mutableListOf<Pair<String, String>>()
        if (digits.isNotEmpty()) {
            val t9 = t9Digits(query)
            for ((name, phone) in contactsProvider()) {
                if (matches.size >= 8) break
                val phoneDigits = phone.filter { it.isDigit() }.removePrefix("98")
                if (phoneDigits.contains(digits) || name.contains(query, true) || t9Digits(name).startsWith(t9)) {
                    matches.add(name to phone)
                }
            }
            if (matches.isEmpty()) {
                for ((name, phone) in recentProvider()) {
                    if (matches.size >= 6) break
                    if (phone.filter { it.isDigit() }.contains(digits)) matches.add(name to phone)
                }
            }
        }
        for ((name, phone) in matches) {
            val chip = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = IOS27.withRipple(IOS27.glass(context, 20), 0x26FFFFFF)
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                setPadding(dp(10), dp(6), dp(12), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                isClickable = true
                setOnClickListener {
                    numberBuffer.setLength(0)
                    numberBuffer.append(phone.filter { it.isDigit() || it == '+' })
                    refreshDisplay()
                }
            }
            chip.addView(IOS27.avatar(context, name, phone, 28).apply {
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(8) }
            })
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(context).apply {
                text = name
                textSize = 11.5f
                setTextColor(IOS27.text(context))
                typeface = IOS27.fontTitle()
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            })
            col.addView(TextView(context).apply {
                text = "\u2066\u200E$phone\u2069"
                textSize = 10f
                setTextColor(IOS27.dim(context))
                textDirection = View.TEXT_DIRECTION_LTR
            })
            chip.addView(col)
            IOS27.press(chip)
            suggestionRow.addView(chip)
        }
    }

    private fun t9Digits(text: String): String {
        val sb = StringBuilder()
        for (ch in text.lowercase()) {
            when (ch) {
                in 'a'..'c' -> sb.append('2')
                in 'd'..'f' -> sb.append('3')
                in 'g'..'i' -> sb.append('4')
                in 'j'..'l' -> sb.append('5')
                in 'm'..'o' -> sb.append('6')
                in 'p'..'s' -> sb.append('7')
                in 't'..'v' -> sb.append('8')
                in 'w'..'z' -> sb.append('9')
                in '0'..'9' -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun refreshRecents() {
        if (!::recentsBox.isInitialized) return
        recentsBox.removeAllViews()
        val recents = recentProvider().take(6)
        if (recents.isEmpty()) {
            recentsBox.addView(TextView(context).apply {
                text = "سابقه تماسی برای نمایش نیست."
                textSize = 12f
                setTextColor(IOS27.dim(context))
                setPadding(dp(6), dp(10), dp(6), dp(10))
            })
            return
        }
        val card = IOS27.group(context)
        recents.forEachIndexed { index, (name, number) ->
            if (index > 0) card.addView(IOS27.hairline(context))
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(11), dp(14), dp(11))
                isClickable = true
                setOnClickListener {
                    numberBuffer.setLength(0)
                    numberBuffer.append(number.filter { it.isDigit() || it == '+' })
                    refreshDisplay()
                }
            }
            row.addView(IOS27.avatar(context, name, number, 42).apply {
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(12) }
            })
            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(context).apply {
                text = name
                textSize = 14f
                setTextColor(IOS27.text(context))
                typeface = IOS27.fontTitle()
                textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                maxLines = 1
            })
            col.addView(TextView(context).apply {
                text = "\u2066\u200E$number\u2069"
                textSize = 11.5f
                setTextColor(IOS27.dim(context))
                textDirection = View.TEXT_DIRECTION_LTR
                gravity = Gravity.START
                maxLines = 1
            })
            row.addView(col)
            row.addView(IOS27.icon(context, IOS27.Icon.PHONE, 19, IOS27.success(context)))
            IOS27.press(row)
            card.addView(row)
        }
        recentsBox.addView(card)
    }

    private fun dp(v: Int): Int = IOS27.dp(context, v)
}
