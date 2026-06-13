package org.archivio.app

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.webkit.JavascriptInterface
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.pow

class AccountBridge(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("archivio_local_account", Context.MODE_PRIVATE)
    private val random = SecureRandom()

    @JavascriptInterface
    fun status(): String = wrap {
        val hasAccount = prefs.contains(KEY_USERNAME)
        JSONObject()
            .put("hasAccount", hasAccount)
            .put("signedIn", prefs.getBoolean(KEY_SIGNED_IN, false))
            .put("username", prefs.getString(KEY_USERNAME, null) ?: JSONObject.NULL)
            .put("contact", prefs.getString(KEY_CONTACT, null) ?: JSONObject.NULL)
            .put("twoFactorEnabled", prefs.getBoolean(KEY_2FA_ENABLED, false))
    }

    @JavascriptInterface
    fun signUp(username: String, contact: String, password: String, enableTwoFactor: Boolean): String = wrap {
        val cleanUsername = username.trim()
        val cleanContact = contact.trim()
        require(cleanUsername.length in 3..32) { "Username must be 3 to 32 characters." }
        require(cleanUsername.matches(Regex("[A-Za-z0-9._-]+"))) { "Username can use letters, numbers, dots, dashes, and underscores." }
        require(cleanContact.isBlank() || isEmail(cleanContact) || isPhone(cleanContact)) {
            "Use a valid email address or phone number."
        }
        require(password.length >= 10) { "Password must be at least 10 characters." }
        require(!prefs.contains(KEY_USERNAME)) { "A local account already exists on this device." }

        val salt = randomBytes(16)
        val hash = hashPassword(password, salt)
        val secret = if (enableTwoFactor) base32(randomBytes(20)) else ""

        prefs.edit()
            .putString(KEY_USERNAME, cleanUsername)
            .putString(KEY_CONTACT, cleanContact)
            .putString(KEY_SALT, b64(salt))
            .putString(KEY_PASSWORD_HASH, b64(hash))
            .putBoolean(KEY_2FA_ENABLED, enableTwoFactor)
            .putString(KEY_2FA_SECRET, secret)
            .putBoolean(KEY_SIGNED_IN, true)
            .apply()

        JSONObject()
            .put("username", cleanUsername)
            .put("twoFactorEnabled", enableTwoFactor)
            .put("twoFactorSecret", if (enableTwoFactor) secret else JSONObject.NULL)
            .put("otpauth", if (enableTwoFactor) otpauth(cleanUsername, secret) else JSONObject.NULL)
    }

    @JavascriptInterface
    fun login(identifier: String, password: String, twoFactorCode: String): String = wrap {
        require(prefs.contains(KEY_USERNAME)) { "No local account exists yet." }
        val user = prefs.getString(KEY_USERNAME, "") ?: ""
        val contact = prefs.getString(KEY_CONTACT, "") ?: ""
        val requested = identifier.trim()
        require(requested.equals(user, ignoreCase = true) || requested.equals(contact, ignoreCase = true)) {
            "Username, email, or phone number did not match this device account."
        }
        val salt = b64Decode(prefs.getString(KEY_SALT, "") ?: "")
        val expected = b64Decode(prefs.getString(KEY_PASSWORD_HASH, "") ?: "")
        val actual = hashPassword(password, salt)
        require(MessageDigest.isEqual(expected, actual)) { "Password did not match." }

        if (prefs.getBoolean(KEY_2FA_ENABLED, false)) {
            val secret = prefs.getString(KEY_2FA_SECRET, "") ?: ""
            require(verifyTotp(secret, twoFactorCode.trim())) { "2FA code did not verify." }
        }

        prefs.edit().putBoolean(KEY_SIGNED_IN, true).apply()
        JSONObject().put("username", user).put("signedIn", true)
    }

    @JavascriptInterface
    fun logout(): String = wrap {
        prefs.edit().putBoolean(KEY_SIGNED_IN, false).apply()
        JSONObject().put("signedIn", false)
    }

    @JavascriptInterface
    fun resetLocalAccount(password: String): String = wrap {
        require(prefs.contains(KEY_USERNAME)) { "No local account exists yet." }
        val salt = b64Decode(prefs.getString(KEY_SALT, "") ?: "")
        val expected = b64Decode(prefs.getString(KEY_PASSWORD_HASH, "") ?: "")
        require(MessageDigest.isEqual(expected, hashPassword(password, salt))) { "Password did not match." }
        prefs.edit().clear().apply()
        JSONObject().put("reset", true)
    }

    private fun wrap(block: () -> Any): String = try {
        JSONObject().put("ok", true).put("data", block()).toString()
    } catch (error: Throwable) {
        JSONObject()
            .put("ok", false)
            .put("error", error.message ?: error.javaClass.simpleName)
            .toString()
    }

    private fun randomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

    private fun hashPassword(password: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, 160_000, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun b64Decode(value: String): ByteArray = Base64.getDecoder().decode(value)

    private fun isEmail(value: String): Boolean =
        value.matches(Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$"))

    private fun isPhone(value: String): Boolean =
        value.matches(Regex("^\\+?[0-9 .()\\-]{7,}$"))

    private fun otpauth(username: String, secret: String): String {
        val label = Uri.encode("Archivio:$username")
        val issuer = Uri.encode("Archivio")
        return "otpauth://totp/$label?secret=$secret&issuer=$issuer&algorithm=SHA1&digits=6&period=30"
    }

    private fun verifyTotp(secretBase32: String, code: String): Boolean {
        if (!code.matches(Regex("^[0-9]{6}$"))) return false
        val currentStep = System.currentTimeMillis() / 30_000L
        return (-1L..1L).any { offset -> totp(secretBase32, currentStep + offset) == code }
    }

    private fun totp(secretBase32: String, step: Long): String {
        val secret = base32Decode(secretBase32)
        val data = ByteArray(8)
        var value = step
        for (index in 7 downTo 0) {
            data[index] = (value and 0xff).toByte()
            value = value shr 8
        }
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(secret, "HmacSHA1"))
        val hmac = mac.doFinal(data)
        val offset = hmac.last().toInt() and 0x0f
        val binary = ((hmac[offset].toInt() and 0x7f) shl 24) or
            ((hmac[offset + 1].toInt() and 0xff) shl 16) or
            ((hmac[offset + 2].toInt() and 0xff) shl 8) or
            (hmac[offset + 3].toInt() and 0xff)
        val otp = binary % 10.0.pow(6).toInt()
        return otp.toString().padStart(6, '0')
    }

    private fun base32(bytes: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        var buffer = 0
        var bitsLeft = 0
        val result = StringBuilder()
        for (byte in bytes) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xff)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                result.append(alphabet[(buffer shr (bitsLeft - 5)) and 0x1f])
                bitsLeft -= 5
            }
        }
        if (bitsLeft > 0) result.append(alphabet[(buffer shl (5 - bitsLeft)) and 0x1f])
        return result.toString()
    }

    private fun base32Decode(value: String): ByteArray {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        var buffer = 0
        var bitsLeft = 0
        val bytes = ArrayList<Byte>()
        value.uppercase().filter { it != '=' && !it.isWhitespace() }.forEach { char ->
            val index = alphabet.indexOf(char)
            require(index >= 0) { "Invalid 2FA secret." }
            buffer = (buffer shl 5) or index
            bitsLeft += 5
            if (bitsLeft >= 8) {
                bytes.add(((buffer shr (bitsLeft - 8)) and 0xff).toByte())
                bitsLeft -= 8
            }
        }
        return bytes.toByteArray()
    }

    companion object {
        private const val KEY_USERNAME = "username"
        private const val KEY_CONTACT = "contact"
        private const val KEY_SALT = "salt"
        private const val KEY_PASSWORD_HASH = "password_hash"
        private const val KEY_2FA_ENABLED = "two_factor_enabled"
        private const val KEY_2FA_SECRET = "two_factor_secret"
        private const val KEY_SIGNED_IN = "signed_in"
    }
}
