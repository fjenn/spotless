// Download UI: the collection toggle (outline arrow → accent progress ring → solid accent arrow),
// the small row glyphs (accent arrow when downloaded, ring while downloading). Spotify iOS:
// entity action row and the arrow before a row's artist line.
package app.spotless.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.spotless.app.AppModel
import app.spotless.app.DownloadState
import app.spotless.core.BrowseItem
import app.spotless.design.Button
import app.spotless.design.Haptics
import app.spotless.design.Palette
import app.spotless.design.SFSymbol
import app.spotless.design.Space
import app.spotless.design.SymbolWeight
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.design.easeOut
import app.spotless.design.linear
import kotlinx.coroutines.launch
import kotlin.math.max

/**
 * Entity-page download toggle. Tap downloads; tap when on asks "Remove from Downloads?"; tap when
 * some songs failed (and nothing is still going) retries them (`downloads_retry`).
 */
@Composable
fun DownloadButton(item: BrowseItem, modifier: Modifier = Modifier, size: Dp = 26.dp) {
    val app = LocalAppModel.current
    val state = app.downloads.state(item.id)
    Button({ if (state is DownloadState.Failed) retryDownloads(app) else toggleDownload(app, item) },
        modifier.testTag("download-button").semantics { contentDescription = stateLabel(state) }, style = PressScale(scale = 0.9f)) {
        DownloadGlyph(state = state, size = size)
    }
}

private fun stateLabel(s: DownloadState): String = when (s) {
    DownloadState.None -> "Download"
    is DownloadState.Downloading -> "Downloading"
    DownloadState.Done -> "Remove download"
    is DownloadState.Failed -> if (s.count == 1) "1 song didn't download. Retry" else "${s.count} songs didn't download. Retry"
}

/** The toggle's look for a state: outline arrow, accent progress ring, solid accent arrow, retry. */
@Composable
fun DownloadGlyph(state: DownloadState, modifier: Modifier = Modifier, size: Dp = 26.dp) {
    // Each kind of state cross-fades into the next (iOS: easeOut 0.2 s); the ring itself animates its arc.
    val kind = when (state) { DownloadState.None -> 0; is DownloadState.Downloading -> 1; DownloadState.Done -> 2; is DownloadState.Failed -> 3 }
    Crossfade(kind, modifier.size(size), animationSpec = easeOut(0.2), label = "download") { k ->
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            when (k) {
                0 -> Icon("arrow-circle-down", size = size, tint = Palette.subdued)
                1 -> {
                    ProgressRing(fraction = (state as? DownloadState.Downloading)?.fraction ?: 1.0, modifier = Modifier.size(size - 3.dp), lineWidth = 2.2.dp)
                    SFSymbol("arrow.down", size = size * 0.38f, weight = SymbolWeight.bold, tint = Palette.accent)
                }
                2 -> Box(Modifier.size(size - 2.dp).clip(CircleShape).background(Palette.accent), contentAlignment = Alignment.Center) {
                    SFSymbol("arrow.down", size = size * 0.42f, weight = SymbolWeight.bold, tint = Color.Black)
                }
                else -> Icon("arrow-clockwise", size = size, tint = Palette.text)
            }
        }
    }
}

/** Retry every failed download, with a word either way. */
fun retryDownloads(app: AppModel) {
    Haptics.impact(Haptics.Style.light)
    val t = app.downloads.retry()
    app.scope.launch { if (t.await()) app.showToast("Trying the downloads again") }
}

/** "N songs didn't download · Retry": drop it into a downloads or storage page. Hidden when nothing failed. */
@Composable
fun DownloadsRetryRow(modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    val n = app.downloads.failedCount
    if (n > 0) {
        Row(modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = Space.gutter),
            horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
            Icon("info", size = 20.dp, tint = Palette.subdued)
            Text(if (n == 1) "1 song didn't download" else "$n songs didn't download", Modifier.weight(1f), font = Typo.font(14), color = Palette.subdued)
            // `Spacer()`: the HStack's spacing before it, and its own 8 pt minimum.
            Spacer(Modifier.width(8.dp))
            Button({ retryDownloads(app) }, Modifier.testTag("downloads-retry")) {
                Text("Retry", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
            }
        }
    }
}

/** Accent arc over a grey track (starts at 12 o'clock). */
@Composable
fun ProgressRing(fraction: Double, modifier: Modifier = Modifier, lineWidth: Dp = 2.dp) {
    val f by animateFloatAsState(max(0.02, fraction).toFloat(), linear(0.3), label = "ring")
    Canvas(modifier) {
        val w = lineWidth.toPx()
        // SwiftUI strokes centred on the circle's edge.
        drawCircle(Palette.subdued.copy(alpha = 0.45f), radius = size.minDimension / 2, style = Stroke(w))
        drawArc(Palette.accent, -90f, 360f * f, false, Offset.Zero, Size(size.width, size.height), style = Stroke(w, cap = StrokeCap.Round))
    }
}

@Composable
private fun DownloadedDot(modifier: Modifier = Modifier) {
    Box(modifier.size(13.dp).clip(CircleShape).background(Palette.accent).semantics { contentDescription = "Downloaded" }, contentAlignment = Alignment.Center) {
        SFSymbol("arrow.down", size = 7.5.dp, weight = SymbolWeight.bold, tint = Color.Black)
    }
}

/** The 14 pt glyph before a row's subtitle: accent arrow (downloaded) or a ring (downloading). */
@Composable
fun RowDownloadGlyph(videoId: String, modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    val p = app.downloads.active[videoId]
    if (app.downloads.isDownloaded(videoId)) {
        DownloadedDot(modifier)
    } else if (p != null) {
        ProgressRing(fraction = if (p.total > 0) p.done / p.total else 0.0, modifier = modifier.size(12.dp).semantics { contentDescription = "Downloading" }, lineWidth = 1.6.dp)
    }
}

/** The same glyph for a collection row in Your Library. */
@Composable
fun CollectionDownloadGlyph(id: String, modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    when (val s = app.downloads.state(id)) {
        DownloadState.None -> {}
        is DownloadState.Downloading -> ProgressRing(fraction = s.fraction, modifier = modifier.size(12.dp), lineWidth = 1.6.dp)
        DownloadState.Done -> DownloadedDot(modifier)
        is DownloadState.Failed -> Icon("info", modifier.semantics { contentDescription = "Some songs didn't download" }, fill = true, size = 13.dp, tint = Palette.subdued)
    }
}
