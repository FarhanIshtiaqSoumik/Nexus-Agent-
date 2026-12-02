package com.example.core.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface VaultCipherEngine {
    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(ciphertext: ByteArray): ByteArray
}

class AndroidKeyStoreAesGcmEngine(
    private val keyAlias: String = "cairn_master_vault_key_v1",
) : VaultCipherEngine {

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    override fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plaintext)
        return ByteBuffer.allocate(4 + iv.size + encrypted.size)
            .putInt(iv.size)
            .put(iv)
            .put(encrypted)
            .array()
    }

    override fun decrypt(ciphertext: ByteArray): ByteArray {
        val buffer = ByteBuffer.wrap(ciphertext)
        val ivSize = buffer.int
        require(ivSize in 12..16) { "Invalid GCM IV length" }
        val iv = ByteArray(ivSize)
        buffer.get(iv)
        val encrypted = ByteArray(buffer.remaining())
        buffer.get(encrypted)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(encrypted)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

/**
 * Encrypted local key and OAuth token vault backed by Android Keystore AES-256-GCM.
 * Never exports, logs, or passes secrets to AI models.
 */
class SecretVault(
    context: Context,
    private val cipherEngine: VaultCipherEngine = AndroidKeyStoreAesGcmEngine(),
) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    @Synchronized
    fun putSecret(slot: String, value: String) {
        val clean = value.trim()
        require(clean.isNotEmpty()) { "Secret value cannot be empty" }
        val encryptedBytes = cipherEngine.encrypt(clean.toByteArray(Charsets.UTF_8))
        val encoded = Base64.encodeToString(encryptedBytes, Base64.NO_WRAP)
        check(prefs.edit().putString(slot, encoded).commit()) {
            "Failed to persist encrypted secret"
        }
    }

    @Synchronized
    fun getSecret(slot: String): String? {
        val encoded = prefs.getString(slot, null) ?: return null
        return runCatching {
            val bytes = Base64.decode(encoded, Base64.NO_WRAP)
            String(cipherEngine.decrypt(bytes), Charsets.UTF_8)
        }.getOrNull()
    }

    @Synchronized
    fun hasSecret(slot: String): Boolean = prefs.contains(slot) && getSecret(slot) != null

    @Synchronized
    fun deleteSecret(slot: String) {
        prefs.edit().remove(slot).commit()
    }

    @Synchronized
    fun clearAll() {
        prefs.edit().clear().commit()
    }

    fun getMaskedSecret(slot: String): String = SecretRedactor.maskKey(getSecret(slot))

    companion object {
        private const val PREFS_FILE = "cairn_secret_vault"

        const val SLOT_GROQ_KEY = "provider_key_groq"
        const val SLOT_OPENROUTER_KEY = "provider_key_openrouter"
        const val SLOT_GEMINI_KEY = "provider_key_gemini"
        const val SLOT_SEARCH_TAVILY_KEY = "search_key_tavily"
        const val SLOT_SEARCH_BRAVE_KEY = "search_key_brave"
        const val SLOT_GOOGLE_ACCESS_TOKEN = "google_oauth_access_token"
        const val SLOT_GOOGLE_REFRESH_TOKEN = "google_oauth_refresh_token"
        const val SLOT_GOOGLE_TOKEN_EXPIRY = "google_oauth_token_expiry"
        const val SLOT_GOOGLE_SCOPES = "google_oauth_granted_scopes"
        const val SLOT_GOOGLE_ACCOUNT_EMAIL = "google_oauth_account_email"
        const val SLOT_GOOGLE_CLIENT_ID = "google_oauth_client_id"
    }
}
