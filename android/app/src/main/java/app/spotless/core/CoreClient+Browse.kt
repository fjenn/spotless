// Stream ios-sync2: Search › Browse's Charts and New releases pages, a genre/mood page as titled
// shelves, and the artist page's Appears on (`get_charts`, `get_new_releases`,
// `get_browse_sections`, `get_artist_appears_on`). Models mirror api.ts. (The real and mock calls
// are in RealCoreClient.kt and the mock's files: a Kotlin class can't be extended across files.)
package app.spotless.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable data class ChartCountry(val code: String, val name: String)

/// A card on a chart shelf, with its place (`rank`) and movement (`trend`: up | down | new | neutral).
@Serializable(with = ChartEntrySerializer::class)
data class ChartEntry(val item: BrowseItem, val rank: Int? = null, val trend: String? = null) {
    val id: String get() = item.id
}

object ChartEntrySerializer : KSerializer<ChartEntry> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("ChartEntry")
    override fun deserialize(decoder: Decoder): ChartEntry {
        val d = decoder as JsonDecoder
        val obj = d.decodeJsonElement().jsonObject
        val rank = obj["rank"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.int
        val trend = obj["trend"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.also { require(it.isString) }?.content
        return ChartEntry(d.json.decodeFromJsonElement(BrowseItem.serializer(), obj), rank, trend)
    }
    override fun serialize(encoder: Encoder, value: ChartEntry) {
        val e = encoder as JsonEncoder
        val m = e.json.encodeToJsonElement(BrowseItem.serializer(), value.item).jsonObject.toMutableMap()
        value.rank?.let { m["rank"] = JsonPrimitive(it) }
        value.trend?.let { m["trend"] = JsonPrimitive(it) }
        e.encodeJsonElement(JsonObject(m))
    }
}

/// `kind`: video_charts | genres | top_artists | top_podcasts | other.
@Serializable data class ChartSection(val kind: String, val title: String, val items: List<ChartEntry>)
@Serializable data class ChartHighlights(val topSongs: BrowseItem? = null, val topVideos: BrowseItem? = null, val trending: BrowseItem? = null)

@Serializable
data class ChartsPage(
    val country: ChartCountry? = null,
    val countries: List<ChartCountry>,
    val highlights: ChartHighlights,
    val sections: List<ChartSection>,
) {
    /// Top songs · Top videos · Trending: the page's first shelf.
    val featured: List<BrowseItem> get() = listOfNotNull(highlights.topSongs, highlights.topVideos, highlights.trending)
}

/// `sections[].kind`: albums | videos.
@Serializable data class NewReleasesPage(val mix: BrowseItem? = null, val sections: List<HomeSection>)
@Serializable data class SectionsPage(val title: String? = null, val sections: List<HomeSection>)

/// YouTube's moods & genres category: what a Browse all tile opens.
const val moodsCategoryId = "FEmusic_moods_and_genres_category"
