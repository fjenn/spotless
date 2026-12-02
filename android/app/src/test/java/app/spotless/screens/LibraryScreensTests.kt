// The pure view logic of the library screens: ports of the cases in LibrarySettingsTests,
// MagicICTests, PolishTests, ParityGaps2Tests, YouTubeLibraryTests, PlaylistSmartsTests and
// SyncDriftTests that test functions in Screens/LibraryHome, Folders, History, AddToPlaylist,
// PlaylistSmarts and RecoverPlaylists.
package app.spotless.screens

import app.spotless.app.AppModel
import app.spotless.app.LibrarySort
import app.spotless.app.MainTest
import app.spotless.core.BrowseItem
import app.spotless.core.BrowseKind
import app.spotless.core.DeletedPlaylist
import app.spotless.core.EnhanceState
import app.spotless.core.EpisodeProgress
import app.spotless.core.LikedChips
import app.spotless.core.MockCoreClient
import app.spotless.core.RecentPlayContext
import app.spotless.core.RecentTrack
import app.spotless.core.ShelfItem
import app.spotless.core.SmartChip
import app.spotless.core.SongItem
import app.spotless.core.likedPlaylistId
import kotlinx.coroutines.delay
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class LibraryScreensTests : MainTest() {
    private fun s(id: String) = SongItem(videoId = id, title = "T$id", artists = "A")
    private suspend fun mockApp(): AppModel = AppModel(core = MockCoreClient()).also { it.start() }

    // MARK: library rows

    @Test fun testCreatorOfCardSubtitles() {
        assertEquals("Daft Punk", creatorOf("Album • Daft Punk • 2001"))
        assertEquals("Owner", creatorOf("Playlist • Owner • 12 songs"))
        assertEquals("Justice", creatorOf("Single • Justice"))
        assertEquals("Daft Punk", creatorOf("Daft Punk"))
        assertEquals("Someone", creatorOf("1.2M views • Someone"))
        assertEquals("", creatorOf(null))
    }

    @Test fun testAlbumLibraryLine() {
        assertEquals("Album • Daft Punk", albumSubtitle("Album • Daft Punk • 2001"))
        assertEquals("Single • Dua Lipa", albumSubtitle("Single • Dua Lipa • 2020"))
        assertEquals("Album • Daft Punk", albumSubtitle("Daft Punk"))
        assertEquals("Album", albumSubtitle(null))
    }

    @Test fun testLikeTouchesLikedSongsInRecents() = run {
        val app = mockApp()
        app.library.setPinned(BrowseItem(kind = BrowseKind.playlist, id = likedPlaylistId, title = "Liked Songs"), false)
        app.library.toggleLike(SongItem(videoId = "fresh-like", title = "Fresh", artists = "X"))
        val rows = LibraryRows.sort(LibraryRows.all(app).filter { !it.pinned }, LibrarySort.recents)
        assertEquals(likedPlaylistId, rows.firstOrNull()?.id)
    }

    @Test fun testSortKeepsPinsFirstAndOrdersByTitle() {
        fun item(id: String, title: String, pinned: Boolean = false) =
            LibItem(id = id, kind = BrowseKind.playlist, title = title, subtitle = "", pinned = pinned, added = 0.0, played = 0.0, creator = "")
        val sorted = LibraryRows.sort(listOf(item("1", "beta"), item("2", "Alpha"), item("3", "zeta", pinned = true)), LibrarySort.alphabetical)
        assertEquals(listOf("3", "2", "1"), sorted.map { it.id })
    }

    // MARK: folders

    @Test fun testFolderDeleteUndoAndRename() = run {
        val app = mockApp()
        val id = "FOLDER:1"
        FolderActions.rename(id = id, to = "Lifting", app = app)
        assertEquals("Lifting", app.library.snapshot.folders?.firstOrNull { it.id == id }?.name)

        var left = false
        FolderActions.delete(id = id, name = "Lifting", app = app) { left = true }
        assertTrue("the folder page closes", left)
        assertNull(app.library.snapshot.folders?.firstOrNull { it.id == id })
        val toast = app.toast!!
        assertEquals("Deleted Lifting", toast.text)
        assertEquals("Undo", toast.action)
        toast.run?.invoke()
        for (i in 0 until 20) {
            if (app.library.snapshot.folders?.any { it.id == id } == true) break
            delay(50)
        }
        assertEquals("Undo puts it back", "Lifting", app.library.snapshot.folders?.firstOrNull { it.id == id }?.name)
    }

    // MARK: recover playlists

    @Test fun testRecoverMetaCountsDaysLeft() {
        val now = Date(1_000_000L * 1000)
        val p = DeletedPlaylist(id = "p", name = "Gym", count = 1, thumbnail = null, deletedAt = 999_000, purgeAt = 1_000_000L + 29 * 86_400 + 10)
        assertEquals("1 song • 30 days left", RecoverPlaylistsSettings.meta(p, now = now))
        val q = DeletedPlaylist(id = "q", name = "Old", count = 12, thumbnail = null, deletedAt = 0, purgeAt = 1_000_000L + 3_600)
        assertEquals("12 songs • 1 day left", RecoverPlaylistsSettings.meta(q, now = now))
    }

    // MARK: recents and stats

    @Test fun testRecentsGroupUnderDays() {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US)
        val t = 1_763_200_000L // Sat 15 Nov 2025, 09:46 UTC
        val now = Date(t * 1000)
        val song = SongItem(videoId = "a", title = "A", artists = "X")
        val rows = listOf(RecentTrack(song = song, playedAt = t - 60, plays = 1), RecentTrack(song = song, playedAt = t - 600, plays = 1),
            RecentTrack(song = song, playedAt = t - 86_400, plays = 1), RecentTrack(song = song, playedAt = t - 5 * 86_400, plays = 1))
        val days = HistoryView.days(rows, now = now, calendar = cal, locale = Locale.US)
        assertEquals(listOf("Today", "Yesterday"), days.map { it.title }.take(2))
        assertEquals(listOf(listOf(0, 1), listOf(2), listOf(3)), days.map { it.indices })
        assertEquals("Mon, Nov 10", days[2].title)
    }

    @Test fun testMinutesListened() {
        assertEquals("0", HistoryView.minutes(0))
        assertEquals("1", HistoryView.minutes(20))
        assertEquals("2", HistoryView.minutes(125))
    }

    /** 11. The context cards' second line (the desktop's `subtitleFor`). */
    @Test fun testRecentContextSubtitles() {
        fun c(kind: String, sub: String? = null) =
            RecentPlayContext(kind = kind, id = "x", title = "T", subtitle = sub, thumbnail = null, params = null, plays = 1, playedAt = 0)
        assertEquals("Playlist • You", HistoryView.subtitle(c("liked")))
        assertEquals("Artist", HistoryView.subtitle(c("artist")))
        assertEquals("Album", HistoryView.subtitle(c("album")))
        assertEquals("Radio", HistoryView.subtitle(c("radio")))
        assertEquals("Podcast • NPR", HistoryView.subtitle(c("podcast", "NPR")))
    }

    // MARK: picker

    @Test fun testPickerCountsFromYouTubeLibraryLine() {
        assertEquals("6 songs", AddToPlaylistSheet.count("Test Listener • 6 tracks"))
        assertEquals("1 song", AddToPlaylistSheet.count("Me • 1 track"))
        assertEquals("1204 songs", AddToPlaylistSheet.count("Me • 1,204 songs"))
        assertEquals("Playlist", AddToPlaylistSheet.count(null))
    }

    // MARK: episode tiles

    @Test fun testEpisodeTilesDraw() {
        val started = ShelfItem(kind = "episode", id = "MPEDx", title = "Ep", explicit = false, progress = 0.4)
        assertEquals(0.4, HomeView.episodeTile(started, live = null).progress!!, 0.0)
        assertFalse(HomeView.episodeTile(started, live = null).isNew)

        val fresh = ShelfItem(kind = "episode", id = "MPEDy", title = "New", explicit = false, newEpisode = true)
        assertNull(HomeView.episodeTile(fresh, live = null).progress)
        assertTrue("the blue dot", HomeView.episodeTile(fresh, live = null).isNew)

        // Live progress wins: started now → bar, no dot; played → neither.
        val live = EpisodeProgress(positionSecs = 300.0, durationSecs = 1200.0, fraction = 0.25, played = false, updatedAt = 1.0)
        assertEquals(0.25, HomeView.episodeTile(fresh, live = live).progress!!, 0.0)
        assertFalse(HomeView.episodeTile(fresh, live = live).isNew)
        val played = EpisodeProgress(positionSecs = 1200.0, durationSecs = 1200.0, fraction = 1.0, played = true, updatedAt = 2.0)
        assertNull(HomeView.episodeTile(started, live = played).progress)
        assertFalse(HomeView.episodeTile(fresh, live = played).isNew)

        val song = ShelfItem(kind = "song", id = "s", title = "S", explicit = false)
        assertNull(HomeView.episodeTile(song, live = null).progress)
    }

    // MARK: playlist smarts

    @Test fun testInterleaveOneSuggestionEveryTwoSongs() {
        val out = PlaylistSmarts.interleave(listOf("1", "2", "3", "4", "5").map(::s), listOf("a", "b", "c").map(::s))
        assertEquals(listOf("1", "2", "a", "3", "4", "b", "5"), out.map { it.videoId })
        assertEquals(listOf("1"), PlaylistSmarts.interleave(listOf(s("1")), listOf(s("a"))).map { it.videoId })
        // SyncDriftTests: the core's `smartshuffle::interleave`.
        assertEquals(listOf(1, 2, 100, 3, 4, 5), PlaylistSmarts.interleave(listOf(1, 2, 3, 4, 5), listOf(100)))
        assertEquals(listOf(1, 2), PlaylistSmarts.interleave(listOf(1, 2), listOf(9)))
        assertEquals(listOf(1, 2, 8, 3, 4), PlaylistSmarts.interleave(listOf(1, 2, 3, 4), listOf(8, 9)))
    }

    @Test fun testRowsChipsAndEnhance() {
        val m = PlaylistSmarts()
        val list = listOf("1", "2", "3", "4").map(::s)
        m.enhance = EnhanceState(playlistId = "P", on = true, recs = listOf(s("a"), s("b")), at = 0)
        val rows = m.rows(list, query = "")
        // Never a suggestion after the last song (the core's `interleave`; stream ios-sync2).
        assertEquals(listOf("1", "2", "a", "3", "4"), rows.map { it.song.videoId })
        assertEquals(listOf(2), rows.filter { it.suggestion }.map { it.index })
        // A find query hides Enhance; rows keep their index into what Play queues.
        val found = m.rows(list, query = "T3")
        assertEquals(listOf("3"), found.map { it.song.videoId })
        assertEquals(2, found.firstOrNull()?.index)
        // A chip filters and also hides Enhance; Play queues the chip's set.
        m.chips = LikedChips(chips = listOf(SmartChip(label = "Rock", kind = SmartChip.Kind.genre, videoIds = listOf("2", "4"))), done = 4, total = 4)
        m.chip = "Rock"
        assertEquals(listOf("2", "4"), m.queue(list, finding = false).map { it.videoId })
        assertFalse(m.enhanceActive(finding = false))
        m.chip = "Gone"
        assertEquals("an unknown chip filters nothing", 4, m.base(list).size)
    }
}
