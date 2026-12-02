// Stream magic-ib: what the entity pages need beyond Models.kt. The playlist footer's
// recommendations (api.ts `Recommendation`), the in-playlist find and sort, and the artist
// discography (the core's).
package app.spotless.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import java.text.Normalizer

/// One "Recommended" row under your own playlist (`playlist_recommendations`).
@Serializable
data class Recommendation(
    val song: SongItem,
    /// How many of the playlist's seed songs recommended it.
    val votes: Int,
    /// The seed titles that did.
    val because: List<String>,
    /// `listening`: the playlist had nothing to seed from, so these come from what you play.
    val basis: String? = null,
)

private val marks = Regex("\\p{M}+")
/// `.caseInsensitive, .diacriticInsensitive` folding.
internal fun foldForCompare(s: String): String = marks.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase()

/// `compare(_:options: [.caseInsensitive, .numeric, .diacriticInsensitive])`: digit runs compare by value.
internal fun localizedNumericCompare(x: String, y: String): Int {
    val a = foldForCompare(x); val b = foldForCompare(y)
    var i = 0; var j = 0
    while (i < a.length && j < b.length) {
        if (a[i].isDigit() && b[j].isDigit()) {
            var ie = i; while (ie < a.length && a[ie].isDigit()) ie++
            var je = j; while (je < b.length && b[je].isDigit()) je++
            val na = a.substring(i, ie).trimStart('0'); val nb = b.substring(j, je).trimStart('0')
            if (na.length != nb.length) return na.length.compareTo(nb.length)
            val c = na.compareTo(nb)
            if (c != 0) return c
            i = ie; j = je
        } else {
            val c = a[i].compareTo(b[j])
            if (c != 0) return c
            i++; j++
        }
    }
    return (a.length - i).compareTo(b.length - j)
}

/// The order a playlist page shows its rows in (Spotify iOS: Sort by). `custom` is the list's own
/// order. Remembered per playlist on this phone.
enum class PlaylistViewSort(val rawValue: String) {
    custom("custom"), title("title"), artist("artist"), album("album"), recentlyAdded("recent");

    val id: String get() = rawValue
    // Swift's `title` property; the entry `title` shadows that name here.
    val label: String
        get() = when (this) {
            custom -> "Custom order"
            title -> "Title"
            artist -> "Artist"
            album -> "Album"
            recentlyAdded -> "Recently added"
        }

    /// The core's `PlaylistSort` name for this order (YouTube stores it on playlists you own).
    val server: String
        get() = when (this) {
            custom -> "default"
            title -> "title"
            artist -> "artist"
            album -> "album"
            recentlyAdded -> "newest"
        }

    /// `items` in this order. `addedAt` (videoId → when it was added) feeds Recently added; without
    /// it the list's own order is taken as oldest first. Ties keep the list's order (stable).
    fun apply(items: List<SongItem>, addedAt: Map<String, Long>? = null): List<SongItem> {
        fun by(key: (SongItem) -> String): List<SongItem> =
            items.sortedWith { x, y -> localizedNumericCompare(key(x), key(y)) } // sortedWith is stable
        return when (this) {
            custom -> items
            title -> by { it.title }
            artist -> by { it.artists }
            album -> by { it.album ?: "" }
            recentlyAdded -> {
                if (addedAt == null) return items.reversed()
                items.withIndex().sortedWith { a, b ->
                    val x = addedAt[a.value.videoId] ?: 0; val y = addedAt[b.value.videoId] ?: 0
                    if (x == y) b.index.compareTo(a.index) else y.compareTo(x)
                }.map { it.value }
            }
        }
    }

    companion object {
        val allCases: List<PlaylistViewSort> = entries
        fun fromRaw(raw: String): PlaylistViewSort? = entries.firstOrNull { it.rawValue == raw }

        /// The options a list offers: Liked Songs is already newest first and has no custom order.
        fun options(liked: Boolean): List<PlaylistViewSort> = if (liked) listOf(recentlyAdded, title, artist, album) else allCases

        private fun key(playlistId: String) = "ios_playlist_sort.$playlistId"
        fun stored(forPlaylistId: String, defaults: UserDefaults = UserDefaults.standard): PlaylistViewSort? =
            defaults.string(key(forPlaylistId))?.let { fromRaw(it) }
        fun store(s: PlaylistViewSort?, forPlaylistId: String, defaults: UserDefaults = UserDefaults.standard) {
            if (s != null) defaults.set(s.rawValue, key(forPlaylistId)) else defaults.removeObject(key(forPlaylistId))
        }
    }
}

/// Find in playlist: case-insensitive over title, artists and album (the desktop's `matchSong`).
fun matchSong(s: SongItem, q: String): Boolean {
    val n = q.trim(' ', '\t')
    if (n.isEmpty()) return true
    val needle = foldForCompare(n)
    return listOf(s.title, s.artists, s.album ?: "").any { foldForCompare(it).contains(needle) }
}

// MARK: lane D1's commands (radio page, credits)

/// A radio as a playlist page, before anything plays (`radio_tracks`; api `RadioPage`).
@Serializable
data class RadioPage(
    val title: String,
    /// The radio playlist YouTube answered with; play it as the queue's source so Autoplay stays on it.
    val playlistId: String,
    val seed: SongItem? = null,
    val thumbnail: String? = null,
    /// "With <artists>".
    val description: String? = null,
    val items: List<SongItem>,
)

/// "Show credits" (`song_credits`): role sections ("Written by") with their people.
@Serializable
data class SongCredits(
    val sections: List<Section>,
    /// The label that supplied the data (Spotify's "Source").
    val source: String? = null,
    val people: List<Row>,
) {
    @Serializable data class Person(val name: String, val artistId: String? = null)
    @Serializable data class Section(val title: String, val people: List<Person>)
    /// One row per person with every role they had, in credit order (the core's
    /// `credits::credit_people`): the Now Playing card.
    @Serializable data class Row(val name: String, val artistId: String? = null, val roles: List<String>)
}

// MARK: discography

/// An artist's discography in Spotify's chips, from the core (`crates/core/src/discography.rs`,
/// shared with the desktop): release types, compilations, Popular releases and the card lines.
/// Every list is newest first; an empty one is a chip to leave out.
@Serializable
data class Discography(
    val popular: List<Release>,
    val all: List<Release>,
    val album: List<Release>,
    val single: List<Release>,
    val compilation: List<Release>,
    /// Shown on the full page; not the core's.
    @Transient val artistName: String = "",
) {
    @Serializable
    data class Release(
        val item: BrowseItem,
        val type: String,
        val year: Int,
        /// "1997 • Album", "Latest Release • Single".
        val line: String,
    ) {
        val id: String get() = item.id
    }

    enum class Filter {
        popular, albums, singles, compilations;

        val rawValue: String get() = name
        val id: String get() = name
        val title: String
            get() = when (this) {
                popular -> "Popular releases"
                albums -> "Albums"
                singles -> "Singles and EPs"
                compilations -> "Compilations"
            }
    }

    fun items(f: Filter): List<Release> = when (f) {
        Filter.popular -> popular
        Filter.albums -> album
        Filter.singles -> single
        Filter.compilations -> compilation
    }

    /// The chips worth showing (a filter with nothing in it is left out).
    val filters: List<Filter> get() = Filter.entries.filter { items(it).isNotEmpty() }

    @Serializable
    private data class Args(val albums: List<BrowseItem>, val singles: List<BrowseItem>, val topSongs: List<SongItem>)

    companion object {
        val empty = Discography(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())

        /// The UniFFI free function `discography(argsJson:)` (crates/ffi/src/lib.rs): pure, no
        /// running core needed. The core adapter installs it at start (`CoreBridge.discography`);
        /// until then `build` answers `.empty`, as Swift does when the call fails.
        @Volatile var coreDiscography: ((String) -> String)? = null

        /// The core's `discography` for these release cards and top songs (pure, no running core
        /// needed, so the mock client gets the same chips).
        fun build(albums: List<BrowseItem>, singles: List<BrowseItem>, topSongs: List<SongItem>, artistName: String = ""): Discography {
            val f = coreDiscography ?: return empty
            return try {
                val out = f(CoreJson.encodeToString(Args.serializer(), Args(albums, singles, topSongs)))
                CoreJson.decodeFromString(serializer(), out).copy(artistName = artistName)
            } catch (_: Exception) { empty }
        }

        /// From an artist page's own shelves (no extra requests).
        fun of(page: ArtistPage): Discography =
            build(albums = page.shelf("albums")?.items ?: emptyList(), singles = page.shelf("singles")?.items ?: emptyList(),
                  topSongs = page.topSongs, artistName = page.name ?: "")
    }
}

/// The collection meta line, as the desktop writes it (`collections/format.ts`): "7 songs, 25 min
/// 6 sec", "30 songs, 1 hr 32 min"; playlists (`approx`) say "about 3 hr 30 min" past an hour, and
/// long lists round to "about 11 hr".
object CollectionMeta {
    fun total(secs: Int, count: Int, approx: Boolean = false): String {
        if (secs <= 0) return ""
        val h = secs / 3600; val m = secs % 3600 / 60; val s = secs % 60
        if (h == 0) return if (s > 0) "$m min $s sec" else "$m min"
        if (count > 100 || h >= 10) return "about ${if (m >= 30) h + 1 else h} hr"
        val exact = if (m > 0) "$h hr $m min" else "$h hr"
        return if (approx) "about $exact" else exact
    }

    fun songs(songs: List<SongItem>, count: Int? = null, approx: Boolean = false): String {
        val n = count ?: songs.size
        if (n <= 0) return ""
        val label = if (n == 1) "1 song" else "${n.formatted()} songs"
        val d = total(songs.sumOf { it.seconds }.toInt(), count = n, approx = approx)
        return if (d.isEmpty()) label else "$label, $d"
    }
}
