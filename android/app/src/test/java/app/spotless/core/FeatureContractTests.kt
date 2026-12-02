package app.spotless.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

/// The feature half of the contract: podcast fixtures decode through the Kotlin models, the mock
/// follows the Rust rules the UI depends on (resume, played, Smart Shuffle, download queue), and
/// the flattened api.ts shapes round-trip.
class FeatureContractTests {
    val showId = "MPSPPLPNW_gerXa4Pc8S2qoUQc5e8Ir97RLuVW"

    @Test fun testPodcastFixturesDecode() = runBlocking {
        val core = MockCoreClient()
        val page = core.podcastShow(id = showId, sort = EpisodeSort.newest)
        assertEquals("Huberman Lab", page.show.title)
        assertEquals(20, page.episodes.size)
        assertTrue(page.show.followed)
        val oldest = core.podcastShow(id = showId, sort = EpisodeSort.oldest)
        assertEquals(page.episodes.last().id, oldest.episodes.first().id)
        val search = core.podcastSearch(query = "huberman")
        assertEquals(20, search.shows.size)
        assertEquals(20, search.episodes.size)
        val ep = core.podcastEpisode(id = page.episodes[0].id)
        assertNotNull(ep.description)
        assertEquals(true, ep.song.isEpisode)
        val saved = core.podcastSavedEpisodes()
        assertEquals(2, saved.size)
        val cont = core.podcastContinueListening(limit = 10)
        assertEquals(2, cont.size)
        assertTrue(cont.all { it.progress.fraction > 0 && !it.progress.played })
    }

    @Test fun testEpisodeResumesFiveSecondsEarly() = runBlocking {
        val core = MockCoreClient()
        val ep = core.podcastContinueListening(limit = 1)[0]
        core.playPlaylist(items = listOf(ep.song), start = 0, context = PlayContext(kind = PlayContext.Kind.song, id = null, title = ep.showTitle), shuffle = false)
        val pb = core.getPlayback()
        assertEquals(ep.progress.positionSecs - 5, pb.position, 0.3)
        core.togglePause()
        core.seekRelative(15.0)
        val after = core.getPlayback()
        assertEquals(pb.position + 15, after.position, 0.6)
        val p = core.podcastMarkPlayed(id = ep.id, played = true)
        assertTrue(p.played)
        assertEquals(1.0, p.fraction, 0.0)
    }

    @Test fun testWhatsNewFlattensEpisodes() = runBlocking {
        val core = MockCoreClient()
        val wn = core.whatsNew()
        assertFalse(wn.music.isEmpty())
        assertFalse(wn.podcasts.isEmpty())
        val data = encodeJson(wn.podcasts[0])
        val obj = CoreJson.parseToJsonElement(data).jsonObject
        assertNotNull(obj["isNew"])
        assertNotNull("api.ts shape is PodcastEpisode & {isNew}, flat", obj["showTitle"])
        val back = decodeJson<WhatsNewEpisode>(data)
        assertEquals(wn.podcasts[0], back)
        core.whatsNewMarkSeen()
        val after = core.whatsNew()
        assertEquals(0, after.newCount)
    }

    @Test fun testMadeForYouPlaylists() = runBlocking {
        val core = MockCoreClient()
        val cards = core.madeForYou()
        assertEquals(listOf("Your Mix 1", "Your Mix 2", "Your Mix 3", "Your Mix 4", "Your Mix 5", "Your Mix 6", "Weekly Discoveries"), cards.map { it.title }.take(7))
        val page = core.getPlaylist(id = "MFY_DAILY_1")
        assertEquals(50, page.items.size)
        assertTrue(cards[0].thumbnail?.startsWith("mfy:") == true)
    }

    @Test fun testSmartShuffleOnlyInOwnPlaylists() = runBlocking {
        val core = MockCoreClient()
        val page = core.getPlaylist(id = "LOCALPLAYLIST:1")
        core.playPlaylist(items = page.items, start = 0, context = PlayContext(kind = PlayContext.Kind.playlist, id = "LOCALPLAYLIST:1", title = "x"), shuffle = false)
        val s = core.smartShuffleSet(true)
        assertTrue(s.on)
        assertFalse(s.recIds.isEmpty())
        val q = core.getQueue()
        // A suggestion after every 3 songs.
        assertEquals(s.recIds[0], q.items[4].videoId)
        val off = core.smartShuffleSet(false)
        assertFalse(off.on)
        val q2 = core.getQueue()
        assertFalse(q2.items.any { s.recIds.contains(it.videoId) })
        val album = core.getAlbum(id = "MPREb_K8qWMWVqXGi")
        core.playPlaylist(items = album.items, start = 0, context = PlayContext(kind = PlayContext.Kind.album, id = "MPREb_K8qWMWVqXGi", title = "x"), shuffle = false)
        try { core.smartShuffleSet(true); fail("albums have no Smart Shuffle") } catch (_: MockError) {}
    }

    @Test fun testDownloadQueueAndOffline() = runBlocking {
        val core = MockCoreClient()
        var snap = core.downloadsSnapshot()
        assertEquals("Late Night Drive starts downloaded", "LOCALPLAYLIST:1", snap.collections.firstOrNull()?.id)
        assertEquals(snap.collections.first().total, snap.collections.first().done)
        core.downloadsAdd(DownloadCollection(id = likedPlaylistId, kind = "liked", title = "Liked Songs"), songs = null)
        delay(1_500)
        snap = core.downloadsSnapshot()
        val liked = snap.collections.first { it.id == likedPlaylistId }
        assertEquals(40, liked.total)
        assertTrue(liked.done + snap.active.size > 0)
        core.downloadsSetSettings(DownloadSettingsPatch(offlineMode = true))
        val other = core.getPlaylist(id = "LOCALPLAYLIST:2")
        core.playPlaylist(items = other.items, start = 0, context = PlayContext(kind = PlayContext.Kind.playlist, id = "LOCALPLAYLIST:2", title = "x"), shuffle = false)
        val q = core.getQueue()
        assertFalse((q.skipReasons ?: emptyMap()).isEmpty())
        assertTrue((q.skipReasons ?: emptyMap()).values.all { it == "offline" })
        core.downloadsRemoveAll()
        snap = core.downloadsSnapshot()
        assertEquals(0, snap.count)
    }

    @Test fun testSleepAndImport() = runBlocking {
        val core = MockCoreClient()
        val s = core.setSleepTimer(minutes = 15, endOfTrack = false)
        assertEquals("at", s.mode?.kind)
        assertEquals(900.0, s.remaining ?: 0.0, 1.0)
        val off = core.cancelSleepTimer()
        assertNull(off.mode)
        val prof = core.importRead(link = "https://open.spotify.com/user/someone")
        assertEquals(10, prof.profile?.playlists?.size)
        core.importStart(lists = listOf(0, 1))
        delay(3_600)
        // Matching ends in review (stream ios-import-review); Create writes and finishes.
        val review = core.importStatus()
        assertEquals("review", review?.phase)
        core.importCreate(names = emptyMap(), local = true)
        val done = core.importStatus()
        assertEquals("done", done?.phase)
        assertEquals(2, done?.results?.size)
    }
}
