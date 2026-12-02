// Stream magic-ib (I-B2, SYNC-GAPS §1): models for the desktop commands bridged for the lanes
// P1–P3 (queue restore, smart chips, Enhance, recovered playlists, history and stats, blocked
// artists, folders, playlist cover). Shapes are the core's JSON (api.ts / trackapi.ts).
package app.spotless.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.jsonArray

/// A genre or mood chip over Liked Songs (`smart_tags_liked`; event `smart-tags-changed`).
@Serializable
data class SmartChip(val label: String, val kind: Kind, val videoIds: List<String>) {
    @Serializable enum class Kind { genre, mood; val rawValue: String get() = name }
    val id: String get() = label
}

@Serializable
data class LikedChips(
    val chips: List<SmartChip>,
    /// Liked tracks whose tags are known so far, of `total`.
    val done: Int,
    val total: Int,
) {
    companion object { val empty = LikedChips(emptyList(), 0, 0) }
}

/// Enhance on one playlist (`enhance_*`; event `enhance-changed`): the suggestions shown between rows.
@Serializable
data class EnhanceState(val playlistId: String, val on: Boolean, val recs: List<SongItem>, val at: Long)

/// A deleted playlist that can still be restored (`lib_deleted_playlists`; restore: `lib_playlist_restore`).
@Serializable
data class DeletedPlaylist(
    val id: String,
    val name: String,
    val count: Int,
    val thumbnail: String? = null,
    val deletedAt: Long,
    val purgeAt: Long,
)

/// A context you played from (`recent_play_contexts`, core `polish::context::RecentPlayContext`).
@Serializable
data class RecentPlayContext(
    /// playlist | album | artist | liked | podcast | radio | mix | daily_mix | audiobook
    val kind: String,
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val thumbnail: String? = null,
    /// radio only: the seed's kind when it isn't a song.
    val params: String? = null,
    val plays: Int,
    val playedAt: Long,
)

/// One row of the local listening history (`lib_recent_tracks`).
@Serializable
data class RecentTrack(val song: SongItem, val playedAt: Long, val plays: Int)

/// `[id, position]` / `[day, secs]` pairs, which the core sends as two-element arrays.
@Serializable(with = CorePairSerializer::class)
data class CorePair<A, B>(val first: A, val second: B)

class CorePairSerializer<A, B>(private val a: KSerializer<A>, private val b: KSerializer<B>) : KSerializer<CorePair<A, B>> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("CorePair")
    override fun deserialize(decoder: Decoder): CorePair<A, B> {
        val d = decoder as JsonDecoder
        val arr = d.decodeJsonElement().jsonArray
        return CorePair(d.json.decodeFromJsonElement(a, arr[0]), d.json.decodeFromJsonElement(b, arr[1]))
    }
    override fun serialize(encoder: Encoder, value: CorePair<A, B>) {
        val e = encoder as JsonEncoder
        e.encodeJsonElement(JsonArray(listOf(e.json.encodeToJsonElement(a, value.first), e.json.encodeToJsonElement(b, value.second))))
    }
}

@Serializable
data class TopArtist(val name: String, val id: String? = null, val thumbnail: String? = null, val plays: Int, val secs: Int)

/// The stats page (`listening_stats {since}`).
@Serializable
data class ListeningStats(
    /// Seconds heard, podcast episodes included.
    val secs: Int,
    /// Of those, podcast episodes; and how many distinct episodes.
    val podcastSecs: Int? = null,
    val episodes: Int? = null,
    val prevSecs: Int? = null,
    val plays: Int,
    val songs: Int,
    val newSongs: Int,
    val artists: Int,
    /// Per day: ["2026-11-01", seconds].
    val days: List<CorePair<String, Int>>,
    /// Seconds per local weekday (0 = Sunday) and hour: `hours[day * 24 + hour]` (168).
    val hours: List<Int>,
    val topSongs: List<TopSong>,
    val topArtists: List<TopArtist>,
    val topAlbums: List<TopAlbum>,
    val topPodcasts: List<TopPodcast>? = null,
    val firstAt: Long? = null,
    val streak: Int,
    val bestStreak: Int? = null,
) {
    @Serializable data class TopSong(val song: SongItem, val plays: Int, val secs: Int)
    @Serializable data class TopAlbum(val id: String, val title: String, val artist: String, val thumbnail: String? = null, val plays: Int, val secs: Int)
    /// A show by time heard; `id` is its browse id when its episodes were played from the show.
    @Serializable data class TopPodcast(val id: String? = null, val name: String, val thumbnail: String? = null, val plays: Int, val secs: Int)
}

/// "Don't play this artist" (`block_artist` / `unblock_artist {key}` / `get_blocked_artists`).
@Serializable
data class BlockedArtist(val id: String? = null, val name: String) {
    /// The handle `unblock_artist` takes: the channel id, else the name.
    val key: String get() = id ?: name
}

/// What `lib_folder_delete` removed, for its Undo (`lib_folder_restore {snapshot}`): pass it back unchanged.
@Serializable
data class FolderSnapshot(val folder: Folder, val childFolders: List<CorePair<String, Int>>, val items: List<CorePair<String, Int>>)

/// `set_playlist_cover`: the custom cover (a file URL) and YouTube's own thumbnail.
@Serializable
data class PlaylistCoverResult(val cover: String? = null, val thumbnail: String? = null)

/// A YouTube playlist's next page (`get_playlist_more`).
@Serializable
data class PlaylistMore(val items: List<SongItem>, val continuation: String? = null)
