package com.codone.genta

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object SecureKey {
    private const val ALIAS = "genta"
    private fun prefs(c: Context) = c.getSharedPreferences("genta", Context.MODE_PRIVATE)

    private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(ALIAS, null)
        if (existing is SecretKey) return existing
        if (existing != null) store.deleteEntry(ALIAS)
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
    }

    // Deletes the Keystore key so a fresh one is made next time (used when saved data is damaged).
    @Synchronized fun reset() {
        try { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }
        catch (e: Exception) { Log.w("Genta", "Keystore reset failed: ${e.javaClass.simpleName}") }
    }

    private fun write(c: Context, value: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret()) }
        val data = cipher.iv + cipher.doFinal(value.toByteArray())
        prefs(c).edit().putString("key_enc", Base64.encodeToString(data, Base64.NO_WRAP)).remove("key").remove("key_bad").apply()
    }

    // Returns false when the key could not be stored securely. Retries once with a new Keystore key.
    @Synchronized fun save(c: Context, value: String): Boolean = try { write(c, value); true } catch (e: Exception) {
        reset()
        try { write(c, value); true } catch (e2: Exception) { Log.w("Genta", "Key save failed: ${e2.javaClass.simpleName}"); false }
    }

    fun has(c: Context) = prefs(c).contains("key_enc") || prefs(c).contains("key")

    // True when a key was saved but could not be read (damaged data or a reset Keystore).
    fun unreadable(c: Context) = prefs(c).getString("key_bad", null) == "1"

    @Volatile var transientFailure = false

    @Synchronized fun remove(c: Context) { prefs(c).edit().remove("key_enc").remove("key").remove("key_bad").apply(); reset() }

    @Synchronized fun load(c: Context): String {
        transientFailure = false
        prefs(c).getString("key", null)?.let {
            if (save(c, it)) return it // migrates an old plain-text key
            transientFailure = true
            return ""
        }
        val stored = prefs(c).getString("key_enc", null) ?: return ""
        return try {
            val data = Base64.decode(stored, Base64.NO_WRAP)
            if (data.size < 28) throw IllegalArgumentException("truncated key")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, data, 0, 12)) }
            String(cipher.doFinal(data, 12, data.size - 12))
        } catch (e: Exception) {
            Log.w("Genta", "Saved key unreadable: ${e.javaClass.simpleName}")
            val damaged = e is javax.crypto.AEADBadTagException || e is java.security.UnrecoverableKeyException ||
                e is android.security.keystore.KeyPermanentlyInvalidatedException || e is IllegalArgumentException ||
                e is IndexOutOfBoundsException || e is NegativeArraySizeException
            if (damaged) { prefs(c).edit().remove("key_enc").putString("key_bad", "1").apply(); reset() } else transientFailure = true
            ""
        }
    }
}
