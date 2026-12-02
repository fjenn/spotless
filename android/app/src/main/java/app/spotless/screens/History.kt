// Stream ios-p2: Recents (Spotify iOS: profile menu › Recents) and your listening stats.
// "Recently played" is the desktop's page: the contexts you played from as a card grid
// (`recent_play_contexts`), then the local listening history (`lib_recent_tracks`), newest first
// under day headers; "Your top" is the last four weeks (`listening_stats`): time listened, plays, top artists
// and top songs (Spotify's profile "Top artists / tracks this month"). Desktop: `/history` and
// `/stats` (iOS: StatsView, linked from "Your top"). Nothing here leaves the phone; Settings ›
// Privacy clears it.
package app.spotless.screens

import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.spotless.shell.chromeInsetBottom
import app.spotless.app.LocalAppModel
import app.spotless.app.Route
import app.spotless.components.Chip
import app.spotless.components.Icon
import app.spotless.components.MediaCard
import app.spotless.components.PressScale
import app.spotless.components.TrackRow
import app.spotless.core.ListeningStats
import app.spotless.core.PlayContext
import app.spotless.core.RecentPlayContext
import app.spotless.core.RecentTrack
import app.spotless.core.TopArtist
import app.spotless.core.likedPlaylistId
import app.spotless.design.ArtImage
import app.spotless.design.Button
import app.spotless.design.ForegroundStyle
import app.spotless.design.LazyVStack
import app.spotless.design.Metrics
import app.spotless.design.Motion
import app.spotless.design.Palette
import app.spotless.design.Radius
import app.spotless.design.Refreshable
import app.spotless.design.RoundedRectangle
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.floor
import kotlin.math.max
import app.spotless.app.Tab as AppTab

private val historyContext = PlayContext(kind = PlayContext.Kind.song, id = null, title = "Recents")

@Composable
fun HistoryView(tab: HistoryView.Tab = HistoryView.Tab.recents) {
    val app = LocalAppModel.current
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf(tab) }
    var rows by remember { mutableStateOf<List<RecentTrack>?>(null) }
    /// The albums, playlists and artists you played from (the desktop's card grid on top).
    var contexts by remember { mutableStateOf<List<RecentPlayContext>>(emptyList()) }
    var showAllContexts by remember { mutableStateOf(false) }
    var stats by remember { mutableStateOf<ListeningStats?>(null) }
    var failed by remember { mutableStateOf(false) }

    suspend fun load() {
        failed = false
        try {
            coroutineScope {
                val r = async { runCatching { app.core.recentTracks(limit = 200) } }
                val c = async { runCatching { app.core.recentPlayContexts(limit = 50) } }
                val s = async { runCatching { app.core.listeningStats(since = (System.currentTimeMillis() / 1000) - 28 * 86_400) } }
                contexts = c.await().getOrNull() ?: contexts
                rows = r.await().getOrThrow()
                stats = s.await().getOrThrow()
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            if (rows == null || stats == null) failed = true
        }
    }

    /// A context's page; radios and mixes open their radio page.
    fun open(c: RecentPlayContext) {
        when (c.kind) {
            "liked" -> app.router.push(Route.Liked)
            "album" -> app.router.push(Route.Album(c.id))
            "artist" -> app.router.push(Route.Artist(c.id))
            "podcast" -> app.router.push(Route.Show(c.id))
            "audiobook" -> app.router.push(Route.Audiobook(c.id))
            "daily_mix" -> app.router.push(Route.DailyMix(c.id, c.title, c.subtitle, c.thumbnail))
            "radio" -> app.router.push(Route.Radio(c.params ?: "song", c.id, c.title))
            "mix" -> app.router.push(Route.Radio("artist", c.id, c.title))
            else -> app.router.push(if (c.id == "EPISODES") Route.YourEpisodes else if (c.id == likedPlaylistId) Route.Liked else Route.Playlist(c.id))
        }
    }

    /// Two columns of the contexts you played from; six until "Show all" (the desktop's two rows).
    @Composable
    fun contextGrid() {
        val shown = if (showAllContexts) contexts else contexts.take(6)
        Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val w = floor((maxWidth - Space.gutter * 2 - Space.l).value / 2).dp
                val gridH by animateDpAsState(HistoryView.gridHeight(count = shown.size, screenWidth = maxWidth), Motion.quick(), label = "contexts")
                Box(Modifier.height(gridH).clipToBounds()) {
                    Column(Modifier.wrapContentHeight(Alignment.Top, unbounded = true).padding(horizontal = Space.gutter), verticalArrangement = Arrangement.spacedBy(Space.l)) {
                        for (pair in shown.distinct().chunked(2)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.Top) {
                                for (c in pair) {
                                    Button({ open(c) }, Modifier.testTag("history-context"), style = PressScale()) {
                                        MediaCard(title = c.title, subtitle = HistoryView.subtitle(c), thumbnail = c.thumbnail, circle = c.kind == "artist",
                                            size = w, liked = c.kind == "liked")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (contexts.size > 6 && !showAllContexts) {
                Button({ showAllContexts = true }, Modifier.padding(horizontal = Space.gutter).testTag("history-contexts-all")) {
                    Text("Show all", font = Typo.metaBold, color = Palette.subdued)
                }
            }
        }
    }

    // MARK: recently played

    fun LazyListScope.recents() {
        val rows = rows
        if (rows != null) {
            if (rows.isEmpty() && contexts.isEmpty()) {
                item {
                    EntityEmptyState(icon = "clock-counter-clockwise", title = "Nothing played yet",
                        line = "Albums, playlists, artists and songs you play will show up here.",
                        action = "Find something to play", onAction = { app.router.select(AppTab.search) },
                        modifier = Modifier.testTag("history-empty"))
                }
            } else {
                if (contexts.isNotEmpty()) item { contextGrid() }
                if (rows.isNotEmpty()) {
                    item {
                        Text("Songs", Modifier.padding(horizontal = Space.gutter).padding(top = Space.xl).semantics { heading() },
                            font = Typo.font(20, Typo.Weight.bold))
                    }
                }
                val songs = rows.map { it.song }
                for (day in HistoryView.days(rows)) {
                    item {
                        Text(day.title, Modifier.padding(horizontal = Space.gutter).padding(top = Space.l).padding(bottom = Space.xs).semantics { heading() },
                            font = Typo.font(16, Typo.Weight.bold))
                    }
                    items(day.indices.size) { n ->
                        val i = day.indices[n]
                        TrackRow(song = songs[i], context = historyContext) { app.player.play(songs, at = i, context = historyContext) }
                    }
                }
            }
        } else {
            item { EntityLoadState(failed = failed) { scope.launch { load() } } }
        }
    }

    // MARK: your top

    /// The full stats page: other ranges, top albums and when you listen.
    @Composable
    fun statsLink() {
        Button({ app.router.push(Route.Stats) }, Modifier.padding(horizontal = Space.gutter).padding(top = Space.s).testTag("history-stats-link"),
            style = PressScale(scale = 0.98f)) {
            Row(Modifier.fillMaxWidth().background(Palette.highlight, RoundedRectangle(Radius.l)).padding(Space.m),
                horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                Icon("chart-bar", size = 22.dp, tint = Palette.accent)
                Column(Modifier.weight(1f).padding(end = Space.m), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Listening stats", font = Typo.font(15, Typo.Weight.bold))
                    Text("Top tracks and albums, any range, and when you listen", font = Typo.font(12), color = Palette.subdued, lineLimit = 1)
                }
                Icon("caret-right", size = 16.dp, tint = Palette.subdued)
            }
        }
    }

    @Composable
    fun tile(value: String, label: String, modifier: Modifier) {
        Column(modifier.background(Palette.highlight, RoundedRectangle(Radius.s)).padding(Space.m), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(value, font = Typo.font(22, Typo.Weight.bold).monospacedDigit(), lineLimit = 1, minimumScaleFactor = 0.6f)
            Text(label, font = Typo.font(12), color = Palette.subdued, lineLimit = 1)
        }
    }

    @Composable
    fun header(title: String) {
        Text(title, Modifier.padding(horizontal = Space.gutter).padding(top = Space.xl).padding(bottom = Space.s).semantics { heading() },
            font = Typo.font(20, Typo.Weight.bold))
    }

    @Composable
    fun artistRow(rank: Int, a: TopArtist) {
        Button({ a.id?.let { id -> app.router.push(Route.Artist(id)) } }, Modifier.testTag("top-artist"), style = SettingsPressStyle, enabled = a.id != null) {
            Row(Modifier.fillMaxWidth().height(Metrics.rowHeight).padding(horizontal = Space.gutter),
                horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) { Text("$rank", font = Typo.font(16), color = Palette.subdued) }
                val t = a.thumbnail
                if (t != null) ArtImage(url = t, modifier = Modifier.size(48.dp), px = 144, circle = true)
                else AccountPhoto(url = null, name = a.name, size = 48.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(a.name, font = Typo.rowTitle, lineLimit = 1)
                    Text("${a.plays} play${if (a.plays == 1) "" else "s"}", font = Typo.rowSubtitle, color = Palette.subdued)
                }
            }
        }
    }

    @Composable
    fun empty(text: String) {
        Text(text, Modifier.padding(horizontal = Space.gutter).padding(top = Space.l).testTag("history-empty"), font = Typo.font(14), color = Palette.subdued)
    }

    fun LazyListScope.top() {
        val stats = stats
        if (stats != null) {
            if (stats.plays == 0) {
                item { empty("Listen for a while and your top artists and songs show up here.") }
            } else {
                item { Text("Last 4 weeks", Modifier.padding(horizontal = Space.gutter), font = Typo.font(13), color = Palette.subdued) }
                item { statsLink() }
                item {
                    Row(Modifier.padding(horizontal = Space.gutter).padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        tile(HistoryView.minutes(stats.secs), "minutes listened", Modifier.weight(1f))
                        tile("${stats.plays}", if (stats.plays == 1) "play" else "plays", Modifier.weight(1f))
                        tile("${stats.artists}", if (stats.artists == 1) "artist" else "artists", Modifier.weight(1f))
                    }
                }
                if (stats.topArtists.isNotEmpty()) {
                    item { header("Top artists") }
                    val artists = stats.topArtists.take(10)
                    items(artists.size) { i -> artistRow(i + 1, artists[i]) }
                }
                if (stats.topSongs.isNotEmpty()) {
                    item { header("Top songs") }
                    val songs = stats.topSongs.take(10).map { it.song }
                    items(songs.size) { i ->
                        TrackRow(song = songs[i], index = i + 1, context = historyContext) { app.player.play(songs, at = i, context = historyContext) }
                    }
                }
            }
        } else {
            item { EntityLoadState(failed = failed) { scope.launch { load() } } }
        }
    }

    val tabFade = remember { Animatable(1f) }
    var fadedTab by remember { mutableStateOf(current) }
    LaunchedEffect(current) { if (current != fadedTab) { fadedTab = current; tabFade.snapTo(0f); tabFade.animateTo(1f, Motion.quick()) } }
    var chipsBottom by remember { mutableStateOf(0f) }
    ForegroundStyle(Palette.text) {
        // As on iOS the page scrolls under the status bar: the inset is the content's, not the scroll view's.
        Refreshable({ load() }, Modifier.fillMaxSize().background(Palette.base)) {
            // `withAnimation(Motion.quick) { tab = t }`: what is under the chips fades over to the other tab.
            LazyVStack(Modifier.fillMaxSize().drawWithContent {
                val a = tabFade.value
                if (a >= 1f) drawContent() else {
                    clipRect(bottom = chipsBottom) { this@drawWithContent.drawContent() }
                    drawIntoCanvas { it.saveLayer(Rect(0f, chipsBottom, size.width, size.height), Paint().apply { alpha = a }) }
                    clipRect(top = chipsBottom) { this@drawWithContent.drawContent() }
                    drawIntoCanvas { it.restore() }
                }
            }, contentPadding = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding(), bottom = Space.xl + chromeInsetBottom())) {
                item {
                    Row(Modifier.height(44.dp).padding(horizontal = Space.s + 2.dp), verticalAlignment = Alignment.CenterVertically) { BackButton(); Spacer(Modifier.weight(1f)) }
                }
                item {
                    Text("Recents", Modifier.padding(horizontal = Space.gutter).padding(top = Space.s).semantics { heading() }, font = Typo.pageTitle)
                }
                item {
                    Row(Modifier.onGloballyPositioned { chipsBottom = it.positionInParent().y + it.size.height }
                        .padding(horizontal = Space.gutter).padding(vertical = Space.m), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        for (t in HistoryView.Tab.entries) {
                            Chip(title = t.rawValue, modifier = Modifier.testTag("history-chip-${if (t == HistoryView.Tab.recents) "recents" else "top"}"),
                                selected = current == t) { current = t }
                        }
                    }
                }
                when (current) {
                    HistoryView.Tab.recents -> recents()
                    HistoryView.Tab.top -> top()
                }
            }
        }
    }
    LaunchedEffect(app.homeSerial) { load() }
}

object HistoryView {
    enum class Tab(val rawValue: String) { recents("Recently played"), top("Your top") }

    data class Day(val title: String, val indices: List<Int>)

    /** The grid's height: cards are about half the screen wide plus two lines of text. */
    fun gridHeight(count: Int, screenWidth: Dp): Dp {
        val w = floor((screenWidth - Space.gutter * 2 - Space.l).value / 2)
        val rows = ((count + 1) / 2).toFloat()
        return (rows * (w + 56) + max(0f, rows - 1) * Space.l.value).dp
    }

    /** The card's second line (the desktop's `subtitleFor`). */
    fun subtitle(c: RecentPlayContext): String = when (c.kind) {
        "liked" -> "Playlist • You"
        "artist" -> "Artist"
        "podcast" -> "Podcast" + (c.subtitle?.let { " • $it" } ?: "")
        "playlist" -> {
            val creator = creatorOf(c.subtitle)
            if (creator.isEmpty()) "Playlist" else "Playlist • $creator"
        }
        else -> {
            val s = c.subtitle
            if (!s.isNullOrEmpty()) s
            else if (c.kind == "album") "Album" else if (c.kind == "radio" || c.kind == "mix") "Radio" else "Playlist"
        }
    }

    /** Rows grouped under "Today", "Yesterday", then the date (indices into `rows`, in order). */
    fun days(rows: List<RecentTrack>, now: Date = Date(), calendar: Calendar = Calendar.getInstance(), locale: Locale = Locale.getDefault()): List<Day> {
        val out = ArrayList<Pair<String, MutableList<Int>>>()
        // `setLocalizedDateFormatFromTemplate("EEEMMMd")`
        val pattern = runCatching { android.text.format.DateFormat.getBestDateTimePattern(locale, "EEEMMMd") }.getOrNull() ?: "EEE, MMM d"
        val fmt = SimpleDateFormat(pattern, locale)
        fmt.timeZone = calendar.timeZone
        fun day(d: Date): Triple<Int, Int, Int> {
            val c = calendar.clone() as Calendar
            c.time = d
            return Triple(c.get(Calendar.ERA), c.get(Calendar.YEAR), c.get(Calendar.DAY_OF_YEAR))
        }
        val today = day(now)
        val yesterday = day((calendar.clone() as Calendar).apply { time = now; add(Calendar.DAY_OF_MONTH, -1) }.time)
        rows.forEachIndexed { i, r ->
            val d = Date(r.playedAt * 1000)
            val title = when (day(d)) {
                today -> "Today"
                yesterday -> "Yesterday"
                else -> fmt.format(d)
            }
            if (out.lastOrNull()?.first == title) out.last().second.add(i) else out.add(title to mutableListOf(i))
        }
        return out.map { Day(it.first, it.second) }
    }

    /** "1,234" minutes (rounded down, at least 1 once anything played). */
    fun minutes(secs: Int): String {
        val m = if (secs > 0) max(1, secs / 60) else 0
        return NumberFormat.getIntegerInstance().format(m)
    }
}
