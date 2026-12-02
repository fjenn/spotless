// The mock-only cases of the Swift test classes that otherwise drive the app (`AppModel`, stores,
// views): what each of those tests asks of the mock core, asked of it directly. Each test names the
// Swift case it comes from; the store halves are with the app layer's tests.
package app.spotless.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class MockContractTests {
    private lateinit var core: MockCoreClient
    private val owned = MockYouTubeState.ownedId
    private val saved = MockYouTubeState.savedId

    @Before fun setUp() {
        UserDefaults.standard = MemoryUserDefaults()
        core = MockCoreClient()
    }

    private suspend fun signIn() { core.accountSignIn(cookie = "SAPISID=s", expectAccount = null); core.getLibrary() }
    private suspend fun ytItems(id: String): List<SongItem> = core.getPlaylist(id).items

    private suspend fun until(timeout: Double = 4.0, ok: suspend () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + (timeout * 1000).toLong()
        while (System.currentTimeMillis() < end) { if (ok()) return true; delay(50) }
        return false
    }

    /// The export read and matched on the mock core, sitting in review (ImportReviewTests.review).
    private suspend fun review() {
        core.importStepMs = 10
        val p = core.importReadFile(url = "/tmp/my_spotify_data.zip")
        core.importStart(lists = p.lists.indices.toList())
        assertTrue(until { core.importStatus()?.phase == "review" })
    }

    // MARK: ParityGapsTests

    @Test fun testVideosChipPage() = runBlocking {
        val p = core.searchPage(query = "daft punk", filter = "videos", continuation = null)
        assertFalse(p.songs.isEmpty())
        assertTrue(p.songs.all { it.isVideo == true })
    }

    @Test fun testEffectsReachTheCoreAndStayForMusic() = runBlocking {
        val slowed = PlaybackEffects.presets[1].effects
        val got = ArrayList<CoreEvent>()
        core.setListener { name, json -> got.add(CoreEvent.decode(name, json)) }
        core.setPlaybackParams(slowed)
        assertEquals(slowed, core.withLock { core.fs.effects })
        assertEquals(CoreEvent.PlaybackParams(slowed), got.last())
        assertTrue(slowed.sameSound(PlaybackEffects(speed = 0.85, semitones = -3, reverb = slowed.reverb)))
    }

    @Test fun testLocalPlaylistDescriptionSaves() = runBlocking {
        core.updatePlaylist(id = "LOCALPLAYLIST:1", name = null, description = "Songs for the drive")
        assertEquals("Songs for the drive", core.librarySnapshot().playlists.first { it.id == "LOCALPLAYLIST:1" }.description)
    }

    @Test fun testAccountPlaylistGoesPublic() = runBlocking {
        signIn()
        val before = core.getPlaylist(owned)
        assertEquals("PRIVATE", before.privacy)
        core.editPlaylistDetails(playlistId = owned, name = null, description = "Summer", public = true)
        val after = core.getPlaylist(owned)
        assertEquals("PUBLIC", after.privacy)
        assertEquals("Summer", after.description)
        val other = core.getPlaylist(saved)
        assertNull("someone else's playlist has no switch", other.privacy)
    }

    // MARK: ParityGaps2Tests

    /// 1. Offline, the (mock) core's Home is the notice and your downloads.
    @Test fun testOfflineHomeComesFromTheCore() = runBlocking {
        core.downloadsSetSettings(DownloadSettingsPatch(offlineMode = true))
        val shelves = core.smartHome()
        assertEquals(Shelf.Layout.notice, shelves.firstOrNull()?.layout)
        assertEquals("You're offline", shelves.firstOrNull()?.title)
        assertFalse("nothing that needs YouTube", shelves.any { it.source == "youtube" })
    }

    /// 6. One rule: an empty library and an unanswered offer.
    @Test fun testImportOfferRule() = runBlocking {
        assertFalse("the mock library isn't empty", core.importOffer())
        core.importOfferDone()
        assertEquals("true", core.getSettings()[SettingKey.importDone])
        assertEquals("the onboarding flag outlives the mock", "true", MockCoreClient().getSettings()[SettingKey.importDone])
    }

    // MARK: MagicICTests

    private fun item(kind: String, id: String) = ShelfItem(kind = kind, id = id, title = id, explicit = false)
    private fun shortcuts(ids: List<String>) =
        Shelf(id = "shortcuts", title = "", layout = Shelf.Layout.shortcuts, source = "local", items = ids.map { item(if (it == "liked") "liked" else "playlist", it) })

    @Test fun testOfflineHomeIsYourDownloads() {
        val shelves = listOf(
            shortcuts(listOf("liked", "A", "B")),
            Shelf(id = "recently_played", title = "Recently played", layout = Shelf.Layout.cards, source = "local",
                  items = listOf("s1", "s2").map { ShelfItem(kind = "song", id = it, title = it, explicit = false) }),
            Shelf(id = "yt:0", title = "Quick picks", layout = Shelf.Layout.songs, source = "youtube", items = listOf(item("song", "y"))),
        )
        val dl = listOf(DownloadCollectionStatus(id = "B", kind = "playlist", title = "B", total = 3, done = 3, failed = 0, bytes = 0.0, addedAt = 1.0),
                        DownloadCollectionStatus(id = likedPlaylistId, kind = "liked", title = "Liked Songs", total = 9, done = 9, failed = 0, bytes = 0.0, addedAt = 2.0))
        // The mock stands in for the core's `offline_shelves` (crates/core/src/smart/home.rs).
        val off = MockCoreClient.offlineShelves(shelves, downloads = dl, done = setOf("s2"))
        assertEquals(listOf("offline", "shortcuts", "downloaded", "recently_played"), off.map { it.id })
        assertEquals(Shelf.Layout.notice, off[0].layout)
        assertEquals(listOf("liked", "B"), off[1].items.map { it.id })
        assertEquals("newest download first", listOf("liked", "B"), off[2].items.map { it.id })
        assertEquals(listOf("s2"), off[3].items.map { it.id })
    }

    // MARK: EntityMagicTests
    // testMockDiscographyComesFromTheArtistShelves needs the Rust `discography` function (no JVM
    // core library): `Discography.build` answers `.empty` without it, so it isn't ported here.

    @Test fun testMockRecommendationsSkipThePlaylistAndRefreshMoves() = runBlocking {
        val page = core.getPlaylist("LOCALPLAYLIST:8")
        val have = page.items.map { it.videoId }.toSet()
        val first = core.playlistRecommendations(playlistId = "LOCALPLAYLIST:8", n = 10, refresh = 0)
        assertEquals(10, first.size)
        assertTrue(first.all { !have.contains(it.song.videoId) })
        val next = core.playlistRecommendations(playlistId = "LOCALPLAYLIST:8", n = 10, refresh = 1)
        assertNotEquals(first.map { it.song.videoId }, next.map { it.song.videoId })
        // Adding one: it is in the playlist now, so it is not recommended again.
        core.addToPlaylist(id = "LOCALPLAYLIST:8", songs = listOf(first[0].song))
        val again = core.playlistRecommendations(playlistId = "LOCALPLAYLIST:8", n = 10, refresh = 0)
        assertFalse(again.any { it.song.videoId == first[0].song.videoId })
        try { core.setPlaylistSort(playlistId = "LOCALPLAYLIST:8", sort = "title"); fail("a local playlist has no YouTube order") } catch (_: MockError) {}
    }

    @Test fun testMockD1Commands() = runBlocking {
        val s = core.pool[3]
        val r = core.radioTracks(kind = "song", id = s.videoId, name = s.title)
        assertEquals("${s.title} Radio", r.title)
        assertEquals(s.videoId, r.items.firstOrNull()?.videoId)
        assertEquals(minOf(50, core.pool.size), r.items.size)
        val credits = core.songCredits(s)
        assertFalse(credits.sections.isEmpty())
        core.tasteSetExcluded(id = "P", kind = "playlist", title = null, videoIds = emptyList(), excluded = true)
        val excluded = core.tasteExcluded()
        assertEquals(listOf("P"), excluded)
    }

    // MARK: PlaylistSmartsTests

    @Test fun testMockFlow() = runBlocking {
        assertFalse("Liked Songs gets chips", core.smartTagsLiked().chips.isEmpty())
        assertEquals(false, core.enhanceState(playlistId = "LOCALPLAYLIST:8").on)
        val on = core.enhanceSet(playlistId = "LOCALPLAYLIST:8", on = true, len = 9)
        assertEquals(true, on.on)
        val first = on.recs.first()
        val kept = core.enhanceKeep(playlistId = "LOCALPLAYLIST:8", videoId = first.videoId)
        assertFalse(kept.recs.contains(first))
        val second = kept.recs.first()
        val removed = core.enhanceRemove(playlistId = "LOCALPLAYLIST:8", videoId = second.videoId)
        assertFalse(removed.recs.contains(second))
        assertEquals(false, core.enhanceSet(playlistId = "LOCALPLAYLIST:8", on = false, len = 9).on)
    }

    // MARK: ImportReviewTests

    @Test fun testPickMovesCounts() = runBlocking {
        review()
        val before = core.importStatus()!!
        val rows = core.importRows(tier = "check")
        assertTrue(rows.isNotEmpty() && rows.all { it.pick != null && it.candidates.isNotEmpty() })
        assertTrue(core.importRows(tier = "missing").all { it.pick == null })
        assertTrue(core.importRows(tier = "matched").all { it.candidates.isEmpty() })
        val left = core.importPick(key = rows[0].key, song = null)
        assertEquals(before.check - 1, left.check)
        assertEquals(before.missing + 1, left.missing)
        val right = core.importPick(key = rows[1].key, song = rows[1].pick)
        assertEquals(before.matched + 1, right.matched)
        // The core's rows follow: the left-out one is under Not found now.
        val missing = core.importRows(tier = "missing")
        assertTrue(missing.any { it.key == rows[0].key })
    }

    @Test fun testCreateGoesToDone() = runBlocking {
        review()
        val got = ArrayList<String>()
        core.setListener { name, _ -> got.add(name) }
        core.importCreate(names = mapOf(1 to "Renamed"), local = true)
        val s = core.importStatus()
        assertEquals("done", s?.phase)
        assertEquals(6, s?.results?.size)
        assertEquals("Renamed", s?.results?.get(1)?.name)
        assertTrue(got.contains("import-progress"))
        try { core.importCreate(names = emptyMap(), local = true); fail("nothing in review any more") } catch (_: MockError) {}
    }

    @Test fun testDecodesCoreRows() {
        val json = """
        [{"key":"4uLU6hMCjMI75M1A2tKUQC","title":"Get Lucky","artists":"Daft Punk, Pharrell Williams","album":"Random Access Memories",
          "durationMs":369000,"tier":"check","pick":{"video_id":"5NV6Rdv1a3I","title":"Get Lucky","artists":"Daft Punk"},
          "candidates":[{"video_id":"5NV6Rdv1a3I","title":"Get Lucky","artists":"Daft Punk"}]}]
        """
        val rows = decodeJson<List<ImportRow>>(json)
        assertEquals("5NV6Rdv1a3I", rows.firstOrNull()?.pick?.videoId)
        val done = decodeJson<ImportResult>("""{"kind":"playlist","name":"x","id":"LOCALPLAYLIST:3","local":true,"added":1,"missing":0,"removed":0,"updated":true}""")
        assertEquals(true, done.updated)
    }

    // MARK: YouTubeLibraryTests

    @Test fun testSignedOutNothingFromTheAccount() = runBlocking {
        assertEquals(emptyList<BrowseItem>(), core.getLibrary())
        assertEquals(emptyList<String>(), core.readonlyPlaylists())
        try { core.createYouTubePlaylist(title = "Nope"); fail("needs an account") } catch (e: CoreFailure) { assertEquals("Sign in to YouTube first.", e.message) }
    }

    @Test fun testSignInListsTheAccountsPlaylistsAndSignOutDropsThem() = runBlocking {
        val got = ArrayList<String>()
        core.setListener { name, _ -> got.add(name) }
        signIn()
        assertEquals(listOf(owned, saved), core.getLibrary().map { it.id })
        assertEquals(MockCoreClient.mockAccount, core.getAccount())
        assertEquals(listOf(saved), core.readonlyPlaylists())
        assertTrue(core.getPlaylist(owned).owned)
        assertFalse(core.getPlaylist(saved).owned)
        core.signOut()
        assertEquals(emptyList<BrowseItem>(), core.getLibrary())
        assertEquals(listOf("auth-changed", "auth-changed"), got)
        // A brand account asks for a channel pick; a changed account is refused on a re-mint.
        assertEquals(true, core.accountSignIn(cookie = "SAPISID=multi", expectAccount = null).selectionRequired)
        assertEquals("Test Listener Music", core.switchAccount(selectionKey = "k2").name)
        try { core.accountSignIn(cookie = "SAPISID=other", expectAccount = "someone"); fail("account changed") } catch (_: MockError) {}
        try { core.accountSignIn(cookie = "NID=1", expectAccount = null); fail("no SAPISID") } catch (_: MockError) {}
    }

    @Test fun testAccountPlaylistEditsThroughTheSharedCalls() = runBlocking {
        signIn()
        val song = core.pool[30]
        core.addToPlaylist(id = owned, songs = listOf(song))
        assertTrue(ytItems(owned).any { it.videoId == song.videoId })
        assertEquals(listOf(owned), core.playlistIndex()[song.videoId])
        assertFalse("YouTube already had it", core.addToPlaylist(playlistId = owned, videoId = song.videoId))
        core.removeFromPlaylistVideos(id = owned, videoIds = listOf(song.videoId))
        assertFalse(ytItems(owned).any { it.videoId == song.videoId })
        try { core.addToPlaylist(playlistId = saved, videoId = song.videoId); fail("someone else's playlist") } catch (e: CoreFailure) { assertEquals("not_editable", e.message) }
        assertNotNull(core.librarySnapshot().lastTouched?.get(owned))
        core.updatePlaylist(id = owned, name = "Road Trip 2", description = null)
        assertEquals("Road Trip 2", core.getLibrary().first { it.id == owned }.title)
        val made = core.createYouTubePlaylist(title = "New one")
        assertEquals(made, core.getLibrary().first().id)
        core.deletePlaylist(id = made)
        assertFalse(core.getLibrary().any { it.id == made })
        core.setLiked(song, liked = true)
        assertEquals(Rating.like, core.withLock { core.fs.yt.ratings[song.videoId] })
        val channel = core.getArtist("UCRr1xG_2WIDs18a6cIiCxeA").channelId
        core.subscribe(channelId = channel, subscribed = true)
        assertTrue(core.getArtist("UCRr1xG_2WIDs18a6cIiCxeA").subscribed)
    }

    @Test fun testReorderThroughTheClientMatchesTheTarget() = runBlocking {
        signIn()
        val rows = ytItems(owned).mapNotNull { it.setVideoId }
        val target = listOf(rows[3], rows[0], rows[1], rows[2]) + rows.drop(4)
        core.reorderYouTubePlaylist(owned, from = rows, to = target)
        val now = ytItems(owned).mapNotNull { it.setVideoId }
        assertEquals(target, now)
    }

    // MARK: DeviceSyncTests (the mock's side of the pairing flows)

    @Test fun testJoinWithACodeLinks() = runBlocking {
        val got = ArrayList<CoreEvent>()
        core.setListener { name, json -> got.add(CoreEvent.decode(name, json)) }
        val s = core.syncJoin(code = "482913", qr = null, host = null, port = null)
        assertTrue(s.paired)
        assertEquals(listOf("MacBook Pro"), s.peers.map { it.name })
        assertEquals(CoreEvent.SyncChanged(s), got.last())
    }

    @Test fun testWrongCodeSaysTriesLeft() = runBlocking {
        try { core.syncJoin(code = "000000", qr = null, host = null, port = null); fail() } catch (e: CoreFailure) {
            assertEquals("That code didn't match. 2 tries left.", PairingError.from(e.message).message)
        }
        try { core.syncJoin(code = "12", qr = null, host = null, port = null); fail() } catch (e: CoreFailure) { assertEquals("bad_code", e.message) }
        core.sync.joinError = "no_host"
        try { core.syncJoin(code = "482913", qr = null, host = null, port = null); fail() } catch (e: CoreFailure) {
            assertEquals(PairingError.unreachable, PairingError.from(e.message))
        }
    }

    @Test fun testPairLinkJoins() = runBlocking {
        assertTrue(core.syncJoin(code = null, qr = MockSyncState.qr, host = null, port = null).paired)
    }

    @Test fun testShowCodeThenTheOtherDeviceJoins() = runBlocking {
        val start = core.syncStartPairing()
        assertEquals(MockSyncState.code, start.code)
        assertEquals(start.pairing, core.syncStatus().pairing)
        core.mockSyncJoinedByPeer()
        assertTrue(core.syncStatus().paired)
        assertNull(core.syncStatus().pairing)
    }

    @Test fun testCancelWithdrawsTheCodeUnlinkAndSyncNow() = runBlocking {
        core.syncStartPairing()
        assertNull(core.syncCancelPairing().pairing)
        core.mockSyncLink(pending = 3, error = "offline")
        val synced = core.syncNow()
        assertEquals(0, synced.pending)
        assertNull(synced.lastError)
        assertFalse(core.syncSetActive(false).active)
        assertEquals(SyncStatus.unlinked, core.syncUnpair())
    }

    // MARK: VideoTests (the mock swaps versions like the core)

    @Test fun testSwitchVersionSwapsTheCounterpart() = runBlocking {
        val song = core.pool[0].copy(counterpart = "videoTwin", counterpartThumbnail = "https://x/v.jpg")
        core.playSingle(song, from = null)
        core.switchVersion()
        val now = core.getQueue().items[0]
        assertEquals("videoTwin", now.videoId)
        assertEquals(song.videoId, now.counterpart)
        assertEquals(true, now.isVideo)
        assertEquals("https://x/v.jpg", now.thumbnail)
        core.switchVersion()
        assertEquals(song.videoId, core.getQueue().items[0].videoId)
    }

    // MARK: the event stream (both doors carry the same events)

    @Test fun testEventsReachTheListenerAndDecode() = runBlocking {
        val got = ArrayList<CoreEvent>()
        core.setListener { name, json -> got.add(CoreEvent.decode(name, json)) }
        val page = core.getPlaylist("LOCALPLAYLIST:1")
        core.playPlaylist(items = page.items, start = 0, context = PlayContext(kind = PlayContext.Kind.playlist, id = "LOCALPLAYLIST:1", title = "x"), shuffle = false)
        assertTrue(got.none { it is CoreEvent.Unknown })
        assertTrue(got[0] is CoreEvent.QueueChanged)
        assertEquals(page.items[0].videoId, (got.first { it is CoreEvent.NowPlayingChanged } as CoreEvent.NowPlayingChanged).now.videoId)
        assertEquals(CoreEvent.PlaybackState(paused = false), got.last { it is CoreEvent.PlaybackState })
        core.setLiked(page.items[0], liked = false)
        assertTrue(got.contains(CoreEvent.RatingChanged(page.items[0].videoId, Rating.indifferent)))
        assertTrue(got.contains(CoreEvent.LibraryChanged("liked")))
        assertTrue("the ticker moves the position", until { got.count { it is CoreEvent.Position } >= 2 })
    }
}
