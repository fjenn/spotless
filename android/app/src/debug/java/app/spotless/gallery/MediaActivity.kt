// Debug builds only: the media screens (podcasts, audiobooks, listening stats, speed & pitch) over
// the mock core, one per `-e page <name>`, to hold against the iOS snapshots. See android/PORTING.md.
//
//   android/scripts/shot.sh out.png -n app.spotlessmusic.android.media/app.spotless.gallery.MediaActivity -e page show
//   pages: show | episode | your-episodes | new-episodes | search-podcasts | audiobook | stats |
//          stats-activity | effects | effects-slowed | speed | chapters | episode-sheet | np-cards
//   extras: -e id <show / episode / book id>, -e q <search words>, -e scroll <dp> (stats)
package app.spotless.gallery

import android.graphics.Color as PlatformColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.spotless.app.AppModel
import app.spotless.app.ProvideApp
import app.spotless.app.SheetSubject
import app.spotless.components.ActionSheet
import app.spotless.components.Marquee
import app.spotless.components.ShareSheet
import app.spotless.core.CorePair
import app.spotless.core.FixtureSource
import app.spotless.core.ListeningStats
import app.spotless.core.MockCoreClient
import app.spotless.core.PlayContext
import app.spotless.core.PlaybackEffects
import app.spotless.design.Alert
import app.spotless.design.ArtworkCache
import app.spotless.design.ButtonRole
import app.spotless.design.Detent
import app.spotless.design.DialogButton
import app.spotless.design.ForegroundStyle
import app.spotless.design.LocalOverlayBackdrop
import app.spotless.design.Material
import app.spotless.design.Palette
import app.spotless.design.PresentationBackground
import app.spotless.design.PresentationCornerRadius
import app.spotless.design.PresentationDetents
import app.spotless.design.PresentationDragIndicator
import app.spotless.design.Radius
import app.spotless.design.ScrollView
import app.spotless.design.Sheet
import app.spotless.design.Space
import app.spotless.design.SpotlessTheme
import app.spotless.design.material
import app.spotless.screens.AudiobookView
import app.spotless.screens.BookChaptersCard
import app.spotless.screens.ChaptersSheet
import app.spotless.screens.EffectsSheet
import app.spotless.screens.EpisodeAboutCard
import app.spotless.screens.EpisodeListKind
import app.spotless.screens.EpisodeListView
import app.spotless.screens.EpisodeView
import app.spotless.screens.PodcastSearchResultsView
import app.spotless.screens.ShowView
import app.spotless.screens.SpeedSheet
import app.spotless.screens.StatsActivity
import app.spotless.screens.StatsRange
import app.spotless.screens.StatsView
import app.spotless.screens.installPodcastHooks
import app.spotless.screens.playEpisodes
import kotlinx.coroutines.delay
import java.util.Calendar
import java.util.Locale

class MediaActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(PlatformColor.TRANSPARENT), SystemBarStyle.dark(PlatformColor.TRANSPARENT))
        super.onCreate(savedInstanceState)
        // Deterministic covers and titles at rest, as in the iOS snapshot tests.
        ArtworkCache.stubbed = intent.getStringExtra("art") != "live"
        Marquee.atRest = true
        ShareSheet.attach(this)
        installPodcastHooks()
        val page = intent.getStringExtra("page") ?: "show"
        val id = intent.getStringExtra("id")
        val q = intent.getStringExtra("q") ?: "huberman"
        val app = AppModel(MockCoreClient(FixtureSource.assets(this)))
        setContent {
            SpotlessTheme {
                ProvideApp(app) {
                    var ready by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) {
                        app.start()
                        setup(page, app)
                        app.toast = null
                        ready = true
                    }
                    Box(Modifier.fillMaxSize().background(Palette.base)) {
                        if (ready) Page(page, id, q, app)
                    }
                    Sheets(app)
                    val c = app.confirm
                    Alert(c?.title ?: "", c != null, { app.confirm = null }, message = c?.message,
                        buttons = listOf(DialogButton("Cancel", ButtonRole.cancel), DialogButton(c?.action ?: "", ButtonRole.destructive) { c?.run?.invoke() }))
                }
            }
        }
    }
}

private const val episode = "1rn_Clc-MM0"
private const val show = "MPSPPLPNW_gerXa4Pc8S2qoUQc5e8Ir97RLuVW"

/** What each iOS snapshot test does before it captures. */
private suspend fun setup(page: String, app: AppModel) {
    val core = app.core as MockCoreClient
    when (page) {
        "effects", "effects-slowed" -> {
            val songs = core.pool.take(20)
            app.player.play(songs, at = 0, context = PlayContext(kind = PlayContext.Kind.playlist, id = "LOCALPLAYLIST:1", title = "Late Night Drive"))
            delay(300)
            if (!app.player.paused) app.player.togglePause()
            if (page == "effects-slowed") app.setEffects(PlaybackEffects.presets[1].effects)
            app.sheet = SheetSubject.Effects
        }
        "speed", "chapters", "np-cards" -> {
            val e = core.podcastEpisode(id = episode)
            playEpisodes(app, listOf(e), at = 0)
            delay(300)
            if (!app.player.paused) app.player.togglePause()
            if (page == "chapters") {
                app.podcasts.loadChapters(episode, duration = app.player.duration)
                val list = app.podcasts.chapters[episode] ?: emptyList()
                if (list.size > 1) app.player.seek(list[1].startSecs + 5)
                delay(300)
                app.sheet = SheetSubject.Chapters
            }
            if (page == "speed") app.sheet = SheetSubject.Speed
        }
        "episode-sheet" -> app.sheet = SheetSubject.Episode(core.podcastEpisode(id = "wbJ_Q1xsDHg"))
    }
}

/** The glass the Shell puts behind sheets (RootView.swift `SheetGlass`). */
@Composable
private fun SheetGlass() {
    Box(Modifier.fillMaxSize().material(LocalOverlayBackdrop.current, Material.ultraThin).background(Color(0xFF1C1C1C).copy(alpha = 0.78f)))
}

/** RootView.swift's sheet switch, for the subjects these screens own or open. */
@Composable
private fun Sheets(app: AppModel) {
    Sheet(item = app.sheet, onDismiss = { app.sheet = null }) { subject ->
        PresentationDragIndicator(true)
        PresentationBackground { SheetGlass() }
        PresentationCornerRadius(Radius.glassSheet)
        when (subject) {
            SheetSubject.Speed -> { PresentationDetents(Detent.height(420.dp)); SpeedSheet() }
            SheetSubject.Chapters -> { PresentationDetents(Detent.medium, Detent.large); ChaptersSheet() }
            SheetSubject.Effects -> { PresentationDetents(Detent.large); EffectsSheet() }
            else -> { PresentationDetents(Detent.medium, Detent.large); ActionSheet(subject) }
        }
    }
}

@Composable
private fun Page(page: String, id: String?, q: String, app: AppModel) {
    when (page) {
        "show", "episode-sheet" -> ShowView(id = id ?: show)
        "episode" -> EpisodeView(id = id ?: episode)
        "your-episodes" -> EpisodeListView(kind = EpisodeListKind.saved)
        "new-episodes" -> EpisodeListView(kind = EpisodeListKind.new)
        "search-podcasts" -> PodcastSearchResultsView(query = q, modifier = Modifier.statusBarsPadding().padding(top = 110.dp))
        "audiobook" -> AudiobookView(id = id ?: MockCoreClient.mockBooks[0].id)
        "stats" -> StatsView()
        // ParityGapsTests.testStatsActivity: the charts on fixed data and a fixed "now".
        "stats-activity" -> ForegroundStyle(Palette.text) {
            ScrollView(Modifier.fillMaxSize().statusBarsPadding()) { StatsActivity(stats = fixedStats, range = StatsRange.month, modifier = Modifier.padding(vertical = 60.dp), now = fixedNow.time) }
        }
        "np-cards" -> ScrollView(Modifier.fillMaxSize().statusBarsPadding()) {
            Column(Modifier.padding(vertical = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.l)) {
                EpisodeAboutCard()
                BookChaptersCard()
            }
        }
        else -> ShowView(id = id ?: show) // the page under the speed / chapters / effects sheets
    }
}

private val fixedNow: Calendar get() = Calendar.getInstance().apply { clear(); set(2026, Calendar.NOVEMBER, 16, 12, 0) }
private val fixedStats: ListeningStats
    get() {
        val days = (0 until 30).mapNotNull { back ->
            if (back % 7 == 3) return@mapNotNull null
            val d = fixedNow.apply { add(Calendar.DAY_OF_MONTH, -back) }
            CorePair(String.format(Locale.US, "%04d-%02d-%02d", d.get(Calendar.YEAR), d.get(Calendar.MONTH) + 1, d.get(Calendar.DAY_OF_MONTH)), 600 + (back * 53 % 13) * 300)
        }.reversed()
        val hours = (0 until 168).map { i ->
            val h = i % 24
            (if (h in 19..23) 1200 else if (h in 7..9) 500 else if (h in 13..16) 300 else 0) + (if (i / 24 == 5 && h >= 19) 900 else 0)
        }
        return ListeningStats(secs = days.sumOf { it.second }, prevSecs = 40_000, plays = 412, songs = 180, newSongs = 37, artists = 64,
            days = days, hours = hours, topSongs = emptyList(), topArtists = emptyList(), topAlbums = emptyList(), firstAt = 1_700_000_000, streak = 4, bestStreak = 21)
    }
