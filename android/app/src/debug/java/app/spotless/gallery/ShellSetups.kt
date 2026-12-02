// Debug builds only: what the iOS snapshot tests' `setup:` closures do (EncoreTests/*.swift), by
// name, for ShellActivity's `-e setup <name>`; and the views some tests host on their own.
package app.spotless.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.spotless.app.AppModel
import app.spotless.app.Route
import app.spotless.app.SettingsPage
import app.spotless.app.SheetSubject
import app.spotless.core.BrowseItem
import app.spotless.core.BrowseKind
import app.spotless.core.DownloadCollectionStatus
import app.spotless.core.DownloadProgress
import app.spotless.core.EpisodeSort
import app.spotless.core.MockYouTubeState
import app.spotless.core.PlayContext
import app.spotless.core.PlaybackEffects
import app.spotless.core.QueueState
import app.spotless.core.SongItem
import app.spotless.core.likedPlaylistId
import app.spotless.core.sponsorBlockCategories
import app.spotless.design.Palette
import app.spotless.design.Space
import app.spotless.playback.VideoStore
import app.spotless.screens.CreditsPresenter
import app.spotless.shell.CreditsCard
import app.spotless.shell.NPArtwork
import kotlinx.coroutines.delay
import java.net.HttpCookie

val standalonePages = setOf("credits-card", "video-inline", "video-peek")

private const val discovery = "MPREb_7ltM34kr0mH"

private suspend fun waitUntil(timeout: Long = 4000, cond: () -> Boolean) {
    var t = 0L
    while (!cond() && t < timeout) { delay(100); t += 100 }
}

private suspend fun firstSong(app: AppModel): SongItem? = runCatching { app.core.getPlaylist(id = "LOCALPLAYLIST:1").items.firstOrNull() }.getOrNull()

private suspend fun signIn(app: AppModel) {
    runCatching { app.account.complete(with = listOf(HttpCookie("SAPISID", "s").apply { domain = ".youtube.com"; path = "/" })) }
}

private suspend fun playDiscovery(app: AppModel) {
    val a = app.core.getAlbum(id = discovery)
    app.player.play(a.items, at = 0, context = PlayContext(kind = PlayContext.Kind.album, id = discovery, title = a.title ?: ""))
    delay(400)
    app.player.togglePause()
    delay(200)
}

private suspend fun playEpisode(app: AppModel, paused: Boolean = true) {
    val show = app.core.podcastFollows().first()
    val page = app.core.podcastShow(id = show.id, sort = EpisodeSort.newest)
    val e = page.episodes.first()
    app.player.play(page.episodes.map { it.song }, at = 0, context = PlayContext(kind = PlayContext.Kind.song, id = null, title = e.showTitle))
    waitUntil { app.player.current?.videoId == e.id }
    if (paused) app.player.togglePause()
    waitUntil { VideoStore.shared.episodeSrc != null }
}

suspend fun shellSetup(name: String, app: AppModel) {
    val core = app.core
    when (name) {
        // BrowseTests.testLibraryWithYouTubeAccount
        "yt-account" -> { signIn(app); waitUntil(2000) { app.account.youtube.playlists.isNotEmpty() } }
        // ParityGapsTests
        "edit-playlist" -> app.sheet = SheetSubject.EditPlaylist("LOCALPLAYLIST:1")
        "edit-account-playlist" -> { signIn(app); delay(600); app.sheet = SheetSubject.EditPlaylist(MockYouTubeState.ownedId) }
        "effects-slowed" -> { app.setEffects(PlaybackEffects.presets[1].effects); app.sheet = SheetSubject.Effects }
        // SyncActionsSnapshotTests
        "radio" -> firstSong(app)?.let { app.router.push(Route.Radio("song", it.videoId, it.title)) }
        "credits" -> firstSong(app)?.let { CreditsPresenter.present(it, app, afterSheet = false) }
        // PodcastSnapshotTests
        "chapters" -> {
            app.podcasts.loadChapters("1rn_Clc-MM0", duration = app.player.duration)
            val list = app.podcasts.chapters["1rn_Clc-MM0"] ?: emptyList()
            if (list.size > 1) app.player.seek(list[1].startSecs + 5)
            delay(300)
            app.sheet = SheetSubject.Chapters
        }
        "episode-sheet" -> app.sheet = SheetSubject.Episode(core.podcastEpisode(id = "wbJ_Q1xsDHg"))
        "np-track-sheet" -> app.player.current?.let { app.sheet = SheetSubject.Track(it, context = null) }
        "queue-upnext" -> {
            val rows = ArrayList<SongItem>()
            for (f in core.podcastFollows().take(3)) rows += core.podcastShow(id = f.id, sort = EpisodeSort.newest).episodes.take(2).map { it.song }
            delay(500)
            val cur = app.player.current ?: return
            val next = rows[0].copy(reason = "From ${rows[0].artists}")
            val follow = rows[2].copy(reason = "Because you follow ${rows[2].artists}", autoplay = true)
            val pop = rows[3].copy(reason = "Popular in Business · ${rows[3].artists}", autoplay = true)
            app.player.queue = QueueState(items = listOf(rows[1], cur, next, follow, pop), currentIndex = 1, sourceName = cur.artists)
            app.router.handle("encore://queue", app)
        }
        // VideoTests
        "switch-to-video" -> { playDiscovery(app); VideoStore.shared.attach(app) }
        "np-video" -> {
            playDiscovery(app)
            VideoStore.shared.attach(app)
            VideoStore.shared.pick(true)
            waitUntil { app.player.current?.isVideo == true && VideoStore.shared.switching == null }
            app.player.togglePause()
        }
        "np-episode-video" -> { VideoStore.shared.attach(app); playEpisode(app) }
        "video-fullscreen" -> {
            VideoStore.shared.attach(app)
            playEpisode(app)
            app.player.current?.videoId?.let { app.podcasts.loadChapters(it, duration = maxOf(app.player.duration, 3600.0)) }
            delay(600)
            VideoStore.shared.enterFullscreen()
        }
        // LibrarySnapshotTests / MagicICSnapshotTests
        "pinned" -> app.library.setPinned(BrowseItem(kind = BrowseKind.album, id = app.library.snapshot.saved.first { "${it.kind}" == "album" }.id, title = "Discovery"), true)
        "shelf-all" -> { delay(600); app.home.shelves.firstOrNull { it.items.size >= 3 && "${it.layout}" == "cards" }?.let { app.router.push(Route.Shelf(it.id, it.title)) } }
        // ParityGaps2Tests
        "offline-nothing" -> {
            runCatching { core.downloadsRemove(id = "LOCALPLAYLIST:1") }
            app.downloads.refresh()
            app.router.handle("encore://offline?on=1", app)
            delay(600)
        }
        "your-shows" -> app.podcasts.refresh()
        "liked-empty" -> {
            for (id in app.library.likedIds.toList()) runCatching { core.setLiked(SongItem(videoId = id, title = "", artists = ""), liked = false) }
            app.library.refresh()
            app.router.handle("encore://liked", app)
            delay(800)
        }
        // ParityPortTests
        "podcasts-all" -> {
            runCatching { core.podcastSetSettings(sponsorblock = true, categories = sponsorBlockCategories.map { it.id }) }
            app.router.push(Route.Settings)
            app.router.push(Route.SettingsPage(SettingsPage.podcasts))
        }
        // SettingsSnapshotTests
        "signed-in" -> signIn(app)
        "recover" -> {
            runCatching { core.deletePlaylist(id = "LOCALPLAYLIST:2") }
            app.library.refresh()
            app.router.handle("encore://settings/recover", app)
        }
        "eq-rock" -> { app.settings.setEqPreset("Rock"); delay(200) }
        // PlaylistSmartsTests
        "enhanced" -> {
            runCatching { core.enhanceSet(playlistId = "LOCALPLAYLIST:8", on = true, len = 9) }
            app.router.setPath(app.router.tab, emptyList())
            delay(300)
            app.router.push(Route.Playlist("LOCALPLAYLIST:8"))
        }
        // DownloadSnapshotTests
        "downloading" -> {
            val liked = runCatching { core.getPlaylist(id = likedPlaylistId).items }.getOrDefault(emptyList())
            app.downloads.snapshot = app.downloads.snapshot.copy(collections = app.downloads.snapshot.collections + DownloadCollectionStatus(
                id = likedPlaylistId, kind = "liked", title = "Liked Songs", total = liked.size, done = 12, failed = 0, bytes = 0.0, addedAt = 0.0))
            app.downloads.done = app.downloads.done + liked.take(2).map { it.videoId }
            app.downloads.active = app.downloads.active + liked.drop(2).take(2).associate { it.videoId to DownloadProgress(videoId = it.videoId, done = 1.0, total = 3.0) }
        }
        "collection-sheet" -> app.sheet = SheetSubject.Collection(BrowseItem(kind = BrowseKind.playlist, id = "LOCALPLAYLIST:1", title = "Late Night Drive", subtitle = "Playlist • Alex"))
        // PlayerChromeTests.testOfflineBarNoConnection
        "no-connection" -> app.downloads.snapshot = app.downloads.snapshot.copy(network = app.downloads.snapshot.network.copy(online = false, offline = true))
        // Screens no test shoots.
        "mood" -> app.router.push(Route.Mood("ggMPOg1uX1JOQWZFeDByc2Jm", "Chill"))
        "audiobook" -> app.router.push(Route.Audiobook("pride_and_prejudice_librivox"))
        "history-top" -> { app.router.handle("encore://history", app); delay(500) }
        "album" -> firstSong(app)?.albumId?.let { app.router.push(Route.Album(it)) }
        // Other sheets the tests reach by hand.
        "add-to-playlist" -> firstSong(app)?.let { app.sheet = SheetSubject.AddToPlaylist(listOf(it)) }
        "add-songs" -> app.sheet = SheetSubject.AddSongs("LOCALPLAYLIST:1", "Late Night Drive")
        "new-playlist" -> app.sheet = SheetSubject.NewPlaylist
        "album-sheet" -> firstSong(app)?.albumId?.let { app.sheet = SheetSubject.Collection(BrowseItem(kind = BrowseKind.album, id = it, title = "Discovery", subtitle = "Album • Daft Punk")) }
        "artist-sheet" -> app.sheet = SheetSubject.Collection(BrowseItem(kind = BrowseKind.artist, id = "UCRr1xG_2WIDs18a6cIiCxeA", title = "Daft Punk", subtitle = "Artist"))
    }
}

/** The views VideoTests / SyncActionsSnapshotTests host on their own. */
@Composable
fun Standalone(page: String, app: AppModel) {
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        app.start()
        when (page) {
            "credits-card" -> {
                app.router.handle("encore://play/LOCALPLAYLIST:1?index=0&pause=1", app)
                delay(850)
            }
            else -> { VideoStore.shared.attach(app); playEpisode(app) }
        }
        ready = true
    }
    Box(Modifier.fillMaxSize().background(Palette.base)) {
        if (!ready) return@Box
        when (page) {
            "credits-card" -> Column(Modifier.fillMaxSize()) {
                Spacer(Modifier.weight(1f)); CreditsCard(); Spacer(Modifier.weight(1f))
            }
            // A 402 x 460 window 200 pt down, no safe area.
            else -> Box(Modifier.offset(y = 200.dp).fillMaxWidth().height(460.dp).background(Color(0xFF404040)), contentAlignment = Alignment.Center) {
                NPArtwork(fallback = null, video = true, peek = if (page == "video-peek") -130f else 0f, chrome = page == "video-inline",
                    modifier = Modifier.padding(horizontal = Space.xl))
            }
        }
    }
}
