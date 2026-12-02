// Home's shelves as a store (not view state), so they can move the moment you play something,
// back a shelf's "Show all" page; offline the core builds them from downloads. The pure helpers are what the tests pin.
package app.spotless.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.spotless.core.CoreClient
import app.spotless.core.PlayContext
import app.spotless.core.Shelf
import app.spotless.core.ShelfItem
import app.spotless.core.SongItem
import app.spotless.core.likedPlaylistId
import app.spotless.core.nowSecs
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext
import kotlin.math.min

class HomeStore(val core: CoreClient) {
    var shelves: List<Shelf> by mutableStateOf(emptyList())
    /// When the shelves last loaded (seconds since 1970; 0 = never, Swift's `Date.distantPast`).
    var loadedAt: Double by mutableStateOf(0.0)
    /// stream: home-tiles-pods — the Podcasts chip's shelves (`podcast_home`).
    var podcastShelves: List<Shelf> by mutableStateOf(emptyList())
    /// stream: audiobooks — the Audiobooks chip (`audiobook_home`).
    var audiobookShelves: List<Shelf> by mutableStateOf(emptyList())

    /// A `smart_home` answer came back (even an empty one): Home stops showing skeletons.
    var loaded by mutableStateOf(false)
    /// The last try threw with nothing on screen: Home shows the error with Reload.
    var failed by mutableStateOf(false)

    /// Loads `smart_home`. Online it retries with the desktop's backoff (2 s doubling, capped at
    /// 30 s) until YouTube's own shelves are in: a Home of only local shelves or moods means
    /// YouTube's part failed (bot wall), and if it failed outright no `home-changed` follows.
    /// Offline the core builds Home from your downloads (`offline_home`): one try, no network.
    suspend fun load(isOffline: () -> Boolean) {
        if (isOffline()) {
            fetch(keepNonEmpty = false)
            return
        }
        var wait = 2_000L
        repeat(6) {
            fetch(keepNonEmpty = true)
            if (complete(shelves) || !coroutineContext.isActive || isOffline()) return
            delay(wait)
            wait = min(wait * 2, 30_000L)
        }
    }

    /// One `smart_home` call. Online an empty answer keeps what's on screen (a partial reload).
    private suspend fun fetch(keepNonEmpty: Boolean) {
        try {
            val got = core.smartHome()
            if (got.isNotEmpty() || !keepNonEmpty || shelves.isEmpty()) { shelves = got; loadedAt = nowSecs() }
            loaded = true
            failed = false
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            failed = shelves.isEmpty()
        }
    }

    /// A context just started: first shortcut tile, now. The core's `home-changed`
    /// (`reason: "played"`) follows and the reload already has the same order.
    fun touch(item: ShelfItem) {
        if (shelves.isEmpty()) return
        shelves = bumped(shelves, context = item) // Home animates the move (Motion.spring)
    }

    /// A song just started: front of "Recently played" (when that shelf lists songs).
    fun touchSong(song: SongItem) {
        if (shelves.isEmpty()) return
        shelves = bumped(shelves, song = song)
    }

    fun shelf(id: String): Shelf? = (shelves + podcastShelves + audiobookShelves).firstOrNull { it.id == id }

    /// stream: audiobooks — the Audiobooks chip: one try; a failure keeps what was there.
    suspend fun loadAudiobooks() {
        val got = tryOrNull { core.audiobookHome() }
        if (!got.isNullOrEmpty()) audiobookShelves = got
    }

    /// The Podcasts chip: never empty in the core (fixed category tiles stand in), so one try.
    suspend fun loadPodcasts() {
        val got = tryOrNull { core.podcastHome() }
        if (!got.isNullOrEmpty()) podcastShelves = got
    }

    // MARK: pure helpers

    companion object {
        /// Liked Songs is "liked" in the core's shortcuts and `VLLM` everywhere else.
        fun key(id: String): String = if (id == "liked") likedPlaylistId else id

        fun complete(shelves: List<Shelf>): Boolean =
            shelves.any { it.source == "youtube" && (it.layout == Shelf.Layout.cards || it.layout == Shelf.Layout.songs) }

        /// The shortcut tile for a started context; null for loose plays (search results, single songs,
        /// radios) that Spotify's grid doesn't show.
        fun shortcut(ctx: PlayContext, thumbnail: String?): ShelfItem? {
            val id = ctx.id
            if (id.isNullOrEmpty()) return null
            val kind = when (ctx.kind) {
                PlayContext.Kind.liked -> "liked"
                PlayContext.Kind.playlist -> if (key(id) == likedPlaylistId) "liked" else "playlist"
                PlayContext.Kind.album -> "album"
                PlayContext.Kind.artist -> "artist"
                PlayContext.Kind.dailyMix -> "daily_mix"
                PlayContext.Kind.audiobook -> "audiobook" // stream: audiobooks
                PlayContext.Kind.radio, PlayContext.Kind.search, PlayContext.Kind.song -> return null
            }
            if (kind == "liked") return ShelfItem(kind = "liked", id = likedPlaylistId, title = "Liked Songs", explicit = false)
            return ShelfItem(kind = kind, id = id, title = ctx.title, thumbnail = thumbnail, explicit = false)
        }

        /// Moves (or adds) `context` to the first shortcut tile (after Liked Songs), keeping at most `limit` tiles. The
        /// core's own tile wins when it has one (its title and art are canonical).
        fun bumped(shelves: List<Shelf>, context: ShelfItem, limit: Int = 8): List<Shelf> {
            val out = shelves.toMutableList()
            val k = key(context.id)
            val i = out.indexOfFirst { it.layout == Shelf.Layout.shortcuts }
            if (i >= 0) {
                val items = out[i].items.toMutableList()
                val at0 = items.indexOfFirst { key(it.id) == k }
                var moved = if (at0 >= 0) items.removeAt(at0) else context
                if (moved.thumbnail == null) moved = moved.copy(thumbnail = context.thumbnail)
                // Liked Songs stays pinned to the first tile (the core's order); the rest follow it.
                val at = if (k != likedPlaylistId && items.firstOrNull()?.let { key(it.id) == likedPlaylistId } == true) 1 else 0
                items.add(at, moved)
                out[i] = out[i].copy(items = items.take(limit))
            } else {
                out.add(0, Shelf(id = "shortcuts", title = "", layout = Shelf.Layout.shortcuts, source = "local", items = listOf(context)))
            }
            return out
        }

        /// Moves (or adds) `song` to the front of a song "Recently played" shelf.
        fun bumped(shelves: List<Shelf>, song: SongItem, limit: Int = 20): List<Shelf> {
            val out = shelves.toMutableList()
            val i = out.indexOfFirst { it.id == "recently_played" }
            if (i < 0 || out[i].items.none { it.kind == "song" }) return shelves
            val items = out[i].items.toMutableList()
            val at0 = items.indexOfFirst { it.id == song.videoId }
            val moved = if (at0 >= 0) items.removeAt(at0)
                else ShelfItem(kind = "song", id = song.videoId, title = song.title, subtitle = song.artists, thumbnail = song.thumbnail,
                               explicit = song.explicit ?: false, song = song)
            items.add(0, moved)
            out[i] = out[i].copy(items = items.take(limit))
            return out
        }

        val podcastKinds: Set<String> = setOf("podcast", "episode", "show")

        /// The "Music" chip: no podcast or episode tiles anywhere, and no shelf left empty by that.
        fun musicOnly(shelves: List<Shelf>): List<Shelf> = shelves.mapNotNull { s0 ->
            if (s0.layout == Shelf.Layout.notice) return@mapNotNull s0
            val s = s0.copy(items = s0.items.filter { !podcastKinds.contains(it.kind) })
            val podcastShelf = s.id.contains("podcast") || s.id.contains("episode")
            if (s.items.isEmpty() || podcastShelf) null else s
        }
    }
}
