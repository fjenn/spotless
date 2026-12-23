package app.spotless.core.ffi

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Environment
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Starts the one core of the process the way the iPhone app does (`EncoreCore+Start.swift`,
 * `CoreConfig.standard()`): directories, secret store, network monitor. The cipher's JS engine
 * (QuickJS) and libmpv are inside the library and need nothing from here.
 */
object SpotlessCore {
    @Volatile
    private var core: EncoreCore? = null

    /**
     * The running core, started on first call. [listener] receives every event (`position`,
     * `now-playing`, `playback-state`, `queue`, …) on a core thread, never the main thread.
     * Blocks for the boot (database open, mpv init): call it off the main thread.
     */
    fun start(context: Context, listener: EventListener): EncoreCore {
        core?.let { return it }
        synchronized(this) {
            core?.let { return it }
            val app = context.applicationContext
            SpotlessNative.ensureLoaded()
            val started = EncoreCore(config(app), listener, KeystoreSecretStore(app))
            NetworkMonitor(app, started).start()
            core = started
            return started
        }
    }

    /**
     * Database, covers, player.js cache and downloads under `files/spotless` (backed up); mpv's
     * audio cache and the log under `cache/spotless` (the system may clear it); library exports in
     * the app's Documents folder on shared storage.
     */
    fun config(context: Context): CoreConfig {
        val data = File(context.filesDir, "spotless").apply { mkdirs() }
        val cache = File(context.cacheDir, "spotless").apply { mkdirs() }
        val export = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
        return CoreConfig(dataDir = data.path, cacheDir = cache.path, exportDir = export?.path)
    }
}

/**
 * The iOS Keychain's stand-in: values sealed with an AES-256-GCM key that never leaves the
 * Android Keystore, stored in a private SharedPreferences file (which holds only ciphertext).
 */
class KeystoreSecretStore(context: Context) : SecretStore {
    private val prefs = context.getSharedPreferences("spotless.secrets", Context.MODE_PRIVATE)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(spec)
            generateKey()
        }
    }

    @Synchronized
    override fun get(name: String): String? {
        val sealed = prefs.getString(name, null) ?: return null
        return try {
            val raw = Base64.decode(sealed, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(AES_GCM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, IV_LEN))
            String(cipher.doFinal(raw, IV_LEN, raw.size - IV_LEN), Charsets.UTF_8)
        } catch (e: Exception) {
            throw CoreException.Failed("secret store: ${e.message}")
        }
    }

    @Synchronized
    override fun set(name: String, value: String) {
        try {
            val cipher = Cipher.getInstance(AES_GCM)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val sealed = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            prefs.edit().putString(name, Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
        } catch (e: Exception) {
            throw CoreException.Failed("secret store: ${e.message}")
        }
    }

    @Synchronized
    override fun delete(name: String) {
        prefs.edit().remove(name).apply()
    }

    private companion object {
        const val ALIAS = "spotless.secrets"
        const val AES_GCM = "AES/GCM/NoPadding"
        const val IV_LEN = 12
    }
}

/**
 * `NWPathMonitor`'s stand-in: reports the default network to the core (`metered` = cellular or a
 * metered hotspot), once now and on every change.
 *
 * A network without `NET_CAPABILITY_VALIDATED` is not offline: the mark is missing until Android's
 * own check has reached Google, and for as long as a carrier or an ad blocker stops that check. It is
 * missing on a Wi-Fi with a dead line too, so the core finds out itself (`networkUnvalidated`).
 */
class NetworkMonitor(context: Context, private val core: EncoreCore) {
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    fun start() {
        report(cm.activeNetwork?.let(cm::getNetworkCapabilities))
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = report(caps)
            override fun onLost(network: Network) = report(null)
        })
    }

    private fun report(caps: NetworkCapabilities?) {
        fun has(capability: Int) = caps != null && caps.hasCapability(capability)
        val online = has(NetworkCapabilities.NET_CAPABILITY_INTERNET) && !has(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
        val metered = caps != null && !has(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        if (online && !has(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) core.networkUnvalidated(metered) else core.networkChanged(online, metered)
    }
}
