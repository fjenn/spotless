// Links in (PolishTests.testWebLinksMapToScreens) and the deep links `Router.handle` routes
// (the hosts the iOS UI tests and screenshots drive).
package app.spotless.app

import app.spotless.components.sheetRows
import app.spotless.core.Discography
import app.spotless.core.MockCoreClient
import app.spotless.core.MockSyncState
import app.spotless.core.PlaylistViewSort
import org.junit.Assert.*
import org.junit.Test

class LinksTests : MainTest() {
    @Test fun testWebLinksMapToScreens() {
        assertEquals(LinkTarget.Song("4D7u5KF7SP8"), LinkTarget.parse("https://music.youtube.com/watch?v=4D7u5KF7SP8&si=x"))
        assertEquals(LinkTarget.Song("4D7u5KF7SP8"), LinkTarget.parse("https://youtu.be/4D7u5KF7SP8"))
        assertEquals(LinkTarget.Song("abc"), LinkTarget.parse("youtu.be/abc"))
        assertEquals(LinkTarget.Song("abc"), LinkTarget.parse("https://www.youtube.com/watch?v=abc"))
        assertEquals(LinkTarget.Album("MPREb_K8qWMWVqXGi"), LinkTarget.parse("https://music.youtube.com/browse/MPREb_K8qWMWVqXGi"))
        assertEquals(LinkTarget.Album("OLAK5uy_abc"), LinkTarget.parse("https://music.youtube.com/playlist?list=OLAK5uy_abc"))
        assertEquals(LinkTarget.Playlist("VLPL123"), LinkTarget.parse("https://music.youtube.com/playlist?list=PL123"))
        assertEquals(LinkTarget.Playlist("VLPL123"), LinkTarget.parse("https://music.youtube.com/browse/VLPL123"))
        assertEquals(LinkTarget.Artist("UCRr1xG_2WIDs18a6cIiCxeA"), LinkTarget.parse("https://music.youtube.com/channel/UCRr1xG_2WIDs18a6cIiCxeA"))
        assertEquals(LinkTarget.Spotify("https://open.spotify.com/playlist/37i9"), LinkTarget.parse("https://open.spotify.com/playlist/37i9"))
        assertNull(LinkTarget.parse("https://example.com/watch?v=x"))
        assertNull(LinkTarget.parse("https://music.youtube.com/"))
    }

    @Test fun testUrlParts() {
        val u = AppUrl.parse("spotless://show/PODURL%3Ahttps%3A%2F%2Fx.y%2Ffeed?title=A%20B&flag")
        assertEquals("spotless", u.scheme)
        assertEquals("show", u.host)
        assertEquals(listOf("PODURL:https://x.y/feed"), u.pathComponents)
        assertEquals(listOf("title" to "A B", "flag" to null), u.queryItems)
        assertNull(AppUrl.removingPercentEncoding("%zz"))
    }

    @Test fun testDeepLinksRoute() = run {
        val app = AppModel(core = MockCoreClient())
        val r = app.router
        r.handle("spotless://album/MPREb_x", app)
        assertEquals(listOf<Route>(Route.Album("MPREb_x")), r.path(Tab.home))
        r.handle("encore://playlist/VLLM", app)
        assertEquals(Route.Liked, r.path(Tab.home).last())
        r.handle("spotless://playlist/VLPL1?find=love&sort=recent", app)
        assertEquals(PlaylistFindRequest(id = "VLPL1", query = "love", sort = PlaylistViewSort.recentlyAdded), r.playlistFind)
        r.handle("spotless://discography/UC1?filter=singles", app)
        assertEquals(DiscographyRequest("UC1", Discography.Filter.singles), r.discography)

        r.handle("spotless://search?q=daft%20punk&chip=podcasts", app)
        assertEquals(Tab.search, r.tab)
        assertEquals("daft punk", r.searchQuery)
        assertTrue(r.searchFocused)
        assertEquals("Podcasts & Shows", r.searchCategory)

        r.handle("spotless://home?chip=podcasts", app)
        assertEquals(Tab.home, r.tab)
        assertEquals("Podcasts", r.homeChip)
        assertTrue("home resets the stack", r.path(Tab.home).isEmpty())

        r.handle("spotless://library?filter=Playlists&sort=alphabetical&grid=1", app)
        assertEquals(Tab.library, r.tab)
        assertEquals("Playlists", app.libraryFilter)
        assertEquals(LibrarySort.alphabetical, app.librarySort)
        assertTrue(app.libraryGrid)

        r.handle("spotless://settings/eq", app)
        assertEquals(listOf(Route.Settings, Route.SettingsPage(SettingsPage.equalizer)), r.path(Tab.library))
        assertTrue(r.pop())
        assertEquals(listOf<Route>(Route.Settings), r.path(Tab.library))

        r.handle("spotless://lyrics", app)
        assertTrue(r.nowPlayingOpen && r.lyricsOpen)
        r.handle("spotless://create", app)
        assertEquals(SheetSubject.Create, app.sheet)
        val create = app.sheetRows(SheetSubject.Create)
        assertEquals(listOf("Playlist", "Folder", "Import from Spotify"), create.map { it.title })
        create.last().action()
        settle(600)
        assertTrue("Create opens the Spotify import", app.importOpen)
        app.importOpen = false
        r.handle("spotless://toast?text=Hello", app)
        assertEquals("Hello", app.toast?.text)

        // A web link through the same door.
        r.handle("https://music.youtube.com/browse/MPREb_web", app)
        assertFalse("links dismiss the overlays", r.nowPlayingOpen)
        assertEquals(Route.Album("MPREb_web"), r.path(Tab.library).last())
    }

    @Test fun testTabReselect() = run {
        val r = Router()
        r.push(Route.Liked)
        r.select(Tab.home)
        assertTrue("re-tap pops to root", r.path(Tab.home).isEmpty())
        r.select(Tab.home)
        assertEquals(1, r.scrollToTopSerial[Tab.home])
        r.select(Tab.search)
        r.select(Tab.search)
        assertTrue("Search's root re-tap focuses the field", r.searchFocused)
    }

    @Test fun testPairLinkJoins() = run {
        val app = AppModel(core = MockCoreClient())
        app.devices.discoveryTries = 0
        app.devices.refresh()
        app.router.handle(MockSyncState.qr, app)
        settle(300)
        assertTrue(app.devices.sheetOpen)
        assertEquals(DeviceSyncStore.Step.success, app.devices.step)
    }
}
