// End-to-end test support (docs/streams/ios-e2e.md). Only active with launch arguments
// (Intent extras on Android, see `LaunchArguments`):
//   -e2eReset YES   wipe the core's database and downloads before the core starts (a fresh user;
//                   the cipher cache stays, it is not user state)
//   -e2e YES        an invisible element `e2e-state` whose state description is the live player /
//                   library state as JSON: the oracle the UI tests read alongside the visible UI.
package app.spotless.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.spotless.core.rounded
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

object E2E {
    val enabled: Boolean get() = LaunchArguments.bool("e2e")

    /// Before `RealCoreClient.start()`. `dataDir`: the core's data folder (`<files>/Encore`).
    fun resetIfAsked(dataDir: File?) {
        if (!LaunchArguments.bool("e2eReset")) return
        val support = dataDir ?: return
        for (name in listOf("encore.sqlite", "encore.sqlite-shm", "encore.sqlite-wal", "Downloads")) {
            try { File(support, name).deleteRecursively() } catch (_: Throwable) {}
        }
        println("ENCORE_E2E reset")
    }

    /// iOS puts the probe in its own 1 pt window above everything, so sheets never hide it. On
    /// Android the Shell agent composes `E2EProbe(app)` last in the root when `E2E.enabled`
    /// (sheets drawn in the same composition don't hide a node from the semantics tree).
    /// TODO(Shell agent): compose `E2EProbe(app)` in the root when `E2E.enabled`.
    fun installProbe(app: AppModel) {}

    private fun num(x: Double): JsonPrimitive = JsonPrimitive(if (x.isFinite()) x else 0.0)

    /// The state oracle's JSON (keys sorted). Reads Compose state, so the probe recomposes on every change.
    fun json(app: AppModel): String {
        val p = app.player
        val q = p.queue
        val lib = app.library.snapshot
        val s = app.settings
        val hang = HangWatch.shared.summary
        val d = sortedMapOf<String, JsonElement>(
            "id" to JsonPrimitive(p.now?.videoId ?: ""),
            "title" to JsonPrimitive(p.now?.title ?: ""),
            "pos" to num((p.position * 10).rounded() / 10),
            "dur" to num((p.duration * 10).rounded() / 10),
            "paused" to JsonPrimitive(p.paused),
            // stream: instant: the last tap's timing (-1 until it happened).
            "loading" to JsonPrimitive(p.loading),
            "tapUiMs" to JsonPrimitive(p.tapUiMs ?: -1),
            "tapAudioMs" to JsonPrimitive(p.tapAudioMs ?: -1),
            "taps" to JsonPrimitive(p.taps),
            "tapId" to JsonPrimitive(p.tapId ?: ""),
            "hangs" to JsonPrimitive(hang.count),
            "worstHangMs" to JsonPrimitive(hang.worstMs),
            "shuffle" to JsonPrimitive(p.shuffle),
            "repeat" to JsonPrimitive(p.repeatMode.rawValue),
            "qi" to JsonPrimitive(q.currentIndex),
            "q" to JsonArray(q.items.map { JsonPrimitive(it.videoId) }),
            "auto" to JsonPrimitive(q.items.withIndex().count { it.index > q.currentIndex && it.value.autoplay == true }),
            "qt" to JsonArray(q.items.map { JsonPrimitive(it.title) }),
            "src" to JsonPrimitive(q.sourceName ?: ""),
            "srcId" to JsonPrimitive(q.sourceId ?: ""),
            "smart" to JsonPrimitive(s.smartShuffle.on),
            "recs" to JsonPrimitive(s.smartShuffle.recIds.size),
            "speed" to num(s.speed),
            "sleep" to JsonPrimitive(s.sleep.mode?.let { "SleepMode(kind: \"${it.kind}\", endsAt: ${it.endsAt?.let { e -> "Optional($e)" } ?: "nil"})" } ?: ""),
            "liked" to JsonArray(lib.likedIds.map { JsonPrimitive(it) }),
            "playlists" to JsonArray(lib.playlists.map { JsonObject(mapOf("count" to JsonPrimitive(it.count), "id" to JsonPrimitive(it.id), "name" to JsonPrimitive(it.name))) }),
            "saved" to JsonArray(lib.saved.map { JsonPrimitive(it.id) }),
            "follows" to JsonArray(app.podcasts.follows.map { JsonPrimitive(it.id) }),
            "mfy" to JsonPrimitive(s.madeForYou.size),
            "explicitFilter" to JsonPrimitive(s.smart.explicitFilter),
            "normalize" to JsonPrimitive(s.audio?.normalize ?: false),
            "crossfade" to JsonPrimitive(s.audio?.crossfadeSecs ?: -1),
            "eq" to JsonPrimitive(s.audio?.eq?.preset ?: ""),
            "eqOn" to JsonPrimitive(s.audio?.eq?.enabled ?: false),
            "import" to JsonPrimitive(app.importOpen),
            "hidden" to JsonArray((lib.hiddenIds ?: emptyList()).map { JsonPrimitive(it) }),
            "dlDone" to JsonPrimitive(app.downloads.done.size),
            "dlActive" to JsonPrimitive(app.downloads.active.size),
            "offline" to JsonPrimitive(app.downloads.offline),
            "nowPlayingOpen" to JsonPrimitive(app.router.nowPlayingOpen),
        )
        p.now?.videoId?.let { e -> app.podcasts.progress[e]?.let { d["epPos"] = num(it.positionSecs) } }
        return JsonObject(d).toString()
    }
}

/// The state oracle. Recomposes on every observed change (position events included).
@Composable
fun E2EProbe(app: AppModel) {
    val json = E2E.json(app)
    // The content description too: `uiautomator dump` prints it (not the state description).
    Box(Modifier.size(1.dp).testTag("e2e-state").semantics { stateDescription = json; contentDescription = json })
}
