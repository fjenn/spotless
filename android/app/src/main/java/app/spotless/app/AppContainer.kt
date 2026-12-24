// `EncoreApp.swift`'s wiring, without its views: which stores exist (all hang off `AppModel`), how
// the core is chosen and started (`CoreBoot`), the launch arguments, what runs once the first
// screen is up (`AppContainer.started`), and the CompositionLocals screens read the stores from.
// The root composable (`RootView`, the launch cover, the core-failed screen) is the Shell agent's:
//
//     val container = remember { AppContainer(applicationContext, intent) }
//     when (val s = container.boot.state) {
//         is CoreBoot.State.Ready -> ProvideApp(s.app) { RootView() }   // + LaunchedEffect(s.app) { container.started(s.app) }
//         is CoreBoot.State.Failed -> CoreStartFailedView(s.failure) { container.boot.retry() }
//     }
//
// Launch arguments (iOS process arguments; here Intent extras, e.g.
// `adb shell am start -n app.spotlessmusic.android/app.spotless.MainActivity --ez mock true --es deeplink "spotless://liked"`):
//   mock                  the devmock-fixture core (UI tests, snapshots; no network, no audio). Debug builds only.
//   coreFail              Debug builds: the core "fails to start", for the error screen's UI test
//   fail <a,b|*>          with mock: those store actions fail (`CoreFaults`), for the revert-and-toast tests
//   volume <0-100>        player volume
//   ao <driver>           mpv audio output (`pcm`, `null`), aoFile <path> for pcm
//   deeplink "<urls>"     open these spotless:// links after launch (space separated)
//   uitest                a UI test run: no first-run import offer
//   persistViews          with mock: keep Your Library's view state in the standard defaults
//   e2e / e2eReset        see E2EProbe.kt
package app.spotless.app

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import app.spotless.BuildConfig
import app.spotless.components.LocalAppModel as ComponentsLocalAppModel
import app.spotless.core.CoreClient
import app.spotless.core.CoreFailure
import app.spotless.core.FixtureSource
import app.spotless.core.MockCoreClient
import app.spotless.core.RealCoreClient
import app.spotless.core.UserDefaults
import app.spotless.core.coreLog
import app.spotless.design.SavedArt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// MARK: launch arguments

/// `ProcessInfo.processInfo.arguments` and the argument domain of `UserDefaults.standard`
/// (`-deeplink <url>`, `-e2e YES`): the launching Intent's extras, by name without the dash.
object LaunchArguments {
    @Volatile private var values: Map<String, String> = emptyMap()

    /// From the Activity's intent (every extra as a string). Tests may call `set` directly.
    fun install(intent: Intent?) {
        val extras = intent?.extras ?: return
        val m = HashMap<String, String>()
        for (k in extras.keySet()) {
            @Suppress("DEPRECATION")
            extras.get(k)?.let { m[k.removePrefix("-")] = it.toString() }
        }
        values = values + m
    }
    fun set(values: Map<String, String>) { this.values = values.mapKeys { it.key.removePrefix("-") } }

    private fun truthy(v: String?): Boolean = v != null && v.lowercase() !in setOf("false", "no", "0")

    /// A flag such as `-mock` is present.
    fun contains(flag: String): Boolean = truthy(values[flag.removePrefix("-")])
    fun string(key: String): String? = values[key.removePrefix("-")]
    fun bool(key: String): Boolean = values[key.removePrefix("-")]?.lowercase().let { it == "yes" || it == "true" || it == "1" }
    fun integer(key: String): Int? = string(key)?.toIntOrNull()

    /// Running under a test runner (iOS: `XCTestConfigurationFilePath`): JUnit on the JVM, or an
    /// instrumentation on a device.
    val underTest: Boolean by lazy {
        listOf("org.junit.runners.JUnit4", "androidx.test.platform.app.InstrumentationRegistry").any { name ->
            try { Class.forName(name); name.startsWith("org.junit") || instrumentationRegistered() } catch (_: Throwable) { false }
        }
    }
    private fun instrumentationRegistered(): Boolean = try {
        Class.forName("androidx.test.platform.app.InstrumentationRegistry").getMethod("getInstrumentation").invoke(null) != null
    } catch (_: Throwable) { false }
}

/// The application context for the pieces that need the system (DNS-SD, connectivity). Null in JVM unit tests.
object AppEnvironment {
    @Volatile var context: Context? = null
}

// MARK: UserDefaults

/// `UserDefaults.standard` on a device: one private SharedPreferences file. Values keep their
/// kind (string, bool, number, and JSON for dictionaries and arrays).
class SharedPreferencesUserDefaults(private val prefs: SharedPreferences) : UserDefaults {
    constructor(context: Context, name: String = "defaults") : this(context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE))

    override fun objectForKey(key: String): Any? {
        val raw = prefs.getString(key, null) ?: return null
        if (raw.length < 2) return null
        val body = raw.substring(2)
        return when (raw[0]) {
            's' -> body
            'b' -> body == "true"
            'd' -> body.toDoubleOrNull()
            'j' -> try { plain(Json.parseToJsonElement(body)) } catch (_: Exception) { null }
            else -> null
        }
    }

    override fun set(value: Any?, forKey: String) {
        val raw = when (value) {
            null -> { removeObject(forKey); return }
            is String -> "s:$value"
            is Boolean -> "b:$value"
            is Number -> "d:${value.toDouble()}"
            else -> "j:${json(value)}"
        }
        prefs.edit().putString(forKey, raw).apply()
    }

    override fun removeObject(forKey: String) { prefs.edit().remove(forKey).apply() }

    private fun json(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is String -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Map<*, *> -> JsonObject(v.entries.associate { it.key.toString() to json(it.value) })
        is Iterable<*> -> JsonArray(v.map { json(it) })
        else -> JsonPrimitive(v.toString())
    }

    private fun plain(e: JsonElement): Any? = when (e) {
        is JsonNull -> null
        is JsonPrimitive -> if (e.isString) e.content else e.booleanOrNull ?: e.longOrNull?.let { if (e.content.contains('.')) e.doubleOrNull else it } ?: e.doubleOrNull
        is JsonObject -> e.mapValues { plain(it.value) }
        is JsonArray -> e.map { plain(it) }
    }
}

// MARK: starting the core

/// Why the core didn't start: the raw error (logged, and in the diagnostics) and when.
data class CoreStartFailure(val raw: String, val at: Date = Date())

/// Starting the core. A real build never falls back to the fixtures: a core that fails to start
/// gets an error screen with Try again and Send diagnostics, because a fake library where nothing
/// persists is worse than an honest error. The mock is for tests only.
class CoreBoot(private val start: () -> CoreClient) {
    sealed class State {
        data class Ready(val app: AppModel) : State()
        data class Failed(val failure: CoreStartFailure) : State()
    }

    var state: State by mutableStateOf(State.Failed(CoreStartFailure(raw = "")))
        private set
    var attempts by mutableStateOf(0)
        private set

    init {
        // stream: instant: main-thread stalls, for the e2e probe and the Debug console.
        if (BuildConfig.DEBUG || E2E.enabled) HangWatch.shared.start()
        boot()
    }

    val app: AppModel? get() = (state as? State.Ready)?.app
    val failure: CoreStartFailure? get() = (state as? State.Failed)?.failure

    fun retry() { if (app == null) boot() }

    private fun boot() {
        attempts += 1
        state = try {
            State.Ready(AppModel(core = start()))
        } catch (e: Throwable) {
            val raw = FriendlyError.raw(e)
            coreLog.error("core failed to start (attempt $attempts): $raw")
            AppHooks.audioTrace?.invoke("CORE failed to start (attempt $attempts): $raw")
            if (BuildConfig.DEBUG) println("ENCORE_CORE failed: $raw")
            State.Failed(CoreStartFailure(raw = raw))
        }
    }

    companion object {
        /// Tests always get the mock: unit tests run on the JVM; UI tests pass `mock`, which
        /// a release build ignores. Everything else is the real core, or the error screen.
        val usesMock: Boolean
            get() {
                if (LaunchArguments.underTest) return true
                return BuildConfig.DEBUG && LaunchArguments.contains("-mock")
            }

        fun makeCore(context: Context?): CoreClient {
            if (usesMock) return MockCoreClient(fixtures = context?.let { FixtureSource.assets(it) } ?: FixtureSource.default)
            if (BuildConfig.DEBUG && LaunchArguments.contains("-coreFail")) {
                throw CoreFailure("database: unable to open database file (code 14) [-coreFail]")
            }
            val ctx = context ?: throw CoreFailure("The core needs an application context.")
            // The audio session is set up before mpv ever opens its output.
            AppHooks.playbackConfigureSession?.invoke()
            E2E.resetIfAsked(File(ctx.filesDir, "Encore"))
            val t0 = System.nanoTime()
            val core = RealCoreClient.start(ctx)
            core.copyPickedFile = { url -> copyPickedFile(ctx, url) }
            LaunchArguments.string("ao")?.let { core.setAudioOutput(it, pcmFile = LaunchArguments.string("aoFile")) }
            LaunchArguments.integer("volume")?.let { core.setVolume(it) }
            val secs = String.format(Locale.US, "%.2f", (System.nanoTime() - t0) / 1e9)
            coreLog.info("core started in ${secs}s")
            // scripts/verify-wire.sh waits for this line on the console.
            if (BuildConfig.DEBUG) println("ENCORE_CORE started in ${secs}s")
            return core
        }

        /// A picked document (`content://…`, or a file path) copied into the cache, where the core
        /// can read it by path (iOS: a security-scoped file copied to tmp).
        suspend fun copyPickedFile(context: Context, url: String): String = withContext(Dispatchers.IO) {
            if (!url.contains("://")) return@withContext url
            val uri = Uri.parse(url)
            if (uri.scheme == "file") return@withContext uri.path ?: url
            var name = uri.lastPathSegment?.substringAfterLast('/')?.ifEmpty { null } ?: "import"
            try {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0)?.let { if (it.isNotEmpty()) name = it }
                }
            } catch (_: Throwable) {}
            val tmp = File(context.cacheDir, name.replace('/', '_'))
            tmp.delete()
            (context.contentResolver.openInputStream(uri) ?: throw CoreFailure("Couldn't read that file.")).use { input ->
                tmp.outputStream().use { input.copyTo(it) }
            }
            tmp.path
        }
    }
}

/// The diagnostics bundle: one text file a person can mail or share.
object Diagnostics {
    /// `<cache>/Encore/audio.log` (`AudioTraceFile`): audio trace plus logged raw errors.
    val logFile: File? get() = AppEnvironment.context?.let { File(File(it.cacheDir, "Encore"), "audio.log") }

    fun report(failure: CoreStartFailure, logTail: Int = 200): String {
        val version = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
        val os = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}"
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val lines = mutableListOf(
            "Spotless diagnostics",
            "App: $version",
            "Android: $os",
            "When: ${iso.format(failure.at)}",
            "",
            "Core failed to start:",
            failure.raw,
        )
        val file = logFile
        val text = try { file?.readText() } catch (_: Throwable) { null }
        if (file != null && text != null) {
            lines += listOf("", "Recent log (${file.name}):") + text.split("\n").takeLast(logTail)
        }
        return lines.joinToString("\n")
    }

    /// Writes the report and returns the file: in cache/exports, the folder the FileProvider may
    /// hand to other apps (res/xml/file_paths.xml), so it goes out as an attachment as on iOS.
    fun write(failure: CoreStartFailure): File {
        val dir = AppEnvironment.context?.let { File(it.cacheDir, "exports") } ?: File(System.getProperty("java.io.tmpdir") ?: ".")
        try { dir.mkdirs() } catch (_: Throwable) {}
        val file = File(dir, "diagnostics.txt")
        try { file.writeText(report(failure)) } catch (_: Throwable) {}
        return file
    }
}

// MARK: the container

/// Built once by the Activity. Installs the process-wide pieces (launch arguments, the standard
/// defaults, the application context) and starts the core.
class AppContainer(context: Context, intent: Intent? = null, start: (() -> CoreClient)? = null) {
    private val appContext: Context = context.applicationContext
    val boot: CoreBoot

    init {
        LaunchArguments.install(intent)
        AppEnvironment.context = appContext
        UserDefaults.standard = SharedPreferencesUserDefaults(appContext)
        FixtureSource.default = FixtureSource.assets(appContext)
        SavedArt.install()
        boot = CoreBoot(start ?: { CoreBoot.makeCore(appContext) })
    }

    /// The app model once the core is up (null on the core-failed screen).
    val app: AppModel? get() = boot.app

    /// The first screen is up (iOS: `AppRoot`'s `.task`): call once per `AppModel`, from a
    /// `LaunchedEffect(app)` in the root.
    suspend fun started(app: AppModel) {
        AppHooks.playbackAttach?.invoke(app)
        AppHooks.downloadKeeperAttach?.invoke(app)
        E2E.installProbe(app)
        app.start()
        AppHooks.playbackSeed?.invoke(app.player)
        (app.core as? RealCoreClient)?.uiMounted()
        // The sideloaded APK updates itself (Updater.kt); never under tests or the mock.
        if (!LaunchArguments.underTest && app.core is RealCoreClient) AppUpdater.shared.start(app, appContext)
        // The optional first-run step: Spotify import (never under tests or deep-linked launches).
        val link = LaunchArguments.string("deeplink")
        if (link == null && !LaunchArguments.underTest && !LaunchArguments.contains("-uitest") && app.shouldOfferImport()) {
            app.devices.welcomePending = true // "Using Spotless on your Mac too?" once the import closes
            app.importOpen = true
        }
        // `deeplink "spotless://…"` launch argument: screenshots and UI tests reach a screen
        // without the system's "Open with" prompt.
        if (link != null) {
            for (part in link.split(" ")) {
                if (part.isEmpty()) continue
                app.router.handle(part, app)
                delay(700)
            }
        }
    }

    /// A link opened the app (iOS: `.onOpenURL`): the Activity's `ACTION_VIEW` data, from
    /// `onCreate` and `onNewIntent`.
    fun openUrl(url: String) { app?.let { it.router.handle(url, it) } }

    /// The app came to the front or went behind (iOS: scene phase). Device sync polls fast in
    /// front and slowly behind; coming back syncs at once.
    fun setForeground(active: Boolean) {
        app?.devices?.setActive(active)
        if (active) AppUpdater.shared.resumed()
    }
}

// MARK: CompositionLocals (SwiftUI: `@Environment(AppModel.self)`)

/// The one environment object the Swift views read: `@Environment(AppModel.self) private var app`
/// is `val app = LocalAppModel.current`. Every store hangs off it (`app.player`, `app.library`,
/// `app.podcasts`, `app.books`, `app.downloads`, `app.settings`, `app.account`, `app.devices`,
/// `app.home`, `app.router`).
val LocalAppModel = staticCompositionLocalOf<AppModel> { error("No AppModel provided: wrap the content in ProvideApp(app) { … }") }
/// `app.router`, for the navigation hosts.
val LocalRouter = staticCompositionLocalOf<Router> { error("No Router provided: wrap the content in ProvideApp(app) { … }") }

/// `.environment(app)`.
@Composable
fun ProvideApp(app: AppModel, content: @Composable () -> Unit) {
    // The components agent declared its own `LocalAppModel` before this one existed; both are
    // provided so either import reads the same model. TODO(Components agent): drop
    // `app.spotless.components.LocalAppModel` for this file's, then remove the second `provides`.
    CompositionLocalProvider(LocalAppModel provides app, LocalRouter provides app.router,
                             ComponentsLocalAppModel provides app, content = content)
}
