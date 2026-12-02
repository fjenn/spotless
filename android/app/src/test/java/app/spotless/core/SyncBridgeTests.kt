// Stream magic-ib (I-B2): every SYNC-GAPS bridge method on the mock, so lanes P1–P3 can build on
// it. testRealCoreBridge needs the Rust core; testDebugLinkOnlyInDebugBuilds is with the app layer.
package app.spotless.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SyncBridgeTests {
    /// Runs the same checks on either client.
    private suspend fun exercise(core: CoreClient) {
        val n = core.restoreQueued(emptyList())
        assertEquals(0, n)
        core.smartTagsLiked()

        val pl = core.createPlaylist(name = "Bridge")
        val e0 = core.enhanceState(playlistId = pl.id)
        assertFalse(e0.on)
        val e1 = core.enhanceKeep(playlistId = pl.id, videoId = "x")
        assertEquals(pl.id, e1.playlistId)
        core.enhanceRemove(playlistId = pl.id, videoId = "x")

        core.deletePlaylist(id = pl.id)
        val deleted = core.deletedPlaylists()
        assertTrue("a deleted playlist can be recovered", deleted.any { it.id == pl.id })
        core.restorePlaylist(id = pl.id)
        val after = core.deletedPlaylists()
        assertFalse(after.any { it.id == pl.id })

        core.recentTracks(limit = 10)
        val stats = core.listeningStats(since = 0)
        assertTrue(stats.plays >= 0)
        core.topArtists(limit = 5)
        core.clearListeningHistory()
        val cleared = core.recentTracks(limit = 10)
        assertEquals(emptyList<RecentTrack>(), cleared)

        val blocked = core.blockArtist(id = "UCbridge", name = "Bridge Band")
        assertTrue(blocked.any { it.key == "UCbridge" })
        val list = core.blockedArtists()
        assertEquals(blocked.map { it.key }, list.map { it.key })
        val unblocked = core.unblockArtist(key = "UCbridge")
        assertFalse(unblocked.any { it.key == "UCbridge" })

        val folder = core.createFolder(name = "F")
        core.renameFolder(id = folder.id, name = "G")
        val snap = core.deleteFolder(id = folder.id)
        assertEquals("G", snap.folder.name)
        val back = core.restoreFolder(snap)
        assertEquals(folder.id, back.id)

        val pl2 = core.createPlaylist(name = "Cover")
        core.setPlaylistCover(playlistId = pl2.id, path = null)
        val cont = core.playlistContinuation(id = pl2.id)
        assertNull("a local playlist is one page", cont)
    }

    @Test fun testMockBridge() = runBlocking {
        val core = MockCoreClient()
        exercise(core)
        // Mock specifics the UI lanes lean on: chips need ≥ 5 liked tracks; Enhance ≈ one per two songs.
        val chips = core.smartTagsLiked()
        assertFalse(chips.chips.isEmpty())
        assertTrue(chips.chips.all { it.videoIds.size >= 5 })
        val on = core.enhanceSet(playlistId = "LOCALPLAYLIST:1", on = true, len = 10)
        assertEquals(5, on.recs.size)
        val n = core.restoreQueued(listOf(core.pool[0]))
        assertEquals(1, n)
    }

    /// The stats page's numbers before the history is cleared (the mock's deterministic history).
    @Test fun testMockStatsShape() = runBlocking {
        val core = MockCoreClient()
        val s = core.listeningStats(since = 0)
        assertEquals(168, s.hours.size)
        assertFalse(s.days.isEmpty())
        assertEquals(s.days.sumOf { it.second }, s.secs)
        assertEquals(3, s.streak)
        assertFalse(s.topSongs.isEmpty())
        assertEquals(s, decodeJson<ListeningStats>(encodeJson(s)))
    }

    @Test fun testFolderSnapshotRoundTrips() {
        val json = """{"folder":{"id":"F1","name":"A","parentId":null,"position":0,"createdAt":1,"updatedAt":2,"items":["P"]},"childFolders":[["F2",0]],"items":[["P",3]]}"""
        val snap = decodeJson<FolderSnapshot>(json)
        assertEquals("P", snap.items.firstOrNull()?.first)
        assertEquals(3, snap.items.firstOrNull()?.second)
        val again = decodeJson<FolderSnapshot>(encodeJson(snap))
        assertEquals(snap, again)
    }
}
