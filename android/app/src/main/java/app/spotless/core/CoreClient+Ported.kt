// Desktop features ported to the phone (parity audit): Settings › Podcasts (SponsorBlock, ad-free
// YouTube versions, OPML), the lyrics ⋯ menu (source picker, timing), Spotify track/album/artist
// links, and Export library. Models here; the real core's calls are in RealCoreClient.kt and the
// mock's answers in the mock's files.
package app.spotless.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/// Core `podcasts::api::PodcastSettings` (camelCase).
@Serializable
data class PodcastSettings(val sponsorblock: Boolean, val sponsorblockCategories: List<String>)

/// Core `podcasts::api::ImportReport`.
@Serializable
data class OpmlImportReport(val found: Int, val added: Int, val alreadyFollowed: Int)

/// Core `lyrics::ProviderInfo`.
@Serializable
data class LyricsProvider(val id: String, val name: String, val on: Boolean)

/// Core `import::Resolved`: what a Spotify link is on YouTube Music.
@Serializable(with = SpotifyResolvedSerializer::class)
sealed class SpotifyResolved {
    class Song(val song: SongItem) : SpotifyResolved()
    class Album(val id: String) : SpotifyResolved()
    class Artist(val id: String) : SpotifyResolved()
    /// Playlists and profiles go to the import.
    data object Playlist : SpotifyResolved()

    override fun equals(other: Any?): Boolean = when {
        this is Song && other is Song -> song.videoId == other.song.videoId
        this is Album && other is Album -> id == other.id
        this is Artist && other is Artist -> id == other.id
        this is Playlist && other is Playlist -> true
        else -> false
    }
    override fun hashCode(): Int = when (this) {
        is Song -> song.videoId.hashCode()
        is Album -> id.hashCode()
        is Artist -> id.hashCode() + 1
        Playlist -> 0
    }
}

object SpotifyResolvedSerializer : KSerializer<SpotifyResolved> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("SpotifyResolved")
    override fun deserialize(decoder: Decoder): SpotifyResolved {
        val d = decoder as JsonDecoder
        val obj = d.decodeJsonElement().jsonObject
        fun str(k: String): String = obj.getValue(k).jsonPrimitive.also { require(it.isString) }.content
        return when (str("kind")) {
            "song" -> SpotifyResolved.Song(d.json.decodeFromJsonElement(SongItem.serializer(), obj.getValue("song")))
            "album" -> SpotifyResolved.Album(str("id"))
            "artist" -> SpotifyResolved.Artist(str("id"))
            else -> SpotifyResolved.Playlist
        }
    }
    override fun serialize(encoder: Encoder, value: SpotifyResolved) = throw UnsupportedOperationException("SpotifyResolved is decode-only")
}

/// Core `library::ExportReport`.
@Serializable
data class LibraryExportReport(val path: String, val likedSongs: Int, val playlists: Int)

/// SponsorBlock's categories, in the desktop's order and wording (settings `SB_CATEGORIES`).
data class SponsorBlockCategory(val id: String, val label: String)
val sponsorBlockCategories: List<SponsorBlockCategory> = listOf(
    SponsorBlockCategory("sponsor", "Sponsor"), SponsorBlockCategory("selfpromo", "Self-promotion"),
    SponsorBlockCategory("interaction", "Interaction reminder"), SponsorBlockCategory("intro", "Intro"),
    SponsorBlockCategory("outro", "Outro"), SponsorBlockCategory("preview", "Preview / recap"),
    SponsorBlockCategory("music_offtopic", "Non-music section"), SponsorBlockCategory("filler", "Filler"),
)
