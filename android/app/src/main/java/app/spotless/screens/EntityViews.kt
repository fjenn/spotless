// Playlist / album / artist pages. One scaffold: cover-colour gradient header, cover that shrinks and
// fades on scroll, title moving into a tinted nav bar, and the accent play button that sticks under
// the nav bar once its row scrolls away.
package app.spotless.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.animateContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.spotless.app.DiscographyRequest
import app.spotless.app.LocalAppModel
import app.spotless.app.SheetSubject
import app.spotless.app.Tab
import app.spotless.app.inLibrary
import app.spotless.app.toggleInLibrary
import app.spotless.app.tryOrNull
import app.spotless.components.Avatar
import app.spotless.components.DownloadButton
import app.spotless.components.Icon
import app.spotless.components.LikedCover
import app.spotless.components.PlayCircleButton
import app.spotless.components.PressScale
import app.spotless.components.SectionTitle
import app.spotless.components.TrackRow
import app.spotless.core.AlbumPage
import app.spotless.core.ArtistPage
import app.spotless.core.BrowseItem
import app.spotless.core.BrowseKind
import app.spotless.core.CollectionMeta
import app.spotless.core.Discography
import app.spotless.core.PlayContext
import app.spotless.core.PlaylistPage
import app.spotless.core.PlaylistViewSort
import app.spotless.core.Recommendation
import app.spotless.core.SongItem
import app.spotless.core.likedPlaylistId
import app.spotless.design.ArtImage
import app.spotless.design.stroke
import app.spotless.design.Button
import app.spotless.design.Capsule
import app.spotless.design.Color
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.LocalDismiss
import app.spotless.design.Metrics
import app.spotless.design.Motion
import app.spotless.design.NavigationStack
import app.spotless.design.Oklab
import app.spotless.design.Palette
import app.spotless.design.PlainButtonStyle
import app.spotless.design.ProgressView
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.RubberBandOverscroll
import app.spotless.design.Sheet
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.design.artAccent
import app.spotless.design.easeInOut
import app.spotless.design.opacity
import app.spotless.design.rememberFocusState
import app.spotless.design.rememberIosFlingBehavior
import app.spotless.design.shadow
import app.spotless.design.ScrollEdgeEffect
import app.spotless.design.LeafShadow
import app.spotless.design.LocalLeafShadow
import app.spotless.design.surface
import app.spotless.shell.chromeInset
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Where the page title's bottom edge and the inline play button's top are on screen (the scaffold's
 * space, which starts at the top of the screen), in points: the nav bar title fades in once the
 * title passes under, the sticky play shows once the button does. (Swift: `TitleYKey`, `PlayYKey`.)
 */
private class EntityAnchors {
    var titleY by mutableFloatStateOf(Float.POSITIVE_INFINITY)
    var playY by mutableFloatStateOf(Float.POSITIVE_INFINITY)
    var space: LayoutCoordinates? = null
}

private val LocalEntityAnchors = compositionLocalOf<EntityAnchors?> { null }

/** `.modifier(TitleAnchor())`. */
@Composable
fun Modifier.titleAnchor(): Modifier {
    val a = LocalEntityAnchors.current ?: return this
    val density = LocalDensity.current.density
    return onGloballyPositioned { c ->
        val s = a.space
        if (s != null && s.isAttached) a.titleY = s.localPositionOf(c, Offset(0f, c.size.height.toFloat())).y / density
    }
}

/** `.modifier(PlayAnchor())`: measures where the inline play button sits, for the sticky copy. */
@Composable
fun Modifier.playAnchor(): Modifier {
    val a = LocalEntityAnchors.current ?: return this
    val density = LocalDensity.current.density
    return onGloballyPositioned { c ->
        val s = a.space
        if (s != null && s.isAttached) a.playY = s.localPositionOf(c, Offset.Zero).y / density
    }
}

/**
 * `EntityScaffold(title:artURL:…) { off in header } content: { … }`. `offset` is the scroll offset in
 * points (negative while pulled down past the top).
 */
@Composable
fun EntityScaffold(
    title: String,
    artURL: String?,
    modifier: Modifier = Modifier,
    fixedTint: Color? = null,
    heroHeader: Boolean = false,
    isPlayingThis: Boolean,
    onPlay: () -> Unit,
    /** Called once each time the page is pulled down past the top (overscroll of ~64 pt). */
    onPullDown: (() -> Unit)? = null,
    header: @Composable (offset: Float) -> Unit,
    content: @Composable () -> Unit,
) = EntityScaffoldLazy(title, artURL, modifier, fixedTint, heroHeader, isPlayingThis, onPlay, onPullDown, header) {
    item(key = "entity-content") { content() }
}

/** The same scaffold for a page whose content is a `LazyVStack` in Swift: the rows are lazy items of the page's one list. */
@Composable
fun EntityScaffoldLazy(
    title: String,
    artURL: String?,
    modifier: Modifier = Modifier,
    fixedTint: Color? = null,
    heroHeader: Boolean = false,
    isPlayingThis: Boolean,
    onPlay: () -> Unit,
    onPullDown: (() -> Unit)? = null,
    header: @Composable (offset: Float) -> Unit,
    content: LazyListScope.() -> Unit,
) {
    val app = LocalAppModel.current
    val accent = artAccent(artURL)
    val anchors = remember { EntityAnchors() }
    val state = rememberLazyListState()
    val overscroll = rememberOverscrollEffect()
    val density = LocalDensity.current.density
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navHeight = 44.dp

    val offset by remember(state, overscroll, density) {
        derivedStateOf {
            val over = (overscroll as? RubberBandOverscroll)?.offset?.y ?: 0f
            // The header is the list's first item: once it has scrolled away the page is "far down".
            val scrolled = if (state.firstVisibleItemIndex == 0) state.firstVisibleItemScrollOffset.toFloat() else 100_000f
            (scrolled - over) / density
        }
    }
    val tintTarget = fixedTint ?: accent?.surface(value = 0.45f, maxSaturation = 0.7f) ?: Color(hex = "#3a3a3a")
    val tint by animateColorAsState(tintTarget, easeInOut(0.6), label = "tint")

    val pulled by remember { derivedStateOf { offset < -64f } }
    val pullDown by rememberUpdatedState(onPullDown)
    LaunchedEffect(pulled) { if (pulled) pullDown?.invoke() }

    ForegroundStyle(Palette.text) {
        Box(modifier.fillMaxSize().background(Palette.base).onGloballyPositioned { anchors.space = it }) {
            if (!heroHeader) {
                Box(Modifier.fillMaxWidth().height(460.dp + top)
                    .graphicsLayer { translationY = -max(0f, offset) * 0.6f * density }
                    .background(Brush.verticalGradient(Oklab.gradient(listOf(tint, Palette.base)))))
            }
            CompositionLocalProvider(LocalEntityAnchors provides anchors) {
                LazyColumn(Modifier.fillMaxSize(), state, flingBehavior = rememberIosFlingBehavior(), overscrollEffect = overscroll) {
                    item(key = "entity-header") { Column(Modifier.fillMaxWidth()) { header(offset) } }
                    content()
                    item(key = "entity-chrome") { Spacer(Modifier.chromeInset()) }
                }
            }
            if (heroHeader) ScrollEdgeEffect()
            // 0 → 1 as the page title slides under the nav bar (Spotify's threshold), over ~24 pt of scroll.
            val progress = if (!anchors.titleY.isFinite()) min(1f, max(0f, (offset - (if (heroHeader) 220 else 300)) / 40))
            else min(1f, max(0f, (top.value + navHeight.value + 8 - anchors.titleY) / 24))
            NavBar(title, top, navHeight, progress, heroHeader,
                if (heroHeader) (accent?.surface(value = 0.4f) ?: Color(hex = "#3a3a3a")) else tint.mix(with = Color.Black, by = 0.35))
            // Sticky play: shown once the inline button passes under the nav bar.
            if (anchors.playY < top.value + navHeight.value - Metrics.playButton.value / 2 + 4) {
                PlayCircleButton(playing = isPlayingThis && !app.player.paused,
                    modifier = Modifier.align(Alignment.TopEnd).padding(end = Space.gutter).padding(top = top + navHeight - Metrics.playButton / 2).testTag("sticky-play"),
                    action = onPlay)
            }
        }
    }
}

/**
 * Back chevron (in a 32 pt dark circle over full-bleed images, plain over cover headers) and the
 * centred 16/700 title on the tinted bar that fades in on scroll.
 */
@Composable
private fun NavBar(title: String, top: Dp, navHeight: Dp, progress: Float, heroHeader: Boolean, background: Color) {
    val dismiss = LocalDismiss.current
    Box(Modifier.fillMaxWidth().background(background.opacity(progress)).padding(top = top).height(navHeight), contentAlignment = Alignment.Center) {
        Text(title, Modifier.padding(horizontal = 56.dp).alpha(progress), font = Typo.font(16, Typo.Weight.bold), lineLimit = 1)
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.s - 2.dp)) {
            Button({ dismiss() }, Modifier.semantics { contentDescription = "Back" }.testTag("back")) {
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(32.dp).background(Color.Black.opacity(if (heroHeader) 0.4f * (1 - progress) else 0f), CircleShape), contentAlignment = Alignment.Center) {
                        Icon("caret-left", size = 24.dp)
                    }
                }
            }
        }
    }
}

fun Color.mix(with: Color, by: Double): Color {
    val f = by.toFloat()
    return Color(red = red + (with.red - red) * f, green = green + (with.green - green) * f, blue = blue + (with.blue - blue) * f)
}

/** Cover + title + meta + action row: the standard (non-artist) entity header. */
object EntityHeader {
    /** Spotify: the cover is ~2/3 of the screen width (260 pt at 390). */
    val coverSize: Dp
        @Composable get() = (LocalConfiguration.current.screenWidthDp * 2f / 3f).roundToInt().dp
}

@Composable
fun EntityHeader(
    offset: Float,
    cover: @Composable () -> Unit,
    title: String,
    owner: String? = null,
    ownerArt: String? = null,
    /** A badge in place of owner art (Made for you: our mark). */
    ownerBadge: (@Composable () -> Unit)? = null,
    meta: String,
    description: String? = null,
    actions: @Composable () -> Unit,
    playing: Boolean,
    onShuffle: () -> Unit,
    shuffleOn: Boolean = false,
    onPlay: () -> Unit,
    /** Above the cover, under the nav bar (a playlist's Find in playlist / Sort bar). */
    accessory: (@Composable () -> Unit)? = null,
) {
    // On scroll the cover shrinks to ~60 % and fades, centred, drifting up a little.
    val shrink = max(0.6f, min(1f, 1 - offset / 400))
    val side = EntityHeader.coverSize
    var lastAccessory by remember { mutableStateOf(accessory) }
    if (accessory != null) lastAccessory = accessory
    val coverTop by animateDpAsState(if (accessory == null) 60.dp else Space.l, Motion.quick(), label = "coverTop")
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(bottom = Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        AnimatedVisibility(accessory != null, enter = fadeIn(Motion.quick()) + expandVertically(Motion.quick()),
            exit = fadeOut(Motion.quick()) + shrinkVertically(Motion.quick())) {
            Box(Modifier.padding(top = 104.dp)) { lastAccessory?.invoke() }
        }
        Box(Modifier.fillMaxWidth().padding(top = coverTop).padding(bottom = Space.s), contentAlignment = Alignment.Center) {
            Box(
                Modifier.graphicsLayer {
                    alpha = min(1f, max(0f, 1.4f - offset / 220))
                    scaleX = shrink; scaleY = shrink
                    transformOrigin = TransformOrigin(0.5f, 1f)
                }.size(side),
                // `.frame(width: side, height: side)`: a cover with its own size (the 240 pt episode tiles) keeps it, centred.
                contentAlignment = Alignment.Center,
            ) {
                // The shadow is cast by the cover itself (its own size), and by a glyph drawn on it.
                Box(Modifier.shadow(Color.Black.opacity(0.5), radius = 20.dp, y = 8.dp, shape = RoundedRectangle(Radius.s))) {
                    CompositionLocalProvider(LocalLeafShadow provides LeafShadow(Color.Black.opacity(0.5), radius = 20.dp, y = 8.dp)) { cover() }
                }
            }
        }
        Text(title, Modifier.titleAnchor().semantics { heading() }, font = Typo.pageTitle, lineLimit = 2)
        if (!description.isNullOrEmpty()) {
            Text(description, font = Typo.meta, color = Palette.subdued, lineLimit = 2)
        }
        if (owner != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                if (ownerBadge != null) ownerBadge() else if (ownerArt != null) ArtImage(ownerArt, Modifier.size(24.dp), px = 72, circle = true)
                Text(owner, font = Typo.metaBold)
            }
        }
        Text(meta, font = Typo.meta, color = Palette.subdued)
        // Action row: 56 pt, 24 pt icons on a 48 pt pitch; shuffle, 20 pt, then the 48 pt play button.
        ForegroundStyle(Palette.subdued) {
            Row(Modifier.height(56.dp), horizontalArrangement = Arrangement.spacedBy(Space.l + 4.dp), verticalAlignment = Alignment.CenterVertically) {
                actions()
                Spacer(Modifier.weight(1f))
                Button(onShuffle, Modifier.semantics { contentDescription = "Shuffle play" }) {
                    Icon("shuffle", size = 24.dp, tint = if (shuffleOn) Palette.accent else Palette.subdued)
                    if (shuffleOn) Box(Modifier.align(Alignment.BottomCenter).offset(y = 8.dp).size(4.dp).background(Palette.accent, CircleShape))
                }
                PlayCircleButton(playing = playing, modifier = Modifier.playAnchor().testTag("entity-play"), action = onPlay)
            }
        }
    }
}

/**
 * Under the header while a page loads (spinner), or when it could not load (offline / network):
 * a centred 16/700 line, a subdued line and a white "Try again" pill.
 */
@Composable
fun EntityLoadState(failed: Boolean, modifier: Modifier = Modifier, retry: () -> Unit) {
    Column(modifier.fillMaxWidth().padding(top = Space.xxl), verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
        if (failed) {
            Text("Couldn't load this page", font = Typo.font(16, Typo.Weight.bold))
            Text("Check your connection and try again.", font = Typo.font(14), color = Palette.subdued)
            Button(retry, Modifier.padding(top = Space.s).testTag("entity-retry"), style = PressScale()) {
                Box(Modifier.height(40.dp).background(Color.White, Capsule).padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                    Text("Try again", font = Typo.font(14, Typo.Weight.bold), color = Color.Black)
                }
            }
        } else {
            ProgressView(Modifier.testTag("entity-loading"), tint = Palette.subdued)
        }
    }
}

/**
 * An empty list (the desktop's EmptyState): an optional icon, a 24/700 title, a subdued line
 * and an optional white pill.
 */
@Composable
fun EntityEmptyState(title: String, line: String, modifier: Modifier = Modifier, icon: String? = null, action: String? = null, onAction: () -> Unit = {}) {
    Column(modifier.testTag("entity-empty").fillMaxWidth().padding(vertical = 64.dp).padding(horizontal = Space.gutter),
        verticalArrangement = Arrangement.spacedBy(Space.m), horizontalAlignment = Alignment.CenterHorizontally) {
        if (icon != null) Icon(icon, Modifier.padding(bottom = Space.xs), size = 56.dp, tint = Palette.subdued)
        Text(title, font = Typo.font(24, Typo.Weight.bold), textAlign = TextAlign.Center)
        Text(line, font = Typo.font(16), color = Palette.subdued, textAlign = TextAlign.Center)
        if (action != null) {
            Button(onAction, Modifier.padding(top = Space.s).testTag("entity-empty-action"), style = PressScale()) {
                Box(Modifier.height(48.dp).background(Color.White, Capsule).padding(horizontal = 32.dp), contentAlignment = Alignment.Center) {
                    Text(action, font = Typo.button, color = Color.Black)
                }
            }
        }
    }
}

/** `.onChange(of: value) { }`: runs when `value` changes after the first composition. */
@Composable
private fun <T> OnChange(value: T, action: () -> Unit) {
    val run by rememberUpdatedState(action)
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(value) { if (first) first = false else run() }
}

// MARK: playlist

@Composable
fun PlaylistView(id: String) {
    val app = LocalAppModel.current
    var page by remember { mutableStateOf<PlaylistPage?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    // Find in playlist + Sort by (gap #25).
    var sort by remember { mutableStateOf(PlaylistViewSort.custom) }
    var addedAt by remember { mutableStateOf<Map<String, Long>?>(null) }
    var findOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var sortOpen by remember { mutableStateOf(false) }
    val findFocused = rememberFocusState()
    // The "Recommended" footer (gap #4).
    var recs by remember { mutableStateOf(emptyList<Recommendation>()) }
    var recsBatch by remember { mutableIntStateOf(0) }
    var recsLoading by remember { mutableStateOf(false) }
    // Chips, Enhance and paging (I-B2; PlaylistSmarts.swift).
    val smarts = remember { PlaylistSmarts() }

    val isLiked = id == likedPlaylistId
    val isMfy = isMadeForYouId(id)
    val isLocal = id.startsWith("LOCALPLAYLIST:")
    val context = PlayContext(kind = if (isLiked) PlayContext.Kind.liked else PlayContext.Kind.playlist, id = id, title = page?.title ?: "")
    val playingThis = app.player.queue.sourceId == id
    /** Your own playlist (on this phone, or yours on YouTube): it gets the Recommended footer. */
    val isOwn = page?.owned == true && !isLiked && !isMfy

    /** The rows in the chosen order; this is also the order Play and a row tap play in. */
    fun orderedOf(items: List<SongItem>): List<SongItem> = when (sort) {
        PlaylistViewSort.custom -> items
        // Liked Songs comes newest first; elsewhere wait for the added-at times.
        PlaylistViewSort.recentlyAdded -> if (isLiked) items else addedAt?.let { sort.apply(items, addedAt = it) } ?: items
        else -> sort.apply(items)
    }
    val ordered: List<SongItem> = remember(page?.items, sort, addedAt, isLiked) { orderedOf(page?.items ?: emptyList()) }

    /** Enhance and chips: own playlists and Liked Songs (chips: Liked Songs only). */
    val canEnhance = isOwn || isLiked

    // MARK: sort / find

    val defaultSort = if (isLiked) PlaylistViewSort.recentlyAdded else PlaylistViewSort.custom

    /**
     * The order this playlist was last shown in, or what a `playlist?find=&sort=` link asks for
     * (a link's order is not remembered).
     */
    fun restoreSort() {
        sort = PlaylistViewSort.stored(forPlaylistId = id) ?: defaultSort
        val f = app.router.playlistFind
        if (f != null && f.id == id) {
            app.router.playlistFind = null
            f.sort?.let { sort = it }
            f.query?.let { findOpen = true; query = it }
        }
    }

    fun setSort(s: PlaylistViewSort) {
        sort = s
        PlaylistViewSort.store(if (s == defaultSort) null else s, forPlaylistId = id)
        // A playlist you own on YouTube keeps the order there too, so every client shows it.
        if (page?.owned == true && !isLocal && !isLiked && !isMfy) {
            app.scope.launch { tryOrNull { app.core.setPlaylistSort(playlistId = id, sort = s.server) } }
        }
    }

    /**
     * Recently added needs each row's added time: a playlist on this phone has it per entry;
     * YouTube's order is asked of YouTube.
     */
    suspend fun loadAddedAt() {
        if (sort != PlaylistViewSort.recentlyAdded || isLiked || page == null) return
        if (isLocal) {
            val entries = tryOrNull { app.core.playlistEntries(id = id) } ?: emptyList()
            val m = HashMap<String, Long>()
            for (e in entries) m[e.song.videoId] = max(m[e.song.videoId] ?: Long.MIN_VALUE, e.addedAt)
            addedAt = m
        } else {
            val p = tryOrNull { app.core.getPlaylist(id = id, sort = PlaylistViewSort.recentlyAdded.server, desc = false) } ?: return
            val n = p.items.size.toLong()
            val m = HashMap<String, Long>()
            for ((i, s) in p.items.withIndex()) m[s.videoId] = max(m[s.videoId] ?: Long.MIN_VALUE, n - i)
            addedAt = m
        }
    }

    // MARK: recommended

    suspend fun loadRecommendations() {
        if (!isOwn) { recs = emptyList(); return }
        // The page first: recommendations are seeded by its songs.
        while (page == null && !failed) delay(150)
        // An empty playlist still gets suggestions: the core seeds them from your listening.
        if (page == null) { recs = emptyList(); return }
        recsLoading = true
        val got = tryOrNull { app.core.playlistRecommendations(playlistId = id, n = 10, refresh = recsBatch) } ?: emptyList()
        val have = page?.items?.map { it.videoId }?.toSet() ?: emptySet()
        recs = got.filter { !have.contains(it.song.videoId) }
        recsLoading = false
    }

    /** + on a recommendation: add it, and the row leaves the list (Spotify). */
    fun addRecommendation(r: Recommendation) {
        Haptics.impact(Haptics.Style.light)
        recs = recs.filter { it.song.videoId != r.song.videoId }
        app.scope.launch {
            try {
                app.core.addToPlaylist(id = id, songs = listOf(r.song))
                app.showToast("Added to ${page?.title ?: "playlist"}")
            } catch (_: Exception) {
                recs = listOf(r) + recs
                app.showToast("Couldn't add that song. Try again.")
            }
        }
    }

    // The subtitle mixes owner, counts and years ("Playlist • YouTube Music • 50 tracks • 2024"): keep the owner.
    val ownerName: String? = page?.subtitle?.split(" • ")?.firstOrNull { part ->
        val l = part.lowercase()
        listOf("song", "track", "view", "playlist", "episode", "hour", "minute").none { l.contains(it) } && !(l.firstOrNull()?.isDigit() ?: true)
    }

    /**
     * The desktop's meta line: "N songs, about 1 hr 2 min"; a long YouTube playlist still paging
     * in says only its full count (from YouTube's subtitle), as the desktop does.
     */
    val meta: String = run {
        val p = page
        if (p == null || p.items.isEmpty()) return@run " "
        if (smarts.continuation != null) {
            val m = p.subtitle?.let { Regex("([\\d,.]+)\\s*(songs?|tracks?)").find(it) }
            val n = m?.groupValues?.get(1)?.filter { it.isDigit() }?.toIntOrNull()
            if (n != null) return@run String.format(Locale.US, "%,d", n) + " songs"
        }
        CollectionMeta.songs(p.items, approx = true)
    }

    val card = BrowseItem(kind = BrowseKind.playlist, id = id, title = page?.title ?: "", subtitle = page?.subtitle, thumbnail = page?.thumbnail)
    val finding = query.trim(' ').isNotEmpty()
    val all = smarts.queue(ordered, finding = finding)
    val rows = smarts.rows(ordered, query = query)

    /** Play from a row of the shown list (a chip's set, or the list with Enhance's suggestions). */
    fun playQueue(items: List<SongItem>, i: Int) { app.player.play(items, at = i, context = context) }

    fun loadMore() {
        app.scope.launch {
            val p = page ?: return@launch
            page = p.copy(items = smarts.loadMore(app, p.items))
        }
    }

    fun play() {
        // Under a chip the filtered set is its own context: Play starts it rather than pausing.
        if (playingThis && smarts.chip == null) { app.player.togglePause(); return }
        val items = smarts.queue(ordered, finding = query.trim(' ').isNotEmpty())
        if (items.isNotEmpty()) { app.player.play(items, at = app.opener(items), context = context); return }
        // Tapped before the page arrived: load it, then play (never a dead button).
        app.scope.launch {
            val p = tryOrNull { app.core.getPlaylist(id = id) }
            if (p != null && p.items.isNotEmpty()) {
                page = p
                // `ordered`, read again with the new page: the chosen sort applies.
                val rows = orderedOf(p.items)
                app.player.play(rows, at = app.opener(rows), context = context)
            }
        }
    }
    fun shufflePlay() {
        val items = smarts.queue(ordered, finding = query.trim(' ').isNotEmpty())
        if (items.isEmpty()) return
        app.player.play(items, at = items.indices.random(), context = context, shuffle = true)
    }

    val cover: @Composable () -> Unit = {
        val c = page?.cover
        val four = if (page?.owned == true) MosaicCover.covers(page?.items ?: emptyList()) else null
        if (isLiked) LikedCover(size = EntityHeader.coverSize)
        // A picked image (Edit playlist › Change image, `set_playlist_cover`) wins over the collage.
        else if (!c.isNullOrEmpty()) ArtImage(c, Modifier.fillMaxSize(), px = 720, radius = Radius.s)
        else if (four != null) MosaicCover(urls = four)
        else ArtImage(page?.thumbnail, Modifier.fillMaxSize(), px = 720, radius = Radius.s)
    }

    val actionIcons: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.xl), verticalAlignment = Alignment.CenterVertically) {
            if (canEnhance && page != null && query.isEmpty() && smarts.chip == null) {
                EnhancePill(smarts.enhance?.on == true, smarts.enhanceBusy) {
                    app.scope.launch { smarts.toggleEnhance(app, id = id, length = page?.items?.size ?: 0) }
                }
            }
            if (!isLiked && page?.owned != true) {
                val saved = app.inLibrary(BrowseItem(kind = BrowseKind.playlist, id = id, title = ""))
                Button({
                    val on = app.toggleInLibrary(card)
                    Haptics.impact(Haptics.Style.light)
                    app.showToast(if (on) "Added to Your Library" else "Removed from Your Library")
                }, Modifier.semantics { contentDescription = if (saved) "Remove from Your Library" else "Save to Your Library" }) {
                    Icon(if (saved) "check-circle" else "plus-circle", fill = saved, size = 24.dp, tint = if (saved) Palette.accent else Palette.subdued)
                }
            }
            DownloadButton(item = card)
            Button({ app.sheet = SheetSubject.Collection(card) }, Modifier.semantics { contentDescription = "More options" }) {
                Icon("dots-three", size = 24.dp)
            }
        }
    }

    EntityScaffoldLazy(title = page?.title ?: "", artURL = page?.thumbnail, fixedTint = if (isLiked) Palette.likedHeader else null,
        isPlayingThis = playingThis, onPlay = ::play,
        // Spotify: pulling the page down past the top reveals Find in playlist and Sort.
        onPullDown = {
            if (!findOpen && page != null) {
                findOpen = true
                Haptics.impact(Haptics.Style.light)
            }
        },
        header = { off ->
            val owned = isLiked || page?.owned == true
            EntityHeader(offset = off, cover = cover, title = page?.title ?: " ",
                owner = if (isMfy) "Spotless" else if (owned) app.localUser else ownerName, ownerArt = null,
                ownerBadge = if (isMfy) ({ SpotlessMark(size = 24.dp) }) else if (owned) ({ Avatar(size = 24.dp, opensMenu = false) }) else null,
                meta = if (isMfy) "Made for ${app.localUser} • $meta" else meta, description = if (isLiked) null else page?.description,
                actions = actionIcons, playing = playingThis && !app.player.paused,
                onShuffle = { shufflePlay() }, shuffleOn = if (playingThis) app.player.shuffle else app.startsShuffled, onPlay = ::play,
                accessory = if (findOpen) ({ PlaylistFindBar(query = query, onQueryChange = { query = it }, focused = findFocused) { findFocused.value = false; sortOpen = true } }) else null)
        },
    ) {
        if (page?.owned == true && !isLiked && !finding) {
            item(key = "add-to-this-playlist") {
                Button({ app.sheet = SheetSubject.AddSongs(id, page?.title ?: "") }, Modifier.testTag("add-to-this-playlist"), style = PlainButtonStyle) {
                    Row(Modifier.fillMaxWidth().height(Metrics.rowHeight).padding(horizontal = Space.gutter),
                        horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(48.dp).background(Palette.tinted, RoundedRectangle(Radius.xs, continuous = false)), contentAlignment = Alignment.Center) {
                            Icon("plus", size = 24.dp)
                        }
                        Text("Add to this playlist", Modifier.weight(1f), font = Typo.rowTitle)
                    }
                }
            }
        }
        if (isLiked && smarts.chips.chips.isNotEmpty() && page != null) {
            item(key = "smart-chips") { SmartChipsBar(smarts.chips.chips, smarts.chip, { smarts.chip = it }) }
        }
        // Rows fade and move when the list changes under an animation on iOS (the smart chips, Enhance's suggestions).
        items(rows, key = { "row-${it.id}" }) { row ->
            Column(Modifier.animateItem(fadeInSpec = Motion.quick(), placementSpec = Motion.quick(), fadeOutSpec = Motion.quick())) {
                if (row.suggestion) {
                    EnhanceSuggestionRow(song = row.song, onAdd = {
                        app.scope.launch { smarts.keep(app, id = id, song = row.song, liked = isLiked, title = page?.title ?: "playlist") }
                    }, onRemove = {
                        app.scope.launch { smarts.remove(app, id = id, song = row.song) }
                    }, onTap = { playQueue(all, row.index) })
                } else {
                    TrackRow(song = row.song, context = context, onTap = { playQueue(all, row.index) })
                    LaunchedEffect(row.index) { if (smarts.continuation != null && row.index >= all.size - 10) loadMore() }
                }
            }
        }
        if (smarts.loadingMore) item(key = "loading-more") { Box(Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.Center) { ProgressView(tint = Palette.subdued) } }
        if (finding && rows.isEmpty()) item(key = "find-no-match") { FindNoMatch(query = query) }
        if (page == null) item(key = "load-state") { EntityLoadState(failed = failed) { failed = false; attempt += 1 } }
        // The desktop's empty states: Liked Songs points at Search; someone else's says so.
        val p = page
        if (p != null && p.items.isEmpty() && !finding) {
            if (isLiked) {
                item(key = "empty") {
                    EntityEmptyState(icon = "heart", title = "Songs you like will appear here",
                        line = "Save songs by tapping the heart icon.", action = "Find songs") { app.router.select(Tab.search) }
                }
            } else if (!p.owned && !isMfy) {
                item(key = "empty") { EntityEmptyState(title = "This playlist is empty", line = "There's nothing here yet.") }
            }
        }
        if (isOwn && !finding && page != null && (recsLoading || recs.isNotEmpty())) {
            item(key = "recommended") { RecommendedSection(recs = recs, loading = recsLoading, onAdd = ::addRecommendation) { recsBatch += 1 } }
        }
    }

    LaunchedEffect(id, attempt) {
        restoreSort()
        page = app.loadPlaylist(id)
        failed = page == null
        // A long YouTube playlist pages in as you near the end.
        page?.let { p -> if (!isLocal && !isLiked && !isMfy) smarts.loadContinuation(app, id = id, count = p.items.size) }
    }
    LaunchedEffect(id, app.library.likedIds.size) { if (isLiked) smarts.loadChips(app) }
    LaunchedEffect(id, canEnhance) { if (canEnhance) smarts.loadEnhance(app, id = id) }
    LaunchedEffect(id, sort, page?.items?.size ?: -1) { loadAddedAt() }
    LaunchedEffect(id, recsBatch, isOwn) { loadRecommendations() }
    Sheet(isPresented = sortOpen, onDismiss = { sortOpen = false }) {
        PlaylistSortSheet(options = PlaylistViewSort.options(liked = isLiked), selected = sort) { setSort(it) }
    }
    OnChange(app.library.likedIds) {
        if (isLiked) app.scope.launch { page = tryOrNull { app.core.getPlaylist(id = id) } }
    }
    // An own playlist edited anywhere (add, edit, rename): reload its page. One on the YouTube
    // account says so through the core's `touched` stamp.
    val mine = app.library.snapshot.playlists.firstOrNull { it.id == id }
    OnChange(mine) {
        if (mine != null) app.scope.launch { page = tryOrNull { app.core.getPlaylist(id = id) } }
    }
    val touched = app.library.snapshot.lastTouched?.get(id)
    OnChange(touched) {
        if (touched != null && !isLocal && !isLiked) app.scope.launch { page = tryOrNull { app.core.getPlaylist(id = id) } }
    }
}

// MARK: album

@Composable
fun AlbumView(id: String) {
    val app = LocalAppModel.current
    var page by remember { mutableStateOf<AlbumPage?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    val context = PlayContext(kind = PlayContext.Kind.album, id = id, title = page?.title ?: "")
    val playingThis = app.player.queue.sourceId == id
    val card = BrowseItem(kind = BrowseKind.album, id = id, title = page?.title ?: "", subtitle = page?.artist, thumbnail = page?.thumbnail)

    fun play() {
        if (playingThis) { app.player.togglePause(); return }
        val items = page?.items
        if (!items.isNullOrEmpty()) { app.player.play(items, at = app.opener(items), context = context); return }
        // Tapped before the page arrived: load it, then play (never a dead button).
        app.scope.launch {
            val p = tryOrNull { app.core.getAlbum(id = id) }
            if (p != null && p.items.isNotEmpty()) { page = p; app.player.play(p.items, at = app.opener(p.items), context = context) }
        }
    }
    fun shufflePlay() {
        val items = page?.items
        if (items.isNullOrEmpty()) return
        app.player.play(items, at = items.indices.random(), context = context, shuffle = true)
    }

    val actionIcons: @Composable () -> Unit = {
        // Spotify's video-preview thumbnail is skipped (spec): save · download · more.
        Row(horizontalArrangement = Arrangement.spacedBy(Space.xl), verticalAlignment = Alignment.CenterVertically) {
            val saved = app.inLibrary(BrowseItem(kind = BrowseKind.album, id = id, title = ""))
            Button({
                val on = app.toggleInLibrary(card)
                Haptics.impact(Haptics.Style.light)
                app.showToast(if (on) "Added to Your Library" else "Removed from Your Library")
            }, Modifier.semantics { contentDescription = if (saved) "Remove from Your Library" else "Save to Your Library" }) {
                Icon(if (saved) "check-circle" else "plus-circle", fill = saved, size = 24.dp, tint = if (saved) Palette.accent else Palette.subdued)
            }
            DownloadButton(item = card)
            Button({ app.sheet = SheetSubject.Collection(card) }, Modifier.semantics { contentDescription = "More options" }) {
                Icon("dots-three", size = 24.dp)
            }
        }
    }

    val items = page?.items ?: emptyList()
    EntityScaffoldLazy(title = page?.title ?: "", artURL = page?.thumbnail, isPlayingThis = playingThis, onPlay = ::play,
        header = { off ->
            EntityHeader(offset = off, cover = { ArtImage(page?.thumbnail, Modifier.fillMaxSize(), px = 720, radius = Radius.s) },
                title = page?.title ?: " ", owner = page?.artist, ownerArt = page?.artistThumbnail,
                meta = page?.subtitle ?: " ",
                actions = actionIcons, playing = playingThis && !app.player.paused,
                onShuffle = ::shufflePlay, shuffleOn = if (playingThis) app.player.shuffle else app.startsShuffled, onPlay = ::play)
        },
    ) {
        itemsIndexed(items) { i, s ->
            TrackRow(song = s, showArt = false, context = context, onTap = { app.player.play(items, at = i, context = context) })
        }
        if (page == null) item { EntityLoadState(failed = failed) { failed = false; attempt += 1 } }
        // Footer: "N songs, 1 hr 2 min" (14 subdued), as under Spotify's album track list.
        page?.secondSubtitle?.let { second ->
            item { Text(second, Modifier.padding(horizontal = Space.gutter).padding(top = Space.l), font = Typo.font(14), color = Palette.subdued) }
        }
        items(page?.sections ?: emptyList(), key = { "section-${it.title}" }) { s ->
            Column(Modifier.padding(top = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                SectionTitle(title = s.title)
                CardShelf(items = s.items)
            }
        }
    }
    LaunchedEffect(id, attempt) { page = app.loadAlbum(id); failed = page == null }
}

// MARK: artist

@Composable
fun ArtistView(id: String) {
    val app = LocalAppModel.current
    var page by remember { mutableStateOf<ArtistPage?>(null) }
    var showAllPopular by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    // Discography (gap #26): the block's chip, and the full page pushed over this one.
    var discoFilter by remember { mutableStateOf(Discography.Filter.popular) }
    var showDiscography by remember { mutableStateOf(false) }
    var discographyStart by remember { mutableStateOf<Discography.Filter?>(null) }
    var disco by remember { mutableStateOf(Discography.empty) }
    /** Releases by others the artist is on (Spotify's "Appears on"; the desktop's `getArtistAppearsOn`). */
    var appearsOn by remember { mutableStateOf(emptyList<BrowseItem>()) }

    val context = PlayContext(kind = PlayContext.Kind.artist, id = id, title = page?.name ?: "")
    val playingThis = app.player.queue.sourceId == id
    val card = BrowseItem(kind = BrowseKind.artist, id = id, title = page?.name ?: "", subtitle = "Artist", thumbnail = page?.thumbnail)

    fun play() {
        val items = page?.topSongs
        if (playingThis) app.player.togglePause() else if (!items.isNullOrEmpty()) app.player.play(items, at = app.opener(items), context = context)
    }
    fun shufflePlay() {
        val items = page?.topSongs
        if (items.isNullOrEmpty()) return
        app.player.play(items, at = items.indices.random(), context = context, shuffle = true)
    }

    /** Hero image that stretches on overscroll, the name on it, then listeners + actions. */
    val hero: @Composable (Float) -> Unit = { offset ->
        val stretch = max(0f, -offset).dp
        val up = max(0f, offset)
        val h = (LocalConfiguration.current.screenWidthDp * 0.82f).roundToInt().dp
        Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
            Box(Modifier.fillMaxWidth().height(h).clipToBounds(), contentAlignment = Alignment.BottomStart) {
                // Overscroll stretches the photo from the top; scrolling moves it at half speed and fades it.
                ArtImage(page?.thumbnail,
                    Modifier.align(Alignment.TopStart).wrapContentHeight(Alignment.Top, unbounded = true)
                        .graphicsLayer { alpha = max(0f, 1 - up / (h.value * 0.9f)) }
                        .offset(y = (up * 0.5f).dp - stretch).fillMaxWidth().height(h + stretch),
                    px = 1080, radius = 0.dp)
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Palette.base.opacity(0.7))))
                Text(page?.name ?: "", Modifier.padding(horizontal = Space.gutter).padding(bottom = Space.m).titleAnchor().semantics { heading() },
                    font = Typo.font(48, Typo.Weight.extraBold), lineLimit = 2, minimumScaleFactor = 32f / 48)
            }
            Text(page?.monthlyListeners?.replace("audience", "listeners") ?: " ", Modifier.padding(horizontal = Space.gutter), font = Typo.meta, color = Palette.subdued)
            // Follow outline pill (32 pt, 14/700, white 70 % border) · `…` · shuffle · play.
            Row(Modifier.padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.l + 4.dp), verticalAlignment = Alignment.CenterVertically) {
                val following = app.inLibrary(BrowseItem(kind = BrowseKind.artist, id = id, title = ""))
                Button({
                    app.toggleInLibrary(card)
                    Haptics.impact(Haptics.Style.light)
                }, Modifier.testTag("artist-follow")) {
                    Box(Modifier.height(32.dp).stroke(1.dp, if (following) Palette.text else Palette.muted, Capsule).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                        Text(if (following) "Following" else "Follow", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                    }
                }
                Button({ app.sheet = SheetSubject.Collection(card) }, Modifier.semantics { contentDescription = "More options" }) {
                    Icon("dots-three", size = 24.dp, tint = Palette.subdued)
                }
                Spacer(Modifier.weight(1f))
                Button({ shufflePlay() }, Modifier.semantics { contentDescription = "Shuffle play" }) { Icon("shuffle", size = 24.dp, tint = Palette.subdued) }
                PlayCircleButton(playing = playingThis && !app.player.paused, modifier = Modifier.playAnchor().testTag("entity-play"), action = ::play)
            }
        }
    }

    // `.navigationDestination(isPresented: $showDiscography)`: the full discography pushed over this page.
    val dismiss = LocalDismiss.current
    NavigationStack(path = if (showDiscography) listOf(Unit) else emptyList(), onPop = { showDiscography = false }, root = {
        CompositionLocalProvider(LocalDismiss provides dismiss) {
            val top = page?.topSongs ?: emptyList()
            EntityScaffold(title = page?.name ?: "", artURL = page?.thumbnail, heroHeader = true, isPlayingThis = playingThis, onPlay = ::play,
                header = { off -> hero(off) }) {
                Column(Modifier.fillMaxWidth().animateContentSize(Motion.spring())) {
                    if (page == null) EntityLoadState(failed = failed) { failed = false; attempt += 1 }
                    if (top.isNotEmpty()) Text("Popular", Modifier.padding(horizontal = Space.gutter).padding(top = Space.l).padding(bottom = Space.s), font = Typo.font(22, Typo.Weight.bold))
                    for ((i, s) in top.take(if (showAllPopular) 10 else 5).withIndex()) {
                        TrackRow(song = s, index = i + 1, showPlays = true, context = context, onTap = { app.player.play(top, at = i, context = context) })
                    }
                    if (top.size > 5) {
                        // A plain text button under the five rows (Spotify), not a pill.
                        Button({ showAllPopular = !showAllPopular }, Modifier.padding(horizontal = Space.gutter).height(44.dp)) {
                            Text(if (showAllPopular) "Show less" else "See more", font = Typo.font(14, Typo.Weight.bold), color = Palette.subdued)
                        }
                    }
                    // Spotify's order: Popular, Discography, then the rest (Featuring, Fans also like…).
                    if (disco.filters.isNotEmpty()) {
                        DiscographyBlock(disco = disco, filter = discoFilter, onFilterChange = { discoFilter = it }) {
                            discographyStart = if (discoFilter == Discography.Filter.popular) null else discoFilter
                            showDiscography = true
                        }
                    }
                    for (s in (page?.sections ?: emptyList()).filter { it.kind != "albums" && it.kind != "singles" }) {
                        Column(Modifier.padding(top = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                            SectionTitle(title = s.title)
                            CardShelf(items = s.items)
                        }
                    }
                    if (appearsOn.isNotEmpty()) {
                        Column(Modifier.padding(top = Space.xl).testTag("artist-appears-on"), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                            SectionTitle(title = "Appears on")
                            CardShelf(items = appearsOn)
                        }
                    }
                    page?.description?.let { d ->
                        Column(Modifier.padding(horizontal = Space.gutter).padding(top = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                            Text("About", font = Typo.sectionTitle)
                            Column(Modifier.fillMaxWidth().clip(RoundedRectangle(Radius.l)).background(Palette.highlight), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                                ArtImage(page?.thumbnail, Modifier.fillMaxWidth().height(180.dp), px = 1080, radius = 0.dp)
                                Text(page?.monthlyListeners?.replace("audience", "listeners") ?: "", Modifier.padding(horizontal = Space.l), font = Typo.metaBold)
                                Text(d, Modifier.padding(horizontal = Space.l).padding(bottom = Space.l), font = Typo.font(14), color = Palette.subdued, lineLimit = 4)
                            }
                        }
                    }
                }
            }
        }
    }) { DiscographyView(artistId = id, initial = discographyStart) }

    LaunchedEffect(id, attempt) {
        page = tryOrNull { app.core.getArtist(id = id) }
        failed = page == null
        disco = page?.let { Discography.of(it) } ?: Discography.empty
        // Not the artist's own releases, which the shelves above already show.
        val p = page
        val songs = p?.topSongsId
        if (p != null && songs != null) {
            tryOrNull { app.core.getArtistAppearsOn(id = id, songsId = songs) }?.let { got ->
                val own = p.sections.flatMap { s -> s.items.map { it.id } }.toSet()
                appearsOn = got.filter { !own.contains(it.id) }
            }
        }
    }
    // `spotless://discography/<id>`: this page, then the full discography over it.
    val request: DiscographyRequest? = app.router.discography
    LaunchedEffect(request) {
        val r = request ?: return@LaunchedEffect
        if (r.artistId != id) return@LaunchedEffect
        discographyStart = r.filter
        // Clearing the request re-keys this effect: the push is carried by the app's scope.
        app.scope.launch { delay(400); showDiscography = true }
        app.router.discography = null
    }
}

/**
 * Spotify's cover for your own playlist: the first four different album covers in a 2×2 grid
 * (one cover until there are four).
 */
object MosaicCover {
    fun covers(items: List<SongItem>): List<String>? {
        val seen = HashSet<String>(); val out = ArrayList<String>()
        for (s in items) {
            val t = s.thumbnail
            if (t.isNullOrEmpty()) continue
            val key = s.albumId ?: t
            if (seen.add(key)) out.add(t)
            if (out.size == 4) return out
        }
        return null
    }
}

@Composable
fun MosaicCover(urls: List<String>, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.aspectRatio(1f).clip(RoundedRectangle(Radius.s))) {
        val half = maxWidth / 2
        Column {
            for (r in 0 until 2) {
                Row {
                    for (c in 0 until 2) ArtImage(urls[r * 2 + c], Modifier.size(half), px = 360, radius = 0.dp)
                }
            }
        }
    }
}
