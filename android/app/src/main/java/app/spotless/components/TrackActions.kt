// Lane P1 (SYNC-GAPS §2): the track and queue actions the desktop has and the phone was missing,
// as the menus call them. Each one confirms with a toast and offers Undo, as on the desktop
// (`kit/taste.svelte.ts`, `restoreorder.ts`, `QueuePanel.svelte`, `player.svelte.ts blockArtist`).
// The pure parts (`PlaylistUndo.order`, `QueueUndo.queuedRows`) are unit-testable.
package app.spotless.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.spotless.app.AppModel
import app.spotless.core.CoreClient
import app.spotless.core.QueueState
import app.spotless.core.SongItem
import app.spotless.core.YouTubeLibraryClient
import app.spotless.core.isLocalPlaylistId
import app.spotless.design.Haptics
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

// MARK: taste profile

/**
 * Ids excluded from the taste profile (`taste_excluded`), for the menus' label. Loaded on first
 * ask (the sheet re-reads it when it lands), then kept in step by `toggle`.
 */
class TasteExclusions {
    var excluded: Set<String> by mutableStateOf(emptySet())
        private set
    var loaded by mutableStateOf(false)
        private set
    private var loading: Job? = null
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)

    fun isExcluded(id: String, core: CoreClient): Boolean {
        if (!loaded && loading == null) {
            loading = scope.launch {
                try { excluded = core.tasteExcluded().toSet() } catch (_: Exception) {}
                loaded = true
                loading = null
            }
        }
        return excluded.contains(id)
    }

    /** Tests: forget what was loaded (each test has its own mock core). */
    fun reset() { excluded = emptySet(); loaded = false; loading?.cancel(); loading = null }

    /**
     * Exclude a song or playlist (`kind`: song | playlist), or include it again, with an Undo toast.
     * `tracks` lists a playlist's songs (the core snapshots them; a song is its own track).
     */
    fun toggle(app: AppModel, id: String, kind: String, title: String?, tracks: suspend () -> List<String> = { emptyList() }) {
        val on = !excluded.contains(id)
        val set: suspend (Boolean) -> Unit = { ex ->
            val ids = if (ex) tracks() else emptyList()
            app.core.tasteSetExcluded(id = id, kind = kind, title = title, videoIds = ids, excluded = ex)
            excluded = if (ex) excluded + id else excluded - id
        }
        app.scope.launch {
            try {
                set(on)
                app.showToast(if (on) "Excluded from your taste profile" else "Included in your taste profile", action = "Undo") {
                    app.scope.launch {
                        try { set(!on) } catch (_: Exception) { app.showToast("Couldn't update your taste profile") }
                    }
                }
            } catch (_: Exception) {
                app.showToast("Couldn't update your taste profile")
            }
        }
    }

    companion object {
        val shared = TasteExclusions()
    }
}

// MARK: remove from playlist, with Undo

object PlaylistUndo {
    /**
     * The row order that puts re-added songs back where they were. `current` is the playlist's
     * rows after the re-add (the re-added rows are its last `restoredAt.count` rows, in the order
     * they were added); `restoredAt` holds each removed row's old index, ascending.
     */
    fun order(current: List<Long>, restoredAt: List<Int>): List<Long> {
        val n = min(restoredAt.size, current.size)
        if (n <= 0) return current
        val rows = current.dropLast(n).toMutableList()
        val back = current.takeLast(n)
        for ((at, row) in restoredAt.sorted().zip(back)) rows.add(min(max(0, at), rows.size), row)
        return rows
    }

    /**
     * "Remove from this playlist" on an own playlist: the song leaves, and Undo puts every removed
     * copy back at its old position (the desktop's `restoreorder.ts`).
     */
    fun remove(app: AppModel, song: SongItem, playlistId: String, playlistName: String?) {
        if (!isLocalPlaylistId(playlistId)) return removeFromAccount(app, song = song, playlistId = playlistId, playlistName = playlistName)
        app.scope.launch {
            try {
                val before = app.core.playlistEntries(id = playlistId)
                val at = before.withIndex().filter { it.value.song.videoId == song.videoId }.map { it.index }
                app.core.removeFromPlaylistVideos(id = playlistId, videoIds = listOf(song.videoId))
                app.library.refresh()
                app.showToast("Removed from ${playlistName ?: "playlist"}", action = "Undo") {
                    app.scope.launch { restore(app, song = song, playlistId = playlistId, at = at.ifEmpty { listOf(Int.MAX_VALUE) }) }
                }
            } catch (_: Exception) {
                app.showToast("Couldn't remove it")
            }
        }
    }

    /**
     * The same on a playlist of yours on YouTube: Undo adds it again and moves it back in front
     * of the row that followed it (rows there are `setVideoId`s).
     */
    fun removeFromAccount(app: AppModel, song: SongItem, playlistId: String, playlistName: String?) {
        val yt = app.core as? YouTubeLibraryClient ?: return
        app.scope.launch {
            try {
                val page = app.core.getPlaylist(id = playlistId)
                val at = page.items.indexOfFirst { it.videoId == song.videoId }.takeIf { it >= 0 }
                val next = at?.let { page.items.getOrNull(it + 1)?.setVideoId }
                yt.removeFromYouTubePlaylist(playlistId, videoIds = listOf(song.videoId), page = page)
                app.account.youtube.noteRemoved(playlistId, videoIds = listOf(song.videoId))
                app.showToast("Removed from ${playlistName ?: "playlist"}", action = "Undo") {
                    app.scope.launch {
                        try {
                            yt.addToYouTubePlaylist(playlistId, songs = listOf(song))
                            app.account.youtube.noteAdded(playlistId, videoIds = listOf(song.videoId))
                            val row = if (next != null) app.core.getPlaylist(id = playlistId).items.lastOrNull { it.videoId == song.videoId }?.setVideoId else null
                            if (next != null && row != null) yt.moveInPlaylist(playlistId = playlistId, setVideoId = row, before = next)
                        } catch (_: Exception) { app.showToast("Couldn't put it back") }
                    }
                }
            } catch (_: Exception) {
                app.showToast("Couldn't remove it")
            }
        }
    }

    suspend fun restore(app: AppModel, song: SongItem, playlistId: String, at: List<Int>) {
        try {
            app.core.addToPlaylist(id = playlistId, songs = List(at.size) { song })
            val now = app.core.playlistEntries(id = playlistId)
            val want = order(current = now.map { it.rowId }, restoredAt = at)
            if (want != now.map { it.rowId }) app.core.setPlaylistOrder(id = playlistId, rowIds = want)
            app.library.refresh()
        } catch (_: Exception) {
            app.showToast("Couldn't put it back")
        }
    }
}

// MARK: clear queue, with Undo

object QueueUndo {
    /** The rows "Clear queue" drops: the songs you queued after the current one. */
    fun queuedRows(q: QueueState): List<SongItem> =
        q.items.withIndex().filter { it.index > q.currentIndex && it.value.isQueued }.map { it.value }

    /** Spotify's "Clear queue" (keeps the context), then "Queue cleared · Undo" (`restore_queued`). */
    fun clear(app: AppModel) {
        val rows = queuedRows(app.player.queue)
        Haptics.impact(Haptics.Style.light)
        app.scope.launch {
            try {
                app.core.clearQueued()
                if (rows.isEmpty()) return@launch
                app.showToast("Queue cleared", action = "Undo") {
                    app.scope.launch {
                        try { app.core.restoreQueued(rows); app.player.refresh() } catch (_: Exception) { app.showToast("Couldn't restore your queue") }
                    }
                }
            } catch (_: Exception) {
                app.showToast("Couldn't clear the queue")
            }
        }
    }
}

// MARK: don't play this artist

object ArtistBlock {
    /**
     * The artist a song's "Don't play this artist" means: the byline's first run, id and text
     * together (pairing run 1's text with `artistId` would block the wrong channel), else the song's.
     * (id, name).
     */
    fun artist(of: SongItem): Pair<String?, String>? {
        val first = of.artistRuns?.firstOrNull()
        if (first != null && first.text.trim(' ', '\t').isNotEmpty()) return first.id to first.text
        val name = of.artists.trim(' ', '\t')
        return if (name.isEmpty()) null else of.artistId to name
    }

    /** Block an artist: the core drops their upcoming songs and skips off one that is playing. */
    fun block(app: AppModel, id: String?, name: String) {
        app.scope.launch {
            try {
                val list = app.core.blockArtist(id = id, name = name)
                app.player.refresh()
                val key = list.firstOrNull { it.name == name || (it.id != null && it.id == id) }?.key ?: id ?: name
                app.showToast("You won't hear $name", action = "Undo") {
                    app.scope.launch {
                        try { app.core.unblockArtist(key = key); app.player.refresh() } catch (_: Exception) { app.showToast("Couldn't unblock this artist") }
                    }
                }
            } catch (_: Exception) {
                app.showToast("Couldn't block this artist")
            }
        }
    }
}
