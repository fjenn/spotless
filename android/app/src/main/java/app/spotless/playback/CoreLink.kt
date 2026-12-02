// Not a Swift file: on iOS the app links the `EncoreCore` Swift package and `RealCoreClient` holds
// the UniFFI object itself. Here `RealCoreClient` is written against `CoreBridge`; this is that
// bridge over the real UniFFI `EncoreCore` (module `:core`), a straight delegation, plus the
// process's `Application`, which installs the Playback layer into `AppHooks` before the first
// activity builds its `AppContainer`.
//
// One core per process: the activity can be destroyed (the task swiped away while a song plays)
// and built again while the playback service keeps the process alive. The second `AppContainer`
// then gets the same running core back instead of a second mpv.
package app.spotless.playback

import android.app.Application
import android.content.Context
import app.spotless.app.AppHooks
import app.spotless.core.BridgeAudioCapabilities
import app.spotless.core.CoreBridge
import app.spotless.core.CoreBridgeFactory
import app.spotless.core.CoreConfig
import app.spotless.core.CoreFailure
import app.spotless.core.RealCoreClient
import app.spotless.core.SecretStore
import app.spotless.core.Discography
import app.spotless.core.ffi.CoreException
import app.spotless.core.ffi.EncoreCore
import app.spotless.core.ffi.EventListener
import app.spotless.core.ffi.NetworkMonitor
import app.spotless.core.ffi.SpotlessNative
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import app.spotless.core.ffi.CoreConfig as FfiCoreConfig
import app.spotless.core.ffi.SecretStore as FfiSecretStore
import app.spotless.core.ffi.discography as ffiDiscography

/// `CoreBridge` over the UniFFI object. `ffi` is the core itself, for the picture (VideoSurface.kt).
class UniffiCoreBridge(context: Context, config: CoreConfig, secrets: SecretStore?) : CoreBridge {
    private val flow = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 4096, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val events: Flow<Pair<String, String>> get() = flow

    val ffi: EncoreCore

    init {
        // Runs the library's JNI_OnLoad (mpv's audiotrack output and MediaCodec need the JavaVM).
        SpotlessNative.ensureLoaded()
        val listener = object : EventListener {
            override fun onEvent(name: String, json: String) { flow.tryEmit(name to json) }
        }
        val store = secrets?.let {
            object : FfiSecretStore {
                override fun get(name: String): String? = sealed { it.get(name) }
                override fun set(name: String, value: String) = sealed { it.set(name, value) }
                override fun delete(name: String) = sealed { it.delete(name) }
            }
        }
        ffi = failing { EncoreCore(FfiCoreConfig(dataDir = config.dataDir, cacheDir = config.cacheDir, exportDir = config.exportDir), listener, store) }
        // `NWPathMonitor`'s stand-in: online / metered, into the core.
        NetworkMonitor(context.applicationContext, ffi).start()
    }

    /// The app's secret store throws `CoreFailure`; the core expects its own error type.
    private inline fun <T> sealed(f: () -> T): T =
        try { f() } catch (e: CoreFailure) { throw CoreException.Failed(e.message) }

    private inline fun <T> failing(f: () -> T): T =
        try { f() } catch (e: CoreException) { throw CoreFailure(e.message ?: "core error") }

    override suspend fun invoke(cmd: String, argsJson: String): String =
        try { ffi.invoke(cmd, argsJson) } catch (e: CoreException) { throw CoreFailure(e.message ?: "core error") }

    override fun uiMounted() = ffi.uiMounted()
    override fun aoReload() = failing { ffi.aoReload() }
    override fun setAudioOutput(ao: String, pcmFile: String?) = failing { ffi.setAudioOutput(ao, pcmFile) }
    override fun setVolume(volume: Long) = failing { ffi.setVolume(volume) }
    override fun position(): Double = ffi.position()
    override fun checkProxies(reason: String): Boolean = ffi.checkProxies(reason)
    override fun debugKillProxies() = ffi.debugKillProxies()
    override fun debugKillProxyOnLoad() = ffi.debugKillProxyOnLoad()
    override fun audioCapabilities(): BridgeAudioCapabilities {
        val c = ffi.audioCapabilities()
        return BridgeAudioCapabilities(pitch = c.pitch, reverb = c.reverb, speed = c.speed, eqFlavor = c.eqFlavor)
    }
    override fun discography(argsJson: String): String = failing { ffiDiscography(argsJson) }
}

/// The one core of the process, built by the first `RealCoreClient.start`.
object CoreLink {
    @Volatile private var bridge: UniffiCoreBridge? = null

    /// The running core (null before the first start, and with the mock).
    val ffi: EncoreCore? get() = bridge?.ffi

    fun install(context: Context) {
        val app = context.applicationContext
        // The pure `discography(args_json)` needs no running core: the mock client's artist pages
        // get their chips from it too, as on iOS.
        Discography.coreDiscography = { args -> try { ffiDiscography(args) } catch (e: Throwable) { throw IllegalStateException(e) } }
        RealCoreClient.bridgeFactory = CoreBridgeFactory { config, secrets ->
            synchronized(this) {
                bridge ?: UniffiCoreBridge(app, config, secrets).also { bridge = it }
            }
        }
    }
}

/// The process. Everything the Swift app reaches as a singleton of the Playback folder
/// (`PlaybackBridge.shared`, `DownloadKeeper.shared`, `AudioTraceFile`, `DebugAudio`) installs
/// itself into the App layer's hooks here.
class SpotlessApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AudioTraceFile.install(this)
        CoreLink.install(this)
        PlaybackBridge.shared.install(this)
        DownloadKeeper.shared.install(this)
        AppHooks.playbackHandle = { PlaybackBridge.shared.handle(it) }
        AppHooks.playbackConfigureSession = { PlaybackBridge.configureSession() }
        AppHooks.playbackAttach = { app ->
            PlaybackBridge.shared.attach(app)
            VideoStore.shared.attach(app)
        }
        AppHooks.playbackSeed = { PlaybackBridge.shared.seed(it) }
        AppHooks.downloadKeeperAttach = { DownloadKeeper.shared.attach(it) }
        AppHooks.userStartedDownload = { DownloadKeeper.shared.userStartedDownload(it) }
        AppHooks.audioTrace = { AudioTraceFile.append(it) }
        AppHooks.debugAudioFire = { name -> DebugAudio.Action.of(name)?.let { DebugAudio.fire(it); true } ?: false }
    }
}
