package app.spotless.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/// The mock decodes every desktop fixture it serves (catches contract drift with api.ts).
class MockCoreTests {
    @Test fun testFixturesDecode() = runBlocking {
        val core = MockCoreClient()
        assertTrue(core.pool.size > 50)
        val all = core.searchAll(query = "daft punk", recordHistory = false)
        assertFalse(all.songs.isEmpty())
        val album = core.getAlbum(id = "MPREb_K8qWMWVqXGi")
        assertEquals("Random Access Memories", album.title)
        val artist = core.getArtist(id = "UCRr1xG_2WIDs18a6cIiCxeA")
        assertFalse(artist.topSongs.isEmpty())
        val liked = core.getPlaylist(id = likedPlaylistId)
        assertEquals(40, liked.items.size)
        val home = core.smartHome()
        assertEquals(Shelf.Layout.shortcuts, home.firstOrNull()?.layout)
        assertTrue(home.size > 5)
        val moods = core.getMoods()
        assertEquals(2, moods.size)
        val lyrics = core.getLyrics(videoId = "x", title = "", artists = "", duration = null)
        assertNotNull(lyrics)
    }

    @Test fun testQueueOps() = runBlocking {
        val core = MockCoreClient()
        val page = core.getPlaylist(id = "LOCALPLAYLIST:1")
        core.playPlaylist(items = page.items, start = 2, context = PlayContext(kind = PlayContext.Kind.playlist, id = "LOCALPLAYLIST:1", title = "x"), shuffle = false)
        var q = core.getQueue()
        assertEquals(2, q.currentIndex)
        core.addToQueue(listOf(page.items[10]), from = "x")
        q = core.getQueue()
        assertEquals(page.items[10].videoId, q.items[3].videoId)
        assertEquals(true, q.items[3].queued)
        core.nextTrack()
        q = core.getQueue()
        assertEquals(3, q.currentIndex)
    }

    /// stream: autoplay. A search pick plays alone; what follows is Autoplay, not the result list.
    @Test fun testSinglePickIsFollowedByAutoplayOnly() = runBlocking {
        val core = MockCoreClient()
        val all = core.searchAll(query = "daft punk", recordHistory = false)
        val pick = all.songs.first().asSong
        core.playSingle(pick, from = "daft punk")
        val q = core.getQueue()
        assertEquals(pick.videoId, q.items.firstOrNull()?.videoId)
        assertEquals(0, q.currentIndex)
        assertNull("a single pick has no context", q.sourceId)
        assertEquals("daft punk", q.sourceName)
        assertTrue(q.items.size > 1)
        assertTrue("only Autoplay follows", q.items.drop(1).all { it.autoplay == true })
    }

    /// Every bundled fixture is read by some model without error (Kotlin-side guard: a fixture the
    /// mock can't decode would silently answer empty).
    @Test fun testEveryServedFixtureDecodes() {
        val core = MockCoreClient()
        assertNotNull(core.get<AlbumPage>("album_discovery")); assertNotNull(core.get<AlbumPage>("album_ok_computer")); assertNotNull(core.get<AlbumPage>("album_ram"))
        assertNotNull(core.get<ArtistPage>("artist_daft_punk")); assertNotNull(core.get<ArtistPage>("artist_radiohead"))
        assertNotNull(core.get<List<BrowseItem>>("artist_appears_on_daft_punk")); assertNotNull(core.get<List<BrowseItem>>("artist_appears_on_radiohead"))
        assertNotNull(core.get<ChartsPage>("charts")); assertNotNull(core.get<SectionsPage>("genre_sections"))
        assertNotNull(core.get<HomePage>("home")); assertNotNull(core.get<HomePage>("home_chip"))
        assertNotNull(core.get<Lyrics>("lyrics_one_more_time")); assertNotNull(core.get<Map<String, String>>("mood_art"))
        assertNotNull(core.get<List<MoodSection>>("moods")); assertNotNull(core.get<NewReleasesPage>("new_releases"))
        for (p in listOf("chart_top", "rock", "search_daft_punk")) assertNotNull(p, core.get<PlaylistPage>("playlist_$p"))
        assertNotNull(core.get<PodcastEpisode>("podcast_episode_huberman"))
        assertNotNull(core.get<PodcastSearchResults>("podcast_search_huberman")); assertNotNull(core.get<PodcastSearchResults>("podcast_search_chris_williamson"))
        assertNotNull(core.get<PodcastShowPage>("podcast_show_huberman"))
        assertNotNull(core.get<SearchResults>("search_all_daft_punk")); assertNotNull(core.get<SearchResults>("search_all_radiohead"))
        assertNotNull(core.get<List<SongItem>>("search_songs_daft_punk")); assertNotNull(core.get<List<SongItem>>("search_videos_daft_punk"))
        assertNotNull(core.get<SearchSuggestions>("search_suggestions_daft_p"))
        for (i in listOf("album_index", "artist_index", "playlist_index")) assertFalse(i, core.index(i).isEmpty())
    }
}
