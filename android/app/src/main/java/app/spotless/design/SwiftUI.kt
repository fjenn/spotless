// Not a Swift file: the SwiftUI vocabulary the translated views lean on, so a screen ports line by
// line and nothing falls back to stock Material (which is not even a dependency): the theme root,
// the inherited foreground style and font, `Text`, `Button` + `ButtonStyle`, `ProgressView`,
// `Divider`, `Capsule`, continuous corners and a few modifiers. See android/PORTING.md.
package app.spotless.design

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// MARK: theme root

/** SwiftUI's inherited `.foregroundStyle`: what `Text` and `Icon` draw with unless told otherwise. */
val LocalContentColor = compositionLocalOf { Color.White }
/** SwiftUI's inherited `.font`. */
val LocalFont = compositionLocalOf { Typo.font(17) }
/** `@Environment(\.dismiss)`: pops the page (inside `NavigationStack`) or closes the sheet (inside `Sheet`). */
val LocalDismiss = staticCompositionLocalOf<() -> Unit> { {} }

/** No press indication at all: iOS has no ripple; press feedback is each `ButtonStyle`'s own. */
private object NoIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = object : Modifier.Node() {}
    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = -1
}

/**
 * The root every activity and preview wraps its content in: dark, white foreground, Figtree, no
 * ripples, iOS rubber-band overscroll on every scroll container, and the host for sheets, alerts
 * and menus (`OverlayHost`).
 */
@Composable
fun SpotlessTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    Motion.appContext = context.applicationContext
    Haptics.install(context)
    InstallSafeArea()
    CompositionLocalProvider(
        LocalIndication provides NoIndication,
        LocalContentColor provides Palette.text,
        LocalOverscrollFactory provides RubberBandOverscrollFactory,
        // The selection handles and highlight take the app's tint, as on iOS (Android's default is its own blue).
        LocalTextSelectionColors provides TextSelectionColors(handleColor = Palette.accent, backgroundColor = Palette.accent.copy(alpha = 0.35f)),
    ) {
        OverlayHost(content)
    }
}

/** `.foregroundStyle(color)` on a container: its `Text`s and `Icon`s inherit it. */
@Composable
fun ForegroundStyle(color: Color, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalContentColor provides color, content = content)

// MARK: Text

/** The Compose `TextStyle` of a `Typo.Font`: fixed size (never follows the system font scale), Figtree, the font's own line height. */
@Composable
fun Typo.Font.textStyle(color: Color = Color.Unspecified): TextStyle {
    val family = Typo.family(LocalContext.current)
    val density = LocalDensity.current
    return remember(this, color, density.density, density.fontScale) {
        TextStyle(
            color = color,
            fontSize = with(density) { size.dp.toSp() },
            fontFamily = family,
            fontWeight = weight.weight,
            fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
            fontFeatureSettings = if (monospacedDigit) "tnum" else null,
            platformStyle = PlatformTextStyle(includeFontPadding = false),
            // Glyphs keep their exact (fractional) advances, as CoreText sets them. Android's default
            // snaps every advance to a whole pixel: lines came out up to 1 % narrower or wider than
            // on iOS, so a line that is 0.4 pt too long for its slot there still fitted here.
            textMotion = TextMotion.Animated,
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        )
    }
}

/**
 * SwiftUI's `Text`. `.font(f)` → `font`, `.foregroundStyle(c)` → `color`, `.lineLimit(n)` →
 * `lineLimit` (truncates with an ellipsis, as SwiftUI does), `.multilineTextAlignment` →
 * `textAlign`, `.minimumScaleFactor(x)` → `minimumScaleFactor`, `.tracking`/`.kerning` → `tracking` (pt).
 */
@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    font: Typo.Font = LocalFont.current,
    color: Color = LocalContentColor.current,
    lineLimit: Int = Int.MAX_VALUE,
    textAlign: TextAlign = TextAlign.Start,
    minimumScaleFactor: Float = 1f,
    tracking: Float = 0f,
    lineSpacing: Float = 0f,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) = Text(AnnotatedString(text), modifier, font, color, lineLimit, textAlign, minimumScaleFactor, tracking, lineSpacing, onTextLayout)

@Composable
fun Text(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    font: Typo.Font = LocalFont.current,
    color: Color = LocalContentColor.current,
    lineLimit: Int = Int.MAX_VALUE,
    textAlign: TextAlign = TextAlign.Start,
    minimumScaleFactor: Float = 1f,
    tracking: Float = 0f,
    lineSpacing: Float = 0f,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    val density = LocalDensity.current
    var style = font.textStyle(color).copy(textAlign = textAlign)
    if (tracking != 0f) style = style.copy(letterSpacing = with(density) { tracking.dp.toSp() })
    // SwiftUI's lineSpacing adds to the font's natural line height (Figtree: 1.2 em).
    if (lineSpacing != 0f) style = style.copy(lineHeight = with(density) { (font.size * 1.2f + lineSpacing).dp.toSp() })
    val auto = if (minimumScaleFactor < 1f) with(density) {
        TextAutoSize.StepBased(minFontSize = (font.size * minimumScaleFactor).dp.toSp(), maxFontSize = font.size.dp.toSp(), stepSize = 0.5.sp)
    } else null
    // iOS never leaves white space before the ellipsis ("Rock Anthems…", not "Rock Anthems …"):
    // when the cut falls after a space, the text is set again with the cut made by hand.
    var cut by remember(text, lineLimit) { mutableStateOf<AnnotatedString?>(null) }
    // iOS doesn't leave one short word alone on the second line of a two-line paragraph: it takes
    // the word before it along ("Gotye, Stardust / and more", "…under / your name.", "Figuring Out
    // With / Raj Shamani", "The Alcohol / 'Problem' Podcast", "Argentina / Cumbia Classics"), bold
    // or not. Measured on the snapshots, it does not when the pair doesn't fit a line ("Random
    // Access / Memories" in a Home tile), for a number ("Mix Cumbias Clasicas / 90's") or for a
    // long last word ("…Lower quality in loud / environments."). 0 = not looked at,
    // 1 = the last two words are tied, 2 = left alone.
    var tie by remember(text, lineLimit) { mutableStateOf(0) }
    val wraps = lineLimit != 1
    val shown = cut ?: if (tie == 1) remember(text) { TextRules.tieLastWords(text) } else text
    BasicText(
        text = shown, modifier = modifier, style = style,
        onTextLayout = { r ->
            val last = r.lineCount - 1
            val ellipsized = last >= 0 && r.isLineEllipsized(last)
            if (tie == 1 && (r.lineCount != 2 || ellipsized)) {
                // Tied, the pair doesn't fit the second line: back to Android's own breaks.
                tie = 2
            } else if (cut == null && ellipsized) {
                val end = r.getLineEnd(last, visibleEnd = true)
                if (end in 1..text.length && text[end - 1].isWhitespace()) {
                    val kept = text.subSequence(0, end)
                    cut = kept.subSequence(0, kept.text.trimEnd().length) + AnnotatedString("\u2026")
                }
            } else if (cut == null && tie == 0 && wraps && r.lineCount == 2 && !ellipsized &&
                TextRules.isOrphan(text.text, r.getLineStart(0), r.getLineStart(1))) {
                tie = 1
            }
            onTextLayout?.invoke(r)
        },
        overflow = TextOverflow.Ellipsis, softWrap = wraps, maxLines = lineLimit, autoSize = auto,
    )
}

/** Where the shared `Text` follows the iPhone's text engine instead of Android's defaults. */
object TextRules {
    /** The longest last word iOS still keeps company ("Shamani" yes, "environments." no). */
    const val orphanMax = 10

    /** Two lines, the second a single short word, the first more than one word. */
    fun isOrphan(text: String, firstStart: Int, secondStart: Int): Boolean {
        if (secondStart <= firstStart || secondStart > text.length || text.contains('\n')) return false
        val second = text.substring(secondStart).trim()
        val first = text.substring(firstStart, secondStart).trim()
        return second.isNotEmpty() && second.length <= orphanMax && !second[0].isDigit() && second.none { it == ' ' } && first.any { it == ' ' }
    }

    /** The last space becomes a no-break space, so the last two words move together. */
    fun tieLastWords(text: AnnotatedString): AnnotatedString {
        val i = text.text.trimEnd().lastIndexOf(' ')
        return if (i <= 0) text else text.subSequence(0, i) + AnnotatedString("\u00A0") + text.subSequence(i + 1, text.length)
    }
}

// MARK: Button

/** SwiftUI's `ButtonStyle`: how the label reacts to a press (`configuration.isPressed`). */
interface ButtonStyle {
    @Composable fun body(isPressed: Boolean): Modifier
}

/** `.buttonStyle(.plain)`: the label dims a little while pressed. */
object PlainButtonStyle : ButtonStyle {
    @Composable override fun body(isPressed: Boolean): Modifier = Modifier.alpha(if (isPressed) 0.5f else 1f)
}

/** SwiftUI's default (borderless) style on a custom label: it fades while pressed. */
object DefaultButtonStyle : ButtonStyle {
    @Composable override fun body(isPressed: Boolean): Modifier = Modifier.alpha(if (isPressed) 0.3f else 1f)
}

/** No press feedback (the label handles it, or there is none). */
object NoButtonStyle : ButtonStyle {
    @Composable override fun body(isPressed: Boolean): Modifier = Modifier
}

/**
 * SwiftUI's `Button(action:) { label }`. `.buttonStyle(X())` → `style = X()`; `.disabled(b)` →
 * `enabled = !b`. Modifiers the Swift code puts after the button go in `modifier`. No ripple.
 */
@Composable
fun Button(
    action: () -> Unit,
    modifier: Modifier = Modifier,
    style: ButtonStyle = DefaultButtonStyle,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
    label: @Composable BoxScope.() -> Unit,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    // SwiftUI's own styles (automatic, plain) draw a disabled button's label at half strength
    // (measured: "Reset all" at 0.4 opacity reads 0.2 while disabled); custom styles don't.
    val dimmed = !enabled && (style === DefaultButtonStyle || style === PlainButtonStyle)
    Box(
        modifier.then(style.body(pressed && enabled)).then(if (dimmed) Modifier.alpha(0.5f) else Modifier)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = action),
        contentAlignment = Alignment.Center, content = label,
    )
}

/** `.onTapGesture { }` (also `.contentShape(Rectangle())` + tap): a click with no visual feedback. */
@Composable
fun Modifier.onTapGesture(enabled: Boolean = true, action: () -> Unit): Modifier =
    clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, enabled = enabled, onClick = action)

// MARK: shapes

/** `Capsule()`. */
val Capsule: Shape = CircleShape

/**
 * `.overlay(shape.stroke(color, lineWidth: w))`: SwiftUI's `stroke` straddles the shape's edge, half
 * of the line outside the view (a 22 pt circle with a 1.5 pt stroke is 23.5 pt across). Compose's
 * `border` draws all of it inside, which makes every outlined pill and ring a little smaller.
 */
fun Modifier.stroke(width: Dp, color: Color, shape: Shape): Modifier =
    if (color.alpha == 0f) this else drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val style = Stroke(width.toPx())
        onDrawWithContent { drawContent(); drawOutline(outline, color, style = style) }
    }

/**
 * `RoundedRectangle(cornerRadius:style: .continuous)`: iOS's smooth ("squircle") corner, from the
 * bezier constants UIKit uses. Falls back to circular arcs when the rect is too small for them.
 */
class ContinuousRoundedRectangle(private val radius: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { radius.toPx() }.coerceAtMost(minOf(size.width, size.height) / 2)
        if (r <= 0f) return Outline.Rectangle(size.toRect())
        if (r * 1.528665f > minOf(size.width, size.height) / 2) {
            return RoundedCornerShape(r).createOutline(size, layoutDirection, density)
        }
        val w = size.width; val h = size.height
        val p = Path()
        fun tr(x: Float, y: Float) = Offset(w - x * r, y * r)
        fun br(x: Float, y: Float) = Offset(w - x * r, h - y * r)
        fun bl(x: Float, y: Float) = Offset(x * r, h - y * r)
        fun tl(x: Float, y: Float) = Offset(x * r, y * r)
        fun Path.c(a: Offset, b: Offset, to: Offset) = cubicTo(a.x, a.y, b.x, b.y, to.x, to.y)
        fun Path.l(o: Offset) = lineTo(o.x, o.y)
        val a = 1.528665f; val b = 1.08849296f; val c = 0.86840694f; val d = 0.63149379f
        val e = 0.07491139f; val f = 0.37282383f; val g = 0.16905956f
        tl(a, 0f).let { p.moveTo(it.x, it.y) }
        p.l(tr(a, 0f)); p.c(tr(b, 0f), tr(c, 0f), tr(d, e)); p.c(tr(f, g), tr(g, f), tr(e, d)); p.c(tr(0f, c), tr(0f, b), tr(0f, a))
        p.l(br(0f, a)); p.c(br(0f, b), br(0f, c), br(e, d)); p.c(br(g, f), br(f, g), br(d, e)); p.c(br(c, 0f), br(b, 0f), br(a, 0f))
        p.l(bl(a, 0f)); p.c(bl(b, 0f), bl(c, 0f), bl(d, e)); p.c(bl(f, g), bl(g, f), bl(e, d)); p.c(bl(0f, c), bl(0f, b), bl(0f, a))
        p.l(tl(0f, a)); p.c(tl(0f, b), tl(0f, c), tl(e, d)); p.c(tl(g, f), tl(f, g), tl(d, e)); p.c(tl(c, 0f), tl(b, 0f), tl(a, 0f))
        p.close()
        return Outline.Generic(p)
    }
    override fun equals(other: Any?): Boolean = other is ContinuousRoundedRectangle && other.radius == radius
    override fun hashCode(): Int = radius.hashCode()
}

/** `RoundedRectangle(cornerRadius: r, style: .continuous)`; pass `continuous = false` for the plain one. */
fun RoundedRectangle(cornerRadius: Dp, continuous: Boolean = true): Shape =
    if (continuous) ContinuousRoundedRectangle(cornerRadius) else RoundedCornerShape(cornerRadius)

// MARK: small views

/**
 * SwiftUI's `Divider()`: a one-pixel hairline in iOS's dark separator colour. The Swift code's
 * `Divider().overlay(Palette.border)` is this same line (measured on the snapshots): plain `Divider()`.
 */
@Composable
fun Divider(modifier: Modifier = Modifier, color: Color = Color(0xFF545458).copy(alpha = 0.6f)) {
    val hairline = with(LocalDensity.current) { 1f.toDp() }
    Box(modifier.fillMaxWidth().height(hairline).background(color))
}

/** SwiftUI's `ProgressView()`: the iOS activity indicator (8 spokes). `.tint(c)` → `tint`; `.controlSize(.large)` → `size = 37.dp`. */
@Composable
fun ProgressView(modifier: Modifier = Modifier, tint: Color = Color(hex = "#98989f"), size: Dp = 20.dp) {
    val t = rememberInfiniteTransition(label = "spinner")
    val step by t.animateFloat(0f, 8f, infiniteRepeatable(tween(800, easing = LinearEasing), RepeatMode.Restart), label = "step")
    Canvas(modifier.size(size)) {
        val s = this.size.minDimension
        val inner = s * 0.26f; val outer = s * 0.5f; val stroke = s * 0.12f
        val lead = step.toInt()
        for (i in 0 until 8) {
            val age = ((lead - i) % 8 + 8) % 8
            rotate(i * 45f) {
                drawLine(tint.copy(alpha = tint.alpha * (1f - age * 0.1f).coerceAtLeast(0.25f)),
                    Offset(center.x, center.y - inner), Offset(center.x, center.y - outer + stroke / 2), stroke, StrokeCap.Round)
            }
        }
    }
}
