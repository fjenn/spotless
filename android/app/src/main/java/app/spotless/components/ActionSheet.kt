// Bottom-sheet context menus (long-press or `…`): header with art + title + subtitle, then icon rows.
// Spotify uses its own sheet, not the system context-menu preview.
package app.spotless.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.spotless.app.AppHooks
import app.spotless.app.AppModel
import app.spotless.app.ConfirmRequest
import app.spotless.app.LibrarySort
import app.spotless.app.Route
import app.spotless.app.SheetSubject
import app.spotless.app.inLibrary
import app.spotless.app.isOwnPlaylist
import app.spotless.app.toggleInLibrary
import app.spotless.core.Audiobook
import app.spotless.core.BrowseItem
import app.spotless.core.BrowseKind
import app.spotless.core.DownloadCollection
import app.spotless.core.PlayContext
import app.spotless.core.SongItem
import app.spotless.core.likedPlaylistId
import app.spotless.design.ArtImage
import app.spotless.design.Button
import app.spotless.design.ButtonStyle
import app.spotless.design.Color
import app.spotless.design.Detent
import app.spotless.design.Divider
import app.spotless.design.Haptics
import app.spotless.design.LocalDismiss
import app.spotless.design.Palette
import app.spotless.design.PresentationDetents
import app.spotless.design.Radius
import app.spotless.design.ScrollView
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

class SheetRow(
    val icon: String,
    val fill: Boolean = false,
    val title: String,
    val tint: Color = Palette.text,
    /** Create-sheet style: icon in a 48pt circle well with a subtitle under the title. */
    val subtitle: String? = null,
    /** Sort-sheet style: an accent check at the right of the current option. */
    val checked: Boolean? = null,
    val action: () -> Unit,
) {
    val id: UUID = UUID.randomUUID()
}

@Composable
fun ActionSheet(
    subject: SheetSubject,
    modifier: Modifier = Modifier,
    /** Natural height of header + rows, for sheets that fit their content (Create, Sort). */
    onHeight: ((Dp) -> Unit)? = null,
) {
    val app = LocalAppModel.current
    val dismiss = LocalDismiss.current
    val density = LocalDensity.current
    var headerH by remember { mutableFloatStateOf(0f) }
    var rowsH by remember { mutableFloatStateOf(0f) }
    fun report() { onHeight?.invoke(with(density) { (headerH + rowsH).toDp() }) }
    val bottomInset = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val hasHeader = subject is SheetSubject.Track || subject is SheetSubject.Collection || subject is SheetSubject.Episode || subject is SheetSubject.Show
    val rows = app.sheetRows(subject)

    Column(modifier.fillMaxWidth().testTag("action-sheet")) {
        Column(Modifier.fillMaxWidth().onSizeChanged { headerH = it.height.toFloat(); report() }) {
            // `headerView.padding(.top, Space.xl)`: an empty header (Create) takes no room at all.
            if (hasHeader || subject == SheetSubject.Sort) Box(Modifier.padding(top = Space.xl)) { HeaderView(subject) }
            if (hasHeader) Divider(Modifier.padding(top = Space.l))
        }
        ScrollView(Modifier.fillMaxWidth().weight(1f, fill = false), bounceBasedOnSize = true) {
            // The scroll content clears the navigation bar, as SwiftUI's does the home indicator.
            Column(Modifier.fillMaxWidth().padding(bottom = bottomInset).onSizeChanged { rowsH = it.height.toFloat(); report() }.padding(vertical = Space.s)) {
                for (r in rows) {
                    Button({
                        Haptics.selection()
                        dismiss()
                        r.action()
                    }, Modifier.fillMaxWidth(), style = SheetRowStyle) {
                        Row(Modifier.fillMaxWidth().heightIn(min = if (r.subtitle == null) 52.dp else 70.dp).padding(horizontal = Space.gutter),
                            horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.CenterVertically) {
                            val sub = r.subtitle
                            val checked = r.checked
                            if (sub != null) {
                                // Create sheet: 48 pt white-10 % circle, 24 pt light-grey line icon.
                                Box(Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) {
                                    Icon(r.icon, size = 24.dp, tint = Color(hex = "#e0e0e0"))
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(r.title, font = Typo.font(16, Typo.Weight.bold), color = Palette.text)
                                    Text(sub, font = Typo.font(14), color = Palette.subdued)
                                }
                            } else if (checked != null) {
                                // `Text · Spacer() · check · Spacer()`: the two spacers split the room, so the
                                // check sits past the middle of the row (as the iPhone draws it), not at its end.
                                Text(r.title, font = Typo.sheetItem, color = if (checked) Palette.accentText else Palette.text)
                                Spacer(Modifier.weight(1f).widthIn(min = 8.dp))
                                if (checked) Icon("check", size = 20.dp, tint = Palette.accent)
                            } else {
                                Icon(r.icon, fill = r.fill, size = 24.dp, tint = if (r.tint == Palette.text) Palette.subdued else r.tint)
                                Text(r.title, Modifier.weight(1f), font = Typo.sheetItem, color = Palette.text)
                            }
                            // The row's trailing `Spacer()`: the HStack's spacing before it, and its own 8 pt minimum.
                            if (checked != null) Spacer(Modifier.weight(1f).widthIn(min = 8.dp)) else Spacer(Modifier.width(8.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderView(subject: SheetSubject) {
    when (subject) {
        is SheetSubject.Track -> Header(art = subject.song.thumbnail, title = subject.song.title, subtitle = subject.song.artists)
        is SheetSubject.Collection -> {
            val c = subject.item
            Header(art = c.thumbnail, title = c.title, subtitle = c.subtitle ?: kindLabel(c.kind), circle = c.kind == BrowseKind.artist, liked = c.id == likedPlaylistId)
        }
        SheetSubject.Sort -> Text("Sort by", Modifier.padding(horizontal = Space.gutter), font = Typo.font(16, Typo.Weight.bold), color = Palette.text)
        is SheetSubject.Episode -> Header(art = subject.episode.thumbnail, title = subject.episode.title, subtitle = subject.episode.showTitle)
        is SheetSubject.Show -> Header(art = subject.show.thumbnail, title = subject.show.title, subtitle = subject.show.author)
        else -> {}
    }
}

/** ~72 pt header: 48 pt art (circle for artists), 12 gap, title 16/700, subtitle 14 subdued. */
@Composable
private fun Header(art: String?, title: String, subtitle: String, circle: Boolean = false, liked: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
        if (liked) LikedCover(size = 48.dp) else {
            ArtImage(url = art, modifier = Modifier.size(48.dp), px = 144, radius = Radius.xs, circle = circle)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, font = Typo.font(16, Typo.Weight.bold), color = Palette.text, lineLimit = 1)
            Text(subtitle, font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
        }
        // Spacer(): the HStack's spacing before it, and the spacer's own 8 pt minimum.
        Spacer(Modifier.width(8.dp))
    }
}

/** Made for you ids (Screens/MadeForYou's `isMadeForYouId`). */
private fun madeForYou(id: String): Boolean = id.startsWith("MFY_") || id == "LIMUSIC_ON_REPEAT"

/** The rows of a subject's sheet. Reads the stores, so the sheet follows them while it is open. */
fun AppModel.sheetRows(subject: SheetSubject): List<SheetRow> {
    val app = this
    val router = app.router
    when (subject) {
        is SheetSubject.Track -> {
            val s = subject.song
            val ctx = subject.context
            // Spotify's order: playlist, Liked, queue, radio, album, artist, share, sleep timer, remove.
            val liked = app.library.isLiked(s.videoId)
            val r = arrayListOf(
                SheetRow(icon = "music-notes-plus", title = "Add to playlist") { reopenSheet(app, SheetSubject.AddToPlaylist(listOf(s))) },
                SheetRow(icon = if (liked) "check-circle" else "plus-circle", fill = liked, title = if (liked) "Remove from Liked Songs" else "Add to Liked Songs",
                    tint = if (liked) Palette.accent else Palette.text) { app.toggleLike(s) },
                SheetRow(icon = "queue", title = "Add to queue") { app.queue(listOf(s), from = ctx?.title) },
                SheetRow(icon = "list-plus", title = "Play next") { app.playNext(listOf(s), from = ctx?.title) },
            )
            val music = s.isEpisode != true
            // Episodes (search results, Now Playing): Download, like the episode sheet.
            if (!music) ComponentHooks.episodeDownloadRow?.let { r.add(2, it(app, s)) }
            // The radio opens as a page; what is playing keeps playing (lane P1, the desktop's D1).
            if (music) {
                r.add(SheetRow(icon = "broadcast", title = "Go to song radio") { openRadio(kind = "song", id = s.videoId, name = s.title) })
            }
            val album = s.albumId
            if (album != null && ctx?.kind != PlayContext.Kind.album) {
                r.add(SheetRow(icon = "disc", title = "View album") { router.nowPlayingOpen = false; router.push(Route.Album(album)) })
            }
            val artist = s.artistId ?: s.artistRuns?.firstOrNull { it.id != null }?.id
            if (artist != null) {
                r.add(SheetRow(icon = "user", title = "View artist") { router.nowPlayingOpen = false; router.push(Route.Artist(artist)) })
            }
            if (music) {
                r.add(SheetRow(icon = "users-three", title = "Show credits") { ComponentHooks.presentCredits?.invoke(s, app) })
            }
            r.add(SheetRow(icon = "share-network", title = "Share") { ShareSheet.presentAfterSheet(ShareLinks.song(s), app) })
            if (music) {
                val taste = TasteExclusions.shared
                val excluded = taste.isExcluded(s.videoId, core = app.core)
                r.add(SheetRow(icon = "eye", fill = excluded,
                    title = if (excluded) "Include in your taste profile" else "Exclude from your taste profile") {
                    taste.toggle(app, id = s.videoId, kind = "song", title = s.title) { listOf(s.videoId) }
                })
            }
            val who = if (music) ArtistBlock.artist(of = s) else null
            if (who != null) {
                r.add(SheetRow(icon = "prohibit", title = "Don't play this artist") { ArtistBlock.block(app, id = who.first, name = who.second) })
            }
            if (app.router.nowPlayingOpen) {
                val off = app.settings.sleep.mode == null
                r.add(SheetRow(icon = "timer", title = if (off) "Sleep timer" else "Sleep timer is on",
                    tint = if (off) Palette.text else Palette.accent) { reopenSheet(app, SheetSubject.SleepTimer) })
            }
            // Tempo, pitch and reverb for the music playing now (session-wide, like the desktop's).
            if (music && (app.router.nowPlayingOpen || app.player.now?.videoId == s.videoId)) {
                val on = !app.effects.isOriginal
                r.add(SheetRow(icon = "sliders-horizontal", title = if (on) "Speed & pitch is on" else "Speed & pitch",
                    tint = if (on) Palette.accent else Palette.text) { reopenSheet(app, SheetSubject.Effects) })
            }
            // Hide song (everywhere): playback steps over it from now on; Undo in the toast.
            if (ctx?.id?.startsWith("LOCALPLAYLIST") != true && s.isEpisode != true) {
                val hidden = app.library.isHidden(s.videoId)
                r.add(SheetRow(icon = "prohibit", title = if (hidden) "Unhide song" else "Hide song") {
                    app.scope.launch {
                        try {
                            app.core.setHidden(s, hidden = !hidden)
                            app.library.refresh()
                            app.player.refresh()
                            if (hidden) { app.showToast("Song unhidden"); return@launch }
                            // Hiding what is playing moves on, as Spotify does.
                            if (app.player.now?.videoId == s.videoId) app.player.skipNext()
                            app.showToast("Song hidden", action = "Undo") {
                                app.scope.launch {
                                    try { app.core.setHidden(s, hidden = false) } catch (_: Exception) {}
                                    app.library.refresh(); app.player.refresh()
                                }
                            }
                        } catch (_: Exception) { app.showToast("Couldn't hide it") }
                    }
                })
            }
            // Own playlists: take the song out of this playlist (the old "Hide song" row only toasted).
            val pid = ctx?.id
            if (pid != null && app.isOwnPlaylist(pid) && ctx.kind == PlayContext.Kind.playlist) {
                r.add(SheetRow(icon = "minus-circle", title = "Remove from this playlist") {
                    // Undo puts it back where it was (the desktop's restoreorder).
                    PlaylistUndo.remove(app, song = s, playlistId = pid, playlistName = ctx.title)
                })
            }
            return r
        }
        is SheetSubject.Collection -> {
            val c = subject.item
            if (c.kind == BrowseKind.audiobook) {
                // stream: audiobooks — saved in the books store; the book page has the rest.
                val saved = app.books.isSaved(c.id)
                return listOf(
                    SheetRow(icon = if (saved) "check-circle" else "plus-circle", fill = saved, title = if (saved) "Remove from Your Library" else "Add to Your Library",
                        tint = if (saved) Palette.accent else Palette.text) {
                        val book = app.books.saved.firstOrNull { it.id == c.id }
                            ?: Audiobook(id = c.id, title = c.title, author = c.subtitle ?: "", thumbnail = c.thumbnail, genres = emptyList(), saved = false)
                        val on = app.books.toggleSaved(book)
                        app.showToast(if (on) "Added to Your Library" else "Removed from Your Library")
                    },
                    pinRow(c),
                    SheetRow(icon = "share-network", title = "Share") { ShareSheet.presentAfterSheet(ShareLinks.item(c), app) },
                )
            }
            val own = app.isOwnPlaylist(c.id)
            val saved = app.inLibrary(c) || own || c.id == likedPlaylistId
            val r = ArrayList<SheetRow>()
            if (c.id != likedPlaylistId && !own) {
                r.add(SheetRow(icon = if (saved) "check-circle" else "plus-circle", fill = saved,
                    title = if (c.kind == BrowseKind.artist) (if (saved) "Unfollow" else "Follow") else (if (saved) "Remove from Your Library" else "Add to Your Library"),
                    tint = if (saved) Palette.accent else Palette.text) {
                    val on = app.toggleInLibrary(c)
                    app.showToast(if (on) "Added to Your Library" else "Removed from Your Library")
                })
            }
            r.add(downloadRow(c))
            r.add(SheetRow(icon = "queue", title = "Add to queue") {
                app.scope.launch {
                    val items: List<SongItem> = when (c.kind) {
                        BrowseKind.album -> try { app.core.getAlbum(id = c.id).items } catch (_: Exception) { emptyList() }
                        BrowseKind.playlist -> try { app.core.getPlaylist(id = c.id).items } catch (_: Exception) { emptyList() }
                        else -> emptyList()
                    }
                    if (items.isNotEmpty()) app.queue(items, from = c.title)
                }
            })
            r.add(pinRow(c))
            r.add(SheetRow(icon = "share-network", title = "Share") { ShareSheet.presentAfterSheet(ShareLinks.item(c), app) })
            // Radio pages (lane P1). Playlists on this phone, Liked Songs and Made for you have no
            // YouTube radio, as on the desktop.
            val ytPlaylist = c.kind == BrowseKind.playlist && c.id != likedPlaylistId && !c.id.startsWith("LOCALPLAYLIST") && !madeForYou(c.id)
            if (c.kind == BrowseKind.artist || c.kind == BrowseKind.album || ytPlaylist) {
                val label = if (c.kind == BrowseKind.artist) "Go to artist radio" else if (c.kind == BrowseKind.album) "Go to album radio" else "Go to playlist radio"
                r.add(SheetRow(icon = "broadcast", title = label) { openRadio(kind = c.kind.rawValue, id = c.id, name = c.title) })
            }
            if (c.kind == BrowseKind.playlist && c.id != likedPlaylistId) {
                val taste = TasteExclusions.shared
                val excluded = taste.isExcluded(c.id, core = app.core)
                r.add(SheetRow(icon = "eye", fill = excluded,
                    title = if (excluded) "Include in your taste profile" else "Exclude from your taste profile") {
                    val core = app.core
                    taste.toggle(app, id = c.id, kind = "playlist", title = c.title) {
                        (try { core.getPlaylist(id = c.id).items } catch (_: Exception) { emptyList() }).map { it.videoId }
                    }
                })
            }
            if (c.kind == BrowseKind.artist) {
                r.add(SheetRow(icon = "prohibit", title = "Don't play this artist") { ArtistBlock.block(app, id = c.id, name = c.title) })
            }
            if (own) {
                r.addAll(0, listOf(
                    SheetRow(icon = "music-notes-plus", title = "Add to this playlist") { reopenSheet(app, SheetSubject.AddSongs(c.id, c.title)) },
                    SheetRow(icon = "pencil-simple", title = "Edit playlist") { reopenSheet(app, SheetSubject.EditPlaylist(c.id)) },
                ))
                r.add(SheetRow(icon = "x-circle", title = "Delete playlist") {
                    app.scope.launch { delay(450); ComponentHooks.confirmDeletePlaylist?.invoke(app, c.id, c.title) }
                })
            }
            val folders = app.library.snapshot.folders
            if (c.id.startsWith("LOCALPLAYLIST") && !folders.isNullOrEmpty()) {
                val inFolder = folders.firstOrNull { it.items.contains(c.id) }
                for (f in folders.take(6)) {
                    if (f.id == inFolder?.id) continue
                    r.add(SheetRow(icon = "folder", title = "Move to ${f.name}") {
                        app.scope.launch { try { app.core.moveToFolder(itemId = c.id, folderId = f.id) } catch (_: Exception) {}; app.library.refresh() }
                        app.showToast("Moved to ${f.name}")
                    })
                }
                if (inFolder != null) {
                    r.add(SheetRow(icon = "folder", title = "Remove from ${inFolder.name}") {
                        app.scope.launch { try { app.core.moveToFolder(itemId = c.id, folderId = null) } catch (_: Exception) {}; app.library.refresh() }
                    })
                }
            }
            return r
        }
        SheetSubject.Create -> return listOf(
            SheetRow(icon = "music-notes-plus", title = "Playlist", subtitle = "Collect songs and episodes in one list") { reopenSheet(app, SheetSubject.NewPlaylist) },
            SheetRow(icon = "folder", title = "Folder", subtitle = "Keep related playlists together") { reopenSheet(app, SheetSubject.NewFolder) },
            SheetRow(icon = "download-simple", title = "Import from Spotify", subtitle = "Playlists, Liked Songs and listening history") { reopenImport(app) },
        )
        is SheetSubject.Episode -> return ComponentHooks.episodeSheetRows?.invoke(app, subject.episode) ?: emptyList()
        is SheetSubject.Show -> return ComponentHooks.showSheetRows?.invoke(app, subject.show) ?: emptyList()
        SheetSubject.Sort ->
            // Custom order only applies to playlists (Spotify).
            return LibrarySort.allCases.filter { it != LibrarySort.custom || app.libraryFilter == "Playlists" }.map { s ->
                SheetRow(icon = "", title = s.rawValue, checked = app.librarySort == s) {
                    Haptics.selection()
                    app.librarySort = s
                }
            }
        else -> return emptyList()
    }
}

/** An action sheet whose detent is its own content height (Create, Sort): no dead space under the rows. */
@Composable
fun FittedActionSheet(subject: SheetSubject) {
    var height by remember { mutableStateOf(200.dp) }
    val bottomInset = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }
    // The floating sheet adds the bottom inset below the detent height; take it back.
    PresentationDetents(Detent.height(height))
    ActionSheet(subject = subject) { h -> if (h > 0.dp) height = h + Space.l - bottomInset }
}

/** Picking a row dismisses this sheet; open the next one after the dismissal settles. */
fun reopenSheet(app: AppModel, s: SheetSubject) {
    app.scope.launch { delay(450); app.sheet = s }
}

/** The same wait before the Spotify import, which covers the whole screen. */
fun reopenImport(app: AppModel) {
    app.scope.launch { delay(450); app.importOpen = true }
}

/** "Go to … radio": the radio page over the current tab (Now Playing closes, playback goes on). */
fun AppModel.openRadio(kind: String, id: String, name: String?) {
    router.nowPlayingOpen = false
    router.queueOpen = false
    router.push(Route.Radio(kind, id, name))
}

/** Download / Remove download (Spotify asks before removing). */
fun AppModel.downloadRow(c: BrowseItem): SheetRow {
    val on = downloads.isCollectionDownloaded(c.id)
    return SheetRow(icon = "arrow-circle-down", fill = on, title = if (on) "Remove download" else "Download",
        tint = if (on) Palette.accent else Palette.text) {
        toggleDownload(this, c)
    }
}

fun AppModel.pinRow(c: BrowseItem): SheetRow {
    val pinned = library.snapshot.pinnedIds.contains(c.id)
    return SheetRow(icon = "push-pin", fill = pinned, title = if (pinned) "Unpin ${kindLabel(c.kind).lowercase()}" else "Pin ${kindLabel(c.kind).lowercase()}",
        tint = if (pinned) Palette.accent else Palette.text) {
        library.setPinned(c, !pinned)
        showToast(if (pinned) "Unpinned" else "Pinned")
    }
}

/** The download toggle's action, shared by entity pages and sheets. */
fun toggleDownload(app: AppModel, c: BrowseItem) {
    if (app.downloads.isCollectionDownloaded(c.id)) {
        app.confirm = ConfirmRequest(title = "Remove from Downloads?", message = "You won't be able to play this offline.", action = "Remove") {
            app.downloads.remove(c.id)
        }
    } else {
        val kind = if (c.id == likedPlaylistId) "liked" else if (c.kind == BrowseKind.album) "album" else "playlist"
        // Spotify: downloading an album or someone else's playlist adds it to Your Library, which
        // is where Downloaded lists it (and the only way back to it offline).
        if (c.id != likedPlaylistId && !app.isOwnPlaylist(c.id) && !app.inLibrary(c) && (c.kind == BrowseKind.album || c.kind == BrowseKind.playlist)) {
            app.toggleInLibrary(c)
        }
        app.downloads.add(DownloadCollection(id = c.id, kind = kind, title = c.title, subtitle = c.subtitle, thumbnail = c.thumbnail))
        Haptics.impact(Haptics.Style.light)
        AppHooks.userStartedDownload?.invoke(c.title)
    }
}

private object SheetRowStyle : ButtonStyle {
    @Composable override fun body(isPressed: Boolean): Modifier = Modifier.background(if (isPressed) Palette.tinted else Color.Transparent)
}
