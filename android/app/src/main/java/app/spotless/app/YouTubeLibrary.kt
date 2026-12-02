// Stream ios-sync2: the signed-in YouTube account's library on the phone, what the desktop keeps
// in `player.svelte.ts` (`library`, `savedIn`, `ownedByUser`, `inLibrary`, `addToLibrary`,
// `removeFromLibrary`). Loaded on sign-in, emptied on sign-out (`AccountStore.apply`). Your Library
// lists the account's playlists next to this phone's; Add to playlist, Edit playlist, Delete and
// Save/Follow write to the account through `YouTubeLibraryClient`.
package app.spotless.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.spotless.core.BrowseItem
import app.spotless.core.BrowseKind
import app.spotless.core.CoreClient
import app.spotless.core.CoreFailure
import app.spotless.core.YouTubeLibraryClient
import app.spotless.core.isLocalPlaylistId
import app.spotless.core.youTubeIsAccountRow
import app.spotless.core.youTubeOnRepeatId
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

class YouTubeLibrary(val core: CoreClient) {
    /// The account's library playlists (its own and saved ones), newest first as YouTube lists them.
    var playlists: List<BrowseItem> by mutableStateOf(emptyList())
    var albums: List<BrowseItem> by mutableStateOf(emptyList())
    var artists: List<BrowseItem> by mutableStateOf(emptyList())
    var subscriptions: List<BrowseItem> by mutableStateOf(emptyList())
    /// videoId → your own account playlists holding it (Add to playlist's "Saved in").
    var index: Map<String, List<String>> by mutableStateOf(emptyMap())
    /// Library playlists you can't edit (saved from someone else): never offered as a target.
    var readOnly: Set<String> by mutableStateOf(emptySet())
    /// The account's channel name: what marks a library playlist as yours.
    var accountName: String? by mutableStateOf(null)
    var loaded by mutableStateOf(false)
    /// A sign-out or account switch mid-load must not paint the previous account's rows.
    private var generation = 0

    private val client: YouTubeLibraryClient? get() = core as? YouTubeLibraryClient

    suspend fun load(account: String?) {
        generation += 1
        val gen = generation
        accountName = account
        val client = client ?: return
        val got = coroutineScope {
            val p = async { tryOrNull { client.getLibrary() } }
            val al = async { tryOrNull { client.getLibraryAlbums() } }
            val ar = async { tryOrNull { client.getLibraryArtists() } }
            val su = async { tryOrNull { client.getLibrarySubscriptions() } }
            listOf(p.await() ?: emptyList(), al.await() ?: emptyList(), ar.await() ?: emptyList(), su.await() ?: emptyList())
        }
        if (gen != generation) return
        playlists = got[0]; albums = got[1]; artists = got[2]; subscriptions = got[3]
        loaded = true
        // The stored index first (instant), then whatever a stale-index crawl turns up.
        readOnly = (tryOrNull { client.readonlyPlaylists() } ?: emptyList()).toSet()
        tryOrNull { client.playlistIndex() }?.let { if (gen == generation) index = it }
        tryOrNull { client.syncPlaylistIndex() }?.let { if (gen == generation) index = it }
        tryOrNull { client.readonlyPlaylists() }?.let { if (gen == generation) readOnly = it.toSet() }
    }

    fun clear() {
        generation += 1
        playlists = emptyList(); albums = emptyList(); artists = emptyList(); subscriptions = emptyList(); index = emptyMap(); readOnly = emptySet()
        accountName = null
        loaded = false
    }

    // MARK: reading

    /// Yours on the account (the desktop's `ownedByUser`): YouTube's library line names the owner
    /// first ("<owner> • N tracks"), and on your own playlists that is you.
    fun owns(id: String): Boolean {
        val me = accountName?.trim(' ', '\t')
        if (me.isNullOrEmpty()) return false
        val row = playlists.firstOrNull { it.id == id } ?: return false
        return (row.subtitle ?: "").split("•").firstOrNull()?.trim(' ', '\t') == me
    }

    /// Playlists a song can be added to: your own, not ones the crawl found read-only.
    val editable: List<BrowseItem> get() = playlists.filter { owns(it.id) && !readOnly.contains(it.id) }

    /// The account half of the desktop's `inLibrary`.
    fun contains(item: BrowseItem): Boolean {
        fun has(list: List<BrowseItem>) = list.any { it.id == item.id }
        return when (item.kind) {
            BrowseKind.artist -> has(artists) || has(subscriptions)
            BrowseKind.album -> has(albums)
            else -> has(playlists)
        }
    }

    // MARK: writes (the local half is the caller's)

    /// Save or unsave on the account (the desktop's `pushSaved` / `removeFromLibrary`). An album's
    /// like sits on its audio playlist and an artist's subscription on its channel, both read off
    /// the item's page; a playlist is liked by its own id.
    suspend fun push(item: BrowseItem, saved: Boolean) {
        val client = client ?: return
        when (item.kind) {
            BrowseKind.album -> {
                val album = core.getAlbum(id = item.id)
                val pid = album.playlistId
                if (album.inLibrary != saved && pid != null) client.setAlbumSaved(playlistId = pid, saved = saved)
            }
            BrowseKind.artist -> {
                val artist = core.getArtist(id = item.id)
                if (artist.subscribed != saved) client.subscribe(channelId = artist.channelId, subscribed = saved)
            }
            BrowseKind.playlist -> {
                if (contains(item) != saved) client.setAlbumSaved(playlistId = item.id, saved = saved)
            }
            else -> return
        }
        if (saved) tryOrNull { client.markSynced(ids = listOf(item.id)) }
        patch(item, saved = saved)
    }

    private fun patch(item: BrowseItem, saved: Boolean) {
        fun apply(list: List<BrowseItem>): List<BrowseItem> {
            val rest = list.filter { it.id != item.id }
            return if (saved) listOf(item) + rest else rest
        }
        when (item.kind) {
            BrowseKind.album -> albums = apply(albums)
            BrowseKind.artist -> subscriptions = apply(subscriptions)
            BrowseKind.playlist -> playlists = apply(playlists)
            else -> {}
        }
    }

    /// A new playlist on the account, in the library at once (YouTube's library browse lags a few
    /// seconds behind a create). Its line names you, so it reads as yours straight away.
    suspend fun create(title: String): BrowseItem {
        val client = client ?: throw CoreFailure("Sign in to YouTube first.")
        val id = client.createYouTubePlaylist(title = title)
        val browseId = if (id.startsWith("VL")) id else "VL$id"
        val row = BrowseItem(kind = BrowseKind.playlist, id = browseId, title = title, subtitle = accountName?.let { "$it • 0 tracks" })
        playlists = listOf(row) + playlists.filter { it.id != browseId }
        return row
    }

    fun renamed(id: String, to: String) {
        playlists = playlists.map { if (it.id == id) it.copy(title = to) else it }
    }

    /// Gone from the account: out of the library and the index.
    fun forget(id: String) {
        playlists = playlists.filter { it.id != id }
        index = index.mapValues { (_, ids) -> if (ids.contains(id)) ids.filter { it != id } else ids }
    }

    fun noteAdded(id: String, videoIds: List<String>) {
        val m = index.toMutableMap()
        for (v in videoIds) if (!(m[v] ?: emptyList()).contains(id)) m[v] = (m[v] ?: emptyList()) + id
        index = m
    }

    fun noteRemoved(id: String, videoIds: List<String>) {
        val m = index.toMutableMap()
        for (v in videoIds) m[v]?.let { ids -> m[v] = ids.filter { it != id } }
        index = m
    }

    companion object {
        /// `get_library` rows that belong to the account (the snapshot already has the rest).
        fun isAccountRow(item: BrowseItem): Boolean = youTubeIsAccountRow(item)
        const val onRepeatId = youTubeOnRepeatId
    }
}

// The app's one door for "is this mine / saved" now that a library can live on the account too.

/// A playlist you can edit: on this phone, or yours on the account.
fun AppModel.isOwnPlaylist(id: String): Boolean =
    isLocalPlaylistId(id) || (account.signedIn && account.youtube.owns(id))

/// In Your Library: saved on this phone, or (signed in) on the account.
fun AppModel.inLibrary(item: BrowseItem): Boolean =
    library.isSaved(item.id) || (account.signedIn && account.youtube.contains(item))

/// Save / Follow and their undo: the row on this phone always (the whole library signed out),
/// plus the account's own write when signed in. Returns the new state.
fun AppModel.toggleInLibrary(item: BrowseItem): Boolean {
    val on = !inLibrary(item)
    if (library.isSaved(item.id) != on) library.toggleSaved(item)
    if (account.signedIn) {
        val yt = account.youtube
        library.actions.run("save", if (on) "Couldn't save it to your YouTube library" else "Couldn't remove it from your YouTube library") {
            yt.push(item, saved = on)
        }
    }
    return on
}
