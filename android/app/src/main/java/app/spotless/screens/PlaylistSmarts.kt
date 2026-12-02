// Stream magic-ib (I-B2): the playlist page's smarts, as on the desktop (docs/streams/magic-d3.md).
// - Genre and mood chips on Liked Songs (`smart_tags_liked`): a chip filters the list, and Play
//   plays the filtered set.
// - Enhance on your own playlists and Liked Songs (`enhance_*`): a sparkle pill that mixes in one
//   suggestion after every 2 songs, each with + (keep: add it) and − (not for me). It is hidden
//   while a find query or a chip is active.
// - Paging for long YouTube playlists (`get_playlist_more`): the next page loads near the end.
package app.spotless.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.spotless.app.AppModel
import app.spotless.app.LocalAppModel
import app.spotless.app.SheetSubject
import app.spotless.components.Chip
import app.spotless.components.Icon
import app.spotless.components.PressScale
import app.spotless.core.EnhanceState
import app.spotless.core.LikedChips
import app.spotless.core.SmartChip
import app.spotless.core.SongItem
import app.spotless.core.matchSong
import app.spotless.design.ArtImage
import app.spotless.design.stroke
import app.spotless.design.Axis
import app.spotless.design.Button
import app.spotless.design.Capsule
import app.spotless.design.Color
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.Metrics
import app.spotless.design.Palette
import app.spotless.design.PlainButtonStyle
import app.spotless.design.ProgressView
import app.spotless.design.Radius
import app.spotless.design.ScrollView
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext

/** One row of the playlist list: a song of the queue Play would start (`index` into `queue`). */
data class PlaylistRow(val index: Int, val song: SongItem, val suggestion: Boolean) {
    val id: Int get() = index
}

class PlaylistSmarts {
    // chips (Liked Songs)
    var chips: LikedChips by mutableStateOf(LikedChips.empty)
    var chip: String? by mutableStateOf(null)
    // Enhance
    var enhance: EnhanceState? by mutableStateOf(null)
    var enhanceBusy by mutableStateOf(false)
    // paging
    var continuation: String? by mutableStateOf(null)
    var loadingMore by mutableStateOf(false)

    /** The songs a chip keeps (all of them without a chip). */
    fun base(ordered: List<SongItem>): List<SongItem> {
        val chip = chip ?: return ordered
        val c = chips.chips.firstOrNull { it.label == chip } ?: return ordered
        val ids = c.videoIds.toSet()
        return ordered.filter { ids.contains(it.videoId) }
    }

    /** Enhance shows (and plays) its suggestions only on the plain list. */
    fun enhanceActive(finding: Boolean): Boolean = enhance?.on == true && !(enhance?.recs?.isEmpty() ?: true) && chip == null && !finding

    /** What Play queues: the (chip-filtered) list, with Enhance's suggestions mixed in when active. */
    fun queue(ordered: List<SongItem>, finding: Boolean): List<SongItem> {
        val b = base(ordered)
        val recs = enhance?.recs
        if (!enhanceActive(finding = finding) || recs == null) return b
        return interleave(b, recs)
    }

    /**
     * The rows on screen: the queue, filtered by the find query (suggestions are never filtered out,
     * but they only show without a query).
     */
    fun rows(ordered: List<SongItem>, query: String): List<PlaylistRow> {
        val finding = query.trim(' ', '\t').isNotEmpty()
        val q = queue(ordered, finding = finding)
        val recIds = if (enhanceActive(finding = finding)) (enhance?.recs?.map { it.videoId } ?: emptyList()).toSet() else emptySet()
        return q.mapIndexedNotNull { i, s ->
            val sug = recIds.contains(s.videoId)
            if (sug || matchSong(s, query)) PlaylistRow(index = i, song = s, suggestion = sug) else null
        }
    }

    // MARK: loading

    /** Liked Songs' chips; while the core is still tagging (done < total), look again every few seconds. */
    suspend fun loadChips(app: AppModel) {
        while (coroutineContext.isActive) {
            val c = try { app.core.smartTagsLiked() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if (c != null) {
                chips = c
                val chip = chip
                if (chip != null && !c.chips.any { it.label == chip }) this.chip = null
                if (c.done >= c.total) return
            }
            delay(4_000)
        }
    }

    suspend fun loadEnhance(app: AppModel, id: String) {
        enhance = try { app.core.enhanceState(playlistId = id) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
    }

    suspend fun toggleEnhance(app: AppModel, id: String, length: Int) {
        if (enhanceBusy) return
        val on = !(enhance?.on ?: false)
        enhanceBusy = true
        try {
            enhance = app.core.enhanceSet(playlistId = id, on = on, len = length)
            Haptics.impact(Haptics.Style.light)
            app.showToast(if (on) "Enhanced with recommendations" else "Enhance off")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            app.showToast("Couldn't enhance this playlist. Try again.")
        } finally {
            enhanceBusy = false
        }
    }

    /** + on a suggestion: it joins the playlist (Liked Songs: it is liked) and stops being a suggestion. */
    suspend fun keep(app: AppModel, id: String, song: SongItem, liked: Boolean, title: String) {
        try {
            if (liked) app.toggleLike(song) else app.core.addToPlaylist(id = id, songs = listOf(song))
            enhance = app.core.enhanceKeep(playlistId = id, videoId = song.videoId)
            if (!liked) app.showToast("Added to $title")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            app.showToast("Couldn't add that song. Try again.")
        }
    }

    /** − on a suggestion: "not for me" (a taste signal), and it leaves. */
    suspend fun remove(app: AppModel, id: String, song: SongItem) {
        val e = try { app.core.enhanceRemove(playlistId = id, videoId = song.videoId) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (e != null) enhance = e
    }

    /** A long YouTube playlist: find the first page's continuation (only worth asking once the page is full). */
    suspend fun loadContinuation(app: AppModel, id: String, count: Int) {
        continuation = if (count >= 100) try { app.core.playlistContinuation(id = id) } catch (e: CancellationException) { throw e } catch (e: Exception) { null } else null
    }

    /** The next page, appended to `items` (Swift's `inout`: the new list is returned). */
    suspend fun loadMore(app: AppModel, into: List<SongItem>): List<SongItem> {
        val token = continuation
        if (token == null || loadingMore) return into
        loadingMore = true
        try {
            val more = try { app.core.playlistMore(token = token) } catch (e: CancellationException) { throw e } catch (e: Exception) { return into }
            val have = into.map { it.videoId }.toSet()
            continuation = more.continuation
            return into + more.items.filter { !have.contains(it.videoId) }
        } finally {
            loadingMore = false
        }
    }

    companion object {
        /** Enhance mixes in one suggestion after every 2 songs (the core's `interleave`). */
        const val enhanceEvery = 2

        /** The core's `smartshuffle::interleave`: never a suggestion after the last song. */
        fun <T> interleave(songs: List<T>, recs: List<T>, every: Int = enhanceEvery): List<T> {
            val out = ArrayList<T>()
            val r = recs.iterator()
            songs.forEachIndexed { i, s ->
                out.add(s)
                if ((i + 1) % every == 0 && i + 1 < songs.size && r.hasNext()) out.add(r.next())
            }
            return out
        }
    }
}

// MARK: views

/** Liked Songs' chips under the action row; with one picked, the others fold away behind an ✕. */
@Composable
fun SmartChipsBar(chips: List<SmartChip>, selected: String?, onSelect: (String?) -> Unit, modifier: Modifier = Modifier) {
    ScrollView(modifier.padding(bottom = Space.s), axis = Axis.horizontal) {
        Row(Modifier.padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
            if (selected != null) {
                Button({ onSelect(null) }, Modifier.semantics { contentDescription = "Clear filter" }.testTag("smart-chip-clear")) {
                    Box(Modifier.background(Color(hex = "#2a2a2a"), CircleShape).size(Metrics.chipHeight), contentAlignment = Alignment.Center) { Icon("x", size = 16.dp) }
                }
            }
            for (c in chips.filter { selected == null || it.label == selected }) {
                Chip(title = c.label, modifier = Modifier.testTag("smart-chip").semantics { this.selected = selected == c.label }, selected = selected == c.label) {
                    onSelect(if (selected == c.label) null else c.label)
                    Haptics.selection()
                }
            }
        }
    }
}

/** The Enhance pill in the action row: sparkle + "Enhance", accent when on. */
@Composable
fun EnhancePill(on: Boolean, busy: Boolean, modifier: Modifier = Modifier, action: () -> Unit) {
    Button(action, modifier.semantics { contentDescription = if (on) "Turn off Enhance" else "Enhance"; selected = on }.testTag("enhance"), style = PressScale()) {
        ForegroundStyle(if (on) Color.Black else Palette.text) {
            Row(Modifier.stroke(1.dp, if (on) Color.Transparent else Palette.muted, Capsule).background(if (on) Palette.accent else Color.Transparent, Capsule)
                .height(30.dp).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (busy) ProgressView(tint = if (on) Color.Black else Palette.text, size = 12.dp) else {
                    Icon("sparkle", fill = on, size = 14.dp)
                }
                Text("Enhance", font = Typo.font(13, Typo.Weight.bold))
            }
        }
    }
}

/** An Enhance suggestion between the songs: sparkle before the artist, then + and −. */
@Composable
fun EnhanceSuggestionRow(song: SongItem, onAdd: () -> Unit, onRemove: () -> Unit, modifier: Modifier = Modifier, onTap: () -> Unit) {
    val app = LocalAppModel.current
    val current = app.player.now?.videoId == song.videoId
    val tap by rememberUpdatedState(onTap)
    val s by rememberUpdatedState(song)
    Row(
        modifier.fillMaxWidth().testTag("enhance-row")
            .pointerInput(Unit) {
                detectTapGestures(
                    onLongPress = { _ ->
                        Haptics.impact(Haptics.Style.medium)
                        app.sheet = SheetSubject.Track(s, context = null)
                    },
                    onTap = { _ -> tap() },
                )
            }
            .height(Metrics.rowHeight).padding(start = Space.gutter).padding(end = Space.gutter - 8.dp),
        horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtImage(url = song.thumbnail, modifier = Modifier.size(Metrics.rowArt), px = 144, radius = Radius.xs)
        Column(Modifier.weight(1f).padding(end = Space.m), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(song.title, font = Typo.rowTitle, color = if (current) Palette.accentText else Palette.text, lineLimit = 1)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon("sparkle", fill = true, size = 12.dp, tint = Palette.accent)
                Text(song.artists, font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
            }
        }
        Button(onRemove, Modifier.semantics { contentDescription = "Remove suggestion ${song.title}" }.testTag("enhance-remove"), style = PlainButtonStyle) {
            Box(Modifier.size(40.dp, 44.dp), contentAlignment = Alignment.Center) { Icon("minus-circle", size = 24.dp, tint = Palette.subdued) }
        }
        Button(onAdd, Modifier.semantics { contentDescription = "Add ${song.title}" }.testTag("enhance-add"), style = PlainButtonStyle) {
            Box(Modifier.size(40.dp, 44.dp), contentAlignment = Alignment.Center) { Icon("plus-circle", size = 24.dp, tint = Palette.subdued) }
        }
    }
}
