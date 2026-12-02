// Listening stats (the desktop's /stats, ui/src/routes/stats/+page.svelte): range chips, the
// headline numbers, Top artists / tracks / albums, then the activity charts. The core counts
// (`listening_stats {since}`); this page owns the calendar it draws against, as the desktop's
// `ui/src/lib/stats.ts` does (StatsMath below is that file in Kotlin). Everything stays on the phone.
// Reached from the side menu ("Listening stats"), Recents › Your top, and `spotless://stats`.
// iOS draws the charts with Swift Charts; here they are drawn on a Canvas with the same marks,
// axes, labels and sizes (measured on the iOS snapshots).
package app.spotless.screens

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.spotless.shell.chromeInsetBottom
import app.spotless.app.ConfirmRequest
import app.spotless.app.FriendlyError
import app.spotless.app.LocalAppModel
import app.spotless.app.Route
import app.spotless.components.Chip
import app.spotless.components.Icon
import app.spotless.components.MediaCard
import app.spotless.components.PlayCircleButton
import app.spotless.components.PressScale
import app.spotless.components.TrackRow
import app.spotless.core.BrowseItem
import app.spotless.core.BrowseKind
import app.spotless.core.CorePair
import app.spotless.core.ListeningStats
import app.spotless.core.PlayContext
import app.spotless.core.SongItem
import app.spotless.core.TopArtist
import app.spotless.design.ArtImage
import app.spotless.design.stroke
import app.spotless.design.Axis
import app.spotless.design.Button
import app.spotless.design.Color
import app.spotless.design.Capsule
import app.spotless.design.ContinuousRoundedRectangle
import app.spotless.design.Divider
import app.spotless.design.ForegroundStyle
import app.spotless.design.LazyHStack
import app.spotless.design.LazyVStack
import app.spotless.design.Motion
import app.spotless.design.Oklab
import app.spotless.design.Palette
import app.spotless.design.PlainButtonStyle
import app.spotless.design.Radius
import app.spotless.design.Refreshable
import app.spotless.design.RoundedRectangle
import app.spotless.design.ScrollView
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.design.opacity
import app.spotless.design.shadow
import app.spotless.design.textStyle
import app.spotless.shell.chromeHeight
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.text.DateFormatSymbols
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class StatsRange {
    week, month, year, all;

    val rawValue: String get() = name
    val label: String
        get() = when (this) { week -> "Last 7 days"; month -> "Last 30 days"; year -> "Last 12 months"; all -> "All time" }
    val phrase: String
        get() = when (this) { week -> "this week"; month -> "this month"; year -> "this year"; all -> "of all time" }
}

/// Kept for the session: whoever checks the month comes back to the month. (Swift: `StatsView.lastRange`.)
private var lastRange: StatsRange = StatsRange.month

/// Swift's `.rounded()`: to the nearest, halves away from zero.
internal fun Double.rounded(): Double = if (this < 0) -floor(-this + 0.5) else floor(this + 0.5)

/// Swift's `Int.formatted()`: grouped for the locale ("1,234").
private fun Int.formatted(): String = NumberFormat.getIntegerInstance().format(this)

/// `Date.formatted(.dateTime…)`: the locale's pattern for an ICU skeleton ("MMMd" → "Oct 18").
private fun Date.formatted(skeleton: String): String {
    val locale = Locale.getDefault()
    return SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(this)
}

/// `.formatted(.percent.precision(.fractionLength(0)))`.
private fun percent(x: Double): String = "${Math.rint(x * 100).toInt()}%"

@Composable
fun StatsView() {
    val app = LocalAppModel.current
    val scope = rememberCoroutineScope()
    var range by remember { mutableStateOf(lastRange) }
    var shown by remember { mutableStateOf(lastRange) }
    var stats by remember { mutableStateOf<ListeningStats?>(null) }
    var failed by remember { mutableStateOf(false) }
    var allTracks by remember { mutableStateOf(false) }
    /// Artist photos (their page's avatar), asked once per visit.
    var photos by remember { mutableStateOf(mapOf<String, String>()) }

    suspend fun loadPhotos(artists: List<TopArtist>) {
        for (a in artists) {
            val id = a.id ?: continue
            if (!id.startsWith("UC") || photos[id] != null) continue
            val t = try { app.core.getArtist(id = id).thumbnail } catch (error: Throwable) { if (FriendlyError.isCancellation(error)) throw error; null }
            if (t != null) photos = photos + (id to t)
        }
    }

    suspend fun load(r: StatsRange) {
        try {
            val s = app.core.listeningStats(since = StatsMath.rangeStart(r))
            stats = s; shown = r; failed = false
            loadPhotos(s.topArtists)
        } catch (error: Throwable) {
            if (FriendlyError.isCancellation(error)) throw error
            if (stats == null) failed = true
        }
    }

    // MARK: actions

    /// Our own play count in the subtitle, as the desktop's Plays column.
    fun topSongs(s: ListeningStats): List<SongItem> =
        s.topSongs.map { t -> t.song.copy(playCount = "${t.plays.formatted()} play${if (t.plays == 1) "" else "s"}") }

    val context = PlayContext(kind = PlayContext.Kind.song, id = null, title = "Top tracks ${shown.phrase}")
    val playingTop = app.player.hasTrack && app.player.queue.sourceName == context.title

    fun playTop(at: Int = 0) {
        val s = stats ?: return
        if (s.topSongs.isEmpty()) return
        if (playingTop && at == 0) { app.player.togglePause(); return }
        app.player.play(topSongs(s), at = at, context = context)
    }

    fun clearHistory() {
        app.confirm = ConfirmRequest(title = "Clear listening history?",
                                     message = "This forgets every play counted on this phone. Your stats, Your Rotation and recommendations start over. This can't be undone.",
                                     action = "Clear") {
            scope.launch {
                try {
                    app.core.clearListeningHistory()
                    app.homeSerial += 1
                    app.showToast("Listening history cleared")
                    load(range)
                } catch (error: Throwable) {
                    if (FriendlyError.isCancellation(error)) throw error
                    app.showToast("Couldn't clear your listening history")
                }
            }
        }
    }

    // MARK: header

    /// The top artist's picture (round), else the top song's cover.
    val artistImage: String? = stats?.topArtists?.firstOrNull()?.let { a -> a.id?.let { photos[it] } ?: a.thumbnail }
    val headerImage: String? = artistImage ?: stats?.topSongs?.firstOrNull()?.song?.thumbnail

    @Composable
    fun header() {
        Row(Modifier.padding(horizontal = Space.gutter).padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.Bottom) {
            val img = headerImage
            val shape = if (img == null || artistImage != null) CircleShape else ContinuousRoundedRectangle(Radius.s)
            Box(Modifier.shadow(Color.Black.opacity(0.4), radius = 12.dp, y = 6.dp, shape = shape).size(112.dp)) {
                if (img != null) {
                    ArtImage(url = img, modifier = Modifier.fillMaxSize(), px = 360, radius = Radius.s, circle = artistImage != null)
                } else {
                    Box(Modifier.fillMaxSize().background(Palette.elevatedHighlight, CircleShape), contentAlignment = Alignment.Center) {
                        Icon("chart-bar", size = 44.dp, tint = Palette.subdued)
                    }
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text("Listening stats", Modifier.semantics { heading() }, font = Typo.font(28, Typo.Weight.bold), lineLimit = 2, minimumScaleFactor = 0.8f)
                val s = stats
                if (s != null && s.firstAt != null) {
                    Text("${StatsMath.listened(s.secs)} • ${s.plays.formatted()} plays", font = Typo.font(13), color = Palette.meta, lineLimit = 2)
                }
            }
        }
    }

    @Composable
    fun chips() {
        Row(Modifier.padding(vertical = Space.l), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
            ScrollView(Modifier.weight(1f), axis = Axis.horizontal) {
                Row(Modifier.padding(start = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    for (r in StatsRange.entries) {
                        Chip(title = r.label, modifier = Modifier.testTag("stats-range-${r.rawValue}"), selected = range == r) {
                            range = r; lastRange = r
                        }
                    }
                }
            }
            if (!(stats?.topSongs?.isEmpty() ?: true)) {
                PlayCircleButton(playing = playingTop && !app.player.paused,
                    modifier = Modifier.padding(end = Space.gutter).semantics { contentDescription = "Play your top tracks" }) { playTop() }
            }
        }
    }

    // MARK: body

    @Composable
    fun tile(value: String, label: String, modifier: Modifier = Modifier, hint: String? = null) {
        Column(
            modifier.testTag("stats-tile").semantics(mergeDescendants = true) { }.background(Palette.highlight, RoundedRectangle(Radius.l)).padding(Space.m).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(value, font = Typo.font(20, Typo.Weight.bold).monospacedDigit(), lineLimit = 1, minimumScaleFactor = 0.6f)
            Row {
                Text(label, font = Typo.font(12), color = Palette.subdued, lineLimit = 1)
                if (hint != null) Text(" • $hint", Modifier.weight(1f, fill = false), font = Typo.font(12), color = Palette.meta, lineLimit = 1, minimumScaleFactor = 0.85f)
            }
        }
    }

    @Composable
    fun sectionHeader(title: String, modifier: Modifier = Modifier, note: String? = null) {
        Column(modifier.padding(horizontal = Space.gutter).padding(top = Space.xl).padding(bottom = Space.m), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, Modifier.semantics { heading() }, font = Typo.font(20, Typo.Weight.bold), lineLimit = 1, minimumScaleFactor = 0.8f)
            if (note != null) Text(note, font = Typo.font(13), color = Palette.subdued)
        }
    }

    @Composable
    fun artistShelf(artists: List<TopArtist>) {
        LazyHStack(contentPadding = PaddingValues(horizontal = Space.gutter), spacing = Space.l) {
            items(artists) { a ->
                Button({ a.id?.let { app.router.push(Route.Artist(it)) } }, Modifier.testTag("stats-artist"), style = PressScale(), enabled = a.id != null) {
                    MediaCard(title = a.name, subtitle = "${a.plays.formatted()} play${if (a.plays == 1) "" else "s"}",
                              thumbnail = a.id?.let { photos[it] } ?: a.thumbnail, circle = true, size = 136.dp)
                }
            }
        }
    }

    @Composable
    fun footer(s: ListeningStats) {
        Column(Modifier.padding(horizontal = Space.gutter).padding(top = Space.xxl), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            Divider()
            val since = s.firstAt?.let { " since " + DateFormat.getDateInstance(DateFormat.LONG).format(Date(it * 1000)) } ?: ""
            Text("Counted on this phone only$since.", font = Typo.font(13), color = Palette.subdued)
            Button(::clearHistory, Modifier.testTag("stats-clear-history"), style = PlainButtonStyle) {
                Box(Modifier.stroke(1.dp, Palette.dim, Capsule).height(36.dp).padding(horizontal = Space.l), contentAlignment = Alignment.Center) {
                    Text("Clear listening history", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                }
            }
        }
    }

    @Composable
    fun filled(s: ListeningStats) {
        val delta = StatsMath.change(s.secs, s.prevSecs)
        Column(Modifier.padding(horizontal = Space.gutter), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                tile(StatsMath.listened(s.secs), "Listening time", Modifier.weight(1f),
                     hint = delta?.let { if (shown == StatsRange.all) null else "${if (it > 0) "+" else ""}$it%" })
                tile(s.plays.formatted(), "Plays", Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                tile(s.songs.formatted(), "Songs", Modifier.weight(1f), hint = if (shown != StatsRange.all && s.newSongs > 0) "${s.newSongs.formatted()} new" else null)
                tile("${s.streak.formatted()} day${if (s.streak == 1) "" else "s"}", "Streak", Modifier.weight(1f),
                     hint = if ((s.bestStreak ?: 0) > s.streak) "best ${(s.bestStreak ?: 0).formatted()}" else null)
            }
        }
        if (s.plays == 0) {
            Text("Nothing played in this period. Try a longer range.", Modifier.padding(horizontal = Space.gutter).padding(top = Space.l), font = Typo.font(14), color = Palette.subdued)
        }
        if (s.topArtists.isNotEmpty()) {
            sectionHeader("Top artists ${shown.phrase}", note = "Only visible to you")
            artistShelf(s.topArtists)
        }
        if (s.topSongs.isNotEmpty()) {
            Row(verticalAlignment = Alignment.Bottom) {
                sectionHeader("Top tracks ${shown.phrase}", Modifier.weight(1f), note = "Only visible to you")
                if (s.topSongs.size > 4) {
                    Button({ allTracks = !allTracks }, Modifier.padding(end = Space.gutter).padding(bottom = Space.m).testTag("stats-tracks-toggle")) {
                        Text(if (allTracks) "Show less" else "Show all", font = Typo.metaBold, color = Palette.subdued)
                    }
                }
            }
            val songs = topSongs(s)
            Column(Modifier.animateContentSize(Motion.quick())) {
                songs.take(if (allTracks) songs.size else 4).forEachIndexed { i, song ->
                    TrackRow(song = song, index = i + 1, showPlays = true, context = context) { playTop(at = i) }
                }
            }
        }
        if (s.topAlbums.isNotEmpty()) {
            sectionHeader("Top albums ${shown.phrase}")
            CardShelf(items = s.topAlbums.map {
                BrowseItem(kind = BrowseKind.album, id = it.id, title = it.title,
                           subtitle = listOf(it.artist, StatsMath.listened(it.secs)).filter { x -> x.isNotEmpty() }.joinToString(" • "),
                           thumbnail = it.thumbnail)
            })
        }
        val pods = s.topPodcasts
        if (!pods.isNullOrEmpty()) {
            val n = s.episodes ?: 0
            sectionHeader("Top podcasts ${shown.phrase}",
                          note = "${StatsMath.listened(s.podcastSecs ?: 0)} • ${n.formatted()} episode${if (n == 1) "" else "s"}")
            CardShelf(items = pods.map {
                BrowseItem(kind = BrowseKind.podcast, id = it.id ?: "", title = it.name,
                           subtitle = "${StatsMath.listened(it.secs)} • ${it.plays.formatted()} play${if (it.plays == 1) "" else "s"}",
                           thumbnail = it.thumbnail)
            }, modifier = Modifier.testTag("stats-podcasts"))
        }
        if (s.plays > 0) {
            StatsActivity(stats = s, range = shown)
        }
        footer(s)
    }

    @Composable
    fun content() {
        val s = stats
        if (s != null) {
            if (s.firstAt == null) {
                Column(Modifier.padding(top = Space.xxl).padding(horizontal = Space.xxl).fillMaxWidth().testTag("stats-empty").semantics(mergeDescendants = true) { },
                    verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon("chart-bar", size = 48.dp, tint = Palette.subdued)
                    Text("Your stats will appear here", font = Typo.font(18, Typo.Weight.bold))
                    Text("Play some music and we'll count your top artists, tracks and listening time. Everything stays on this phone.",
                        font = Typo.font(14), color = Palette.subdued, textAlign = TextAlign.Center)
                }
            } else {
                filled(s)
            }
        } else {
            EntityLoadState(failed = failed) { scope.launch { load(range) } }
        }
    }

    ForegroundStyle(Palette.text) {
        Box(Modifier.fillMaxSize().background(Palette.base).testTag("stats-page")) {
            Box(Modifier.fillMaxWidth().height(320.dp).background(Brush.verticalGradient(Oklab.gradient(listOf(Color(hex = "#1e3264"), Palette.base)))))
            Refreshable({ load(range) }) {
                val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                LazyVStack(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = top, bottom = Space.xl + chromeInsetBottom())) {
                    item {
                        Row(Modifier.padding(horizontal = Space.s + 2.dp).height(44.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { BackButton() }
                    }
                    item { header() }
                    item { chips() }
                    item { Column(Modifier.fillMaxWidth()) { content() } }
                }
            }
        }
    }
    // A song's time is settled when the next one starts: refresh on each new song and range switch.
    LaunchedEffect("${range.rawValue}#${app.player.now?.videoId ?: ""}") { load(range) }
}

// MARK: activity charts

/// "Activity" (a bar per day, or per month for a year) and "When you listen" (the four parts of
/// the day as a donut, and the week's hours as a heatmap).
@Composable
fun StatsActivity(stats: ListeningStats, range: StatsRange, modifier: Modifier = Modifier, now: Date = remember { Date() }) {
    val bars = remember(stats.days, range, now) { StatsMath.bars(stats.days, range, now = now) }
    val monthly = bars.firstOrNull()?.key?.length == 7
    val average = if (bars.isEmpty()) 0 else stats.secs / bars.size
    val peak = bars.maxByOrNull { it.secs }?.takeIf { it.secs > 0 }

    @Composable
    fun title(t: String, modifier: Modifier = Modifier) {
        Text(t, modifier.padding(top = Space.xl).padding(bottom = Space.xs).semantics { heading() }, font = Typo.font(20, Typo.Weight.bold))
    }

    fun summary(monthly: Boolean, average: Int, peak: StatsMath.Bar?): String {
        var s = "${if (monthly) "Monthly" else "Daily"} average ${StatsMath.listened(average)}"
        if (peak != null) {
            val `when` = if (monthly) peak.date.formatted("MMMMy") else peak.date.formatted("EEEMMMd")
            s += " • busiest ${if (monthly) "month" else "day"} $`when` (${StatsMath.listened(peak.secs)})"
        }
        return s
    }

    Column(modifier.padding(horizontal = Space.gutter)) {
        title("Activity")
        Text(summary(monthly = monthly, average = average, peak = peak), Modifier.padding(bottom = Space.l), font = Typo.font(13), color = Palette.subdued)
        ActivityChart(bars = bars, monthly = monthly, peak = peak?.key,
            modifier = Modifier.fillMaxWidth().height(160.dp).testTag("stats-activity-chart")
                .semantics { contentDescription = "Listening time per ${if (monthly) "month" else "day"}" })

        title("When you listen", Modifier.padding(top = Space.xl))
        StatsMath.busiest(stats.hours)?.let { b ->
            Text("Mostly on ${StatsMath.weekdayName(b.day)}s, around ${StatsMath.hourName(b.hour)}", Modifier.padding(bottom = Space.l), font = Typo.font(13), color = Palette.subdued)
        }
        StatsDayparts(hours = stats.hours, modifier = Modifier.padding(bottom = Space.xl))
        StatsHeatmap(hours = stats.hours)
    }
}

/**
 * The Swift Charts bar chart: `BarMark(x: day or month, y: minutes)`, corner radius 2, the busiest
 * bar in the accent and the rest at 45 %; a leading y axis (grid lines, "25 min" labels at 10 pt)
 * and date labels under the plot (about 5 for days, 6 for months).
 */
@Composable
private fun ActivityChart(bars: List<StatsMath.Bar>, monthly: Boolean, peak: String?, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val style = Typo.font(10).textStyle(Palette.subdued)
    val top = bars.maxOfOrNull { it.secs / 60.0 } ?: 0.0
    val yTicks = remember(top) { ChartAxis.yTicks(top) }
    val xTicks = remember(bars, monthly) { ChartAxis.xTicks(bars, monthly, desiredCount = if (monthly) 6 else 5) }
    val yLabels = remember(yTicks) { yTicks.map { StatsMath.listened((it * 60).toInt()) } }
    val xLabels = remember(xTicks, bars, monthly) { xTicks.map { bars[it].date.formatted(if (monthly) "MMM" else "MMMd") } }
    Canvas(modifier) {
        val yLayouts = yLabels.map { measurer.measure(it, style, maxLines = 1) }
        // The y labels' column, 5 pt from the plot; the date labels' band is 16 pt.
        val axisW = (yLayouts.maxOfOrNull { it.size.width } ?: 0) + 5.dp.toPx()
        val plotW = size.width - axisW
        val plotH = size.height - 16.dp.toPx()
        val yMax = yTicks.last().takeIf { it > 0 } ?: 1.0
        fun y(v: Double): Float = (plotH * (1 - v / yMax)).toFloat()
        for ((i, t) in yTicks.withIndex()) {
            val gy = y(t)
            drawLine(Palette.border, Offset(axisW, gy), Offset(size.width, gy), strokeWidth = 0.5.dp.toPx())
            val l = yLayouts[i]
            drawText(l, topLeft = Offset(axisW - 5.dp.toPx() - l.size.width, gy - l.size.height / 2f))
        }
        if (bars.isEmpty()) return@Canvas
        val slot = plotW / bars.size
        val barW = slot * 0.7f
        val r = 2.dp.toPx()
        for ((i, b) in bars.withIndex()) {
            if (b.secs <= 0) continue
            val x = axisW + i * slot + (slot - barW) / 2
            val topY = y(b.secs / 60.0)
            val c = CornerRadius(min(r, min(barW, plotH - topY) / 2))
            val path = Path().apply { addRoundRect(RoundRect(Rect(x, topY, x + barW, plotH), topLeft = c, topRight = c)) }
            drawPath(path, if (b.key == peak) Palette.accent else Palette.accent.opacity(0.45))
        }
        for ((n, i) in xTicks.withIndex()) {
            val l = measurer.measure(xLabels[n], style, maxLines = 1)
            drawText(l, topLeft = Offset(axisW + i * slot + 3.5.dp.toPx(), plotH + (16.dp.toPx() - l.size.height) / 2f + 2.dp.toPx()))
        }
    }
}

/// The axis marks Swift Charts picks on its own, reproduced: "nice" steps for minutes, and date
/// labels on week starts / every other month.
internal object ChartAxis {
    /// Ticks from 0 up to the first one at or above `top`, at most four of them (160 pt of chart).
    fun yTicks(top: Double): List<Double> {
        if (!(top > 0)) return listOf(0.0)
        var mag = 10.0.pow(floor(log10(top)) - 1)
        while (true) {
            for (m in doubleArrayOf(1.0, 2.0, 2.5, 5.0)) {
                val step = m * mag
                if (m == 2.5 && step < 10) continue
                val n = ceil(top / step - 1e-9).toInt()
                if (n <= 3) return (0..n).map { it * step }
            }
            mag *= 10
        }
    }

    /// Indices of the bars that carry a date label: the stride whose count is nearest `desiredCount`.
    fun xTicks(bars: List<StatsMath.Bar>, monthly: Boolean, desiredCount: Int, calendar: Calendar = Calendar.getInstance()): List<Int> {
        if (bars.isEmpty()) return emptyList()
        val cal = calendar.clone() as Calendar
        fun field(b: StatsMath.Bar, f: Int): Int { cal.time = b.date; return cal.get(f) }
        val options: List<List<Int>> = if (monthly) {
            listOf(1, 2, 3, 6, 12).map { k -> bars.indices.filter { field(bars[it], Calendar.MONTH) % k == 0 } }
        } else {
            val weeks = bars.indices.filter { field(bars[it], Calendar.DAY_OF_WEEK) == cal.firstDayOfWeek }
            listOf(
                bars.indices.toList(),
                bars.indices.filter { it % 2 == 0 },
                weeks,
                weeks.filterIndexed { n, _ -> n % 2 == 0 },
                bars.indices.filter { field(bars[it], Calendar.DAY_OF_MONTH) == 1 },
            )
        }
        return options.filter { it.isNotEmpty() }.minByOrNull { abs(it.size - desiredCount) * 2 + if (it.size > desiredCount) 1 else 0 } ?: listOf(0)
    }
}

/// Morning, afternoon, evening and night as a donut: the part with the most listening named in
/// its middle, each part's share beside it.
@Composable
fun StatsDayparts(hours: List<Int>, modifier: Modifier = Modifier) {
    val secs = StatsMath.dayparts(hours)
    val total = max(1, secs.values.sum())
    val top = StatsMath.Daypart.entries.maxByOrNull { secs[it] ?: 0 } ?: StatsMath.Daypart.evening
    val share = { p: StatsMath.Daypart -> (secs[p] ?: 0).toDouble() / total }
    Row(
        modifier.testTag("stats-dayparts").semantics(mergeDescendants = true) { }.fillMaxWidth().background(Palette.highlight, RoundedRectangle(Radius.xl)).padding(Space.l),
        horizontalArrangement = Arrangement.spacedBy(Space.xl), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(136.dp), contentAlignment = Alignment.Center) {
            // `SectorMark(angle:, innerRadius: .ratio(0.62), angularInset: 1.5).cornerRadius(4)`, from 12 o'clock, clockwise.
            Canvas(Modifier.fillMaxSize()) {
                val outer = size.minDimension / 2
                val inner = outer * 0.62f
                var a = -90.0
                for (p in StatsMath.Daypart.entries) {
                    val sweep = 360.0 * (secs[p] ?: 0) / total
                    if (sweep > 0) sector(center, outer, inner, a, a + sweep, inset = 1.5.dp.toPx(), corner = 4.dp.toPx())?.let { drawPath(it, StatsDayparts.color(p)) }
                    a += sweep
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(percent(share(top)), font = Typo.font(22, Typo.Weight.bold))
                Text(top.title, font = Typo.font(12), color = Palette.subdued)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            for (p in StatsMath.Daypart.entries) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(StatsDayparts.color(p), RoundedRectangle(3.dp)))
                    Text(p.title, Modifier.weight(1f), font = Typo.font(13), color = Palette.subdued, lineLimit = 1)
                    Spacer(Modifier.width(Space.s))
                    Text(percent(share(p)), font = Typo.font(13, Typo.Weight.bold).monospacedDigit())
                }
            }
        }
    }
}

object StatsDayparts {
    /// Four shades of the accent: light at dawn, the accent itself in the afternoon, darkest at night.
    fun color(p: StatsMath.Daypart): Color = when (p) {
        StatsMath.Daypart.morning -> Color(hex = "#ffa3c4")
        StatsMath.Daypart.afternoon -> Palette.accent
        StatsMath.Daypart.evening -> Color(hex = "#b81f58")
        StatsMath.Daypart.night -> Color(hex = "#6e1238")
    }
}

/**
 * One donut slice between `from` and `to` (degrees, clockwise from 3 o'clock): each straight edge
 * moved `inset` in from its radius (so the gap between slices is even), corners rounded by
 * `corner`. Null when the slice is too thin to draw.
 */
private fun sector(center: Offset, outer: Float, inner: Float, from: Double, to: Double, inset: Float, corner: Float): Path? {
    var rc = min(corner, (outer - inner) / 2)
    val span = Math.toRadians(to - from)
    fun bend(r: Float, c: Float, outside: Boolean): Double = asin(((inset + c) / (if (outside) r - c else r + c)).toDouble().coerceIn(-1.0, 1.0))
    // A full circle has no edges to move in.
    if (to - from >= 359.999) {
        return Path().apply {
            fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
            addOval(Rect(center, outer)); addOval(Rect(center, inner))
        }
    }
    while (rc > 0.25f && span <= 2 * bend(inner, rc, outside = false)) rc /= 2
    val dOut = bend(outer, rc, outside = true)
    val dIn = bend(inner, rc, outside = false)
    if (span <= 2 * dIn || span <= 2 * dOut) return null
    val a0 = Math.toRadians(from); val a1 = Math.toRadians(to)
    fun deg(rad: Double): Float = Math.toDegrees(rad).toFloat()
    fun at(r: Float, a: Double) = Offset(center.x + r * kotlin.math.cos(a).toFloat(), center.y + r * kotlin.math.sin(a).toFloat())
    val p = Path()
    // Outer arc, then the corner onto the far edge.
    p.arcTo(Rect(center, outer), deg(a0 + dOut), deg(span - 2 * dOut), forceMoveTo = true)
    p.arcTo(Rect(at(outer - rc, a1 - dOut), rc), deg(a1 - dOut), 90f + deg(dOut), forceMoveTo = false)
    // Down the far edge, round onto the inner arc, back along it.
    p.arcTo(Rect(at(inner + rc, a1 - dIn), rc), deg(a1) + 90f, 90f - deg(dIn), forceMoveTo = false)
    p.arcTo(Rect(center, inner), deg(a1 - dIn), -deg(span - 2 * dIn), forceMoveTo = false)
    // Up the near edge.
    p.arcTo(Rect(at(inner + rc, a0 + dIn), rc), deg(a0 + dIn) + 180f, 90f - deg(dIn), forceMoveTo = false)
    p.arcTo(Rect(at(outer - rc, a0 + dOut), rc), deg(a0) - 90f, 90f + deg(dOut), forceMoveTo = false)
    p.close()
    return p
}

/// A week of hours, one cell per weekday and hour, shaded by how much was heard then. Rows run
/// Monday to Sunday.
@Composable
fun StatsHeatmap(hours: List<Int>, modifier: Modifier = Modifier) {
    val rows = listOf(1, 2, 3, 4, 5, 6, 0)
    val shades = listOf(Color.White.opacity(0.06), Palette.accent.opacity(0.25), Palette.accent.opacity(0.5), Palette.accent.opacity(0.75), Palette.accent)
    val maxSecs = hours.maxOrNull() ?: 0
    Column(modifier.testTag("stats-heatmap").clearAndSetSemantics { contentDescription = "Listening by weekday and hour" }, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        for (d in rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(StatsMath.weekdayName(d, short = true), Modifier.width(28.dp), font = Typo.font(10), color = Palette.subdued, lineLimit = 1)
                for (h in 0 until 24) {
                    val secs = hours.getOrElse(d * 24 + h) { 0 }
                    Box(Modifier.weight(1f).aspectRatio(1f).background(shades[StatsMath.heat(secs, maxSecs)], RoundedCornerShape(2.dp)))
                }
            }
        }
        Row(Modifier.padding(top = 2.dp)) {
            Spacer(Modifier.size(width = 30.dp, height = 1.dp))
            for (h in listOf(0, 6, 12, 18)) {
                Text(StatsMath.hourName(h), Modifier.weight(1f), font = Typo.font(10), color = Palette.subdued, lineLimit = 1)
            }
        }
        FontStyle(Typo.font(10), Palette.subdued) {
            Row(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                Text("Less")
                for (i in 0 until 5) Box(Modifier.size(10.dp).background(shades[i], RoundedCornerShape(2.dp)))
                Text("More")
            }
        }
    }
}

// MARK: the calendar (ui/src/lib/stats.ts)

object StatsMath {
    private fun startOfDay(d: Date, calendar: Calendar): Calendar = (calendar.clone() as Calendar).apply {
        time = d
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }

    /// Where a range starts, unix secs, local time: the last 7 or 30 days counting today, the last
    /// 12 months counting this one, or everything (0). Always runs to now.
    fun rangeStart(r: StatsRange, now: Date = Date(), calendar: Calendar = Calendar.getInstance()): Long {
        val start = startOfDay(now, calendar)
        when (r) {
            StatsRange.week -> start.add(Calendar.DAY_OF_MONTH, -6)
            StatsRange.month -> start.add(Calendar.DAY_OF_MONTH, -29)
            StatsRange.year -> { start.set(Calendar.DAY_OF_MONTH, 1); start.add(Calendar.MONTH, -11) }
            StatsRange.all -> return 0
        }
        return start.timeInMillis / 1000
    }

    data class Bar(
        /// `2026-10-17`, or `2026-10` for a month.
        val key: String,
        /// Its first moment, local.
        val date: Date,
        val secs: Int,
    )

    /// All time draws days until the history is about three months long, months after that.
    const val dailyUpTo = 92

    /// One bar per day of the window, or per month for a year and a long all time, with nothing
    /// left out: a day without a play is a bar of zero. `days` holds only the days that had something.
    fun bars(days: List<CorePair<String, Int>>, range: StatsRange, now: Date = Date(), calendar: Calendar = Calendar.getInstance()): List<Bar> {
        val first: Date = if (range == StatsRange.all) {
            days.firstOrNull()?.let { dayDate(it.first, calendar) } ?: now
        } else {
            Date(rangeStart(range, now = now, calendar = calendar) * 1000)
        }
        val monthly = range == StatsRange.year || (range == StatsRange.all && (now.time - first.time) / 1000.0 / 86_400 > dailyUpTo)
        val secs = HashMap<String, Int>()
        for (d in days) { val k = if (monthly) d.first.take(7) else d.first; secs[k] = (secs[k] ?: 0) + d.second }
        val out = ArrayList<Bar>()
        val at = startOfDay(first, calendar)
        if (monthly) at.set(Calendar.DAY_OF_MONTH, 1)
        while (at.time <= now) {
            val y = at.get(Calendar.YEAR); val m = at.get(Calendar.MONTH) + 1; val d = at.get(Calendar.DAY_OF_MONTH)
            val key = if (monthly) String.format(Locale.US, "%04d-%02d", y, m) else String.format(Locale.US, "%04d-%02d-%02d", y, m, d)
            out.add(Bar(key = key, date = at.time, secs = secs[key] ?: 0))
            at.add(if (monthly) Calendar.MONTH else Calendar.DAY_OF_MONTH, 1)
        }
        return out
    }

    private fun dayDate(key: String, calendar: Calendar): Date? {
        val p = key.split("-").mapNotNull { it.toIntOrNull() }
        if (p.size != 3) return null
        return (calendar.clone() as Calendar).apply { clear(); set(p[0], p[1] - 1, p[2]) }.time
    }

    /// "4 hr 12 min", "35 min", "0 min": rounded to the minute.
    fun listened(secs: Int): String {
        val mins = (secs / 60.0).rounded().toInt()
        val h = mins / 60; val m = mins % 60
        if (h == 0) return unit(m, hours = false)
        return if (m == 0) unit(h, hours = true) else "${unit(h, hours = true)} ${unit(m, hours = false)}"
    }

    /// `Measurement(value:unit:).formatted(.measurement(width: .abbreviated))`: the locale's short unit.
    private fun unit(v: Int, hours: Boolean): String = try {
        MeasureFormat.getInstance(Locale.getDefault(), MeasureFormat.FormatWidth.SHORT).format(Measure(v, if (hours) MeasureUnit.HOUR else MeasureUnit.MINUTE))
    } catch (_: Throwable) {
        // No ICU (a plain JVM, the unit tests).
        "$v ${if (hours) "hr" else "min"}"
    }

    /// Percent change against the window before, or null when there's nothing before to compare.
    fun change(secs: Int, prev: Int?): Int? {
        if (prev == null || prev <= 0) return null
        return ((secs - prev).toDouble() / prev * 100).rounded().toInt()
    }

    data class Busiest(val day: Int, val hour: Int)

    /// The weekday (0 = Sunday) and the hour that hold the most listening, each summed on its own,
    /// so one long Friday night doesn't decide both. Null with nothing heard.
    fun busiest(hours: List<Int>): Busiest? {
        val at = { i: Int -> hours.getOrElse(i) { 0 } }
        val days = (0 until 7).map { d -> (0 until 24).sumOf { at(d * 24 + it) } }
        val byHour = (0 until 24).map { h -> (0 until 7).sumOf { at(it * 24 + h) } }
        if (days.none { it > 0 }) return null
        val top = { xs: List<Int> -> xs.indexOf(xs.max()) }
        return Busiest(top(days), top(byHour))
    }

    /// 0 for nothing, else 1-4 by the cell's share of the busiest one: the heatmap's five shades.
    fun heat(secs: Int, max: Int): Int =
        if (secs <= 0 || max <= 0) 0 else min(4, ceil(secs.toDouble() / max * 4).toInt())

    enum class Daypart {
        morning, afternoon, evening, night;

        val title: String
            get() = when (this) { morning -> "Morning"; afternoon -> "Afternoon"; evening -> "Evening"; night -> "Night" }

        companion object {
            /// The part a local hour falls in. Night runs past midnight.
            fun of(hour: Int): Daypart = when (hour) { in 5 until 12 -> morning; in 12 until 17 -> afternoon; in 17 until 22 -> evening; else -> night }
        }
    }

    /// The week's `hours` folded into seconds per part of the day.
    fun dayparts(hours: List<Int>): Map<Daypart, Int> {
        val out = linkedMapOf(Daypart.morning to 0, Daypart.afternoon to 0, Daypart.evening to 0, Daypart.night to 0)
        for ((i, s) in hours.withIndex()) { val p = Daypart.of(hour = i % 24); out[p] = (out[p] ?: 0) + s }
        return out
    }

    /// Weekday `d` (0 = Sunday): "Friday", or "Fri".
    fun weekdayName(d: Int, short: Boolean = false): String {
        val symbols = DateFormatSymbols.getInstance()
        val names = if (short) symbols.shortWeekdays else symbols.weekdays
        return names[(d % 7 + 7) % 7 + 1]
    }

    /// "9 PM" (or the locale's "21").
    fun hourName(h: Int): String {
        val d = Calendar.getInstance().apply { clear(); set(2026, 0, 4, h, 0) }.time
        val locale = Locale.getDefault()
        return SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "j"), locale).format(d)
    }
}
