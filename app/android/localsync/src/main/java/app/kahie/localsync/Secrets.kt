package app.kahie.localsync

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
 * The group secret, kept encrypted with a key that never leaves the Android Keystore: a copy of
 * the app's preferences (a backup, a rooted file read) is useless without this device.
 */
internal object Secrets {
    private const val ALIAS = "kahie_lan_sync"
    private const val PREF = "lanSecret"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    fun has(prefs: SharedPreferences) = prefs.contains(PREF)

    fun save(prefs: SharedPreferences, secret: String) {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val out = c.iv + c.doFinal(secret.toByteArray(Charsets.US_ASCII))
        prefs.edit().putString(PREF, Base64.encodeToString(out, Base64.NO_WRAP)).apply()
    }

    /** The secret, or null if there is none or this device can no longer read it. */
    fun load(prefs: SharedPreferences): String? {
        val b = prefs.getString(PREF, null)?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() } ?: return null
        if (b.size < 12 + 16) return null
        return runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
            String(c.doFinal(b, 12, b.size - 12), Charsets.US_ASCII)
        }.getOrNull()
    }

    fun forget(prefs: SharedPreferences) {
        prefs.edit().remove(PREF).apply()
    }
}
