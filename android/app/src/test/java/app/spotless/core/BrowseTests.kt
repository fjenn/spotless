// Stream ios-sync2: Search › Browse (Charts, New releases, genre pages) and Appears on, on the mock
// (the desktop's fixtures). testRealCoreAccountArmsSignedOut and the real half of the daily-mix
// test need the Rust core; the router half of the daily-mix test is with the app layer's tests.
package app.spotless.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class BrowseTests {
    private val mock = MockCoreClient()

    @Test fun testChartsDecodeTheDesktopsCapture() = runBlocking {
        val c = mock.getCharts(country = null)
        assertEquals("US", c.country?.code)
        assertEquals(3, c.featured.size)
        val artists = c.sections.first { it.kind == "top_artists" }
        assertEquals(1, artists.items.firstOrNull()?.rank)
        assertEquals("neutral", artists.items.firstOrNull()?.trend)
        assertEquals(BrowseKind.artist, artists.items.firstOrNull()?.item?.kind)
        val picked = mock.getCharts(country = "gb")
        assertEquals("GB", picked.country?.code)
    }

    @Test fun testNewReleasesAndGenrePagesDecode() = runBlocking {
        val n = mock.getNewReleases()
        assertNotNull(n.mix)
        assertEquals("Albums & singles", n.sections.firstOrNull()?.title)
        assertFalse(n.sections.firstOrNull()?.items?.isEmpty() ?: true)
        val g = mock.getBrowseSections(browseId = moodsCategoryId, params = "x")
        assertEquals("Chill", g.title)
        assertFalse(g.sections.isEmpty())
    }

    @Test fun testAppearsOnAnswers() = runBlocking {
        val items = mock.getArtistAppearsOn(id = "UCRr1xG_2WIDs18a6cIiCxeA", songsId = "VLx")
        assertFalse(items.isEmpty())
    }

    // MARK: Your Mix (stream ios-dailymix)

    /// The mock half of testDailyMixTileOpensTheMixPage: `smart_mix` answers songs, and a mix is
    /// played without a source id.
    @Test fun testDailyMixOnMock() = runBlocking {
        val songs = mock.smartMix(id = "dailymix:mock1a,mock1b", size = null)
        assertEquals(25, songs.size)
        mock.playPlaylist(items = songs, start = 0, context = PlayContext(kind = PlayContext.Kind.dailyMix, id = "dailymix:mock1a,mock1b", title = "Your Mix 1"), shuffle = false)
        val q = mock.getQueue()
        assertNull("no source id for a mix, as the real core gets it", q.sourceId)
        try { mock.smartMix(id = "VLPLx", size = null); fail("not a mix") } catch (_: MockError) {}
    }

    @Test fun testChartEntryRoundTripsFlat() {
        val e = ChartEntry(item = BrowseItem(kind = BrowseKind.artist, id = "UC1", title = "A"), rank = 2, trend = "up")
        val json = encodeJson(e)
        assertTrue(json.contains("\"rank\":2") && json.contains("\"kind\":\"artist\""))
        assertEquals(e, decodeJson<ChartEntry>(json))
        assertNull(decodeJson<ChartEntry>("""{"kind":"song","id":"v","title":"T"}""").rank)
    }
}
