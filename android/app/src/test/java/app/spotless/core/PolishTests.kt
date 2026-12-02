// Stream ios-polish: the picker's core calls. The link, album-line and mosaic cases
// (testWebLinksMapToScreens, testSharedLinksOpenWhatWasShared, testAlbumLibraryLine,
// testMosaicNeedsFourDifferentAlbums) belong to the app layer and components.
package app.spotless.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PolishTests {
    @Test fun testPickerCoreCallsOnMock() = runBlocking {
        val core = MockCoreClient()
        val lists = core.librarySnapshot().playlists
        val song = core.getPlaylist(id = lists[0].id).items[0]
        val before = core.playlistsContaining(videoId = song.videoId)
        assertTrue(before.contains(lists[0].id))
        core.removeFromPlaylistVideos(id = lists[0].id, videoIds = listOf(song.videoId))
        val after = core.playlistsContaining(videoId = song.videoId)
        assertFalse(after.contains(lists[0].id))
        core.addToPlaylist(id = lists[0].id, songs = listOf(song))
        val again = core.playlistsContaining(videoId = song.videoId)
        assertTrue(again.contains(lists[0].id))
    }
}
