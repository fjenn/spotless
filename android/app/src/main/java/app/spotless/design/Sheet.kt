// SwiftUI's `.sheet` for Compose, with the look the iPhone app has on iOS 26: a floating panel
// (8 pt from the sides and the bottom, 36 pt continuous corners) at partial detents, an
// edge-attached card at `.large`, the grabber, the dimmed page behind, and UIKit's drag: the sheet
// follows the finger, rubber-bands past its largest detent, settles on the nearest detent by
// position and velocity, and is flicked or dragged down to dismiss. A scroll view inside hands the
// drag to the sheet when it is at its top.
//
// Sheets live in the `OverlayHost` (set up by `SpotlessTheme`), above the whole app, not in a
// separate window: so they can blur the app (`LocalOverlayBackdrop`) and stack.
package app.spotless.design

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

// MARK: overlay host

internal class OverlayEntry {
    var content: @Composable () -> Unit by mutableStateOf({})
    var locals: CompositionLocalContext? = null
}

@Stable
class OverlayHostState internal constructor() {
    internal val entries = mutableStateListOf<OverlayEntry>()
    var size by mutableStateOf(IntSize.Zero)
        internal set
}

val LocalOverlayHost = staticCompositionLocalOf<OverlayHostState?> { null }

/** The app's content with its sheets, alerts and menus stacked above it. `SpotlessTheme` sets it up. */
@Composable
fun OverlayHost(content: @Composable () -> Unit) {
    val state = remember { OverlayHostState() }
    val backdrop = rememberBackdrop()
    CompositionLocalProvider(LocalOverlayHost provides state, LocalOverlayBackdrop provides backdrop) {
        // The page stays where it is under a `.large` sheet (iOS 26 dims it, and no longer pushes it back).
        Box(Modifier.fillMaxSize().onSizeChanged { state.size = it }) {
            Box(Modifier.fillMaxSize().backdropSource(backdrop)) { content() }
            for (e in state.entries) {
                key(e) {
                    val locals = e.locals
                    if (locals != null) CompositionLocalProvider(locals) { e.content() } else e.content()
                }
            }
        }
    }
}

/** While this is in the composition, `content` is shown above the whole app (full screen, in the host). */
@Composable
fun Overlay(content: @Composable () -> Unit) {
    val host = LocalOverlayHost.current ?: error("Overlay needs SpotlessTheme { } above it")
    val entry = remember { OverlayEntry() }
    entry.locals = currentCompositionLocalContext
    val latest by rememberUpdatedState(content)
    SideEffect { entry.content = { latest() } }
    DisposableEffect(host) {
        entry.content = { latest() }
        host.entries.add(entry)
        onDispose { host.entries.remove(entry) }
    }
}

// MARK: sheet

/** `PresentationDetent`. */
sealed interface Detent {
    data object Medium : Detent
    data object Large : Detent
    data class Height(val height: Dp) : Detent
    data class Fraction(val fraction: Float) : Detent
    companion object {
        val medium: Detent = Medium
        val large: Detent = Large
        fun height(h: Dp): Detent = Height(h)
        fun fraction(f: Float): Detent = Fraction(f)
    }
}

/** What the `Presentation…` calls inside a sheet's content configure. */
@Stable
class SheetPresentation internal constructor() {
    var detents: List<Detent> by mutableStateOf(listOf(Detent.Large))
    var dragIndicator by mutableStateOf(false)
    var cornerRadius: Dp by mutableStateOf(Radius.glassSheet)
    var background: (@Composable () -> Unit)? by mutableStateOf(null)
    var interactiveDismissDisabled by mutableStateOf(false)
}

val LocalSheetPresentation = staticCompositionLocalOf<SheetPresentation?> { null }

/** `.presentationDetents([.medium, .large])`: call inside the sheet's content. */
@Composable
fun PresentationDetents(vararg detents: Detent) {
    val p = LocalSheetPresentation.current ?: return
    val list = detents.toList()
    SideEffect { if (p.detents != list) p.detents = list }
}
/** `.presentationDragIndicator(.visible)`. */
@Composable
fun PresentationDragIndicator(visible: Boolean = true) {
    val p = LocalSheetPresentation.current ?: return
    SideEffect { p.dragIndicator = visible }
}
/** `.presentationCornerRadius(r)`. */
@Composable
fun PresentationCornerRadius(radius: Dp) {
    val p = LocalSheetPresentation.current ?: return
    SideEffect { p.cornerRadius = radius }
}
/** `.presentationBackground { SheetGlass() }` / `.presentationBackground(Palette.base)`. */
@Composable
fun PresentationBackground(background: @Composable () -> Unit) {
    val p = LocalSheetPresentation.current ?: return
    SideEffect { p.background = background }
}
@Composable
fun PresentationBackground(color: Color) = PresentationBackground { Box(Modifier.fillMaxSize().background(color)) }
/** `.interactiveDismissDisabled()`. */
@Composable
fun InteractiveDismissDisabled(disabled: Boolean = true) {
    val p = LocalSheetPresentation.current ?: return
    SideEffect { p.interactiveDismissDisabled = disabled }
}

/** `.sheet(isPresented:onDismiss:) { content }`. Put it anywhere in the presenting view's body. */
@Composable
fun Sheet(isPresented: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    var mounted by remember { mutableStateOf(false) }
    if (isPresented) mounted = true
    if (!mounted) return
    Overlay { SheetLayer(open = isPresented, onDismiss = onDismiss, onGone = { mounted = false }, content = content) }
}

/** `.sheet(item:onDismiss:) { item in content }`. */
@Composable
fun <T : Any> Sheet(item: T?, onDismiss: () -> Unit, content: @Composable (T) -> Unit) {
    var last by remember { mutableStateOf(item) }
    if (item != null) last = item
    val shown = last
    Sheet(isPresented = item != null, onDismiss = onDismiss) { if (shown != null) content(shown) }
}

/** `.fullScreenCover(isPresented:)`: slides up over everything, no detents, no drag. */
@Composable
fun FullScreenCover(isPresented: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    var mounted by remember { mutableStateOf(false) }
    if (isPresented) mounted = true
    if (!mounted) return
    Overlay {
        val host = LocalOverlayHost.current!!
        val y = remember { Animatable(1f) }
        val dismissNow by rememberUpdatedState(onDismiss)
        LaunchedEffect(isPresented) {
            if (isPresented) y.animateTo(0f, swiftSpring(0.45, 1.0)) else { y.animateTo(1f, swiftSpring(0.4, 1.0)); mounted = false }
        }
        BackHandler(enabled = isPresented) { dismissNow() }
        CompositionLocalProvider(LocalDismiss provides { dismissNow() }) {
            Box(Modifier.fillMaxSize().offset { IntOffset(0, (y.value * host.size.height).roundToInt()) }.background(Palette.base)
                .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) { content() }
        }
    }
}

@Composable
private fun SheetLayer(open: Boolean, onDismiss: () -> Unit, onGone: () -> Unit, content: @Composable () -> Unit) {
    val host = LocalOverlayHost.current!!
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val presentation = remember { SheetPresentation() }
    val dismissNow by rememberUpdatedState(onDismiss)
    val goneNow by rememberUpdatedState(onGone)

    val screenW = host.size.width.toFloat()
    val screenH = host.size.height.toFloat()
    val navInset = WindowInsets.navigationBars.getBottom(density).toFloat()
    val statusInset = WindowInsets.statusBars.getTop(density).toFloat()
    val imeInset = WindowInsets.ime.getBottom(density).toFloat()
    val edge = with(density) { 8.dp.toPx() }
    // `.large` ends at the top safe area (measured on iOS 26: the card starts where the safe area does).
    val largeH = screenH - statusInset
    /** Floating panels are the full-width layout drawn smaller (UIKit does the same), 8 pt in on each side. */
    val floatScale = if (screenW > 0f) (screenW - 2 * edge) / screenW else 1f

    // Heights of the panel's own layout. UIKit adds the bottom safe area under .medium and custom heights.
    fun px(d: Detent): Float = when (d) {
        Detent.Large -> largeH
        // Measured on the iPhone: the floating medium panel's top is at 415 of 874 pt, 1.3 pt under half the screen plus the inset.
        Detent.Medium -> screenH / 2 + navInset - with(density) { 1.3.dp.toPx() }
        is Detent.Height -> with(density) { d.height.toPx() } + navInset
        is Detent.Fraction -> screenH * d.fraction
    }.coerceAtMost(largeH)
    val anchors = presentation.detents.map(::px).distinct().sorted().ifEmpty { listOf(largeH) }
    val anchorsNow by rememberUpdatedState(anchors)
    val minA = anchors.first(); val maxA = anchors.last()

    /** The panel's shown height in px of its own layout: 0 = off screen. */
    val height = remember { Animatable(0f) }
    /** Which detent the sheet rests on (-1: not presented yet). */
    var settled by remember { mutableStateOf(-1) }
    var closing by remember { mutableStateOf(false) }

    fun settleSpec() = swiftSpring<Float>(response = 0.42, dampingFraction = 0.92)

    // Present on the smallest detent (after the content's first pass has declared its detents); dismiss.
    LaunchedEffect(open, screenH > 0f) {
        if (screenH <= 0f) return@LaunchedEffect
        if (!open) {
            closing = true
            height.animateTo(0f, settleSpec())
            goneNow()
        } else if (settled < 0 || closing) {
            // Presented again while it was still going down (an action sheet's row opening the next
            // sheet 450 ms later): finish going down, then come up as the new sheet, as UIKit does.
            if (closing) { height.animateTo(0f, settleSpec()); closing = false }
            withFrameNanos { }
            settled = 0
            height.animateTo(anchorsNow.first(), settleSpec())
        }
    }
    // Detents changed while up (a content-fitted sheet measured itself, the keyboard, a rotation): follow.
    LaunchedEffect(anchors) {
        if (settled >= 0 && !closing) {
            settled = settled.coerceIn(0, anchors.lastIndex)
            height.animateTo(anchors[settled], settleSpec())
        }
    }

    fun close() { if (!closing) { closing = true; dismissNow() } }

    fun dragBy(dy: Float): Float {
        // dy > 0: finger moves down. Past the largest detent the sheet stretches with resistance.
        val cur = height.value
        val raw = cur - dy
        var next = if (raw > maxA) cur - dy * 0.12f else raw
        if (presentation.interactiveDismissDisabled && raw < minA) next = cur - dy * 0.12f
        val to = next.coerceAtLeast(0f)
        scope.launch { height.snapTo(to) }
        return dy
    }

    fun release(velocity: Float) {
        // velocity > 0: downward (px/s). Project where the sheet would coast to (UIKit's deceleration).
        val projected = height.value - velocity * 0.18f
        val candidates = if (presentation.interactiveDismissDisabled) anchors else listOf(0f) + anchors
        var target = candidates.minBy { abs(it - projected) }
        if (target == 0f && height.value > minA * 0.6f && velocity < 900f) target = minA
        if (target == 0f) { close(); return }
        settled = anchors.indexOf(target).coerceAtLeast(0)
        scope.launch { height.animateTo(target, settleSpec(), initialVelocity = -velocity) }
    }

    val connection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                // Dragging up while below the largest detent grows the sheet before the content scrolls.
                return if (available.y < 0f && height.value < anchorsNow.last() - 0.5f) Offset(0f, dragBy(available.y)) else Offset.Zero
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                // The content is at its top and the finger keeps pulling down: the sheet follows.
                return if (available.y > 0f) Offset(0f, dragBy(available.y)) else Offset.Zero
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                if (anchorsNow.any { abs(it - height.value) < 1f }) return Velocity.Zero
                release(available.y)
                return available
            }
        }
    }

    BackHandler(enabled = open) { close() }

    val progress = if (minA > 0f) (height.value / minA).coerceIn(0f, 1f) else 0f
    Box(Modifier.fillMaxSize()) {
        // Attached to the screen edges at .large, floating (8 pt in, drawn smaller) below it.
        val band = with(density) { 80.dp.toPx() }
        val attach = when {
            minA >= largeH - 1f -> 1f
            maxA >= largeH - 1f -> ((height.value - (largeH - band)) / band).coerceIn(0f, 1f)
            else -> 0f
        }
        // The dimmed page behind; a tap on it dismisses.
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = (0.45f + 0.05f * attach) * progress))
            .pointerInput(Unit) { detectTapGestures { if (!presentation.interactiveDismissDisabled) close() } })

        val scale = floatScale + (1f - floatScale) * attach
        val inset = edge * (1f - attach)
        val shownH = height.value.coerceAtLeast(minA)
        // Dragged below the smallest detent (or presenting / dismissing): the panel slides down.
        val push = (minA - height.value).coerceAtLeast(0f) / minA.coerceAtLeast(1f) * (minA * scale + inset)
        val lift = if (attach < 1f) imeInset.coerceAtMost((screenH - shownH * scale - inset - statusInset).coerceAtLeast(0f)) else 0f
        val radius = presentation.cornerRadius
        val shape = if (attach >= 1f) RoundedCornerShape(topStart = radius, topEnd = radius) else ContinuousRoundedRectangle(radius)
        // What the sheet's glass sees of the page: dimmed by the scrim, and nothing of it at `.large`.
        val glassDim = remember { mutableStateOf(0f) }
        val glassDimRead = remember { { glassDim.value } }
        glassDim.value = ((0.45f + 0.55f * attach) * progress).coerceIn(0f, 1f)
        CompositionLocalProvider(LocalSheetPresentation provides presentation, LocalDismiss provides { close() }, LocalMaterialDim provides glassDimRead) {
            Box(
                Modifier.align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(with(density) { shownH.toDp() })
                    // Placement (not a layer translation), so materials inside follow the sheet as it moves.
                    .offset { IntOffset(0, (push - inset - lift).roundToInt()) }
                    .graphicsLayer {
                        scaleX = scale; scaleY = scale
                        transformOrigin = TransformOrigin(0.5f, 1f)
                    }
                    .clip(shape)
                    .nestedScroll(connection)
                    .draggable(rememberDraggableState { dragBy(it) }, Orientation.Vertical, onDragStopped = { release(it) })
            ) {
                val bg = presentation.background
                if (bg != null) Box(Modifier.matchParentSize()) { bg() } else Box(Modifier.matchParentSize().background(Color(0xFF1C1C1E)))
                Box(Modifier.fillMaxSize()) { content() }
                if (presentation.dragIndicator) {
                    Box(Modifier.align(Alignment.TopCenter).padding(top = 6.dp).size(width = 59.dp, height = 4.dp)
                        .clip(Capsule).background(Color(0xFF67676B)))
                }
            }
        }
    }
}
