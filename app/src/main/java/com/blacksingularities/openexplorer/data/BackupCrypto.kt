package com.blacksingularities.openexplorer.data

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.text.Normalizer
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pełna kopia zaszyfrowana hasłem użytkownika: PBKDF2-HMAC-SHA256 i AES-256-GCM. Bez hasła pliku nie da się
 * odczytać ani niezauważenie zmienić. Bez zależności od Androida – testowane w BackupCryptoTest.
 */
object BackupCrypto {
    const val MIN_PASSWORD = 10
    const val ITERATIONS = 600_000
    private const val FORMAT = "encrypted-backup"
    /** Zakres liczby powtórzeń przyjmowany z pliku – mniej to słaby klucz, więcej zawiesiłoby telefon. */
    private val ACCEPTED = 100_000..5_000_000
    private const val MAX_PLAIN = 128 * 1024 * 1024

    /** Złe hasło albo zmieniony plik (nie da się tego odróżnić). */
    class WrongPassword : Exception()

    /** Gotowy klucz z solą; automatyczna kopia używa go wielokrotnie, zawsze z nowym IV. */
    class Key(val bytes: ByteArray, val salt: ByteArray, val iterations: Int)

    fun isEncrypted(o: JSONObject): Boolean = o.optString("format") == FORMAT

    fun newKey(password: String, iterations: Int = ITERATIONS): Key {
        val salt = random(16)
        return Key(derive(password, salt, iterations), salt, iterations)
    }

    fun encrypt(backup: JSONObject, key: Key): JSONObject {
        val iv = random(12)
        val packed = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(backup.toString().toByteArray()) } }.toByteArray()
        val salt = b64(key.salt)
        val c = Cipher.getInstance(CIPHER)
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.bytes, "AES"), GCMParameterSpec(128, iv))
        c.updateAAD(aad(1, key.iterations, salt))
        return JSONObject().put("app", "OpenExplorer").put("format", FORMAT).put("v", 1)
            .put("kdf", KDF).put("iterations", key.iterations).put("salt", salt)
            .put("iv", b64(iv)).put("data", b64(c.doFinal(packed)))
    }

    /** Odszyfrowana kopia; [WrongPassword] przy złym haśle, [IllegalArgumentException] przy nieznanym formacie. */
    fun decrypt(file: JSONObject, password: String): JSONObject {
        val iterations = file.optInt("iterations")
        require(isEncrypted(file) && file.optInt("v") == 1 && file.optString("kdf") == KDF && iterations in ACCEPTED) { "format" }
        val salt = file.getString("salt")
        val packed = try {
            val c = Cipher.getInstance(CIPHER)
            val key = derive(password, unb64(salt), iterations)
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, unb64(file.getString("iv"))))
            c.updateAAD(aad(1, iterations, salt))
            c.doFinal(unb64(file.getString("data")))
        } catch (_: GeneralSecurityException) {
            throw WrongPassword()
        }
        return JSONObject(unpack(packed).decodeToString())
    }

    private fun unpack(packed: ByteArray): ByteArray = GZIPInputStream(ByteArrayInputStream(packed)).use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            require(out.size() <= MAX_PLAIN) { "size" }
        }
        out.toByteArray()
    }

    /** To samo hasło wpisane na innej klawiaturze (np. „ó” z dwóch znaków) musi dać ten sam klucz. */
    private fun derive(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(Normalizer.normalize(password, Normalizer.Form.NFKC).toCharArray(), salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance(KDF).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun aad(version: Int, iterations: Int, salt: String) = "$FORMAT|$version|$KDF|$iterations|$salt".toByteArray()

    private fun random(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }
    private fun b64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)
    private fun unb64(s: String): ByteArray = Base64.getDecoder().decode(s)

    private const val KDF = "PBKDF2WithHmacSHA256"
    private const val CIPHER = "AES/GCM/NoPadding"
}
