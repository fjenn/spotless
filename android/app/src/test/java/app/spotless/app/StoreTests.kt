// Store logic that needs no view: streaming quality and the account (LibrarySettingsTests.swift),
// Home's pure helpers, Your Library's view state, and the account library's bookkeeping.
package app.spotless.app

import app.spotless.core.BrowseItem
import app.spotless.core.BrowseKind
import app.spotless.core.MemoryUserDefaults
import app.spotless.core.MockCoreClient
import app.spotless.core.PlayContext
import app.spotless.core.SettingKey
import app.spotless.core.Shelf
import app.spotless.core.ShelfItem
import app.spotless.core.SongItem
import app.spotless.core.likedPlaylistId
import org.junit.Assert.*
import org.junit.Test
import java.net.HttpCookie

class StoreTests : MainTest() {
    private suspend fun mockApp(): AppModel = AppModel(core = MockCoreClient()).also { it.start() }

    private fun cookie(name: String, value: String, domain: String) = HttpCookie(name, value).apply { this.domain = domain; path = "/" }

    // MARK: streaming quality

    @Test fun testCoreQualityResolvesWifiCellularAndDataSaver() {
        // The desktop's five choices, the same values in the core's `quality`.
        assertEquals(listOf("Automatic", "Low", "Normal", "High", "Very high"), StreamQuality.choices.map { it.title })
        assertEquals("AUTO", StreamQuality.coreQuality(cellular = false, wifi = "auto", cell = "auto", dataSaver = false))
        assertEquals("LOW", StreamQuality.coreQuality(cellular = true, wifi = "auto", cell = "auto", dataSaver = false))
        assertEquals("HIGH", StreamQuality.coreQuality(cellular = true, wifi = "low", cell = "high", dataSaver = false))
        assertEquals("LOW", StreamQuality.coreQuality(cellular = false, wifi = "low", cell = "high", dataSaver = false))
        assertEquals("LOW", StreamQuality.coreQuality(cellular = false, wifi = "high", cell = "high", dataSaver = true))
        assertEquals("VERY_HIGH", StreamQuality.coreQuality(cellular = false, wifi = "very_high", cell = "normal", dataSaver = false))
        assertEquals("NORMAL", StreamQuality.coreQuality(cellular = true, wifi = "very_high", cell = "normal", dataSaver = false))
        assertEquals("auto", StreamQuality.normalized("bogus"))
        assertEquals("auto", StreamQuality.normalized(null))
    }

    @Test fun testQualityChoicesReachTheCoreSetting() = run {
        val app = mockApp()
        val wifi = !StreamQuality.shared.onCellular
        val key = if (wifi) SettingKey.streamQuality else SettingKey.cellularQuality
        app.settings.set(key, "low")
        StreamQuality.shared.apply()
        settle(100)
        assertEquals("the core's own `quality` is what playback reads", "LOW", app.core.getSettings()["quality"])
        app.settings.set(key, "high")
        StreamQuality.shared.apply()
        settle(100)
        assertEquals("HIGH", app.core.getSettings()["quality"])
        app.settings.set(SettingKey.dataSaver, true)
        StreamQuality.shared.apply()
        settle(100)
        assertEquals("Data Saver forces Low", "LOW", app.core.getSettings()["quality"])
    }

    @Test fun testShowUnplayableSetting() = run {
        val app = mockApp()
        assertFalse("on by default: greyed rows are listed", app.hidesUnplayable)
        app.settings.set(SettingKey.showUnplayable, false)
        assertTrue(app.hidesUnplayable)
    }

    // MARK: account

    @Test fun testSignInWithTheMockSetsTheAccountAndYourName() = run {
        val app = mockApp()
        assertFalse(app.account.signedIn)
        assertEquals("You", app.localUser)
        // Back on music.youtube.com but not signed in yet: keep watching.
        assertFalse(app.account.complete(listOf(cookie("YSC", "x", ".youtube.com"))))
        assertFalse(app.account.signedIn)

        assertTrue(app.account.complete(listOf(cookie("SAPISID", "s", ".youtube.com"), cookie("SID", "t", ".youtube.com"))))
        assertTrue(app.account.signedIn)
        assertEquals("Test Listener", app.account.account.displayName)
        assertEquals("your name across the app is the account's", "Test Listener", app.localUser)
        settle(200)
        assertTrue("the account's library loads on sign-in", app.account.youtube.loaded)
        assertTrue(app.account.youtube.playlists.isNotEmpty())
        val own = app.account.youtube.editable
        assertTrue("your own account playlist can take songs", own.isNotEmpty())
        assertTrue(app.isOwnPlaylist(own.first().id))

        app.account.signOut()
        assertFalse(app.account.signedIn)
        assertEquals("You", app.localUser)
        assertFalse("and is gone on sign-out", app.account.youtube.loaded)
    }

    // MARK: Home

    private fun tile(id: String, kind: String = "playlist") = ShelfItem(kind = kind, id = id, title = id, explicit = false)

    @Test fun testShortcutForContext() {
        assertNull(HomeStore.shortcut(PlayContext(PlayContext.Kind.search, "q", "q"), thumbnail = null))
        assertNull(HomeStore.shortcut(PlayContext(PlayContext.Kind.album, null, "x"), thumbnail = null))
        assertEquals(tile(likedPlaylistId, "liked").copy(title = "Liked Songs"),
                     HomeStore.shortcut(PlayContext(PlayContext.Kind.playlist, "liked", "Liked"), thumbnail = "t"))
        assertEquals(ShelfItem(kind = "album", id = "MPRE1", title = "RAM", thumbnail = "t", explicit = false),
                     HomeStore.shortcut(PlayContext(PlayContext.Kind.album, "MPRE1", "RAM"), thumbnail = "t"))
        assertEquals("daily_mix", HomeStore.shortcut(PlayContext(PlayContext.Kind.dailyMix, "dailymix:a", "Mix"), thumbnail = null)?.kind)
    }

    @Test fun testBumpedKeepsLikedFirstAndTheLimit() {
        val shortcuts = Shelf(id = "shortcuts", title = "", layout = Shelf.Layout.shortcuts, source = "local",
                              items = listOf(tile("liked", "liked")) + (1..7).map { tile("p$it") })
        val out = HomeStore.bumped(listOf(shortcuts), context = tile("p5"))
        assertEquals(listOf("liked", "p5", "p1", "p2", "p3", "p4", "p6", "p7"), out[0].items.map { it.id })
        val added = HomeStore.bumped(listOf(shortcuts), context = tile("new"))
        assertEquals(8, added[0].items.size)
        assertEquals("new", added[0].items[1].id)
        val liked = HomeStore.bumped(out, context = tile(likedPlaylistId, "liked"))
        assertEquals("liked", liked[0].items[0].id)
        assertEquals("shortcuts", HomeStore.bumped(emptyList(), context = tile("x"))[0].id)
    }

    @Test fun testBumpedSongAndMusicOnly() {
        val s = SongItem(videoId = "v2", title = "Two", artists = "A")
        val recent = Shelf(id = "recently_played", title = "Recently played", layout = Shelf.Layout.songs, source = "local",
                           items = listOf(tile("v1", "song"), tile("v2", "song")))
        assertEquals(listOf("v2", "v1"), HomeStore.bumped(listOf(recent), song = s)[0].items.map { it.id })
        val cards = recent.copy(items = listOf(tile("p1")))
        assertEquals("a card shelf is left alone", listOf(cards), HomeStore.bumped(listOf(cards), song = s))

        val mixed = Shelf(id = "jump", title = "Jump back in", layout = Shelf.Layout.cards, source = "local",
                          items = listOf(tile("p1"), tile("e1", "episode")))
        val pods = Shelf(id = "podcast_new", title = "New episodes", layout = Shelf.Layout.cards, source = "local", items = listOf(tile("p2")))
        val notice = Shelf(id = "offline", title = "You're offline", layout = Shelf.Layout.notice, source = "local", items = emptyList())
        assertEquals(listOf(notice, mixed.copy(items = listOf(tile("p1")))), HomeStore.musicOnly(listOf(notice, mixed, pods)))
        assertTrue(HomeStore.complete(listOf(mixed.copy(source = "youtube"))))
        assertFalse(HomeStore.complete(listOf(mixed)))
    }

    @Test fun testContextStartedMovesHomeAndRecents() = run {
        val app = mockApp()
        app.home.load { false }
        val ctx = PlayContext(PlayContext.Kind.album, "MPREb_ctx", "Ctx")
        app.contextStarted(ctx, thumbnail = "t")
        val first = app.home.shelves.first { it.layout == Shelf.Layout.shortcuts }.items
        assertTrue("the first tile after Liked Songs", first.take(2).any { it.id == "MPREb_ctx" })
        assertTrue(app.library.recentsKey("MPREb_ctx") > 0)
    }

    // MARK: Your Library's view state

    @Test fun testLibraryViewPrefsPersist() = run {
        val prefs = MemoryUserDefaults()
        val core = MockCoreClient()
        val app = AppModel(core = core, prefs = prefs)
        app.libraryFilter = "Playlists"
        app.librarySort = LibrarySort.custom
        app.libraryGrid = true
        app.library.touch("liked", at = 5.0)
        val again = AppModel(core = core, prefs = prefs)
        assertEquals("Playlists", again.libraryFilter)
        assertEquals(LibrarySort.custom, again.librarySort)
        assertTrue(again.libraryGrid)
        assertEquals(5.0, again.library.touches[likedPlaylistId])
        again.libraryFilter = "Albums"
        assertEquals("custom order only exists for playlists", LibrarySort.recents, again.librarySort)
        assertNull("the mock keeps nothing by default", AppModel(core = core).libraryFilter)
    }

    @Test fun testOfflineLeansOnDownloadedAndComesBack() = run {
        val prefs = MemoryUserDefaults()
        val app = AppModel(core = MockCoreClient(), prefs = prefs)
        app.libraryFilter = "Albums"
        val serial = app.homeSerial
        app.offlineChanged(true)
        assertEquals("Downloaded", app.libraryFilter)
        assertEquals("the chip you chose stays on disk", "Albums", prefs.string("library_filter"))
        app.offlineChanged(false)
        assertEquals("Albums", app.libraryFilter)
        assertEquals(serial + 2, app.homeSerial)
    }

    // MARK: the account library's bookkeeping

    @Test fun testYouTubeLibraryIndex() = run {
        val yt = YouTubeLibrary(MockCoreClient())
        yt.accountName = "Me"
        yt.playlists = listOf(BrowseItem(BrowseKind.playlist, "VLmine", "Mine", subtitle = "Me • 3 tracks"),
                              BrowseItem(BrowseKind.playlist, "VLtheirs", "Theirs", subtitle = "Someone • 9 tracks"))
        assertTrue(yt.owns("VLmine"))
        assertFalse(yt.owns("VLtheirs"))
        assertEquals(listOf("VLmine"), yt.editable.map { it.id })
        yt.noteAdded("VLmine", listOf("a", "b"))
        yt.noteAdded("VLmine", listOf("a"))
        assertEquals(mapOf("a" to listOf("VLmine"), "b" to listOf("VLmine")), yt.index)
        yt.noteRemoved("VLmine", listOf("a"))
        assertEquals(emptyList<String>(), yt.index["a"])
        yt.renamed("VLmine", to = "Renamed")
        assertEquals("Renamed", yt.playlists.first().title)
        yt.forget("VLmine")
        assertEquals(listOf("VLtheirs"), yt.playlists.map { it.id })
        assertEquals(emptyList<String>(), yt.index["b"])
        assertTrue(YouTubeLibrary.isAccountRow(BrowseItem(BrowseKind.playlist, "VLPLx", "X")))
        assertFalse(YouTubeLibrary.isAccountRow(BrowseItem(BrowseKind.playlist, likedPlaylistId, "Liked")))
        assertFalse(YouTubeLibrary.isAccountRow(BrowseItem(BrowseKind.playlist, YouTubeLibrary.onRepeatId, "On Repeat")))
    }
}
