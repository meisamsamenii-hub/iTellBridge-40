package com.bridge.itell

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object CryptoHelper {
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    fun encrypt(plainText: String, secretKeyBytes: ByteArray): String {
        val iv = ByteArray(12).apply { SecureRandom().nextBytes(this) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(secretKeyBytes, "AES"), GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = iv + encrypted
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    /**
     * شناسهٔ کوتاه کلید برای عیب‌یابی. اگر شناسهٔ دو گوشی یکی نباشد،
     * پیام‌ها با AEADBadTagException رد می‌شوند، چون کلیدها یکی نیستند.
     * خود کلید چاپ نمی‌شود.
     */
    fun keyId(secretKeyBytes: ByteArray): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val h = md.digest(secretKeyBytes)
        return h.take(4).joinToString("") { String.format("%02x", it) }
    }

    fun decrypt(cipherText: String, secretKeyBytes: ByteArray): String {
        val combined = Base64.decode(cipherText, Base64.NO_WRAP)
        val iv = combined.copyOfRange(0, 12)
        val encrypted = combined.copyOfRange(12, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(secretKeyBytes, "AES"), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }
}
