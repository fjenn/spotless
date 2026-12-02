// The app's icons are Phosphor (MIT) on every platform: `Icon(name:)` (Components) draws
// `ph-<name>` from the same paths as iOS and the desktop. The handful of SF Symbols the Swift code
// also uses (`Image(systemName:)`, `Label(_, systemImage:)`) are drawn with the matching Phosphor
// glyph, so there is ONE icon source: vector drawables written by android/scripts/gen-icons.py.
package app.spotless.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** A Phosphor glyph by its asset-catalog name (`ph-heart-fill`), template-tinted. Unknown names draw nothing. */
@Composable
fun PhosphorGlyph(asset: String, size: Dp, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    val id = PhosphorIcons[asset]
    if (id == null) {
        Box(modifier.size(size))
    } else {
        Image(painterResource(id), null, modifier.size(size), contentScale = ContentScale.Fit, colorFilter = ColorFilter.tint(tint))
    }
}

/** `.font(.system(size:weight:))` weights that matter for a symbol. */
enum class SymbolWeight { regular, bold }

/** Every SF Symbol name in the Swift sources -> (regular glyph, bold glyph). */
private val sfSymbols: Map<String, Pair<String, String>> = mapOf(
    "arrow.down" to ("ph-arrow-down" to "ph-arrow-down-bold"),
    "checkmark" to ("ph-check" to "ph-check-bold"),
    "plus" to ("ph-plus" to "ph-plus-bold"),
    "minus" to ("ph-minus" to "ph-minus-bold"),
    "arrow.counterclockwise" to ("ph-arrow-counter-clockwise" to "ph-arrow-counter-clockwise"),
    "music.mic" to ("ph-microphone-stage" to "ph-microphone-stage"),
    "timer" to ("ph-timer" to "ph-timer"),
    "wifi.slash" to ("ph-wifi-slash" to "ph-wifi-slash"),
    "link" to ("ph-link" to "ph-link"),
    "bookmark.fill" to ("ph-bookmark-simple-fill" to "ph-bookmark-simple-fill"),
    "chevron.right" to ("ph-caret-right" to "ph-caret-right-bold"),
    "chevron.left" to ("ph-caret-left" to "ph-caret-left-bold"),
    "xmark" to ("ph-x" to "ph-x-bold"),
)

/**
 * `Image(systemName: name).font(.system(size: s, weight: w))` → `SFSymbol(name, size = s, weight = …)`.
 * `size` is the SF point size; the glyph is drawn as large as the symbol would be (weights from
 * `.bold` up use Phosphor's bold cut). Takes no more layout room than the symbol does.
 */
@Composable
fun SFSymbol(name: String, modifier: Modifier = Modifier, size: Dp = 17.dp, weight: SymbolWeight = SymbolWeight.regular, tint: Color = LocalContentColor.current) {
    if (name == "laptopcomputer.and.iphone") {
        Box(modifier.size(size), contentAlignment = Alignment.Center) { LaptopAndPhone(size, tint) }
        return
    }
    val pair = sfSymbols[name]
    val asset = if (weight == SymbolWeight.bold) pair?.second else pair?.first
    // An SF glyph fills about its point size; a Phosphor glyph fills ~75 % of its box.
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        if (asset != null) PhosphorGlyph(asset, size * 1.34f, Modifier.requiredSize(size * 1.34f), tint)
    }
}

/**
 * SF's `laptopcomputer.and.iphone` (hierarchical, as the linking sheet's hero shows it): Phosphor
 * has no laptop-with-phone glyph, so this one is drawn. Units are the symbol's own 775 x 458 box
 * (measured on the iOS snapshot at 72 pt, where it is 96.9 pt wide).
 */
@Composable
private fun LaptopAndPhone(size: Dp, tint: Color) {
    Canvas(Modifier.requiredSize(width = size * 1.346f, height = size * 0.795f)) {
        val u = this.size.width / 775f
        fun rr(l: Float, t: Float, r: Float, b: Float, rad: Float) =
            Path().apply { addRoundRect(RoundRect(l * u, t * u, r * u, b * u, CornerRadius(rad * u))) }
        fun Path.minus(o: Path) = Path().also { it.op(this, o, PathOperation.Difference) }
        fun Path.plus(o: Path) = Path().also { it.op(this, o, PathOperation.Union) }
        val gap = rr(519f, 47f, 803f, 486f, 70f)                       // the clear band around the phone
        val lidOuter = Path().apply { addRoundRect(RoundRect(87f * u, 0f, 697f * u, 400f * u, CornerRadius(42f * u), CornerRadius(42f * u), CornerRadius.Zero, CornerRadius.Zero)) }
        val lidInner = Path().apply { addRoundRect(RoundRect(125f * u, 36f * u, 659f * u, 400f * u, CornerRadius(14f * u), CornerRadius(14f * u), CornerRadius.Zero, CornerRadius.Zero)) }
        val base = rr(0f, 388f, 775f, 443f, 27.5f)
        val soft = tint.copy(alpha = tint.alpha * 0.31f)
        drawPath(lidInner.minus(base).minus(gap), soft)
        drawPath(lidOuter.minus(lidInner).plus(base).minus(gap), tint)
        val phoneOuter = rr(547f, 75f, 775f, 458f, 46f)
        val phoneInner = rr(577f, 105f, 745f, 428f, 20f)
        drawPath(phoneInner, soft)
        drawPath(phoneOuter.minus(phoneInner), tint)
        drawPath(rr(627f, 118f, 694f, 143f, 12.5f), tint)              // sensor housing
        drawPath(rr(614f, 396f, 707f, 416f, 10f), tint)                // home indicator
    }
}
