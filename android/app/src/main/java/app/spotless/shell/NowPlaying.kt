// Now Playing: a full-screen cover that slides up over the shell and follows the finger down to
// dismiss. First page = header, artwork, title + like, scrubber, controls, devices/share/queue.
// Scrolling reveals the lyrics card, About the artist, Credits and Next in queue.
package app.spotless.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import app.spotless.app.AppModel
import app.spotless.app.LocalAppModel
import app.spotless.app.Route
import app.spotless.app.SheetSubject
import app.spotless.app.tryOrNull
import app.spotless.components.Icon
import app.spotless.components.Marquee
import app.spotless.components.PlayCircleButton
import app.spotless.components.PressScale
import app.spotless.components.ShareLinks
import app.spotless.components.ShareSheet
import app.spotless.core.ArtistPage
import app.spotless.core.BrowseItem
import app.spotless.core.BrowseKind
import app.spotless.core.DragSample
import app.spotless.core.PlayContext
import app.spotless.core.PodcastChapter
import app.spotless.core.RepeatMode
import app.spotless.core.SongItem
import app.spotless.core.chapterAt
import app.spotless.core.chapterDetent
import app.spotless.core.chapterSettle
import app.spotless.core.likedPlaylistId
import app.spotless.core.releaseSpeed
import app.spotless.design.ArtImage
import app.spotless.design.stroke
import app.spotless.design.Axis
import app.spotless.design.Backdrop
import app.spotless.design.Button
import app.spotless.design.Color
import app.spotless.design.Capsule
import app.spotless.design.Edge
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.Metrics
import app.spotless.design.Motion
import app.spotless.design.Palette
import app.spotless.design.PlainButtonStyle
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.ScrollView
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.design.artAccent
import app.spotless.design.backdropSource
import app.spotless.design.blocksTouches
import app.spotless.design.dragGesture
import app.spotless.design.easeInOut
import app.spotless.design.easeOut
import app.spotless.design.onTapGesture
import app.spotless.design.opacity
import app.spotless.design.rememberBackdrop
import app.spotless.design.shadow
import app.spotless.design.surface
import app.spotless.design.swiftSpring
import app.spotless.playback.AudioRoute
import app.spotless.playback.VideoStore
import app.spotless.playback.routePickerOverlay
import app.spotless.screens.BookChaptersCard
import app.spotless.screens.ChapterRows
import app.spotless.screens.EpisodeAboutCard
import app.spotless.screens.speedLabel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/// SwiftUI's `EdgeInsets` (the safe area Now Playing draws under).
data class EdgeInsets(val top: Dp = 0.dp, val leading: Dp = 0.dp, val bottom: Dp = 0.dp, val trailing: Dp = 0.dp)

/// How far down Now Playing sits, in px, `away` between 0 (up) and 1 (closed).
/// Reduce Motion: it fades in place instead of sliding up. Closed, it waits below the screen all the
/// same: invisible is not enough, it would take every touch meant for the app under it (animations
/// are off with battery savers and "Remove animations"; spotless-publik issue #8).
internal fun coverOffset(open: Boolean, away: Float, drag: Float, height: Float, reduceMotion: Boolean): Int {
    val d = max(0f, drag)
    return when {
        !reduceMotion -> d + (height - d) * away
        open -> d
        else -> if (away < 1f) 0f else height
    }.roundToInt()
}

@Composable
fun NowPlayingCover() {
    val app = LocalAppModel.current
    val density = LocalDensity.current
    val reduceMotion = Motion.reduce
    /// The dismiss drag, in px.
    val drag = remember { Animatable(0f) }
    val open = app.router.nowPlayingOpen && app.player.hasTrack
    /// 0: up. 1: away (below the screen; faded out with Reduce Motion).
    val away = remember { Animatable(if (open) 0f else 1f) }
    LaunchedEffect(open) {
        away.animateTo(if (open) 0f else 1f, if (reduceMotion) easeInOut(0.2) else swiftSpring(response = 0.42, dampingFraction = 0.9))
    }
    LaunchedEffect(app) { VideoStore.shared.attach(app) }
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.safeDrawing
    val insets = with(density) {
        EdgeInsets(top = safe.getTop(this).toDp(), leading = safe.getLeft(this, direction).toDp(),
                   bottom = safe.getBottom(this).toDp(), trailing = safe.getRight(this, direction).toDp())
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val h = maxHeight
        val hPx = constraints.maxHeight.toFloat()
        // The video full screen (Spotify): tap the video, or turn the phone (`VideoStore`).
        val fullscreen = open && VideoStore.shared.fullscreen
        val landscape = maxWidth > maxHeight
        var wasLandscape by remember { mutableStateOf(landscape) }
        LaunchedEffect(landscape) {
            if (landscape != wasLandscape) { wasLandscape = landscape; VideoStore.shared.rotated(landscape = landscape) }
        }
        Box(
            Modifier.fillMaxSize()
                .offset { IntOffset(0, coverOffset(open = open, away = away.value, drag = drag.value, height = hPx, reduceMotion = reduceMotion)) }
                .drawWithContent { if (away.value < 1f) drawContent() }
                .then(if (reduceMotion) Modifier.alpha(1f - away.value) else Modifier)
                .then(if (app.router.nowPlayingOpen) Modifier.blocksTouches() else Modifier.clearAndSetSemantics {})
        ) {
            if (app.player.hasTrack) {
                NowPlayingView(drag = drag, screenHeight = h, insets = insets, modifier = Modifier.alpha(if (fullscreen) 0f else 1f))
            }
            if (fullscreen) VideoFullscreen()
        }
    }
}

/// `.padding(.horizontal, -x)`: the view is laid out `x` wider on both sides than its place.
internal fun Modifier.outset(horizontal: Dp = 0.dp, top: Dp = 0.dp): Modifier = layout { m, c ->
    val e = horizontal.roundToPx(); val t = top.roundToPx()
    val p = m.measure(c.copy(minWidth = if (c.hasBoundedWidth) c.minWidth + 2 * e else c.minWidth,
                             maxWidth = if (c.hasBoundedWidth) c.maxWidth + 2 * e else c.maxWidth))
    layout((p.width - 2 * e).coerceAtLeast(0), (p.height - t).coerceAtLeast(0)) { p.place(-e, -t) }
}

/// What the dismiss drag knows between its callbacks (never drawn).
private class DismissDrag {
    var atTop = false
    var first = true
    var startedAtTop = false
    var px = 0f
}

@Composable
fun NowPlayingView(drag: Animatable<Float, AnimationVector1D>, screenHeight: Dp, insets: EdgeInsets = EdgeInsets(), modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    val player = app.player
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val accent = artAccent(player.current?.thumbnail ?: player.now?.thumbnail)
    val bg by animateColorAsState(accent?.surface(value = 0.5f, maxSaturation = 0.7f) ?: Color(hex = "#404040"), easeInOut(0.6), label = "np")
    var artist by remember { mutableStateOf<ArtistPage?>(null) }
    val scroll = rememberScrollState()
    val backdrop = rememberBackdrop()
    var cardsTop by remember { mutableStateOf(0f) }
    var viewport by remember { mutableStateOf(0) }

    // Follows the finger while the scroll view is at its top. The drag takes the scroll's movement
    // before the scroll view (and its rubber band) sees it, so the page moves exactly with the finger.
    val dismiss = remember { DismissDrag() }
    val screenPx = with(density) { screenHeight.toPx() }
    val connection = remember(screenPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                if (dismiss.first) {
                    dismiss.first = false
                    dismiss.startedAtTop = dismiss.atTop && available.y > 0
                }
                if (!dismiss.startedAtTop) return Offset.Zero
                val next = max(0f, dismiss.px + available.y)
                val used = next - dismiss.px
                dismiss.px = next
                scope.launch { drag.snapTo(next) }
                return Offset(0f, used)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!dismiss.startedAtTop) return Velocity.Zero
                val moved = dismiss.px
                dismiss.startedAtTop = false
                dismiss.px = 0f
                if (moved <= 0f) return Velocity.Zero
                // Spotify: commits past ~25 % of the height or a downward flick faster than ~800 pt/s.
                val shouldClose = moved > screenPx * 0.25f || available.y > with(density) { 800.dp.toPx() }
                if (shouldClose) {
                    app.router.nowPlayingOpen = false
                    scope.launch { delay(450); drag.snapTo(0f) }
                } else {
                    scope.launch { drag.animateTo(0f, swiftSpring(response = 0.35, dampingFraction = 0.85)) }
                }
                return available
            }
        }
    }

    val lowered by remember { derivedStateOf { drag.value > 0f } }
    Box(
        modifier.fillMaxSize().clip(RoundedRectangle(if (lowered) 40.dp else 0.dp)).background(Color(hex = "#121212")).testTag("now-playing")
    ) {
        Box(
            Modifier.fillMaxSize().backdropSource(backdrop)
                .background(Brush.verticalGradient(0f to bg, 0.45f to bg.opacity(0.85), 1f to Color(hex = "#121212")))
                .onGloballyPositioned { viewport = it.size.height }
        ) {
            ScrollView(
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            dismiss.atTop = scroll.value <= 1
                            dismiss.first = true
                        }
                    }
                    .nestedScroll(connection),
                state = scroll, edgeVeil = false,
            ) {
                Column(Modifier.fillMaxWidth().padding(bottom = 40.dp + insets.bottom), verticalArrangement = Arrangement.spacedBy(Space.l)) {
                    MainPage(safeTop = insets.top, height = screenHeight - insets.bottom)
                    // stream: pod-fixes — an episode has no lyrics: its chapters and description.
                    // stream: audiobooks — a book chapter also shows the book's chapter list.
                    Column(Modifier.fillMaxWidth().onGloballyPositioned { cardsTop = it.positionInParent().y },
                           verticalArrangement = Arrangement.spacedBy(Space.l)) {
                        if (player.showsLyrics) LyricsCard(accent = accent) else { ChaptersCard(); BookChaptersCard(); EpisodeAboutCard() }
                    }
                    artist?.let { AboutArtistCard(artist = it) }
                    CreditsCard()
                    NextInQueueCard()
                }
            }
            // iOS 26's scroll edge effect: the cards scrolled under the status bar are veiled there.
            Box(Modifier.fillMaxWidth().height(insets.top)
                .graphicsLayer { alpha = (scroll.value / 24.dp.toPx()).coerceIn(0f, 1f) }
                .background(Brush.verticalGradient(0f to bg.opacity(0.85), 0.5f to bg.opacity(0.7), 1f to bg.opacity(0.0))))
        }
        AnimatedVisibility(app.router.lyricsOpen && player.showsLyrics, enter = Motion.slideIn(Edge.bottom), exit = Motion.slideOut(Edge.bottom)) {
            LyricsFullView(accent = accent, insets = insets)
        }
        AnimatedVisibility(app.router.queueOpen, enter = Motion.slideIn(Edge.bottom), exit = Motion.slideOut(Edge.bottom)) {
            QueueView(insets = insets, backdrop = backdrop)
        }
    }

    val showCards = app.router.npShowCards
    var shownCards by remember { mutableStateOf(showCards) }
    LaunchedEffect(showCards) {
        if (showCards == shownCards) return@LaunchedEffect
        shownCards = showCards
        // `proxy.scrollTo("cards", anchor: UnitPoint(x: 0.5, y: 0.12))`
        scroll.animateScrollTo((cardsTop - viewport * 0.12f).roundToInt().coerceAtLeast(0), easeInOut(0.35))
    }
    val episodeId = if (player.current?.isEpisode == true) player.current?.videoId else null
    LaunchedEffect(episodeId) {
        // stream: chapters — beside playback, never before it.
        val s = player.current ?: return@LaunchedEffect
        if (s.isEpisode != true) return@LaunchedEffect
        app.podcasts.loadChapters(s.videoId, duration = player.duration)
    }
    val artistId = player.now?.artistId ?: player.current?.artistId
    LaunchedEffect(artistId) {
        if (artistId == null) { artist = null; return@LaunchedEffect }
        artist = tryOrNull { app.core.getArtist(id = artistId) }
    }
}

// MARK: first page

@Composable
private fun MainPage(safeTop: Dp, height: Dp) {
    val app = LocalAppModel.current
    val player = app.player
    val scope = rememberCoroutineScope()
    /// Small dark pill over the controls ("Smart Shuffle is on").
    var pill by remember { mutableStateOf<String?>(null) }
    var lastPill by remember { mutableStateOf("") }
    var pillTask by remember { mutableStateOf<Job?>(null) }
    fun showPill(text: String) {
        pill = text; lastPill = text
        pillTask?.cancel()
        pillTask = scope.launch {
            delay(2_000)
            pill = null
        }
    }

    val song = player.current
    Column(Modifier.fillMaxWidth().height(height).padding(top = safeTop).padding(horizontal = Space.xl), horizontalAlignment = Alignment.CenterHorizontally) {
        Header()
        Spacer(Modifier.weight(1f).heightIn(min = Space.l))
        // A music video / video podcast replaces the cover; the pill switches between them (stream
        // ios-video). Either one swipes to the neighbour; a tap on the video shows its controls.
        NPArtwork(fallback = song?.thumbnail ?: player.now?.thumbnail, video = VideoStore.shared.showsVideo)
        if (VideoStore.shared.canSwitch) {
            NPVideoSwitch(Modifier.padding(top = Space.l))
        }
        Spacer(Modifier.weight(1f).heightIn(min = Space.xl))
        TitleRow(song)
        Scrubber(Modifier.padding(top = 2.dp))
        Box(Modifier.padding(top = Space.s).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            if (player.current?.isEpisode == true) EpisodeControls() else MusicControls(::showPill)
            androidx.compose.animation.AnimatedVisibility(pill != null, Modifier.offset(y = (-40).dp),
                enter = fadeIn(Motion.quick()) + scaleIn(Motion.quick(), initialScale = 0.9f),
                exit = fadeOut(Motion.quick()) + scaleOut(Motion.quick(), targetScale = 0.9f)) {
                Box(Modifier.height(30.dp).background(Color(hex = "#2a2a2a"), Capsule).padding(horizontal = 12.dp).testTag("np-pill"), contentAlignment = Alignment.Center) {
                    Text(lastPill, font = Typo.font(13, Typo.Weight.semibold), color = Palette.text)
                }
            }
        }
        BottomRow(Modifier.padding(top = Space.xs))
        Spacer(Modifier.weight(1f).heightIn(min = Space.l))
    }
}

@Composable
private fun Header() {
    val app = LocalAppModel.current
    val player = app.player
    Row(Modifier.outset(horizontal = 10.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Button({ app.router.nowPlayingOpen = false }, Modifier.testTag("np-close").semantics { contentDescription = "Close Now Playing" }) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("caret-down", size = 24.dp, tint = Palette.text) }
        }
        // Context kicker 11/400 +1 tracking white 70 %, context name 13/700; tap opens the context page.
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Button({ openContext(app) }, Modifier.testTag("np-context"), style = PlainButtonStyle) {
                Column(verticalArrangement = Arrangement.spacedBy(1.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(contextLabel(app), font = Typo.font(11), color = Palette.text.opacity(0.7), lineLimit = 1, tracking = 1f)
                    Text(player.queue.sourceName ?: player.now?.album ?: "", font = Typo.font(13, Typo.Weight.bold), color = Palette.text, lineLimit = 1)
                }
            }
        }
        Button({
            Haptics.impact(Haptics.Style.medium)
            player.current?.let { app.sheet = SheetSubject.Track(it, context = null) }
        }, Modifier.semantics { contentDescription = "More options" }) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("dots-three", size = 24.dp, tint = Palette.text) }
        }
    }
}

/// The page the queue plays from: Now Playing closes and the page pushes (Spotify).
private fun openContext(app: AppModel) {
    val player = app.player
    val id = player.queue.sourceId ?: return
    if (player.current?.isEpisode == true) return
    val route: Route = when {
        id == likedPlaylistId -> Route.Liked
        id.startsWith("MPRE") -> Route.Album(id)
        id.startsWith("UC") -> Route.Artist(id)
        id.startsWith("VL") || id.startsWith("LOCALPLAYLIST") || id.startsWith("RD") || id.startsWith("MFY") -> Route.Playlist(id)
        else -> return
    }
    app.router.nowPlayingOpen = false
    app.router.push(route)
}

private fun openArtist(app: AppModel, song: SongItem?) {
    val a = song?.artistId ?: song?.artistRuns?.firstOrNull { it.id != null }?.id ?: app.player.now?.artistId ?: return
    app.router.nowPlayingOpen = false
    app.router.push(Route.Artist(a))
}

internal fun contextLabel(app: AppModel): String {
    val player = app.player
    if (player.contextKind == PlayContext.Kind.audiobook && player.current?.isEpisode == true) return "PLAYING FROM AUDIOBOOK"
    if (player.current?.isEpisode == true) return "PLAYING FROM PODCAST"
    // A single pick has no context: from search it names the query, anything else (a Home
    // card, a link) just says what is playing.
    val id = player.queue.sourceId ?: return if (player.queue.sourceName == null) "NOW PLAYING" else "PLAYING FROM SEARCH"
    if (id == likedPlaylistId || id.startsWith("VL") || id.startsWith("LOCALPLAYLIST")) return "PLAYING FROM PLAYLIST"
    if (id.startsWith("MPRE")) return "PLAYING FROM ALBUM"
    if (id.startsWith("UC")) return "PLAYING FROM ARTIST"
    return "PLAYING FROM PLAYLIST"
}

/// stream: chapters. The chapter playing in this episode, if it has chapters.
private fun currentChapter(app: AppModel, song: SongItem?): PodcastChapter? {
    val s = song ?: return null
    if (s.isEpisode != true) return null
    val list = app.podcasts.chapters[s.videoId] ?: return null
    return list.getOrNull(chapterAt(list, app.player.position))
}

@Composable
private fun TitleRow(song: SongItem?) {
    val app = LocalAppModel.current
    val player = app.player
    val scope = rememberCoroutineScope()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.Start) {
            Marquee(song?.title ?: player.now?.title ?: "", font = Typo.npTitle, modifier = Modifier.testTag("np-title"))
            Text(song?.artists ?: player.now?.artists ?: "",
                Modifier.onTapGesture { if (song?.isEpisode != true) openArtist(app, song) }.testTag("np-artist"),
                font = Typo.npArtist, color = Palette.text.opacity(0.7), lineLimit = 1)
            currentChapter(app, song)?.let { c ->
                // A tap opens the Chapters sheet (Spotify).
                Text(c.title, Modifier.onTapGesture { app.sheet = SheetSubject.Chapters }.testTag("np-chapter"),
                    font = Typo.npArtist, color = Palette.text, lineLimit = 1)
            }
        }
        if (song != null && song.isEpisode == true) {
            // Episodes: + saves to Your Episodes (not Liked Songs).
            val saved = app.podcasts.saved.any { it.id == song.videoId }
            Button({
                scope.launch {
                    val e = tryOrNull { app.core.podcastEpisode(id = song.videoId) } ?: return@launch
                    val on = app.podcasts.toggleSaved(e)
                    Haptics.impact(Haptics.Style.light)
                    app.showToast(if (on) "Added to Your Episodes" else "Removed from Your Episodes")
                }
            }, Modifier.testTag("np-like").semantics { contentDescription = if (saved) "Remove from Your Episodes" else "Add to Your Episodes" }) {
                Icon(if (saved) "check-circle" else "plus-circle", fill = saved, size = 28.dp, tint = if (saved) Palette.accent else Palette.text)
            }
        } else if (song != null) {
            val liked = app.library.isLiked(song.videoId)
            // (iOS's `.symbolEffect(.bounce)` does nothing here: the Phosphor glyphs are image assets, not symbols.)
            Button({ app.likeButton(song) },
                Modifier.testTag("np-like").semantics { contentDescription = if (liked) "Saved in Liked Songs" else "Add to Liked Songs" }) {
                Icon(if (liked) "check-circle" else "plus-circle", fill = liked, size = 28.dp, tint = if (liked) Palette.accent else Palette.text)
            }
        }
    }
}

private fun smartOn(app: AppModel): Boolean {
    val s = app.settings.smartShuffle
    return s.on && (s.sourceId == null || s.sourceId == app.player.queue.sourceId)
}

/// Spotify's cycle: off → shuffle → Smart Shuffle → off in own playlists / Liked Songs; elsewhere off ↔ shuffle.
private fun cycleShuffle(app: AppModel, showPill: (String) -> Unit) {
    val player = app.player
    val src = player.queue.sourceId ?: ""
    val own = src.startsWith("LOCALPLAYLIST:") || src == likedPlaylistId
    app.router.scope.launch {
        if (smartOn(app)) {
            app.settings.setSmartShuffle(false)
            showPill("Smart Shuffle is off")
        } else if (player.shuffle) {
            if (own && app.settings.setSmartShuffle(true)) showPill("Smart Shuffle is on") else player.toggleShuffle()
        } else {
            player.toggleShuffle()
        }
    }
}

/// Episodes: speed · back 15 · play · forward 15 · sleep timer (Spotify's podcast player).
@Composable
private fun EpisodeControls() {
    val app = LocalAppModel.current
    val player = app.player
    val scope = rememberCoroutineScope()
    val press = PressScale(scale = 0.9f)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Button({ app.sheet = SheetSubject.Speed },
            Modifier.testTag("np-speed").semantics { contentDescription = "Playback speed ${speedLabel(app.settings.speed)}" }, style = press) {
            Box(Modifier.size(width = 44.dp, height = 52.dp), contentAlignment = Alignment.Center) {
                Text(speedLabel(app.settings.speed), font = Typo.font(15, Typo.Weight.bold), color = Palette.text)
            }
        }
        Button({ scope.launch { tryOrNull { app.core.seekRelative(-15.0) } } },
            Modifier.testTag("np-back15").semantics { contentDescription = "Back 15 seconds" }, style = press) { SkipSeconds(forward = false) }
        PlayCircleButton(playing = !player.paused, modifier = Modifier.testTag("np-play"), size = Metrics.npPlayButton, color = Color.White, loading = player.loading) { player.togglePause() }
        Button({ scope.launch { tryOrNull { app.core.seekRelative(15.0) } } },
            Modifier.testTag("np-fwd15").semantics { contentDescription = "Forward 15 seconds" }, style = press) { SkipSeconds(forward = true) }
        Button({ app.sheet = SheetSubject.SleepTimer }, Modifier.semantics { contentDescription = "Sleep timer" }, style = press) {
            ToggleIcon("timer", on = app.settings.sleep.mode != null, size = 26.dp)
        }
    }
}

@Composable
private fun MusicControls(showPill: (String) -> Unit) {
    val app = LocalAppModel.current
    val player = app.player
    val smart = smartOn(app)
    val press = PressScale(scale = 0.9f)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Button({ cycleShuffle(app, showPill) },
            Modifier.testTag("np-shuffle").semantics { contentDescription = if (smart) "Disable Smart Shuffle" else if (player.shuffle) "Enable Smart Shuffle" else "Shuffle" },
            style = press) {
            Box(contentAlignment = Alignment.TopEnd) {
                ToggleIcon("shuffle", on = player.shuffle || smart, size = 24.dp)
                if (smart) Icon("sparkle", Modifier.offset(x = (-6).dp, y = 8.dp), fill = true, size = 11.dp, tint = Palette.accent)
            }
        }
        Button({ player.skipPrevious() }, Modifier.semantics { contentDescription = "Previous" }, style = press) {
            Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) { Icon("skip-back", fill = true, size = 36.dp, tint = Palette.text) }
        }
        PlayCircleButton(playing = !player.paused, modifier = Modifier.testTag("np-play"), size = Metrics.npPlayButton, color = Color.White, loading = player.loading) { player.togglePause() }
        Button({ player.skipNext() }, Modifier.testTag("np-next").semantics { contentDescription = "Next" }, style = press) {
            Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) { Icon("skip-forward", fill = true, size = 36.dp, tint = Palette.text) }
        }
        Button({ player.cycleRepeat() }, Modifier.semantics { contentDescription = "Repeat" }, style = press) {
            ToggleIcon(if (player.repeatMode == RepeatMode.one) "repeat-once" else "repeat", on = player.repeatMode != RepeatMode.off, size = 24.dp)
        }
    }
}

/// Devices (left) · share, queue (right): 20 pt icons in 44 pt hit areas.
@Composable
private fun BottomRow(modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    Row(modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        // Accent glyph plus the device's name in accent while the audio plays elsewhere (Spotify).
        val device = AudioRoute.shared.externalName
        Row(Modifier.routePickerOverlay().widthIn(min = 44.dp).heightIn(min = 44.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(width = 20.dp, height = 44.dp), contentAlignment = Alignment.Center) {
                Icon("devices", size = 20.dp, tint = if (device == null) Palette.text.opacity(0.85) else Palette.accent)
            }
            if (device != null) {
                Text(device, Modifier.testTag("np-device"), font = Typo.font(12, Typo.Weight.bold), color = Palette.accentText, lineLimit = 1)
            }
        }
        Spacer(Modifier.weight(1f).widthIn(min = Space.m))
        Button({ app.player.current?.let { ShareSheet.present(ShareLinks.song(it), app) } },
            Modifier.padding(end = Space.s).testTag("np-share").semantics { contentDescription = "Share" }) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("export", size = 20.dp, tint = Palette.text.opacity(0.85)) }
        }
        Button({ app.router.queueOpen = true }, Modifier.testTag("np-queue").semantics { contentDescription = "Queue" }) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.CenterEnd) { Icon("queue", size = 20.dp, tint = Palette.text.opacity(0.85)) }
        }
    }
}

/// Circular arrow with "15" inside: Spotify's podcast skip glyphs.
@Composable
fun SkipSeconds(forward: Boolean) {
    Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
        Icon(if (forward) "arrow-clockwise" else "arrow-counter-clockwise", size = 36.dp, tint = Palette.text)
        Text("15", Modifier.offset(y = 1.dp), font = Typo.font(10, Typo.Weight.bold), color = Palette.text)
    }
}

/// Toggle glyph with the accent active colour and the 4pt dot underneath.
@Composable
fun ToggleIcon(name: String, on: Boolean, size: Dp = 24.dp) {
    Box(Modifier.size(width = 44.dp, height = 52.dp).offset(y = 4.dp), contentAlignment = Alignment.Center) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(name, size = size, tint = if (on) Palette.accent else Palette.text)
            Box(Modifier.size(4.dp).background(if (on) Palette.accent else Color.Transparent, CircleShape))
        }
    }
}

/// Large square artwork as a carousel (Spotify): the previous and next covers wait just off
/// screen; the strip follows the finger 1:1; letting go past 30 % of the width, or with a flick,
/// slides the neighbour in and plays it. Swiping right plays the **previous track** (never a
/// restart); at either end of the queue it rubber-bands. Next / Previous from elsewhere slide too.
/// With `video`, the current slot is the video (16:9): a tap shows its controls (`NPVideoChrome`),
/// whose expand arrows open full screen (Spotify).
///
/// `fallback`: used when there's no queue item (a podcast resume before the queue loads).
/// `peek`: a drag already this far along (snapshot tests of the neighbour peeking in).
/// `chrome`: the video's controls already up (snapshot tests).
@Composable
fun NPArtwork(fallback: String?, video: Boolean = false, peek: Float = 0f, chrome: Boolean = false, modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    val player = app.player
    val scope = rememberCoroutineScope()
    val reduceMotion = Motion.reduce
    /// Points.
    val dx = remember { Animatable(peek) }
    var axis by remember { mutableStateOf<Axis?>(null) }
    /// Set while a swipe has committed and the core hasn't moved the queue yet.
    var pending by remember { mutableStateOf(false) }
    /// The queue index the strip is centred on; follows the queue, in one step with `dx` after a swipe.
    val shown = remember { Animatable(player.queue.currentIndex.toFloat()) }
    var shownIndex by remember { mutableStateOf(player.queue.currentIndex) }
    var width by remember { mutableStateOf(342f) }
    /// The video's controls are up (a tap on the video; they hide after 3 s or on a second tap).
    var chromeUp by remember { mutableStateOf(chrome) }

    fun expand() {
        chromeUp = false
        VideoStore.shared.enterFullscreen()
    }

    fun rubber(x: Float): Float = 60f * log10(1f + x / 60f) * 1.6f

    /// Slide the neighbour to the centre, then play it; the queue index's change parks the strip.
    fun commit(direction: Int) {
        pending = true
        val far = width + NPArtwork.spacing.value
        scope.launch { dx.animateTo(if (direction > 0) -far else far, easeOut(0.2)) }
        scope.launch {
            delay(120)
            // Previous is the previous track, not a restart (unlike the ⏮ button after 3 s).
            if (direction > 0) player.skipNext() else player.playIndex(player.queue.currentIndex - 1)
            // The core didn't move (error, end of queue): put the cover back.
            delay(1_200)
            if (pending) { pending = false; dx.animateTo(0f, swiftSpring(response = 0.3, dampingFraction = 0.85)) }
        }
    }

    val index = player.queue.currentIndex
    LaunchedEffect(index) {
        if (index == shownIndex) return@LaunchedEffect
        shownIndex = index
        if (pending) {
            // A committed swipe: the neighbour is already centred; re-centre on it in the same
            // frame as dx goes back to 0, so nothing moves.
            pending = false
            shown.snapTo(index.toFloat()); dx.snapTo(0f)
        } else {
            // Next / Previous buttons, the lock screen, the queue: slide the covers across.
            shown.animateTo(index.toFloat(), if (reduceMotion) easeInOut(0.2) else swiftSpring(response = 0.38, dampingFraction = 0.9))
        }
    }
    LaunchedEffect(chromeUp) {
        if (!chromeUp) return@LaunchedEffect
        delay(3_000)
        chromeUp = false
    }
    LaunchedEffect(video) { if (!video) chromeUp = false }

    BoxWithConstraints(
        modifier.fillMaxWidth().aspectRatio(1f)
            .dragGesture(
                minimumDistance = 10f,
                accepts = { abs(it.width) > abs(it.height) },
                onChanged = { v ->
                    if (axis == null) {
                        axis = Axis.horizontal
                        if (chromeUp) chromeUp = false
                    }
                    if (!pending) {
                        var x = v.translation.width
                        // No neighbour that way: rubber-band.
                        if (x > 0 && player.previous == null) x = rubber(x)
                        if (x < 0 && player.next == null) x = -rubber(-x)
                        scope.launch { dx.snapTo(x) }
                    }
                },
                onEnded = { v ->
                    axis = null
                    if (!pending) {
                        when (NPArtwork.decide(translation = v.translation.width, predicted = v.predictedEndTranslation.width,
                                               velocity = v.velocity.width, width = width,
                                               hasPrevious = player.previous != null, hasNext = player.next != null)) {
                            1 -> commit(1)
                            -1 -> commit(-1)
                            else -> scope.launch { dx.animateTo(0f, swiftSpring(response = 0.3, dampingFraction = 0.82)) }
                        }
                    }
                },
            )
            .onTapGesture(enabled = video) { chromeUp = !chromeUp }
            .testTag(if (video) "np-video" else "np-artwork")
            .semantics {
                contentDescription = if (!video) "Album artwork" else if (VideoStore.shared.isEpisode) "Episode video" else "Music video"
                stateDescription = if (video) (if (VideoStore.shared.frameUp) "playing" else "loading") else ""
                customActions = listOf(
                    CustomAccessibilityAction("Full screen") { if (video) expand(); true },
                    CustomAccessibilityAction("Next track") { if (player.next != null) player.skipNext(); true },
                    CustomAccessibilityAction("Previous track") { if (player.previous != null) player.playIndex(player.queue.currentIndex - 1); true },
                )
            }
    ) {
        val w = maxWidth
        LaunchedEffect(w) { width = w.value }
        // The covers around the current one, keyed by queue index so the one sliding to the centre
        // keeps its view (and its loaded image) when it becomes current.
        val cur = shownIndex
        val items = player.queue.items
        val slots: List<Pair<Int, String?>> =
            if (cur in items.indices) (cur - 1..cur + 1).filter { it in items.indices }.map { it to items[it].thumbnail }
            else listOf(cur to fallback)
        val pitch = w + NPArtwork.spacing
        for ((slot, url) in slots) {
            key(slot) {
                Box(
                    Modifier.size(w)
                        .offset { IntOffset(((slot - shown.value) * pitch.value + dx.value).dp.roundToPx(), 0) }
                        .shadow(Color.Black.opacity(0.35), radius = 24.dp, y = 10.dp,
                                shape = if (video && slot == cur) VideoFrameShape else RoundedRectangle(Radius.l))
                        .testTag(if (slot == cur) "np-art-current" else "np-art-${if (slot < cur) "previous" else "next"}")
                ) {
                    if (video && slot == cur) {
                        NPVideoFrame(width = w)
                    } else {
                        ArtImage(if (slot == cur) (url ?: fallback) else url, Modifier.fillMaxSize(), px = 1080, radius = Radius.l)
                    }
                }
            }
        }
        // Over the 16:9 box in the middle of the square slot, following a swipe.
        AnimatedVisibility(video && chromeUp, Modifier.align(Alignment.Center).offset { IntOffset(dx.value.dp.roundToPx(), 0) },
            enter = fadeIn(easeOut(0.2)), exit = fadeOut(easeOut(0.3))) {
            NPVideoChrome(expand = ::expand, modifier = Modifier.size(width = w, height = w * 9f / 16f))
        }
    }
}

object NPArtwork {
    /// Space between neighbouring covers: the screen margins either side, so they rest just off it.
    val spacing: Dp = Space.xl * 2

    /// Spotify's commit rule: past 30 % of the width, or a flick (fast, or heading well past it).
    /// Returns +1 (next), -1 (previous) or 0 (spring back).
    fun decide(translation: Float, predicted: Float, velocity: Float, width: Float, hasPrevious: Boolean, hasNext: Boolean): Int {
        val x = translation; val w = width
        val flick = 500f
        val towardsNext = x < -w * 0.3f || (velocity < -flick && x < -12) || (predicted < -w * 0.7f && x < -12)
        val towardsPrevious = x > w * 0.3f || (velocity > flick && x > 12) || (predicted > w * 0.7f && x > 12)
        if (towardsNext && hasNext) return 1
        if (towardsPrevious && hasPrevious) return -1
        return 0
    }
}

/// Seek bar: 4pt line, white fill, thumb; grows while dragging; elapsed / remaining.
///
/// `trackHeight`: 4 pt on Now Playing; 2 pt for the mini scrubber under full-screen lyrics.
/// `showsChapter`: between the times, always: the chapter playing (the full-screen video).
/// Otherwise only while dragging, where it follows the thumb.
/// `onDrag`: every drag step (the full-screen overlay stays up while you scrub).
@Composable
fun Scrubber(modifier: Modifier = Modifier, compact: Boolean = false, trackHeight: Dp = 4.dp, showsChapter: Boolean = false, onDrag: (() -> Unit)? = null) {
    val app = LocalAppModel.current
    val p = app.player
    var dragValue by remember { mutableStateOf<Double?>(null) }
    /// The chapter under the thumb during a drag: crossing into another one ticks.
    var dragChapter by remember { mutableStateOf<Int?>(null) }
    /// The finger's recent (x, time) during a drag, for its speed at release.
    val samples = remember { ArrayList<DragSample>() }
    /// How the shown position moves to the value: 0 at once, 1 easeOut 0.12 s, 2 the settle spring.
    var motion by remember { mutableStateOf(0) }

    /// The playing episode's chapters.
    val chapters: List<PodcastChapter> = p.current?.takeIf { it.isEpisode == true }?.let { app.podcasts.chapters[it.videoId] } ?: emptyList()
    /// Chapter starts as fractions of the length.
    val marks: List<Double> = if (p.duration > 0) chapters.map { it.startSecs / p.duration }.filter { it > 0 && it < 1 } else emptyList()

    /// A drag at `x` of `w`: the thumb follows the finger, softly held for a few points at each
    /// chapter start (`chapterDetent`); a selection tick marks every start it crosses.
    fun drag(x: Float, w: Float, t: Double) {
        samples.add(DragSample(x.toDouble(), t))
        if (samples.size > 12) samples.subList(0, samples.size - 12).clear()
        val d = p.duration
        val raw = min(1.0, max(0.0, (x / max(w, 1f)).toDouble()))
        // The touch-down grows the bar and moves the thumb under the finger in 0.12 s; every later
        // frame follows the finger as is.
        motion = if (dragValue == null) 1 else 0
        if (!(d > 0) || chapters.isEmpty()) { dragValue = raw; return }
        val secs = chapterDetent(chapters, raw * d, duration = d, width = w.toDouble())
        val i = chapterAt(chapters, secs)
        dragChapter?.let { if (it != i) Haptics.selection() }
        dragChapter = i
        dragValue = secs / d
    }

    /// The finger lifts: a slow release a few points from a chapter start settles onto it
    /// (`chapterSettle`); anything else lands exactly where released.
    fun release(w: Float, t: Double) {
        val v = dragValue
        if (v != null) {
            val d = p.duration
            val speed = releaseSpeed(samples, end = t)
            val secs = chapterSettle(chapters, v * d, duration = d, width = w.toDouble(), speed = speed)
            val settles = secs != v * d
            if (settles && chapterAt(chapters, secs) != dragChapter) Haptics.selection()
            // A settle onto a chapter start is a short spring; anything else eases for 0.12 s.
            motion = if (settles) 2 else 1
            if (d > 0) p.seek(secs)
            dragValue = null
            dragChapter = null
        }
        samples.clear()
    }

    val dragging = dragValue != null
    val value = dragValue ?: p.progress
    // What the bar and the thumb show: the value, gliding at touch-down and at release (`motion`).
    val shown by animateFloatAsState(
        value.toFloat().coerceIn(0f, 1f),
        when (motion) { 1 -> easeOut(0.12); 2 -> swiftSpring(response = 0.25, dampingFraction = 0.8); else -> snap() },
        finishedListener = { motion = 0 }, label = "scrub",
    )
    val ci = chapterAt(chapters, value * p.duration)
    val middle = if ((showsChapter || dragging) && ci in chapters.indices) chapters[ci].title else null
    // Track 4 pt white 30 %, white fill, 12 pt thumb visible at rest (16 while dragging); 32 pt hit area.
    val thumb by animateDpAsState(if (!dragging) (if (trackHeight < 4.dp) 8.dp else 12.dp) else 16.dp, easeOut(0.12), label = "thumb")
    val bar by animateDpAsState(if (!dragging) trackHeight else trackHeight + 2.dp, easeOut(0.12), label = "bar")
    Column(modifier.fillMaxWidth()) {
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(32.dp).testTag("np-scrubber")
                .semantics { contentDescription = "Position"; stateDescription = timecode(value * p.duration) },
            contentAlignment = Alignment.CenterStart,
        ) {
            val w = maxWidth
            Box(
                Modifier.fillMaxSize().dragGesture(
                    minimumDistance = 0f,
                    onChanged = { v -> drag(v.location.x, w.value, v.time); onDrag?.invoke() },
                    onEnded = { v -> release(w.value, v.time) },
                ),
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(Modifier.fillMaxWidth().height(bar).background(Color.White.opacity(0.3), Capsule))
                Box(Modifier.width(w * shown.coerceIn(0f, 1f)).height(bar).background(Color.White, Capsule))
                // stream: chapters — a thin gap at each chapter start splits the bar.
                for (m in marks) {
                    Box(Modifier.offset(x = w * m.toFloat() - 1.dp).size(width = 2.dp, height = trackHeight + 2.dp).background(Color.Black.opacity(0.85)))
                }
                Box(Modifier.offset(x = w * shown.coerceIn(0f, 1f) - thumb / 2).size(thumb)
                    .shadow(Color.Black.opacity(0.4), radius = 2.dp, y = 1.dp, shape = CircleShape).background(Color.White, CircleShape))
            }
        }
        if (!compact) {
            val color = Palette.text.opacity(0.7)
            Row(Modifier.outset(top = 8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(timecode(value * p.duration), font = Typo.time.monospacedDigit(), color = color)
                Spacer(Modifier.weight(1f))
                if (middle != null) {
                    Text(middle, Modifier.testTag("np-scrubber-chapter"), font = Typo.font(12, Typo.Weight.semibold).monospacedDigit(), color = Palette.text, lineLimit = 1)
                    Spacer(Modifier.weight(1f))
                }
                Text("-" + timecode(max(0.0, p.duration - value * p.duration)), font = Typo.time.monospacedDigit(), color = color)
            }
        }
    }
}

fun timecode(s: Double): String {
    val t = floor(s).toInt()
    return if (t >= 3600) String.format(Locale.US, "%d:%02d:%02d", t / 3600, t / 60 % 60, t % 60) else String.format(Locale.US, "%d:%02d", t / 60, t % 60)
}

// MARK: cards under the player

/// `Button("Show all") { }` drawn as an outlined capsule: 14/700, 16 pt sides, 32 pt tall.
@Composable
internal fun OutlinePill(title: String, modifier: Modifier = Modifier, stroke: Color = Palette.muted, action: () -> Unit) {
    Button(action, modifier) {
        Box(Modifier.height(32.dp).stroke(1.dp, stroke, Capsule).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            Text(title, font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
        }
    }
}

/// stream: chapters. The playing chapter and the next two; "Show all" opens the Chapters sheet.
/// Hidden when the episode has no chapters.
@Composable
fun ChaptersCard() {
    val app = LocalAppModel.current
    val p = app.player
    val list = if (p.current?.isEpisode == true) (app.podcasts.chapters[p.current?.videoId ?: ""] ?: emptyList()) else emptyList()
    if (list.isEmpty()) return
    val active = chapterAt(list, p.position)
    val start = max(0, min(active, list.size - 3))
    ForegroundStyle(Palette.text) {
        Column(
            Modifier.padding(horizontal = Space.gutter).fillMaxWidth().background(Palette.elevatedHighlight, RoundedRectangle(Radius.xl)).padding(Space.l).testTag("np-chapters"),
            verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = Alignment.Start,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Chapters", Modifier.weight(1f), font = Typo.font(16, Typo.Weight.bold))
                if (list.size > 3) OutlinePill("Show all", Modifier.testTag("np-chapters-all")) { app.sheet = SheetSubject.Chapters }
            }
            ChapterRows(chapters = list.subList(start, min(list.size, start + 3)), active = active, offset = start) { p.seek(it.startSecs) }
        }
    }
}

@Composable
fun NextInQueueCard() {
    val app = LocalAppModel.current
    val next = app.player.upcoming.take(3)
    if (next.isEmpty()) return
    ForegroundStyle(Palette.text) {
        Column(
            Modifier.padding(horizontal = Space.gutter).fillMaxWidth().background(Palette.elevatedHighlight, RoundedRectangle(Radius.xl)).padding(Space.l),
            verticalArrangement = Arrangement.spacedBy(Space.m), horizontalAlignment = Alignment.Start,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Next in queue", Modifier.weight(1f), font = Typo.font(16, Typo.Weight.bold))
                OutlinePill("Open queue") { app.router.queueOpen = true }
            }
            for (item in next) {
                key(item.index) {
                    Row(Modifier.fillMaxWidth().onTapGesture { app.player.playIndex(item.index) },
                        horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                        ArtImage(item.song.thumbnail, Modifier.size(48.dp), px = 144, radius = Radius.xs)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.Start) {
                            Text(item.song.title, font = Typo.rowTitle, lineLimit = 1)
                            Text(item.song.artists, font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun AboutArtistCard(artist: ArtistPage) {
    val app = LocalAppModel.current
    ForegroundStyle(Palette.text) {
        Column(
            Modifier.padding(horizontal = Space.gutter).fillMaxWidth()
                .onTapGesture {
                    app.router.nowPlayingOpen = false
                    app.router.push(Route.Artist(artist.channelId))
                }
                .clip(RoundedRectangle(Radius.xl)).background(Palette.elevatedHighlight),
            horizontalAlignment = Alignment.Start,
        ) {
            Box(Modifier.fillMaxWidth().height(200.dp)) {
                ArtImage(artist.thumbnail, Modifier.fillMaxSize().clipToBounds(), px = 1080, radius = 0.dp)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.opacity(0.5), 0.5f to Color.Transparent)))
                Text("About the artist", Modifier.padding(Space.l), font = Typo.font(16, Typo.Weight.bold))
            }
            Column(Modifier.fillMaxWidth().padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = Alignment.Start) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.Start) {
                        Text(artist.name ?: "", font = Typo.font(16, Typo.Weight.bold))
                        artist.monthlyListeners?.let { Text(it.replace("audience", "listeners"), font = Typo.meta, color = Palette.subdued) }
                    }
                    val following = app.library.isSaved(artist.channelId)
                    OutlinePill(if (following) "Following" else "Follow", stroke = if (following) Palette.text else Palette.muted) {
                        app.library.toggleSaved(BrowseItem(kind = BrowseKind.artist, id = artist.channelId, title = artist.name ?: "", subtitle = "Artist", thumbnail = artist.thumbnail))
                        Haptics.impact(Haptics.Style.light)
                    }
                }
                artist.description?.let { Text(it, font = Typo.font(14), color = Palette.subdued, lineLimit = 3) }
            }
        }
    }
}
