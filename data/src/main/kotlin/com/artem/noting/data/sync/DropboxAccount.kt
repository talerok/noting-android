package com.artem.noting.data.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.artem.noting.domain.NoteRepository
import com.artem.noting.domain.SyncNotes
import java.net.URLEncoder
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class DropboxAccount(context: Context) {
    private val preferences = context.getSharedPreferences("dropbox", Context.MODE_PRIVATE)
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private var verifier: String? = null
    val connected get() = preferences.contains(REFRESH_TOKEN)

    // Dropbox displays a one-time code when redirect_uri is omitted. No inbound intent is trusted.
    fun startAuthorization(): String {
        val secret = encoder.encodeToString(ByteArray(64).also(SecureRandom()::nextBytes))
        verifier = secret
        val challenge = MessageDigest.getInstance("SHA-256").digest(secret.encodeToByteArray())
        return "https://www.dropbox.com/oauth2/authorize?client_id=$CLIENT_ID" +
            "&response_type=code&token_access_type=offline&code_challenge_method=S256" +
            "&code_challenge=" + encoder.encodeToString(challenge)
    }

    suspend fun connect(code: String) {
        val result = exchange(
            "grant_type" to "authorization_code",
            "code" to code.trim(),
            "code_verifier" to checkNotNull(verifier),
        )
        withContext(Dispatchers.IO) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, tokenKey())
            val blob = cipher.iv + cipher.doFinal(result.string("refresh_token").encodeToByteArray())
            check(preferences.edit().putString(REFRESH_TOKEN, encoder.encodeToString(blob)).commit())
        }
        verifier = null
    }

    suspend fun sync(notes: NoteRepository) = withContext(Dispatchers.IO) {
        val blob = Base64.getUrlDecoder().decode(checkNotNull(preferences.getString(REFRESH_TOKEN, null)))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, tokenKey(), GCMParameterSpec(128, blob, 0, 12))
        val refresh = cipher.doFinal(blob, 12, blob.size - 12).decodeToString()
        val result = exchange("grant_type" to "refresh_token", "refresh_token" to refresh)
        SyncNotes(notes, DropboxFiles(result.string("access_token")))()
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) {
        check(preferences.edit().clear().commit())
        KeyStore.getInstance(STORE).apply { load(null) }.deleteEntry(ALIAS)
    }

    private suspend fun exchange(vararg fields: Pair<String, String>) = Json.parseToJsonElement(
        post(
            "https://api.dropboxapi.com/oauth2/token", "application/x-www-form-urlencoded",
            fields.joinToString("&", prefix = "client_id=$CLIENT_ID&") { (key, value) ->
                "$key=" + URLEncoder.encode(value, "UTF-8")
            },
        ).checkSuccess(tokenRequest = true),
    ).jsonObject

    private fun tokenKey(): SecretKey {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        // Public OAuth client identifier shared with Noting for iOS.
        const val CLIENT_ID = "sisv9mjbb6xqw4e"
        const val STORE = "AndroidKeyStore"
        const val ALIAS = "noting.dropbox"
        const val REFRESH_TOKEN = "refresh_token"
    }
}
