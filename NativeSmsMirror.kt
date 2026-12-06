package com.bridge.itell

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony

/**
 * Samen Pro v11.0 - Native System SMS Mirror & Two-Way Sync Engine
 * Mirrors incoming/outgoing SMS from Host (J2) into Client (S26 Ultra) native SMS database
 * when Samen Pro is granted Default SMS role, and mirrors deletions cleanly.
 */
object NativeSmsMirror {

    fun isDefaultSmsApp(context: Context): Boolean {
        return try {
            Telephony.Sms.getDefaultSmsPackage(context) == context.packageName
        } catch (_: Exception) {
            false
        }
    }

    fun mirrorIncomingSmsToSystem(context: Context, sender: String, body: String, timestamp: Long) {
        if (!isDefaultSmsApp(context)) return
        try {
            // Avoid duplicates within a 5-second window
            val minTs = timestamp - 5_000L
            val maxTs = timestamp + 5_000L
            var exists = false
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf("_id", "body"),
                "date BETWEEN ? AND ?",
                arrayOf(minTs.toString(), maxTs.toString()),
                null
            )?.use { c ->
                while (c.moveToNext()) {
                    if ((c.getString(1) ?: "").trim() == body.trim()) {
                        exists = true
                        break
                    }
                }
            }
            if (exists) return

            val values = ContentValues().apply {
                put(Telephony.Sms.ADDRESS, sender)
                put(Telephony.Sms.BODY, body)
                put(Telephony.Sms.DATE, timestamp)
                put(Telephony.Sms.READ, 0)
                put(Telephony.Sms.SEEN, 0)
            }
            context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)
        } catch (_: Exception) {}
    }

    fun mirrorOutgoingSmsToSystem(context: Context, recipient: String, body: String, timestamp: Long) {
        if (!isDefaultSmsApp(context)) return
        try {
            val values = ContentValues().apply {
                put(Telephony.Sms.ADDRESS, recipient)
                put(Telephony.Sms.BODY, body)
                put(Telephony.Sms.DATE, timestamp)
                put(Telephony.Sms.READ, 1)
            }
            context.contentResolver.insert(Telephony.Sms.Sent.CONTENT_URI, values)
        } catch (_: Exception) {}
    }

    fun deleteFromSystemSms(context: Context, address: String, timestamp: Long, body: String = "") {
        if (!isDefaultSmsApp(context)) return
        try {
            val tail = address.filter { it.isDigit() }.let { if (it.length >= 7) it.takeLast(10) else address }
            if (timestamp > 0L) {
                val minTs = timestamp - 15_000L
                val maxTs = timestamp + 15_000L
                context.contentResolver.delete(
                    Uri.parse("content://sms"),
                    "address LIKE ? AND date BETWEEN ? AND ?",
                    arrayOf("%$tail", minTs.toString(), maxTs.toString())
                )
            } else if (tail.isNotEmpty()) {
                context.contentResolver.delete(
                    Uri.parse("content://sms"),
                    "address LIKE ?",
                    arrayOf("%$tail")
                )
            }
        } catch (_: Exception) {}
    }

    fun deleteAllFromSystemSms(context: Context) {
        if (!isDefaultSmsApp(context)) return
        try {
            context.contentResolver.delete(Uri.parse("content://sms"), null, null)
        } catch (_: Exception) {}
    }
}
