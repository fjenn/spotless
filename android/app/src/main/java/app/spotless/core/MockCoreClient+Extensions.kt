// DEV ONLY: the mock's answers that Swift keeps as `extension MockCoreClient` next to the models
// they belong to: Core/DeviceSync.swift (device sync), Core/AccountClient.swift (the YouTube
// account), Core/YouTubeLibraryClient.swift (its library), Core/CoreClient+Browse / +Polish /
// +Ported.swift, Screens/ImportReview.swift (the import's review step) and
// Playback/VideoSurface.swift (`switchVersion`).
package app.spotless.core

import kotlinx.serialization.Serializable
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.max
import kotlin.math.min

// MARK: device sync (Core/DeviceSync.swift)

/// The mock's sync state. `code` is fixed so screenshots are stable.
class MockSyncState {
    var status: SyncStatus = SyncStatus.unlinked
    /// The next `sync_join` fails with this core error (tests, screenshots).
    var joinError: String? = null

    companion object {
        const val code = "482913"
        const val qr = "spotless://pair?v=1&code=482913&addr=192.168.1.20%3A47615&dev=5f2c9a7e0b1d4c3a&name=iPhone"
    }
}

@Serializable private data class SyncChangedPayload(val status: SyncStatus, val entities: List<String>)

// MARK: account (Core/AccountClient.swift)

/// The mock's account, per client. Weak keys: a client's account must not outlive it.
class MockAccounts {
    data class Entry(val account: YouTubeAccount, val cookie: String?)
    private val byClient: MutableMap<Any, Entry> = Collections.synchronizedMap(WeakHashMap())
    fun get(c: Any): Entry = byClient[c] ?: Entry(YouTubeAccount.signedOut, null)
    fun set(c: Any, v: Entry) { byClient[c] = v }

    companion object { val shared = MockAccounts() }
}

internal val mockAccountValue = YouTubeAccount(signedIn = true, name = "Test Listener", handle = "@testlistener",
                                               email = null, thumbnail = null, channelId = "UCmockchannel", canSwitch = false)

// MARK: the account's library (Core/YouTubeLibraryClient.swift)

class MockYouTubePlaylist(var card: BrowseItem, var items: MutableList<SongItem>)

/// The mock's account library: one playlist you own and one saved from someone else, filled from
/// the fixture pool; edits land here so the UI and the tests can read them back.
class MockYouTubeState {
    var playlists: MutableList<MockYouTubePlaylist> = ArrayList()
    var albums: List<BrowseItem> = emptyList()
    var subscriptions: List<BrowseItem> = emptyList()
    /// Albums' audio playlists liked (`set_album_saved`), and channels subscribed.
    var likedPlaylists: MutableSet<String> = HashSet()
    var subscribed: MutableSet<String> = HashSet()
    var ratings: MutableMap<String, Rating> = HashMap()
    var synced: MutableSet<String> = HashSet()
    /// The core's `touched` stamps for edited account playlists (`lastTouched` in the snapshot).
    var touched: MutableMap<String, Double> = HashMap()
    /// Edit playlist's description and Public switch, read back by `get_playlist`.
    var descriptions: MutableMap<String, String> = HashMap()
    var privacy: MutableMap<String, String> = HashMap()
    var seeded = false

    companion object {
        const val ownedId = "VLPLmockowned"
        const val savedId = "VLPLmocksaved"
    }
}

@Serializable private data class TouchedPayload(val scope: String = "touched", val itemId: String, val at: Double)

private fun durationSecs(d: String?): Int? {
    if (d == null) return null
    val parts = d.split(":").filter { it.isNotEmpty() }.mapNotNull { it.toIntOrNull() }
    if (parts.isEmpty()) return null
    return parts.fold(0) { a, b -> a * 60 + b }
}

/// 3:45 from milliseconds. (Swift's `mmss`, Screens/ImportReview.swift.)
private fun mockMmss(ms: Int?): String? {
    if (ms == null || ms <= 0) return null
    val s = ms / 1000
    return "${s / 60}:" + String.format(Locale.US, "%02d", s % 60)
}

abstract class MockCoreExtensions(fixtures: FixtureSource) : MockCoreState(fixtures) {

    // MARK: device sync

    private fun syncChanged(): SyncStatus {
        val s = withLock { sync.status }
        emit("sync-changed", SyncChangedPayload(status = s, entities = emptyList()))
        return s
    }

    override suspend fun syncStatus(): SyncStatus = withLock { sync.status }

    override suspend fun syncStartPairing(): SyncPairingStart {
        val start = SyncPairingStart(code = MockSyncState.code, qr = MockSyncState.qr, expiresAt = nowSecs() + 300,
                                     port = 47615, addrs = listOf("192.168.1.20"))
        withLock { sync.status = sync.status.copy(pairing = start.pairing, lanPort = 47615) }
        syncChanged()
        return start
    }

    override suspend fun syncCancelPairing(): SyncStatus {
        withLock { sync.status = sync.status.copy(pairing = null) }
        return syncChanged()
    }

    override suspend fun syncJoin(code: String?, qr: String?, host: String?, port: Int?): SyncStatus {
        pause()
        withLock { sync.joinError }?.let { throw CoreFailure(it) }
        val digits = (code ?: qr?.let { CodeEntry.read(it).digits } ?: "").filter { it.isDigit() }
        if (digits.length != 6) throw CoreFailure("bad_code")
        if (digits == "000000") throw CoreFailure("wrong_code:2")
        mockSyncLink()
        return syncChanged()
    }

    override suspend fun syncUnpair(): SyncStatus {
        withLock { sync.status = SyncStatus.unlinked }
        return syncChanged()
    }

    override suspend fun syncNow(): SyncStatus {
        withLock { sync.status = sync.status.copy(lastSync = nowSecs(), lastError = null, pending = 0) }
        return syncChanged()
    }

    override suspend fun syncSetActive(active: Boolean): SyncStatus {
        withLock { sync.status = sync.status.copy(active = active) }
        return syncStatus()
    }

    /// Linked with a Mac (tests and screenshots): `pending` changes waiting, and a last error.
    fun mockSyncLink(pending: Int = 0, error: String? = null, lastSyncAgo: Double = 5.0) {
        val now = nowSecs()
        withLock {
            sync.status = sync.status.copy(
                paired = true, pairId = "9b1e6f3c2d7a4e85", pairing = null,
                peers = listOf(SyncPeer(id = "a41c7e2b90d35f68", name = "MacBook Pro", platform = "mac", lastSeen = now - lastSyncAgo, lan = true)),
                pending = pending, lastError = error, lastSync = now - lastSyncAgo)
        }
    }

    /// The device showing the code has been joined (tests): a new peer and the code withdrawn.
    fun mockSyncJoinedByPeer() {
        mockSyncLink()
        syncChanged()
    }

    /// The device showing the code saw its last wrong try (tests).
    fun mockSyncCodeWithdrawn() {
        withLock { sync.status = sync.status.copy(pairing = null) }
        syncChanged()
    }

    // MARK: account
    // The mock signs in on any cookie header with a SAPISID (what the core's `sign_in` checks
    // first), as a fixed test channel; a `SAPISID` of `multi` asks for a channel pick, like a
    // brand account.

    override suspend fun getAccount(): YouTubeAccount = MockAccounts.shared.get(this).account

    override suspend fun accountSignIn(cookie: String, expectAccount: String?): YouTubeAccount {
        val sapisid = YouTubeCookies.sapisid(cookie) ?: throw MockError.missing("SAPISID")
        if (expectAccount != null && MockAccounts.shared.get(this).cookie?.let { YouTubeCookies.sapisid(it) } != expectAccount) {
            throw MockError.missing("account changed")
        }
        val account = if (sapisid == "multi") YouTubeAccount(signedIn = true, canSwitch = true, selectionRequired = true) else mockAccountValue
        MockAccounts.shared.set(this, MockAccounts.Entry(account, cookie))
        emit("auth-changed", account)
        return account
    }

    override suspend fun signOut(): YouTubeAccount {
        MockAccounts.shared.set(this, MockAccounts.Entry(YouTubeAccount.signedOut, null))
        emit("auth-changed", YouTubeAccount.signedOut)
        return YouTubeAccount.signedOut
    }

    override suspend fun accountIdentities(): List<AccountIdentity> = listOf(
        AccountIdentity(selectionKey = "k1", name = "Test Listener", handle = "@testlistener", selected = false),
        AccountIdentity(selectionKey = "k2", name = "Test Listener Music", handle = "@testlistenermusic", selected = false))

    override suspend fun switchAccount(selectionKey: String): YouTubeAccount {
        val pick = accountIdentities().firstOrNull { it.selectionKey == selectionKey } ?: throw MockError.missing(selectionKey)
        val a = mockAccountValue.copy(name = pick.name, handle = pick.handle, canSwitch = true)
        MockAccounts.shared.set(this, MockAccounts.Entry(a, MockAccounts.shared.get(this).cookie))
        emit("auth-changed", a)
        return a
    }

    override suspend fun accountWatch() {}

    // MARK: the account's library

    val mockSignedIn: Boolean get() = MockAccounts.shared.get(this).account.signedIn

    /// Seeds the account's library the first time it is asked for while signed in.
    private fun ytSeedLocked() {
        if (fs.yt.seeded) return
        fs.yt.seeded = true
        val name = mockAccountValue.name ?: "You"
        fun rows(from: Int, n: Int, prefix: String): MutableList<SongItem> =
            poolSlice(from, n).mapIndexed { i, s -> s.copy(setVideoId = "$prefix$i") }.toMutableList()
        val mine = rows(0, 6, "own")
        val theirs = rows(10, 5, "sav")
        fs.yt.playlists = arrayListOf(
            MockYouTubePlaylist(BrowseItem(kind = BrowseKind.playlist, id = MockYouTubeState.ownedId, title = "Road Trip", subtitle = "$name • ${mine.size} tracks",
                                           thumbnail = mine.firstOrNull()?.thumbnail), mine),
            MockYouTubePlaylist(BrowseItem(kind = BrowseKind.playlist, id = MockYouTubeState.savedId, title = "Late Night Jazz", subtitle = "Jazz Radio • ${theirs.size} tracks",
                                           thumbnail = theirs.firstOrNull()?.thumbnail), theirs),
        )
    }

    private fun requireAccount() {
        if (!mockSignedIn) throw CoreFailure("Sign in to YouTube first.")
    }

    override suspend fun getLibrary(): List<BrowseItem> {
        if (!mockSignedIn) return emptyList()
        return withLock { ytSeedLocked(); fs.yt.playlists.map { it.card } }
    }
    override suspend fun getLibraryAlbums(): List<BrowseItem> = if (mockSignedIn) withLock { fs.yt.albums } else emptyList()
    override suspend fun getLibraryArtists(): List<BrowseItem> = emptyList()
    override suspend fun getLibrarySubscriptions(): List<BrowseItem> = if (mockSignedIn) withLock { fs.yt.subscriptions } else emptyList()
    override suspend fun subscribe(channelId: String, subscribed: Boolean) {
        requireAccount()
        withLock { if (subscribed) fs.yt.subscribed.add(channelId) else fs.yt.subscribed.remove(channelId) }
    }
    override suspend fun setAlbumSaved(playlistId: String, saved: Boolean) {
        requireAccount()
        withLock { if (saved) fs.yt.likedPlaylists.add(playlistId) else fs.yt.likedPlaylists.remove(playlistId) }
    }
    override suspend fun playlistIndex(): Map<String, List<String>> = withLock {
        val out = LinkedHashMap<String, MutableList<String>>()
        for (p in fs.yt.playlists) {
            if (p.card.id != MockYouTubeState.ownedId) continue
            for (s in p.items) out.getOrPut(s.videoId) { ArrayList() }.add(p.card.id)
        }
        out
    }
    override suspend fun syncPlaylistIndex(): Map<String, List<String>> = playlistIndex()
    override suspend fun readonlyPlaylists(): List<String> = if (mockSignedIn) listOf(MockYouTubeState.savedId) else emptyList()
    override suspend fun createYouTubePlaylist(title: String): String {
        requireAccount()
        return withLock {
            ytSeedLocked()
            val id = "VLPLmocknew${fs.yt.playlists.size}"
            fs.yt.playlists.add(0, MockYouTubePlaylist(BrowseItem(kind = BrowseKind.playlist, id = id, title = title, subtitle = "${mockAccountValue.name ?: "You"} • 0 tracks"), ArrayList()))
            id
        }
    }
    override suspend fun editPlaylistDetails(playlistId: String, name: String?, description: String?, public: Boolean?) {
        requireAccount()
        withLock {
            val i = ytIndexLocked(playlistId)
            if (i != null && name != null) fs.yt.playlists[i].card = fs.yt.playlists[i].card.copy(title = name)
            if (description != null) fs.yt.descriptions[playlistId] = description
            if (public != null) fs.yt.privacy[playlistId] = if (public) "PUBLIC" else "PRIVATE"
        }
        ytTouched(playlistId)
    }
    override suspend fun deleteYouTubePlaylist(playlistId: String) {
        requireAccount()
        withLock { fs.yt.playlists.removeAll { it.card.id == playlistId } }
    }
    override suspend fun addToPlaylist(playlistId: String, videoId: String): Boolean {
        requireAccount()
        val song = song(videoId = videoId)
        val added = withLock {
            val i = ytIndexLocked(playlistId) ?: throw MockError.missing(playlistId)
            if (playlistId == MockYouTubeState.savedId) throw CoreFailure("not_editable")
            if (fs.yt.playlists[i].items.any { it.videoId == videoId }) return@withLock false
            fs.yt.playlists[i].items.add(song.copy(setVideoId = "new${fs.yt.playlists[i].items.size}-$videoId"))
            true
        }
        ytTouched(playlistId)
        return added
    }
    override suspend fun removeFromPlaylist(playlistId: String, videoId: String, setVideoId: String) =
        removeManyFromPlaylist(playlistId = playlistId, tracks = listOf(videoId to setVideoId))
    override suspend fun removeManyFromPlaylist(playlistId: String, tracks: List<Pair<String, String>>) {
        requireAccount()
        val drop = tracks.map { it.second }.toSet()
        withLock {
            ytIndexLocked(playlistId)?.let { i -> fs.yt.playlists[i].items.removeAll { drop.contains(it.setVideoId ?: "") } }
        }
        ytTouched(playlistId)
    }
    override suspend fun moveInPlaylist(playlistId: String, setVideoId: String, before: String?) {
        requireAccount()
        withLock {
            val i = ytIndexLocked(playlistId) ?: return@withLock
            val rows = fs.yt.playlists[i].items
            val from = rows.indexOfFirst { it.setVideoId == setVideoId }
            if (from < 0) return@withLock
            val row = rows.removeAt(from)
            val to = before?.let { b -> rows.indexOfFirst { it.setVideoId == b }.takeIf { it >= 0 } } ?: rows.size
            rows.add(to, row)
        }
        ytTouched(playlistId)
    }
    override suspend fun markSynced(ids: List<String>) { withLock { fs.yt.synced.addAll(ids) } }
    override suspend fun rate(videoId: String, rating: Rating) {
        requireAccount()
        withLock { fs.yt.ratings[videoId] = rating }
    }

    fun ytIndexLocked(id: String): Int? = fs.yt.playlists.indexOfFirst { it.card.id == id }.takeIf { it >= 0 }

    /// Like the core after an edit (`library::touched`): stamp it and say so.
    private fun ytTouched(id: String) {
        val at = nowSecs()
        withLock { fs.yt.touched[id] = at }
        emit("library-changed", TouchedPayload(itemId = id, at = at))
    }

    /// An account playlist's page (`get_playlist`), or null for any other id.
    fun ytPageLocked(id: String): PlaylistPage? {
        if (!mockSignedIn) return null
        val p = fs.yt.playlists.firstOrNull { it.card.id == id } ?: return null
        val owned = id != MockYouTubeState.savedId
        return PlaylistPage(title = p.card.title, subtitle = p.card.subtitle, thumbnail = p.card.thumbnail, description = fs.yt.descriptions[id],
                            items = p.items.map(::withRating), owned = owned, collaborative = false,
                            privacy = if (owned) fs.yt.privacy[id] ?: "PRIVATE" else null)
    }

    // MARK: Search › Browse (Core/CoreClient+Browse.swift)

    override suspend fun getCharts(country: String?): ChartsPage {
        pause()
        val page: ChartsPage = get("charts") ?: throw MockError.missing("charts")
        val c = page.countries.firstOrNull { it.code == country?.uppercase() }
        return if (c != null) page.copy(country = c) else page
    }
    override suspend fun getNewReleases(): NewReleasesPage {
        pause()
        return get("new_releases") ?: throw MockError.missing("new_releases")
    }
    override suspend fun getBrowseSections(browseId: String, params: String?): SectionsPage {
        pause()
        return get("genre_sections") ?: throw MockError.missing("genre_sections")
    }
    /// The captured artists appear on nothing, so the mock lends a few albums from search.
    override suspend fun getArtistAppearsOn(id: String, songsId: String): List<BrowseItem> {
        val fixed: List<BrowseItem> = get("artist_appears_on_${index("artist_index")[id] ?: "daft_punk"}") ?: emptyList()
        return fixed.ifEmpty { (get<SearchResults>("search_all_radiohead")?.albums ?: emptyList()).take(4) }
    }

    // MARK: the "Add to playlist" picker (Core/CoreClient+Polish.swift)

    override suspend fun playlistsContaining(videoId: String): List<String> =
        withLock { playlists.filter { p -> p.items.any { it.videoId == videoId } }.map { it.meta.id } }
    override suspend fun removeFromPlaylistVideos(id: String, videoIds: List<String>) {
        withLock { ytPageLocked(id) }?.let { page -> return removeFromYouTubePlaylist(id, videoIds = videoIds, page = page) }
        withLock {
            val p = playlists.firstOrNull { it.meta.id == id } ?: return@withLock
            p.items = p.items.filter { !videoIds.contains(it.videoId) }
            p.meta = p.meta.copy(count = p.items.size, updatedAt = nowSecs())
        }
        emit("library-changed", mapOf("scope" to "playlists"))
    }
    override suspend fun song(videoId: String): SongItem =
        withLock { pool.firstOrNull { it.videoId == videoId } } ?: throw CoreFailure("not_found")
    override suspend fun downloadedSongs(collectionId: String): List<SongItem> {
        val done = downloadsSnapshot().done
        val p = try { getPlaylist(collectionId) } catch (_: Exception) { null } ?: return emptyList()
        return p.items.filter { done.contains(it.videoId) }
    }

    // MARK: parity port (Core/CoreClient+Ported.swift; fs.settings holds what the core keeps in its settings table)

    override suspend fun podcastSettings(): PodcastSettings = withLock {
        PodcastSettings(sponsorblock = fs.settings["podcast_sponsorblock"] != "false",
                        sponsorblockCategories = fs.settings["podcast_sponsorblock_categories"]?.split(",")?.filter { it.isNotEmpty() }
                            ?: listOf("sponsor", "selfpromo", "interaction"))
    }
    override suspend fun podcastSetSettings(sponsorblock: Boolean?, categories: List<String>?): PodcastSettings {
        withLock {
            if (sponsorblock != null) fs.settings["podcast_sponsorblock"] = if (sponsorblock) "true" else "false"
            if (categories != null) fs.settings["podcast_sponsorblock_categories"] = categories.joinToString(",")
        }
        return podcastSettings()
    }
    override suspend fun podcastYouTubeMatch(): Boolean = withLock { fs.settings["podcast_youtube_match"] != "false" }
    override suspend fun podcastSetYouTubeMatch(on: Boolean): Boolean {
        withLock { fs.settings["podcast_youtube_match"] = if (on) "true" else "false" }
        return on
    }
    override suspend fun podcastOpmlImport(xml: String): OpmlImportReport {
        val feeds = xml.split("xmlUrl=").size - 1
        if (feeds <= 0) throw CoreFailure("No podcast feeds found in that file.")
        return OpmlImportReport(found = feeds, added = feeds, alreadyFollowed = 0)
    }
    override suspend fun podcastOpmlExport(): String {
        val outlines = withLock { fs.follows.toList() }.map { "<outline type=\"rss\" text=\"${it.title}\" xmlUrl=\"${it.feedUrl ?: ""}\"/>" }
        return "<?xml version=\"1.0\"?><opml version=\"2.0\"><body>${outlines.joinToString("")}</body></opml>"
    }

    override suspend fun lyricsProviders(): List<LyricsProvider> = listOf(
        LyricsProvider(id = "lrclib", name = "LRCLIB", on = true), LyricsProvider(id = "youtube", name = "YouTube Music", on = true),
        LyricsProvider(id = "netease", name = "Netease Cloud Music", on = false))
    override suspend fun chooseLyricsSource(videoId: String, title: String, artists: String, duration: Double?, source: String?): Lyrics? {
        val l = getLyrics(videoId = videoId, title = title, artists = artists, duration = duration) ?: return null
        return if (source != null) l.copy(provider = source, pinned = true) else l.copy(pinned = false)
    }
    override suspend fun setLyricsOffset(videoId: String, offsetMs: Int): Int = max(-15_000, min(15_000, offsetMs))

    override suspend fun importResolve(link: String): SpotifyResolved {
        pause()
        val l = link.lowercase()
        if (l.contains("/track/")) withLock { pool.firstOrNull() }?.let { return SpotifyResolved.Song(it) }
        if (l.contains("/album/")) return SpotifyResolved.Album("MPREb_mock")
        if (l.contains("/artist/")) return SpotifyResolved.Artist("UCmock")
        return SpotifyResolved.Playlist
    }
    override suspend fun libExport(path: String): LibraryExportReport {
        val n = withLock { liked.size to playlists.size }
        try { File(path).writeText("PK") } catch (_: Exception) {}
        return LibraryExportReport(path = path, likedSongs = n.first, playlists = n.second)
    }

    // MARK: import review (Screens/ImportReview.swift)

    /// The end of the simulated matching: rows for each tier, as the core answers them. Called
    /// with the lock held.
    fun mockReview(snap: ImportSnapshot): ImportSnapshot {
        val s = snap.copy(phase = "review")
        val songs = if (pool.isEmpty()) emptyList() else (0 until max(s.total, 1)).map { pool[it % pool.size] }
        val rows = ArrayList<ImportRow>()
        for ((i, song) in songs.withIndex()) {
            val secs = durationSecs(song.duration) ?: 200
            val key = "sp$i"
            if (i < s.check) {
                // An extended or live upload, the studio song second.
                val odd = song.copy(videoId = song.videoId + "-x", title = song.title + " (Extended Mix)", duration = mockMmss((secs + 95) * 1000))
                val other = pool[(i + 7) % max(pool.size, 1)]
                rows.add(ImportRow(key = key, title = song.title, artists = song.artists, album = song.album, durationMs = secs * 1000,
                                   tier = "check", pick = odd, candidates = listOf(odd, song, other)))
            } else if (i < s.check + s.missing) {
                rows.add(ImportRow(key = key, title = "Unreleased Demo $i", artists = "Nobody Known", album = null, durationMs = 151_000,
                                   tier = "missing", pick = null, candidates = emptyList()))
            } else {
                rows.add(ImportRow(key = key, title = song.title, artists = song.artists, album = song.album, durationMs = secs * 1000,
                                   tier = "matched", pick = song, candidates = emptyList()))
            }
        }
        fs.importRows = rows
        return s
    }

    override suspend fun importRows(tier: String): List<ImportRow> =
        withLock { fs.importRows.filter { it.tier == tier }.map { if (tier == "matched") it.copy(candidates = emptyList()) else it } }

    override suspend fun importPick(key: String, song: SongItem?): ImportSnapshot = withLock {
        val s0 = fs.importSnap
        val i = fs.importRows.indexOfFirst { it.key == key }
        if (s0 == null || s0.phase != "review" || i < 0) throw MockError.missing("gone")
        fs.importRows[i] = fs.importRows[i].copy(tier = if (song == null) "missing" else "matched", pick = song)
        val s = s0.copy(matched = fs.importRows.count { it.tier == "matched" },
                        check = fs.importRows.count { it.tier == "check" },
                        missing = fs.importRows.count { it.tier == "missing" })
        fs.importSnap = s
        s
    }

    override suspend fun importCreate(names: Map<Int, String>, local: Boolean) {
        val s = withLock {
            val s0 = fs.importSnap
            if (s0 == null || s0.phase != "review") throw MockError.missing("gone")
            val skipped = fs.importRows.count { it.pick == null || it.tier == "missing" }
            val here = local || !mockSignedIn
            val s = s0.copy(phase = "done", results = s0.lists.mapIndexed { i, l ->
                ImportResult(kind = l.kind, name = names[i] ?: l.name, id = if (here) "LOCALPLAYLIST:1" else "PLmockimport$i", local = here,
                             added = max(l.count, 25), missing = skipped, removed = 0)
            })
            fs.importSnap = s
            fs.settings[SettingKey.importDone] = "true"
            s
        }
        UserDefaults.standard.set("true", "mock." + SettingKey.importDone)
        emit("import-progress", s)
    }

    // MARK: video (Playback/VideoSurface.swift)
    // The mock has no picture: it swaps versions like the core does, and never reports a frame.

    suspend fun switchVersion() {
        val pos = withLock {
            val s = items.getOrNull(current) ?: return@withLock null
            val other = s.counterpart ?: return@withLock null
            var n = s.copy(counterpart = s.videoId, videoId = other, isVideo = !(s.isVideo ?: false))
            val a = n.thumbnail; val b = n.counterpartThumbnail
            if (a != null && b != null) n = n.copy(thumbnail = b, counterpartThumbnail = a)
            items[current] = n
            position
        } ?: return
        emit("queue-changed", withLock { queuePayload() })
        startCurrent(max(pos, 0.01))
    }
}
