// Debug builds only: the entity group's screens over the mock core, for screenshots held against
// the iOS snapshots (android/PORTING.md).
//
//   android/scripts/shot.sh out.png -n app.spotlessmusic.android.entity/app.spotless.gallery.EntityActivity -e page playlist
//   pages: search | search-results | search-suggest | search-videos | charts | new-releases | made-for-you |
//          whats-new | playlist | playlist-find | playlist-sort | editorial | liked | album | artist |
//          discography | shelf | mood | radio | mix | credits | about
//   or any deep link: -e link "encore://playlist/LOCALPLAYLIST:1?find=one" (several, separated by spaces)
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
import app.spotless.app.Route
import app.spotless.app.SheetSubject
import app.spotless.app.Tab
import app.spotless.components.ActionSheet
import app.spotless.components.Marquee
import app.spotless.components.ShareSheet
import app.spotless.core.Discography
import app.spotless.core.FixtureSource
import app.spotless.core.MockCoreClient
import app.spotless.core.likedPlaylistId
import app.spotless.design.ArtworkCache
import app.spotless.design.Detent
import app.spotless.design.NavigationStack
import app.spotless.design.Palette
import app.spotless.design.PresentationBackground
import app.spotless.design.PresentationCornerRadius
import app.spotless.design.PresentationDetents
import app.spotless.design.PresentationDragIndicator
import app.spotless.design.Radius
import app.spotless.design.Sheet
import app.spotless.design.SpotlessTheme
import app.spotless.screens.AboutRecommendationsSheet
import app.spotless.screens.AlbumView
import app.spotless.screens.ArtistView
import app.spotless.screens.ChartsView
import app.spotless.screens.CreditsPresenter
import app.spotless.screens.DailyMixView
import app.spotless.screens.MadeForYouView
import app.spotless.screens.MoodView
import app.spotless.screens.NewReleasesView
import app.spotless.screens.PlaylistView
import app.spotless.screens.RadioView
import app.spotless.screens.SearchResultsView
import app.spotless.screens.SearchView
import app.spotless.screens.ShelfGridView
import app.spotless.screens.WhatsNewView
import app.spotless.shell.SheetGlass
import kotlinx.coroutines.delay

class EntityActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(PlatformColor.TRANSPARENT), SystemBarStyle.dark(PlatformColor.TRANSPARENT))
        super.onCreate(savedInstanceState)
        ArtworkCache.stubbed = intent.getStringExtra("art") != "live"
        Marquee.atRest = true
        ShareSheet.attach(this)
        // The core's pure discography function, as the real client installs it (the chips of the mock's artist).
        try {
            System.loadLibrary("encore_ffi")
            Discography.coreDiscography = { app.spotless.core.ffi.discography(it) }
        } catch (_: Throwable) {}
        val page = intent.getStringExtra("page") ?: "search"
        val links: List<String> = intent.getStringExtra("link")?.split(" ") ?: when (page) {
            "search" -> listOf("encore://search")
            "search-results" -> listOf("encore://search?q=daft%20punk")
            "search-suggest" -> listOf("encore://search?q=daft%20p&suggest=1")
            "search-videos" -> listOf("encore://search?q=daft%20punk&chip=videos")
            "search-podcasts" -> listOf("encore://search?q=huberman&chip=podcasts")
            "charts" -> listOf("encore://charts")
            "new-releases" -> listOf("encore://new-releases")
            "made-for-you" -> listOf("encore://made-for-you")
            "whats-new" -> listOf("encore://whats-new")
            "playlist" -> listOf("encore://playlist/LOCALPLAYLIST:1")
            "playlist-find" -> listOf("encore://playlist/LOCALPLAYLIST:1?find=one")
            "playlist-find-open" -> listOf("encore://playlist/LOCALPLAYLIST:1?find=")
            "playlist-nomatch" -> listOf("encore://playlist/LOCALPLAYLIST:1?find=zzzz")
            "playlist-sort" -> listOf("encore://playlist/LOCALPLAYLIST:1?sort=title")
            "editorial" -> listOf("encore://play/LOCALPLAYLIST:1?index=1&pause=1", "encore://playlist/VLPLhwykgk4XwFlhenPwRXKx3pcOmCYfNe0Q")
            "mfy-playlist" -> listOf("encore://playlist/MFY_DAILY_1")
            "liked" -> listOf("encore://liked")
            "artist" -> listOf("encore://play/LOCALPLAYLIST:1?index=1&pause=1", "encore://artist/UCRr1xG_2WIDs18a6cIiCxeA")
            "discography" -> listOf("encore://discography/UCRr1xG_2WIDs18a6cIiCxeA")
            "discography-singles" -> listOf("encore://discography/UCRr1xG_2WIDs18a6cIiCxeA?filter=singles")
            "shelf" -> listOf("encore://shelf/podcat:1303?title=Comedy")
            "about" -> listOf("encore://about-recommendations")
            else -> emptyList()
        }
        val app = AppModel(MockCoreClient(FixtureSource.assets(this)))
        setContent {
            SpotlessTheme {
                ProvideApp(app) {
                    var ready by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) {
                        app.start()
                        val pool = (app.core as MockCoreClient).pool
                        when (page) {
                            "album" -> pool.firstOrNull { it.albumId != null }?.albumId?.let { app.router.push(Route.Album(it)) }
                            "mood" -> app.router.push(Route.Mood("ggMPOg1uX1JOQWZFeDByc2Jm", "Chill"))
                            "radio" -> pool.firstOrNull()?.let { app.router.push(Route.Radio("song", it.videoId, it.title)) }
                            "mix" -> app.router.push(Route.DailyMix("dailymix:a", "Your Mix 1", "Capital Cities, Justice and more", "mfy:Your Mix 1#0"))
                            "credits" -> { app.router.push(Route.Playlist("LOCALPLAYLIST:1")); pool.firstOrNull()?.let { CreditsPresenter.present(it, app, afterSheet = false) } }
                        }
                        for (l in links) { app.router.handle(l, app); delay(450) }
                        app.toast = null
                        ready = true
                    }
                    Box(Modifier.fillMaxSize().background(Palette.base)) {
                        if (ready) {
                            val tab = app.router.tab
                            NavigationStack(path = app.router.path(tab), onPop = { app.router.pop() }, root = {
                                if (tab == Tab.search) SearchView() else Box(Modifier.fillMaxSize())
                            }) { route ->
                                when (route) {
                                    is Route.Album -> AlbumView(id = route.id)
                                    is Route.Artist -> ArtistView(id = route.id)
                                    is Route.Playlist -> PlaylistView(id = route.id)
                                    is Route.DailyMix -> DailyMixView(id = route.id, title = route.title, subtitle = route.subtitle, art = route.thumbnail)
                                    Route.Liked -> PlaylistView(id = likedPlaylistId)
                                    is Route.Shelf -> ShelfGridView(id = route.id, title = route.title)
                                    is Route.Radio -> RadioView(kind = route.kind, id = route.id, name = route.name)
                                    is Route.SearchResults -> SearchResultsView(query = route.query)
                                    is Route.Mood -> MoodView(params = route.params, title = route.title)
                                    Route.MadeForYou -> MadeForYouView()
                                    Route.WhatsNew -> WhatsNewView()
                                    Route.Charts -> ChartsView()
                                    Route.NewReleases -> NewReleasesView()
                                    else -> Box(Modifier.fillMaxSize())
                                }
                            }
                        }
                    }
                    Sheet(item = app.sheet, onDismiss = { app.sheet = null }) { subject ->
                        PresentationDragIndicator(true)
                        PresentationBackground { SheetGlass() }
                        PresentationCornerRadius(Radius.glassSheet)
                        PresentationDetents(Detent.medium, Detent.large)
                        if (subject == SheetSubject.AboutRecommendations) AboutRecommendationsSheet() else ActionSheet(subject)
                    }
                    CreditsPresenter.Host()
                }
            }
        }
    }
}
