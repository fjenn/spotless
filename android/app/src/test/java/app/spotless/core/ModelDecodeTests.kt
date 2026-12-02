// Not a Swift file: every devmock fixture (real YouTube Music captures, the JSON the core hands
// over) decodes through the Kotlin models, with the type the Swift mock reads it as, and a model
// written back out decodes to the same value. The proof that the models read what Swift's do.
package app.spotless.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ModelDecodeTests {
    private val dir: File = run {
        var d: File? = File("").absoluteFile
        while (d != null && !File(d, "ui/src/lib/devmock/fixtures").isDirectory) d = d.parentFile
        File(d!!, "ui/src/lib/devmock/fixtures")
    }

    private fun <T> roundTrip(name: String, s: KSerializer<T>): T {
        val v = CoreJson.decodeFromString(s, File(dir, "$name.json").readText())
        assertEquals(name, v, CoreJson.decodeFromString(s, CoreJson.encodeToString(s, v)))
        return v
    }

    private val strings = MapSerializer(String.serializer(), String.serializer())

    @Test fun testEveryFixtureDecodes() {
        val expected: Map<String, KSerializer<*>> = buildMap {
            for (a in listOf("discovery", "ram", "ok_computer")) put("album_$a", AlbumPage.serializer())
            for (a in listOf("daft_punk", "radiohead")) {
                put("artist_$a", ArtistPage.serializer())
                put("artist_appears_on_$a", ListSerializer(BrowseItem.serializer()))
                put("search_all_$a", SearchResults.serializer())
            }
            for (p in listOf("search_daft_punk", "rock", "chart_top")) put("playlist_$p", PlaylistPage.serializer())
            for (i in listOf("album_index", "artist_index", "playlist_index", "mood_art")) put(i, strings)
            put("search_songs_daft_punk", ListSerializer(SongItem.serializer()))
            put("search_videos_daft_punk", ListSerializer(SongItem.serializer()))
            put("search_suggestions_daft_p", SearchSuggestions.serializer())
            put("home", HomePage.serializer())
            put("home_chip", HomePage.serializer())
            put("moods", ListSerializer(MoodSection.serializer()))
            put("lyrics_one_more_time", Lyrics.serializer())
            put("charts", ChartsPage.serializer())
            put("new_releases", NewReleasesPage.serializer())
            put("genre_sections", SectionsPage.serializer())
            put("podcast_show_huberman", PodcastShowPage.serializer())
            put("podcast_search_huberman", PodcastSearchResults.serializer())
            put("podcast_search_chris_williamson", PodcastSearchResults.serializer())
            put("podcast_episode_huberman", PodcastEpisode.serializer())
        }
        // Fixtures only the desktop devmock reads (no Swift model decodes them).
        val desktopOnly = setOf("genre_grid", "genre_meta", "search_cards_daft_punk_albums", "search_cards_daft_punk_artists", "search_cards_daft_punk_playlists")
        val onDisk = dir.listFiles { f -> f.extension == "json" }!!.map { it.nameWithoutExtension }.toSet()
        assertEquals("a fixture no test decodes", emptySet<String>(), onDisk - expected.keys - desktopOnly)
        for ((name, s) in expected) roundTrip(name, s)
    }

    @Test fun testFixtureValues() {
        val album = roundTrip("album_discovery", AlbumPage.serializer())
        assertFalse(album.items.isEmpty())
        assertTrue(album.items.all { it.videoId.isNotEmpty() && it.seconds > 0 })
        val artist = roundTrip("artist_daft_punk", ArtistPage.serializer())
        assertFalse(artist.topSongs.isEmpty())
        assertNotNull(artist.shelf("albums"))
        val lyrics = roundTrip("lyrics_one_more_time", Lyrics.serializer())
        assertTrue(lyrics.lines.isNotEmpty())
        val charts = roundTrip("charts", ChartsPage.serializer())
        assertTrue(charts.sections.any { sec -> sec.items.any { it.rank != null } })
        val show = roundTrip("podcast_show_huberman", PodcastShowPage.serializer())
        assertTrue(show.episodes.first().song.isEpisode == true)
    }

    @Test fun testSongItemKeysAndDefaults() {
        val s = CoreJson.decodeFromString(SongItem.serializer(), """{"video_id":"v","title":"T","artists":"A","artist_runs":[{"text":"A","id":null}],"is_video":true,"set_video_id":"x","later_field":1}""")
        assertEquals(SongItem(videoId = "v", title = "T", artists = "A", artistRuns = listOf(ArtistRun("A")), isVideo = true, setVideoId = "x"), s)
        // nil is left out and snake_case keys are kept, as `JSONEncoder` writes it.
        assertEquals("""{"video_id":"v","title":"T","artists":"A","artist_runs":[{"text":"A"}],"is_video":true,"set_video_id":"x"}""",
                     CoreJson.encodeToString(SongItem.serializer(), s))
        assertEquals(225.0, SongItem(videoId = "v", title = "", artists = "", duration = "3:45").seconds, 0.0)
        assertEquals(3725.0, SongItem(videoId = "v", title = "", artists = "", duration = "1:02:05").seconds, 0.0)
        // A required key missing fails, as Swift's synthesized `Decodable` does.
        assertNull(decodeJsonOrNull<SongItem>("""{"video_id":"v","title":"T"}"""))
        // An unknown enum value fails the element; `Lossy` drops it and keeps the rest.
        val items = lossyList<BrowseItem>("""[{"kind":"song","id":"1","title":"a"},{"kind":"hologram","id":"2","title":"b"},{"kind":"album","id":"3","title":"c"}]""")
        assertEquals(listOf("1", "3"), items.map { it.id })
    }

    @Test fun testFlattenedAndPairShapes() {
        val ep = """{"id":"e","showTitle":"S","title":"T","isVideo":false,"progress":{"positionSecs":12,"durationSecs":100,"fraction":0.12,"played":false,"updatedAt":1},"saved":false,"isNew":true}"""
        val w = CoreJson.decodeFromString(WhatsNewEpisode.serializer(), ep)
        assertTrue(w.isNew && w.episode.progress.started)
        assertEquals(w, CoreJson.decodeFromString(WhatsNewEpisode.serializer(), CoreJson.encodeToString(WhatsNewEpisode.serializer(), w)))
        val entry = CoreJson.decodeFromString(ChartEntry.serializer(), """{"kind":"artist","id":"UC1","title":"X","rank":3,"trend":"up"}""")
        assertEquals(3, entry.rank); assertEquals("up", entry.trend); assertEquals("UC1", entry.id)
        val snap = CoreJson.decodeFromString(FolderSnapshot.serializer(),
            """{"folder":{"id":"f","name":"Box","position":0,"createdAt":1,"updatedAt":2,"items":["p"]},"childFolders":[["c",1]],"items":[["p",0]]}""")
        assertEquals(CorePair("p", 0), snap.items.first())
        assertEquals("""[["c",1]]""", CoreJson.encodeToString(ListSerializer(CorePairSerializer(String.serializer(), Int.serializer())), snap.childFolders))
        assertEquals(SpotifyResolved.Album("MPREb"), CoreJson.decodeFromString(SpotifyResolved.serializer(), """{"kind":"album","id":"MPREb"}"""))
        assertEquals(SpotifyResolved.Playlist, CoreJson.decodeFromString(SpotifyResolved.serializer(), """{"kind":"profile"}"""))
    }

    @Test fun testEvents() {
        assertEquals(CoreEvent.Position(12.5), CoreEvent.decode("position", """{"position":12.5}"""))
        assertEquals(CoreEvent.PlaybackState(paused = true), CoreEvent.decode("playback-state", "\"paused\""))
        assertEquals(CoreEvent.RatingChanged("v", Rating.like), CoreEvent.decode("rating", """{"videoId":"v","rating":"like"}"""))
        assertEquals(CoreEvent.DownloadsChanged, CoreEvent.decode("downloads:changed", "null"))
        assertEquals(CoreEvent.Unknown("position"), CoreEvent.decode("position", "{}"))
        assertEquals(CoreEvent.Unknown("auth-changed"), CoreEvent.decode("auth-changed", "{}"))
        // Older payloads carry only the speed.
        assertEquals(CoreEvent.PlaybackParams(PlaybackEffects(speed = 1.25)), CoreEvent.decode("playback-params", """{"speed":1.25}"""))
        val q = CoreEvent.decode("queue-index", """{"currentIndex":2,"repeat":"all"}""") as CoreEvent.QueueIndexChanged
        assertEquals(RepeatMode.all, q.index.repeat)
    }
}
