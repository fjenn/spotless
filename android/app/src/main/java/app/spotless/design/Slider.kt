// Not a Swift file: SwiftUI's `Slider` with the iOS 26 look (a thin track, the tint up to the
// thumb, a white capsule thumb that stays inside the track's ends).
package app.spotless.design

import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * `Slider(value: $v, in: lo...hi, step: s) { editing in … }.tint(c)`: `value` + `onValueChange`
 * are the binding, `onEditingChanged` the trailing closure (true when a drag starts, false when
 * the finger lifts). The thumb follows the finger from where it is; a touch on the track doesn't jump.
 */
@Composable
fun Slider(
    value: Double,
    onValueChange: (Double) -> Unit,
    range: ClosedFloatingPointRange<Double>,
    modifier: Modifier = Modifier,
    step: Double? = null,
    tint: Color = Palette.accent,
    onEditingChanged: (Boolean) -> Unit = {},
) {
    val set by rememberUpdatedState(onValueChange)
    val editing by rememberUpdatedState(onEditingChanged)
    val current by rememberUpdatedState(value)
    val lo = range.start; val hi = range.endInclusive
    fun snap(v: Double): Double {
        val s = step
        val x = if (s != null && s > 0) lo + ((v - lo) / s).roundToInt() * s else v
        return x.coerceIn(lo, hi)
    }
    val thumbW = 37.dp; val thumbH = 24.dp; val trackH = 6.dp
    // iOS 26: the thumb swells under the finger and springs back when it lifts; a stepped value
    // glides to its stop instead of jumping.
    var pressed by remember { mutableStateOf(false) }
    val grow by animateFloatAsState(if (pressed) 1f else 0f, swiftSpring(response = 0.3, dampingFraction = if (pressed) 0.7 else 0.6), label = "sliderThumb")
    val target = if (hi > lo) ((value - lo) / (hi - lo)).coerceIn(0.0, 1.0).toFloat() else 0f
    val shown by animateFloatAsState(target, if (step != null || !pressed) swiftSpring(response = 0.22, dampingFraction = 0.86) else snap(), label = "sliderValue")
    Canvas(
        modifier.fillMaxWidth().height(31.dp)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), lo.toFloat()..hi.toFloat())
                setProgress { target -> val v = snap(target.toDouble()); editing(true); set(v); editing(false); true }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    // Until every finger is up (the drag below takes the pointer, so no plain "up" arrives).
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Final)
                        if (e.changes.none { it.pressed }) break
                    }
                    pressed = false
                }
            }
            .pointerInput(lo, hi, step) {
                var from = 0.0
                var moved = 0f
                detectHorizontalDragGestures(
                    onDragStart = { from = current; moved = 0f; editing(true) },
                    onDragEnd = { editing(false) },
                    onDragCancel = { editing(false) },
                ) { change, dx ->
                    change.consume()
                    moved += dx
                    val travel = (size.width - thumbW.toPx()).coerceAtLeast(1f)
                    val v = snap(from + moved / travel * (hi - lo))
                    if (v != current) set(v)
                }
            }
    ) {
        val f = shown.coerceIn(0f, 1f)
        val tw = thumbW.toPx(); val th = thumbH.toPx(); val h = trackH.toPx()
        val cx = tw / 2 + f * (size.width - tw)
        val cy = size.height / 2
        drawRoundRect(Color(red = 120, green = 120, blue = 128).copy(alpha = 0.24f), Offset(0f, cy - h / 2), Size(size.width, h), CornerRadius(h / 2))
        drawRoundRect(tint, Offset(0f, cy - h / 2), Size(cx, h), CornerRadius(h / 2))
        drawIntoCanvas {
            val p = Paint().asFrameworkPaint().apply {
                isAntiAlias = true
                color = Color.White.toArgb()
                setShadowLayer(4.dp.toPx(), 0f, 1.dp.toPx(), Color.Black.copy(alpha = 0.18f).toArgb())
            }
            // Pressed, the thumb is 1.25 x as wide and 1.33 x as tall (it may pass the track's ends).
            val gw = tw * (1f + 0.25f * grow); val gh = th * (1f + 0.33f * grow)
            it.nativeCanvas.drawRoundRect(cx - gw / 2, cy - gh / 2, cx + gw / 2, cy + gh / 2, gh / 2, gh / 2, p)
        }
    }
}
