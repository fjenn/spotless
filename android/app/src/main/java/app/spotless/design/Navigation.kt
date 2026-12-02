// SwiftUI's `NavigationStack(path:)` for Compose, with UIKit's push and pop: the new page slides
// in from the right over the old one, which drifts a third of the way left under a light dim; a
// drag from the left edge pulls the page back interactively (finish by position or velocity), and
// Android's own back gesture / button drives the same pop (predictively on Android 14+).
//
// Every page in the path stays alive (state, scroll position), like UIKit's view controllers;
// only the top one (two during a transition) is drawn.
package app.spotless.design

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.abs

private class NavEntry<T>(val id: Int, val route: T?)

/**
 * `NavigationStack(path:) { root.navigationDestination(for:) { destination($0) } }`.
 *
 * `path` is the router's list for this stack; `onPop` removes its last element (the back chevron
 * reaches it through `LocalDismiss`, as `@Environment(\.dismiss)` does). Pushes and pops, by any
 * number of pages, animate when `path` changes.
 */
@Composable
fun <T : Any> NavigationStack(
    path: List<T>,
    onPop: () -> Unit,
    modifier: Modifier = Modifier,
    background: Color = Palette.base,
    root: @Composable () -> Unit,
    destination: @Composable (T) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val pop by rememberUpdatedState(onPop)
    // What is composed: the root (route null) and one entry per page, plus a page on its way out.
    val entries = remember { mutableStateListOf(NavEntry<T>(0, null)) }
    var nextId by remember { mutableStateOf(1) }
    var leaving by remember { mutableStateOf<NavEntry<T>?>(null) }
    /** 0: the top page covers the screen. 1: it is fully off to the right. */
    val slide = remember { Animatable(0f) }
    var width by remember { mutableStateOf(0) }
    /** The swipe already moved the page off: don't animate that pop again. */
    var swiped by remember { mutableStateOf(false) }
    var started by remember { mutableStateOf(false) }

    LaunchedEffect(path) {
        val have = entries.drop(1).map { it.route }
        var common = 0
        while (common < have.size && common < path.size && have[common] == path[common]) common++
        val removed = have.size - common
        val added = path.size - common
        if (!started) {
            // A stack restored with pages already on it: no transition.
            started = true
            for (r in path) { entries.add(NavEntry(nextId, r)); nextId += 1 }
            return@LaunchedEffect
        }
        if (removed == 0 && added == 0) return@LaunchedEffect
        if (added > 0) {
            // A push (or replace): drop what left without ceremony, slide the new top in.
            if (removed > 0) entries.removeRange(common + 1, entries.size)
            for (r in path.drop(common)) { entries.add(NavEntry(nextId, r)); nextId += 1 }
            leaving = null
            if (Motion.reduce) slide.snapTo(0f) else {
                slide.snapTo(1f)
                slide.animateTo(0f, swiftSpring(response = 0.42, dampingFraction = 1.0))
            }
        } else {
            // A pop, by one page or many: the top slides out, the ones between just go.
            val top = entries.last()
            entries.removeRange(common + 1, entries.size)
            if (swiped || Motion.reduce) { swiped = false; slide.snapTo(0f); leaving = null } else {
                leaving = top
                slide.snapTo(0f)
                try { slide.animateTo(1f, swiftSpring(response = 0.42, dampingFraction = 1.0)) } finally {
                    if (leaving === top) { leaving = null; slide.snapTo(0f) }
                }
            }
        }
    }

    suspend fun finishSwipe(commit: Boolean, velocity: Float = 0f) {
        if (commit) {
            slide.animateTo(1f, swiftSpring(response = 0.32, dampingFraction = 1.0), initialVelocity = velocity)
            swiped = true
            pop()
        } else {
            slide.animateTo(0f, swiftSpring(response = 0.32, dampingFraction = 1.0), initialVelocity = velocity)
        }
    }

    // Android's back: the same pop, following the gesture on Android 14+.
    PredictiveBackHandler(enabled = path.isNotEmpty() && leaving == null) { progress ->
        try {
            progress.collect { e -> if (!Motion.reduce) slide.snapTo((e.progress * 0.9f).coerceIn(0f, 1f)) }
            if (slide.value > 0.02f) finishSwipe(true) else pop()
        } catch (_: CancellationException) {
            scope.launch { slide.animateTo(0f, swiftSpring(response = 0.32, dampingFraction = 1.0)) }
        }
    }

    val edge = 24.dp
    val slop = LocalViewConfiguration.current.touchSlop
    val canSwipe = path.isNotEmpty() && leaving == null
    Box(
        modifier.fillMaxSize().background(background).onSizeChanged { width = it.width }
            .pointerInput(canSwipe) {
                if (!canSwipe) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (down.position.x > edge.toPx()) return@awaitEachGesture
                    val tracker = VelocityTracker()
                    var dx = 0f; var dy = 0f; var dragging = false
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        val c = e.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        val d = c.positionChange()
                        dx += d.x; dy += d.y
                        tracker.addPosition(c.uptimeMillis, c.position)
                        if (!dragging) {
                            if (abs(dy) > slop && abs(dy) > abs(dx)) return@awaitEachGesture   // a vertical scroll
                            if (dx > slop && dx > abs(dy)) dragging = true
                        }
                        if (dragging) {
                            c.consume()
                            val p = (dx / width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            scope.launch { slide.snapTo(p) }
                        }
                    }
                    if (dragging) {
                        val v = tracker.calculateVelocity().x
                        val commit = v > 800f || (slide.value > 0.5f && v > -300f)
                        scope.launch { finishSwipe(commit, v / width.coerceAtLeast(1)) }
                    }
                }
            }
    ) {
        val all = entries.toList() + listOfNotNull(leaving)
        val topIndex = all.lastIndex
        val moving = slide.value > 0f || slide.isRunning
        for ((i, e) in all.withIndex()) {
            key(e.id) {
                val isTop = i == topIndex
                val isUnder = i == topIndex - 1
                val visible = isTop || (isUnder && moving)
                Box(
                    Modifier.fillMaxSize()
                        .graphicsLayer {
                            translationX = when {
                                isTop && topIndex > 0 -> slide.value * size.width
                                isUnder -> -(1f - slide.value) * size.width * 0.3f
                                else -> 0f
                            }
                        }
                        .drawWithContent {
                            if (!visible) return@drawWithContent
                            drawContent()
                            // UIKit dims the page underneath a little while it is covered.
                            if (isUnder) drawRect(Color.Black.copy(alpha = 0.1f * (1f - slide.value)))
                        }
                        // Pages underneath take no touches.
                        .then(if (isTop && !slide.isRunning) Modifier else Modifier.pointerInput(Unit) {
                            awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
                        })
                        .background(background)
                ) {
                    CompositionLocalProvider(LocalDismiss provides { if (path.isNotEmpty()) pop() }) {
                        val r = e.route
                        if (r == null) root() else destination(r)
                    }
                }
            }
        }
    }
}
