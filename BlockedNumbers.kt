package com.bridge.itell

import android.content.Context

/**
 * فهرست شماره‌های بلاک‌شده.
 *
 * شماره‌ها با ۱۰ رقم آخر مقایسه می‌شوند تا +98 و 0 و بدون پیش‌شماره همه یکی
 * حساب شوند. فهرست روی هر دو گوشی نگه داشته می‌شود.
 */
object BlockedNumbers {

    private const val PREF = "itell_blocked_v1"
    private const val KEY = "blocked"

    fun normalize(number: String): String {
        val digits = number.filter { it.isDigit() }
        return if (digits.length >= 10) digits.takeLast(10) else digits
    }

    private fun load(context: Context): MutableSet<String> {
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        return (prefs.getStringSet(KEY, emptySet()) ?: emptySet()).toMutableSet()
    }

    fun list(context: Context): Set<String> = load(context)

    fun isBlocked(context: Context, number: String): Boolean {
        val n = normalize(number)
        if (n.isBlank()) return false
        return load(context).contains(n)
    }

    fun block(context: Context, number: String) {
        val n = normalize(number)
        if (n.isBlank()) return
        val set = load(context)
        set.add(n)
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putStringSet(KEY, set).apply()
    }

    fun unblock(context: Context, number: String) {
        val n = normalize(number)
        val set = load(context)
        set.remove(n)
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putStringSet(KEY, set).apply()
    }

    fun toggle(context: Context, number: String): Boolean {
        return if (isBlocked(context, number)) {
            unblock(context, number)
            false
        } else {
            block(context, number)
            true
        }
    }
}
