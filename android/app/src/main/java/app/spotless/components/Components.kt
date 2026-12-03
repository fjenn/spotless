// Shared building blocks: icons, chips, buttons, track rows (swipe right → queue), cards, badges,
// the row swipe, greyed-row reasons and the title marquee.
package app.spotless.components

import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.BlurEffect
import app.spotless.design.LocalLeafShadow
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.animateColorAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.spotless.app.AppModel
import app.spotless.app.Route
import app.spotless.app.SettingsPage
import app.spotless.app.SheetSubject
import app.spotless.core.BrowseKind
import app.spotless.core.PlayContext
import app.spotless.core.SongItem
import app.spotless.design.ArtImage
import app.spotless.design.Button
import app.spotless.design.ButtonStyle
import app.spotless.design.Capsule
import app.spotless.design.Color
import app.spotless.design.ContinuousRoundedRectangle
import app.spotless.design.Haptics
import app.spotless.design.LocalContentColor
import app.spotless.design.Metrics
import app.spotless.design.Motion
import app.spotless.design.Palette
import app.spotless.design.PhosphorGlyph
import app.spotless.design.PlainButtonStyle
import app.spotless.design.ProgressView
import app.spotless.design.Radius
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.design.easeOut
import app.spotless.design.linear
import app.spotless.design.onTapGesture
import app.spotless.design.swiftSpring
import app.spotless.design.textStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Phosphor glyph (`ph-<name>` / `ph-<name>-fill`). `.foregroundStyle(c)` → `tint = c`. */
@Composable
fun Icon(name: String, modifier: Modifier = Modifier, fill: Boolean = false, size: Dp = 24.dp, tint: Color = LocalContentColor.current) {
    if (name.isEmpty()) {
        Box(modifier.size(size))
    } else {
        val cast = LocalLeafShadow.current
        if (cast == null || android.os.Build.VERSION.SDK_INT < 31) {
            PhosphorGlyph("ph-$name${if (fill) "-fill" else ""}", size, modifier, tint)
        } else {
            // The glyph's own shadow (see `LeafShadow`): a blurred copy under it, with room for the blur.
            Box(modifier.size(size), contentAlignment = Alignment.Center) {
                val room = cast.radius * 2
                Box(
                    Modifier.wrapContentSize(unbounded = true).offset(cast.x, cast.y).requiredSize(size + room * 2)
                        .graphicsLayer { val r = cast.radius.toPx() * 1.7f; renderEffect = BlurEffect(r, r, TileMode.Decal) },
                    contentAlignment = Alignment.Center,
                ) { PhosphorGlyph("ph-$name${if (fill) "-fill" else ""}", size, Modifier, cast.color) }
                PhosphorGlyph("ph-$name${if (fill) "-fill" else ""}", size, Modifier, tint)
            }
        }
    }
}

/** Our own library glyph (three spines and a leaning one); Phosphor has no close match. */
@Composable
fun LibraryGlyph(modifier: Modifier = Modifier, filled: Boolean = false, size: Dp = 24.dp, tint: Color = LocalContentColor.current) {
    Canvas(modifier.size(size)) {
        val s = this.size.width / 24
        val w = if (filled) 2.6f else 2f
        for (x in listOf(4f, 9f)) {
            drawRoundRect(tint, Offset(x * s, 3 * s), Size(w * s, 18 * s), CornerRadius(1 * s))
        }
        translate(13.5f * s, 3.6f * s) {
            rotate(-20f, pivot = Offset.Zero) {
                drawRoundRect(tint, Offset.Zero, Size(w * s, 18.5f * s), CornerRadius(1 * s))
            }
        }
    }
}

@Composable
fun Chip(title: String, modifier: Modifier = Modifier, selected: Boolean = false, action: () -> Unit = {}) {
    Button(action, modifier, style = PressScale()) {
        // The callers pick a chip under `withAnimation(Motion.quick)`: fill and label fade.
        val fill by animateColorAsState(if (selected) Palette.accent else Color(hex = "#2a2a2a"), Motion.quick(), label = "chip")
        val ink by animateColorAsState(if (selected) Color.Black else Palette.text, Motion.quick(), label = "chipInk")
        Box(Modifier.height(Metrics.chipHeight).clip(Capsule).background(fill).padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center) {
            Text(title, font = Typo.chip, color = ink, lineLimit = 1)
        }
    }
}

/** Press feedback by scale alone (play buttons keep their colour). */
class ScaleOnly(val scale: Float = 0.96f) : ButtonStyle {
    @Composable override fun body(isPressed: Boolean): Modifier {
        val s by animateFloatAsState(if (isPressed) scale else 1f, easeOut(0.12), label = "press")
        return Modifier.graphicsLayer { scaleX = s; scaleY = s }
    }
}

class PressScale(val scale: Float = 0.96f) : ButtonStyle {
    @Composable override fun body(isPressed: Boolean): Modifier {
        val s by animateFloatAsState(if (isPressed) scale else 1f, easeOut(0.12), label = "press")
        val a by animateFloatAsState(if (isPressed) 0.8f else 1f, easeOut(0.12), label = "pressAlpha")
        return Modifier.graphicsLayer { scaleX = s; scaleY = s; alpha = a }
    }
}

/** The big accent circular play/pause button. */
@Composable
fun PlayCircleButton(
    playing: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = Metrics.playButton,
    color: Color = Palette.accent,
    /** stream: instant: the track is picked and its audio is on the way. */
    loading: Boolean = false,
    action: () -> Unit,
) {
    // Spotify: press scales to 0.96, no colour change.
    Button(action, modifier.semantics { contentDescription = if (loading) "Loading" else if (playing) "Pause" else "Play" }, style = ScaleOnly(0.96f)) {
        Box(Modifier.size(size).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
            if (loading) {
                ProgressView(tint = Color.Black)
            } else {
                Icon(if (playing) "pause" else "play", Modifier.offset(x = if (playing) 0.dp else size * 0.03f), fill = true, size = size * 0.42f, tint = Color.Black)
            }
        }
    }
}

@Composable
fun ExplicitBadge(modifier: Modifier = Modifier) {
    Box(modifier.size(16.dp).clip(RoundedCornerShape(2.dp)).background(Palette.subdued), contentAlignment = Alignment.Center) {
        Text("E", font = Typo.font(10, Typo.Weight.bold), color = Color.Black)
    }
}

/** Animated 4-bar equaliser for the playing row. */
@Composable
fun EqualizerGlyph(animating: Boolean, modifier: Modifier = Modifier) {
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(animating) {
        if (!animating) return@LaunchedEffect
        var last = 0L
        while (true) withFrameNanos { now ->
            // 12 frames a second, as on iOS.
            if (now - last >= 1_000_000_000L / 12) { last = now; t = now / 1e9f }
        }
    }
    val rest = floatArrayOf(0.4f, 0.8f, 0.55f, 0.3f)
    Canvas(modifier.size(width = 14.dp, height = 12.dp)) {
        val bar = 2.2.dp.toPx(); val gap = 1.5.dp.toPx()
        val total = bar * 4 + gap * 3
        val x0 = (size.width - total) / 2
        for (i in 0 until 4) {
            val h = if (animating) 0.3f + 0.7f * abs(sin(t * (3.1f + i * 1.3f) + i)) else rest[i]
            val bh = 12.dp.toPx() * h
            drawRoundRect(Palette.accent, Offset(x0 + i * (bar + gap), size.height - bh), Size(bar, bh), CornerRadius(0.5.dp.toPx()))
        }
    }
}

/** `.padding(.trailing, -x)`: the view takes `x` less room than it draws. */
fun Modifier.trailingOverlap(x: Dp): Modifier = layout { m, c ->
    val p = m.measure(c)
    layout((p.width - x.roundToPx()).coerceAtLeast(0), p.height) { p.place(0, 0) }
}

/**
 * Track row: 48pt art, title (accent when playing), E badge, download arrow, artist, `…`.
 * Swipe right past the threshold adds it to the queue; swipe left likes/unlikes (`RowSwipe`).
 * Rows playback steps over (offline, hidden, explicit filter) are greyed, and a tap says why.
 */
@Composable
fun TrackRow(
    song: SongItem,
    modifier: Modifier = Modifier,
    index: Int? = null,
    showArt: Boolean = true,
    /** Artist "Popular" rows: the play count replaces the artist line, as in Spotify. */
    showPlays: Boolean = false,
    context: PlayContext? = null,
    onTap: () -> Unit,
) {
    val app = LocalAppModel.current
    val isCurrent = app.player.now?.videoId == song.videoId
    val liked = app.library.isLiked(song.videoId)
    /** Why playback steps over this row (null: it plays). */
    val block = app.rowBlock(song)
    // Settings › Show unplayable songs off: rows playback steps over aren't listed at all.
    if (block != null && app.hidesUnplayable) return

    val tap by rememberUpdatedState(onTap)
    RowSwipe(
        liked = liked, queue = { app.queue(listOf(song), from = context?.title) }, like = { app.toggleLike(song) },
        modifier = modifier.height(Metrics.rowHeight).testTag("track-row").semantics {
                stateDescription = if (block != null) "unavailable" else ""
                customActions = listOf(
                    CustomAccessibilityAction("Add to queue") { app.queue(listOf(song), from = context?.title); true },
                    CustomAccessibilityAction("More options") { app.sheet = SheetSubject.Track(song, context = context); true },
                    CustomAccessibilityAction(if (liked) "Remove from Liked Songs" else "Add to Liked Songs") { app.toggleLike(song); true },
                )
            }
            .pointerInput(song.videoId, block) {
                detectTapGestures(
                    onPress = {
                        // stream: firstaudio — the finger is down: start resolving before the tap lands.
                        if (block == null) app.core.hintPlay(song)
                    },
                    onLongPress = {
                        Haptics.impact(Haptics.Style.medium)
                        app.sheet = SheetSubject.Track(song, context = context)
                    },
                    onTap = { if (block != null) app.explain(block, song) else tap() },
                )
            },
    ) {
        Row(
            Modifier.fillMaxWidth().height(Metrics.rowHeight).alpha(if (block != null) 0.4f else 1f)
                .padding(start = Space.gutter, end = Space.gutter - 12.dp),
            horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (index != null) {
                Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                    if (isCurrent) EqualizerGlyph(animating = !app.player.paused) else {
                        Text("$index", font = Typo.font(16), color = Palette.subdued, lineLimit = 1)
                    }
                }
            }
            if (showArt) ArtImage(url = song.thumbnail, modifier = Modifier.size(Metrics.rowArt), px = 144, radius = Radius.xs)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    // The playing row: equaliser before the title (rows with a number show it there instead).
                    if (isCurrent && index == null) EqualizerGlyph(animating = !app.player.paused)
                    Text(song.title, font = Typo.rowTitle, color = if (isCurrent) Palette.accentText else Palette.text, lineLimit = 1)
                }
                // Spotify's subtitle prefixes, in order: E badge, accent downloaded arrow, artists.
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (song.explicit == true) ExplicitBadge()
                    RowDownloadGlyph(videoId = song.videoId)
                    Text(if (showPlays) (song.playCount ?: song.artists) else song.artists, font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
                }
            }
            // Spacer(minLength: 0): the HStack puts its 12 pt on both sides of it, so the title ends 12 pt
            // earlier than a plain weighted column would.
            Spacer(Modifier.width(0.dp))
            // Saved songs carry the accent check at the trailing edge, before `…` (not in Liked Songs itself).
            if (liked && context?.kind != PlayContext.Kind.liked) {
                Icon("check-circle", Modifier.trailingOverlap(6.dp).semantics { contentDescription = "Saved in Liked Songs" }, fill = true, size = 20.dp, tint = Palette.accent)
            }
            Button({ app.sheet = SheetSubject.Track(song, context = context) },
                Modifier.semantics { contentDescription = "More options for ${song.title}" }, style = PlainButtonStyle) {
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("dots-three", size = 20.dp, tint = Palette.subdued) }
            }
        }
    }
}

// MARK: row swipe (gap 23)

/**
 * `.rowSwipe(liked:queue:like:)`: wrap the row. Spotify's song-row swipes: right past about a third
 * of the row adds to the queue, left saves to / removes from Liked Songs. The row follows the
 * finger over an accent strip with the action glyph, which pops once armed (light haptic at the
 * threshold, the action on release). `enabled = false` leaves the view untouched (non-song rows).
 */
@Composable
fun RowSwipe(
    liked: Boolean,
    queue: () -> Unit,
    like: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    background: Color = Palette.base,
    content: @Composable () -> Unit,
) {
    if (!enabled) { Box(modifier) { content() }; return }
    val scope = rememberCoroutineScope()
    val dx = remember { Animatable(0f) }
    var armed by remember { mutableStateOf(false) }
    var rowWidth by remember { mutableIntStateOf(0) }
    var rootX by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val slop = LocalViewConfiguration.current.touchSlop
    /** Commit point: a bit over a third of the row, as in Spotify. */
    val threshold = with(density) { RowSwipe.threshold(rowWidth.toDp().value).dp.toPx() }
    /** 0 at rest, 1 at the threshold: the glyph grows with it. */
    val progress = min(1f, abs(dx.value) / threshold.coerceAtLeast(1f))
    val doQueue by rememberUpdatedState(queue)
    val doLike by rememberUpdatedState(like)

    fun changed(tx: Float) {
        scope.launch { dx.snapTo(RowSwipe.damped(tx, threshold)) }
        val now = abs(tx) >= threshold
        if (now != armed) { armed = now; Haptics.impact(Haptics.Style.light) }
    }
    /** Release: past the threshold runs the action, otherwise (or cancelled) it just springs back. */
    fun ended(cancelled: Boolean) {
        if (armed && !cancelled) { if (dx.value > 0) doQueue() else doLike() }
        armed = false
        scope.launch { dx.animateTo(0f, Motion.spring()) }
    }

    Box(
        modifier.clipToBounds().onSizeChanged { rowWidth = it.width }.onGloballyPositioned { rootX = it.positionInRoot().x }
            // A pan that only begins on a sideways drag: vertical drags go to the scroll view at
            // once, and a drag from the screen's left edge is left to "back".
            .pointerInput(threshold) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (rootX + down.position.x < 24.dp.toPx()) return@awaitEachGesture
                    var tx = 0f; var ty = 0f; var dragging = false
                    while (true) {
                        val e = awaitPointerEvent(if (dragging) PointerEventPass.Initial else PointerEventPass.Main)
                        val c = e.changes.firstOrNull { it.id == down.id }
                        if (c == null || !c.pressed) { if (dragging) ended(cancelled = c == null); break }
                        if (!dragging && c.isConsumed) break
                        val d = c.positionChange()
                        tx += d.x; ty += d.y
                        if (!dragging) {
                            if (abs(tx) > slop || abs(ty) > slop) {
                                if (abs(tx) > abs(ty) * 1.2f) { dragging = true; tx = 0f } else break
                            }
                        }
                        if (dragging) { c.consume(); changed(tx) }
                    }
                }
            },
    ) {
        val x = dx.value
        // Revealed under the row while swiping: queue on the left, like on the right. The strip
        // fills in with the accent and the glyph grows as the drag nears the commit point.
        if (abs(x) > 4f) {
            val glyphScale by animateFloatAsState(if (armed) 1.15f else 0.6f + 0.4f * progress,
                if (armed) swiftSpring(0.25, 0.6) else easeOut(0.01), label = "glyph")
            Box(Modifier.matchParentSize().background(if (armed) Palette.accent else Palette.accent.copy(alpha = 0.25f + 0.35f * progress)),
                contentAlignment = if (x > 0) Alignment.CenterStart else Alignment.CenterEnd) {
                Icon(if (x > 0) "queue" else if (liked) "check-circle" else "plus-circle",
                    Modifier.padding(horizontal = 24.dp).graphicsLayer { scaleX = glyphScale; scaleY = glyphScale },
                    fill = x <= 0 && liked, size = 24.dp, tint = if (armed) Color.Black else Palette.text)
            }
        }
        Box(Modifier.offset { IntOffset(x.roundToInt(), 0) }.background(if (x != 0f) background else Color.Transparent)) { content() }
    }
}

object RowSwipe {
    /** In points. */
    fun threshold(width: Float): Float = max(96f, width * 0.375f)
    /** Past the threshold the row moves at 30 % of the finger (rubber band). */
    fun damped(x: Float, threshold: Float): Float {
        val m = abs(x)
        val d = if (m < threshold) m else threshold + (m - threshold) * 0.3f
        return if (x >= 0) d else -d
    }
}

// MARK: greyed rows say why (gap 29)

/**
 * Why playback steps over a song row. Tapping a greyed row toasts the reason, with a way out
 * where there is one (Unhide, or the Settings page that holds the switch).
 */
enum class RowBlock {
    unavailable, offline, offlineMode, hidden, explicit;

    val message: String
        get() = when (this) {
            unavailable -> "This song isn't available right now"
            offline -> "You're offline. Only downloaded songs play."
            offlineMode -> "Offline mode is on. Only downloaded songs play."
            hidden -> "You hid this song"
            explicit -> "Explicit content is turned off"
        }

    /** The toast's action, if any. */
    val action: String?
        get() = when (this) {
            unavailable, offline -> null
            hidden -> "Unhide"
            offlineMode, explicit -> "Settings"
        }

    /** The Settings page an action opens. */
    val settingsPage: SettingsPage?
        get() = when (this) {
            offlineMode -> SettingsPage.dataSaver
            explicit -> SettingsPage.contentDisplay
            else -> null
        }

    companion object {
        /**
         * The core's order (`polish/explicit.rs`): unavailable, then offline, hidden, explicit; then
         * whatever the queue's `skipReasons` adds.
         */
        fun resolve(unavailable: Boolean, offline: Boolean, offlineMode: Boolean, hidden: Boolean,
                    explicitFilter: Boolean, explicit: Boolean, skipReason: String?): RowBlock? {
            if (unavailable) return RowBlock.unavailable
            if (offline) return if (offlineMode) RowBlock.offlineMode else RowBlock.offline
            if (hidden) return RowBlock.hidden
            if (explicitFilter && explicit) return RowBlock.explicit
            return when (skipReason) {
                null -> null
                "explicit" -> RowBlock.explicit
                "hidden" -> RowBlock.hidden
                "offline" -> if (offlineMode) RowBlock.offlineMode else RowBlock.offline
                else -> RowBlock.unavailable
            }
        }
    }
}

/** Why `song` is greyed here, or null when it plays. */
fun AppModel.rowBlock(song: SongItem): RowBlock? =
    RowBlock.resolve(unavailable = song.unavailable == true,
        offline = downloads.unavailableOffline(song.videoId),
        offlineMode = downloads.snapshot.network.offlineMode,
        hidden = library.isHidden(song.videoId),
        explicitFilter = settings.smart.explicitFilter, explicit = song.explicit == true,
        skipReason = player.queue.skipReasons?.get(song.videoId))

/** A tap on a greyed row: say why (Spotify never leaves it silent), with Unhide or Settings. */
fun AppModel.explain(block: RowBlock, song: SongItem) {
    Haptics.error()
    when (block) {
        RowBlock.hidden -> showToast(block.message, action = block.action) {
            scope.launch {
                try { core.setHidden(song, hidden = false) } catch (_: Exception) {}
                library.refresh()
                player.refresh()
                showToast("Song unhidden")
            }
        }
        RowBlock.offlineMode, RowBlock.explicit -> {
            val page = block.settingsPage
            showToast(block.message, action = block.action) {
                if (page != null) {
                    router.dismissOverlays()
                    router.push(Route.Settings)
                    router.push(Route.SettingsPage(page))
                }
            }
        }
        RowBlock.unavailable, RowBlock.offline -> showToast(block.message)
    }
}

/** A shelf row's shared state: the height of its first card's text block (px; 0 until measured). */
class CardRowState { var textHeight by mutableIntStateOf(0) }
/** Set by a shelf row around each card: (the row, whether this card is the first). */
val LocalCardRow = compositionLocalOf<Pair<CardRowState, Boolean>?> { null }

/** Shelf card: square cover (circle for artists), 1-2 line title, subtitle. */
@Composable
fun MediaCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    thumbnail: String? = null,
    circle: Boolean = false,
    size: Dp = Metrics.card,
    liked: Boolean = false,
) {
    val align = if (circle) Alignment.CenterHorizontally else Alignment.Start
    val textAlign = if (circle) TextAlign.Center else TextAlign.Start
    Column(modifier.width(size), verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = align) {
        if (liked) LikedCover(size = size) else {
            ArtImage(url = thumbnail, modifier = Modifier.size(size), px = 360, radius = Radius.s, circle = circle)
        }
        // In a shelf (a LazyHStack on iOS) the row is as tall as its FIRST card: a later card with more
        // lines keeps its subtitle and gives up title lines ("The Adventures of She…" on one line).
        val row = LocalCardRow.current
        val first = row != null && row.second
        val cap = if (row != null && !first) row.first.textHeight else 0
        Layout(
            content = {
                Text(title, font = Typo.cardTitle, color = Palette.text, lineLimit = if (circle) 1 else 2, textAlign = textAlign)
                if (!subtitle.isNullOrEmpty()) {
                    Text(subtitle, font = Typo.cardSubtitle, color = Palette.subdued, lineLimit = if (circle) 1 else 2, textAlign = textAlign)
                }
            },
            modifier = Modifier.width(size).then(if (first) Modifier.onSizeChanged { row!!.first.textHeight = it.height } else Modifier),
        ) { ms, c ->
            val gap = 2.dp.roundToPx()
            val loose = c.copy(minWidth = 0, minHeight = 0)
            val head: androidx.compose.ui.layout.Placeable
            val sub: androidx.compose.ui.layout.Placeable?
            val subM = ms.getOrNull(1)
            val hN = ms[0].maxIntrinsicHeight(c.maxWidth)
            val sN = subM?.maxIntrinsicHeight(c.maxWidth) ?: 0
            if (cap <= 0 || subM == null || hN + gap + sN <= cap) {
                head = ms[0].measure(if (cap > 0) loose.copy(maxHeight = cap) else loose)
                sub = subM?.measure(loose)
            } else {
                // Too tall for the row: SwiftUI's VStack offers the less flexible text (the shorter one; the
                // title on a tie) half of the room, and the other what is left: "Evaluating the Huberm…"
                // and "The Alcohol 'Problem' P…" get one line each under a one-and-one-line first card.
                // Neither gives up its first line (under a title-only first card they run past the row, as on iOS).
                val room = (cap - gap).coerceAtLeast(0)
                val hLine = ms[0].minIntrinsicHeight(Constraints.Infinity); val sLine = subM.minIntrinsicHeight(Constraints.Infinity)
                if (sN < hN) {
                    sub = subM.measure(loose.copy(maxHeight = minOf(sN, room / 2).coerceAtLeast(sLine)))
                    head = ms[0].measure(loose.copy(maxHeight = (room - sub.height).coerceAtLeast(hLine)))
                } else {
                    head = ms[0].measure(loose.copy(maxHeight = minOf(hN, room / 2).coerceAtLeast(hLine)))
                    sub = subM.measure(loose.copy(maxHeight = (room - head.height).coerceAtLeast(sLine)))
                }
            }
            val h = head.height + (sub?.let { it.height + gap } ?: 0)
            val w = c.maxWidth
            layout(w, h) {
                fun x(p: androidx.compose.ui.layout.Placeable) = if (circle) (w - p.width) / 2 else 0
                head.place(x(head), 0)
                sub?.place(x(sub), head.height + gap)
            }
        }
    }
}

@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier, showAll: Boolean = false) {
    Row(modifier.fillMaxWidth().padding(horizontal = Space.gutter)) {
        Text(title, Modifier.weight(1f).alignByBaseline(), font = Typo.sectionTitle, color = Palette.text, lineLimit = 1)
        if (showAll) Text("Show all", Modifier.padding(start = 8.dp).alignByBaseline(), font = Typo.metaBold, color = Palette.subdued)
    }
}

/** Liked Songs' generated cover (gradient + heart). */
@Composable
fun LikedCover(size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(ContinuousRoundedRectangle(Radius.s)).background(Palette.likedCover), contentAlignment = Alignment.Center) {
        Icon("heart", fill = true, size = size * 0.4f, tint = Color.White)
    }
}

/**
 * Initial-in-a-circle avatar (no account: the local user's initial).
 * Tapping it opens the side menu (What's new, Settings and privacy), as in Spotify.
 */
@Composable
fun Avatar(modifier: Modifier = Modifier, size: Dp = 32.dp, opensMenu: Boolean = true) {
    val app = LocalAppModel.current
    Box(
        modifier.size(size).testTag(if (opensMenu) "avatar" else "avatar-static").semantics { contentDescription = "Profile" }
            .then(if (opensMenu) Modifier.onTapGesture {
                Haptics.impact(Haptics.Style.light)
                // The Shell animates the menu in with Motion.spring.
                app.router.sideMenuOpen = true
            } else Modifier)
    ) {
        Box(Modifier.matchParentSize().clip(CircleShape).background(Color(hex = "#f573a0")), contentAlignment = Alignment.Center) {
            Text(app.localUser.take(1).uppercase(), font = Typo.font(size.value * 0.45f, Typo.Weight.bold), color = Color.Black)
        }
        if (opensMenu && app.settings.whatsNewCount > 0) {
            Box(Modifier.align(Alignment.TopEnd).offset(x = 1.dp, y = (-1).dp).size(size * 0.3f).clip(CircleShape).background(Palette.announcement))
            // The 2 pt ring is stroked on the dot's edge: 1 pt outside it.
            Box(Modifier.align(Alignment.TopEnd).offset(x = 2.dp, y = (-2).dp).size(size * 0.3f + 2.dp).border(2.dp, Palette.base, CircleShape))
        }
    }
}

/** Header "kind" line under an entity title ("Album • 2013"). */
fun kindLabel(k: BrowseKind): String = when (k) {
    BrowseKind.album -> "Album"; BrowseKind.artist -> "Artist"; BrowseKind.playlist -> "Playlist"; BrowseKind.song -> "Song"
    BrowseKind.podcast -> "Podcast"; BrowseKind.episode -> "Episode"; BrowseKind.audiobook -> "Audiobook"
}

// MARK: marquee (gap 30)

/**
 * A one-line title that scrolls when it doesn't fit (Spotify: mini player and Now Playing). It
 * rests ~2 s at the start, glides left at ~30 pt/s until a second copy, a gap behind, takes the
 * first one's place, then rests again; the edges fade while it overflows. Short titles are plain
 * left-aligned text. Reduce Motion: it truncates instead.
 */
@Composable
fun Marquee(
    text: String,
    font: Typo.Font,
    modifier: Modifier = Modifier,
    color: Color = Palette.text,
    /** Stops (and rewinds) the scroll, e.g. while the carousel is being dragged. */
    paused: Boolean = false,
    gap: Dp = 48.dp,
    speed: Float = 30f,
    delay: Double = 2.0,
) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = font.textStyle(color)
    val textWidth = remember(text, style) { measurer.measure(text, style, maxLines = 1, softWrap = false).size.width }
    var boxWidth by remember { mutableIntStateOf(0) }
    val animates = Marquee.scrolls(textWidth.toFloat(), boxWidth.toFloat(), Motion.reduce)
    val offset = remember { Animatable(0f) }
    val gapPx = with(density) { gap.toPx() }

    LaunchedEffect(text, animates && !paused, textWidth + gapPx) {
        offset.snapTo(0f)
        if (!animates || paused || Marquee.atRest) return@LaunchedEffect
        val distance = textWidth + gapPx
        val duration = Marquee.glide(with(density) { textWidth.toDp().value }, gap.value, speed)
        while (true) {
            delay((delay * 1000).toLong())
            offset.animateTo(-distance, linear(duration))
            // The second copy now sits exactly where the first started: jump back unseen.
            offset.snapTo(0f)
        }
    }

    Box(modifier.fillMaxWidth().onSizeChanged { boxWidth = it.width }.semantics { contentDescription = text }) {
        if (animates) {
            Box(
                Modifier.fillMaxWidth().clipToBounds()
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        // Fades the leading edge only while the text is away from its start; the trailing edge always.
                        val lead = 12.dp.toPx(); val trail = 16.dp.toPx()
                        if (offset.value < 0f) {
                            drawRect(Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), 0f, lead), size = Size(lead, size.height), blendMode = BlendMode.DstIn)
                        }
                        drawRect(Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - trail, size.width),
                            topLeft = Offset(size.width - trail, 0f), size = Size(trail, size.height), blendMode = BlendMode.DstIn)
                    }
            ) {
                Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).offset { IntOffset(offset.value.roundToInt(), 0) },
                    horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Text(text, font = font, color = color, lineLimit = 1)
                    Text(text, font = font, color = color, lineLimit = 1)
                }
            }
        } else {
            Text(text, font = font, color = color, lineLimit = 1)
        }
    }
}

object Marquee {
    /** Screenshot tests: keep titles at rest so images are stable (iOS: UIKit animations off). */
    @Volatile var atRest = false
    /** The title is wider than its box (half a point of slack for rounding). */
    fun overflows(text: Float, box: Float): Boolean = box > 0 && text > box + 0.5f
    /** It scrolls only when it overflows and Reduce Motion is off (then it truncates). */
    fun scrolls(text: Float, box: Float, reduceMotion: Boolean): Boolean = overflows(text, box) && !reduceMotion
    /** One glide: the title plus the gap, at `speed` pt/s. Seconds. */
    fun glide(text: Float, gap: Float = 48f, speed: Float = 30f): Double = ((text + gap) / speed).toDouble()
}
