// Kotlin mirrors of the desktop UI contract (`ui/src/lib/api.ts`). Same JSON on the wire: the
// UniFFI core hands these payloads over as JSON, and the mock decodes the devmock fixtures with
// them, so field names and casing follow api.ts exactly.
package app.spotless.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ArtistRun(val text: String, val id: String? = null)

@Serializable
enum class Rating { like, dislike, indifferent; val rawValue: String get() = name }

@Serializable
data class SongItem(
    @SerialName("video_id") val videoId: String,
    val title: String,
    val artists: String,
    @SerialName("artist_id") val artistId: String? = null,
    @SerialName("artist_runs") val artistRuns: List<ArtistRun>? = null,
    val album: String? = null,
    @SerialName("album_id") val albumId: String? = null,
    val duration: String? = null,
    @SerialName("play_count") val playCount: String? = null,
    val thumbnail: String? = null,
    val rating: Rating? = null,
    val queued: Boolean? = null,
    @SerialName("queued_end") val queuedEnd: Boolean? = null,
    @SerialName("queued_from") val queuedFrom: String? = null,
    val autoplay: Boolean? = null,
    val unavailable: Boolean? = null,
    val explicit: Boolean? = null,
    @SerialName("is_video") val isVideo: Boolean? = null,
    /// Podcast episode row (`episodeSong`): speed + 15 s skips in Now Playing, no music radio.
    @SerialName("is_episode") val isEpisode: Boolean? = null,
    /// The other version of this track (#442): a song's music video, or a video's song.
    val counterpart: String? = null,
    @SerialName("counterpart_thumbnail") val counterpartThumbnail: String? = null,
    /// The row's id inside a YouTube playlist (`playlistSetVideoId`): what removing or moving it takes.
    @SerialName("set_video_id") val setVideoId: String? = null,
    /// Why the core put this episode next (podcast up next). The queue sheet shows it in place of the show name.
    val reason: String? = null,
) {
    val id: String get() = videoId

    /// One you queued: "Play next" (`queued`) or "Add to queue" (`queued_end`). Both are the
    /// queue's "Next in queue" block and both go on Clear queue, as on the desktop.
    val isQueued: Boolean get() = queued == true || queuedEnd == true

    /// Duration in seconds parsed from "m:ss" / "h:mm:ss".
    val seconds: Double
        get() {
            val d = duration ?: return 0.0
            return d.split(":").filter { it.isNotEmpty() }.fold(0.0) { acc, p -> acc * 60 + (p.toDoubleOrNull() ?: 0.0) }
        }
}

/// `podcast` (show `MPSP…`) and `episode` (its videoId) come from explore surfaces and search's Top
/// result (api.ts `ExploreItem`); `Router.open` takes them to the show and episode pages.
@Serializable
enum class BrowseKind { song, playlist, album, artist, podcast, episode, audiobook; val rawValue: String get() = name }

@Serializable
data class BrowseItem(
    val kind: BrowseKind,
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val thumbnail: String? = null,
    val duration: String? = null,
    val albumId: String? = null,
    val artistRuns: List<ArtistRun>? = null,
    val playCount: String? = null,
    val explicit: Boolean? = null,
) {
    val asSong: SongItem
        get() = SongItem(
            videoId = id, title = title, artists = artistRuns?.joinToString(", ") { it.text } ?: subtitle ?: "",
            albumId = albumId, duration = duration, thumbnail = thumbnail, explicit = explicit,
            artistRuns = artistRuns, artistId = artistRuns?.firstOrNull { it.id != null }?.id,
        )
}

@Serializable data class HomeChip(val title: String, val params: String)
@Serializable data class HomeSection(val title: String, val kind: String? = null, val items: List<BrowseItem>)
@Serializable data class HomePage(val chips: List<HomeChip>, val sections: List<HomeSection>)

@Serializable
data class SearchResults(
    val top: List<BrowseItem>,
    val songs: List<BrowseItem>,
    val albums: List<BrowseItem>,
    val artists: List<BrowseItem>,
    val playlists: List<BrowseItem>,
) {
    companion object { val empty = SearchResults(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()) }
}

@Serializable
data class SearchSuggestions(val queries: List<Query>, val items: List<BrowseItem>) {
    @Serializable data class Query(val text: String, val history: Boolean)
}

/// `kind`: the core's shelf kind (`albums`, `singles`, `videos`, `featured`, `playlists`, `fans`, `other`).
@Serializable data class ArtistCarousel(val title: String, val kind: String? = null, val items: List<BrowseItem>)

@Serializable
data class AlbumPage(
    val title: String? = null,
    val artist: String? = null,
    val artistId: String? = null,
    val artistThumbnail: String? = null,
    val subtitle: String? = null,
    val secondSubtitle: String? = null,
    val description: String? = null,
    val thumbnail: String? = null,
    val items: List<SongItem>,
    val explicit: Boolean? = null,
    val playlistId: String? = null,
    val inLibrary: Boolean,
    val sections: List<ArtistCarousel>? = null,
)

@Serializable
data class ArtistPage(
    val name: String? = null,
    val thumbnail: String? = null,
    val description: String? = null,
    val subscribers: String? = null,
    val monthlyListeners: String? = null,
    val channelId: String,
    val subscribed: Boolean,
    val topSongs: List<SongItem>,
    /// The artist's full top-songs playlist (Appears on reads it).
    val topSongsId: String? = null,
    val sections: List<ArtistCarousel>,
) {
    /// The shelf the core marked `kind` (`albums`, `singles`, …).
    fun shelf(kind: String): ArtistCarousel? = sections.firstOrNull { it.kind == kind }
}

@Serializable
data class PlaylistPage(
    val title: String? = null,
    val subtitle: String? = null,
    val thumbnail: String? = null,
    val description: String? = null,
    val cover: String? = null,
    val items: List<SongItem>,
    val owned: Boolean,
    val collaborative: Boolean,
    /// `PUBLIC` / `PRIVATE` / `UNLISTED`: one of your YouTube playlists (null for anything else).
    val privacy: String? = null,
)

@Serializable
data class ShelfItem(
    val kind: String,
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val thumbnail: String? = null,
    val explicit: Boolean,
    val song: SongItem? = null,
    val params: String? = null,
    val color: String? = null,
    /// `episode` shortcut tiles (magic-d4): how far in (0...1) a started episode is, and whether
    /// it's a new, unplayed episode of a followed show (the blue dot).
    val progress: Double? = null,
    val newEpisode: Boolean? = null,
)

@Serializable
data class Shelf(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val layout: Layout,
    val source: String,
    val items: List<ShelfItem>,
) {
    /// `notice`: offline Home's "You're offline" header (title + subtitle, no items).
    @Serializable enum class Layout { shortcuts, cards, songs, moods, notice; val rawValue: String get() = name }
}

@Serializable data class Mood(val title: String, val params: String, val color: String? = null)
@Serializable data class MoodSection(val title: String, val items: List<Mood>)

@Serializable
data class LyricLine(@SerialName("time_ms") val timeMs: Int? = null, val text: String)

@Serializable
data class Lyrics(
    val source: String,
    val provider: String,
    val synced: Boolean,
    val instrumental: Boolean,
    val lines: List<LyricLine>,
    /// The song's lyrics offset (set on the desktop, `set_lyrics_offset`): positive shows lines later.
    @SerialName("offset_ms") val offsetMs: Int? = null,
    /// Its source picked by hand (or its timing nudged): the ⋯ menu ticks `provider`, not Automatic.
    val pinned: Boolean? = null,
) {
    /// Index of the line being sung at `seconds`, offset applied (the desktop's `activeLine`), or
    /// null before the first cue and for unsynced lyrics.
    fun activeIndex(at: Double): Int? {
        if (!synced || instrumental) return null
        val ms = (at * 1000).toLong() - (offsetMs ?: 0)
        val i = lines.indexOfLast { (it.timeMs?.toLong() ?: Long.MAX_VALUE) <= ms }
        return if (i < 0) null else i
    }
}

@Serializable
enum class RepeatMode { off, all, one; val rawValue: String get() = name }

@Serializable
data class QueueState(
    val items: List<SongItem>,
    val currentIndex: Int,
    val shuffle: Boolean? = null,
    val repeat: RepeatMode? = null,
    val sourceName: String? = null,
    val sourceId: String? = null,
    /// videoId → why playback steps over the row (explicit | unavailable | offline).
    val skipReasons: Map<String, String>? = null,
) {
    companion object { val empty = QueueState(items = emptyList(), currentIndex = -1) }
}

@Serializable
data class NowPlaying(
    val videoId: String,
    val title: String,
    val artists: String,
    val artistId: String? = null,
    val thumbnail: String? = null,
    val duration: String? = null,
    val album: String? = null,
    val rating: Rating? = null,
    // System Now Playing: every artist, the "E" badge, podcast skips, no scrubber on a live
    // broadcast. All optional: older cores and the fixtures don't send them.
    val artistRuns: List<ArtistRun>? = null,
    val explicit: Boolean? = null,
    val isEpisode: Boolean? = null,
    val live: Boolean? = null,
    /// stream: pod-fixes. false: no lyrics card or full-screen lyrics; an episode shows its chapters
    /// and description instead (core `lyrics::offered`). Missing means a song.
    val showsLyrics: Boolean? = null,
    /// stream: instant. Shown the moment it was picked, ahead of its audio (state.rs
    /// `show_loading`): the play buttons show their loading state until the track starts.
    val loading: Boolean? = null,
)

@Serializable
data class PlaybackSnapshot(val now: NowPlaying? = null, val paused: Boolean, val position: Double, val duration: Double)

// Library (Rust `library.rs`): local, no account.
@Serializable
data class LibPlaylist(
    val id: String,
    val name: String,
    val description: String,
    /// A cover the user picked (a file path, `set_playlist_cover`); else `thumbnail` stands in.
    val cover: String? = null,
    val thumbnail: String? = null,
    val count: Int,
    val pinned: Boolean,
    val updatedAt: Double,
    val lastPlayedAt: Double? = null,
    val folderId: String? = null,
)

@Serializable enum class SavedKind { album, playlist, artist; val rawValue: String get() = name }

@Serializable
data class SavedItem(
    val id: String,
    val kind: SavedKind,
    val title: String,
    val subtitle: String? = null,
    val thumbnail: String? = null,
    val addedAt: Double,
)

@Serializable
data class RecentContext(val itemId: String, val kind: String, val card: BrowseItem? = null, val playedAt: Double)

@Serializable
data class LibrarySnapshot(
    val likedIds: List<String>,
    val playlists: List<LibPlaylist>,
    val saved: List<SavedItem>,
    val pinnedIds: List<String>,
    val lastPlayed: Map<String, Double>,
    /// Likes and playlist edits (`lib_touched`): Recents sorts by the later of this and `lastPlayed`.
    val lastTouched: Map<String, Double>? = null,
    val folders: List<Folder>? = null,
    val privateSession: Boolean? = null,
    /// Songs hidden everywhere ("Hide song"): greyed, and playback steps over them.
    val hiddenIds: List<String>? = null,
) {
    companion object { val empty = LibrarySnapshot(emptyList(), emptyList(), emptyList(), emptyList(), emptyMap()) }
}

/// One row of an own playlist (`lib_playlist_entries`): the row id is what removal and reordering use.
@Serializable
data class PlaylistEntry(val rowId: Long, val position: Long, val addedAt: Long, val song: SongItem) {
    val id: Long get() = rowId
}

/// Liked Songs' id: the same as YouTube's Liked Music (`LIKED_ID` in api.ts).
const val likedPlaylistId = "VLLM"
