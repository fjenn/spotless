// Made for you covers drawn natively, in the style of the desktop's generated SVGs
// (`smart/mfy.rs::cover_svg`, devmock `coverSvg`): colour band backdrop with a glow, our mark
// top-left, the playlist's name set in Figtree 800. Mock/core thumbnails use `mfy:<title>#<n>`.
package app.spotless.design

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import app.spotless.R
import java.net.URLDecoder

object MfyCover {
    /** The core's `BANDS` (smart/mfy.rs): backgrounds by playlist number. */
    val bands = listOf("#3b3f8f", "#7a3b69", "#2f6f73", "#8a5a2b", "#4b6b3a", "#5a4a8a", "#8c3f3f", "#2f5d8a", "#6b5b3e", "#3f6f5a")

    /** The glow's stops: white 28 % → black 25 %, mixed in Oklab as SwiftUI mixes a gradient (the middle is darker than sRGB's). */
    val glow: List<Color> by lazy {
        val a = Oklab.from(Color.White.copy(alpha = 0.28f)); val b = Oklab.from(Color.Black.copy(alpha = 0.25f))
        (0..16).map { Oklab.mix(a, b, it / 16f) }
    }

    /** `mfy:<title>#<n>` → (title, n). */
    fun parse(url: String): Pair<String, Int> {
        val body = url.drop(4)
        val parts = body.split("#", limit = 2)
        val raw = parts.firstOrNull() ?: ""
        val title = try { URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { raw }
        return title to (if (parts.size > 1) parts[1].toIntOrNull() ?: 0 else 0)
    }
}

/** The brand mark (pink disc, black note): `size` is the disc's diameter. Same drawing as iOS's `SpotlessMark`. */
@Composable
fun SpotlessMarkGlyph(size: Dp, modifier: Modifier = Modifier, disc: Color = Color(hex = "#FF2D7A"), ink: Color = Color(hex = "#000000"), discShare: Float = 0.8f) {
    Box(modifier.size(size).clip(CircleShape).background(disc), contentAlignment = Alignment.Center) {
        Image(painterResource(R.drawable.spotless_glyph), null, Modifier.requiredSize(size / discShare), colorFilter = ColorFilter.tint(ink))
    }
}

/** One layout for every playlist, as the core draws it: band and glow, the name bottom-left. */
@Composable
fun MfyCoverArt(title: String, n: Int, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.aspectRatio(1f)) {
        val u = maxWidth / 640f
        val band = Color(hex = MfyCover.bands[n.mod(MfyCover.bands.size)])
        Box(Modifier.fillMaxSize().background(band).drawBehind {
            // RadialGradient(center: (0.75, 0.2), startRadius: 0, endRadius: 520 pt) on the 320 pt
            // image iOS renders once and then scales: the glow scales with the cover.
            drawRect(Brush.radialGradient(MfyCover.glow,
                center = Offset(size.width * 0.75f, size.height * 0.2f), radius = size.width * 520f / 320f))
        }) {
            Text(title, Modifier.align(Alignment.BottomStart).padding(u * 28), font = Typo.font(64 * u.value, Typo.Weight.extraBold),
                color = Color.White, lineLimit = 2, minimumScaleFactor = 0.3f)
            SpotlessMarkGlyph(u * 48, Modifier.align(Alignment.TopStart).padding(u * 28))
        }
    }
}

@Composable
fun MfyCoverArt(url: String, modifier: Modifier = Modifier) {
    val (title, n) = MfyCover.parse(url)
    MfyCoverArt(title, n, modifier)
}

object MfyCoverArt {
    /** The cover's colours as a small bitmap (band and glow, no lettering): what the artwork accent is read from. */
    fun render(context: Context, url: String): Bitmap {
        val (_, n) = MfyCover.parse(url)
        val s = 64
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color(hex = MfyCover.bands[n.mod(MfyCover.bands.size)]).toArgb())
        val p = Paint()
        p.shader = RadialGradient(s * 0.75f, s * 0.2f, s * 520f / 320f, MfyCover.glow.map { it.toArgb() }.toIntArray(), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, s.toFloat(), s.toFloat(), p)
        return bmp
    }
}

/** Deterministic stand-in artwork for snapshot tests: a two-colour gradient from the URL's hash. */
object StubArt {
    fun render(url: String): Bitmap {
        var h = 1469598103934665603UL
        for (b in url.toByteArray(Charsets.UTF_8)) h = (h xor (b.toUByte().toULong())) * 1099511628211UL
        val hue = (h % 360UL).toDouble() / 360; val hue2 = ((h shr 9) % 360UL).toDouble() / 360
        // SwiftUI interpolates a gradient's stops in Oklab (perceptual), not in sRGB: the middle of
        // the cover, and with it the accent read from it, only match iOS when this does too.
        val a = Oklab.from(Color(hue = hue, saturation = 0.55, brightness = 0.75))
        val b = Oklab.from(Color(hue = hue2, saturation = 0.6, brightness = 0.35))
        val px = IntArray(96 * 96)
        for (y in 0 until 96) for (x in 0 until 96) {
            // topLeading → bottomTrailing: the position along the diagonal, at the pixel's centre.
            val t = ((x + 0.5f) + (y + 0.5f)) / 192f
            px[y * 96 + x] = Oklab.mix(a, b, t).toArgb()
        }
        val bmp = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        bmp.setPixels(px, 0, 96, 0, 0, 96, 96)
        return bmp
    }
}

/** Oklab, the space SwiftUI mixes gradient stops in. */
object Oklab {
    private fun lin(c: Float): Float = if (c <= 0.04045f) c / 12.92f else Math.pow(((c + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
    private fun enc(l: Float): Float { val x = l.coerceIn(0f, 1f); return if (x <= 0.0031308f) x * 12.92f else (1.055 * Math.pow(x.toDouble(), 1 / 2.4) - 0.055).toFloat() }

    /**
     * The colours of a SwiftUI gradient, evenly spaced: SwiftUI mixes neighbouring stops in Oklab,
     * Android in sRGB, which keeps a bright stop's colour further down a fade. Pass the result to
     * any `Brush.*Gradient(colors)`.
     */
    fun gradient(colors: List<Color>, steps: Int = 12): List<Color> {
        if (colors.size < 2) return colors
        // A clear stop has no colour of its own (SwiftUI mixes premultiplied): it takes its neighbour's.
        val solid = colors.mapIndexed { i, c ->
            if (c.alpha > 0f) c else (colors.getOrNull(i - 1)?.takeIf { it.alpha > 0f } ?: colors.getOrNull(i + 1) ?: c).copy(alpha = 0f)
        }
        val lab = solid.map(::from)
        val out = ArrayList<Color>((colors.size - 1) * steps + 1)
        for (i in 0 until colors.size - 1) for (k in 0 until steps) out.add(mix(lab[i], lab[i + 1], k / steps.toFloat()))
        out.add(colors.last())
        return out
    }

    /** (L, a, b, alpha). */
    fun from(c: Color): FloatArray {
        val r = lin(c.red); val g = lin(c.green); val b = lin(c.blue)
        val l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return floatArrayOf(
            (0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s).toFloat(),
            (1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s).toFloat(),
            (0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s).toFloat(), c.alpha)
    }

    fun mix(x: FloatArray, y: FloatArray, t: Float): Color {
        val L = x[0] + (y[0] - x[0]) * t; val a = x[1] + (y[1] - x[1]) * t; val b = x[2] + (y[2] - x[2]) * t
        val l = L + 0.3963377774f * a + 0.2158037573f * b
        val m = L - 0.1055613458f * a - 0.0638541728f * b
        val s = L - 0.0894841775f * a - 1.2914855480f * b
        val l3 = l * l * l; val m3 = m * m * m; val s3 = s * s * s
        return Color(
            enc(4.0767416621f * l3 - 3.3077115913f * m3 + 0.2309699292f * s3),
            enc(-1.2684380046f * l3 + 2.6097574011f * m3 - 0.3413193965f * s3),
            enc(-0.0041960863f * l3 - 0.7034186147f * m3 + 1.7076147010f * s3),
            x[3] + (y[3] - x[3]) * t)
    }
}
