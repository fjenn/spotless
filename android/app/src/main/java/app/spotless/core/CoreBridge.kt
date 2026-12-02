// Not a Swift file: the UniFFI surface of the shared Rust core (`crates/ffi/src/lib.rs`, Swift
// package `ios/EncoreCore`) as `RealCoreClient` uses it. The core module's generated Kotlin
// bindings are adapted to this interface (android/core); method names are the UniFFI object's in
// camelCase, so the adapter is a straight delegation.
package app.spotless.core

import kotlinx.coroutines.flow.Flow

/// UniFFI `CoreConfig`: where the core keeps its files.
data class CoreConfig(
    /// The database, covers and player.js cache (backed up).
    val dataDir: String,
    /// The audio cache (purgeable).
    val cacheDir: String,
    /// Where exports and downloads the user can see go.
    val exportDir: String? = null,
)

/// UniFFI `AudioCapabilities`.
data class BridgeAudioCapabilities(val pitch: Boolean, val reverb: Boolean, val speed: Boolean, val eqFlavor: String)

/// The UniFFI `EncoreCore` object. Constructed by the adapter with `EncoreCore(config, listener,
/// secrets)`: its `EventListener.onEvent(name, json)` feeds `events`, and `secrets` is a
/// `SecretStore` (KeychainStore.kt) wrapped as the UniFFI callback interface.
///
/// Errors: every UniFFI `CoreException.Failed(message)` must be rethrown as `CoreFailure(message)`
/// (the message is the core's own text or code, e.g. `wrong_code:2`; FriendlyError reads it).
interface CoreBridge {
    /// `invoke(cmd, argsJson)`: the desktop's Tauri `invoke`. `cmd` and the camelCase keys of
    /// `argsJson` are api.ts's; the answer is the JSON the desktop UI gets (`null` for none).
    suspend fun invoke(cmd: String, argsJson: String): String

    /// Every `EventListener.onEvent(name, json)`, in order: (name, json). Hot; nothing is replayed.
    val events: Flow<Pair<String, String>>

    /// `ui_mounted`: the first screen is up, a restored queue may start.
    fun uiMounted()

    /// `ao_reload`: reopen the audio output, keeping the file, position and pause state.
    fun aoReload()
    /// `set_audio_output(ao, pcm_file)`: the output driver (`pcm` / `null` for tests).
    fun setAudioOutput(ao: String, pcmFile: String?)
    /// `set_volume`: player volume 0–100.
    fun setVolume(volume: Long)
    /// `position`: the position right now (not the last `position` event).
    fun position(): Double
    /// `check_proxies(reason)`: true when a loopback proxy was dead and rebuilt. Blocking.
    fun checkProxies(reason: String): Boolean
    /// `debug_kill_proxies` / `debug_kill_proxy_on_load`: debug hooks.
    fun debugKillProxies()
    fun debugKillProxyOnLoad()
    /// `audio_capabilities`: probed once per process; the first call can take a moment.
    fun audioCapabilities(): BridgeAudioCapabilities

    /// The UniFFI free function `discography(args_json)`: pure, needs no running core.
    fun discography(argsJson: String): String
}

/// Builds the bridge: installed by the core module's adapter before `RealCoreClient.start`.
fun interface CoreBridgeFactory {
    fun create(config: CoreConfig, secrets: SecretStore?): CoreBridge
}
