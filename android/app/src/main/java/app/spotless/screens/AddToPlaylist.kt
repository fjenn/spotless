// Spotify iOS "Add to playlist" (also its "Saved in" sheet from the like button): a full-height
// sheet with Cancel + title, a white "New playlist" pill, a search field, "Saved in" (Liked Songs and
// the playlists that already hold the song, checked), the other playlists most recently updated
// first, a check circle per row (multi-select), and a "Done" pill that applies every change at once.
package app.spotless.screens

import app.spotless.design.easeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.spotless.app.AppModel
import app.spotless.app.LocalAppModel
import app.spotless.app.friendlyError
import app.spotless.components.Icon
import app.spotless.components.LikedCover
import app.spotless.components.PressScale
import app.spotless.core.SongItem
import app.spotless.core.isLocalPlaylistId
import app.spotless.core.likedPlaylistId
import app.spotless.design.Alert
import app.spotless.design.ArtImage
import app.spotless.design.Button
import app.spotless.design.ButtonRole
import app.spotless.design.ButtonStyle
import app.spotless.design.Capsule
import app.spotless.design.DialogButton
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.LocalDismiss
import app.spotless.design.Metrics
import app.spotless.design.Palette
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.ScrollView
import app.spotless.design.Space
import app.spotless.design.SubmitLabel
import app.spotless.design.Text
import app.spotless.design.TextField
import app.spotless.design.Typo
import app.spotless.design.opacity
import kotlinx.coroutines.launch

@Composable
fun AddToPlaylistSheet(songs: List<SongItem>) {
    val app = LocalAppModel.current
    val dismiss = LocalDismiss.current
    val focusManager = LocalFocusManager.current

    var query by remember { mutableStateOf("") }
    /// Checked rows: playlist ids, plus `likedPlaylistId` for Liked Songs.
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var initial by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loaded by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    val searchFocused = remember { FocusRequester() }

    val song: SongItem? = if (songs.size == 1) songs.first() else null
    val changed = selected != initial

    // MARK: data

    fun allRows(): List<AddToPlaylistSheet.PickerRow> {
        val liked = AddToPlaylistSheet.PickerRow(id = likedPlaylistId, title = "Liked Songs",
            subtitle = if (app.library.likedIds.size == 1) "1 song" else "${app.library.likedIds.size} songs", art = null)
        val lib = app.library
        var lists = lib.snapshot.playlists.map {
            lib.recentsKey(it.id, base = it.updatedAt) to AddToPlaylistSheet.PickerRow(id = it.id, title = it.name, subtitle = if (it.count == 1) "1 song" else "${it.count} songs", art = it.cover ?: it.thumbnail)
        }
        // Signed in: your own playlists on the YouTube account too (not ones you only saved).
        if (app.account.signedIn) {
            lists = lists + app.account.youtube.editable.map { lib.recentsKey(it.id) to AddToPlaylistSheet.PickerRow(id = it.id, title = it.title, subtitle = AddToPlaylistSheet.count(it.subtitle), art = it.thumbnail) }
        }
        return (listOf(liked) + lists.sortedByDescending { it.first }.map { it.second }).distinctBy { it.id }
    }
    val allRows = allRows()

    fun matches(title: String): Boolean = query.isEmpty() || title.contains(query.trim(' ', '\t'), ignoreCase = true)

    /// Rows that held the song when the sheet opened (they stay in this section while toggled).
    val savedIn = allRows.filter { initial.contains(it.id) }
    val others = allRows.filter { (query.isNotEmpty() || !initial.contains(it.id)) && matches(it.title) }

    suspend fun load() {
        if (loaded) return
        loaded = true
        val start = mutableSetOf<String>()
        song?.let { s ->
            if (app.library.isLiked(s.videoId)) start.add(likedPlaylistId)
            if (app.account.signedIn) start.addAll(app.account.youtube.index[s.videoId] ?: emptyList())
            try { start.addAll(app.core.playlistsContaining(videoId = s.videoId)) } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                // The ticks then only know Liked Songs; say so in the log, the sheet still works.
                friendlyError(e, "Couldn't check which playlists have this song")
            }
        }
        initial = start
        selected = start
    }

    fun done() {
        val added = selected - initial
        val removed = initial - selected
        dismiss()
        if (added.isEmpty() && removed.isEmpty()) return
        Haptics.impact(Haptics.Style.light)
        val names = LinkedHashMap<String, String>()
        for (r in allRows) names.putIfAbsent(r.id, r.title)
        app.scope.launch { AddToPlaylistSave.apply(app, songs = songs, added = added, removed = removed, names = names) }
    }

    fun createAndAdd() {
        val n = newName.trim(' ', '\t')
        if (n.isEmpty()) return
        dismiss()
        app.scope.launch { AddToPlaylistSave.create(app, name = n, songs = songs) }
    }

    // MARK: pieces

    @Composable
    fun topBar() {
        Box(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = Space.gutter), contentAlignment = Alignment.Center) {
            Text("Add to playlist", Modifier.semantics { heading() }.testTag("add-to-playlist"), font = Typo.font(16, Typo.Weight.bold))
            Button({ dismiss() }, Modifier.align(Alignment.CenterStart).testTag("picker-cancel")) {
                Text("Cancel", font = Typo.font(16, Typo.Weight.regular), color = Palette.text)
            }
        }
    }

    @Composable
    fun newPlaylistButton(modifier: Modifier) {
        Button({
            Haptics.impact(Haptics.Style.light)
            newName = "My playlist #${app.library.snapshot.playlists.size + 1}"
            naming = true
        }, modifier.testTag("picker-new-playlist"), style = PressScale()) {
            Box(Modifier.background(Color.White, Capsule).height(44.dp).padding(horizontal = 28.dp), contentAlignment = Alignment.Center) {
                Text("New playlist", font = Typo.font(15, Typo.Weight.bold), color = Color.Black)
            }
        }
    }

    @Composable
    fun searchField(modifier: Modifier) {
        Row(modifier.fillMaxWidth().background(Palette.elevatedHighlight, RoundedRectangle(Radius.m)).height(36.dp).padding(horizontal = Space.m),
            horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
            Icon("magnifying-glass", size = 18.dp, tint = Palette.subdued)
            TextField(query, { query = it }, Modifier.weight(1f).semantics { contentDescription = "Find playlist" },
                prompt = "Find playlist", promptColor = Palette.subdued,
                font = Typo.font(14), focus = searchFocused, submitLabel = SubmitLabel.search,
                tint = Palette.accent)
            if (query.isNotEmpty()) {
                Button({ query = "" }, Modifier.semantics { contentDescription = "Clear search" }) { Icon("x", size = 16.dp, tint = Palette.subdued) }
            }
        }
    }

    @Composable
    fun sectionHeader(title: String, trailing: String? = null, action: (() -> Unit)? = null) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.semantics { heading() }, font = Typo.font(16, Typo.Weight.bold))
            Spacer(Modifier.weight(1f))
            if (trailing != null && action != null) {
                Button(action) { Text(trailing, font = Typo.font(14, Typo.Weight.regular), color = Palette.subdued) }
            }
        }
    }

    @Composable
    fun row(r: AddToPlaylistSheet.PickerRow) {
        val on = selected.contains(r.id)
        Button({
            Haptics.selection()
            selected = if (on) selected - r.id else selected + r.id
        }, Modifier.clearAndSetSemantics { contentDescription = "${r.title}, ${r.subtitle}"; this.selected = on }.testTag("picker-row-${r.id}"), style = PickerRowPress) {
            Row(Modifier.fillMaxWidth().height(Metrics.rowHeight).padding(horizontal = Space.gutter),
                horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                if (r.id == likedPlaylistId) LikedCover(size = Metrics.rowArt) else {
                    ArtImage(url = r.art, modifier = Modifier.size(Metrics.rowArt), px = 160, radius = Radius.xs)
                }
                Column(Modifier.weight(1f).padding(end = Space.s + Space.m), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(r.title, font = Typo.rowTitle, lineLimit = 1)
                    Text(r.subtitle, font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
                }
                // `.transition(.scale.combined(with: .opacity))` under `.animation(.easeOut(duration: 0.15), value: on)`:
                // the check scales and fades in over the ring, which leaves at once.
                Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
                    if (!on) Box(Modifier.size(23.5.dp).border(1.5.dp, Palette.subdued, CircleShape))
                    androidx.compose.animation.AnimatedVisibility(on, enter = scaleIn(easeOut(0.15)) + fadeIn(easeOut(0.15)), exit = scaleOut(easeOut(0.15)) + fadeOut(easeOut(0.15))) {
                        Icon("check-circle", fill = true, size = 26.dp, tint = Palette.accent)
                    }
                }
            }
        }
    }

    @Composable
    fun doneBar(modifier: Modifier) {
        val nav = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }
        Box(modifier.fillMaxWidth().background(Brush.verticalGradient(0f to Palette.base.opacity(0.0), 0.45f to Palette.base, 1f to Palette.base))
            .padding(top = 28.dp).padding(bottom = Space.l + nav), contentAlignment = Alignment.Center) {
            Button(::done, Modifier.testTag("picker-done"), style = PressScale()) {
                Box(Modifier.background(if (changed) Palette.accent else Color.White, Capsule).height(48.dp).padding(horizontal = 44.dp), contentAlignment = Alignment.Center) {
                    Text("Done", font = Typo.font(16, Typo.Weight.bold), color = Color.Black)
                }
            }
        }
    }

    val scroll = rememberScrollState()
    ForegroundStyle(Palette.text) {
        Box(Modifier.fillMaxSize().background(Palette.base)) {
            Column(Modifier.fillMaxSize()) {
                topBar()
                ScrollView(Modifier.weight(1f).fillMaxWidth(), state = scroll) {
                    Column(Modifier.fillMaxWidth().padding(bottom = 120.dp)) {
                        newPlaylistButton(Modifier.align(Alignment.CenterHorizontally).padding(top = Space.l).padding(bottom = Space.xl))
                        searchField(Modifier.padding(horizontal = Space.gutter).padding(bottom = Space.l))
                        if (savedIn.isNotEmpty() && query.isEmpty()) {
                            sectionHeader("Saved in", trailing = "Clear all") {
                                Haptics.selection()
                                selected = emptySet()
                            }
                            for (r in savedIn) row(r)
                            Spacer(Modifier.height(Space.l))
                        }
                        if (others.isNotEmpty()) {
                            sectionHeader(if (query.isEmpty()) "Recently updated" else "Playlists")
                            for (r in others) row(r)
                        } else if (query.isNotEmpty() && savedIn.all { !matches(it.title) }) {
                            Text("No playlists match “$query”", Modifier.align(Alignment.CenterHorizontally).padding(top = Space.xxl),
                                font = Typo.rowSubtitle, color = Palette.subdued)
                        }
                    }
                }
            }
            doneBar(Modifier.align(Alignment.BottomCenter))
        }
    }
    // `.scrollDismissesKeyboard(.interactively)`
    LaunchedEffect(scroll.isScrollInProgress) { if (scroll.isScrollInProgress) focusManager.clearFocus() }
    LaunchedEffect(Unit) { load() }
    Alert("Give your playlist a name", naming, { naming = false },
        text = newName, onTextChange = { newName = it }, prompt = "Playlist name", fieldTag = "picker-new-name",
        buttons = listOf(DialogButton("Cancel", ButtonRole.cancel), DialogButton("Create") { createAndAdd() }))
}

object AddToPlaylistSheet {
    data class PickerRow(val id: String, val title: String, val subtitle: String, val art: String? = null)

    private val countPattern = Regex("""([\d,.]+)\s*(songs?|tracks?)""")

    /** "6 songs" out of YouTube's library line ("Name • 6 tracks"). */
    fun count(subtitle: String?): String {
        val m = subtitle?.let { countPattern.find(it) } ?: return "Playlist"
        val n = m.groupValues[1].filter { it.isDigit() }.toIntOrNull() ?: return "Playlist"
        return if (n == 1) "1 song" else "$n songs"
    }
}

/**
 * The picker's writes. Nothing says "Added" until the core has it: each change is awaited, a
 * refused one is reported with `friendlyError` (and a refused like puts the heart back).
 */
object AddToPlaylistSave {
    /** Returns true when every change went through. */
    suspend fun apply(app: AppModel, songs: List<SongItem>, added: Set<String>, removed: Set<String>, names: Map<String, String>): Boolean {
        val ids = songs.map { it.videoId }
        val actions = app.library.actions
        var failure: Pair<Throwable, String>? = null
        fun name(id: String): String = names[id] ?: "the playlist"
        for (id in added.sorted()) {
            val e: Throwable?
            if (id == likedPlaylistId) {
                e = firstError(songs) { app.library.setLikedQuietly(it, true) }
            } else {
                e = actions.attempt("addToPlaylist") { app.core.addToPlaylist(id = id, songs = songs) }
                if (e == null && !isLocalPlaylistId(id)) app.account.youtube.noteAdded(id, videoIds = ids)
            }
            if (e != null && failure == null) failure = e to "Couldn't add to ${name(id)}"
        }
        for (id in removed.sorted()) {
            val e: Throwable?
            if (id == likedPlaylistId) {
                e = firstError(songs) { app.library.setLikedQuietly(it, false) }
            } else {
                e = actions.attempt("removeFromPlaylist") { app.core.removeFromPlaylistVideos(id = id, videoIds = ids) }
                if (e == null && !isLocalPlaylistId(id)) app.account.youtube.noteRemoved(id, videoIds = ids)
            }
            if (e != null && failure == null) failure = e to "Couldn't remove that from ${name(id)}"
        }
        app.library.refresh()
        failure?.let { f ->
            // More than one change: say the whole save didn't go through, not just the first.
            val many = added.size + removed.size > 1
            app.fail(friendlyError(f.first, if (many) "Couldn't save all your changes" else f.second))
            return false
        }
        if (removed.isEmpty() && added.size == 1) {
            app.showToast("Added to ${names[added.first()] ?: "playlist"}")
        } else if (added.isEmpty() && removed.size == 1) {
            app.showToast("Removed from ${names[removed.first()] ?: "playlist"}")
        } else {
            app.showToast("Changes saved")
        }
        return true
    }

    /**
     * "New playlist" in the picker: create it, then add the songs. Signed in, it goes on the
     * YouTube account, as the desktop's New playlist dialog does by default.
     */
    suspend fun create(app: AppModel, name: String, songs: List<SongItem>): Boolean {
        val actions = app.library.actions
        var created: Pair<String, String>? = null
        val onAccount = app.account.signedIn
        actions.attempt("createPlaylist") {
            if (onAccount) { val r = app.account.youtube.create(title = name); created = r.id to r.title }
            else { val p = app.core.createPlaylist(name = name); created = p.id to p.name }
        }?.let { e ->
            app.fail(friendlyError(e, "Couldn't create the playlist"))
            return false
        }
        val pl = created ?: return false
        val e = actions.attempt("addToPlaylist") { app.core.addToPlaylist(id = pl.first, songs = songs) }
        if (e == null && onAccount) app.account.youtube.noteAdded(pl.first, videoIds = songs.map { it.videoId })
        app.library.refresh()
        if (e != null) {
            app.fail(friendlyError(e, "Created ${pl.second}, but couldn't add the songs"))
            return false
        }
        app.showToast("Added to ${pl.second}")
        return true
    }

    private suspend fun firstError(songs: List<SongItem>, op: suspend (SongItem) -> Throwable?): Throwable? {
        var first: Throwable? = null
        for (s in songs) { val e = op(s); if (e != null && first == null) first = e }
        return first
    }
}

private object PickerRowPress : ButtonStyle {
    @Composable override fun body(isPressed: Boolean): Modifier = Modifier.background(if (isPressed) Palette.tinted else Color.Transparent)
}
