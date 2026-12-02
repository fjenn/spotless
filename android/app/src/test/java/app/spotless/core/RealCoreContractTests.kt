// Live contract test: every `CoreClient` method on the REAL core (UniFFI → crates/core → YouTube),
// decoded through the app's models. Catches drift between api.ts-shaped JSON and the Kotlin models,
// and wrong command/argument names in RealCoreClient. Needs the network and the core library, so
// it only runs with ENCORE_LIVE=1 where a `RealCoreClient.bridgeFactory` is installed (a JVM unit
// test has no Rust core: on Android this belongs in an instrumented test once android/core's
// adapter lands; the body is the Swift test's, call for call).
package app.spotless.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.UUID

class RealCoreContractTests {
    @Test fun testEveryCallDecodes() = runBlocking {
        assumeTrue("live test: set ENCORE_LIVE=1", System.getenv("ENCORE_LIVE") == "1" && RealCoreClient.bridgeFactory != null)
        val base = File(System.getProperty("java.io.tmpdir"), "encore-contract-${UUID.randomUUID()}")
        val data = File(base, "data").apply { mkdirs() }; val cache = File(base, "cache").apply { mkdirs() }
        val core = RealCoreClient.create(CoreConfig(dataDir = data.path, cacheDir = cache.path, exportDir = base.path), secrets = null)
        val failures = ArrayList<String>()
        var passed = 0
        suspend fun <T> step(name: String, f: suspend () -> T): T? =
            try { val v = f(); passed += 1; v } catch (e: Exception) { failures.add("$name: $e"); null }

        val songs = step("search") { core.search("Daft Punk One More Time") } ?: emptyList()
        assertFalse(songs.isEmpty())
        val all = step("searchAll") { core.searchAll("Daft Punk", recordHistory = true) }
        step("searchSuggestions") { core.searchSuggestions("daft p") }
        step("getHome") { core.getHome(null) }
        step("smartHome") { core.smartHome() }
        val moods = step("getMoods") { core.getMoods() } ?: emptyList()
        step("getMoodArt") { core.getMoodArt(moods.flatMap { it.items }.take(3).map { it.params }) }
        all?.albums?.firstOrNull()?.let { album -> step("getAlbum") { core.getAlbum(album.id) } }
        all?.artists?.firstOrNull()?.let { artist ->
            step("getArtist") { core.getArtist(artist.id) }
            step("startRadio(artist)") { core.startRadio(kind = "artist", id = artist.id, name = artist.title) }
        }
        all?.playlists?.firstOrNull()?.let { pl -> step("getPlaylist") { core.getPlaylist(pl.id) } }
        songs.firstOrNull()?.let { s ->
            step("getLyrics") { core.getLyrics(s.videoId, s.title, s.artists, s.seconds) }
            step("setLiked on") { core.setLiked(s, liked = true) }
            step("liked playlist") { core.getPlaylist(likedPlaylistId) }
            step("setLiked off") { core.setLiked(s, liked = false) }
            step("addToQueue") { core.addToQueue(listOf(s), from = "test") }
        }
        all?.albums?.firstOrNull()?.let { album -> step("setSaved on") { core.setSaved(album, saved = true) } }
        val pl = step("createPlaylist") { core.createPlaylist("Contract") }
        val first = songs.firstOrNull()
        if (pl != null && first != null) {
            step("addToPlaylist") { core.addToPlaylist(pl.id, listOf(first)) }
            step("setPinned") { core.setPinned(pl.id, kind = "playlist", pinned = true) }
            step("createFolder") { core.createFolder("Box") }?.let { f -> step("moveToFolder") { core.moveToFolder(pl.id, f.id) } }
        }
        val snap = step("librarySnapshot") { core.librarySnapshot() }
        assertEquals("Contract", snap?.playlists?.firstOrNull()?.name)
        assertEquals(pl?.let { listOf(it.id) }, snap?.folders?.firstOrNull()?.items)
        step("recentContexts") { core.recentContexts(10) }
        step("getQueue") { core.getQueue() }
        step("getPlayback") { core.getPlayback() }
        step("setPrivateSession on") { core.setPrivateSession(true) }
        step("setPrivateSession off") { core.setPrivateSession(false) }

        // stream: audiobooks — LibriVox through the Internet Archive.
        val books = step("audiobookSearch") { core.audiobookSearch("Pride and Prejudice") } ?: emptyList()
        if (books.firstOrNull()?.title != "Pride and Prejudice") failures.add("audiobookSearch: top result ${books.firstOrNull()?.title ?: "-"}")
        step("audiobookHome") { core.audiobookHome() }
        step("audiobookGenre") { core.audiobookGenre("mystery") }
        books.firstOrNull()?.let { b ->
            val page = step("audiobookPage") { core.audiobookPage(b.id) }
            if ((page?.chapters?.size ?: 0) < 10) failures.add("audiobookPage: ${page?.chapters?.size ?: 0} chapters")
            page?.chapters?.drop(2)?.firstOrNull()?.let { c -> step("audiobookForChapter") { core.audiobookForChapter(c.id) } }
            page?.book?.let { pb ->
                step("audiobookSave") { core.audiobookSave(pb, saved = true) }
                val saved = step("audiobookSaved") { core.audiobookSaved() }
                if (saved?.firstOrNull()?.id != pb.id) failures.add("audiobookSaved: ${saved?.map { it.id } ?: emptyList()}")
            }
        }
        val pod = step("podcastSearch") { core.podcastSearch("Lex Fridman") }
        pod?.shows?.firstOrNull()?.let { show ->
            val page = step("podcastShow") { core.podcastShow(show.id, EpisodeSort.newest) }
            page?.continuation?.let { token -> step("podcastShowMore") { core.podcastShowMore(show.id, token, EpisodeSort.newest) } }
            page?.episodes?.firstOrNull()?.let { e ->
                step("podcastEpisode") { core.podcastEpisode(e.id) }
                // stream: chapters — a YouTube episode (Lex Fridman: markers from his description).
                val ch = step("podcastChapters") { core.podcastChapters(e.id, e.durationSecs) }
                println("CHAPTERS youtube ${e.id}: ${ch?.source ?: "-"} ${ch?.chapters?.size ?: 0}: ${ch?.chapters?.take(3)?.map { "${it.startLabel} ${it.title}" } ?: emptyList()}")
                if ((ch?.chapters?.size ?: 0) < 2) failures.add("podcastChapters: no chapters for YouTube episode ${e.id}")
                step("podcastSaveEpisode") { core.podcastSaveEpisode(e, saved = true) }
                step("podcastMarkPlayed") { core.podcastMarkPlayed(e.id, played = true) }
            }
            step("podcastFollow") { core.podcastFollow(show, follow = true) }
            step("podcastFollows") { core.podcastFollows() }
            step("podcastUnfollow") { core.podcastFollow(show, follow = false) }
        }
        // stream: chapters — an RSS episode with Podcasting 2.0 JSON chapters (The Changelog).
        val feed = step("podcastShow(rss)") { core.podcastShow("https://changelog.com/podcast/feed", EpisodeSort.newest) }
        feed?.episodes?.firstOrNull()?.let { e ->
            val ch = step("podcastChapters(rss)") { core.podcastChapters(e.id, e.durationSecs) }
            println("CHAPTERS rss ${e.title}: ${ch?.source ?: "-"} ${ch?.chapters?.size ?: 0}: ${ch?.chapters?.take(3)?.map { "${it.startLabel} ${it.title}" } ?: emptyList()}")
            if (ch?.source != "feed") failures.add("podcastChapters(rss): expected feed chapters, got ${ch?.source ?: "none"}")
        }
        step("podcastSavedEpisodes") { core.podcastSavedEpisodes() }
        step("podcastNewEpisodes") { core.podcastNewEpisodes(10) }
        step("podcastContinueListening") { core.podcastContinueListening(10) }

        step("audioSettings") { core.audioSettings() }
        val eq = step("eqInfo") { core.eqInfo() }
        step("setEq") { core.setEq(enabled = true, gains = List(eq?.bands?.size ?: 6) { 1.0 }, commit = true) }
        eq?.presets?.firstOrNull()?.let { p -> step("setEqPreset") { core.setEqPreset(p.name) } }
        step("setCrossfade") { core.setCrossfade(0) }
        step("setNormalize") { core.setNormalize(true) }
        step("setVolumeLevel") { core.setVolumeLevel(VolumeLevel.normal) }
        step("setSleepTimer") { core.setSleepTimer(minutes = 15, endOfTrack = false) }
        step("cancelSleepTimer") { core.cancelSleepTimer() }

        step("smartSettings") { core.smartSettings() }
        step("smartSetSetting") { core.smartSetSetting("explicit_filter", "false") }
        step("madeForYou") { core.madeForYou() }
        step("whatsNew") { core.whatsNew() }
        step("whatsNewMarkSeen") { core.whatsNewMarkSeen() }
        step("smartShuffleState") { core.smartShuffleState() }

        step("downloadsSnapshot") { core.downloadsSnapshot() }
        step("downloadsSetSettings") { core.downloadsSetSettings(DownloadSettingsPatch(allowMetered = false)) }

        step("setSetting (iOS key)") { core.setSetting(SettingKey.dataSaver, "true") }
        val settings = step("getSettings") { core.getSettings() }
        assertEquals("true", settings?.get(SettingKey.dataSaver))
        step("cacheSize") { core.cacheSize() }
        step("clearCaches") { core.clearCaches() }
        step("importStatus") { core.importStatus() }

        println("CONTRACT $passed passed, ${failures.size} failed")
        for (f in failures) println("CONTRACT FAIL $f")
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
