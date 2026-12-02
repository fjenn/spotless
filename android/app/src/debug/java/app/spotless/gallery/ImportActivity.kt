// Debug builds only: the Spotify import screens over the mock core, one state per `-e page <name>`,
// set up as ImportSnapshotTests / ImportReviewTests do (see android/PORTING.md).
//
//   android/scripts/shot.sh out.png -n app.spotlessmusic.android.import/app.spotless.gallery.ImportActivity -e page welcome
//   pages: welcome | link | guide | link-error | export | profile-preview | export-preview | single-preview |
//          progress | done | review | check | choose | settled | done-reimport
package app.spotless.gallery

import android.graphics.Color as PlatformColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.spotless.app.AppModel
import app.spotless.app.ProvideApp
import app.spotless.components.Marquee
import app.spotless.core.FixtureSource
import app.spotless.core.ImportResult
import app.spotless.core.ImportSnapshot
import app.spotless.core.MockCoreClient
import app.spotless.design.ArtworkCache
import app.spotless.design.Palette
import app.spotless.design.SpotlessTheme
import app.spotless.screens.ImportFlow
import app.spotless.screens.ImportOnboarding
import app.spotless.screens.choose
import app.spotless.screens.openCheck
import app.spotless.screens.openReview
import kotlinx.coroutines.delay

class ImportActivity : ComponentActivity() {
    private val link = "https://open.spotify.com/user/alex"

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(PlatformColor.TRANSPARENT), SystemBarStyle.dark(PlatformColor.TRANSPARENT))
        super.onCreate(savedInstanceState)
        ArtworkCache.stubbed = intent.getStringExtra("art") != "live"
        Marquee.atRest = true
        ImportFlow.install()
        val page = intent.getStringExtra("page") ?: "welcome"
        val app = AppModel(MockCoreClient(FixtureSource.assets(this)))
        setContent {
            SpotlessTheme {
                ProvideApp(app) {
                    var ready by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) {
                        app.start()
                        app.toast = null
                        setup(page, app)
                        ready = true
                    }
                    Box(Modifier.fillMaxSize().background(Palette.base)) {
                        if (ready) ImportOnboarding()
                    }
                }
            }
        }
    }

    /// The export read and matched on the mock core, sitting in review (ImportReviewTests.review).
    private suspend fun review(app: AppModel) {
        val f = ImportFlow.shared
        f.live = false
        (app.core as MockCoreClient).importStepMs = 10
        f.readFile("/tmp/my_spotify_data.zip", app)
        f.start(app)
        repeat(40) { if (app.core.importStatus()?.phase != "review") delay(150) }
        f.snapshot = app.core.importStatus()
        f.openReview(app)
    }

    private suspend fun setup(page: String, app: AppModel) {
        val f = ImportFlow.shared
        f.reset()
        when (page) {
            "link" -> { f.handle(mapOf("step" to "link"), app); f.link = link }
            "guide" -> { f.handle(mapOf("step" to "link"), app); f.guide = true }
            "link-error" -> {
                f.handle(mapOf("step" to "link"), app)
                f.link = "not a link"
                f.error = "That link didn't work. In Spotify, use Share › Copy link."
            }
            "export" -> f.handle(mapOf("step" to "export"), app)
            "profile-preview" -> { f.link = link; f.read(app) }
            "export-preview" -> f.readFile("/tmp/my_spotify_data.zip", app)
            "single-preview" -> {
                f.link = link; f.read(app)
                f.preview = f.preview?.let { it.copy(lists = it.lists.take(1), profile = null) }
                f.picked = setOf(0)
            }
            "progress" -> {
                f.link = link
                f.live = false // freeze a mid-import state (and skip step animations)
                f.read(app)
                f.start(app)
                f.snapshot = f.snapshot?.copy(done = 120, matched = 112, check = 5, missing = 3, recent = listOf(
                    ImportSnapshot.R(title = "One More Time", artists = "Daft Punk", tier = "matched", thumbnail = null),
                    ImportSnapshot.R(title = "Karma Police", artists = "Radiohead", tier = "check", thumbnail = null)))
            }
            "done" -> {
                f.link = link
                f.read(app)
                f.live = false
                f.start(app)
                val snap = f.snapshot ?: return
                f.snapshot = snap.copy(phase = "done", results = snap.lists.map {
                    ImportResult(kind = it.kind, name = it.name, id = "LOCALPLAYLIST:1", local = true, added = 25, missing = 1, removed = 0)
                })
                f.step = ImportFlow.Step.done
            }
            "review" -> review(app)
            "check" -> { review(app); f.openCheck(app) }
            "choose" -> { review(app); f.openCheck(app); f.choosing = f.rows.firstOrNull() }
            "settled" -> {
                review(app)
                f.openCheck(app)
                val rows = f.rows
                f.choose(rows[0], rows[0].candidates[1], app) // another candidate
                f.choose(rows[1], null, app)                  // left out
                f.choose(rows[2], rows[2].pick, app)          // looks right
            }
            "done-reimport" -> {
                review(app)
                val s = f.snapshot ?: return
                f.snapshot = s.copy(phase = "done", results = listOf(
                    ImportResult(kind = "liked", name = "Liked Songs", id = "VLLM", local = true, added = 0, missing = 0, removed = 0),
                    ImportResult(kind = "playlist", name = s.lists[1].name, id = "LOCALPLAYLIST:1", local = true, added = 1, missing = 0, removed = 0, updated = true),
                    ImportResult(kind = "playlist", name = s.lists[2].name, id = "LOCALPLAYLIST:2", local = true, added = 31, missing = 2, removed = 0),
                ))
                f.step = ImportFlow.Step.done
            }
            else -> {}
        }
    }
}
