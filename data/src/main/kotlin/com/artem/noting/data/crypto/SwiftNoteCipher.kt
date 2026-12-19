package com.artem.noting.data.crypto

import com.artem.noting.domain.Body
import com.artem.noting.domain.NoteCipher
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class SwiftNoteCipher : NoteCipher {
    private val random = SecureRandom()

    override fun create(password: CharArray): NoteCipher.Session {
        val salt = ByteArray(16).also(random::nextBytes)
        return KeySession(derive(password, salt), salt.base64())
    }

    override fun unlock(password: CharArray, body: Body.Protected): Pair<NoteCipher.Session, String> {
        val combined = body.combined.decode()
        require(combined.size >= 28)
        val nonce = combined.copyOfRange(0, 12)
        require(nonce.contentEquals(body.iv.decode()))
        val key = derive(password, body.salt.decode())
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
        val bytes = cipher.doFinal(combined, nonce.size, combined.size - nonce.size)
        return KeySession(key, body.salt) to bytes.decodeToString()
    }

    private fun derive(password: CharArray, salt: ByteArray): SecretKey {
        require(salt.size == 16 && password.isNotEmpty())
        val spec = PBEKeySpec(password, salt, 100_000, 256)
        return try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try {
                SecretKeySpec(bytes, "AES")
            } finally {
                bytes.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }

    private class KeySession(private val key: SecretKey, private val salt: String) : NoteCipher.Session {
        override fun seal(plaintext: String): Body.Protected {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val encrypted = cipher.doFinal(plaintext.encodeToByteArray())
            // CryptoKit's combined representation prefixes the ciphertext and tag with the nonce.
            return Body.Protected((cipher.iv + encrypted).base64(), salt, cipher.iv.base64())
        }
    }
}

private fun ByteArray.base64() = Base64.getEncoder().encodeToString(this)
private fun String.decode() = Base64.getDecoder().decode(this)
