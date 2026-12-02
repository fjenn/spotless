// iOS scrolling for Compose: the rubber-band overscroll (UIScrollView's curve and spring back,
// installed app-wide by `SpotlessTheme`), UIScrollView's deceleration, and the SwiftUI scroll
// containers (`ScrollView`, `LazyVStack`, `LazyHStack`, `.refreshable`).
package app.spotless.design

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.OverscrollFactory
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/** UIScrollView's rubber band: a finger `x` past the edge of a `d`-long viewport shows this offset. */
fun rubberBand(x: Float, d: Float, c: Float = 0.55f): Float {
    if (d <= 0f) return 0f
    val m = abs(x)
    return sign(x) * (1f - 1f / (m * c / d + 1f)) * d
}
private fun rubberBandInverse(y: Float, d: Float, c: Float = 0.55f): Float {
    if (d <= 0f) return 0f
    val m = abs(y).coerceAtMost(d * 0.95f)
    return sign(y) * (d / c) * (1f / (1f - m / d) - 1f)
}

internal object RubberBandOverscrollFactory : OverscrollFactory {
    override fun createOverscrollEffect(): OverscrollEffect = RubberBandOverscroll()
    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = 0x105
}

/** Content follows the finger past the edge with growing resistance, and springs back on release. */
class RubberBandOverscroll : OverscrollEffect {
    /** What is drawn: the content's displacement in px. */
    private val shown = Animatable(Offset.Zero, Offset.VectorConverter)
    /** The finger's raw distance past the edge. */
    private var pull = Offset.Zero
    private var viewport by mutableStateOf(IntSize.Zero)
    /** Read by `.refreshable`. */
    val offset: Offset get() = shown.value

    override val isInProgress: Boolean get() = shown.value != Offset.Zero

    private fun relax(p: Float, d: Float): Pair<Float, Float> {
        if (p == 0f || d == 0f || sign(d) == sign(p)) return p to 0f
        val np = p + d
        return if (sign(np) != sign(p)) 0f to -p else np to d
    }

    override fun applyToScroll(delta: Offset, source: NestedScrollSource, performScroll: (Offset) -> Offset): Offset {
        val w = viewport.width.toFloat(); val h = viewport.height.toFloat()
        if (shown.isRunning || (pull == Offset.Zero && shown.value != Offset.Zero)) {
            // Caught mid spring-back: carry on from where the content is.
            pull = Offset(rubberBandInverse(shown.value.x, w), rubberBandInverse(shown.value.y, h))
        }
        var pre = Offset.Zero
        if (pull != Offset.Zero) {
            val (px, cx) = relax(pull.x, delta.x)
            val (py, cy) = relax(pull.y, delta.y)
            pull = Offset(px, py); pre = Offset(cx, cy)
        }
        val left = delta - pre
        val consumed = performScroll(left)
        val over = left - consumed
        if (source == NestedScrollSource.UserInput && (abs(over.x) > 0.5f || abs(over.y) > 0.5f)) pull += over
        val target = Offset(rubberBand(pull.x, w), rubberBand(pull.y, h))
        if (target != shown.value || shown.isRunning) {
            nodeImpl.launch { shown.snapTo(target) }
        }
        return pre + consumed
    }

    override suspend fun applyToFling(velocity: Velocity, performFling: suspend (Velocity) -> Velocity) {
        if (pull != Offset.Zero || shown.value != Offset.Zero) {
            pull = Offset.Zero
            shown.animateTo(Offset.Zero, spring(dampingRatio = 1f, stiffness = 170f, visibilityThreshold = Offset(0.5f, 0.5f)))
            return
        }
        val left = velocity - performFling(velocity)
        // Momentum that reaches the edge bounces past it and settles back.
        if (abs(left.x) > 50f || abs(left.y) > 50f) {
            pull = Offset.Zero
            shown.animateTo(Offset.Zero, spring(dampingRatio = 1f, stiffness = 120f, visibilityThreshold = Offset(0.5f, 0.5f)),
                initialVelocity = Offset(left.x * 0.35f, left.y * 0.35f))
        }
    }

    private inner class Node : Modifier.Node(), LayoutModifierNode {
        fun launch(block: suspend () -> Unit) { if (isAttached) coroutineScope.launch { block() } }
        override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
            val p = measurable.measure(constraints)
            viewport = IntSize(p.width, p.height)
            return layout(p.width, p.height) {
                p.placeWithLayer(0, 0) { translationX = shown.value.x; translationY = shown.value.y }
            }
        }
    }
    private val nodeImpl = Node()
    override val node: DelegatableNode get() = nodeImpl
}

/** UIScrollView's deceleration (`.normal`, 0.998 per ms): longer and smoother than Android's fling. */
@Composable
fun rememberIosFlingBehavior(): FlingBehavior = remember {
    object : FlingBehavior {
        private val decay = exponentialDecay<Float>(frictionMultiplier = 0.477f)
        override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
            if (abs(initialVelocity) < 1f) return initialVelocity
            var last = 0f
            var left = initialVelocity
            AnimationState(0f, initialVelocity).animateDecay(decay) {
                val delta = value - last
                val consumed = scrollBy(delta)
                last = value
                left = velocity
                if (abs(delta - consumed) > 0.5f) cancelAnimation()
            }
            return left
        }
    }
}

enum class Axis { horizontal, vertical }

/**
 * SwiftUI's `ScrollView`. `ScrollView(.horizontal, showsIndicators: false)` → `axis = Axis.horizontal`
 * (indicators are never drawn). `.scrollBounceBehavior(.basedOnSize)` → `bounceBasedOnSize = true`.
 * Put a `Column`/`Row` (the `VStack`/`HStack` of the Swift body) inside.
 */
@Composable
fun ScrollView(
    modifier: Modifier = Modifier,
    axis: Axis = Axis.vertical,
    state: ScrollState = rememberScrollState(),
    bounceBasedOnSize: Boolean = false,
    enabled: Boolean = true,
    /** The veil over content scrolled under the status bar (`scrollEdgeVeil`); off where the page draws its own. */
    edgeVeil: Boolean = true,
    content: @Composable () -> Unit,
) {
    val overscroll = rememberOverscrollEffect()
    val effect = if (bounceBasedOnSize && state.maxValue == 0) null else overscroll
    val fling = rememberIosFlingBehavior()
    Box(
        if (axis == Axis.vertical) modifier.then(if (edgeVeil) Modifier.scrollEdgeVeil { state.value.toFloat() } else Modifier).verticalScroll(state, effect, enabled, fling)
        else modifier.horizontalScroll(state, effect, enabled, fling)
    ) { content() }
}

private val edgeStops = arrayOf(0f to 0.47f, 0.25f to 0.47f, 0.33f to 0.43f, 0.5f to 0.35f, 0.67f to 0.22f, 0.75f to 0.13f, 0.83f to 0.08f, 0.92f to 0.03f, 1f to 0f)

/**
 * iOS 26's scroll edge effect: content that has scrolled under the status bar is veiled there, so
 * the clock and the rows don't run into each other. Only a scroll container that reaches the top
 * of the screen draws it, and only once it has scrolled (`scrolled`: pixels from its start).
 */
@Composable
fun Modifier.scrollEdgeVeil(color: Color = Palette.base, scrolled: () -> Float): Modifier {
    val top = WindowInsets.statusBars.getTop(LocalDensity.current).toFloat()
    var atTop by remember { mutableStateOf(false) }
    val brush = remember(color, top) { Brush.verticalGradient(*edgeStops.map { it.first to color.copy(alpha = it.second) }.toTypedArray(), startY = 0f, endY = top) }
    return this
        .onGloballyPositioned { atTop = it.positionInWindow().y <= 1f && it.size.height > top * 3 }
        .drawWithContent {
            drawContent()
            if (atTop && top > 0f) {
                val a = (scrolled() / 24.dp.toPx()).coerceIn(0f, 1f)
                if (a > 0f) drawRect(brush, size = Size(size.width, top), alpha = a)
            }
        }
}

/** `ScrollView { LazyVStack(spacing:) { … } }` / `List`: a lazy column with iOS deceleration. */
@Composable
fun LazyVStack(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    spacing: Dp = 0.dp,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    userScrollEnabled: Boolean = true,
    content: LazyListScope.() -> Unit,
) = LazyColumn(modifier.scrollEdgeVeil { if (state.firstVisibleItemIndex > 0) Float.MAX_VALUE else state.firstVisibleItemScrollOffset.toFloat() }, state, contentPadding, false, Arrangement.spacedBy(spacing), horizontalAlignment,
    rememberIosFlingBehavior(), userScrollEnabled, content = content)

/** `ScrollView(.horizontal) { LazyHStack(spacing:) { … } }`: a lazy row with iOS deceleration. */
@Composable
fun LazyHStack(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    spacing: Dp = 0.dp,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    userScrollEnabled: Boolean = true,
    content: LazyListScope.() -> Unit,
) = LazyRow(modifier, state, contentPadding, false, Arrangement.spacedBy(spacing), verticalAlignment,
    rememberIosFlingBehavior(), userScrollEnabled, content = content)

/**
 * SwiftUI's `.refreshable { await load() }`: wrap the scroll container. Pulling down past the
 * threshold shows the iOS spinner above the content and runs `action`; the content stays lowered
 * until it returns.
 */
@Composable
fun Refreshable(action: suspend () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val run by rememberUpdatedState(action)
    var pulled by remember { mutableFloatStateOf(0f) }
    var refreshing by remember { mutableStateOf(false) }
    val hold = remember { Animatable(0f) }
    val threshold = 110.dp
    val connection = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) {
                    if (available.y > 0f) pulled += available.y else if (consumed.y < 0f) pulled = 0f
                }
                return Offset.Zero
            }
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y < 0f && pulled > 0f) pulled = (pulled + available.y).coerceAtLeast(0f)
                return Offset.Zero
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                val armed = pulled
                pulled = 0f
                if (!refreshing && armed > thresholdPx) {
                    refreshing = true
                    Haptics.impact(Haptics.Style.light)
                    scope.launch {
                        hold.snapTo(1f)
                        try { run() } finally {
                            refreshing = false
                            hold.animateTo(0f, easeOut(0.25))
                        }
                    }
                }
                return Velocity.Zero
            }
            var thresholdPx = 0f
        }
    }
    connection.thresholdPx = with(androidx.compose.ui.platform.LocalDensity.current) { threshold.toPx() }
    Box(modifier.nestedScroll(connection)) {
        val progress = if (refreshing) 1f else (pulled / connection.thresholdPx).coerceIn(0f, 1f)
        if (progress > 0.05f || hold.value > 0f) {
            // The page scrolls under the status bar; the spinner shows below it (iOS: inside the safe area).
            ProgressView(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 18.dp).alpha(maxOf(progress, hold.value)), size = 24.dp)
        }
        Box(Modifier.offset { IntOffset(0, (hold.value * 60.dp.toPx()).roundToInt()) }) { content() }
    }
}

/**
 * iOS 26's scroll edge effect, where it shows at rest: a page whose scrolled content itself lies
 * under the status bar (the artist's picture, the Made for you hero) is veiled there with the page
 * colour, 47 % at the top easing out by the bottom of the inset (measured on the snapshots). Put it
 * over the scroll container, under the page's own bar and buttons.
 */
@Composable
fun ScrollEdgeEffect(modifier: Modifier = Modifier, color: Color = Palette.base) {
    val top = with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp() }
    val stops = remember(color) {
        arrayOf(0f to 0.47f, 0.25f to 0.47f, 0.33f to 0.43f, 0.5f to 0.35f, 0.67f to 0.22f, 0.75f to 0.13f, 0.83f to 0.08f, 0.92f to 0.03f, 1f to 0f)
            .map { it.first to color.copy(alpha = it.second) }.toTypedArray()
    }
    Box(modifier.fillMaxWidth().height(top).background(Brush.verticalGradient(*stops)))
}
