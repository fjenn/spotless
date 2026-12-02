// SwiftUI materials (`.ultraThinMaterial` …) for Compose: a real backdrop blur. A container marks
// what can show through with `Modifier.backdropSource(backdrop)`; anything drawn ABOVE it (a
// sibling, never a descendant) gets the blurred, tinted backdrop with `Modifier.material(backdrop)`.
// Android 12+ blurs; older phones get the tint alone, a little more opaque.
//
// Sheets, alerts and menus blur the whole app through `LocalOverlayBackdrop` (set up by SpotlessTheme).
package app.spotless.design

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/** What a material blurs: the recorded picture of a `backdropSource`. */
class Backdrop internal constructor(internal val layer: GraphicsLayer) {
    internal var origin by mutableStateOf(Offset.Zero)
}

@Composable
fun rememberBackdrop(): Backdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

/** Records this view (and draws it as usual) so materials above it can blur it. */
fun Modifier.backdropSource(backdrop: Backdrop): Modifier = this
    .onGloballyPositioned { backdrop.origin = it.positionInRoot() }
    .drawWithContent {
        backdrop.layer.record { this@drawWithContent.drawContent() }
        drawLayer(backdrop.layer)
    }

/**
 * SwiftUI's dark materials: the tint laid over the blur. Measured on the iOS snapshots: an
 * ultra-thin material over a dark page reads about #373737 (it lifts dark content, as Apple's does).
 */
enum class Material(internal val tint: Color, internal val solid: Color) {
    // Fitted to the iPhone's sheets and queue over light and dark pages: it lets about half of the
    // (widely blurred) page through and reads #2e2e2e over black.
    ultraThin(Color(0xFF666666).copy(alpha = 0.45f), Color(0xFF3A3A3A).copy(alpha = 0.94f)),
    thin(Color(0xFF424242).copy(alpha = 0.78f), Color(0xFF363636).copy(alpha = 0.95f)),
    regular(Color(0xFF3A3A3A).copy(alpha = 0.85f), Color(0xFF333333).copy(alpha = 0.96f)),
    thick(Color(0xFF323232).copy(alpha = 0.92f), Color(0xFF2E2E2E).copy(alpha = 0.98f)),
    bar(Color(0xFF282828).copy(alpha = 0.86f), Color(0xFF242424).copy(alpha = 0.97f)),
}

/**
 * How much black lies between a material and what it blurs. iOS's glass sees the page as it is
 * behind it, already dimmed by the sheet's scrim; here the backdrop is recorded before the scrim, so
 * whoever dims the page says by how much (a sheet: its scrim, growing to 1 at `.large`, where iOS
 * shows nothing of the page through the sheet).
 */
val LocalMaterialDim = staticCompositionLocalOf<() -> Float> { { 0f } }

/** The backdrop of the whole app, for sheets, alerts and menus. */
val LocalOverlayBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/**
 * `.background(.ultraThinMaterial)` (clip to the shape first: `.clip(shape).material(…)`).
 * `Rectangle().fill(.ultraThinMaterial)` → `Box(Modifier.material(backdrop))`.
 */
@Composable
fun Modifier.material(backdrop: Backdrop?, material: Material = Material.ultraThin, radius: Dp = if (material == Material.ultraThin) 90.dp else 28.dp, dim: Float? = null): Modifier {
    if (backdrop == null || Build.VERSION.SDK_INT < 31) return drawBehind { drawRect(material.solid) }
    val ambientDim = LocalMaterialDim.current
    val layer = rememberGraphicsLayer()
    var pos by remember { mutableStateOf(Offset.Zero) }
    // A parent may draw this view smaller (floating sheets): undo it so the backdrop lines up.
    var scale by remember { mutableStateOf(1f) }
    return this
        .onGloballyPositioned {
            pos = it.positionInRoot()
            val w = it.size.width
            if (w > 0) scale = (it.localToRoot(Offset(w.toFloat(), 0f)).x - pos.x) / w
        }
        .drawBehind {
            val r = radius.toPx()
            val d = pos - backdrop.origin
            val k = if (scale > 0f) 1f / scale else 1f
            layer.renderEffect = BlurEffect(r, r, TileMode.Clamp)
            layer.record(IntSize(size.width.toInt(), size.height.toInt())) {
                scale(k, k, pivot = Offset.Zero) { translate(-d.x, -d.y) { drawLayer(backdrop.layer) } }
            }
            drawLayer(layer)
            val black = (dim ?: ambientDim()).coerceIn(0f, 1f)
            if (black > 0f) drawRect(Color.Black.copy(alpha = black))
            drawRect(material.tint)
        }
}
