// Cover loading, caching and the artwork colour (port of the desktop's `artcolor.ts` pickAccent:
// 32x32, 3-bit buckets, chroma-weighted winner). Spotify tints the mini player, Now Playing and
// entity headers from that colour, darkened. Coil does the loading and caching URLSession did.
package app.spotless.design

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The covers saved with downloads, for when the network has none to give: a downloaded song then
 * keeps its cover in the app and in the media notification. Set from the downloads snapshot
 * (`art`), whose URLs come in another size than the views ask for.
 */
object SavedArt : Interceptor {
    /** How long the network gets for a cover that is saved. */
    private const val NETWORK_MS = 3_000L
    private class Saved(val files: Map<String, String>, val dir: String, val done: Set<String>)
    @Volatile private var saved = Saved(emptyMap(), "", emptySet())
    /** Picture → the song it was shown for (`know`). */
    private val songs = ConcurrentHashMap<String, String>()
    private val loaded = CompletableDeferred<Unit>()
    private val video = Regex("ytimg\\.com/vi(?:_webp)?/([^/]+)")
    private val size = Regex("=[wsh]\\d+[^/=]*$")

    fun set(art: Map<String, String>, dir: String = "", done: Set<String> = emptySet()) {
        saved = Saved(art.entries.associate { key(it.key) to it.value }, dir, done)
        loaded.complete(Unit)
    }
    fun path(url: String): String? {
        val k = key(url); val s = saved
        // The core keeps a song's cover under its id (`save_art`).
        return s.files[k] ?: songs[k]?.takeIf { it in s.done }?.let { "${s.dir}/art/$it.jpg" }?.takeIf { File(it).exists() }
    }

    /**
     * `url` is the cover `videoId` plays under. It can be another picture than the one saved (the
     * song's own cover now, its video's then): the saved one stands in for it all the same.
     */
    fun know(url: String?, videoId: String) {
        if (url == null) return
        // One cover, many songs of an album: the downloaded one stays.
        songs.compute(key(url)) { _, had -> if (had != null && had in saved.done) had else videoId }
    }

    /** A cover asked for before the downloads are known waits for them: at launch, a second at most. */
    private suspend fun ready() {
        if (loaded.isCompleted) return
        withTimeoutOrNull(1_000) { loaded.await() }
        loaded.complete(Unit)
    }

    /** The picture whatever its size: Google's covers carry it after the last "=", a video's thumbnail is any of the files under its id. */
    fun key(url: String): String = video.find(url)?.let { "vi/" + it.groupValues[1] } ?: url.replace(size, "")

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = chain.request.data as? String ?: return chain.proceed()
        ready()
        val r = coroutineScope {
            val net = async { chain.proceed() }
            // Connected, but nothing answers (a weak signal, a hotel's Wi-Fi): a cover we have isn't
            // held back for as long as a request may take.
            val quick = withTimeoutOrNull(NETWORK_MS) { net.await() }
            if (quick == null && path(url) != null) { net.cancel(); null } else quick ?: net.await()
        }
        if (r != null && r !is ErrorResult) return r
        val file = path(url) ?: return r ?: chain.proceed()
        return chain.withRequest(chain.request.newBuilder().data(File(file)).build()).proceed()
    }

    /** Every cover goes through the one image loader: put this in it, once, before the first is asked for. */
    fun install() = SingletonImageLoader.setSafe { ImageLoader.Builder(it).components { add(SavedArt) }.build() }
}

object ArtworkCache {
    /** Snapshot tests and the gallery: deterministic covers drawn from the URL instead of the network. */
    @Volatile var stubbed = false

    private val accents = ConcurrentHashMap<String, Int>()   // 0 = looked at, greyscale / failed
    private val stubs = ConcurrentHashMap<String, Bitmap>()

    internal fun stub(url: String): Bitmap = stubs.getOrPut(url) { StubArt.render(url) }

    /** What Coil loads for `url`: a picked playlist cover is a local file path (`set_playlist_cover`). */
    internal fun model(url: String): Any = if (url.startsWith("/")) File(url) else url

    /** The decoded cover (software bitmap), or null. */
    suspend fun image(context: Context, url: String, px: Int = 120): Bitmap? {
        if (url.startsWith("mfy:")) return MfyCoverArt.render(context, url)
        if (stubbed) return stub(url)
        val req = ImageRequest.Builder(context).data(model(url)).size(px).allowHardware(false).build()
        return (SingletonImageLoader.get(context).execute(req) as? SuccessResult)?.image?.toBitmap()
    }

    /** The cover's raw accent colour, or null for a cover that could not be read. */
    suspend fun accent(context: Context, url: String): Color? {
        accents[url]?.let { return if (it == 0) null else Color(it) }
        val img = image(context, url) ?: return null
        val c = pickAccent(img)
        accents[url] = c?.toArgb() ?: 0
        return c
    }

    fun pickAccent(image: Bitmap): Color? {
        val size = 32
        val px = downsample(image, size)
        class B { var n = 0.0; var r = 0.0; var g = 0.0; var b = 0.0; var score = 0.0 }
        val buckets = HashMap<Int, B>()
        var total = 0; var colourful = 0
        for (p in px) {
            if ((p ushr 24) < 128) continue
            total += 1
            val ri = (p shr 16) and 0xff; val gi = (p shr 8) and 0xff; val bi = p and 0xff
            val r = ri.toDouble(); val g = gi.toDouble(); val b = bi.toDouble()
            val mx = max(r, max(g, b)) / 255; val mn = min(r, min(g, b)) / 255; val chroma = mx - mn
            if (mx < 0.08 || chroma < 0.05) continue
            colourful += 1
            val key = ((ri shr 5) shl 6) or ((gi shr 5) shl 3) or (bi shr 5)
            val cur = buckets.getOrPut(key) { B() }
            cur.n += 1; cur.r += r; cur.g += g; cur.b += b; cur.score += chroma * (1 - abs(mx - 0.45))
        }
        val best = buckets.values.maxByOrNull { it.score }
        if (total == 0 || colourful < total * 0.02 || best == null) return average(px)
        val c = Color((best.r / best.n / 255).toFloat(), (best.g / best.n / 255).toFloat(), (best.b / best.n / 255).toFloat())
        return if (c.hsv()[1] < 0.15f) average(px) else c
    }

    /**
     * The cover averaged down to `size` x `size` (every source pixel counts, as CoreGraphics'
     * `.medium` interpolation does). A bilinear `createScaledBitmap` only reads 4 of the ~14 source
     * pixels under each cell, which keeps noise and single saturated pixels iOS averages away.
     */
    internal fun downsample(image: Bitmap, size: Int): IntArray {
        val src = if (image.config == Bitmap.Config.ARGB_8888) image else image.copy(Bitmap.Config.ARGB_8888, false)
        val w = src.width; val h = src.height
        val all = IntArray(w * h)
        src.getPixels(all, 0, w, 0, 0, w, h)
        val out = IntArray(size * size)
        for (y in 0 until size) {
            val y0 = y * h / size; val y1 = max(y0 + 1, (y + 1) * h / size)
            for (x in 0 until size) {
                val x0 = x * w / size; val x1 = max(x0 + 1, (x + 1) * w / size)
                var a = 0; var r = 0; var g = 0; var b = 0; var n = 0
                for (sy in y0 until min(y1, h)) for (sx in x0 until min(x1, w)) {
                    val p = all[sy * w + sx]
                    a += p ushr 24; r += (p shr 16) and 0xff; g += (p shr 8) and 0xff; b += p and 0xff; n += 1
                }
                if (n > 0) out[y * size + x] = ((a / n) shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
            }
        }
        return out
    }

    /**
     * Mostly-grey cover: its average colour with a little saturation kept, so surfaces still follow
     * the artwork (Spotify tints white/grey covers a muted blue-grey or brown, never flat grey).
     */
    fun average(px: IntArray): Color? {
        var r = 0.0; var g = 0.0; var b = 0.0; var n = 0.0
        for (p in px) {
            if ((p ushr 24) < 128) continue
            r += (p shr 16) and 0xff; g += (p shr 8) and 0xff; b += p and 0xff; n += 1
        }
        if (n <= 0) return null
        val hsv = Color((r / n / 255).toFloat(), (g / n / 255).toFloat(), (b / n / 255).toFloat()).hsv()
        return Color.hsv(hsv[0], max(hsv[1], 0.18f), max(hsv[2], 0.5f))
    }
}

/** Hue (0-360), saturation, value. */
fun Color.hsv(): FloatArray {
    val out = FloatArray(3)
    android.graphics.Color.colorToHSV(toArgb(), out)
    return out
}

/** `Color(hue:saturation:brightness:)` with SwiftUI's 0-1 hue. */
fun Color(hue: Double, saturation: Double, brightness: Double): Color =
    Color.hsv((hue * 360).toFloat().coerceIn(0f, 360f), saturation.toFloat().coerceIn(0f, 1f), brightness.toFloat().coerceIn(0f, 1f))

/** The accent at a fixed HSV value/saturation band: how Spotify darkens artwork colour for surfaces. */
fun Color.surface(value: Float, maxSaturation: Float = 0.75f): Color {
    val h = hsv()
    return Color.hsv(h[0], min(h[1], maxSaturation), min(h[2], value))
}

private val wh = Regex("=w\\d+-h\\d+")
private val sq = Regex("=s\\d+")

/**
 * YouTube artwork URLs carry their size (`=w544-h544` or `=s576`); ask for what the view needs
 * (the desktop's `thumb`).
 */
fun sizedArt(url: String?, px: Int): String? {
    if (url == null) return null
    wh.find(url)?.let { return url.replaceRange(it.range, "=w$px-h$px") }
    sq.find(url)?.let { return url.replaceRange(it.range, "=s$px") }
    return url
}

/**
 * Square (or circular) cover with a placeholder. `.frame(width:height:)` goes in `modifier`.
 * `mfy:` covers are drawn natively (`MfyCoverArt`).
 */
@Composable
fun ArtImage(
    url: String?,
    modifier: Modifier = Modifier,
    px: Int = 544,
    radius: Dp = Radius.s,
    circle: Boolean = false,
    placeholderIcon: String = "ph-music-note",
) {
    val shape = if (circle) CircleShape else ContinuousRoundedRectangle(radius)
    val u = sizedArt(url, px)
    Box(modifier.clip(shape).background(Color(hex = "#282828")), contentAlignment = Alignment.Center) {
        when {
            u == null -> Placeholder(placeholderIcon)
            u.startsWith("mfy:") -> MfyCoverArt(url = u, modifier = Modifier.fillMaxSize())
            ArtworkCache.stubbed -> Image(remember(u) { ArtworkCache.stub(u).asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else -> {
                val context = LocalContext.current
                val painter = rememberAsyncImagePainter(remember(u) { ImageRequest.Builder(context).data(ArtworkCache.model(u)).build() })
                val state by painter.state.collectAsState()
                val loaded = state is AsyncImagePainter.State.Success
                // The cover fades in over the placeholder (iOS: easeOut 0.15 s); a cached one is just there.
                Crossfade(loaded, animationSpec = easeOut(0.15), label = "art") { on ->
                    if (on) Image(painter, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Placeholder(placeholderIcon) }
                }
                if (!loaded) Image(painter, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = 0f)
            }
        }
    }
}

@Composable
private fun Placeholder(icon: String) {
    Box(Modifier.sizeIn(maxWidth = 48.dp, maxHeight = 48.dp).fillMaxSize().padding(10.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            PhosphorGlyph(icon, minOf(maxWidth, maxHeight), tint = Palette.subdued)
        }
    }
}

/**
 * `.artAccent(url, into: $color)`: the cover's raw accent colour (null until it is known, or for
 * no cover). iOS animates the change over 0.6 s: wrap what you derive from it in
 * `animateColorAsState(target, easeInOut(0.6))`.
 */
@Composable
fun artAccent(url: String?): Color? {
    val context = LocalContext.current.applicationContext
    var color by remember { mutableStateOf<Color?>(null) }
    LaunchedEffect(url) {
        val u = sizedArt(url, 120)
        color = if (u == null) null else ArtworkCache.accent(context, u)
    }
    return color
}
