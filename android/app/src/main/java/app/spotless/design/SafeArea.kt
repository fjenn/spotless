// Not a Swift file: the one place that decides the app's safe area. Every screen is laid out with
// iPhone numbers, against the iPhone's safe area: 62 pt at the top (the status bar's glyphs sit in
// the middle with room under them) and 34 pt at the bottom (the home indicator). Android's bars are
// shorter: a 24-52 dp status bar that ends right under its glyphs and a 16-24 dp gesture bar. Laid
// out against those, content and bottom chrome sit about 10 dp too close to the screen's edges.
//
// So the insets Compose sees (`statusBarsPadding()`, `WindowInsets.navigationBars`, …) are rewritten
// once, on the view above the composition:
//   top    = the real status bar / cutout + 10 dp of air, never past the iPhone's 62 dp unless the
//            real inset is taller (a tall cutout wins);
//   bottom = the real navigation bar, at least the iPhone's 34 dp (a gesture bar grows to it; the
//            48 dp three-button bar is used as is).
// A bar that is absent (0) stays 0. The keyboard and side insets are untouched.
package app.spotless.design

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object SafeArea {
    /** Air under the status bar's glyphs, dp. */
    const val topAir = 10f
    /** The iPhone's top safe area, dp: the air never pushes content lower than this. */
    const val iosTop = 62f
    /** The iPhone's bottom safe area (home indicator), dp. */
    const val iosBottom = 34f

    fun top(real: Int, density: Float): Int =
        if (real <= 0) 0 else max(real, min(real + (topAir * density).roundToInt(), (iosTop * density).roundToInt()))

    fun bottom(real: Int, density: Float): Int =
        if (real <= 0) 0 else max(real, (iosBottom * density).roundToInt())

    internal fun rewrite(insets: WindowInsetsCompat, density: Float): WindowInsetsCompat {
        val status = WindowInsetsCompat.Type.statusBars()
        val nav = WindowInsetsCompat.Type.navigationBars()
        val cutout = WindowInsetsCompat.Type.displayCutout()
        val s = insets.getInsets(status); val n = insets.getInsets(nav); val c = insets.getInsets(cutout)
        val top = top(max(s.top, c.top), density)
        val bottom = bottom(n.bottom, density)
        if (top == s.top && bottom == n.bottom) return insets
        val b = WindowInsetsCompat.Builder(insets)
            .setInsets(status, Insets.of(s.left, top, s.right, s.bottom))
            .setInsets(nav, Insets.of(n.left, n.top, n.right, bottom))
        if (insets.isVisible(status)) {
            val si = insets.getInsetsIgnoringVisibility(status)
            b.setInsetsIgnoringVisibility(status, Insets.of(si.left, top(max(si.top, c.top), density), si.right, si.bottom))
        }
        if (insets.isVisible(nav)) {
            val ni = insets.getInsetsIgnoringVisibility(nav)
            b.setInsetsIgnoringVisibility(nav, Insets.of(ni.left, ni.top, ni.right, bottom(ni.bottom, density)))
        }
        return b.build()
    }
}

/** Installed by `SpotlessTheme`: the composition's host view hands Compose the rewritten insets. */
@Composable
internal fun InstallSafeArea() {
    val view = LocalView.current
    val density = LocalDensity.current.density
    DisposableEffect(view, density) {
        val host = view.parent as? View
        if (host != null) {
            ViewCompat.setOnApplyWindowInsetsListener(host) { _, insets -> SafeArea.rewrite(insets, density) }
            host.requestApplyInsets()
        }
        onDispose {
            if (host != null) { ViewCompat.setOnApplyWindowInsetsListener(host, null); host.requestApplyInsets() }
        }
    }
}
