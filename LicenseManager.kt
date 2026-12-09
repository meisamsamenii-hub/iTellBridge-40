package com.bridge.itell

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import java.security.MessageDigest
import java.util.Locale

class LicenseManager(private val context: Context) {

    companion object {
        const val LICENSE_JSON_URL = "https://raw.githubusercontent.com/meisamsamenii-hub/iTellBridge-40/main/licenses.json"
        private const val SECRET_SALT = "ITB_PRO_SAMENI_2026_SECRET_KEY_9941"
    }

    private val prefs = context.getSharedPreferences("itell_license_v4", Context.MODE_PRIVATE)

    // فعال‌سازی لایسنس حذف شده است؛ برنامه همیشه فعال است.
    fun isActivated(): Boolean = true

    @SuppressLint("HardwareIds")
    fun getDeviceId(): String {
        val rawId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "UNKNOWN"
        val fingerprint = "$rawId|${Build.BRAND}|${Build.MODEL}"
        val hash = sha256Hex(fingerprint).uppercase(Locale.US)
        return "ITB-${hash.substring(0, 4)}-${hash.substring(4, 8)}"
    }

    fun getDeviceModel(): String = "${Build.MANUFACTURER} ${Build.MODEL}"

    fun computeOfflineKey(deviceId: String): String {
        val hash = sha256Hex("${deviceId.trim().uppercase(Locale.US)}|$SECRET_SALT").uppercase(Locale.US)
        return "${hash.substring(0, 5)}-${hash.substring(5, 10)}"
    }

    fun activateWithOfflineKey(inputKey: String): Boolean = true

    fun revokeLocalActivation() = Unit

    fun verifyRemoteRevocation(onRevoked: (String) -> Unit) = Unit

    fun checkOnlineApproval(onResult: (approved: Boolean, message: String) -> Unit) = Unit

    private fun sha256Hex(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            sb.append(String.format(Locale.US, "%02x", b))
        }
        return sb.toString()
    }
}
