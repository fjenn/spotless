// Design tokens: the desktop palette (`docs/spotify-spec/tokens.json`) in Kotlin, plus the iOS sizes
// in points (= dp) from `docs/spotify-spec/ios/`. A 1:1 port of ios/Encore/Encore/Design/Tokens.swift.
package app.spotless.design

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.PI

/** `Color(hex: "#rrggbb")` / `"#rrggbbaa"`. */
fun Color(hex: String): Color {
    val s = hex.trim().removePrefix("#")
    val v = s.toLongOrNull(16) ?: 0L
    return if (s.length == 8) {
        Color(red = ((v shr 24) and 0xff).toInt(), green = ((v shr 16) and 0xff).toInt(), blue = ((v shr 8) and 0xff).toInt(), alpha = (v and 0xff).toInt())
    } else {
        Color(red = ((v shr 16) and 0xff).toInt(), green = ((v shr 8) and 0xff).toInt(), blue = (v and 0xff).toInt())
    }
}

/** SwiftUI's `.opacity(x)` on a colour. */
fun Color.opacity(a: Float): Color = copy(alpha = alpha * a)
fun Color.opacity(a: Double): Color = opacity(a.toFloat())

object Palette {
    // surfaces
    val app = Color(hex = "#000000")
    val base = Color(hex = "#121212")
    val highlight = Color(hex = "#1f1f1f")
    val elevated = Color(hex = "#1f1f1f")
    val elevatedHighlight = Color(hex = "#2a2a2a")
    val menu = Color(hex = "#282828")
    val sheet = Color(hex = "#282828")
    val tinted = Color.White.opacity(0.10)
    val tintedHighlight = Color.White.opacity(0.14)
    val tintedPress = Color.White.opacity(0.21)
    // text
    val text = Color.White
    val subdued = Color(hex = "#b3b3b3")
    val meta = Color(hex = "#cdcdcd")
    val muted = Color.White.opacity(0.7)
    val dim = Color(hex = "#7c7c7c")
    // accent: Spotless brand pink (scripts/brand/final.py PINK) is the ONE accent; nothing else
    // hard-codes it. Hover = 12% toward white, press = 12% toward black. Black sits on it (~5.9:1;
    // white would be ~3.6:1). As words on dark surfaces use `accentText`: the base is ~5.3:1 on
    // #121212 but drops toward 4:1 on the raised #1f1f1f/#282828 sheets and cards.
    val accent = Color(hex = "#ff2d7a")
    val accentHover = Color(hex = "#ff468a")
    val accentPress = Color(hex = "#e0286b")
    val accentText = Color(hex = "#ff4f8f")
    /** Deep brand tile behind an accent glyph (Your Episodes). */
    val accentTile = Color(hex = "#5a0e30")
    val accentTileDeep = Color(hex = "#33071b")
    /** Semantic "went up" (chart trends): deliberately not the brand, so it can't be confused with the red "down" arrow. */
    val positive = Color(hex = "#34d399")
    val announcement = Color(hex = "#539df5")
    val negative = Color(hex = "#f3727f")
    // progress
    val progressTrack = Color.White.opacity(0.3)
    val border = Color.White.opacity(0.10)
    /** topLeading → bottomTrailing. */
    val likedCover: Brush = Brush.linearGradient(Oklab.gradient(listOf(Color(hex = "#ff2d7a"), Color(hex = "#6a1b9a"))))
    val likedHeader = Color(red = 80, green = 56, blue = 160)
}

/** Figtree (OFL) stands in for Spotify Mix; the same static TTFs the iPhone app bundles (assets root). */
object Typo {
    enum class Weight(val rawValue: String, val weight: FontWeight) {
        regular("Regular", FontWeight.Normal), medium("Medium", FontWeight.Medium), semibold("SemiBold", FontWeight.SemiBold),
        bold("Bold", FontWeight.Bold), extraBold("ExtraBold", FontWeight.ExtraBold), black("Black", FontWeight.Black),
    }

    /** SwiftUI's `Font`: a size in points that never follows the system font scale (`fixedSize:`), and a weight. */
    data class Font(val size: Float, val weight: Weight = Weight.regular, val monospacedDigit: Boolean = false, val italic: Boolean = false) {
        fun monospacedDigit(): Font = copy(monospacedDigit = true)
        fun weight(w: Weight): Font = copy(weight = w)
    }

    fun font(size: Number, w: Weight = Weight.regular): Font = Font(size.toFloat(), w)

    private var cached: FontFamily? = null
    /** The Figtree family, read from the bundled TTFs. */
    fun family(context: Context): FontFamily = cached ?: FontFamily(
        Weight.entries.map { Font("Figtree-${it.rawValue}.ttf", context.applicationContext.assets, weight = it.weight) }
    ).also { cached = it }

    // roles (pt), iOS scale: tokens-ios.json
    val largeTitle = font(24, Weight.bold)        // "Search", "Your Library" header
    val pageTitle = font(24, Weight.bold)         // entity title under the cover
    val sectionTitle = font(24, Weight.bold)      // shelf titles
    val rowTitle = font(16, Weight.regular)
    val rowTitleMedium = font(16, Weight.medium)
    val rowSubtitle = font(14, Weight.regular)
    val cardTitle = font(14, Weight.bold)
    val cardSubtitle = font(14, Weight.regular)
    val shortcut = font(14, Weight.bold)
    val chip = font(14, Weight.medium)
    val tabLabel = font(10, Weight.medium)
    val miniTitle = font(14, Weight.bold)
    val miniArtist = font(14, Weight.regular)
    val npTitle = font(22, Weight.bold)
    val npArtist = font(16, Weight.regular)
    val time = font(11, Weight.regular)
    val meta = font(13, Weight.regular)
    val metaBold = font(13, Weight.bold)
    val button = font(14, Weight.bold)
    val sheetItem = font(16, Weight.regular)
    val lyricsCard = font(22, Weight.bold)
    val lyricsFull = font(26, Weight.bold)
}

object Space {
    val xxs: Dp = 2.dp
    val xs: Dp = 4.dp
    val s: Dp = 8.dp
    val m: Dp = 12.dp
    val l: Dp = 16.dp
    val xl: Dp = 24.dp
    val xxl: Dp = 32.dp
    /** Screen side gutter. */
    val gutter: Dp = 16.dp
}

object Radius {
    val xs: Dp = 2.dp
    val s: Dp = 4.dp
    val m: Dp = 6.dp
    val l: Dp = 8.dp
    val xl: Dp = 12.dp
    val sheet: Dp = 12.dp
    /** Floating glass sheets (Create, `…`, queue): concentric with the display corners. */
    val glassSheet: Dp = 36.dp
}

object Metrics {
    val tabBarHeight: Dp = 50.dp           // above the navigation-bar inset
    val tabIcon: Dp = 24.dp
    val miniPlayerHeight: Dp = 56.dp
    val miniPlayerInset: Dp = 8.dp
    val miniCover: Dp = 40.dp
    val miniGap: Dp = 2.dp                 // gap between mini player and tab bar
    val rowHeight: Dp = 64.dp              // track row with 48pt art
    val rowArt: Dp = 48.dp
    val libraryRowArt: Dp = 64.dp
    val chipHeight: Dp = 32.dp
    val shortcutHeight: Dp = 56.dp
    val card: Dp = 160.dp
    val cardSmall: Dp = 128.dp
    val playButton: Dp = 48.dp
    val npPlayButton: Dp = 64.dp
    val searchField: Dp = 46.dp
}

/** SwiftUI's timing curves. */
object Ease {
    val easeInOut = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
    val easeOut = CubicBezierEasing(0f, 0f, 0.58f, 1f)
    val easeIn = CubicBezierEasing(0.42f, 0f, 1f, 1f)
    val linear = LinearEasing
}

/** `.spring(response:dampingFraction:)`. */
fun <T> swiftSpring(response: Double, dampingFraction: Double, visibilityThreshold: T? = null): FiniteAnimationSpec<T> {
    val omega = 2 * PI / response
    return spring(dampingRatio = dampingFraction.toFloat(), stiffness = (omega * omega).toFloat(), visibilityThreshold = visibilityThreshold)
}
fun <T> easeInOut(duration: Double): FiniteAnimationSpec<T> = tween((duration * 1000).toInt(), easing = Ease.easeInOut)
fun <T> easeOut(duration: Double): FiniteAnimationSpec<T> = tween((duration * 1000).toInt(), easing = Ease.easeOut)
fun <T> easeIn(duration: Double): FiniteAnimationSpec<T> = tween((duration * 1000).toInt(), easing = Ease.easeIn)
fun <T> linear(duration: Double): FiniteAnimationSpec<T> = tween((duration * 1000).toInt(), easing = LinearEasing)

enum class Edge { top, bottom, leading, trailing }

/**
 * Animations. With "Remove animations" on (Reduce Motion), springs become short fades and slides
 * become cross-fades.
 */
object Motion {
    /** Installed by `SpotlessTheme`; reads the system's animator scale (0 = animations removed). */
    @Volatile internal var appContext: Context? = null
    val reduce: Boolean
        get() = appContext?.let { Settings.Global.getFloat(it.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f } ?: false

    fun <T> spring(): FiniteAnimationSpec<T> = if (reduce) easeInOut(0.18) else swiftSpring(response = 0.35, dampingFraction = 0.86)
    fun <T> quick(): FiniteAnimationSpec<T> = if (reduce) linear(0.12) else easeOut(0.2)

    /** A slide in from `edge`, or a fade with Reduce Motion: use with `AnimatedVisibility(enter = …, exit = …)`. */
    fun slideIn(edge: Edge, fade: Boolean = false, spec: FiniteAnimationSpec<IntOffset> = spring()): EnterTransition {
        if (reduce) return fadeIn()
        val move = when (edge) {
            Edge.top -> slideInVertically(spec) { -it }
            Edge.bottom -> slideInVertically(spec) { it }
            Edge.leading -> slideInHorizontally(spec) { -it }
            Edge.trailing -> slideInHorizontally(spec) { it }
        }
        return if (fade) move + fadeIn() else move
    }
    fun slideOut(edge: Edge, fade: Boolean = false, spec: FiniteAnimationSpec<IntOffset> = spring()): ExitTransition {
        if (reduce) return fadeOut()
        val move = when (edge) {
            Edge.top -> slideOutVertically(spec) { -it }
            Edge.bottom -> slideOutVertically(spec) { it }
            Edge.leading -> slideOutHorizontally(spec) { -it }
            Edge.trailing -> slideOutHorizontally(spec) { it }
        }
        return if (fade) move + fadeOut() else move
    }
}
