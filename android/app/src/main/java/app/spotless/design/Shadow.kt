// Not a Swift file: SwiftUI's `.shadow(color:radius:x:y:)`, a soft blurred copy of the view's shape
// drawn behind it (Compose's own `shadow` is an elevation, with no colour, blur or offset to set).
package app.spotless.design

import android.graphics.BlurMaskFilter
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * `.shadow(color: c, radius: r, x: x, y: y)`. Put it where the Swift code has it; `shape` is the
 * view's own outline (a cover's rounded rectangle, a circle).
 */
fun Modifier.shadow(color: Color, radius: Dp, x: Dp = 0.dp, y: Dp = 0.dp, shape: Shape = RectangleShape): Modifier = drawBehind {
    if (radius <= 0.dp || color.alpha == 0f) return@drawBehind
    val paint = Paint().asFrameworkPaint().apply {
        isAntiAlias = true
        this.color = color.toArgb()
        // SwiftUI's radius is about two sigmas; BlurMaskFilter's sigma is 0.577 of its radius.
        maskFilter = BlurMaskFilter(radius.toPx() * 0.87f, BlurMaskFilter.Blur.NORMAL)
    }
    val path = when (val o = shape.createOutline(size, layoutDirection, this)) {
        is Outline.Rectangle -> Path().apply { addRect(o.rect) }
        is Outline.Rounded -> Path().apply { addRoundRect(o.roundRect) }
        is Outline.Generic -> o.path
    }
    translate(x.toPx(), y.toPx()) {
        drawIntoCanvas { it.nativeCanvas.drawPath(path.asAndroidPath(), paint) }
    }
}

/**
 * SwiftUI's `.shadow` is not a group effect: on a view made of several (a tile with a glyph on top)
 * each one casts the shadow, so the glyph's falls on the tile. Whoever shadows such a view provides
 * this around it; `Icon` draws its own shadow from it.
 */
class LeafShadow(val color: Color, val radius: Dp, val x: Dp = 0.dp, val y: Dp = 0.dp)
val LocalLeafShadow = androidx.compose.runtime.compositionLocalOf<LeafShadow?> { null }
