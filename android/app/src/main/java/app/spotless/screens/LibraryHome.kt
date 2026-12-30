// Your Library (chips, sort, list/grid, pins) and Home (chips, 2-column shortcuts, shelves).
package app.spotless.screens

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.CompositionLocalProvider
import app.spotless.components.CardRowState
import app.spotless.components.LocalCardRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import app.spotless.design.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.spotless.app.AppModel
import app.spotless.app.HomeStore
import app.spotless.app.LibrarySort
import app.spotless.app.LocalAppModel
import app.spotless.app.Route
import app.spotless.app.SheetSubject
import app.spotless.app.Tab
import app.spotless.components.Avatar
import app.spotless.components.Chip
import app.spotless.components.CollectionDownloadGlyph
import app.spotless.components.EqualizerGlyph
import app.spotless.components.Icon
import app.spotless.components.LikedCover
import app.spotless.components.MediaCard
import app.spotless.components.PressScale
import app.spotless.components.SectionTitle
import app.spotless.core.BrowseItem
import app.spotless.core.BrowseKind
import app.spotless.core.EpisodeProgress
import app.spotless.core.SavedKind
import app.spotless.core.Shelf
import app.spotless.core.ShelfItem
import app.spotless.core.episodeDate
import app.spotless.core.likedPlaylistId
import app.spotless.core.nowSecs
import app.spotless.core.rounded
import app.spotless.design.ArtImage
import app.spotless.design.Axis
import app.spotless.design.Button
import app.spotless.design.ButtonStyle
import app.spotless.design.Capsule
import app.spotless.design.Color
import app.spotless.design.DefaultButtonStyle
import app.spotless.design.Edge
import app.spotless.design.FocusOnAppear
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.LazyHStack
import app.spotless.design.LazyVStack
import app.spotless.design.Metrics
import app.spotless.design.Motion
import app.spotless.design.Oklab
import app.spotless.design.Palette
import app.spotless.design.PlainButtonStyle
import app.spotless.design.Radius
import app.spotless.design.Refreshable
import app.spotless.design.RoundedRectangle
import app.spotless.design.SFSymbol
import app.spotless.design.ScrollView
import app.spotless.design.Space
import app.spotless.design.SubmitLabel
import app.spotless.design.Text
import app.spotless.design.TextField
import app.spotless.design.Typo
import app.spotless.design.artAccent
import app.spotless.design.easeInOut
import app.spotless.design.easeOut
import app.spotless.design.onTapGesture
import app.spotless.design.opacity
import app.spotless.design.surface
import app.spotless.shell.chromeHeight
import app.spotless.shell.chromeInsetBottom
import kotlinx.coroutines.launch
import java.text.Collator
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A `Button` whose label also takes a long press (`.simultaneousGesture(LongPressGesture…)`). */
@Composable
internal fun LongPressButton(
    action: () -> Unit, onLongPress: () -> Unit, modifier: Modifier = Modifier, style: ButtonStyle = DefaultButtonStyle,
    label: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        modifier.then(style.body(pressed)).combinedClickable(
            interactionSource = source, indication = null, role = Role.Button, hapticFeedbackEnabled = false,
            onLongClick = onLongPress, onClick = action,
        ),
        contentAlignment = Alignment.Center,
    ) { label() }
}

// MARK: shared shelf

@Composable
fun CardShelf(items: List<BrowseItem>, modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    fun tap(item: BrowseItem) {
        if (item.kind == BrowseKind.song) {
            // A Home card is a single pick: the song, then Autoplay (not the rest of the shelf).
            app.player.playSingle(item.asSong)
        } else {
            app.router.open(item)
        }
    }
    // `.scrollTargetBehavior(.viewAligned)`: a fling settles with a card at the leading margin.
    val state = rememberLazyListState()
    val row = remember { CardRowState() }
    LazyRow(
        modifier, state, PaddingValues(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.l),
        verticalAlignment = Alignment.Top, flingBehavior = rememberSnapFlingBehavior(state, SnapPosition.Start),
    ) {
        itemsIndexed(items.distinct()) { i, item ->
            LongPressButton({ tap(item) }, onLongPress = {
                Haptics.impact(Haptics.Style.medium)
                app.sheet = if (item.kind == BrowseKind.song) SheetSubject.Track(item.asSong, context = null) else SheetSubject.Collection(item)
            }, style = PressScale()) {
                CompositionLocalProvider(LocalCardRow provides (row to (i == 0))) {
                    MediaCard(title = item.title, subtitle = item.subtitle, thumbnail = item.thumbnail, circle = item.kind == BrowseKind.artist, liked = item.id == likedPlaylistId)
                }
            }
        }
    }
}

// MARK: library

/** One Your Library row: a saved/owned collection, a folder, a followed show, or the episodes tiles. */
data class LibItem(
    val id: String,
    val kind: BrowseKind,
    val title: String,
    val subtitle: String,
    val thumbnail: String? = null,
    val pinned: Boolean,
    val added: Double,
    val played: Double,
    val creator: String,
    val row: Row = Row.collection,
    val order: Int = 0,
    val byYou: Boolean = false,
) {
    enum class Row { collection, folder, yourEpisodes, newEpisodes }
    val browse: BrowseItem get() = BrowseItem(kind = kind, id = id, title = title, subtitle = subtitle, thumbnail = thumbnail)
    val pinnable: Boolean get() = row == Row.collection || row == Row.folder
}

/** `localizedCaseInsensitiveCompare`. */
private fun localizedCaseInsensitiveCompare(a: String, b: String): Int =
    Collator.getInstance().apply { strength = Collator.SECONDARY }.compare(a, b)

/** Builds and filters Your Library's rows (shared by the library root and folder pages). */
object LibraryRows {
    fun all(app: AppModel): List<LibItem> {
        val lib = app.library
        val s = lib.snapshot
        val pins = s.pinnedIds
        val me = app.localUser
        // Recents: the core's play record, an own playlist's last edit (adding songs, renaming) and
        // local touches (a like moves Liked Songs; starting a context moves it before the core says so).
        val out = mutableListOf(LibItem(id = likedPlaylistId, kind = BrowseKind.playlist, title = "Liked Songs", subtitle = "Playlist • ${lib.likedIds.size} songs",
            thumbnail = null, pinned = pins.contains(likedPlaylistId), added = Double.MAX_VALUE,
            played = lib.recentsKey(likedPlaylistId), creator = me, byYou = true))
        for (f in s.folders ?: emptyList()) {
            out.add(LibItem(id = f.id, kind = BrowseKind.playlist, title = f.name, subtitle = "Folder • ${f.items.size} playlist${if (f.items.size == 1) "" else "s"}",
                pinned = pins.contains(f.id), added = f.createdAt, played = lib.recentsKey(f.id, base = f.updatedAt), creator = me, row = LibItem.Row.folder, byYou = true))
        }
        out += s.playlists.mapIndexed { i, p ->
            LibItem(id = p.id, kind = BrowseKind.playlist, title = p.name, subtitle = "Playlist • $me", thumbnail = p.cover ?: p.thumbnail,
                pinned = pins.contains(p.id), added = p.updatedAt, played = lib.recentsKey(p.id, base = max(p.lastPlayedAt ?: 0.0, p.updatedAt)),
                creator = me, order = i, byYou = true)
        }
        out += s.saved.map { it ->
            val creator = if (it.kind == SavedKind.artist) it.title else creatorOf(it.subtitle)
            val sub: String = when (it.kind) {
                SavedKind.artist -> "Artist"
                SavedKind.album -> albumSubtitle(it.subtitle)
                SavedKind.playlist -> if (creator.isEmpty()) "Playlist" else "Playlist • $creator"
            }
            LibItem(id = it.id, kind = BrowseKind.entries.firstOrNull { k -> k.rawValue == it.kind.rawValue } ?: BrowseKind.playlist, title = it.title, subtitle = sub,
                thumbnail = it.thumbnail, pinned = pins.contains(it.id), added = it.addedAt, played = lib.recentsKey(it.id, base = it.addedAt),
                creator = creator, order = 100)
        }
        // Signed in: the account's library playlists not already here (the desktop's sidebar rows).
        if (app.account.signedIn) {
            val seen = out.map { it.id }.toMutableSet()
            app.account.youtube.playlists.forEachIndexed { i, p ->
                if (!seen.add(p.id)) return@forEachIndexed
                val own = app.account.youtube.owns(p.id)
                val creator = if (own) me else creatorOf(p.subtitle)
                out.add(LibItem(id = p.id, kind = BrowseKind.playlist, title = p.title, subtitle = if (creator.isEmpty()) "Playlist" else "Playlist • $creator",
                    thumbnail = p.thumbnail, pinned = pins.contains(p.id), added = 0.0, played = lib.recentsKey(p.id),
                    creator = creator, order = 150 + i, byYou = own))
            }
        }
        out.add(LibItem(id = "your-episodes", kind = BrowseKind.podcast, title = "Your Episodes", subtitle = "Saved & downloaded episodes",
            pinned = false, added = 0.0, played = app.podcasts.saved.firstOrNull()?.progress?.updatedAt ?: 1.0, creator = "", row = LibItem.Row.yourEpisodes))
        out += app.podcasts.follows.map { sh ->
            LibItem(id = sh.id, kind = BrowseKind.podcast, title = sh.title, subtitle = "Podcast • ${sh.author}", thumbnail = sh.thumbnail,
                pinned = pins.contains(sh.id), added = 0.0, played = lib.recentsKey(sh.id), creator = sh.author, order = 200)
        }
        // stream: audiobooks — saved books.
        out += app.books.saved.map { b ->
            LibItem(id = b.id, kind = BrowseKind.audiobook, title = b.title, subtitle = "Audiobook • ${b.author}", thumbnail = b.thumbnail,
                pinned = pins.contains(b.id), added = 0.0, played = lib.recentsKey(b.id), creator = b.author, order = 300)
        }
        return out
    }

    fun sort(items: List<LibItem>, by: LibrarySort): List<LibItem> {
        val sorted: List<LibItem> = when (by) {
            LibrarySort.recents -> items.sortedByDescending { it.played }
            LibrarySort.added -> items.sortedByDescending { it.added }
            LibrarySort.alphabetical -> items.sortedWith { a, b -> localizedCaseInsensitiveCompare(a.title, b.title) }
            LibrarySort.creator -> items.sortedWith { a, b ->
                val c = localizedCaseInsensitiveCompare(a.creator, b.creator)
                if (c == 0) localizedCaseInsensitiveCompare(a.title, b.title) else c
            }
            LibrarySort.custom -> items.sortedBy { it.order }
        }
        // Pinned first (in pin order), whatever the sort.
        val pins = sorted.filter { it.pinned }
        return pins + sorted.filter { !it.pinned }
    }
}

private val libraryChips = listOf("Playlists", "Podcasts", "Audiobooks", "Albums", "Artists", "Downloaded") // Audiobooks: stream audiobooks

@Composable
fun LibraryView() {
    val app = LocalAppModel.current
    val scope = rememberCoroutineScope()
    val searchFocused = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val density = LocalDensity.current

    fun subChips(f: String): List<String> = when (f) {
        "Playlists" -> listOf("By you")
        "Downloaded" -> listOf("Playlists", "Albums", "Podcasts")
        else -> emptyList()
    }

    fun items(): List<LibItem> {
        var out = LibraryRows.all(app)
        val inFolder = (app.library.snapshot.folders ?: emptyList()).flatMap { it.items }.toSet()
        val downloaded = app.downloads.snapshot.collections.map { it.id }.toSet()
        when (app.libraryFilter) {
            "Playlists" -> {
                out = out.filter { it.kind == BrowseKind.playlist }
                if (app.librarySubFilter == "By you") out = out.filter { it.byYou }
            }
            "Podcasts" -> {
                out = out.filter { it.kind == BrowseKind.podcast }
                if (app.podcasts.newEpisodes.isNotEmpty()) {
                    out = listOf(LibItem(id = "new-episodes", kind = BrowseKind.podcast, title = "New Episodes", subtitle = "Updated ${episodeDate(app.podcasts.newEpisodes.firstOrNull()?.publishedAt)}",
                        pinned = false, added = 0.0, played = 2.0, creator = "", row = LibItem.Row.newEpisodes)) + out
                }
            }
            "Albums" -> out = out.filter { it.kind == BrowseKind.album }
            "Artists" -> out = out.filter { it.kind == BrowseKind.artist }
            "Audiobooks" -> out = out.filter { it.kind == BrowseKind.audiobook }
            "Downloaded" -> {
                // A book's download is the collection `abook:<id>`.
                // Downloaded episodes are saved to Your Episodes, so that row is listed too.
                val episodes = app.downloads.snapshot.collections.any { it.kind == "episode" }
                out = out.filter { downloaded.contains(if (it.kind == BrowseKind.audiobook) "abook:${it.id}" else it.id) || (it.row == LibItem.Row.yourEpisodes && episodes) }
                when (app.librarySubFilter) {
                    "Playlists" -> out = out.filter { it.kind == BrowseKind.playlist }
                    "Albums" -> out = out.filter { it.kind == BrowseKind.album }
                    "Podcasts" -> out = out.filter { it.kind == BrowseKind.podcast }
                    else -> {}
                }
            }
            else -> {}
        }
        // Folder contents live on the folder page (except when a type filter flattens the tree).
        if (app.libraryFilter == null || app.libraryFilter == "Playlists") out = out.filter { !inFolder.contains(it.id) }
        val q = app.librarySearch?.trim(' ', '\t')
        if (!q.isNullOrEmpty()) {
            out = out.filter { it.title.contains(q, ignoreCase = true) || it.subtitle.contains(q, ignoreCase = true) }
        }
        return LibraryRows.sort(out, app.librarySort)
    }

    // (Lazy rows are keyed by id: an id listed twice keeps its first row.)
    val list = items().distinctBy { it.id }
    val state = rememberLazyListState()
    val scrolled by remember { derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > with(density) { 2.dp.toPx() } } }

    @Composable
    fun header() {
        Row(Modifier.padding(horizontal = Space.gutter).padding(top = Space.s).padding(bottom = Space.m),
            horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
            Avatar()
            Text("Your Library", font = Typo.largeTitle)
            Spacer(Modifier.weight(1f))
            Button({
                Haptics.selection()
                app.librarySearch = if (app.librarySearch == null) "" else null
                if (app.librarySearch == null) focusManager.clearFocus()
            }, Modifier.semantics { contentDescription = "Search Your Library" }.testTag("library-search")) { Icon("magnifying-glass", size = 24.dp) }
            Button({ app.sheet = SheetSubject.Create }, Modifier.padding(start = Space.m).semantics { contentDescription = "Create" }) { Icon("plus", size = 24.dp) }
        }
    }

    @Composable
    fun searchField() {
        Row(Modifier.padding(horizontal = Space.gutter).padding(bottom = Space.m),
            horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).background(Color(hex = "#2a2a2a"), RoundedRectangle(Radius.s)).height(36.dp).padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                Icon("magnifying-glass", size = 16.dp, tint = Palette.text)
                TextField(app.librarySearch ?: "", { app.librarySearch = it }, Modifier.weight(1f).testTag("library-search-field"),
                    prompt = "Search Your Library", promptColor = Palette.subdued,
                    font = Typo.font(14), focus = searchFocused, submitLabel = SubmitLabel.search,
                    autocorrectionDisabled = true, autocapitalization = KeyboardCapitalization.None)
                if (!(app.librarySearch ?: "").isEmpty()) {
                    Button({ app.librarySearch = "" }, Modifier.semantics { contentDescription = "Clear search" }) { Icon("x", size = 14.dp, tint = Palette.subdued) }
                }
            }
            Button({
                focusManager.clearFocus()
                app.librarySearch = null
            }) { Text("Cancel", font = Typo.font(14, Typo.Weight.bold), color = Palette.text) }
        }
        FocusOnAppear(searchFocused)
    }

    @Composable
    fun chips() {
        ScrollView(Modifier.padding(bottom = Space.s), axis = Axis.horizontal) {
          // `withAnimation(Motion.quick)`: the chip sets fade over to each other.
          Crossfade(app.libraryFilter, animationSpec = Motion.quick(), label = "library-chips") { f ->
            Row(Modifier.padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                if (f != null) {
                    Button({
                        Haptics.selection()
                        app.libraryFilter = null; app.librarySubFilter = null
                    }, Modifier.semantics { contentDescription = "Clear filter" }.testTag("library-clear-filter")) {
                        Box(Modifier.background(Color(hex = "#2a2a2a"), CircleShape).size(Metrics.chipHeight), contentAlignment = Alignment.Center) { Icon("x", size = 16.dp) }
                    }
                    Chip(title = f, selected = true) {
                        app.libraryFilter = null; app.librarySubFilter = null
                    }
                    for (c in subChips(f)) {
                        Chip(title = c, selected = app.librarySubFilter == c) {
                            app.librarySubFilter = if (app.librarySubFilter == c) null else c
                        }
                    }
                } else {
                    for (c in libraryChips.filter { it != "Downloaded" || app.downloads.snapshot.collections.isNotEmpty() }) {
                        Chip(title = c, modifier = Modifier.testTag("library-chip-$c")) { app.libraryFilter = c; app.librarySubFilter = null }
                    }
                }
            }
          }
        }
    }

    @Composable
    fun sortRow() {
        ForegroundStyle(Palette.text) {
            Row(Modifier.padding(horizontal = Space.gutter).padding(vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
                Button({ app.sheet = SheetSubject.Sort }, Modifier.testTag("library-sort")) {
                    // ↓↑ glyph 16 pt + the sort name 14/400 white.
                    Row(Modifier.height(28.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon("arrows-down-up", size = 16.dp)
                        Text(app.librarySort.rawValue, font = Typo.font(14))
                    }
                }
                Spacer(Modifier.weight(1f))
                Button({ Haptics.selection(); app.libraryGrid = !app.libraryGrid },
                    Modifier.semantics { contentDescription = if (app.libraryGrid) "Show as list" else "Show as grid" }) {
                    Icon(if (app.libraryGrid) "list-bullets" else "squares-four", size = 20.dp)
                }
            }
        }
    }

    @Composable
    fun importLink(modifier: Modifier = Modifier) {
        Button({ app.importOpen = true }, modifier.testTag("library-import"), style = PressScale()) {
            Box(Modifier.height(44.dp).padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                Text("Import from Spotify", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
            }
        }
    }

    /// A centred 16/700 line and a 14 subdued line; with nothing in the library at all, the white
    /// "Create a playlist" pill (Spotify's empty-library call to action).
    @Composable
    fun emptyState() {
        Column(Modifier.fillMaxWidth().padding(horizontal = Space.xxl).padding(top = 60.dp),
            verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
            val f = app.libraryFilter
            if (app.librarySearch?.isNotEmpty() == true) {
                Text("No matches for \"${app.librarySearch ?: ""}\"", font = Typo.font(16, Typo.Weight.bold), textAlign = TextAlign.Center)
                Text("Check the spelling, or try a shorter word.", font = Typo.font(14), color = Palette.subdued, textAlign = TextAlign.Center)
            } else if (f == "Downloaded") {
                Text("Nothing downloaded yet", font = Typo.font(16, Typo.Weight.bold), textAlign = TextAlign.Center)
                Text("Download music and podcasts to listen offline.", font = Typo.font(14), color = Palette.subdued, textAlign = TextAlign.Center)
            } else if (f != null) {
                Text("No ${f.lowercase()} yet", font = Typo.font(16, Typo.Weight.bold), textAlign = TextAlign.Center)
                Text(if (f == "Artists") "Follow artists and they show up here." else if (f == "Podcasts") "Follow shows and they show up here."
                    else "Save ${f.lowercase()} and they show up here.", font = Typo.font(14), color = Palette.subdued, textAlign = TextAlign.Center)
                if (f == "Playlists") importLink(Modifier.padding(top = Space.s))
            } else {
                Text("Start your library", font = Typo.font(16, Typo.Weight.bold), textAlign = TextAlign.Center)
                Text("Make playlists and save music you love.", font = Typo.font(14), color = Palette.subdued, textAlign = TextAlign.Center)
                Button({ app.sheet = SheetSubject.NewPlaylist }, Modifier.padding(top = Space.m), style = PressScale()) {
                    Box(Modifier.background(Color.White, Capsule).height(40.dp).padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                        Text("Create a playlist", font = Typo.font(14, Typo.Weight.bold), color = Color.Black)
                    }
                }
                importLink()
            }
        }
    }

    @Composable
    fun gridCell(it: LibItem, modifier: Modifier) {
        val artist = it.kind == BrowseKind.artist
        Column(
            modifier.pointerInput(it) {
                detectTapGestures(
                    onLongPress = { _ -> if (it.pinnable) { Haptics.impact(Haptics.Style.medium); app.sheet = SheetSubject.Collection(it.browse) } },
                    onTap = { _ -> openLibItem(app, it) },
                )
            }.semantics { role = Role.Button },
            verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = if (artist) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            LibraryArt(item = it, size = null, modifier = Modifier.padding(bottom = 4.dp).fillMaxWidth().aspectRatio(1f))
            Text(it.title, font = Typo.font(14, Typo.Weight.bold), lineLimit = 1)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (it.pinned) Icon("push-pin", fill = true, size = 12.dp, tint = Palette.accent)
                CollectionDownloadGlyph(id = it.id)
                Text(it.subtitle, font = Typo.font(13), color = Palette.subdued, lineLimit = 1)
            }
        }
    }

    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxSize().background(Palette.base)) {
            val headerColor by animateColorAsState(if (scrolled) Color(hex = "#1a1a1a") else Palette.base, easeOut(0.15), label = "header")
            Box(Modifier.zIndex(1f)) {
                Column(Modifier.fillMaxWidth().background(headerColor).statusBarsPadding()) {
                    header()
                    AnimatedVisibility(app.librarySearch != null,
                        enter = expandVertically(Motion.quick()) + Motion.slideIn(Edge.top, fade = true, spec = Motion.quick()),
                        exit = shrinkVertically(Motion.quick()) + Motion.slideOut(Edge.top, fade = true, spec = Motion.quick())) { searchField() }
                    chips()
                }
                if (scrolled) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(0.5.dp).shadow(Color.Black.opacity(0.5), radius = 4.dp, y = 2.dp).background(Color.Black.opacity(0.6)))
            }
            LazyVStack(Modifier.weight(1f).fillMaxWidth(), state = state, contentPadding = PaddingValues(bottom = chromeInsetBottom())) {
                // (The scroll view stacks its children 8 pt apart: the scroll probe, the sort row, the list, the empty state.)
                item(key = "top") { Box(Modifier.padding(vertical = 8.dp)) { sortRow() } }
                if (app.libraryGrid) {
                    // 3 columns, 16 pt gaps; title 14/700 and subtitle 13 subdued under each tile.
                    itemsIndexed(list.chunked(3), key = { _, row -> "grid:" + row.first().id }) { i, row ->
                        Row(Modifier.animateItem(fadeInSpec = Motion.quick(), placementSpec = Motion.quick(), fadeOutSpec = Motion.quick())
                            .padding(horizontal = Space.gutter).padding(top = if (i > 0) Space.l else 0.dp),
                            horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.Top) {
                            for (it in row) gridCell(it, Modifier.weight(1f))
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                } else {
                    // `withAnimation(Motion.quick)` on the filter chips and the grid button: rows fade and move.
                    items(list, key = { it.id }) {
                        Box(Modifier.animateItem(fadeInSpec = Motion.quick(), placementSpec = Motion.quick(), fadeOutSpec = Motion.quick())) { LibraryRow(item = it) }
                    }
                }
                if (list.isEmpty()) item(key = "empty") { Box(Modifier.padding(top = 8.dp)) { emptyState() } }
            }
        }
    }
    // `.scrollDismissesKeyboard(.immediately)`
    LaunchedEffect(state.isScrollInProgress) { if (state.isScrollInProgress) focusManager.clearFocus() }
    val serial = app.router.scrollToTopSerial[Tab.library]
    var seenSerial by remember { mutableStateOf(serial) }
    LaunchedEffect(serial) { if (serial != seenSerial) { seenSerial = serial; state.animateScrollToItem(0) } }
    LaunchedEffect(Unit) { app.library.refresh(); app.downloads.refresh() }
}

/** Whether the queue plays this library item (Liked Songs has two ids: `VLLM` and the core's "liked"). */
fun isPlayingContext(app: AppModel, id: String): Boolean {
    val src = app.player.queue.sourceId
    if (src == null || app.player.queue.items.isEmpty()) return false
    return HomeStore.key(src) == HomeStore.key(id)
}

private val creatorTypes = setOf("album", "single", "ep", "playlist", "artist", "podcast", "song", "video", "episode", "mix", "radio", "compilation", "live")
private val creatorCount = Regex("""^[\d.,]+[kmb]?\s+(songs?|tracks?|views?|episodes?|subscribers?|monthly|plays?)""")
private val creatorDuration = Regex("""^\d+\s*(hours?|hr|minutes?|min|seconds?|sec)\b""")

/**
 * The creator in a YouTube card subtitle ("Album • Daft Punk • 2001", "Playlist • Owner • 12 songs",
 * "Single • Artist", "Daft Punk"): drop type words and trailing year, count and duration parts.
 * The desktop's `creatorOf` (`libraryItems.svelte.ts`).
 */
fun creatorOf(subtitle: String?): String {
    val parts = (subtitle ?: "").split('•', '·').map { it.trim(' ', '\t') }.filter { it.isNotEmpty() }
    return parts.firstOrNull { p ->
        val l = p.lowercase()
        if (creatorTypes.contains(l)) return@firstOrNull false
        if (p.length == 4 && p.toIntOrNull() != null) return@firstOrNull false
        if (creatorCount.containsMatchIn(l)) return@firstOrNull false
        if (creatorDuration.containsMatchIn(l)) return@firstOrNull false
        true
    } ?: ""
}

fun openLibItem(app: AppModel, it: LibItem) {
    when (it.row) {
        LibItem.Row.folder -> app.router.push(Route.Folder(it.id))
        LibItem.Row.yourEpisodes -> app.router.push(Route.YourEpisodes)
        LibItem.Row.newEpisodes -> app.router.push(Route.NewEpisodes)
        LibItem.Row.collection -> app.router.open(it.browse)
    }
}

/** Square art (circle for artists), Liked Songs / folder / episodes tiles. */
@Composable
fun LibraryArt(item: LibItem, size: Dp?, modifier: Modifier = Modifier) {
    @Composable
    fun tile(bg: Color, glyph: @Composable (Dp) -> Unit) {
        BoxWithConstraints(Modifier.fillMaxSize().background(bg, RoundedRectangle(Radius.xs)), contentAlignment = Alignment.Center) { glyph(maxWidth) }
    }
    Box(if (size != null) modifier.size(size) else modifier) {
        when (item.row) {
            LibItem.Row.folder -> tile(Color(hex = "#333333")) { g -> Icon("folder", size = g * 0.42f, tint = Palette.subdued) }
            LibItem.Row.yourEpisodes -> tile(Palette.accentTile) { g -> SFSymbol("bookmark.fill", size = g * 0.36f, tint = Palette.accent) }
            LibItem.Row.newEpisodes -> tile(Color(hex = "#5038a0")) { g -> Icon("bell", fill = true, size = g * 0.42f, tint = Color.White) }
            LibItem.Row.collection ->
                if (item.id == likedPlaylistId) {
                    BoxWithConstraints(Modifier.fillMaxSize()) { LikedCover(size = maxWidth) }
                } else {
                    ArtImage(url = item.thumbnail, modifier = Modifier.fillMaxSize(), px = 200,
                        radius = if (item.kind == BrowseKind.podcast) Radius.m else Radius.xs, circle = item.kind == BrowseKind.artist)
                }
        }
    }
}

/**
 * A Your Library list row: 64 pt art, title (accent while its context plays), pin / download
 * glyphs before the subtitle. Swipe right pins/unpins (Spotify), long-press opens the sheet.
 */
@Composable
fun LibraryRow(item: LibItem, modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    val scope = rememberCoroutineScope()
    val dx = remember { Animatable(0f) }
    var armed by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val threshold = with(density) { 80.dp.toPx() }
    val slop = LocalViewConfiguration.current.touchSlop
    var rootX by remember { mutableStateOf(0f) }
    val current by rememberUpdatedState(item)

    fun pin() {
        val item = current
        app.library.setPinned(item.browse, !item.pinned)
        app.showToast(if (item.pinned) "Unpinned" else "Pinned")
    }

    Box(
        modifier.fillMaxWidth().testTag("library-row")
            // `.accessibilityAddTraits(.isButton)`, `.accessibilityAction(named: item.pinned ? "Unpin" : "Pin") { pin() }`
            .semantics {
                role = Role.Button
                customActions = listOf(CustomAccessibilityAction(if (item.pinned) "Unpin" else "Pin") { pin(); true })
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onLongPress = { _ ->
                        if (current.pinnable) { Haptics.impact(Haptics.Style.medium); app.sheet = SheetSubject.Collection(current.browse) }
                    },
                    onTap = { _ -> openLibItem(app, current) },
                )
            }
            .clipToBounds().onGloballyPositioned { rootX = it.positionInRoot().x }
            // The swipe: only a drag that starts sideways and to the right (vertical drags scroll;
            // a drag from the screen's left edge is left to "back").
            .pointerInput(item.pinnable) {
                if (!item.pinnable) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (rootX + down.position.x < 24.dp.toPx()) return@awaitEachGesture
                    var tx = 0f; var ty = 0f; var dragging = false
                    fun ended(cancelled: Boolean) {
                        if (armed && !cancelled) pin()
                        armed = false
                        scope.launch { dx.animateTo(0f, Motion.spring()) }
                    }
                    while (true) {
                        val e = awaitPointerEvent(if (dragging) PointerEventPass.Initial else PointerEventPass.Main)
                        val c = e.changes.firstOrNull { it.id == down.id }
                        if (c == null || !c.pressed) { if (dragging) ended(cancelled = c == null); break }
                        if (!dragging && c.isConsumed) break
                        val d = c.positionChange()
                        tx += d.x; ty += d.y
                        if (!dragging && (abs(tx) > slop || abs(ty) > slop)) {
                            if (abs(tx) > abs(ty) && tx > 0) dragging = true else break
                        }
                        if (dragging) {
                            c.consume()
                            val x = max(0f, tx)
                            scope.launch { dx.snapTo(if (x < threshold) x else threshold + (x - threshold) * 0.3f) }
                            val now = x >= threshold
                            if (now != armed) { armed = now; Haptics.impact(Haptics.Style.light) }
                        }
                    }
                }
            },
    ) {
        val x = dx.value
        Box(Modifier.matchParentSize().alpha(if (x > with(density) { 4.dp.toPx() }) 1f else 0f).background(if (armed) Palette.accent else Palette.highlight),
            contentAlignment = Alignment.CenterStart) {
            Icon("push-pin", Modifier.padding(start = 24.dp), fill = !item.pinned, size = 22.dp, tint = if (armed) Color.Black else Palette.text)
        }

        val playing = isPlayingContext(app, item.id)
        Row(
            Modifier.offset { IntOffset(x.roundToInt(), 0) }.background(Palette.base.opacity(if (x > 0) 1.0 else 0.001))
                .padding(horizontal = Space.gutter).padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically,
        ) {
            LibraryArt(item = item, size = Metrics.libraryRowArt)
            Column(Modifier.weight(1f).padding(end = Space.m), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(item.title, font = Typo.rowTitle, color = if (playing) Palette.accentText else Palette.text, lineLimit = 1)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (item.pinned) Icon("push-pin", fill = true, size = 12.dp, tint = Palette.accent)
                    CollectionDownloadGlyph(id = item.id)
                    Text(item.subtitle, font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
                }
            }
            // Spotify: the playing context's row gets the accent equaliser at its right edge.
            if (playing) {
                EqualizerGlyph(animating = !app.player.paused,
                    modifier = Modifier.semantics { contentDescription = if (app.player.paused) "Paused" else "Playing" }.testTag("library-row-playing"))
            }
        }
    }
}

// MARK: home

/** The desktop's Home states (`+page.svelte`): skeletons until the first answer, the error
 *  with Reload when it failed with nothing to show, "Nothing here yet" when it's empty. */
private enum class Phase { loading, failed, empty, shelves }

@Composable
fun HomeView() {
    val app = LocalAppModel.current
    val scope = rememberCoroutineScope()
    var chip by remember { mutableStateOf("All") }

    /// What Home shows (offline the core sends only what's on the phone); under "Music", no podcasts.
    val shelves: List<Shelf> = when (chip) {
        "Podcasts" -> app.home.podcastShelves
        "Audiobooks" -> app.home.audiobookShelves
        else -> if (chip == "Music") HomeStore.musicOnly(app.home.shelves) else app.home.shelves
    }

    /// `mixes`: the stored Made for you shelf counts as something to show.
    fun phase(shelves: List<Shelf>, mixes: Boolean): Phase {
        if (!(chip == "All" || chip == "Music")) return Phase.shelves
        if (shelves.isEmpty() && app.home.failed) return Phase.failed
        if (shelves.isEmpty() && !app.home.loaded) return Phase.loading
        return if (mixes || shelves.any { it.layout == Shelf.Layout.notice || it.items.isNotEmpty() }) Phase.shelves else Phase.empty
    }

    suspend fun load() {
        // Made for you builds from your listening (the first build happens once there is some).
        if (!app.downloads.offline) {
            scope.launch { runCatching { app.core.madeForYou() }.getOrNull()?.let { c -> if (c.isNotEmpty()) app.settings.madeForYou = c } }
        }
        if (chip == "Podcasts") app.home.loadPodcasts()
        if (chip == "Audiobooks") app.home.loadAudiobooks()
        app.home.load { app.downloads.offline }
    }

    /// The picked chip again means "All".
    fun select(c: String) {
        val next = if (c == chip) "All" else c
        if (next == chip) return
        Haptics.selection()
        chip = next
    }

    /// Spotify's chip row: avatar and every chip always there, scrolling sideways when they don't
    /// fit. The picked chip is filled; tapping it again (or All) goes back to All.
    @Composable
    fun chipRow() {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
            val requesters = remember { HomeView.chips.associateWith { BringIntoViewRequester() } }
            ScrollView(Modifier.weight(1f), axis = Axis.horizontal) {
                Row(Modifier.padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    Avatar()
                    for (c in HomeView.chips) {
                        Chip(title = c, modifier = Modifier.bringIntoViewRequester(requesters.getValue(c)).testTag("home-chip-$c").semantics { selected = c == chip },
                            selected = c == chip) { select(c) }
                    }
                }
            }
            // The picked chip is always fully in view (a deep link can pick one off-screen).
            LaunchedEffect(chip) { requesters[chip]?.bringIntoView() }
            WhatsNewBell(Modifier.padding(end = Space.gutter))
        }
    }

    /// Offline Home's header: the core's "You're offline" notice (`offline_home`).
    @Composable
    fun notice(s: Shelf) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).testTag("home-offline"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(s.title, font = Typo.font(16, Typo.Weight.bold))
            s.subtitle?.let { sub -> Text(sub, font = Typo.meta, color = Palette.subdued) }
        }
    }

    /// While the first `smart_home` answer is on its way: grey shortcut tiles and card shelves.
    @Composable
    fun skeletons() {
        Column(Modifier.fillMaxWidth().clipToBounds().testTag("home-loading"), verticalArrangement = Arrangement.spacedBy(Space.xl)) {
            Column(Modifier.padding(horizontal = Space.gutter), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                repeat(4) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        repeat(2) { Box(Modifier.weight(1f).height(Metrics.shortcutHeight).background(Palette.tinted, RoundedRectangle(Radius.s))) }
                    }
                }
            }
            repeat(3) {
                Column(Modifier.padding(horizontal = Space.gutter), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                    Box(Modifier.size(200.dp, 20.dp).background(Palette.tinted, RoundedRectangle(Radius.s)))
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.l)) {
                        repeat(2) { Box(Modifier.size(Metrics.card).background(Palette.tinted, RoundedRectangle(Radius.s))) }
                    }
                }
            }
        }
    }

    /// The desktop's ErrorState: "Something went wrong", "Try reloading the page.", Reload.
    @Composable
    fun failedState() {
        Column(Modifier.fillMaxWidth().padding(vertical = 64.dp).padding(horizontal = Space.gutter).testTag("home-error"),
            verticalArrangement = Arrangement.spacedBy(Space.m), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon("warning-circle", size = 56.dp, tint = Palette.subdued)
            Text("Something went wrong", font = Typo.font(24, Typo.Weight.bold), textAlign = TextAlign.Center)
            Text("Try reloading the page.", font = Typo.font(16), color = Palette.subdued, textAlign = TextAlign.Center)
            Button({
                app.home.failed = false
                scope.launch { load() }
            }, Modifier.testTag("home-retry"), style = PressScale()) {
                Box(Modifier.background(Color.White, Capsule).height(48.dp).padding(horizontal = 32.dp), contentAlignment = Alignment.Center) {
                    Text("Reload", font = Typo.button, color = Color.Black)
                }
            }
        }
    }

    /// Nothing played yet and nothing from YouTube: the desktop's "Nothing here yet".
    @Composable
    fun emptyState() {
        Column(Modifier.fillMaxWidth().padding(vertical = 64.dp).padding(horizontal = Space.gutter).testTag("home-empty"),
            verticalArrangement = Arrangement.spacedBy(Space.l), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Nothing here yet", font = Typo.font(20, Typo.Weight.bold), textAlign = TextAlign.Center)
            Text("Play something and Home fills up with your mixes, recents and new releases.",
                font = Typo.font(16), color = Palette.subdued, textAlign = TextAlign.Center)
            Button({ app.router.select(Tab.search) }, Modifier.testTag("home-browse-all"), style = PressScale()) {
                Box(Modifier.background(Color.White, Capsule).height(48.dp).padding(horizontal = 32.dp), contentAlignment = Alignment.Center) {
                    Text("Browse all", font = Typo.button, color = Color.Black)
                }
            }
        }
    }

    /// The shows you follow (the desktop's "Your shows" shelf on All).
    @Composable
    fun yourShows() {
        Column(Modifier.testTag("home-your-shows"), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            SectionTitle(title = "Your shows")
            CardShelf(items = app.podcasts.follows.map {
                BrowseItem(kind = BrowseKind.podcast, id = it.id, title = it.title, subtitle = it.author, thumbnail = it.thumbnail)
            })
        }
    }

    @Composable
    fun moodTiles(items: List<ShelfItem>) {
        // Two fixed rows of 96, filled column by column (`LazyHGrid`).
        LazyHStack(contentPadding = PaddingValues(horizontal = Space.gutter), spacing = Space.s) {
            itemsIndexed(items.distinctBy { it.id }.chunked(2), key = { _, col -> col.first().id }) { ci, col ->
                Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    col.forEachIndexed { ri, m ->
                        val i = ci * 2 + ri
                        val book = m.kind == "audiobook_genre" // stream: audiobooks
                        val category = m.kind == "podcast_category" || book
                        Button({
                            if (book) app.router.push(Route.Shelf("abgenre:${m.params ?: m.id}", m.title))
                            else if (category) app.router.push(Route.Shelf(m.id, m.title)) else app.router.push(Route.Mood(m.params ?: m.id, m.title))
                        }, Modifier.testTag("home-tile"), style = PressScale()) {
                            // Search's Browse-all tile: its palette for moods, the category's own colour.
                            BrowseTile(title = m.title, color = if (category) Color(hex = m.color ?: "#2a2a2a") else BrowseTile.color(i),
                                modifier = Modifier.width(172.dp), art = m.thumbnail, tall = true)
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun shortcut(it: ShelfItem, modifier: Modifier) {
        LongPressButton({ app.router.open(homeBrowseItem(it)) }, onLongPress = {
            Haptics.impact(Haptics.Style.medium); app.sheet = SheetSubject.Collection(homeBrowseItem(it))
        }, modifier = modifier.testTag("shortcut"), style = PressScale(scale = 0.97f)) {
            val ep = HomeView.episodeTile(it, live = app.podcasts.progress[it.id])
            Box(Modifier.fillMaxWidth().clip(RoundedRectangle(Radius.s)).background(Color(hex = "#2a2a2a")).height(Metrics.shortcutHeight)) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    if (it.kind == "liked") LikedCover(size = Metrics.shortcutHeight, modifier = Modifier.clip(RoundedRectangle(0.dp, continuous = false))) else {
                        ArtImage(url = it.thumbnail, modifier = Modifier.size(Metrics.shortcutHeight), px = 160, radius = 0.dp, circle = false)
                    }
                    if (ep.isNew) {
                        Box(Modifier.size(8.dp).background(Palette.announcement, CircleShape).semantics { contentDescription = "New episode" }.testTag("shortcut-new"))
                    }
                    Text(it.title, Modifier.weight(1f).padding(end = Space.s), font = Typo.shortcut, color = Palette.text, lineLimit = 2, textAlign = TextAlign.Start)
                    if (isPlayingContext(app, it.id)) {
                        EqualizerGlyph(animating = !app.player.paused, modifier = Modifier.padding(end = Space.s))
                    }
                }
                // A started episode: Spotify's thin progress line along the tile's foot.
                ep.progress?.let { f ->
                    Box(Modifier.align(Alignment.BottomStart).padding(start = Metrics.shortcutHeight).fillMaxWidth().height(3.dp).background(Color.White.opacity(0.25))
                        .semantics { contentDescription = "${(f * 100).rounded().toInt()}% played" }.testTag("shortcut-progress")) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(f.toFloat()).background(Palette.accent))
                    }
                }
            }
        }
    }

    @Composable
    fun shortcuts(items: List<ShelfItem>) {
        Column(Modifier.padding(horizontal = Space.gutter), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            for (row in items.take(8).chunked(2)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    for (it in row) shortcut(it, Modifier.weight(1f))
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }

    val offline = app.downloads.offline
    val state = rememberScrollState()
    val tint = artAccent(shelves.firstOrNull()?.items?.firstOrNull { it.thumbnail != null }?.thumbnail)
    val top by animateColorAsState(tint?.surface(value = 0.35f, maxSaturation = 0.6f) ?: Palette.base, easeInOut(1.0), label = "tint")
    val statusBar = with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp() }

    ForegroundStyle(Palette.text) {
        Box(Modifier.fillMaxSize().background(Palette.base)) {
            // `.frame(height: 320).ignoresSafeArea()`: the fixed frame moves up to the screen's top; it does not grow.
            Box(Modifier.fillMaxWidth().height(320.dp).background(Brush.verticalGradient(Oklab.gradient(listOf(top, Palette.base)))))
            // As on iOS the page scrolls under the status bar: the inset is the content's, not the scroll view's.
            Refreshable({ load() }, Modifier.fillMaxSize()) {
                ScrollView(Modifier.fillMaxSize(), state = state) {
                    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = Space.s).padding(bottom = chromeInsetBottom()), verticalArrangement = Arrangement.spacedBy(Space.xl)) {
                        // `withAnimation(Motion.quick) { chip = next }`: the feed under the chips fades over to the new one.
                        val chipFade = remember { Animatable(1f) }
                        var fadedChip by remember { mutableStateOf(chip) }
                        LaunchedEffect(chip) { if (chip != fadedChip) { fadedChip = chip; chipFade.snapTo(0f); chipFade.animateTo(1f, Motion.quick()) } }
                        val fading = Modifier.graphicsLayer { alpha = chipFade.value }
                        Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
                            chipRow()
                            if (app.devices.showsHint && !offline) DeviceLinkHint(Modifier.padding(horizontal = Space.gutter))
                            shelves.firstOrNull { it.layout == Shelf.Layout.notice }?.let { n -> Box(fading) { notice(n) } }
                            shelves.firstOrNull { it.layout == Shelf.Layout.shortcuts }?.let { s -> Box(fading) { shortcuts(s.items) } }
                        }
                        Column(fading, verticalArrangement = Arrangement.spacedBy(Space.xl)) {
                        // smart2: Made for you right after Recently played (first when there is none yet).
                        // The stored mixes replace the core's own "made_for_you" shelf, never both.
                        val mixes = app.settings.madeForYou.isNotEmpty() && !offline
                        val ph = phase(shelves, mixes = mixes)
                        when (ph) {
                            Phase.loading -> skeletons()
                            Phase.failed -> failedState()
                            Phase.empty -> emptyState()
                            Phase.shelves -> {}
                        }
                        val hasMfy = mixes && ph == Phase.shelves
                        val feed = shelves.filter { it.layout != Shelf.Layout.shortcuts && it.layout != Shelf.Layout.notice && !(hasMfy && it.id == "made_for_you") }
                        if (hasMfy && chip != "Podcasts" && chip != "Audiobooks" && !feed.any { it.id == "recently_played" }) MadeForYouShelf()
                        feed.forEachIndexed { idx, shelf ->
                            Column(Modifier.testTag("home-shelf"), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                                // Every shelf opens as a grid (Spotify's "Show all"); moods are tiles already.
                                if (shelf.layout == Shelf.Layout.moods || shelf.items.size < 3) {
                                    SectionTitle(title = shelf.title)
                                } else {
                                    Button({ app.router.push(Route.Shelf(shelf.id, shelf.title)) },
                                        Modifier.semantics { contentDescription = "${shelf.title}, Show all" }.testTag("home-show-all"), style = PlainButtonStyle) {
                                        SectionTitle(title = shelf.title, showAll = true)
                                    }
                                }
                                // Moods & genres and podcast categories: Search's Browse tiles.
                                if (shelf.layout == Shelf.Layout.moods) moodTiles(shelf.items) else CardShelf(items = shelf.items.map(::homeBrowseItem))
                            }
                            if (hasMfy && shelf.id == "recently_played") MadeForYouShelf()
                            // The desktop's "Your shows": on All, after the second shelf (Made for you counts).
                            if (idx == (if (hasMfy) 0 else 1) && chip == "All" && app.podcasts.follows.isNotEmpty()) yourShows()
                        }
                        Spacer(Modifier.height(1.dp))
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(shelves.size) {
        if (app.router.homeScrollEnd) state.scrollTo(state.maxValue)
    }
    // Re-tapping Home pops a "Show all" page first (Router.select), then scrolls to top.
    val serial = app.router.scrollToTopSerial[Tab.home]
    var seenSerial by remember { mutableStateOf(serial) }
    LaunchedEffect(serial) { if (serial != seenSerial) { seenSerial = serial; state.animateScrollTo(0) } }
    // The desktop's Home: load, reload on `home-changed` (a context switch, YouTube's shelves
    // arriving late, Made for you rebuilt, the network flipping), on coming back to the app,
    // and on pull-to-refresh. Starting a context moves its tile at once (`HomeStore.touch`).
    LaunchedEffect(app.homeSerial) { load() }
    var background by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { background = true }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { if (background) { background = false; scope.launch { load() } } }
    // Back on Home after a while (you listened, liked, followed): Recents and Made for you move.
    val tab = app.router.tab
    var seenTab by remember { mutableStateOf(tab) }
    LaunchedEffect(tab) {
        if (tab != seenTab) { seenTab = tab; if (tab == Tab.home && nowSecs() - app.home.loadedAt > 60) load() }
    }
    LaunchedEffect(app.router.homeChip) { app.router.homeChip?.let { c -> chip = c; app.router.homeChip = null } }
    LaunchedEffect(chip) {
        if (chip == "Podcasts") app.home.loadPodcasts()
        if (chip == "Audiobooks") app.home.loadAudiobooks()
    }
}

object HomeView {
    val chips = listOf("All", "Music", "Podcasts", "Audiobooks") // Audiobooks: stream audiobooks

    data class EpisodeTile(val progress: Double?, val isNew: Boolean)

    /** An episode tile's progress (0...1, nil when unstarted or finished) and its "new" dot. The
     *  live `podcasts:progress` wins over what Home was built with (desktop magic-d4). */
    fun episodeTile(it: ShelfItem, live: EpisodeProgress?): EpisodeTile {
        if (it.kind != "episode") return EpisodeTile(null, false)
        if (live != null) {
            val f: Double? = if (live.played) null else if (live.positionSecs > 0) min(1.0, max(0.0, live.fraction)) else null
            return EpisodeTile(f, f == null && !live.played && it.newEpisode == true)
        }
        val f = it.progress?.let { p -> min(1.0, max(0.0, p)) }
        return EpisodeTile(f, f == null && it.newEpisode == true)
    }
}

/** A Home tile as a card the router and sheets understand (Liked Songs folds to `VLLM`). */
fun homeBrowseItem(s: ShelfItem): BrowseItem {
    val liked = s.kind == "liked" || HomeStore.key(s.id) == likedPlaylistId
    return BrowseItem(kind = if (liked) BrowseKind.playlist else BrowseKind.entries.firstOrNull { it.rawValue == s.kind } ?: BrowseKind.playlist,
        id = if (liked) likedPlaylistId else s.id, title = s.title,
        subtitle = s.subtitle, thumbnail = s.thumbnail, duration = s.song?.duration, albumId = s.song?.albumId,
        artistRuns = s.song?.artistRuns, explicit = s.explicit)
}

// MARK: home additions (smart2)

/** What's New: the bell in the Home header, with the blue "New" dot. */
@Composable
fun WhatsNewBell(modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    Button({ app.router.push(Route.WhatsNew) },
        modifier.semantics { contentDescription = if (app.settings.whatsNewCount > 0) "What's New, new items" else "What's New" }.testTag("whats-new-bell")) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            Box {
                Icon("bell", size = 24.dp, tint = Palette.text)
                if (app.settings.whatsNewCount > 0) {
                    Box(Modifier.align(Alignment.TopEnd).offset(x = 1.dp, y = (-1).dp).size(9.dp).background(Palette.announcement, CircleShape))
                    // The 1.5 pt ring is stroked on the dot's edge: half of it outside.
                    Box(Modifier.align(Alignment.TopEnd).offset(x = 1.75.dp, y = (-1.75).dp).size(10.5.dp).border(1.5.dp, Palette.base, CircleShape))
                }
            }
        }
    }
}

@Composable
fun MadeForYouShelf() {
    val app = LocalAppModel.current
    val cards = app.settings.madeForYou
    if (cards.isNotEmpty()) {
        Column(Modifier.padding(top = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            Button({ app.router.push(Route.MadeForYou) }, Modifier.testTag("mfy-show-all"), style = PlainButtonStyle) {
                SectionTitle(title = "Made for you", showAll = true)
            }
            CardShelf(items = cards.map { BrowseItem(kind = BrowseKind.playlist, id = it.id, title = it.title, subtitle = it.description, thumbnail = it.thumbnail) })
        }
    }
}

private val albumTypes = setOf("Album", "Single", "EP")

/**
 * Spotify's library line for an album: "Album • Artist" (or "Single • …" / "EP • …"), never the
 * core's repeated type or the year.
 */
fun albumSubtitle(raw: String?): String {
    val parts = (raw ?: "").split(" • ").map { it.trim(' ', '\t') }.filter { it.isNotEmpty() }
    val type = parts.firstOrNull { albumTypes.contains(it) } ?: "Album"
    val rest = parts.filter { !albumTypes.contains(it) && !(it.length == 4 && it.toIntOrNull() != null) }
    return if (rest.isEmpty()) type else "$type • ${rest.joinToString(", ")}"
}
