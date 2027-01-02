// Lane P1: "Go to … radio" opens the radio as a page (SYNC-GAPS §2; the desktop's
// `routes/radio/[kind]/[id]`, lane magic-d1). Nothing plays and the queue is left alone until you
// press Play. Header "<Seed> Radio", "With A, B, C and more", Spotless, the song count; the cover
// is the seed's art in a circle on its own colour with "RADIO" under it. Play / Shuffle / Save / ···.
// Data: `radio_tracks` (the same radio `start_radio` plays).
package app.spotless.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.spotless.app.AppModel
import app.spotless.app.LocalAppModel
import app.spotless.app.Route
import app.spotless.app.tryOrNull
import app.spotless.components.Icon
import app.spotless.components.SheetRow
import app.spotless.components.TrackRow
import app.spotless.core.CollectionMeta
import app.spotless.core.PlayContext
import app.spotless.core.RadioPage
import app.spotless.core.SongItem
import app.spotless.core.UserDefaults
import app.spotless.design.ArtImage
import app.spotless.design.Button
import app.spotless.design.Color
import app.spotless.design.Detent
import app.spotless.design.Divider
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.LocalDismiss
import app.spotless.design.Palette
import app.spotless.design.PlainButtonStyle
import app.spotless.design.PresentationBackground
import app.spotless.design.PresentationCornerRadius
import app.spotless.design.PresentationDetents
import app.spotless.design.PresentationDragIndicator
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.Sheet
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.design.artAccent
import app.spotless.design.opacity
import app.spotless.design.shadow
import app.spotless.design.surface
import app.spotless.shell.SheetGlass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.max

/**
 * The radios saved as playlists on this phone (radio key → playlist id), so Save stays filled.
 * Kept in the app's prefs; with none (the mock core in tests) only for this run.
 */
object RadioSaves {
    const val key = "ios_radio_saves"
    private val memory = HashMap<String, String>()
    fun radioKey(kind: String, id: String): String = "radio:$kind:$id"
    private fun stored(defaults: UserDefaults): Map<String, String> =
        (defaults.objectForKey(key) as? Map<*, *>)?.entries?.mapNotNull { (k, v) -> if (k is String && v is String) k to v else null }?.toMap() ?: emptyMap()
    fun get(radioKey: String, defaults: UserDefaults?): String? {
        if (defaults == null) return memory[radioKey]
        return stored(defaults)[radioKey]
    }
    fun set(radioKey: String, playlistId: String?, defaults: UserDefaults?) {
        if (defaults == null) { if (playlistId == null) memory.remove(radioKey) else memory[radioKey] = playlistId; return }
        val m = HashMap(stored(defaults))
        if (playlistId == null) m.remove(radioKey) else m[radioKey] = playlistId
        defaults.set(m, key)
    }
}

@Composable
fun RadioView(kind: String, id: String, name: String?) {
    val app = LocalAppModel.current
    var page by remember { mutableStateOf<RadioPage?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var moreOpen by remember { mutableStateOf(false) }
    var savedTick by remember { mutableIntStateOf(0) }

    val radioKey = RadioSaves.radioKey(kind = kind, id = id)
    val prefs: UserDefaults? = remember { AppModel.defaultPrefs(app.core) }
    val title: String = page?.title ?: name?.let { if (it.endsWith(" Radio")) it else "$it Radio" } ?: "Radio"
    val art: String? = page?.thumbnail ?: page?.items?.firstOrNull()?.thumbnail
    val accent = artAccent(art)
    val items: List<SongItem> = page?.items ?: emptyList()
    val context = PlayContext(kind = PlayContext.Kind.radio, id = page?.playlistId ?: id, title = title)
    /** The queue this page started (keyed on YouTube's radio id), or the same radio started elsewhere. */
    val playingThis = page != null && (app.player.queue.sourceId == page?.playlistId || app.player.queue.sourceName == title)
    /** The playlist this radio was saved as, while it still exists. */
    val savedId: String? = run {
        savedTick
        val pid = RadioSaves.get(radioKey, defaults = prefs) ?: return@run null
        if (app.library.snapshot.playlists.any { it.id == pid }) pid else null
    }

    suspend fun load() {
        try {
            page = app.core.radioTracks(kind = kind, id = id, name = name)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (page == null) failed = true else app.showToast("Couldn't refresh this radio")
        }
    }

    // MARK: header

    val meta: String = run {
        val m = if (page == null) "" else CollectionMeta.songs(items, approx = true)
        if (m.isEmpty()) " " else m
    }

    // MARK: play

    /**
     * Play the radio from `start` (nil: the top, or a shuffled opener with `shuffle`). The playing
     * song's own radio started from the top keeps that song and swaps what follows (start_radio's
     * splice); everything else plays exactly the list on screen, with the radio as its source so
     * Autoplay continues it.
     */
    fun play(start: Int?, shuffle: Boolean = false) {
        val p = page ?: return
        if (items.isEmpty()) return
        val seed = p.seed
        if (kind == "song" && seed != null && app.player.now?.videoId == seed.videoId && (start ?: 0) == 0 && !shuffle) {
            app.scope.launch {
                try { app.core.startRadio(kind = "song", id = id, name = name ?: seed.title) } catch (_: Exception) { app.showToast("Couldn't start radio") }
            }
            return
        }
        val at = start ?: (if (shuffle) items.indices.random() else app.opener(items))
        app.player.play(items, at = at, context = context, shuffle = shuffle)
    }

    fun onPlay() {
        if (playingThis) { app.player.togglePause(); return }
        play(null)
    }

    // MARK: save

    /** Save: the radio as one of your playlists ("<Seed> Radio"). Pressed again, it is removed, with Undo. */
    fun toggleSave() {
        val p = page ?: return
        val key = radioKey
        val pid = savedId
        Haptics.impact(Haptics.Style.light)
        app.scope.launch {
            try {
                if (pid != null) {
                    app.core.deletePlaylist(id = pid)
                    RadioSaves.set(key, null, defaults = prefs); savedTick += 1
                    app.library.refresh()
                    app.showToast("Removed from Your Library", action = "Undo") {
                        app.scope.launch {
                            tryOrNull { app.core.restorePlaylist(id = pid) }
                            RadioSaves.set(key, pid, defaults = prefs); savedTick += 1
                            app.library.refresh()
                        }
                    }
                    return@launch
                }
                val made = app.core.createPlaylist(name = title)
                val d = p.description
                if (!d.isNullOrEmpty()) tryOrNull { app.core.updatePlaylist(id = made.id, name = null, description = d) }
                app.core.addToPlaylist(id = made.id, songs = p.items)
                RadioSaves.set(key, made.id, defaults = prefs); savedTick += 1
                app.library.refresh()
                app.showToast("Added to Your Library", action = "View") { app.router.push(Route.Playlist(made.id)) }
            } catch (_: Exception) {
                app.showToast("Couldn't save this radio")
            }
        }
    }

    val moreRows: List<SheetRow> = run {
        val list = items; val t = title
        listOf(
            SheetRow(icon = "queue", title = "Add to queue") { app.queue(list, from = t) },
            SheetRow(icon = "list-plus", title = "Play next") { app.playNext(list, from = t) },
            SheetRow(icon = if (savedId != null) "check-circle" else "music-notes-plus", fill = savedId != null,
                title = if (savedId != null) "Remove from Your Library" else "Save to Your Library") { toggleSave() },
            SheetRow(icon = "arrow-clockwise", title = "Refresh radio") { app.scope.launch { load() } },
        )
    }

    EntityScaffoldLazy(title = title, artURL = art, modifier = Modifier.testTag("radio-page"), isPlayingThis = playingThis, onPlay = ::onPlay,
        header = { off ->
            EntityHeader(offset = off, cover = {
                // Spotify's radio cover: the seed's art in a circle on its own colour, "RADIO" under it.
                BoxWithConstraints(Modifier.testTag("radio-cover").fillMaxSize().clip(RoundedRectangle(Radius.s, continuous = false))
                    .background(accent?.surface(value = 0.55f, maxSaturation = 0.7f) ?: Color(hex = "#535353")), contentAlignment = Alignment.Center) {
                    val side = maxWidth
                    Column(verticalArrangement = Arrangement.spacedBy(side * 0.06f), horizontalAlignment = Alignment.CenterHorizontally) {
                        // The header's shadow falls from every view of the cover (SwiftUI's `.shadow` is not a group effect): the disc casts both.
                        ArtImage(art, Modifier.shadow(Color.Black.opacity(0.5), radius = 20.dp, y = 8.dp, shape = CircleShape)
                            .shadow(Color.Black.opacity(0.5), radius = 12.dp, y = 6.dp, shape = CircleShape).size(side * 0.62f), px = 600, circle = true)
                        Text("RADIO", font = Typo.font(max(10f, side.value * 0.08f), Typo.Weight.black), color = Color.White, tracking = side.value * 0.016f, lineLimit = 1)
                    }
                }
            }, title = title, owner = "Spotless", ownerArt = null,
                ownerBadge = { SpotlessMark(size = 24.dp) }, meta = meta, description = page?.description,
                actions = {
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.xl), verticalAlignment = Alignment.CenterVertically) {
                        val saved = savedId != null
                        Button(::toggleSave, Modifier.testTag("radio-save").semantics { contentDescription = if (saved) "Remove from Your Library" else "Save to Your Library" }, enabled = page != null) {
                            Icon(if (saved) "check-circle" else "plus-circle", fill = saved, size = 24.dp, tint = if (saved) Palette.accent else Palette.subdued)
                        }
                        Button({ moreOpen = true }, Modifier.testTag("radio-more").semantics { contentDescription = "More options" }, enabled = page != null) {
                            Icon("dots-three", size = 24.dp)
                        }
                    }
                }, playing = playingThis && !app.player.paused,
                onShuffle = { play(null, shuffle = true) }, shuffleOn = if (playingThis) app.player.shuffle else app.startsShuffled, onPlay = ::onPlay)
        },
    ) {
        if (page == null) {
            item { EntityLoadState(failed = failed) { failed = false; attempt += 1 } }
        } else if (items.isEmpty()) {
            item {
                Column(Modifier.fillMaxWidth().padding(top = Space.xxl), verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("This radio is empty right now", font = Typo.font(16, Typo.Weight.bold))
                    Text("Try again in a moment.", font = Typo.font(14), color = Palette.subdued)
                }
            }
        }
        itemsIndexed(items) { i, s ->
            TrackRow(song = s, context = context, onTap = { play(i) })
        }
    }
    LaunchedEffect(kind, id, attempt) { load() }
    Sheet(isPresented = moreOpen, onDismiss = { moreOpen = false }) {
        PresentationDetents(Detent.medium)
        PresentationDragIndicator(true)
        PresentationBackground { SheetGlass() }
        PresentationCornerRadius(Radius.glassSheet)
        RadioMoreSheet(title = title, art = art, subtitle = page?.description ?: "Spotless", rows = moreRows)
    }
}

/** The radio and Your Mix pages' ··· sheet: the same header and rows as the app's action sheets. */
@Composable
fun RadioMoreSheet(title: String, art: String?, subtitle: String, rows: List<SheetRow>) {
    val dismiss = LocalDismiss.current
    ForegroundStyle(Palette.text) {
        Column(Modifier.testTag("action-sheet").fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(top = Space.xl),
                horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                ArtImage(art, Modifier.size(48.dp), px = 144, radius = Radius.xs)
                Column(Modifier.weight(1f).padding(end = Space.m + 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, font = Typo.font(16, Typo.Weight.bold), lineLimit = 1)
                    Text(subtitle, font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
                }
            }
            Divider(Modifier.padding(top = Space.l))
            for (r in rows) {
                Button({
                    Haptics.selection()
                    dismiss()
                    r.action()
                }, Modifier.fillMaxWidth(), style = PlainButtonStyle) {
                    Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp).padding(horizontal = Space.gutter),
                        horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.CenterVertically) {
                        Icon(r.icon, fill = r.fill, size = 24.dp, tint = Palette.subdued)
                        Text(r.title, Modifier.weight(1f), font = Typo.sheetItem)
                        Spacer(Modifier.width(8.dp))
                    }
                }
            }
        }
    }
}
