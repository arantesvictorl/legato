package dev.legato.android.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * API keys, encrypted with a key that never leaves the Android Keystore.
 * What sits in the preferences file is useless on another device or after a restore.
 */
class Secrets(context: Context) {
    private val preferences: SharedPreferences =
        context.applicationContext.getSharedPreferences("secrets", Context.MODE_PRIVATE)
    private val lock = Any()

    /** The stored value, or an empty string when there is none or it can no longer be read. */
    fun get(name: String): String = synchronized(lock) {
        val stored = preferences.getString(name, null) ?: return@synchronized ""
        try {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            if (bytes.size <= IV_BYTES) return@synchronized ""
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
            String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES), Charsets.UTF_8)
        } catch (_: Exception) {
            // The Keystore key is gone (restored backup, cleared credentials): the secret is lost.
            ""
        }
    }

    /** Stores [value]; an empty value removes the secret. */
    fun set(name: String, value: String) {
        synchronized(lock) {
            if (value.isEmpty()) {
                preferences.edit().remove(name).apply()
                return
            }
            try {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, key())
                val sealed = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
                preferences.edit().putString(name, Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
            } catch (_: Exception) {
                // Without a working Keystore nothing is stored, rather than storing it in the clear.
                preferences.edit().remove(name).apply()
            }
        }
    }

    fun has(name: String): Boolean = get(name).isNotEmpty()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        /** The transcription service's key. */
        const val API_KEY = "api"

        /** The cleanup (chat) service's key. */
        const val CLEANUP_KEY = "cleanup"

        private const val KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "legato.secrets"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
    }
}
