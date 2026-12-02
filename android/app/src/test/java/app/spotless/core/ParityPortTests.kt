// Desktop features ported to the phone (parity audit): Spotify links, Settings › Podcasts, the
// lyrics ⋯ menu's model, Export library. The mock and model cases; the cases that drive the app
// (testSpotifyTrackLinkPlaysTheMatch, …AlbumAndArtistLinksOpenPages, …PlaylistLinkStillImports,
// testLyricsPickAndNudge) need the stores and are with the app layer's tests.
package app.spotless.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ParityPortTests {
    @Test fun testResolvedDecodesTheCoresShapes() {
        assertEquals(SpotifyResolved.Album("MPREb_x"), decodeJson<SpotifyResolved>("""{"kind":"album","id":"MPREb_x"}"""))
        assertEquals(SpotifyResolved.Artist("UCx"), decodeJson<SpotifyResolved>("""{"kind":"artist","id":"UCx"}"""))
        assertEquals(SpotifyResolved.Playlist, decodeJson<SpotifyResolved>("""{"kind":"playlist"}"""))
        val song = decodeJson<SpotifyResolved>("""{"kind":"song","song":{"video_id":"v1","title":"T","artists":"A"}}""")
        if (song !is SpotifyResolved.Song) return fail("not a song")
        assertEquals("v1", song.song.videoId)
    }

    @Test fun testPodcastSettingsPatchAndOpml() = runBlocking {
        val core = MockCoreClient()
        val s = core.podcastSetSettings(sponsorblock = true, categories = listOf("intro", "outro"))
        assertEquals(PodcastSettings(sponsorblock = true, sponsorblockCategories = listOf("intro", "outro")), s)
        val s2 = core.podcastSetSettings(sponsorblock = false, categories = null)
        assertEquals("nil leaves the categories alone", listOf("intro", "outro"), s2.sponsorblockCategories)
        val twins = core.podcastSetYouTubeMatch(false)
        val read = core.podcastYouTubeMatch()
        assertFalse(twins || read)
        val r = core.podcastOpmlImport(xml = """<opml><body><outline xmlUrl="https://a/f.xml"/></body></opml>""")
        assertEquals(1, r.added)
        try { core.podcastOpmlImport(xml = "nope"); fail("no feeds should throw") } catch (_: CoreFailure) {}
    }

    @Test fun testLyricsDecodePinned() {
        val l = decodeJson<Lyrics>("""{"source":"LRCLIB","provider":"lrclib","synced":true,"instrumental":false,"lines":[],"pinned":true,"offset_ms":250}""")
        assertEquals(true, l.pinned)
        assertEquals(250, l.offsetMs)
    }

    /// The mock half of testLyricsPickAndNudge: a picked source is pinned, the offset is clamped.
    @Test fun testLyricsSourceAndOffsetOnMock() = runBlocking {
        val core = MockCoreClient()
        val l = core.chooseLyricsSource(videoId = "v1", title = "One More Time", artists = "Daft Punk", duration = null, source = "lrclib")
        assertEquals("lrclib", l?.provider)
        assertEquals(true, l?.pinned)
        val auto = core.chooseLyricsSource(videoId = "v1", title = "One More Time", artists = "Daft Punk", duration = null, source = null)
        assertEquals(false, auto?.pinned)
        assertEquals(1000, core.setLyricsOffset(videoId = "v1", offsetMs = 1000))
        assertEquals(15_000, core.setLyricsOffset(videoId = "v1", offsetMs = 99_000))
        assertEquals(3, core.lyricsProviders().size)
    }

    @Test fun testLibraryExportWritesTheZip() = runBlocking {
        val core = MockCoreClient()
        val path = File(System.getProperty("java.io.tmpdir"), "export-test.zip").path
        val r = core.libExport(path = path)
        assertEquals(path, r.path)
        assertTrue(File(path).exists())
    }
}
