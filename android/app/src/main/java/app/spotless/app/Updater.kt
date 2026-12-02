// In-app updates for the sideloaded APK (android/RELEASING.md). The desktop app updates through
// Tauri's updater (`ui/src/lib/updater.svelte.ts`); iOS has none (TestFlight / AltStore). Here the
// app does it itself, with the desktop's rules and words:
// - a quiet check on app open and every 6 h (skipped when the `update_banner` setting is off, and
//   in debug builds), and Settings › About's "Check for updates", which always reports;
// - GitHub's latest release: `tag_name` minus `v` is the version, newer than this build by the rules
//   of `ui/src/lib/version.ts` (Android cannot downgrade, so there is no rollback);
// - the asset for this phone's ABI, else the universal APK; no Android asset: no update;
// - Install downloads it into cache/updates, checks its SHA-256 against the release's SHA256SUMS,
//   and only then hands it to the system's installer (through the FileProvider), which installs
//   it only when it carries this app's signature and a higher versionCode.
//
// Debug builds, for the emulator check against a fake release (file:// or https):
//   am start … --es updateFeed file:///…/latest.json --es updateVersion 1.0.0
package app.spotless.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import app.spotless.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/// `ui/src/lib/version.ts`.
object AppVersion {
    /// A release candidate or other prerelease: anything with a `-` suffix (`1.1.0-rc.2`).
    fun isPrerelease(v: String): Boolean = v.contains('-')

    /// `a` is a later release than `b`. `x.y.z` compares numerically, a release outranks its own
    /// prereleases (1.1.0 > 1.1.0-rc.2), and two prereleases of one version compare by suffix
    /// (rc.10 > rc.9). Anything that doesn't parse compares as not-newer, so a weird tag can never
    /// invent an update.
    fun isNewer(a: String, b: String): Boolean {
        val ap = a.split("-"); val bp = b.split("-")
        val pa = ap[0].split("."); val pb = bp[0].split(".")
        for (i in 0 until 3) {
            val x = (pa.getOrNull(i) ?: "0").toIntOrNull() ?: return false
            val y = (pb.getOrNull(i) ?: "0").toIntOrNull() ?: return false
            if (x != y) return x > y
        }
        val sa = ap.drop(1).joinToString("-"); val sb = bp.drop(1).joinToString("-")
        if (sa == sb) return false
        if (sa.isEmpty() || sb.isEmpty()) return sa.isEmpty()
        return naturalCompare(sa, sb) > 0
    }

    /// `localeCompare(…, { numeric: true })`: runs of digits compare as numbers.
    private fun naturalCompare(a: String, b: String): Int {
        val ra = runs(a); val rb = runs(b)
        for (i in 0 until minOf(ra.size, rb.size)) {
            val x = ra[i]; val y = rb[i]
            val nx = x.toBigIntegerOrNull(); val ny = y.toBigIntegerOrNull()
            val c = if (nx != null && ny != null) nx.compareTo(ny) else x.compareTo(y, ignoreCase = true)
            if (c != 0) return c
        }
        return ra.size.compareTo(rb.size)
    }
    private fun runs(s: String): List<String> = Regex("\\d+|\\D+").findAll(s).map { it.value }.toList()
}

/// What a release offers this phone.
data class AppUpdate(val version: String, val apkName: String, val apkUrl: String, val sumsUrl: String)

class UpdateFailure(message: String) : Exception(message)

class AppUpdater private constructor() {
    companion object {
        val shared = AppUpdater()
        const val latestRelease = "https://api.github.com/repos/fjenn/spotless/releases/latest"
        /// How often the quiet check repeats while the app stays open.
        const val quietIntervalMs = 6L * 60 * 60 * 1000

        /// The release's asset for `abis` (the phone's, best first), else the universal APK, with
        /// the SHA256SUMS it is checked against. null: not newer than `current`, or the release
        /// has no Android build (a release without checksums counts as none: nothing unverified
        /// is ever installed).
        fun pick(releaseJson: String, current: String, abis: List<String>): AppUpdate? {
            val release = Json.parseToJsonElement(releaseJson).jsonObject
            val version = (release["tag_name"]?.jsonPrimitive?.content ?: return null).removePrefix("v")
            if (!AppVersion.isNewer(version, current)) return null
            val assets = HashMap<String, String>()
            for (a in release["assets"]?.jsonArray ?: return null) {
                val o = a.jsonObject
                val name = o["name"]?.jsonPrimitive?.content ?: continue
                assets[name] = o["browser_download_url"]?.jsonPrimitive?.content ?: continue
            }
            val sums = assets["SHA256SUMS"] ?: return null
            val names = abis.mapNotNull { abi ->
                when (abi) { "arm64-v8a" -> "arm64"; "armeabi-v7a" -> "armv7"; "x86_64" -> "x86_64"; else -> null }
            }.take(1) + "universal"
            for (n in names) {
                val name = "Spotless-$version-android-$n.apk"
                assets[name]?.let { return AppUpdate(version, name, it, sums) }
            }
            return null
        }

        /// The checksum SHA256SUMS lists for `name` (`<hex>  <file>`, as `shasum -a 256` writes it).
        fun checksum(sums: String, name: String): String? {
            for (line in sums.lines()) {
                val parts = line.trim().split(Regex("\\s+"), limit = 2)
                if (parts.size != 2) continue
                if (parts[1].removePrefix("*").substringAfterLast('/') == name) return parts[0].lowercase()
            }
            return null
        }
    }

    /// The last "Check for updates" outcome, shown under the row; `available` puts Install beside it.
    data class Result(val message: String, val error: Boolean, val available: Boolean)

    /// A newer version, on screen as the banner ("Later" takes it down until the next check).
    var available: AppUpdate? by mutableStateOf(null)
    var checking by mutableStateOf(false)
    var installing by mutableStateOf(false)
    var result: Result? by mutableStateOf(null)

    /// What Install installs (kept when the banner is dismissed, for the Settings row).
    private var pending: AppUpdate? = null
    private var app: AppModel? = null
    private var context: Context? = null
    private var loop: Job? = null
    /// A verified APK waiting for "Install unknown apps" to be allowed, or handed to the installer.
    private var waiting: File? = null
    private var handedOff = false

    private val feed: String get() = (if (BuildConfig.DEBUG) LaunchArguments.string("updateFeed") else null) ?: latestRelease
    private val current: String get() = (if (BuildConfig.DEBUG) LaunchArguments.string("updateVersion") else null) ?: BuildConfig.VERSION_NAME
    /// The quiet check: never in debug builds (unless a test feed is named).
    private val quiet: Boolean get() = !BuildConfig.DEBUG || LaunchArguments.string("updateFeed") != null
    private val updates: File? get() = context?.let { File(it.cacheDir, "updates") }

    /// The first screen is up (`AppContainer.started`): the quiet check now and every 6 h.
    fun start(app: AppModel, context: Context) {
        this.app = app
        this.context = context.applicationContext
        // An APK left from the last update (installed, cancelled or failed).
        if (waiting == null) try { updates?.deleteRecursively() } catch (_: Throwable) {}
        loop?.cancel()
        loop = app.scope.launch {
            while (true) {
                checkQuiet()
                delay(quietIntervalMs)
            }
        }
    }

    fun message(u: AppUpdate): String = "Version ${u.version} is available."

    private suspend fun look(): AppUpdate? {
        val u = withContext(Dispatchers.IO) { pick(text(feed), current, Build.SUPPORTED_ABIS.toList()) }
        if (u != null) { pending = u; available = u }
        return u
    }

    /// Shows the banner if an update exists, stays silent otherwise. With `update_banner` off the
    /// check is skipped entirely.
    suspend fun checkQuiet() {
        if (!quiet || available != null || installing) return
        if (app?.settings?.bool("update_banner", default = true) == false) return
        try { look() } catch (_: Throwable) {} // offline, rate limited: don't nag
    }

    /// Settings › About's "Check for updates": always reports, into `result`.
    suspend fun checkInteractive() {
        if (checking) return
        checking = true
        result = null
        result = try {
            val u = look()
            if (u != null) Result(message(u), error = false, available = true)
            else Result("You're up to date.", error = false, available = false)
        } catch (e: Throwable) {
            Result("Update check failed: ${describe(e)}", error = true, available = false)
        }
        checking = false
    }

    /// "Later": the banner goes; Settings can still install it.
    fun dismiss() { available = null }

    /// Download, verify, and hand the APK to the system's installer.
    fun install() {
        val u = pending ?: return
        val app = app ?: return
        if (installing) return
        installing = true
        app.scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { fetchVerified(u) }
                handOff(file)
            } catch (e: Throwable) {
                installing = false
                app.showToast("Update failed: ${describe(e)}")
            }
        }
    }

    /// The APK in cache/updates, its SHA-256 equal to the one the release's SHA256SUMS lists.
    private fun fetchVerified(u: AppUpdate): File {
        val dir = updates ?: throw UpdateFailure("No place to download to.")
        dir.deleteRecursively()
        if (!dir.mkdirs() && !dir.isDirectory) throw UpdateFailure("No place to download to.")
        val expected = checksum(text(u.sumsUrl), u.apkName) ?: throw UpdateFailure("The release has no checksum for this download.")
        val file = File(dir, u.apkName)
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            open(u.apkUrl).use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                    }
                }
            }
            val got = digest.digest().joinToString("") { String.format("%02x", it) }
            if (got != expected) throw UpdateFailure("The download doesn't match its checksum.")
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
        return file
    }

    private fun handOff(file: File) {
        val ctx = context ?: return
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            // "Install unknown apps" for Spotless, once; back in the app the install goes on (`resumed`).
            waiting = file
            try {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: Throwable) { waiting = null } // no such screen: the installer asks itself
        }
        launchInstaller(file)
    }

    private fun launchInstaller(file: File) {
        val ctx = context ?: return
        try {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
            ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            waiting = file
            handedOff = true
        } catch (e: Throwable) {
            waiting = null
            installing = false
            file.delete()
            app?.showToast("Update failed: ${describe(e)}")
        }
    }

    /// The app is in front again: after the permission screen the install goes on; after the
    /// system's install dialog (it only comes back here when the update was cancelled) Install
    /// is offered again.
    fun resumed() {
        val file = waiting ?: return
        val ctx = context ?: return
        if (handedOff) {
            handedOff = false; waiting = null; installing = false
            return
        }
        if (Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()) launchInstaller(file)
        else { waiting = null; installing = false; file.delete() }
    }

    private fun describe(e: Throwable): String =
        if (e is UpdateFailure) e.message ?: "" else friendlyError(e).ifEmpty { e.message ?: e.toString() }

    private fun open(url: String): java.io.InputStream {
        val c = URL(url).openConnection()
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        if (c is HttpURLConnection) {
            c.setRequestProperty("User-Agent", "Spotless-Android/${BuildConfig.VERSION_NAME}")
            c.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream, */*")
            c.instanceFollowRedirects = true
            if (c.responseCode !in 200..299) throw UpdateFailure("The server answered ${c.responseCode}.")
        }
        return c.getInputStream()
    }

    private fun text(url: String): String = open(url).use { it.readBytes().toString(Charsets.UTF_8) }
}
