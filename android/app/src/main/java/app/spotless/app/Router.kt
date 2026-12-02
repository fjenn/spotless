// Tabs, one navigation path per tab, the full-screen layers, and `spotless://` / `encore://` deep
// links (the desktop `deeplink.rs` hosts — album/artist/playlist — plus screen hosts for screenshots).
package app.spotless.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.spotless.BuildConfig
import app.spotless.core.BrowseItem
import app.spotless.core.BrowseKind
import app.spotless.core.Discography
import app.spotless.core.DownloadCollection
import app.spotless.core.DownloadSettingsPatch
import app.spotless.core.PlayContext
import app.spotless.core.PlaylistViewSort
import app.spotless.core.PodcastShow
import app.spotless.core.SongItem
import app.spotless.core.likedPlaylistId
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.min

enum class Tab {
    home, search, library, create;

    val rawValue: String get() = name
    val title: String
        get() = when (this) { home -> "Home"; search -> "Search"; library -> "Your Library"; create -> "Create" }
}

sealed class Route {
    data class Album(val id: String) : Route()
    data class Artist(val id: String) : Route()
    data class Playlist(val id: String) : Route()
    /// A Home "Your Mix" tile (`dailymix:<artist keys>`, core kind `daily_mix`): id, title,
    /// subtitle, art. Its songs come from `smart_mix`; the tile carries the rest.
    data class DailyMix(val id: String, val title: String, val subtitle: String?, val thumbnail: String?) : Route()
    data object Liked : Route()
    /// A Home shelf's "Show all" grid (gap #27): the `smart_home` shelf id and its title. A route
    /// on the tab's stack, so Back from a page opened in the grid returns to the grid.
    data class Shelf(val id: String, val title: String) : Route()
    /// "Go to … radio" as a page (lane D1's `radio_tracks`): kind (song | artist | album | playlist), id, name.
    data class Radio(val kind: String, val id: String, val name: String?) : Route()
    /// The local listening history (`lib_recent_tracks`).
    data object History : Route()
    /// Listening stats (`listening_stats`): range chips, top artists / tracks / albums, activity.
    data object Stats : Route()
    data class SearchResults(val query: String) : Route()
    data class Mood(val params: String, val title: String) : Route()
    // podcasts
    data class Show(val id: String) : Route()
    data class Episode(val id: String) : Route()
    data object YourEpisodes : Route()
    /// stream: audiobooks — a book page (Internet Archive id).
    data class Audiobook(val id: String) : Route()
    data object NewEpisodes : Route()
    // smart2
    data object MadeForYou : Route()
    data object WhatsNew : Route()
    // Search › Browse (stream ios-sync2)
    data object Charts : Route()
    data object NewReleases : Route()
    // library
    data class Folder(val id: String) : Route()
    // settings
    data object Settings : Route()
    data class SettingsPage(val page: app.spotless.app.SettingsPage) : Route()
}

/// What a `playlist?find=…&sort=…` link asks the playlist page to open with (consumed once).
data class PlaylistFindRequest(val id: String, val query: String? = null, val sort: PlaylistViewSort? = null)

/// What a `discography/<artist id>` link asks the artist page to open (consumed once).
data class DiscographyRequest(val artistId: String, val filter: Discography.Filter? = null)

/// Spotify iOS Settings sub-pages.
enum class SettingsPage(val rawValue: String) {
    account("account"), contentDisplay("content"), playback("playback"), privacy("privacy"), audioQuality("quality"),
    equalizer("eq"), storage("storage"), dataSaver("datasaver"), recoverPlaylists("recover"), about("about"), podcasts("podcasts");

    val title: String
        get() = when (this) {
            account -> "Account"
            contentDisplay -> "Content and display"
            playback -> "Playback"
            privacy -> "Privacy and social"
            audioQuality -> "Media quality"
            equalizer -> "Equalizer"
            storage -> "Storage"
            dataSaver -> "Data-saving and offline"
            recoverPlaylists -> "Recover playlists"
            about -> "About"
            podcasts -> "Podcasts"
        }

    companion object {
        val allCases: List<SettingsPage> = entries
        fun fromRaw(raw: String): SettingsPage? = entries.firstOrNull { it.rawValue == raw }
    }
}

/// A Home "Your Mix" id (`dailymix:<artist keys>`). (Swift: Screens/MadeForYou.swift.)
fun isDailyMixId(id: String): Boolean = id.startsWith("dailymix:")

class Router {
    internal val scope = mainScope()
    var tab: Tab by mutableStateOf(Tab.home)
    var paths: Map<Tab, List<Route>> by mutableStateOf(mapOf(Tab.home to emptyList(), Tab.search to emptyList(), Tab.library to emptyList(), Tab.create to emptyList()))
    var nowPlayingOpen by mutableStateOf(false)
    /// encore://debug: synthetic audio-session events (DebugAudio).
    var debugOpen by mutableStateOf(false)
    var queueOpen by mutableStateOf(false)
    var lyricsOpen by mutableStateOf(false)
    var searchFocused by mutableStateOf(false)
    /// The avatar's side menu (Spotify: What's new, Settings and privacy).
    var sideMenuOpen by mutableStateOf(false)
    var searchQuery by mutableStateOf("")
    /// Deep link `encore://search?q=…&chip=podcasts`: the results chip to start on.
    var searchCategory: String? by mutableStateOf(null)
    /// Deep link `encore://search?q=…&suggest=1`: show the query's typeahead as if just typed.
    var searchSuggest by mutableStateOf(false)
    /// Deep link `encore://home?chip=podcasts`.
    var homeChip: String? by mutableStateOf(null)
    /// Deep link `encore://home?scroll=end`: Home scrolls to its last shelf once loaded (screenshots).
    var homeScrollEnd by mutableStateOf(false)
    /// Deep link `encore://nowplaying?cards=1`: scroll Now Playing to its cards.
    var npShowCards by mutableStateOf(0)
    /// Bumped when the active tab is re-tapped at its root: screens scroll to top.
    var scrollToTopSerial: Map<Tab, Int> by mutableStateOf(emptyMap())
    /// Deep link `spotless://playlist/<id>?find=<q>&sort=<title|artist|album|recent|custom>`: the
    /// playlist page opens with Find in playlist showing (and that query) or in that order.
    var playlistFind: PlaylistFindRequest? by mutableStateOf(null)
    /// Deep link `spotless://discography/<artist id>[?filter=albums|singles|compilations]`.
    var discography: DiscographyRequest? by mutableStateOf(null)

    /// SwiftUI's `binding(_:)` as a getter and a setter: one tab's stack.
    fun path(tab: Tab): List<Route> = paths[tab] ?: emptyList()
    fun setPath(tab: Tab, path: List<Route>) { paths = paths + (tab to path) }

    fun push(r: Route) { setPath(tab, path(tab) + r) }

    /// The system Back on the current tab's stack: true when a page was popped. (Android only: the
    /// Shell agent's `BackHandler` calls it; iOS has the navigation bar and the edge swipe.)
    fun pop(): Boolean {
        val p = path(tab)
        if (p.isEmpty()) return false
        setPath(tab, p.dropLast(1))
        return true
    }

    /// Spotify: re-tapping the active tab pops to root, then scrolls to top. On Search's root the
    /// re-tap also puts the cursor in the search field (gap #31).
    fun select(t: Tab) {
        if (t == tab) {
            if (path(t).isNotEmpty()) setPath(t, emptyList()) else {
                scrollToTopSerial = scrollToTopSerial + (t to ((scrollToTopSerial[t] ?: 0) + 1))
                if (t == Tab.search) searchFocused = true
            }
        } else {
            tab = t
        }
    }

    fun open(item: BrowseItem) {
        when (item.kind) {
            BrowseKind.album -> push(Route.Album(item.id))
            BrowseKind.artist -> push(Route.Artist(item.id))
            BrowseKind.playlist ->
                if (isDailyMixId(item.id)) push(Route.DailyMix(item.id, item.title, item.subtitle, item.thumbnail))
                else push(if (item.id == likedPlaylistId) Route.Liked else Route.Playlist(item.id))
            BrowseKind.song -> {}
            BrowseKind.podcast -> push(Route.Show(item.id))
            BrowseKind.episode -> push(Route.Episode(item.id))
            BrowseKind.audiobook -> push(Route.Audiobook(item.id))
        }
    }

    fun push(show: PodcastShow) { push(Route.Show(show.id)) }

    fun dismissOverlays() {
        nowPlayingOpen = false; queueOpen = false; lyricsOpen = false; sideMenuOpen = false
    }

    /// encore://album/<id>, artist/<id>, playlist/<id>, liked, home, search[?q=], library, nowplaying,
    /// queue, lyrics, create, play/<playlist id>[?index=n&open=1], show/<id>, episode/<id>,
    /// your-episodes, new-episodes, made-for-you, whats-new, folder/<id>, settings[/<page>], import,
    /// sleep, speed, play-episode/<id>[?open=1], playlist/<id>?find=<q>&sort=<order>,
    /// discography/<artist id>[?filter=<chip>]
    fun handle(url: String, app: AppModel) {
        val u = AppUrl.parse(url)
        val scheme = u.scheme?.lowercase()
        if (scheme == null || !appSchemes.contains(scheme)) { openWebLink(u, app); return }
        val host = u.host ?: ""
        val id = u.pathComponents.firstOrNull()
        val q = u.queryItems
        fun param(k: String): String? = q.firstOrNull { it.first == k }?.second
        when (host) {
            "home", "search", "library" -> {
                dismissOverlays()
                val t = if (host == "home") Tab.home else if (host == "search") Tab.search else Tab.library
                tab = t; setPath(t, emptyList())
                if (t == Tab.search) param("q")?.let { searchQuery = it; searchFocused = true }
                if (t == Tab.search && param("chip") == "podcasts") searchCategory = "Podcasts & Shows"
                if (t == Tab.search && param("chip") == "audiobooks") searchCategory = "Audiobooks"
                if (t == Tab.search && param("chip") == "videos") searchCategory = "Videos"
                // `&suggest=1`: the query as if just typed, its suggestions showing (screenshots).
                if (t == Tab.search && param("suggest") == "1") searchSuggest = true
                if (t == Tab.home) param("chip")?.let { homeChip = capitalized(it) }
                if (t == Tab.home && param("scroll") == "end") homeScrollEnd = true
                if (t == Tab.home && param("synchint") == "1") app.devices.forceHint = true // the one-time link hint (screenshots)
                if (t == Tab.search && param("focus") == "1") searchFocused = true
                if (t == Tab.search && param("results") != null) { searchFocused = false; setPath(t, listOf(Route.SearchResults(param("results") ?: ""))) }
                if (t == Tab.library) {
                    app.libraryFilter = param("filter")
                    app.librarySubFilter = param("sub")
                    app.librarySearch = param("q")
                    param("sort")?.let { sort -> LibrarySort.allCases.firstOrNull { it.name == sort }?.let { app.librarySort = it } }
                    if (param("grid") == "1") app.libraryGrid = true
                }
            }
            "album" -> if (id != null) { dismissOverlays(); push(Route.Album(id)) }
            "artist" -> if (id != null) { dismissOverlays(); push(Route.Artist(id)) }
            "playlist" ->
                if (id != null) {
                    dismissOverlays()
                    if (param("find") != null || param("sort") != null) {
                        playlistFind = PlaylistFindRequest(id = id, query = param("find"), sort = param("sort")?.let { PlaylistViewSort.fromRaw(it) })
                    }
                    push(if (id == likedPlaylistId) Route.Liked else Route.Playlist(id))
                }
            "discography" ->
                // The artist page, then its full discography over it (ArtistView pushes it).
                if (id != null) {
                    dismissOverlays()
                    discography = DiscographyRequest(artistId = id, filter = param("filter")?.let { f -> Discography.Filter.entries.firstOrNull { it.rawValue == f } })
                    push(Route.Artist(id))
                }
            "shelf" ->
                if (id != null) {
                    dismissOverlays()
                    tab = Tab.home; setPath(Tab.home, emptyList())
                    push(Route.Shelf(AppUrl.removingPercentEncoding(id) ?: id, param("title") ?: ""))
                }
            "liked" -> { dismissOverlays(); push(Route.Liked) }
            "show" -> if (id != null) { dismissOverlays(); push(Route.Show(AppUrl.removingPercentEncoding(id) ?: id)) }
            "episode" -> if (id != null) { dismissOverlays(); push(Route.Episode(AppUrl.removingPercentEncoding(id) ?: id)) }
            "audiobook" -> if (id != null) { dismissOverlays(); push(Route.Audiobook(AppUrl.removingPercentEncoding(id) ?: id)) } // stream: audiobooks
            "your-episodes" -> { dismissOverlays(); push(Route.YourEpisodes) }
            "new-episodes" -> { dismissOverlays(); push(Route.NewEpisodes) }
            "made-for-you" -> { dismissOverlays(); push(Route.MadeForYou) }
            "whats-new" -> { dismissOverlays(); push(Route.WhatsNew) }
            "charts" -> { dismissOverlays(); tab = Tab.search; push(Route.Charts) }
            "new-releases" -> { dismissOverlays(); tab = Tab.search; push(Route.NewReleases) }
            "history" -> { dismissOverlays(); push(Route.History) } // stream ios-p2: Recents
            "stats" -> { dismissOverlays(); push(Route.Stats) }
            "effects" -> app.sheet = SheetSubject.Effects
            "about-recommendations" -> app.sheet = SheetSubject.AboutRecommendations
            "folder" -> if (id != null) { dismissOverlays(); tab = Tab.library; push(Route.Folder(id)) }
            "settings" -> {
                dismissOverlays()
                push(Route.Settings)
                id?.let { SettingsPage.fromRaw(it) }?.let { push(Route.SettingsPage(it)) }
            }
            "import" -> {
                val params = LinkedHashMap<String, String>()
                for ((k, v) in q) if (v != null && !params.containsKey(k)) params[k] = v
                AppHooks.importFlowHandle?.invoke(params, app)
                app.importOpen = true
            }
            "menu-side" -> sideMenuOpen = true
            "sleep" -> {
                nowPlayingOpen = true
                param("min")?.toIntOrNull()?.let { app.settings.setSleep(minutes = it) }
                app.sheet = SheetSubject.SleepTimer
            }
            "speed" -> { nowPlayingOpen = true; app.sheet = SheetSubject.Speed }
            "chapters" -> { nowPlayingOpen = true; app.sheet = SheetSubject.Chapters }
            "play-episode" -> {
                if (id == null) return
                scope.launch {
                    val e = tryOrNull { app.core.podcastEpisode(id = id) } ?: return@launch
                    app.player.play(listOf(e.song), at = 0, context = PlayContext(kind = PlayContext.Kind.song, id = null, title = e.showTitle))
                    if (param("pause") == "1") { delay(300); app.player.togglePause() }
                    if (param("open") == "1") nowPlayingOpen = true
                }
            }
            "nowplaying" -> { nowPlayingOpen = true; if (param("cards") == "1") npShowCards += 1 }
            "queue" -> {
                nowPlayingOpen = true; queueOpen = true
                if (param("smart") == "1") scope.launch { app.settings.setSmartShuffle(true) }
            }
            "lyrics" -> { nowPlayingOpen = true; lyricsOpen = true }
            "create" -> app.sheet = SheetSubject.Create
            "debug" -> {
                // spotless://debug?audio=<DebugAudio name>: fire it without the menu (on-device checks).
                // Release: a web page must not be able to fire fake audio interruptions.
                if (BuildConfig.DEBUG) {
                    val fired = param("audio")?.let { AppHooks.debugAudioFire?.invoke(it) } ?: false
                    if (!fired) debugOpen = true
                }
            }
            "playsearch" -> {
                // encore://playsearch?q=<query>[&index=n&open=1]: search the real catalogue and play.
                val query = param("q") ?: ""
                val index = (param("index") ?: "0").toIntOrNull() ?: 0
                scope.launch {
                    // Like a user tapping "Try again": YouTube's bot wall fails searches in bursts.
                    var found: List<SongItem> = emptyList()
                    for (attempt in 0 until 5) {
                        if (found.isNotEmpty()) break
                        if (attempt > 0) delay(6_000)
                        found = tryOrNull { app.core.search(query = query) } ?: emptyList()
                    }
                    val songs = found
                    if (songs.isEmpty()) return@launch
                    // A search pick, as tapping that row would: the song, then Autoplay.
                    app.player.playSingle(songs[min(index, songs.size - 1)], from = query)
                    if (param("open") == "1") nowPlayingOpen = true
                }
            }
            "sort" -> app.sheet = SheetSubject.Sort
            "download" -> // encore://download/<collection id>: start downloading it (screenshots, tests)
                if (id != null) {
                    val kind = if (id == likedPlaylistId) "liked" else if (id.startsWith("MPRE")) "album" else "playlist"
                    val title = if (id == likedPlaylistId) "Liked Songs" else id
                    app.downloads.add(DownloadCollection(id = id, kind = kind, title = title))
                    AppHooks.userStartedDownload?.invoke(title)
                }
            "offline" -> app.downloads.set(DownloadSettingsPatch(offlineMode = param("on") != "0"))
            "new-playlist" -> app.sheet = SheetSubject.NewPlaylist
            "new-folder" -> app.sheet = SheetSubject.NewFolder
            "toast" -> app.showToast(param("text") ?: "Added to Liked Songs", action = "Change")
            "menu" -> app.player.current?.let { app.sheet = SheetSubject.Track(it, context = null) }
            "play" -> {
                val pid = id ?: "VLLM"
                val index = (param("index") ?: "0").toIntOrNull() ?: 0
                scope.launch {
                    val page = tryOrNull { app.core.getPlaylist(id = pid) } ?: return@launch
                    app.player.play(page.items, at = index,
                                    context = PlayContext(kind = if (pid == likedPlaylistId) PlayContext.Kind.liked else PlayContext.Kind.playlist, id = pid, title = page.title ?: ""))
                    if (param("pause") == "1") { delay(300); app.player.togglePause() }
                    param("seek")?.toDoubleOrNull()?.let { t -> delay(400); app.player.seek(t) }
                    if (param("smart") == "1") { delay(300); app.settings.setSmartShuffle(true) }
                    if (param("open") == "1") nowPlayingOpen = true
                }
            }
            else -> handleMore(host = host, id = id, param = ::param, app = app, url = u)
        }
    }

    companion object {
        /// The app's own URL schemes: `spotless`, and `encore` from before the rename (kept so older
        /// links, shares and tests keep opening).
        val appSchemes: Set<String> = setOf("spotless", "encore")

        /// Foundation's `.capitalized`: each word's first letter upper, the rest lower.
        internal fun capitalized(s: String): String {
            val sb = StringBuilder()
            var start = true
            for (c in s) {
                sb.append(if (start) c.uppercaseChar() else c.lowercaseChar())
                start = !c.isLetterOrDigit() && c != '\''
            }
            return sb.toString()
        }
    }
}
