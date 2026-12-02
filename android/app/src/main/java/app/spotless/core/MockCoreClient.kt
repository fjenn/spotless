// DEV ONLY: a Kotlin port of the desktop devmock (`ui/src/lib/devmock`). Answers `CoreClient` from
// the captured YouTube Music fixtures (real data, bundled from the desktop's fixtures folder) and
// simulates the player clock, so the shell runs without the Rust core.
//
// Swift spreads the mock over extensions; a Kotlin class is one declaration, so it is a chain of
// abstract classes, one per Swift file, with the same members: `MockCoreState` (this file: the
// world, fixtures, the player's shared pieces) → `MockCoreExtensions` → `MockCoreFeatures` →
// `MockCoreAudiobooks` → `MockCoreE2E` → `MockCoreWire` → `MockCoreClient` (this file: browse,
// library, playback).
package app.spotless.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.serializer
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock as lockWith
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/// Where the devmock fixtures come from (`Bundle` on iOS): `read("album_ram")` answers the JSON
/// text of `album_ram.json`, or null.
fun interface FixtureSource {
    fun read(name: String): String?

    companion object {
        /// A folder of `<name>.json` files.
        fun directory(dir: File): FixtureSource = FixtureSource { name ->
            val f = File(dir, "$name.json")
            if (f.isFile) f.readText() else null
        }

        /// The app's assets: the fixtures sit at the assets root (app/build.gradle.kts).
        fun assets(context: android.content.Context): FixtureSource {
            val assets = context.applicationContext.assets
            return FixtureSource { name ->
                try { assets.open("$name.json").bufferedReader().use { it.readText() } } catch (_: Exception) { null }
            }
        }

        /// The repo's fixtures folder, found by walking up from the working directory (JVM unit tests).
        private fun repoFixtures(): FixtureSource {
            var dir: File? = File("").absoluteFile
            while (dir != null) {
                val f = File(dir, "ui/src/lib/devmock/fixtures")
                if (f.isDirectory) return directory(f)
                dir = dir.parentFile
            }
            return FixtureSource { null }
        }

        /// `Bundle.main`: the app installs `assets(context)`; until then the repo folder.
        @Volatile var default: FixtureSource = repoFixtures()
    }
}

/// `MockCoreClient.MockError.missing(…)`.
class MockError(val missing: String) : Exception("missing(\"$missing\")") {
    companion object { fun missing(what: String): MockError = MockError(what) }
}

class MockLiked(val song: SongItem, val addedAt: Double)
class MockPlaylist(var meta: LibPlaylist, var items: List<SongItem>)

@Serializable private data class RatingPayload(val videoId: String, val rating: Rating)
@Serializable private data class NewReleasesSections(val sections: List<HomeSection>)

/// The world and the pieces every part of the mock shares.
abstract class MockCoreState(val fixtures: FixtureSource) : CoreClient, AccountClient, YouTubeLibraryClient {
    val lock = ReentrantLock()
    @Volatile private var target: CoreEventListener? = null
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    internal var timer: Job? = null
    private val flow = MutableSharedFlow<RawCoreEvent>(extraBufferCapacity = 1024, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val events: SharedFlow<RawCoreEvent> get() = flow

    // world
    private val fx = ConcurrentHashMap<String, String>()
    var pool: List<SongItem> = emptyList()
    var liked: MutableList<MockLiked> = ArrayList()
    var playlists: MutableList<MockPlaylist> = ArrayList()
    /// Deleted playlists, for Undo (MockCoreClient+E2E.kt).
    var mockTrash: MutableMap<String, MockPlaylist> = LinkedHashMap()
    var mockHidden: MutableSet<String> = LinkedHashSet()
    var saved: MutableList<SavedItem> = ArrayList()
    var savedCards: MutableMap<String, BrowseItem> = HashMap()
    var recents: MutableList<RecentContext> = ArrayList()
    var pins: MutableList<String> = arrayListOf(likedPlaylistId, "LOCALPLAYLIST:1")

    // player
    var items: MutableList<SongItem> = ArrayList()
    var current = -1
    var paused = true
    var position: Double = 0.0
    var shuffle = false
    var repeatMode: RepeatMode = RepeatMode.off
    var sourceName: String? = null
    var sourceId: String? = null
    var loadGen = 0
    /// stream: pod-fixes. A start waiting for its stream: mpv refuses a seek before the file is
    /// loaded (state.rs `start_current`), so this mock drops it too. A start offset has to ride
    /// on the play call.
    var resolving = false

    /// Podcasts, audio, smart2, downloads, folders, settings, import (MockCoreClient+Features.kt).
    var fs = MockFeatureState()
    /// Device sync (Core/DeviceSync.swift).
    var sync = MockSyncState()

    /// `latency` simulates the core's round trip in nanoseconds (0 in tests and screenshots).
    var latency: Long = 0
    val now = nowSecs()

    // MARK: fixtures

    fun fixture(name: String): String? = fx[name] ?: fixtures.read(name)?.also { fx[name] = it }

    fun <T> get(name: String, serializer: KSerializer<T>): T? {
        val d = fixture(name) ?: return null
        return try { CoreJson.decodeFromString(serializer, d) } catch (e: Exception) {
            println("[mock] fixture $name failed: $e")
            null
        }
    }
    inline fun <reified T> get(name: String): T? = get(name, serializer<T>())

    fun index(name: String): Map<String, String> = get<Map<String, String>>(name) ?: emptyMap()

    fun buildPool(): List<SongItem> {
        val seen = HashSet<String>()
        val out = ArrayList<SongItem>()
        fun add(list: List<SongItem>?) {
            for (s in list ?: emptyList()) {
                if (seen.contains(s.videoId) || s.thumbnail == null) continue
                seen.add(s.videoId)
                out.add(s.copy(queued = null, queuedEnd = null, autoplay = null))
            }
        }
        for (a in listOf("discovery", "ram", "ok_computer")) add(get<AlbumPage>("album_$a")?.items)
        for (a in listOf("daft_punk", "radiohead")) add(get<ArtistPage>("artist_$a")?.topSongs)
        add(get<List<SongItem>>("search_songs_daft_punk"))
        for (p in listOf("search_daft_punk", "rock", "chart_top")) add(get<PlaylistPage>("playlist_$p")?.items)
        return out
    }

    fun poolSlice(start: Int, n: Int): List<SongItem> {
        if (pool.isEmpty()) return emptyList()
        return (0 until min(n, pool.size)).map { pool[(start + it) % pool.size] }
    }

    fun seedLibrary() {
        val day = 86_400.0
        liked = poolSlice(0, 40).mapIndexed { i, s -> MockLiked(s, now - i.toDouble() * 2 * day - 3600) }.toMutableList()
        data class Seed(val name: String, val desc: String, val from: Int, val n: Int)
        val seeds = listOf(
            Seed("Late Night Drive", "Neon, synths and empty highways.", 30, 60), Seed("Discovery Deep Cuts", "", 0, 14),
            Seed("Rock Classics", "The 90s, loud.", 60, 25), Seed("Focus Flow", "Instrumental-ish things to work to.", 20, 18),
            Seed("Gym", "", 45, 22), Seed("Sunday Morning", "Coffee first.", 12, 12), Seed("Road Trip 2026", "", 80, 33),
            Seed("Robot Rock", "Helmets on.", 5, 9),
        )
        playlists = seeds.mapIndexed { i, s ->
            val songs = poolSlice(s.from, s.n)
            val id = "LOCALPLAYLIST:${i + 1}"
            MockPlaylist(LibPlaylist(id = id, name = s.name, description = s.desc, thumbnail = songs.firstOrNull()?.thumbnail, count = songs.size,
                                     pinned = pins.contains(id), updatedAt = now - (i * 3 + 1).toDouble() * day,
                                     lastPlayedAt = now - (i * 2 + 1).toDouble() * 3600), songs)
        }.toMutableList()
        fun albumCard(slug: String): BrowseItem? {
            val a = get<AlbumPage>("album_$slug") ?: return null
            val id = index("album_index").entries.firstOrNull { it.value == slug }?.key ?: return null
            return BrowseItem(kind = BrowseKind.album, id = id, title = a.title ?: "", subtitle = a.artist, thumbnail = a.thumbnail)
        }
        fun artistCard(slug: String): BrowseItem? {
            val a = get<ArtistPage>("artist_$slug") ?: return null
            return BrowseItem(kind = BrowseKind.artist, id = a.channelId, title = a.name ?: "", subtitle = "Artist", thumbnail = a.thumbnail)
        }
        fun playlistCard(slug: String): BrowseItem? {
            val p = get<PlaylistPage>("playlist_$slug") ?: return null
            val id = index("playlist_index").entries.firstOrNull { it.value == slug }?.key ?: return null
            return BrowseItem(kind = BrowseKind.playlist, id = id, title = p.title ?: "", subtitle = p.subtitle ?: "Playlist", thumbnail = p.thumbnail)
        }
        val savedSeed: List<Pair<BrowseItem?, Double>> = listOf(
            albumCard("discovery") to 3.0, albumCard("ram") to 12.0, albumCard("ok_computer") to 20.0,
            artistCard("daft_punk") to 5.0, artistCard("radiohead") to 30.0, playlistCard("rock") to 15.0, playlistCard("chart_top") to 40.0,
        )
        for ((c, days) in savedSeed) {
            if (c == null) continue
            val kind = SavedKind.entries.firstOrNull { it.rawValue == c.kind.rawValue } ?: continue
            saved.add(SavedItem(id = c.id, kind = kind, title = c.title, subtitle = c.subtitle, thumbnail = c.thumbnail, addedAt = now - days * day))
            savedCards[c.id] = c
        }
        val pl = playlists
        val recentSeed: List<Triple<BrowseItem?, String, Double>> = listOf(
            Triple(albumCard("discovery"), "album", 600.0),
            Triple(BrowseItem(kind = BrowseKind.playlist, id = pl[0].meta.id, title = pl[0].meta.name, subtitle = "Playlist • You", thumbnail = pl[0].meta.thumbnail), "playlist", 3600.0),
            Triple(BrowseItem(kind = BrowseKind.playlist, id = likedPlaylistId, title = "Liked Songs", subtitle = "Playlist"), "liked", 5 * 3600.0),
            Triple(artistCard("radiohead"), "artist", 9 * 3600.0), Triple(playlistCard("rock"), "playlist", day),
            Triple(albumCard("ram"), "album", 2 * day), Triple(albumCard("ok_computer"), "album", 3 * day),
            Triple(BrowseItem(kind = BrowseKind.playlist, id = pl[2].meta.id, title = pl[2].meta.name, subtitle = "Playlist • You", thumbnail = pl[2].meta.thumbnail), "playlist", 4 * day),
            Triple(artistCard("daft_punk"), "artist", 5 * day), Triple(playlistCard("chart_top"), "playlist", 6 * day),
        )
        recents = recentSeed.mapNotNull { (c, kind, ago) -> c?.let { RecentContext(itemId = it.id, kind = kind, card = it, playedAt = now - ago) } }.toMutableList()
    }

    suspend fun pause() { if (latency > 0) delay(latency / 1_000_000) }
    fun <T> withLock(f: () -> T): T = lock.lockWith(f)
    fun isLiked(id: String): Boolean = liked.any { it.song.videoId == id }
    fun withRating(s: SongItem): SongItem = s.copy(rating = if (isLiked(s.videoId)) Rating.like else (s.rating ?: Rating.indifferent))

    // MARK: playback (shared)

    val nowSong: SongItem? get() = items.getOrNull(current)
    val duration: Double get() { val d = nowSong?.seconds ?: 0.0; return if (d > 0) d else 240.0 }

    abstract fun skipReasonsLocked(): Map<String, String>?

    fun queuePayload(): QueueState =
        QueueState(items = items.toList(), currentIndex = current, shuffle = shuffle, repeat = repeatMode, sourceName = sourceName, sourceId = sourceId,
                   skipReasons = skipReasonsLocked())

    fun nowPayload(): NowPlaying? = nowSong?.let {
        NowPlaying(videoId = it.videoId, title = it.title, artists = it.artists, artistId = it.artistId,
                   thumbnail = it.thumbnail, duration = it.duration, album = it.album,
                   rating = if (isLiked(it.videoId)) Rating.like else Rating.indifferent,
                   artistRuns = it.artistRuns, explicit = it.explicit, isEpisode = it.isEpisode,
                   showsLyrics = it.isEpisode != true) // as the core's `lyrics::offered`
    }

    abstract fun startCurrent(at: Double = 0.0)

    // MARK: events

    override fun setListener(listener: CoreEventListener?) { target = listener }

    /// One event, already JSON: to the listener (synchronously, like Swift) and the flow.
    fun emitRaw(name: String, json: String) {
        target?.onEvent(name, json)
        flow.tryEmit(RawCoreEvent(name, json))
    }

    fun <T> emit(name: String, payload: T, serializer: KSerializer<T>) {
        val json = try { CoreJson.encodeToString(serializer, payload) } catch (_: Exception) { return }
        emitRaw(name, json)
    }
    inline fun <reified T> emit(name: String, payload: T) = emit(name, payload, serializer<T>())
}

class MockCoreClient(fixtures: FixtureSource = FixtureSource.default) : MockCoreWire(fixtures) {
    init {
        pool = buildPool()
        seedLibrary()
        seedFeatures()
    }

    companion object {
        /// The account the mock answers once signed in (UI tests can't type a password, and mustn't).
        val mockAccount: YouTubeAccount get() = mockAccountValue
        val mockBooks: List<Audiobook> get() = mockBooksValue
        fun mockTags(artists: String): List<Pair<String, SmartChip.Kind>> = mockTagsFor(artists)
        fun offlineShelves(shelves: List<Shelf>, downloads: List<DownloadCollectionStatus>, done: Set<String>): List<Shelf> =
            mockOfflineShelves(shelves, downloads, done)
    }

    // MARK: browse

    override suspend fun search(query: String): List<SongItem> {
        pause()
        return get("search_songs_daft_punk") ?: emptyList()
    }

    fun slug(q: String): String = if (Regex("radio|ok comp", RegexOption.IGNORE_CASE).containsMatchIn(q)) "radiohead" else "daft_punk"

    override suspend fun searchAll(query: String, recordHistory: Boolean): SearchResults {
        pause()
        return get("search_all_${slug(query)}") ?: SearchResults.empty
    }

    /// The Videos chip reads the captured music-video search; the other chips come from `searchAll`.
    override suspend fun searchPage(query: String, filter: String, continuation: String?): SearchPage {
        if (filter != "videos") return searchPageFromAll(query, filter, continuation)
        pause()
        var page = SearchPage(filter = filter, query = query, songs = emptyList(), items = emptyList(), shows = emptyList(), episodes = emptyList(), continuation = null)
        if (continuation == null) page = page.copy(songs = get("search_videos_daft_punk") ?: emptyList())
        return page
    }

    override suspend fun searchSuggestions(query: String): SearchSuggestions {
        pause()
        return get("search_suggestions_daft_p") ?: SearchSuggestions(queries = emptyList(), items = emptyList())
    }

    override suspend fun getHome(params: String?): HomePage {
        pause()
        return get(if (params == null) "home" else "home_chip") ?: HomePage(chips = emptyList(), sections = emptyList())
    }

    fun shelfItem(c: BrowseItem): ShelfItem =
        ShelfItem(kind = c.kind.rawValue, id = c.id, title = c.title, subtitle = c.subtitle, thumbnail = c.thumbnail,
                  explicit = c.explicit ?: false, song = if (c.kind == BrowseKind.song) c.asSong else null)

    override suspend fun smartHome(): List<Shelf> {
        pause()
        return withLock {
            val shelves = ArrayList<Shelf>()
            val cards = recents.mapNotNull { it.card }
            shelves.add(Shelf(id = "shortcuts", title = "Shortcuts", layout = Shelf.Layout.shortcuts, source = "local",
                              items = cards.take(8).map {
                                  if (it.id == likedPlaylistId) ShelfItem(kind = "liked", id = likedPlaylistId, title = "Liked Songs", explicit = false) else shelfItem(it)
                              }))
            shelves.add(Shelf(id = "recently_played", title = "Recently played", layout = Shelf.Layout.cards, source = "local", items = cards.map(::shelfItem)))
            if (fs.dlNetwork.offline) return@withLock offlineHomeLocked(shelves)
            if (mockLiveMixes) shelves.add(mockDailyMixShelfLocked())
            val home: HomePage? = get("home")
            for ((i, s) in (home?.sections ?: emptyList()).withIndex()) {
                shelves.add(Shelf(id = "yt:${s.kind ?: i.toString()}", title = s.title,
                                  layout = if (s.items.all { it.kind == BrowseKind.song }) Shelf.Layout.songs else Shelf.Layout.cards, source = "youtube",
                                  items = s.items.map(::shelfItem)))
                if (i == 1) {
                    val dp: ArtistPage? = get("artist_daft_punk")
                    val more = dp?.sections?.firstOrNull { it.items.firstOrNull()?.kind == BrowseKind.artist }
                    if (dp != null && more != null) {
                        shelves.add(Shelf(id = "more_like:${dp.channelId}", title = "More like Daft Punk", layout = Shelf.Layout.cards,
                                          source = "youtube", items = more.items.map(::shelfItem)))
                    }
                }
            }
            val albums = saved.filter { it.kind == SavedKind.album }.mapNotNull { savedCards[it.id] }
            shelves.add(Shelf(id = "jump_back_in", title = "Jump back in", layout = Shelf.Layout.cards, source = "local", items = albums.map(::shelfItem)))
            get<NewReleasesSections>("new_releases")?.sections?.firstOrNull()?.let { s ->
                shelves.add(Shelf(id = "new_releases", title = "New releases for you", layout = Shelf.Layout.cards, source = "youtube", items = s.items.map(::shelfItem)))
            }
            shelves
        }
    }

    override suspend fun getMoods(): List<MoodSection> {
        pause()
        return get("moods") ?: emptyList()
    }

    override suspend fun getMoodArt(params: List<String>): Map<String, String> {
        val all: Map<String, String> = get("mood_art") ?: emptyMap()
        return all.filter { params.contains(it.key) }
    }

    override suspend fun getAlbum(id: String): AlbumPage {
        pause()
        val slug = index("album_index")[id] ?: "discovery"
        val page: AlbumPage = get("album_$slug") ?: throw MockError.missing(id)
        return withLock {
            // Signed in, the page answers for the account (like the core); signed out, for this phone.
            page.copy(items = page.items.map(::withRating),
                      inLibrary = if (mockSignedIn) fs.yt.likedPlaylists.contains(page.playlistId ?: "") else saved.any { it.id == id })
        }
    }

    override suspend fun getArtist(id: String): ArtistPage {
        pause()
        val slug = index("artist_index")[id] ?: "daft_punk"
        val page: ArtistPage = get("artist_$slug") ?: throw MockError.missing(id)
        return withLock {
            page.copy(topSongs = page.topSongs.map(::withRating),
                      subscribed = if (mockSignedIn) fs.yt.subscribed.contains(page.channelId) else saved.any { it.id == id })
        }
    }

    override suspend fun getPlaylist(id: String): PlaylistPage {
        pause()
        return withLock {
            mfyPageLocked(id)?.let { return@withLock it }
            ytPageLocked(id)?.let { return@withLock it }
            if (id == likedPlaylistId) {
                return@withLock PlaylistPage(title = "Liked Songs", subtitle = "${liked.size} songs",
                                             items = liked.map { it.song.copy(rating = Rating.like) }, owned = false, collaborative = false)
            }
            playlists.firstOrNull { it.meta.id == id }?.let { p ->
                return@withLock PlaylistPage(title = p.meta.name, subtitle = "${p.items.size} songs", thumbnail = p.items.firstOrNull()?.thumbnail,
                                             description = p.meta.description.ifEmpty { null },
                                             items = p.items.map(::withRating), owned = true, collaborative = false)
            }
            val slug = index("playlist_index")[id] ?: "rock"
            val page: PlaylistPage = get("playlist_$slug") ?: throw MockError.missing(id)
            page.copy(items = page.items.map(::withRating))
        }
    }

    override suspend fun getLyrics(videoId: String, title: String, artists: String, duration: Double?): Lyrics? {
        pause()
        return get("lyrics_one_more_time")
    }

    // MARK: library

    override suspend fun librarySnapshot(): LibrarySnapshot = withLock {
        val lastPlayed = HashMap<String, Double>()
        for (r in recents) lastPlayed[r.itemId] = max(lastPlayed[r.itemId] ?: r.playedAt, r.playedAt)
        LibrarySnapshot(likedIds = liked.map { it.song.videoId }, playlists = playlists.map { it.meta }, saved = saved.toList(),
                        pinnedIds = pins.toList(), lastPlayed = lastPlayed,
                        lastTouched = fs.yt.touched.toMap(),
                        folders = fs.folders.toList(), privateSession = fs.smart.privateSession, hiddenIds = mockHidden.toList())
    }

    override suspend fun recentContexts(limit: Int): List<RecentContext> = withLock { recents.take(limit) }

    override suspend fun setLiked(song: SongItem, liked: Boolean) {
        val on = liked
        if (mockSignedIn) try { rate(videoId = song.videoId, rating = if (on) Rating.like else Rating.indifferent) } catch (_: Exception) {}
        withLock {
            this.liked.removeAll { it.song.videoId == song.videoId }
            if (on) this.liked.add(0, MockLiked(song, nowSecs()))
            for (i in items.indices) if (items[i].videoId == song.videoId) items[i] = items[i].copy(rating = if (on) Rating.like else Rating.indifferent)
        }
        emit("rating", RatingPayload(videoId = song.videoId, rating = if (on) Rating.like else Rating.indifferent))
        emit("library-changed", mapOf("scope" to "liked"))
    }

    override suspend fun setSaved(item: BrowseItem, saved: Boolean) {
        val on = saved
        withLock {
            this.saved.removeAll { it.id == item.id }
            val kind = SavedKind.entries.firstOrNull { it.rawValue == item.kind.rawValue }
            if (on && kind != null) {
                this.saved.add(0, SavedItem(id = item.id, kind = kind, title = item.title, subtitle = item.subtitle,
                                            thumbnail = item.thumbnail, addedAt = nowSecs()))
                savedCards[item.id] = item
            }
        }
        emit("library-changed", mapOf("scope" to "saved"))
    }

    override suspend fun createPlaylist(name: String): LibPlaylist {
        val p = withLock {
            val p = LibPlaylist(id = "LOCALPLAYLIST:${playlists.size + 1}", name = name, description = "", thumbnail = null,
                                count = 0, pinned = false, updatedAt = nowSecs(), lastPlayedAt = null)
            playlists.add(0, MockPlaylist(p, emptyList()))
            p
        }
        emit("library-changed", mapOf("scope" to "playlists"))
        return p
    }

    // MARK: playback

    override suspend fun getQueue(): QueueState = withLock { queuePayload() }
    override suspend fun getPlayback(): PlaybackSnapshot =
        withLock { PlaybackSnapshot(now = nowPayload(), paused = paused, position = position, duration = duration) }

    /// Start (or restart) the current track: the events the desktop emits on a track change.
    ///
    /// stream: instant. With `mockResolveMs <n>` the core's order is played out: the track shows at
    /// once with `loading` (state.rs `show_loading`) and starts `n` ms later, as a stream resolve
    /// would; a newer start cancels a pending one. Without it everything lands at once, as before.
    override fun startCurrent(at: Double) {
        val resolveMs = UserDefaults.standard.integer("mockResolveMs")
        val (np, dur, gen) = withLock {
            // Episodes resume 5 s before the saved position (podcasts.md rules).
            position = if (at == 0.0) resumePositionLocked() else at; paused = resolveMs > 0
            resolving = resolveMs > 0
            loadGen += 1
            Triple(nowPayload(), duration, loadGen)
        }
        if (resolveMs <= 0) {
            if (np != null) emit("now-playing", np)
            emit("duration", mapOf("duration" to dur))
            emit("position", mapOf("position" to withLock { position }))
            emit("playback-state", "playing")
            startTicker()
            return
        }
        if (np != null) emit("now-playing", np.copy(loading = true))
        emit("duration", mapOf("duration" to dur))
        emit("position", mapOf("position" to withLock { position }))
        scope.launch {
            delay(resolveMs.toLong())
            var ok = false
            val np2 = withLock {
                if (gen != loadGen) return@withLock null // the last tap wins
                paused = false
                resolving = false
                ok = true
                nowPayload()
            }
            if (!ok) return@launch
            if (np2 != null) emit("now-playing", np2)
            emit("playback-state", "playing")
            startTicker()
        }
    }

    fun jump(i: Int) {
        val ok = withLock {
            if (items.isEmpty()) return@withLock false
            current = max(0, min(i, items.size - 1))
            true
        }
        if (!ok) return
        emit("queue-changed", withLock { queuePayload() })
        startCurrent()
    }

    fun advance(auto: Boolean) {
        val (cur, count, rep) = withLock { Triple(current, items.size, repeatMode) }
        if (auto && sleepAtTrackEnd()) return
        if (auto && rep == RepeatMode.one) return startCurrent()
        if (cur + 1 < count) return jump(cur + 1)
        if (rep == RepeatMode.all) return jump(0)
        // No music radio after an episode (podcasts.md).
        if (withLock { nowSong?.isEpisode == true }) return
        // Autoplay: append a few pool tracks, as radio continuation would.
        withLock { items.addAll(poolSlice(Random.nextInt(max(pool.size, 1)), 5).map { it.copy(autoplay = true) }) }
        jump(cur + 1)
    }

    override suspend fun playPlaylist(items: List<SongItem>, start: Int, context: PlayContext, shuffle: Boolean, startSecs: Double?) {
        val list = items
        val shuf = shuffle
        withLock {
            var l = list.toMutableList()
            var at = start
            // Podcast up next, as the core builds it (podcasts/upnext.rs, simplified): the episode
            // that was playing, the one picked, and the next one from its list, with its reason.
            if (start in l.indices && l[start].isEpisode == true) {
                val prior = this.items.getOrNull(current)
                val q = ArrayList<SongItem>()
                if (prior != null && prior.isEpisode == true && prior.videoId != l[start].videoId) q.add(prior)
                at = q.size
                q.add(l[start])
                if (start + 1 in l.indices) {
                    val next = l[start + 1]
                    q.add(next.copy(reason = "From ${next.artists}"))
                }
                l = q
            }
            if (shuf && l.firstOrNull()?.isEpisode != true) {
                val head = if (start in l.indices && start > 0) listOf(l.removeAt(start)) else emptyList()
                l = (head + l.shuffled()).toMutableList()
                at = 0
            }
            this.items = l.map { it.copy(queued = null, queuedEnd = null) }.toMutableList()
            this.shuffle = shuf
            sourceName = context.title
            sourceId = if (context.kind == PlayContext.Kind.dailyMix || context.kind == PlayContext.Kind.audiobook) null else context.id // as RealCoreClient sends it
            current = min(at, max(0, this.items.size - 1))
            recents.removeAll { context.id != null && it.itemId == context.id }
            val id = context.id
            if (id != null && context.kind != PlayContext.Kind.search && context.kind != PlayContext.Kind.song) {
                val card = BrowseItem(kind = if (context.kind == PlayContext.Kind.album) BrowseKind.album else if (context.kind == PlayContext.Kind.artist) BrowseKind.artist else BrowseKind.playlist,
                                      id = id, title = context.title, thumbnail = list.firstOrNull()?.thumbnail)
                recents.add(0, RecentContext(itemId = id, kind = context.kind.rawValue, card = card, playedAt = nowSecs()))
            }
        }
        emit("queue-changed", withLock { queuePayload() })
        startCurrent(startSecs ?: 0.0)
    }

    /// A single pick: the song, the user's own queue, then a few Autoplay rows (no context).
    override suspend fun playSingle(song: SongItem, from: String?) {
        withLock {
            val mine = items.drop(current + 1).filter { it.queued == true || it.queuedEnd == true }
            val auto = poolSlice(Random.nextInt(max(pool.size, 1)), 10)
                .filter { it.videoId != song.videoId }
                .map { it.copy(autoplay = true, queued = null, queuedEnd = null) }
            items = (listOf(song) + mine + (if (song.isEpisode == true) emptyList() else auto)).toMutableList()
            shuffle = false
            sourceName = from
            sourceId = null
            current = 0
        }
        emit("queue-changed", withLock { queuePayload() })
        startCurrent()
    }

    override suspend fun playIndex(index: Int) = jump(index)

    override suspend fun startRadio(song: SongItem) {
        val list = listOf(song) + poolSlice(Random.nextInt(max(pool.size, 1)), 25)
        playPlaylist(items = list, start = 0, context = PlayContext(kind = PlayContext.Kind.radio, id = null, title = "${song.title} Radio"), shuffle = false)
    }

    override suspend fun nextTrack() = advance(auto = false)
    override suspend fun prevTrack() {
        val (pos, cur) = withLock { position to current }
        if (pos > 3) startCurrent() else jump(cur - 1)
    }

    override suspend fun togglePause() {
        val p = withLock { paused = !paused; paused }
        emit("playback-state", if (p) "paused" else "playing")
        if (!p) startTicker()
    }

    override suspend fun seek(position: Double) {
        val to = position
        val p = withLock {
            if (resolving) return@withLock null
            this.position = max(0.0, min(to, duration)); this.position
        } ?: return
        emit("position", mapOf("position" to p))
    }

    override suspend fun toggleShuffle() {
        withLock { shuffle = !shuffle }
        emit("queue-changed", withLock { queuePayload() })
    }

    override suspend fun setRepeat(mode: RepeatMode) {
        withLock { repeatMode = mode }
        emit("queue-changed", withLock { queuePayload() })
    }

    override suspend fun addToQueue(items: List<SongItem>, from: String?) {
        val list = items
        withLock {
            var at = current + 1
            while (at < this.items.size && this.items[at].queued == true) at += 1
            this.items.addAll(min(at, this.items.size), list.map { it.copy(queued = true, queuedEnd = true, queuedFrom = from) })
        }
        emit("queue-changed", withLock { queuePayload() })
    }

    override suspend fun playNext(items: List<SongItem>, from: String?) {
        val list = items
        withLock {
            var at = current + 1
            while (at < this.items.size && this.items[at].queued == true && this.items[at].queuedEnd != true) at += 1
            this.items.addAll(min(at, this.items.size), list.map { it.copy(queued = true, queuedFrom = from) })
        }
        emit("queue-changed", withLock { queuePayload() })
    }

    override suspend fun removeFromQueue(index: Int) {
        withLock { if (index in items.indices && index != current) { items.removeAt(index); if (index < current) current -= 1 } }
        emit("queue-changed", withLock { queuePayload() })
    }

    override suspend fun moveInQueue(from: Int, to: Int) {
        withLock {
            if (!(from in items.indices && from > current && to > current)) return@withLock
            val row = items.removeAt(from)
            items.add(min(to, items.size), row)
        }
        emit("queue-changed", withLock { queuePayload() })
    }

    // MARK: ticker

    fun startTicker() {
        withLock {
            if (timer != null) return@withLock
            val ref = WeakReference(this)
            timer = scope.launch {
                while (true) {
                    delay(250)
                    (ref.get() ?: break).tick()
                }
            }
        }
    }

    fun tick() {
        val (p, end) = withLock {
            if (paused || nowSong == null) return@withLock null to false
            position += 0.25 * (if (nowSong?.isEpisode == true) fs.speed else 1.0)
            position to (position >= duration)
        }
        if (p == null) return
        featureTick(position = p)
        if (end) advance(auto = true) else emit("position", mapOf("position" to p))
    }
}
