// Search tab: large title + pinned white field + browse tiles; tapping the field opens the focused
// search screen (recents → live results with category chips).
package app.spotless.screens

import androidx.activity.compose.BackHandler
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.spotless.app.LaunchArguments
import app.spotless.app.LinkTarget
import app.spotless.app.LocalAppModel
import app.spotless.app.Route
import app.spotless.app.SheetSubject
import app.spotless.app.Tab
import app.spotless.app.open
import app.spotless.app.tryOrNull
import app.spotless.components.Avatar
import app.spotless.components.Chip
import app.spotless.components.ExplicitBadge
import app.spotless.components.Icon
import app.spotless.components.LikedCover
import app.spotless.components.PressScale
import app.spotless.components.RowBlock
import app.spotless.components.RowSwipe
import app.spotless.components.SectionTitle
import app.spotless.components.explain
import app.spotless.components.kindLabel
import app.spotless.components.rowBlock
import app.spotless.core.BrowseItem
import app.spotless.core.BrowseKind
import app.spotless.core.CoreJson
import app.spotless.core.Mood
import app.spotless.core.MoodSection
import app.spotless.core.PodcastEpisode
import app.spotless.core.SearchCorrection
import app.spotless.core.SearchOverview
import app.spotless.core.SearchResults
import app.spotless.core.SearchSuggestions
import app.spotless.core.SearchTryThese
import app.spotless.core.SectionsPage
import app.spotless.core.SongItem
import app.spotless.core.UserDefaults
import app.spotless.core.card
import app.spotless.core.likedPlaylistId
import app.spotless.core.moodsCategoryId
import app.spotless.design.ArtImage
import app.spotless.design.stroke
import app.spotless.design.Axis
import app.spotless.design.Button
import app.spotless.design.Capsule
import app.spotless.design.Color
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.LazyVStack
import app.spotless.design.LocalDismiss
import app.spotless.design.Metrics
import app.spotless.design.Palette
import app.spotless.design.PlainButtonStyle
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.ScrollView
import app.spotless.design.Space
import app.spotless.design.SubmitLabel
import app.spotless.design.Text
import app.spotless.design.TextField
import app.spotless.design.Typo
import app.spotless.design.easeOut
import app.spotless.design.onTapGesture
import app.spotless.design.opacity
import app.spotless.design.rememberFocusState
import app.spotless.design.shadow
import app.spotless.shell.chromeInset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * How long an open search that only the library could answer waits before it asks YouTube again, in
 * milliseconds (the desktop's `searchwait.ts`). Ever more rarely: one search is a burst of requests,
 * and YouTube's bot check lasts longer the more it gets. But never longer than a minute: up to 5
 * minutes read as "search is broken". A new search asks at once and starts from the first wait.
 */
internal object SearchWait {
    const val first = 5_000L
    fun next(ms: Long): Long = min(ms * 2, 60_000L)
    /** YouTube could not be asked: the rows are the library's. */
    fun outOfReach(c: SearchCorrection?): Boolean = c?.kind == "unreachable" || c?.kind == "offline"
}

private class StartTile(val key: String, val title: String, val color: String, val route: Route?)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SearchView() {
    val app = LocalAppModel.current
    val router = app.router
    var moods by remember { mutableStateOf(emptyList<MoodSection>()) }
    var art by remember { mutableStateOf(emptyMap<String, String>()) }
    /** Start browsing's covers, filled as each page answers. */
    var startArt by remember { mutableStateOf(emptyMap<String, String?>()) }
    val list = rememberLazyListState()

    /**
     * Start browsing: the desktop's fixed tiles (Spotify iOS: Music · Podcasts · … ; Charts stands
     * in for Music), then every genre and mood under Browse all.
     */
    val start: List<StartTile> = remember {
        val f = BrowseTiles.fixed
        listOf(StartTile("charts", "Charts", f.getValue("charts"), Route.Charts), StartTile("podcasts", "Podcasts", f.getValue("podcasts"), null),
            StartTile("audiobooks", "Audiobooks", f.getValue("audiobooks"), null), StartTile("mfy", "Made for you", f.getValue("made_for_you"), Route.MadeForYou),
            StartTile("new", "New Releases", f.getValue("new_releases"), Route.NewReleases))
    }

    fun <T> LazyListScope.grid(items: List<T>, tile: @Composable (Int, T, Modifier) -> Unit) {
        // LazyVGrid, two flexible columns, 8 pt between columns and rows.
        itemsIndexed(items.chunked(2)) { r, row ->
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(top = if (r == 0) 0.dp else Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                for ((c, t) in row.withIndex()) tile(r * 2 + c, t, Modifier.weight(1f))
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }

    ForegroundStyle(Palette.text) {
        Box(Modifier.fillMaxSize().background(Palette.base)) {
            // As on iOS the page scrolls under the status bar: the inset is the content's, not the scroll view's.
            // The pinned field stops under the status bar (iOS pins it at the safe area's top), so the
            // inset lives in the pinned header: it is the header's clear top, and the title row above
            // is drawn lowered by the same amount, over that clear part.
            val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            LazyVStack(Modifier.fillMaxSize(), state = list) {
                item(key = "top") {
                    Row(Modifier.layout { m, c -> val p = m.measure(c); layout(p.width, p.height) { p.place(0, statusBar.roundToPx()) } }
                        .fillMaxWidth().padding(horizontal = Space.gutter).padding(top = Space.s).padding(bottom = Space.m),
                        horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                        Avatar()
                        Text("Search", Modifier.weight(1f), font = Typo.largeTitle)
                        Icon("camera", Modifier.semantics { contentDescription = "Scan" }, size = 26.dp)
                    }
                }
                stickyHeader(key = "field") {
                    Box(Modifier.fillMaxWidth().padding(top = statusBar).background(Palette.base).padding(horizontal = Space.gutter).padding(bottom = Space.s)) {
                        Button({ router.searchFocused = true }, Modifier.fillMaxWidth(), style = PlainButtonStyle) {
                            Row(Modifier.testTag("search-field").fillMaxWidth().height(Metrics.searchField).background(Color.White, RoundedRectangle(Radius.s + 2.dp)).padding(horizontal = Space.m),
                                horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                                Icon("magnifying-glass", size = 22.dp, tint = Color(hex = "#121212"))
                                Text(searchPrompt, Modifier.weight(1f), font = Typo.font(16, Typo.Weight.medium), color = Color(hex = "#535353"), lineLimit = 1)
                            }
                        }
                    }
                }
                item(key = "start-title") {
                    Text("Start browsing", Modifier.padding(horizontal = Space.gutter).padding(top = Space.m).padding(bottom = Space.m), font = Typo.font(16, Typo.Weight.bold))
                }
                grid(start) { _, t, m ->
                    Button({
                        val r = t.route
                        if (r != null) app.router.push(r) else { app.router.select(Tab.home); app.router.homeChip = t.title }
                    }, m.testTag("browse-${t.key}"), style = PressScale()) {
                        BrowseTile(title = t.title, color = Color(hex = t.color), art = startArt[t.key], tall = false)
                    }
                }
                val all = moods.flatMap { it.items }
                if (all.isNotEmpty()) {
                    item(key = "all-title") {
                        Text("Browse all", Modifier.padding(horizontal = Space.gutter).padding(top = Space.m + Space.m).padding(bottom = Space.m), font = Typo.font(16, Typo.Weight.bold))
                    }
                    grid(all) { i, mood: Mood, m ->
                        Button({ app.router.push(Route.Mood(mood.params, mood.title)) }, m, style = PressScale()) {
                            // Our tile palette (`BrowseTiles`); YouTube's own mood colours are pastels.
                            BrowseTile(title = mood.title, color = BrowseTile.color(i), art = art[mood.params], tall = true)
                        }
                    }
                }
                item(key = "chrome") { Spacer(Modifier.chromeInset()) }
            }
            AnimatedVisibility(router.searchFocused, enter = fadeIn(easeOut(0.18)), exit = fadeOut(easeOut(0.18))) {
                SearchFocusView()
            }
        }
    }
    val serial = router.scrollToTopSerial[Tab.search]
    var seenSerial by remember { mutableStateOf(serial) }
    LaunchedEffect(serial) { if (serial != seenSerial) { seenSerial = serial; list.animateScrollToItem(0) } }
    LaunchedEffect(Unit) {
        if (moods.isNotEmpty()) return@LaunchedEffect
        moods = tryOrNull { app.core.getMoods() } ?: emptyList()
        art = tryOrNull { app.core.getMoodArt(params = moods.flatMap { s -> s.items.map { it.params } }) } ?: emptyMap()
    }
    LaunchedEffect(Unit) {
        if (startArt.isNotEmpty()) return@LaunchedEffect
        tryOrNull { app.core.getCharts(country = null) }?.let { c -> startArt = startArt + ("charts" to c.featured.firstOrNull()?.thumbnail) }
        tryOrNull { app.core.getNewReleases() }?.let { n -> startArt = startArt + ("new" to (n.mix?.thumbnail ?: n.sections.firstOrNull()?.items?.firstOrNull()?.thumbnail)) }
        startArt = startArt + ("mfy" to app.settings.madeForYou.firstOrNull { it.thumbnail != null }?.thumbnail)
    }
}

/**
 * The Browse tile colours, the one list both apps use: exactly `crates/core/browse_tiles.json`
 * (the Mac imports that file; a test checks these against it). Swap colours there and here.
 */
object BrowseTiles {
    /** The five fixed "Start browsing" tiles. */
    val fixed: Map<String, String> = mapOf(
        "charts" to "#6a2fd8", "podcasts" to "#0b7a75", "audiobooks" to "#c2410c", "made_for_you" to "#1f4fa8", "new_releases" to "#d6246e",
    )
    /** Genre and mood tiles, in order, cycling. */
    val palette = listOf("#be123c", "#15803d", "#9d2bb0", "#0e6ba8", "#a16207", "#3f7d20",
                         "#b0279f", "#d6246e", "#0b7a75", "#6a2fd8", "#1f4fa8", "#c2410c")
}

object BrowseTile {
    /** The n-th genre or mood tile's colour (`BrowseTiles.palette`, cycling). */
    fun color(n: Int): Color = Color(hex = BrowseTiles.palette[n % BrowseTiles.palette.size])
}

/** Coloured tile with the title top-left and a rotated cover peeking out bottom-right. */
@Composable
fun BrowseTile(title: String, color: Color, modifier: Modifier = Modifier, art: String? = null, tall: Boolean = false) {
    Box(modifier.fillMaxWidth().height(if (tall) 96.dp else 58.dp).clip(RoundedRectangle(Radius.s + 2.dp)).background(color)) {
        if (art != null) {
            ArtImage(art, Modifier.align(Alignment.BottomEnd).offset(x = if (tall) 14.dp else 8.dp, y = if (tall) 6.dp else 8.dp)
                .graphicsLayer { rotationZ = 25f }.shadow(Color.Black.opacity(0.25), radius = 4.dp, y = 2.dp)
                .size(if (tall) 64.dp else 44.dp), px = 200, radius = Radius.s)
        }
        Text(title, Modifier.widthIn(max = 130.dp).padding(Space.m), font = Typo.font(16, Typo.Weight.bold), color = Color.White, lineLimit = 2)
    }
}

// MARK: focused search

/** Our own placeholder (Spotify's wording is theirs). */
const val searchPrompt = "Songs, artists or podcasts"

private const val recentsKey = "searchRecents"
/** UI tests start from the seeded recents every launch. */
private val uitestReset: Unit by lazy {
    if (LaunchArguments.contains("-uitest")) UserDefaults.standard.removeObject(recentsKey)
}

/** Spotify's chips; "Top" is the mixed list. Profiles are YouTube channels. */
private val chips: List<Pair<String, String>> = listOf("Songs" to "songs", "Artists" to "artists", "Playlists" to "playlists",
    "Albums" to "albums", "Podcasts & Shows" to "podcasts", "Audiobooks" to "audiobooks", "Profiles" to "profiles", "Episodes" to "episodes",
    "Videos" to "videos")

/**
 * `.scrollDismissesKeyboard(.immediately)`: the first drag on the list puts the keyboard away.
 * `onDrag` is the Swift view's simultaneous `DragGesture` on the same list.
 */
@Composable
private fun Modifier.scrollDismissesKeyboard(onDrag: () -> Unit = {}): Modifier {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val drag by rememberUpdatedState(onDrag)
    val connection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) {
                    focusManager.clearFocus()
                    keyboard?.hide()
                    drag()
                }
                return Offset.Zero
            }
        }
    }
    return nestedScroll(connection)
}

@Composable
fun SearchFocusView() {
    val app = LocalAppModel.current
    val scope = rememberCoroutineScope()
    val focused = rememberFocusState()
    // Android Back is this overlay's "Cancel" (iOS has only the button), unless a page is pushed over it.
    BackHandler(enabled = app.router.path(Tab.search).isEmpty()) {
        focused.value = false
        app.router.searchFocused = false
        app.router.searchQuery = ""
    }
    var query by remember { mutableStateOf(app.router.searchQuery) }
    var results by remember { mutableStateOf<SearchResults?>(null) }
    // stream: search2 — the All view (`search_overview`) and the open chip's endless list.
    var overview by remember { mutableStateOf<SearchOverview?>(null) }
    /** The query `overview` answers: results of the one before never pass for this one's. */
    var overviewFor by remember { mutableStateOf("") }
    var chipItems by remember { mutableStateOf(emptyList<BrowseItem>()) }
    var chipEpisodes by remember { mutableStateOf(emptyList<PodcastEpisode>()) }
    var chipQuery by remember { mutableStateOf("") }
    var chipNext by remember { mutableStateOf<String?>(null) }
    var chipStarted by remember { mutableStateOf(false) }
    var chipLoading by remember { mutableStateOf(false) }
    /** Counts the lists started: a page asked for by an earlier one neither lands nor holds this one up. */
    var chipRun by remember { mutableIntStateOf(0) }
    var chipCorrection by remember { mutableStateOf<SearchCorrection?>(null) }
    var chipTryThese by remember { mutableStateOf<SearchTryThese?>(null) }
    /** stream: audiobooks — the best book matches, at the end of the Top list. */
    var topBooks by remember { mutableStateOf(emptyList<BrowseItem>()) }
    /** lyricsearch: a strong lyric match leads the Top list; the user touched the list → append only. */
    var lyricTop by remember { mutableStateOf<SongItem?>(null) }
    var interacted by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var category by remember { mutableStateOf(app.router.searchCategory) }
    var recents by remember { mutableStateOf(emptyList<BrowseItem>()) }
    /** Typeahead (`search_suggestions`): query rows over the results while typing (Spotify iOS). */
    var suggestions by remember { mutableStateOf(emptyList<SearchSuggestions.Query>()) }
    var suggestFor by remember { mutableStateOf("") }
    var suggesting by remember { mutableStateOf(false) }
    /** The suggestion just picked: putting it in the field is not typing. */
    var picked by remember { mutableStateOf<String?>(null) }
    /** The Videos chip's rows (`search_page` filter `videos`). */
    var chipVideos by remember { mutableStateOf(emptyList<SongItem>()) }

    fun chipFilter(): String? = chips.firstOrNull { it.first == category }?.second

    fun openLink(q: String) {
        if (!(q.contains("youtu") || q.contains("spotify."))) return
        val t = LinkTarget.parse(q) ?: return
        query = ""
        focused.value = false
        app.router.open(t, app = app)
    }

    /** Every write to the field: the two `.onChange(of: query)` handlers of the Swift view. */
    fun setQuery(q: String) {
        val old = query
        if (q == old) return
        query = q
        // A pasted YouTube Music / YouTube / Spotify link opens what it points at.
        // Only a paste (text arriving at once) or the Search key: typed character by
        // character, a link parses early with a cut-off id ("youtu.be/4D7").
        if (q.length - old.length > 3) openLink(q)
        suggesting = (focused.value || suggesting) && query.isNotEmpty() && query != picked
    }

    /**
     * Recent searches: what was opened from search results (kept across launches; ✕ and "Clear"
     * stick). Before the first search they are seeded from recently played contexts.
     */
    fun loadRecents() {
        uitestReset
        val saved = UserDefaults.standard.string(recentsKey)?.let { data ->
            try { CoreJson.decodeFromString(ListSerializer(BrowseItem.serializer()), data) } catch (_: Exception) { null }
        }
        recents = saved ?: app.library.recents.mapNotNull { it.card }.take(8)
    }

    fun saveRecents() {
        try { UserDefaults.standard.set(CoreJson.encodeToString(ListSerializer(BrowseItem.serializer()), recents.take(20)), recentsKey) } catch (_: Exception) {}
    }

    /**
     * The chip's next page (`search_page`), deduplicated. Only [startChip] asks for the `first`:
     * the loading rows show before the list has its new query, and used to fetch the old one's.
     */
    suspend fun loadMore(first: Boolean = false) {
        val f = chipFilter() ?: return
        if (chipLoading || first == chipStarted || (chipStarted && chipNext == null)) return
        chipLoading = true
        val run = chipRun
        try {
            // stream: audiobooks — LibriVox books, one page (`audiobook_search`).
            if (f == "audiobooks") {
                val books = tryOrNull { app.core.audiobookSearch(query = query) } ?: emptyList()
                if (run != chipRun) return
                chipItems = books.map { it.card }; chipQuery = query; chipNext = null; chipStarted = true
                return
            }
            val p = tryOrNull { app.core.searchPage(query = chipQuery, filter = f, continuation = if (chipStarted) chipNext else null) } ?: return
            if (run != chipRun) return
            if (!chipStarted) { chipQuery = p.query; chipCorrection = p.correction; chipTryThese = p.tryThese; chipStarted = true }
            val have = (chipItems.map { it.id } + chipEpisodes.map { it.id } + chipVideos.map { it.id }).toSet()
            if (f == "videos") chipVideos = chipVideos + p.songs.filter { !have.contains(it.videoId) }
            val cards = (if (f == "videos") emptyList() else p.songs.map { it.card }) + p.items + p.shows.map { it.card }
            chipItems = chipItems + cards.filter { !have.contains(it.id) }
            chipEpisodes = chipEpisodes + p.episodes.filter { !have.contains(it.id) }
            chipNext = p.continuation
        } finally {
            if (run == chipRun) chipLoading = false
        }
    }

    /**
     * A chip opened (or the query changed under it): its first page; Songs starts from the All
     * view's page and token.
     */
    suspend fun startChip() {
        chipRun += 1; chipLoading = false; chipQuery = query
        chipItems = emptyList(); chipEpisodes = emptyList(); chipVideos = emptyList(); chipNext = null; chipStarted = false; chipCorrection = null; chipTryThese = null
        val f = chipFilter() ?: return
        if (query.isEmpty()) return
        delay(200)
        val o = overview
        if (f == "songs" && o != null && !o.libraryOnly && overviewFor == query && o.songs.isNotEmpty()) {
            chipQuery = o.query; chipItems = o.songs.map { it.card }; chipNext = o.songsContinuation
            chipCorrection = o.correction; chipStarted = true
            return
        }
        // Asked again by itself while there is no answer, or only the library's.
        var wait = SearchWait.first
        loadMore(first = true)
        while (!chipStarted || SearchWait.outOfReach(chipCorrection)) {
            delay(wait)
            wait = SearchWait.next(wait)
            if (chipStarted) {
                val p = tryOrNull { app.core.searchPage(query = query, filter = f, continuation = null) } ?: continue
                if (SearchWait.outOfReach(p.correction)) continue
                chipItems = emptyList(); chipEpisodes = emptyList(); chipVideos = emptyList(); chipNext = null; chipStarted = false; chipCorrection = null; chipTryThese = null
            }
            loadMore(first = true)
        }
    }

    fun rows(): List<BrowseItem> {
        val r = results ?: return emptyList()
        val seen = HashSet<String>()
        val o = overview
        val songs = if (o != null && o.songs.isNotEmpty()) o.songs.map { it.card } else r.songs
        // A person's or a show's name: their show is the Top result (`top_show`), shows go first.
        var top = r.top
        val i = o?.topShow
        val l = lyricTop
        if (i != null && o != null && i < o.shows.size) top = listOf(o.shows[i].card)
        else if (l != null) top = listOf(l.card)
        val shows = (o?.shows ?: emptyList()).take(3).map { it.card }
        val lead = if (o?.podcastsFirst ?: false) shows else emptyList()
        val tail = if (o?.podcastsFirst ?: false) emptyList() else shows
        val all = ArrayList<BrowseItem>(top)
        all += lead
        all += songs.take(4)
        all += r.artists.take(2)
        all += r.albums.take(3)
        all += r.playlists.take(3)
        all += tail
        all += topBooks
        all += songs.drop(4)
        return all.filter { seen.add(it.id) }
    }

    /** A video result: just this video, then Autoplay (kept whole: the row has no card round trip). */
    fun openVideo(v: SongItem) {
        focused.value = false
        recents = listOf(v.card) + recents.filter { it.id != v.videoId }
        saveRecents()
        app.player.playSingle(v, from = query.ifEmpty { null })
    }

    fun open(item: BrowseItem) {
        focused.value = false
        recents = listOf(item) + recents.filter { it.id != item.id }
        saveRecents()
        if (item.kind == BrowseKind.song) {
            // A single pick: only this song, then Autoplay. "Playing from search: <query>".
            val song = (overview?.songs ?: emptyList()).firstOrNull { it.videoId == item.id }
                ?: (results?.songs ?: emptyList()).firstOrNull { it.id == item.id }?.asSong ?: item.asSong
            app.player.playSingle(song, from = query.ifEmpty { null })
        } else {
            app.router.open(item)
        }
    }

    fun correctionLine(c: SearchCorrection?): String? {
        if (c == null) return null
        return when (c.kind) {
            "offline" -> "You're offline. Showing results from your library and downloads."
            "unreachable" -> "Can't reach YouTube right now. Showing results from your library and downloads."
            "library" -> "Showing results from your library"
            else -> if (c.query.lowercase() == query.lowercase()) null else "Showing results for ${c.query}"
        }
    }

    fun LazyListScope.tryTheseRows(t: SearchTryThese) {
        item {
            Column(Modifier.testTag("search-try-these").fillMaxWidth().padding(horizontal = Space.gutter, vertical = Space.m), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Try these", font = Typo.font(18, Typo.Weight.bold))
                Text("Nothing matched closely, so here's some of what you play most.", font = Typo.meta, color = Palette.subdued)
            }
        }
        items(t.songs.map { it.card } + t.artists) { item -> ResultRow(item = item) { open(item) } }
    }

    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxSize().background(Color(hex = "#121212")).pointerInput(Unit) { detectTapGestures { } }.statusBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(vertical = Space.s),
                horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).height(38.dp).background(Palette.elevatedHighlight, RoundedRectangle(Radius.m)).padding(horizontal = Space.m),
                    horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    Icon("magnifying-glass", size = 20.dp, tint = Palette.text)
                    TextField(query, ::setQuery, Modifier.weight(1f).testTag("search-input"), prompt = searchPrompt, promptColor = Palette.subdued,
                        font = Typo.font(16, Typo.Weight.medium), color = Palette.text, focused = focused, submitLabel = SubmitLabel.search,
                        autocorrectionDisabled = true, autocapitalization = KeyboardCapitalization.None,
                        onSubmit = {
                            suggesting = false
                            openLink(query)
                            // The same words again while YouTube hasn't answered: ask now, not when the wait is over.
                            if (failed || overview?.libraryOnly == true || SearchWait.outOfReach(chipCorrection)) retry += 1
                        })
                    if (query.isNotEmpty()) {
                        Button({ setQuery("") }, Modifier.semantics { contentDescription = "Clear" }) {
                            Box(Modifier.size(width = 28.dp, height = 36.dp), contentAlignment = Alignment.Center) { Icon("x", size = 16.dp, tint = Palette.text) }
                        }
                    }
                }
                // "Cancel" 16/400 white (Spotify); returns to Browse and clears the query.
                Button({
                    focused.value = false
                    app.router.searchFocused = false
                    app.router.searchQuery = ""
                }, Modifier.testTag("search-cancel")) {
                    Text("Cancel", font = Typo.font(16), color = Palette.text)
                }
            }
            if (query.isEmpty()) {
                // recentsList
                ScrollView(Modifier.fillMaxWidth().weight(1f).scrollDismissesKeyboard()) {
                    Column(Modifier.fillMaxWidth().chromeInset()) {
                        if (recents.isNotEmpty()) {
                            Text("Recent searches", Modifier.padding(horizontal = Space.gutter).padding(vertical = Space.m), font = Typo.font(16, Typo.Weight.bold))
                            for (item in recents) {
                                androidx.compose.runtime.key(item.id) {
                                    ResultRow(item = item, trailingClear = true, onClear = {
                                        recents = recents.filter { it.id != item.id }
                                        saveRecents()
                                    }) { open(item) }
                                }
                            }
                            // Centred outline pill: 32 pt, 14/700, 1 px #7c7c7c border.
                            Box(Modifier.fillMaxWidth().padding(vertical = Space.l), contentAlignment = Alignment.Center) {
                                Button({ recents = emptyList(); saveRecents() }, Modifier.testTag("search-clear-recents")) {
                                    Box(Modifier.height(32.dp).stroke(1.dp, Palette.dim, Capsule).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                                        Text("Clear recent searches", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                                    }
                                }
                            }
                        } else {
                            Column(Modifier.fillMaxWidth().padding(horizontal = Space.xxl).padding(top = 140.dp),
                                verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("Find your next favourite", font = Typo.font(22, Typo.Weight.bold), textAlign = TextAlign.Center)
                                Text("Look up songs, artists, albums and podcasts.", font = Typo.font(14), color = Palette.subdued, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            } else {
                // resultsList
                val chipScroll = rememberScrollState()
                val centres = remember { HashMap<String, Float>() }
                // A chip's position is measured inside the row's padding; the scroll offset counts from before it.
                val gutterPx = with(LocalDensity.current) { Space.gutter.toPx() }
                ScrollView(Modifier.padding(bottom = Space.s), axis = Axis.horizontal, state = chipScroll) {
                    Row(Modifier.padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        Chip("Top", selected = category == null) { category = null }
                        for (c in chips) {
                            Chip(c.first, Modifier.onGloballyPositioned { centres[c.first] = gutterPx + it.positionInParent().x + it.size.width / 2f },
                                selected = category == c.first) { category = if (category == c.first) null else c.first }
                        }
                    }
                }
                // A chip opened by a link (Videos is past the screen's edge) scrolls into view.
                LaunchedEffect(Unit) {
                    val c = category ?: return@LaunchedEffect
                    withFrameNanos { }
                    withFrameNanos { }
                    centres[c]?.let { x -> chipScroll.scrollTo((x - chipScroll.viewportSize / 2f).roundToInt()) }
                }
                if (failed && category == null) {
                    Column(Modifier.fillMaxWidth().padding(top = 100.dp), verticalArrangement = Arrangement.spacedBy(Space.m), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Couldn't load results", font = Typo.font(18, Typo.Weight.bold))
                        Text("Check your connection and try again.", font = Typo.meta, color = Palette.subdued)
                        Button({ retry += 1 }, Modifier.testTag("search-retry")) {
                            Box(Modifier.height(36.dp).background(Color.White, Capsule).padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
                                Text("Try again", font = Typo.font(14, Typo.Weight.bold), color = Color.Black)
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                } else {
                    val showSuggestions = suggesting && suggestFor == query && suggestions.isNotEmpty()
                    val filter = chipFilter()
                    val top = rows()
                    LazyVStack(Modifier.fillMaxWidth().weight(1f).scrollDismissesKeyboard { interacted = true; suggesting = false }) {
                        if (showSuggestions) {
                            items(suggestions.take(4)) { s ->
                                // A typeahead completion: tap searches it, the arrow puts it in the field to keep typing.
                                Row(Modifier.testTag("search-suggestion").fillMaxWidth().height(52.dp).onTapGesture {
                                    suggesting = false
                                    picked = s.text
                                    focused.value = false
                                    setQuery(s.text)
                                }.padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.width(Metrics.rowArt), contentAlignment = Alignment.Center) {
                                        Icon(if (s.history) "clock-counter-clockwise" else "magnifying-glass", size = 20.dp, tint = Palette.subdued)
                                    }
                                    Text(s.text, Modifier.weight(1f).padding(end = Space.m), font = Typo.font(16), lineLimit = 1)
                                    Button({ setQuery(s.text + " ") }, Modifier.semantics { contentDescription = "Fill in ${s.text}" }, style = PlainButtonStyle) {
                                        Box(Modifier.size(width = 40.dp, height = 44.dp), contentAlignment = Alignment.Center) {
                                            Icon("arrow-left", Modifier.graphicsLayer { rotationZ = 45f }, size = 18.dp, tint = Palette.subdued)
                                        }
                                    }
                                }
                            }
                        }
                        correctionLine(if (category == null) overview?.correction else chipCorrection)?.let { line ->
                            item {
                                Text(line, Modifier.testTag("search-correction").fillMaxWidth().padding(horizontal = Space.gutter).padding(bottom = Space.s), font = Typo.meta, color = Palette.subdued)
                            }
                        }
                        if (category == null) {
                            items(top) { item -> ResultRow(item = item) { open(item) } }
                            if (results == null) items(8) { SkeletonRow() }
                            overview?.tryThese?.let { tryTheseRows(it) }
                        } else if (filter == "videos") {
                            itemsIndexed(chipVideos, key = { _, v -> "video-${v.id}" }) { i, v ->
                                VideoResultRow(song = v) { openVideo(v) }
                                LaunchedEffect(Unit) { if (i >= chipVideos.size - 8) scope.launch { loadMore() } }
                            }
                        } else if (filter == "episodes") {
                            itemsIndexed(chipEpisodes, key = { _, e -> "episode-${e.id}" }) { i, e ->
                                EpisodeRow(episode = e, showDescription = false, onPlay = { playEpisodes(app, chipEpisodes, at = i) })
                                LaunchedEffect(Unit) { if (i >= chipEpisodes.size - 8) scope.launch { loadMore() } }
                            }
                        } else {
                            itemsIndexed(chipItems, key = { _, item -> "chip-${item.id}" }) { i, item ->
                                ResultRow(item = item) { open(item) }
                                LaunchedEffect(Unit) { if (i >= chipItems.size - 8) scope.launch { loadMore() } }
                            }
                        }
                        if (category != null && (chipLoading || !chipStarted || chipNext != null)) {
                            items(if (chipStarted) 3 else 8) {
                                SkeletonRow()
                                LaunchedEffect(Unit) { scope.launch { loadMore() } }
                            }
                        }
                        val t = chipTryThese
                        if (category != null && chipStarted && chipNext == null && t != null) tryTheseRows(t)
                        item { Spacer(Modifier.chromeInset()) }
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        // onAppear
        if (app.router.searchCategory != null) app.router.searchCategory = null
        if (app.router.searchSuggest) { suggesting = query.isNotEmpty(); app.router.searchSuggest = false }
        if (query.isEmpty()) focused.value = true
        loadRecents()
    }
    LaunchedEffect(query, retry) {
        if (query.isEmpty()) { results = null; overview = null; failed = false; return@LaunchedEffect }
        delay(180)
        lyricTop = null
        interacted = false
        val q = query
        // Another query: the old results go now, not when (or if) the new ones arrive.
        if (overviewFor != q) { results = null; overview = null }
        failed = false
        coroutineScope {
            // Songs by their words: alongside, never in front (empty at once unless it reads like lyrics).
            val lyrics = async { tryOrNull { app.core.searchLyrics(query = q) } ?: emptyList() }
            try {
                var o = app.core.searchOverview(query = q)
                overview = o
                overviewFor = q
                results = o.results
                // Only the library answered: keep asking, and show YouTube's answer once it is there.
                var wait = SearchWait.first
                while (o.libraryOnly) {
                    delay(wait)
                    wait = SearchWait.next(wait)
                    val again = tryOrNull { app.core.searchOverview(query = q) } ?: continue
                    if (again.libraryOnly) continue
                    o = again
                    overview = o
                    results = o.results
                }
                val l = lyrics.await()
                if (l.isEmpty()) return@coroutineScope
                val b = tryOrNull {
                    app.core.searchBlendLyrics(query = q, songs = o.songs, lyric = l, interacted = interacted,
                        topTitle = o.topShow?.let { o.shows[it].title } ?: o.results.top.firstOrNull()?.let { if (it.kind == BrowseKind.song) null else it.title })
                } ?: return@coroutineScope
                if (b.added.isEmpty()) return@coroutineScope
                overview = overview?.copy(songs = b.songs)
                lyricTop = if (b.leadTop) b.songs.firstOrNull() else null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true; results = null; overview = null
            }
        }
    }
    LaunchedEffect(query, category, retry) { startChip() }
    LaunchedEffect(query) {
        val q = query.trim(' ')
        if (!suggesting || q.isEmpty()) return@LaunchedEffect
        delay(150)
        val s = tryOrNull { app.core.searchSuggestions(query = q) } ?: return@LaunchedEffect
        suggestions = s.queries
        suggestFor = query
    }
    LaunchedEffect(query) {
        topBooks = emptyList()
        val q = query.trim(' ')
        if (q.length < 3) return@LaunchedEffect
        delay(400)
        val books = tryOrNull { app.core.audiobookSearch(query = q) } ?: return@LaunchedEffect
        if (q != query.trim(' ')) return@LaunchedEffect
        topBooks = books.take(3).map { it.card }
    }
}

@Composable
private fun SkeletonRow() {
    Row(Modifier.fillMaxWidth().height(Metrics.rowHeight).padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(Metrics.rowArt).background(Palette.elevatedHighlight, RoundedRectangle(Radius.xs, continuous = false)))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(width = 160.dp, height = 10.dp).background(Palette.elevatedHighlight, Capsule))
            Box(Modifier.size(width = 100.dp, height = 8.dp).background(Palette.elevatedHighlight, Capsule))
        }
    }
}

/**
 * Search result / recent row: 48pt art (circle for artists), title, "Kind • subtitle".
 * Song results swipe like track rows (right: queue, left: Liked Songs); greyed ones say why.
 */
@Composable
fun ResultRow(item: BrowseItem, modifier: Modifier = Modifier, trailingClear: Boolean = false, onClear: () -> Unit = {}, onTap: () -> Unit) {
    val app = LocalAppModel.current
    val song: SongItem? = if (item.kind == BrowseKind.song) item.asSong else null
    /** Why playback steps over this song (explicit filter, hidden, offline, unavailable): greyed. */
    val block: RowBlock? = song?.let { app.rowBlock(it) }
    val liked = app.library.isLiked(item.id)
    val tap by rememberUpdatedState(onTap)

    /** Spotify: "Artist", "Song • X", "Album • X", "Playlist • X". */
    val subtitle: String = run {
        val kind = kindLabel(item.kind)
        if (item.kind == BrowseKind.artist) return@run kind
        var sub = item.subtitle ?: ""
        val runs = item.artistRuns
        if (item.kind == BrowseKind.song && (sub.isEmpty() || sub == kind) && !runs.isNullOrEmpty()) {
            sub = runs.joinToString(", ") { it.text }
        }
        if (sub.isEmpty() || sub == kind) return@run kind
        if (sub.startsWith(kind)) sub else "$kind • $sub"
    }

    // Song rows swipe, results and recent searches alike: right adds to the queue, left saves.
    RowSwipe(
        liked = liked, queue = { song?.let { app.queue(listOf(it)) } }, like = { song?.let { app.toggleLike(it) } },
        modifier = modifier.testTag("result-row").semantics {
                stateDescription = if (block == RowBlock.explicit) "explicit, unavailable" else if (block != null) "unavailable" else ""
                if (song != null && !trailingClear) {
                    customActions = listOf(
                        CustomAccessibilityAction("Add to queue") { app.queue(listOf(song)); true },
                        CustomAccessibilityAction(if (liked) "Remove from Liked Songs" else "Add to Liked Songs") { app.toggleLike(song); true },
                    )
                }
            }
            .pointerInput(item, block) {
                detectTapGestures(
                    onPress = {
                        // stream: firstaudio — the finger is down: start resolving before the tap lands.
                        if (block == null && song != null) app.core.hintPlay(song)
                    },
                    onLongPress = {
                        Haptics.impact(Haptics.Style.medium)
                        app.sheet = if (song != null) SheetSubject.Track(song, context = null) else SheetSubject.Collection(item)
                    },
                    onTap = { if (block != null && song != null) app.explain(block, song) else tap() },
                )
            },
        enabled = song != null,
    ) {
        Row(Modifier.fillMaxWidth().height(Metrics.rowHeight).alpha(if (block != null) 0.4f else 1f).padding(horizontal = Space.gutter),
            horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
            if (item.id == likedPlaylistId) LikedCover(size = Metrics.rowArt) else {
                ArtImage(item.thumbnail, Modifier.size(Metrics.rowArt), px = 144, radius = Radius.xs, circle = item.kind == BrowseKind.artist)
            }
            // The HStack's spacing also sits around Swift's `Spacer(minLength: 0)`: 12 pt more before the trailing button.
            Column(Modifier.weight(1f).padding(end = Space.m), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(item.title, font = Typo.rowTitle, color = if (app.player.now?.videoId == item.id) Palette.accentText else Palette.text, lineLimit = 1)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (item.explicit == true) ExplicitBadge()
                    Text(subtitle, font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
                }
            }
            if (trailingClear) {
                Button(onClear, Modifier.semantics { contentDescription = "Remove" }) {
                    Box(Modifier.size(width = 40.dp, height = 44.dp), contentAlignment = Alignment.Center) { Icon("x", size = 16.dp, tint = Palette.subdued) }
                }
            } else if (song != null) {
                Button({ app.sheet = SheetSubject.Track(song, context = null) }, Modifier.semantics { contentDescription = "More options" }) {
                    Box(Modifier.size(width = 40.dp, height = 44.dp), contentAlignment = Alignment.Center) { Icon("dots-three", size = 20.dp, tint = Palette.subdued) }
                }
            }
        }
    }
}

/** A Videos chip row: the 16:9 frame with its length on it, the title, "Video • artist". */
@Composable
fun VideoResultRow(song: SongItem, modifier: Modifier = Modifier, onTap: () -> Unit) {
    val app = LocalAppModel.current
    EntityPressable(onTap = onTap, onLongPress = {
        Haptics.impact(Haptics.Style.medium)
        app.sheet = SheetSubject.Track(song, context = null)
    }, modifier = modifier.testTag("video-row")) {
        Row(Modifier.fillMaxWidth().height(72.dp).padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 96.dp, height = 54.dp)) {
                ArtImage(song.thumbnail, Modifier.fillMaxSize(), px = 240, radius = Radius.s)
                val d = song.duration
                if (!d.isNullOrEmpty()) {
                    Text(d, Modifier.align(Alignment.BottomEnd).padding(4.dp).background(Color.Black.opacity(0.75), RoundedRectangle(3.dp, continuous = false)).padding(horizontal = 4.dp, vertical = 1.dp),
                        font = Typo.font(11, Typo.Weight.bold), color = Color.White, lineLimit = 1)
                }
            }
            Column(Modifier.weight(1f).padding(end = Space.m), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(song.title, font = Typo.rowTitle, color = if (app.player.now?.videoId == song.videoId) Palette.accentText else Palette.text, lineLimit = 2)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (song.explicit == true) ExplicitBadge()
                    Text("Video • ${song.artists}", font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
                }
            }
            Button({ app.sheet = SheetSubject.Track(song, context = null) }, Modifier.semantics { contentDescription = "More options" }, style = PlainButtonStyle) {
                Box(Modifier.size(width = 40.dp, height = 44.dp), contentAlignment = Alignment.Center) { Icon("dots-three", size = 20.dp, tint = Palette.subdued) }
            }
        }
    }
}

/** The system navigation bar these two pages keep on iOS: a back chevron and the inline title. */
@Composable
private fun PlainNavBar(title: String) {
    val dismiss = LocalDismiss.current
    Box(Modifier.fillMaxWidth().height(44.dp), contentAlignment = Alignment.Center) {
        Text(title, Modifier.padding(horizontal = 56.dp), font = Typo.font(17, Typo.Weight.semibold), lineLimit = 1)
        Button({ dismiss() }, Modifier.align(Alignment.CenterStart).padding(start = Space.s - 2.dp).semantics { contentDescription = "Back" }.testTag("back")) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("caret-left", size = 24.dp) }
        }
    }
}

/** Search results as a page (route `.searchResults`), for links that carry a query. */
@Composable
fun SearchResultsView(query: String) {
    val app = LocalAppModel.current
    var results by remember { mutableStateOf<SearchResults?>(null) }
    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxSize().background(Palette.base).statusBarsPadding()) {
            PlainNavBar(query)
            LazyVStack(Modifier.fillMaxWidth().weight(1f)) {
                items((results?.top ?: emptyList()) + (results?.songs ?: emptyList()) + (results?.albums ?: emptyList())) { item ->
                    ResultRow(item = item) { app.router.open(item) }
                }
                item { Spacer(Modifier.chromeInset()) }
            }
        }
    }
    LaunchedEffect(Unit) { results = tryOrNull { app.core.searchAll(query = query, recordHistory = true) } }
}

/** A mood/genre page: shelves of playlists (the desktop's genre page, `get_browse_sections`). */
@Composable
fun MoodView(params: String, title: String) {
    val app = LocalAppModel.current
    var page by remember { mutableStateOf<SectionsPage?>(null) }
    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxSize().background(Palette.base).statusBarsPadding()) {
            PlainNavBar("")
            ScrollView(Modifier.fillMaxWidth().weight(1f)) {
                Column(Modifier.fillMaxWidth().chromeInset(), verticalArrangement = Arrangement.spacedBy(Space.xl)) {
                    Text(title, Modifier.padding(horizontal = Space.gutter).padding(top = Space.s), font = Typo.font(28, Typo.Weight.bold))
                    for (s in page?.sections ?: emptyList()) {
                        Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
                            SectionTitle(title = s.title)
                            CardShelf(items = s.items)
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { page = tryOrNull { app.core.getBrowseSections(browseId = moodsCategoryId, params = params) } }
}
