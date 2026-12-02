// The pure functions of the entity screens: ports of the matching cases in the iOS suite
// (PolishTests, ParityGapsTests, ParityGaps2Tests, SyncDriftTests, SyncActionsTests, AudiobookTests).
package app.spotless.screens

import app.spotless.core.CoreJson
import app.spotless.core.MemoryUserDefaults
import app.spotless.core.Recommendation
import app.spotless.core.SongItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class EntityScreenTests {
    @Test fun testMosaicNeedsFourDifferentAlbums() {
        fun s(id: String, album: String) = SongItem(videoId = id, title = id, artists = "", thumbnail = "https://x/$album.jpg", albumId = album)
        assertNull(MosaicCover.covers(listOf(s("1", "a"), s("2", "a"), s("3", "b"), s("4", "c"))))
        assertEquals(4, MosaicCover.covers(listOf(s("1", "a"), s("2", "a"), s("3", "b"), s("4", "c"), s("5", "d")))?.size)
    }

    @Test fun testRecommendedNote() {
        val r = CoreJson.decodeFromString(Recommendation.serializer(), """{"song":{"video_id":"a","title":"A","artists":"B"},"votes":1,"because":[],"basis":"listening"}""")
        assertEquals("Based on what you listen to", recommendedNote(listOf(r)))
        assertEquals("Based on what's in this playlist", recommendedNote(emptyList()))
    }

    /// 12. The tile colours are exactly `crates/core/browse_tiles.json`.
    @Test fun testBrowseTilesMatchTheSharedFile() {
        val file = listOf("../../crates/core/browse_tiles.json", "../crates/core/browse_tiles.json", "crates/core/browse_tiles.json").map { File(it) }.first { it.exists() }
        val json = Json.parseToJsonElement(file.readText()).jsonObject
        assertEquals(BrowseTiles.palette, json.getValue("palette").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(BrowseTiles.fixed, json.getValue("fixed").jsonObject.mapValues { it.value.jsonPrimitive.content })
    }

    @Test fun testWhatsNewWhen() {
        val now = 1_800_000_000.0
        assertEquals("2 days ago", whatsNewWhen(now - 2 * 86_400, year = 2026, now = now))
        assertEquals("2025", whatsNewWhen(0.0, year = 2025, now = now))
        assertEquals("Today", whatsNewWhen(now - 10, year = 2026, now = now))
        assertEquals("Yesterday", whatsNewWhen(now - 86_400, year = 2026, now = now))
        assertEquals("1 week ago", whatsNewWhen(now - 8 * 86_400, year = 2026, now = now))
        assertEquals("2 weeks ago", whatsNewWhen(now - 20 * 86_400, year = 2026, now = now))
        assertEquals("2026", whatsNewWhen(now - 40 * 86_400, year = 2026, now = now))
    }

    @Test fun testRadioSavesRoundTrip() {
        val d = MemoryUserDefaults()
        val k = RadioSaves.radioKey(kind = "song", id = "abc")
        assertNull(RadioSaves.get(k, defaults = d))
        RadioSaves.set(k, "LOCALPLAYLIST:9", defaults = d)
        assertEquals("LOCALPLAYLIST:9", RadioSaves.get(k, defaults = d))
        RadioSaves.set(k, null, defaults = d)
        assertNull(RadioSaves.get(k, defaults = d))
    }

    @Test fun testAudiobookGenreIds() {
        assertEquals("science fiction", ShelfGridView.audiobookGenre("abgenre:science fiction"))
        assertEquals("mystery", ShelfGridView.audiobookGenre("ab_genre:mystery"))
        assertEquals("popular", ShelfGridView.audiobookGenre("ab_popular"))
        assertNull(ShelfGridView.audiobookGenre("podcat:1303"))
    }

    @Test fun testMadeForYouIds() {
        assertTrue(isMadeForYouId("MFY_DAILY_1"))
        assertTrue(isMadeForYouId("LIMUSIC_ON_REPEAT"))
        assertFalse(isMadeForYouId("LOCALPLAYLIST:1"))
    }
}
