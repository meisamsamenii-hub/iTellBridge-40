package com.bridge.itell

import android.content.Context
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

class LicenseManager(private val context: Context) {

    companion object {
        // Default backend URL. Override at runtime via setBackendUrl().
        const val DEFAULT_BACKEND_URL = "https://samen-pro-api.workers.dev"
        private const val PREFS = "samen_license_v10"

        // کلیدهای فعال‌سازی آفلاین: کلید جدید و کلید قبلی برای سازگاری با کدهای صادرشده.
        private val OFFLINE_SECRETS = listOf(
            "534581c8302850154274f32eba0aacd5ee30fcfa968b4a57",
            "5bc443367ce61d099a61bbaba9582c4074bbf7e93b0bdf7c"
        )
        private const val OFFLINE_SALT = "SAMENPRO-ACT-V1"
        private const val LEGACY_PANEL_SALT = "ITB_PRO_SAMENI_2026_SECRET_KEY_9941"

        fun normalizeActivationInput(input: String): String =
            input.uppercase(Locale.US).filter { it in '0'..'9' || it in 'A'..'F' }

        fun acceptableOfflineCodes(deviceId: String): Set<String> {
            val dev = deviceId.trim().uppercase(Locale.US)
            val out = linkedSetOf<String>()
            for (secret in OFFLINE_SECRETS) {
                val hex = sha256HexOf("$OFFLINE_SALT|$secret|$dev").uppercase(Locale.US)
                out += hex.substring(0, 5) + "-" + hex.substring(5, 10)
            }
            // پنل‌های قدیمی: SHA-256(deviceId + "|" + salt) → 10 hex
            val legacyHex = sha256HexOf("$dev|$LEGACY_PANEL_SALT").uppercase(Locale.US)
            out += legacyHex.substring(0, 5) + "-" + legacyHex.substring(5, 10)
            return out
        }

        fun offlineCodeFor(deviceId: String): String = acceptableOfflineCodes(deviceId).first()

        private fun sha256HexOf(input: String): String {
            val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(bytes.size * 2)
            for (b in bytes) sb.append(String.format(Locale.US, "%02x", b))
            return sb.toString()
        }
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getBackendUrl(): String = prefs.getString("backend_url", DEFAULT_BACKEND_URL) ?: DEFAULT_BACKEND_URL
    fun setBackendUrl(url: String) = prefs.edit().putString("backend_url", url.trimEnd('/')).apply()

    fun getDeviceId(): String {
        val rawId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "UNKNOWN"
        val fingerprint = "$rawId|${Build.BRAND}|${Build.MODEL}"
        val hash = sha256Hex(fingerprint).uppercase(Locale.US)
        return "ITB-${hash.substring(0, 4)}-${hash.substring(4, 8)}"
    }

    fun getDeviceModel(): String = "${Build.MANUFACTURER} ${Build.MODEL}"
    fun getAndroidVersion(): String = Build.VERSION.RELEASE ?: ""
    fun getAppVersion(): String = try {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.versionName ?: ""
    } catch (_: Exception) {
        ""
    }

    fun getInstallationId(): String {
        var v = prefs.getString("installation_id", null)
        if (v.isNullOrBlank()) { v = UUID.randomUUID().toString(); prefs.edit().putString("installation_id", v).apply() }
        return v
    }

    fun isActivated(): Boolean {
        if (prefs.getBoolean("revoked", false)) return false
        if (!prefs.getBoolean("activated", false)) return false
        val storedCode = prefs.getString("offline_code", null)
        if (!storedCode.isNullOrBlank()) {
            val normalized = normalizeActivationInput(storedCode)
            val acceptable = acceptableOfflineCodes(getDeviceId()).map { normalizeActivationInput(it) }
            if (normalized in acceptable) return true
        }
        val boundDevice = prefs.getString("offline_device", null)
        if (!boundDevice.isNullOrBlank()) return boundDevice == getDeviceId()
        return !prefs.getString("device_token", null).isNullOrBlank()
    }

    fun deactivateOffline() {
        prefs.edit().putBoolean("activated", false).remove("offline_device").remove("offline_code").apply()
    }

    fun getLicenseVersion(): Int = prefs.getInt("license_version", 0)
    fun getActivationToken(): String? = prefs.getString("activation_code", null)
    fun getDeviceToken(): String? = prefs.getString("device_token", null)

    fun revokeLocalActivation() {
        prefs.edit().putBoolean("activated", false).putBoolean("revoked", true).apply()
    }

    // Primary: create activation request and return code via callback
    fun createActivationRequest(callback: (code: String?, error: String?) -> Unit) {
        Thread {
            try {
                val body = JSONObject()
                body.put("installationId", getInstallationId())
                body.put("deviceUid", getDeviceId())
                body.put("model", getDeviceModel())
                body.put("androidVersion", getAndroidVersion())
                body.put("appVersion", getAppVersion())
                val res = post("/api/activation/request", body.toString(), null)
                val code = res.optJSONObject("request")?.optString("request_code")
                if (!code.isNullOrBlank()) {
                    prefs.edit().putString("activation_code", code).apply()
                    callback(code, null)
                } else callback(null, "no code")
            } catch (e: Exception) {
                callback(null, e.message)
            }
        }.start()
    }

    // Primary: poll activation status
    fun checkOnlineApproval(callback: (approved: Boolean, message: String) -> Unit) {
        Thread {
            try {
                val code = prefs.getString("activation_code", null)
                if (code.isNullOrBlank()) {
                    createActivationRequest { c, err ->
                        if (c != null) callback(false, "کد فعال‌سازی: $c")
                        else callback(false, err ?: "خطا")
                    }
                    return@Thread
                }
                val res = get("/api/activation/status/$code", null)
                val status = res.optJSONObject("request")?.optString("status") ?: ""
                if (status == "approved") {
                    // issue device token
                    val devBody = JSONObject()
                    devBody.put("deviceUid", getDeviceId())
                    devBody.put("installationId", getInstallationId())
                    val tokRes = post("/api/license/token", devBody.toString(), null)
                    val token = tokRes.optString("token")
                    if (!token.isNullOrBlank()) {
                        val lic = tokRes.optJSONObject("license")
                        prefs.edit()
                            .putString("device_token", token)
                            .putBoolean("activated", true)
                            .putBoolean("revoked", false)
                            .putInt("license_version", lic?.optInt("license_version") ?: 1)
                            .apply()
                        callback(true, "فعال‌سازی با موفقیت انجام شد")
                    } else callback(false, "توکن دریافت نشد")
                } else if (status == "rejected") {
                    callback(false, "درخواست رد شد")
                } else {
                    callback(false, "در انتظار تأیید مدیر. کد: $code")
                }
            } catch (e: Exception) {
                callback(false, e.message ?: "خطا در ارتباط")
            }
        }.start()
    }

    // Remote revocation check
    fun verifyRemoteRevocation(onRevoked: (String) -> Unit) {
        Thread {
            try {
                val token = prefs.getString("device_token", null) ?: return@Thread
                val res = get("/api/license/status", token)
                val status = res.optString("status", "")
                val lv = res.optInt("licenseVersion", 0)
                val storedLv = prefs.getInt("license_version", 0)
                // tampering check: local version cannot exceed server version
                val tampered = storedLv > 0 && lv > 0 && storedLv > lv
                val revoked = res.optBoolean("revoked", false) || status in listOf("REVOKED","SUSPENDED","EXPIRED") || tampered
                if (revoked) {
                    prefs.edit().putBoolean("revoked", true).putBoolean("activated", false).remove("device_token").apply()
                    val msg = if (tampered) "دستکاری مجوز شناسایی شد. دسترسی غیرفعال شد." else res.optString("message").ifBlank { "دسترسی Samen Pro برای این دستگاه توسط مدیر غیرفعال شده است. برای فعال‌سازی مجدد با پشتیبانی تماس بگیرید." }
                    onRevoked(msg)
                } else {
                    if (lv > 0) prefs.edit().putInt("license_version", lv).apply()
                }
            } catch (e: Exception) {
                // offline: do nothing
            }
        }.start()
    }

    // Secondary: create pairing token (primary calls this)
    fun createPairingToken(callback: (token: String?, error: String?) -> Unit) {
        Thread {
            try {
                val token = prefs.getString("device_token", null) ?: return@Thread callback(null, "not activated")
                val res = post("/api/device/pairing/create", "{}", token)
                val pt = res.optString("pairingToken")
                if (!pt.isNullOrBlank()) callback(pt, null) else callback(null, "no token")
            } catch (e: Exception) { callback(null, e.message) }
        }.start()
    }

    // Secondary: register using pairing token
    fun registerSecondary(pairingToken: String, callback: (success: Boolean, message: String) -> Unit) {
        Thread {
            try {
                val body = JSONObject()
                body.put("pairingToken", pairingToken)
                body.put("deviceUid", getDeviceId())
                body.put("installationId", getInstallationId())
                body.put("model", getDeviceModel())
                body.put("androidVersion", getAndroidVersion())
                body.put("appVersion", getAppVersion())
                val res = post("/api/device/register-secondary", body.toString(), null)
                val token = res.optString("token")
                if (!token.isNullOrBlank()) {
                    val lic = res.optJSONObject("license")
                    prefs.edit()
                        .putString("device_token", token)
                        .putBoolean("activated", true)
                        .putBoolean("revoked", false)
                        .putInt("license_version", lic?.optInt("license_version") ?: 1)
                        .apply()
                    callback(true, "گوشی دوم فعال شد")
                } else callback(false, "فعال‌سازی ناموفق")
            } catch (e: Exception) { callback(false, e.message ?: "خطا") }
        }.start()
    }

    /** کد فعال‌سازی آفلاین را بررسی می‌کند. کد به شناسهٔ همین دستگاه گره خورده است. */
    fun activateWithOfflineKey(inputKey: String): Boolean {
        val code = normalizeActivationInput(inputKey)
        if (code.length != 10) return false
        val acceptable = acceptableOfflineCodes(getDeviceId()).map { normalizeActivationInput(it) }
        if (code !in acceptable) return false
        prefs.edit()
            .putBoolean("activated", true)
            .putBoolean("revoked", false)
            .putString("offline_device", getDeviceId())
            .putString("offline_code", code)
            .apply()
        return true
    }

    // Deprecated stub kept for compatibility
    fun computeOfflineKey(deviceId: String): String = offlineCodeFor(deviceId)

    private fun get(path: String, token: String?): JSONObject {
        val url = URL(getBackendUrl() + path)
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 15000
        conn.readTimeout = 15000
        if (!token.isNullOrBlank()) conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Accept", "application/json")
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = BufferedReader(InputStreamReader(stream)).readText()
        if (code !in 200..299) throw RuntimeException("HTTP $code: $text")
        return JSONObject(text)
    }

    private fun post(path: String, body: String, token: String?): JSONObject {
        val url = URL(getBackendUrl() + path)
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 15000
        conn.readTimeout = 15000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Accept", "application/json")
        if (!token.isNullOrBlank()) conn.setRequestProperty("Authorization", "Bearer $token")
        OutputStreamWriter(conn.outputStream).use { it.write(body) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = BufferedReader(InputStreamReader(stream)).readText()
        if (code !in 200..299) throw RuntimeException("HTTP $code: $text")
        return JSONObject(text)
    }

    private fun sha256Hex(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) sb.append(String.format(Locale.US, "%02x", b))
        return sb.toString()
    }
}