// Own playlists (Spotify iOS): "Edit playlist" (change image, rename, description, Public for a
// YouTube playlist, reorder, remove rows), "Add
// to this playlist" (search and add), and "Delete playlist" with Undo. Every change goes through the
// core (`set_playlist_cover` / `lib_playlist_update` / `_set_order` / `_remove` / `_add` /
// `_delete` / `_restore`).
package app.spotless.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import app.spotless.design.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.spotless.app.AppModel
import app.spotless.app.ConfirmRequest
import app.spotless.app.LocalAppModel
import app.spotless.app.Route
import app.spotless.app.Tab
import app.spotless.components.Icon
import app.spotless.components.PressScale
import app.spotless.core.CoreFailure
import app.spotless.core.LibPlaylist
import app.spotless.core.PlaylistEntry
import app.spotless.core.PlaylistPage
import app.spotless.core.Recommendation
import app.spotless.core.SongItem
import app.spotless.core.YouTubeLibraryClient
import app.spotless.core.isLocalPlaylistId
import app.spotless.design.ArtImage
import app.spotless.design.stroke
import app.spotless.design.Button
import app.spotless.design.ButtonRole
import app.spotless.design.Capsule
import app.spotless.design.Color
import app.spotless.design.ConfirmationDialog
import app.spotless.design.DialogButton
import app.spotless.design.FocusOnAppear
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.LazyVStack
import app.spotless.design.LocalDismiss
import app.spotless.design.Metrics
import app.spotless.design.Palette
import app.spotless.design.PlainButtonStyle
import app.spotless.design.ProgressView
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.TextField
import app.spotless.design.Toggle
import app.spotless.design.Typo
import app.spotless.design.easeInOut
import app.spotless.design.opacity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.min
import kotlin.math.roundToInt

// iOS's plain `List` in edit mode, as the snapshot shows it: 16 pt side insets, 15 pt above and
// below a row's content, hairline separators from the text's leading edge, a red delete disc
// before each song and the three-line grabber after it.
private val listInset = 16.dp
private val listRowPad = 15.dp
private val separator = Color(0xFF545458).copy(alpha = 0.6f)
private val systemRed = Color(0xFFFF453A)
private val editRowHeight = 70.dp

/** Edit playlist: name field, rows with drag handles and delete, Cancel / Save. */
@Composable
fun EditPlaylistSheet(id: String) {
    val app = LocalAppModel.current
    val dismiss = LocalDismiss.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    var name by remember { mutableStateOf("") }
    var originalName by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var originalDesc by remember { mutableStateOf("") }
    /// A YouTube playlist's visibility (nil: not one, or not known).
    var isPublic by remember { mutableStateOf(false) }
    var originalPublic by remember { mutableStateOf<Boolean?>(null) }
    var rows by remember { mutableStateOf<List<PlaylistEntry>>(emptyList()) }
    var original by remember { mutableStateOf<List<Long>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    /// Change image: a picked photo (saved on Save), or `removeCover` to drop the custom one.
    var picked by remember { mutableStateOf<Bitmap?>(null) }
    var removeCover by remember { mutableStateOf(false) }
    var imageMenu by remember { mutableStateOf(false) }

    val meta: LibPlaylist? = app.library.snapshot.playlists.firstOrNull { it.id == id }
    /// A playlist of yours on the YouTube account (rows are `setVideoId`s there, edits go to YouTube).
    val isAccount = !isLocalPlaylistId(id)
    var accountPage by remember { mutableStateOf<PlaylistPage?>(null) }
    val savedCover: String? = meta?.cover ?: accountPage?.cover
    val thumbnail: String? = meta?.thumbnail ?: accountPage?.thumbnail
    val hasCustomCover = picked != null || (savedCover != null && !removeCover)

    // `.photosPicker(isPresented:selection:matching: .images)`: Android's photo picker.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val img = withContext(Dispatchers.IO) { EditPlaylistSheet.loadImage(context, uri) }
            if (img != null) {
                picked = img; removeCover = false
            } else {
                app.showToast("Couldn't open that photo")
            }
        }
    }

    fun save() {
        val newName = name.trim(' ', '\t')
        val newDesc = desc.trim()
        val nameChange = if (newName != originalName) newName else null
        val descChange = if (newDesc != originalDesc) newDesc else null
        val publicChange = originalPublic?.let { if (it != isPublic) isPublic else null }
        val kept = rows.map { it.rowId }
        val removed = original.filter { !kept.contains(it) }
        val reordered = kept != original.filter { kept.contains(it) }
        val cover = picked?.let { EditPlaylistSheet.coverFile(it, context.cacheDir) }
        val dropCover = removeCover && picked == null && savedCover != null
        // An account playlist's rows were numbered by position when loaded: back to its songs.
        val setIds = (accountPage?.items ?: emptyList()).mapIndexed { i, s -> i.toLong() to s }.toMap()
        dismiss()
        app.scope.launch {
            if (cover != null) {
                try { app.core.setPlaylistCover(playlistId = id, path = cover.path) } catch (e: Exception) {
                    app.showToast((e as? CoreFailure)?.message ?: "Couldn't change the image")
                }
                runCatching { cover.delete() }
            } else if (dropCover) {
                runCatching { app.core.setPlaylistCover(playlistId = id, path = null) }
            }
            try {
                val yt = app.core as? YouTubeLibraryClient
                if (isAccount && yt != null) {
                    if (nameChange != null || descChange != null || publicChange != null) {
                        yt.editPlaylistDetails(playlistId = id, name = nameChange, description = descChange, public = publicChange)
                    }
                    if (nameChange != null) app.account.youtube.renamed(id, to = nameChange)
                } else if (nameChange != null || descChange != null) {
                    app.core.updatePlaylist(id = id, name = nameChange, description = descChange)
                }
                if (isAccount && yt != null) {
                    val gone = removed.mapNotNull { setIds[it] }
                    val tracks = gone.mapNotNull { s -> s.setVideoId?.let { s.videoId to it } }
                    if (tracks.isNotEmpty()) {
                        yt.removeManyFromPlaylist(playlistId = id, tracks = tracks)
                        app.account.youtube.noteRemoved(id, videoIds = gone.map { it.videoId })
                    }
                    val set = { ids: List<Long> -> ids.mapNotNull { setIds[it]?.setVideoId } }
                    if (reordered) yt.reorderYouTubePlaylist(id, from = set(original), to = set(kept))
                } else {
                    if (removed.isNotEmpty()) app.core.removeFromPlaylist(id = id, rowIds = removed)
                    if (reordered) app.core.setPlaylistOrder(id = id, rowIds = kept)
                }
            } catch (e: Exception) {
                app.showToast("Couldn't save the playlist")
            }
            app.library.refresh()
        }
    }

    /// The cover with "Change image" under it (Spotify's Edit playlist header).
    @Composable
    fun coverEditor() {
        Button({ imageMenu = true }, Modifier.testTag("edit-change-image"), style = PlainButtonStyle) {
            Column(Modifier.padding(vertical = Space.s), verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
                val shape = RoundedRectangle(Radius.xs)
                Box(Modifier.shadow(Color.Black.opacity(0.4), radius = 8.dp, y = 4.dp, shape = shape).size(140.dp).clip(shape)) {
                    val p = picked
                    val c = if (removeCover) null else savedCover
                    val four = MosaicCover.covers(rows.map { it.song })
                    if (p != null) Image(p.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else if (c != null) ArtImage(url = c, modifier = Modifier.fillMaxSize(), px = 480, radius = 0.dp)
                    else if (four != null) MosaicCover(urls = four, modifier = Modifier.fillMaxSize())
                    else ArtImage(url = thumbnail, modifier = Modifier.fillMaxSize(), px = 480, radius = 0.dp)
                }
                Text("Change image", font = Typo.font(13, Typo.Weight.bold), color = Palette.text)
            }
        }
    }

    // `.onMove` / `.onDelete` in an always-editing list.
    val listState = rememberLazyListState()
    val rowPx = with(density) { editRowHeight.toPx() }
    var dragging by remember { mutableStateOf<Long?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    /// The row whose red "Delete" is showing (after a tap on its minus disc).
    var confirming by remember { mutableStateOf<Long?>(null) }

    /** Swap the lifted row past each neighbour its centre has crossed. */
    fun settleDrag() {
        val rowId = dragging ?: return
        var i = rows.indexOfFirst { it.rowId == rowId }
        if (i < 0) return
        val list = rows.toMutableList()
        var moved = false
        while (dragOffset > rowPx / 2 && i < list.size - 1) { list.add(i + 1, list.removeAt(i)); i += 1; dragOffset -= rowPx; moved = true }
        while (dragOffset < -rowPx / 2 && i > 0) { list.add(i - 1, list.removeAt(i)); i -= 1; dragOffset += rowPx; moved = true }
        if (moved) { rows = list; Haptics.selection() }
    }
    // While a row is held near the top or bottom edge, the list scrolls under it.
    LaunchedEffect(dragging) {
        val rowId = dragging ?: return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            val info = listState.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.key == rowId } ?: continue
            val top = item.offset + dragOffset
            val over = when {
                top < info.viewportStartOffset -> top - info.viewportStartOffset
                top + item.size > info.viewportEndOffset -> top + item.size - info.viewportEndOffset
                else -> 0f
            }
            if (over != 0f) {
                val moved = listState.scrollBy(over.coerceIn(-24f, 24f))
                dragOffset += moved
                settleDrag()
            }
        }
    }

    @Composable
    fun songRow(r: PlaylistEntry, modifier: Modifier) {
        val lifted = dragging == r.rowId
        val deleting = confirming == r.rowId
        val slide by animateDpAsState(if (deleting) (-74).dp else 0.dp, easeInOut(0.25), label = "delete")
        Box(modifier.fillMaxWidth().height(editRowHeight).background(Palette.sheet).testTag("edit-row")) {
            if (slide < 0.dp) {
                Button({ confirming = null; rows = rows.filter { it.rowId != r.rowId } },
                    Modifier.align(Alignment.CenterEnd).width(74.dp).fillMaxHeight().background(systemRed), style = PlainButtonStyle) {
                    Text("Delete", font = Typo.font(17), color = Color.White, lineLimit = 1)
                }
            }
            Row(Modifier.fillMaxSize().offset(x = slide).background(Palette.sheet), verticalAlignment = Alignment.CenterVertically) {
                val turn by animateFloatAsState(if (deleting) 90f else 0f, easeInOut(0.25), label = "minus")
                Button({ confirming = if (deleting) null else r.rowId }, Modifier.semantics { contentDescription = "Delete ${r.song.title}" }) {
                    Box(Modifier.width(56.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(22.dp).rotate(turn).background(systemRed, CircleShape), contentAlignment = Alignment.Center) {
                            Box(Modifier.size(11.dp, 2.dp).background(Color.White, Capsule))
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                        ArtImage(url = r.song.thumbnail, modifier = Modifier.size(40.dp), px = 120, radius = Radius.xs)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(r.song.title, font = Typo.rowTitle, lineLimit = 1)
                            Text(r.song.artists, font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
                        }
                        // The grabber: the row lifts as soon as it is dragged.
                        Box(
                            Modifier.width(54.dp).fillMaxHeight().semantics { contentDescription = "Reorder ${r.song.title}" }
                                .pointerInput(r.rowId) {
                                    detectDragGestures(
                                        onDragStart = { confirming = null; focusManager.clearFocus(); dragOffset = 0f; dragging = r.rowId; Haptics.impact(Haptics.Style.light) },
                                        onDragEnd = { dragging = null; dragOffset = 0f },
                                        onDragCancel = { dragging = null; dragOffset = 0f },
                                    ) { change, amount ->
                                        change.consume()
                                        dragOffset += amount.y
                                        settleDrag()
                                    }
                                },
                            contentAlignment = Alignment.CenterEnd,
                        ) {
                            Canvas(Modifier.padding(end = 17.5.dp).size(21.dp, 11.dp)) {
                                for (n in 0..2) {
                                    val y = n * 4.5.dp.toPx() + 1.dp.toPx()
                                    drawLine(Color(0xFF5A5A5F), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5.dp.toPx())
                                }
                            }
                        }
                    }
                    // The separator starts at the text's leading edge.
                    if (!lifted) Box(Modifier.align(Alignment.BottomStart).padding(start = 52.dp, end = listInset).fillMaxWidth().height(0.5.dp).background(separator))
                }
            }
        }
    }

    val saveEnabled = loaded && name.trim(' ', '\t').isNotEmpty()
    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxSize().imePadding()) {
            // The navigation bar: Cancel, the inline title, a bold Save (iOS 26's glass capsules).
            Box(Modifier.fillMaxWidth().height(70.dp).padding(top = 16.dp, bottom = 10.dp).padding(horizontal = listInset)) {
                Text("Edit playlist", Modifier.align(Alignment.Center).semantics { heading() }, font = Typo.font(17, Typo.Weight.semibold), lineLimit = 1)
                NavBarButton("Cancel", Modifier.align(Alignment.CenterStart)) { dismiss() }
                NavBarButton("Save", Modifier.align(Alignment.CenterEnd).testTag("edit-save"), bold = true, enabled = saveEnabled, action = ::save)
            }
            val nav = with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
            LazyVStack(Modifier.weight(1f).fillMaxWidth(), state = listState, contentPadding = PaddingValues(bottom = nav)) {
                item(key = "cover") {
                    Box(Modifier.fillMaxWidth().background(Palette.sheet).padding(horizontal = listInset, vertical = listRowPad), contentAlignment = Alignment.Center) { coverEditor() }
                }
                item(key = "name") {
                    Column(Modifier.fillMaxWidth().background(Palette.sheet)) {
                        TextField(name, { name = it }, Modifier.fillMaxWidth().padding(horizontal = listInset, vertical = listRowPad + 0.5.dp).testTag("edit-name"),
                            prompt = "Playlist name", font = Typo.font(22, Typo.Weight.bold), textAlign = TextAlign.Center, tint = Palette.text)
                        Box(Modifier.padding(horizontal = listInset).fillMaxWidth().height(0.5.dp).background(separator))
                    }
                }
                item(key = "desc") {
                    Column(Modifier.fillMaxWidth().background(Palette.sheet)) {
                        TextField(desc, { d -> desc = if (d.length > EditPlaylistSheet.descMax) d.take(EditPlaylistSheet.descMax) else d },
                            Modifier.fillMaxWidth().padding(horizontal = listInset, vertical = listRowPad + 2.dp).semantics { contentDescription = "Description" }.testTag("edit-description"),
                            prompt = "Add an optional description", font = Typo.font(14), tint = Palette.text, lineLimit = 1..4)
                        Box(Modifier.padding(horizontal = listInset).fillMaxWidth().height(0.5.dp).background(separator))
                    }
                }
                if (originalPublic != null) {
                    item(key = "public") {
                        Column(Modifier.fillMaxWidth().background(Palette.sheet)) {
                            Toggle(isPublic, { isPublic = it }, Modifier.fillMaxWidth().padding(horizontal = listInset, vertical = listRowPad).testTag("edit-public"), tint = Palette.accent) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("Public", font = Typo.font(16))
                                    Text(if (isPublic) "Anyone can find it and play it on YouTube Music." else "Only you can see it.",
                                        font = Typo.font(13), color = Palette.subdued)
                                }
                            }
                            Box(Modifier.padding(horizontal = listInset).fillMaxWidth().height(0.5.dp).background(separator))
                        }
                    }
                }
                items(rows, key = { it.rowId }) { r ->
                    val lifted = dragging == r.rowId
                    songRow(r, if (lifted) {
                        Modifier.zIndex(1f).graphicsLayer { translationY = dragOffset; shadowElevation = 8.dp.toPx() }
                    } else Modifier.animateItem())
                }
            }
        }
    }
    ConfirmationDialog("Change image", imageMenu, { imageMenu = false }, buttons = buildList {
        add(DialogButton("Choose photo") { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
        if (hasCustomCover) add(DialogButton("Remove photo", ButtonRole.destructive) { picked = null; removeCover = true })
        add(DialogButton("Cancel", ButtonRole.cancel))
    })
    LaunchedEffect(Unit) {
        if (isAccount) {
            val page = try { app.core.getPlaylist(id = id) } catch (e: CancellationException) { throw e } catch (e: Exception) { return@LaunchedEffect }
            accountPage = page
            rows = page.items.mapIndexed { i, s -> PlaylistEntry(rowId = i.toLong(), position = i.toLong(), addedAt = 0, song = s) }
            originalName = page.title ?: ""
            originalDesc = page.description ?: ""
            // Visibility is YouTube's, and only yours to change.
            val p = page.privacy
            if (page.owned && p != null) { originalPublic = p == "PUBLIC"; isPublic = p == "PUBLIC" }
        } else {
            rows = try { app.core.playlistEntries(id = id) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
            originalName = meta?.name ?: ""
            originalDesc = meta?.description ?: ""
        }
        original = rows.map { it.rowId }
        name = originalName
        desc = originalDesc
        loaded = true
    }
}

/** A navigation-bar text button in its glass capsule (`ToolbarItem`). */
@Composable
private fun NavBarButton(title: String, modifier: Modifier = Modifier, bold: Boolean = false, enabled: Boolean = true, action: () -> Unit) {
    Button(action, modifier, style = PlainButtonStyle, enabled = enabled) {
        Box(Modifier.border(0.5.dp, Color.White.opacity(0.14), Capsule).background(Color.White.opacity(0.12), Capsule).height(44.dp).padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center) {
            Text(title, font = Typo.font(17, if (bold) Typo.Weight.bold else Typo.Weight.regular), color = if (enabled) Palette.text else Palette.text.opacity(0.3), lineLimit = 1)
        }
    }
}

object EditPlaylistSheet {
    const val descMax = 300

    /** The picked photo, upright, sampled down when it is far larger than a cover needs. */
    fun loadImage(context: Context, uri: Uri): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val side = min(info.size.width, info.size.height)
                if (side >= 2000) d.setTargetSampleSize(side / 1000)
            }
        } else {
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
        }
    } catch (e: Exception) { null }

    /**
     * A picked photo as the JPEG the core copies in (`set_playlist_cover` takes JPEG or PNG under
     * 8 MB): square-cropped from the centre and at most 1000 px, like Spotify's own crop.
     */
    fun coverFile(image: Bitmap, directory: File): File? {
        val side = min(image.width, image.height)
        if (side <= 0) return null
        val out = min(1000, side)
        val square = Bitmap.createBitmap(out, out, Bitmap.Config.ARGB_8888)
        val scale = out.toFloat() / side
        val w = image.width * scale; val h = image.height * scale
        Canvas(square).drawBitmap(image, null, RectF((out - w) / 2, (out - h) / 2, (out + w) / 2, (out + h) / 2), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        val url = File(directory, "cover-${UUID.randomUUID()}.jpg")
        return try {
            url.outputStream().use { if (!square.compress(Bitmap.CompressFormat.JPEG, 85, it)) return null }
            url
        } catch (e: Exception) { null }
    }
}

/**
 * "Add to this playlist": a search sheet whose song rows have a + button. Before you type it
 * shows Recommended songs (Spotify): the core seeds them from the playlist, or from your
 * listening when the playlist is still empty.
 */
@Composable
fun AddSongsSheet(id: String, name: String) {
    val app = LocalAppModel.current
    val dismiss = LocalDismiss.current
    val focusManager = LocalFocusManager.current
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<SongItem>>(emptyList()) }
    var added by remember { mutableStateOf<Set<String>>(emptySet()) }
    var recs by remember { mutableStateOf<List<Recommendation>>(emptyList()) }
    var recsBatch by remember { mutableIntStateOf(0) }
    var recsLoading by remember { mutableStateOf(false) }
    val focused = remember { FocusRequester() }

    fun add(s: SongItem) {
        added = added + s.videoId
        Haptics.impact(Haptics.Style.light)
        app.scope.launch {
            try {
                app.core.addToPlaylist(id = id, songs = listOf(s))
                if (!isLocalPlaylistId(id)) app.account.youtube.noteAdded(id, videoIds = listOf(s.videoId))
                app.showToast("Added to $name")
            } catch (e: Exception) { added = added - s.videoId; app.showToast("Couldn't add to $name") }
            app.library.refresh()
        }
    }

    @Composable
    fun row(s: SongItem, ident: String) {
        Row(Modifier.fillMaxWidth().height(Metrics.rowHeight).padding(horizontal = Space.gutter),
            horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
            ArtImage(url = s.thumbnail, modifier = Modifier.size(Metrics.rowArt), px = 144, radius = Radius.xs)
            Column(Modifier.weight(1f).padding(end = Space.m), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(s.title, font = Typo.rowTitle, lineLimit = 1)
                Text(s.artists, font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
            }
            val done = added.contains(s.videoId)
            Button({ add(s) }, Modifier.semantics { contentDescription = if (done) "Added ${s.title}" else "Add ${s.title}" }.testTag(ident), enabled = !done) {
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    Icon(if (done) "check-circle" else "plus-circle", fill = done, size = 26.dp, tint = if (done) Palette.accent else Palette.text)
                }
            }
        }
    }

    val listState = rememberLazyListState()
    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxSize().imePadding()) {
            Box(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(top = Space.l), contentAlignment = Alignment.Center) {
                Text("Add to this playlist", font = Typo.font(16, Typo.Weight.bold))
                Button({ dismiss() }, Modifier.align(Alignment.CenterEnd).testTag("add-done")) { Text("Done", font = Typo.font(15, Typo.Weight.bold)) }
            }
            Row(Modifier.padding(Space.gutter).fillMaxWidth().background(Palette.elevatedHighlight, RoundedRectangle(Radius.s + 2.dp)).height(40.dp).padding(horizontal = Space.m),
                horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                Icon("magnifying-glass", size = 20.dp)
                TextField(query, { query = it }, Modifier.weight(1f).testTag("add-search"), prompt = "Search", promptColor = Palette.subdued,
                    focus = focused, autocorrectionDisabled = true, autocapitalization = KeyboardCapitalization.None)
            }
            val nav = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }
            LazyVStack(Modifier.weight(1f).fillMaxWidth(), state = listState, contentPadding = PaddingValues(bottom = nav)) {
                if (query.isEmpty()) {
                    if (recsLoading && recs.isEmpty()) {
                        item(key = "recs-loading") {
                            Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { ProgressView(tint = Palette.subdued) }
                        }
                    } else if (recs.isNotEmpty()) {
                        item(key = "recs-title") {
                            Column(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(bottom = Space.s), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("Recommended songs", Modifier.semantics { heading() }, font = Typo.font(18, Typo.Weight.bold))
                                Text(recommendedNote(recs), font = Typo.font(13), color = Palette.subdued)
                            }
                        }
                        items(recs.distinctBy { it.song.videoId }, key = { "rec:" + it.song.videoId }) { r -> row(r.song, ident = "add-recommended") }
                        item(key = "recs-refresh") {
                            Box(Modifier.fillMaxWidth().padding(vertical = Space.l), contentAlignment = Alignment.Center) {
                                Button({ recsBatch += 1 }, Modifier.testTag("add-recommended-refresh"), style = PressScale(), enabled = !recsLoading) {
                                    Box(Modifier.stroke(1.dp, Palette.muted, Capsule).height(32.dp).padding(horizontal = Space.l + 4.dp), contentAlignment = Alignment.Center) {
                                        Text("Refresh", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                                    }
                                }
                            }
                        }
                    }
                }
                items(results.distinctBy { it.videoId }, key = { it.videoId }) { s -> row(s, ident = "add-song") }
            }
        }
    }
    // `.scrollDismissesKeyboard(.immediately)`
    LaunchedEffect(listState.isScrollInProgress) { if (listState.isScrollInProgress) focusManager.clearFocus() }
    LaunchedEffect(recsBatch) {
        recsLoading = true
        val got = try { app.core.playlistRecommendations(playlistId = id, n = 10, refresh = recsBatch) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
        recs = got
        recsLoading = false
    }
    LaunchedEffect(query) {
        if (query.isEmpty()) { results = emptyList(); return@LaunchedEffect }
        delay(250)
        results = try { app.core.search(query = query) } catch (e: CancellationException) { throw e } catch (e: Exception) { results }
    }
}

/** Spotify asks first, then offers Undo in the toast. */
fun confirmDeletePlaylist(app: AppModel, id: String, name: String) {
    // A playlist on the YouTube account is gone for good there (no Recover playlists), so no Undo.
    val local = isLocalPlaylistId(id)
    app.confirm = ConfirmRequest(title = "Delete $name?", message = if (local) null else "It will be deleted from your YouTube account too.", action = "Delete") {
        app.scope.launch {
            try { app.core.deletePlaylist(id = id) } catch (e: Exception) { app.showToast("Couldn't delete $name"); return@launch }
            if (!local) app.account.youtube.forget(id)
            // Leave the deleted playlist's page wherever it is open.
            for (t in listOf(Tab.home, Tab.search, Tab.library)) {
                val i = app.router.path(t).indexOf(Route.Playlist(id))
                if (i >= 0) app.router.setPath(t, app.router.path(t).take(i))
            }
            app.library.refresh()
            if (!local) { app.showToast("Deleted $name"); return@launch }
            app.showToast("Deleted $name", action = "Undo") {
                app.scope.launch { runCatching { app.core.restorePlaylist(id = id) }; app.library.refresh() }
            }
        }
    }
}
