// SwiftUI's `DragGesture` and `.allowsHitTesting` for Compose.
package app.spotless.design

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlin.math.hypot

/** A `CGSize` in points (`translation`, `velocity`). */
data class DragVector(val width: Float, val height: Float)

/**
 * `DragGesture.Value`, in points (dp): `translation`, `location` (in the view), `velocity`
 * (points / s), `predictedEndTranslation` and `time` (seconds).
 */
class DragValue(val translation: DragVector, val location: Offset, val velocity: DragVector, val time: Double) {
    /** Where the drag would coast to: SwiftUI projects a quarter of a second of the velocity. */
    val predictedEndTranslation: DragVector
        get() = DragVector(translation.width + velocity.width * 0.25f, translation.height + velocity.height * 0.25f)
}

/**
 * `.gesture(DragGesture(minimumDistance: d).onChanged { … }.onEnded { … })`.
 *
 * The drag starts once the finger has moved `minimumDistance` points and `accepts(translation)`
 * says so (an axis test: a refused drag is left to the scroll view around it). From then on the
 * moves are consumed, so a tap on the same view doesn't fire and a parent doesn't scroll.
 */
@Composable
fun Modifier.dragGesture(
    minimumDistance: Float = 10f,
    enabled: Boolean = true,
    accepts: (DragVector) -> Boolean = { true },
    onChanged: (DragValue) -> Unit,
    onEnded: (DragValue) -> Unit,
): Modifier {
    val accept by rememberUpdatedState(accepts)
    val changed by rememberUpdatedState(onChanged)
    val ended by rememberUpdatedState(onEnded)
    if (!enabled) return this
    return pointerInput(minimumDistance) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val tracker = VelocityTracker()
            var total = Offset.Zero
            var started = minimumDistance <= 0f
            var last: DragValue? = null
            fun value(location: Offset, time: Long): DragValue {
                val v = tracker.calculateVelocity()
                return DragValue(
                    translation = DragVector(total.x.toDp().value, total.y.toDp().value),
                    location = Offset(location.x.toDp().value, location.y.toDp().value),
                    velocity = DragVector(v.x.toDp().value, v.y.toDp().value),
                    time = time / 1000.0,
                )
            }
            tracker.addPosition(down.uptimeMillis, Offset.Zero)
            if (started) { down.consume(); last = value(down.position, down.uptimeMillis); changed(last) }
            while (true) {
                val event = awaitPointerEvent()
                val c = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!started && c.isConsumed) break                       // another gesture took it
                // Summed deltas: the true finger travel even while the view itself moves.
                total += c.positionChange()
                tracker.addPosition(c.uptimeMillis, total)
                if (!c.pressed) {
                    if (started) last = value(c.position, c.uptimeMillis)
                    break
                }
                if (!started) {
                    val t = DragVector(total.x.toDp().value, total.y.toDp().value)
                    if (hypot(t.width, t.height) < minimumDistance) continue
                    if (!accept(t)) { last = null; break }
                    started = true
                }
                c.consume()
                last = value(c.position, c.uptimeMillis)
                changed(last)
            }
            last?.let { if (started) ended(it) }
        }
    }
}

/** `.allowsHitTesting(false)`: neither this view nor anything in it takes touches. */
fun Modifier.allowsHitTesting(enabled: Boolean): Modifier =
    if (enabled) this else pointerInput(Unit) {
        awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
    }

/** An opaque view in SwiftUI takes the touches that land on it: nothing underneath sees them. */
fun Modifier.blocksTouches(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent() }
}
