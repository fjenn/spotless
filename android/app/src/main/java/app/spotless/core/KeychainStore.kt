// The core's secret store on Android (`encore_core::secrets`): YouTube sign-in cookies sealed with
// an AES-256-GCM key that lives in the Android Keystore (hardware-backed where the device has it,
// never exportable, not in backups) instead of the SQLite file. The ciphertext sits in a private
// SharedPreferences file named after the service. iOS: the Keychain through the Security framework.
package app.spotless.core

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

/// The UniFFI `SecretStore` callback interface (crates/ffi/src/lib.rs): the core adapter hands an
/// implementation to the core. Failures throw `CoreFailure`.
interface SecretStore {
    fun get(name: String): String?
    fun set(name: String, value: String)
    fun delete(name: String)
}

class KeychainStore(
    context: Context,
    val service: String = "app.spotless",
    /// iOS reads a pre-rename service once and re-saves it; Android has no earlier name, so this
    /// stays null unless a later rename needs it.
    val legacyService: String? = null,
) : SecretStore {
    private val appContext = context.applicationContext

    private fun prefs(service: String): SharedPreferences = appContext.getSharedPreferences("secrets.$service", Context.MODE_PRIVATE)

    private fun fail(what: String, e: Throwable): CoreFailure = CoreFailure("Keychain $what: ${e.message ?: e.javaClass.simpleName}")

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(service, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(service, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build())
        return gen.generateKey()
    }

    @Synchronized
    override fun get(name: String): String? {
        read(name, service)?.let { return it }
        val legacy = legacyService
        if (legacy == null || legacy == service) return null
        val v = try { read(name, legacy) } catch (_: Exception) { null } ?: return null
        try { set(name, v) } catch (_: Exception) {}
        return v
    }

    private fun read(name: String, service: String): String? {
        val stored = prefs(service).getString(name, null) ?: return null
        try {
            val raw = Base64.decode(stored, Base64.NO_WRAP)
            val ivLen = raw[0].toInt()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 1, ivLen))
            return String(cipher.doFinal(raw, 1 + ivLen, raw.size - 1 - ivLen), Charsets.UTF_8)
        } catch (e: Exception) { throw fail("read", e) }
    }

    @Synchronized
    override fun set(name: String, value: String) {
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val iv = cipher.iv
            val sealed = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val raw = ByteArray(1 + iv.size + sealed.size)
            raw[0] = iv.size.toByte()
            System.arraycopy(iv, 0, raw, 1, iv.size)
            System.arraycopy(sealed, 0, raw, 1 + iv.size, sealed.size)
            if (!prefs(service).edit().putString(name, Base64.encodeToString(raw, Base64.NO_WRAP)).commit()) throw IllegalStateException("not saved")
        } catch (e: Exception) { throw fail("write", e) }
    }

    @Synchronized
    override fun delete(name: String) {
        val legacy = legacyService
        if (legacy != null && legacy != service) prefs(legacy).edit().remove(name).apply()
        try {
            if (!prefs(service).edit().remove(name).commit()) throw IllegalStateException("not removed")
        } catch (e: Exception) { throw fail("delete", e) }
    }
}
