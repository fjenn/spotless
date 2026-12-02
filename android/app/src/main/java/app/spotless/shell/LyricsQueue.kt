// Lyrics card (under Now Playing), full-screen lyrics, and the queue screen.
package app.spotless.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.Crossfade
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.spotless.app.AppModel
import app.spotless.app.LocalAppModel
import app.spotless.app.PlayerStore
import app.spotless.app.SheetSubject
import app.spotless.app.tryOrNull
import app.spotless.components.EqualizerGlyph
import app.spotless.components.ExplicitBadge
import app.spotless.components.Icon
import app.spotless.components.PlayCircleButton
import app.spotless.components.PressScale
import app.spotless.components.QueueUndo
import app.spotless.components.ShareLinks
import app.spotless.components.ShareSheet
import app.spotless.core.LyricLine
import app.spotless.core.Lyrics
import app.spotless.core.LyricsProvider
import app.spotless.core.RepeatMode
import app.spotless.core.SongItem
import app.spotless.design.ArtImage
import app.spotless.design.stroke
import app.spotless.design.Backdrop
import app.spotless.design.Button
import app.spotless.design.Color
import app.spotless.design.Capsule
import app.spotless.design.DefaultButtonStyle
import app.spotless.design.Edge
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.LazyVStack
import app.spotless.design.Material
import app.spotless.design.Menu
import app.spotless.design.Motion
import app.spotless.design.Palette
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.ScrollView
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.design.dragGesture
import app.spotless.design.easeInOut
import app.spotless.design.material
import app.spotless.design.onTapGesture
import app.spotless.design.opacity
import app.spotless.design.surface
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class LyricsModel {
    var lyrics: Lyrics? by mutableStateOf(null)
    var loadedFor: String? by mutableStateOf(null)
    suspend fun load(app: AppModel) {
        val s = app.player.current ?: return
        if (s.videoId == loadedFor) return
        loadedFor = s.videoId
        lyrics = tryOrNull { app.core.getLyrics(videoId = s.videoId, title = s.title, artists = s.artists, duration = s.seconds) }
    }
    /// Index of the line being sung (synced lyrics), or nil before the first cue.
    fun activeIndex(at: Double): Int? = lyrics?.activeIndex(at = at)

    // The ⋯ menu (desktop `pickLyricsSource` / `nudgeLyricsOffset`).
    var providers: List<LyricsProvider> by mutableStateOf(emptyList())
    suspend fun loadProviders(app: AppModel) {
        if (providers.isEmpty()) providers = tryOrNull { app.core.lyricsProviders() } ?: emptyList()
    }
    /// Keep `source`'s lyrics for this song (nil: back to automatic).
    suspend fun pickSource(source: String?, app: AppModel) {
        val s = app.player.current ?: return
        try {
            val l = app.core.chooseLyricsSource(videoId = s.videoId, title = s.title, artists = s.artists, duration = s.seconds, source = source)
            if (app.player.current?.videoId != s.videoId) return
            if (l != null) lyrics = l else if (source != null) {
                app.showToast("No lyrics from ${providers.firstOrNull { it.id == source }?.name ?: "that source"} for this song")
            } else lyrics = null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) { app.showToast("Couldn't load lyrics") }
    }
    /// Nudge the timing by `deltaMs` (positive: lyrics later). Applied at once; the core keeps it.
    suspend fun nudge(deltaMs: Int, app: AppModel) {
        val id = loadedFor ?: return
        if (lyrics == null) return
        val want = (lyrics?.offsetMs ?: 0) + deltaMs
        lyrics = lyrics?.copy(offsetMs = want, pinned = true)
        val kept = tryOrNull { app.core.setLyricsOffset(videoId = id, offsetMs = want) } ?: want
        if (loadedFor == id) lyrics = lyrics?.copy(offsetMs = kept)
    }
    /// Read the song's lyrics again (after the full view changed its source or timing).
    suspend fun reload(app: AppModel) {
        loadedFor = null
        load(app)
    }
    val lines: List<Pair<Int, LyricLine>> get() = (lyrics?.lines ?: emptyList()).withIndex().filter { it.value.text.isNotEmpty() }.map { it.index to it.value }
}

@Composable
fun LyricsCard(accent: Color?) {
    val app = LocalAppModel.current
    val scope = rememberCoroutineScope()
    val model = remember { LyricsModel() }
    val active = model.activeIndex(at = app.player.position)

    fun lineWindow(active: Int?): List<Pair<Int, LyricLine>> {
        val lines = model.lines
        val pos = lines.indexOfFirst { it.first >= (active ?: 0) }.let { if (it < 0) 0 else it }
        // ~6 lines, the sung line first (Spotify's card scrolls with playback).
        val start = max(0, min(pos, lines.size - 6))
        return lines.subList(start, min(lines.size, start + 6))
    }

    ForegroundStyle(Palette.text) {
        Column(
            Modifier.padding(horizontal = Space.gutter).fillMaxWidth()
                .onTapGesture { app.router.lyricsOpen = true }
                .background(accent?.surface(value = 0.62f, maxSaturation = 0.6f) ?: Color(hex = "#5a5a5a"), RoundedRectangle(Radius.xl))
                .padding(Space.l).testTag("lyrics-card"),
            verticalArrangement = Arrangement.spacedBy(Space.m), horizontalAlignment = Alignment.Start,
        ) {
            // "Lyrics" 16/700 top-left; share and expand at the top-right (Spotify).
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                Text("Lyrics", Modifier.weight(1f), font = Typo.font(16, Typo.Weight.bold))
                Button({ app.player.current?.let { ShareSheet.present(ShareLinks.song(it), app) } }, Modifier.semantics { contentDescription = "Share lyrics" }) {
                    Box(Modifier.size(32.dp).background(Color.Black.opacity(0.3), CircleShape), contentAlignment = Alignment.Center) { Icon("export", size = 16.dp) }
                }
                Button({ app.router.lyricsOpen = true }, Modifier.testTag("lyrics-expand").semantics { contentDescription = "Expand lyrics" }) {
                    Box(Modifier.size(32.dp).background(Color.Black.opacity(0.3), CircleShape), contentAlignment = Alignment.Center) { Icon("arrows-out-simple", size = 16.dp) }
                }
            }
            if (model.lines.isEmpty()) {
                Text(if (model.lyrics == null) "Lyrics aren't available for this song" else "♪", font = Typo.lyricsCard, color = Color.Black.opacity(0.6))
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.Start) {
                    for ((i, line) in lineWindow(active)) {
                        key(i) {
                            // `.animation(.easeInOut(duration: 0.3), value: active)`: a line fades to its new colour and slides to its new place.
                            val c by animateColorAsState(lineColor(i, active), easeInOut(0.3), label = "lyricLine")
                            Text(line.text, font = Typo.lyricsCard, color = c)
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(app.player.current?.videoId) { model.load(app) }
    // The full view may have picked another source or nudged the timing.
    val lyricsOpen = app.router.lyricsOpen
    var wasOpen by remember { mutableStateOf(lyricsOpen) }
    LaunchedEffect(lyricsOpen) {
        if (lyricsOpen == wasOpen) return@LaunchedEffect
        wasOpen = lyricsOpen
        if (!lyricsOpen) scope.launch { model.reload(app) }
    }
}

fun lineColor(i: Int, active: Int?): Color {
    val a = active ?: return Color.White
    if (i == a) return Color.White
    return if (i < a) Color.White.opacity(0.6) else Color.Black.opacity(0.75)
}

@Composable
fun LyricsFullView(accent: Color?, insets: EdgeInsets = EdgeInsets()) {
    val app = LocalAppModel.current
    val model = remember { LyricsModel() }
    /// A manual scroll pauses auto-follow for ~3 s (Spotify).
    var userScrolledAt by remember { mutableStateOf<Long?>(null) }
    val scroll = rememberScrollState()
    var content by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val lineCoords = remember { HashMap<Int, LayoutCoordinates>() }
    var viewport by remember { mutableIntStateOf(0) }
    val active = model.activeIndex(at = app.player.position)

    ForegroundStyle(Color.White) {
        Column(
            Modifier.fillMaxSize().background(accent?.surface(value = 0.55f, maxSaturation = 0.6f) ?: Color(hex = "#5a5a5a"))
                .onTapGesture {}   // opaque: nothing under it takes the touch
                .padding(top = insets.top).testTag("lyrics-full"),
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.s), verticalAlignment = Alignment.CenterVertically) {
                Button({ app.router.lyricsOpen = false }, Modifier.semantics { contentDescription = "Close lyrics" }) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("caret-down", size = 24.dp) }
                }
                Spacer(Modifier.padding(start = 8.dp).size(44.dp)) // balances the ⋯ so the title stays centred
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(app.player.current?.title ?: "", font = Typo.font(14, Typo.Weight.bold), lineLimit = 1)
                    Text(app.player.current?.artists ?: "", font = Typo.font(13), color = Color.White.opacity(0.7), lineLimit = 1)
                }
                Button({ app.player.current?.let { ShareSheet.present(ShareLinks.song(it), app) } }, Modifier.semantics { contentDescription = "Share lyrics" }) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("export", size = 22.dp) }
                }
                Spacer(Modifier.width(8.dp))
                LyricsMenu(model = model)
            }
            ScrollView(
                Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { viewport = it.size.height }
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.08f to Color.Black, 0.9f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                    },
                state = scroll,
            ) {
                Column(Modifier.fillMaxWidth().onGloballyPositioned { content = it }) {
                    // 26/700, 6 pt line spacing, 16 pt between lines, insets 24.
                    // (The Text's line spacing also pads each line by 3 above and below: 16 - 6 between lines, 120 - 3 at the ends.)
                    Column(Modifier.fillMaxWidth().padding(horizontal = Space.xl).padding(vertical = 117.dp), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.Start) {
                        for ((i, line) in model.lines) {
                            key(i) {
                                Text(line.text,
                                    Modifier.fillMaxWidth().onGloballyPositioned { lineCoords[i] = it }
                                        .testTag(if (i == active) "lyric-active" else "lyric-line")
                                        .onTapGesture { line.timeMs?.let { app.player.seek(it / 1000.0) } },
                                    font = Typo.lyricsFull, color = lineColor(i, active), lineSpacing = 6f)
                            }
                        }
                    }
                    val l = model.lyrics
                    if (l != null && model.lines.isNotEmpty()) {
                        Text(lyricsAttribution(l), Modifier.fillMaxWidth().padding(horizontal = Space.xl).padding(bottom = Space.xl), font = Typo.font(12), color = Color.White.opacity(0.7))
                    }
                }
            }
            // Mini scrubber (2 pt) with times, then previous / the 48 pt white play-pause circle / next.
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.xl).padding(bottom = Space.l + insets.bottom),
                   verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
                Scrubber(trackHeight = 2.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xxl), verticalAlignment = Alignment.CenterVertically) {
                    Button({ app.player.skipPrevious() }, Modifier.testTag("lyrics-prev").semantics { contentDescription = "Previous" }) {
                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Icon("skip-back", fill = true, size = 28.dp) }
                    }
                    PlayCircleButton(playing = !app.player.paused, size = 48.dp, color = Color.White) { app.player.togglePause() }
                    Button({ app.player.skipNext() }, Modifier.testTag("lyrics-next").semantics { contentDescription = "Next" }) {
                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Icon("skip-forward", fill = true, size = 28.dp) }
                    }
                }
            }
        }
    }
    LaunchedEffect(app.player.current?.videoId) { model.load(app) }
    // `UserScrollWatch`: a drag on the scroll view.
    LaunchedEffect(scroll) {
        scroll.interactionSource.interactions.collect { if (it is DragInteraction.Start) userScrolledAt = System.currentTimeMillis() }
    }
    var followed by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(active) {
        if (active == followed) return@LaunchedEffect
        followed = active
        userScrolledAt?.let { if (System.currentTimeMillis() - it < 3_000) return@LaunchedEffect }
        val a = active ?: return@LaunchedEffect
        val root = content ?: return@LaunchedEffect
        val line = lineCoords[a]?.takeIf { it.isAttached } ?: return@LaunchedEffect
        // `proxy.scrollTo(a, anchor: UnitPoint(x: 0, y: 0.3))`
        val y = root.localPositionOf(line, Offset.Zero).y + line.size.height * 0.3f - viewport * 0.3f
        scroll.animateScrollTo(y.roundToInt().coerceIn(0, scroll.maxValue), easeInOut(0.3))
    }
}

/// The full-screen lyrics ⋯ (desktop lyrics toolbar "…"): Lyrics source ▸ and, for synced
/// lyrics, Timing ▸ in ±0.5 s steps with Reset.
@Composable
fun LyricsMenu(model: LyricsModel) {
    val app = LocalAppModel.current
    val scope = rememberCoroutineScope()
    val l = model.lyrics
    val pinned = l?.pinned ?: false
    val offset = l?.offsetMs ?: 0
    Menu(
        Modifier.testTag("lyrics-menu").semantics { contentDescription = "Lyrics options" },
        content = {
            Menu("Lyrics source", systemImage = "music.mic") {
                Button("Automatic", checked = !pinned) { scope.launch { model.pickSource(null, app) } }
                Divider()
                for (p in model.providers.filter { it.on }) {
                    Button(p.name, checked = pinned && l?.provider == p.id) { scope.launch { model.pickSource(p.id, app) } }
                }
            }
            if (l?.synced == true) {
                Menu(if (offset == 0) "Timing" else "Timing: ${LyricsMenu.secs(offset)}", systemImage = "timer") {
                    Button("Show lyrics earlier", systemImage = "minus") { scope.launch { model.nudge(-250, app) } }
                    Button("Show lyrics later", systemImage = "plus") { scope.launch { model.nudge(250, app) } }
                    if (offset != 0) {
                        Button("Reset timing", systemImage = "arrow.counterclockwise") { scope.launch { model.nudge(-offset, app) } }
                    }
                }
            }
        },
    ) {
        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("dots-three", size = 22.dp) }
    }
    LaunchedEffect(Unit) { model.loadProviders(app) }
}

object LyricsMenu {
    /// "+0.5 s" / "-1.0 s".
    fun secs(ms: Int): String = (if (ms > 0) "+" else "") + String.format(Locale.US, "%.1f s", ms / 1000.0)
}

/// "Lyrics provided by LRCLIB": the desktop's attribution line (`lyrics.svelte.ts` `attribution`),
/// from the provider's attribution string, else its id.
fun lyricsAttribution(l: Lyrics): String {
    val src = l.source.replace(Regex("^Source:\\s*", RegexOption.IGNORE_CASE), "").trim(' ', '\t')
    return "Lyrics provided by ${src.ifEmpty { l.provider }}"
}

/// A row being moved by its handle: which block, from where, how far (never read by other rows' layout).
private class QueueReorder {
    var block by mutableStateOf<Int?>(null)
    var from by mutableIntStateOf(-1)
    var count by mutableIntStateOf(0)
    var dy by mutableFloatStateOf(0f)
    /// Where the row would land.
    val target: Int get() = (from + (dy / 64f).roundToInt()).coerceIn(0, max(0, count - 1))
}

/// The queue (Spotify 9.1.90): a floating dark-glass sheet inset 8 pt over Now Playing, radius ~36,
/// grabber; "Queue" 22/700 with "Playing from: <context>" and an Edit pill; the now-playing row with a
/// white pause circle; "Next in queue" (Clear queue) and "Next from: …" sections with drag handles;
/// three glass footer buttons (Shuffle · Repeat · Timer). Edit adds selection circles and swaps the
/// footer for Remove / Add to playlist.
///
/// `backdrop`: Now Playing's picture, which the glass blurs.
@Composable
fun QueueView(insets: EdgeInsets = EdgeInsets(), backdrop: Backdrop? = null) {
    val app = LocalAppModel.current
    val scope = rememberCoroutineScope()
    var selection by remember { mutableStateOf(emptySet<Int>()) }
    var editing by remember { mutableStateOf(false) }
    /// Points.
    val drag = remember { Animatable(0f) }
    var pill by remember { mutableStateOf<String?>(null) }
    var lastPill by remember { mutableStateOf("") }
    var pillTask by remember { mutableStateOf<Job?>(null) }
    val reorder = remember { QueueReorder() }
    /// Issue #3: the songs before the playing one, folded until asked for.
    var showEarlier by remember { mutableStateOf(false) }

    fun close() {
        editing = false; selection = emptySet()
        app.router.queueOpen = false
    }

    fun showPill(text: String) {
        pill = text; lastPill = text
        pillTask?.cancel()
        pillTask = scope.launch {
            delay(2_000)
            pill = null
        }
    }

    fun isSuggestion(s: SongItem): Boolean = app.settings.smartShuffle.on && app.settings.smartShuffle.recIds.contains(s.videoId)

    /// Each block is a contiguous run of the queue. The list shows the move at once (iOS: the
    /// List moves the row itself); a refused move puts it back as the core has it.
    fun move(block: List<PlayerStore.Upcoming>, from: Int, to: Int) {
        if (from == to || from !in block.indices) return
        Haptics.impact(Haptics.Style.light)
        val q = app.player.queue
        val src = block[from].index; val dst = block[0].index + to
        if (src in q.items.indices && dst in q.items.indices) {
            val items = q.items.toMutableList()
            items.add(dst, items.removeAt(src))
            app.player.queue = q.copy(items = items)
        }
        app.player.move(from = src, to = dst)
    }

    val p = app.player
    val up = p.upcoming
    val earlier = p.earlier
    val queued = up.filter { it.song.isQueued }
    // Spotify: the context's own rows under "Next from: <context>", then what Autoplay brought
    // in under "Next: Autoplay" (a single pick has only the latter). Once Autoplay starts, the
    // rest goes with it, as on the desktop (`queue.ts`).
    val notQueued = up.filter { !it.song.isQueued }
    // Podcast up next (the core's predictions, each with its reason): one "Next up" block from
    // the show's own next episode on, as on the desktop (`queue.ts`).
    val autoStart = notQueued.indexOfFirst { it.song.autoplay == true || it.song.reason != null }.let { if (it < 0) notQueued.size else it }
    val upNext = notQueued.getOrNull(autoStart)?.song?.isEpisode == true
    val rest = notQueued.subList(0, autoStart)
    val auto = notQueued.subList(autoStart, notQueued.size)
    val shape = RoundedRectangle(36.dp)
    val footerBottom = max(Space.l.value, insets.bottom.value - Space.s.value).dp

    @Composable
    fun sectionTitle(t: String, modifier: Modifier = Modifier) {
        Text(t, modifier.padding(top = Space.m, bottom = Space.xs), font = Typo.font(16, Typo.Weight.bold), color = Palette.text, lineLimit = 1)
    }

    /// Now playing: accent title with the equaliser, and a 32 pt white play/pause circle.
    @Composable
    fun nowRow(s: SongItem) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(start = 20.dp, end = 16.dp), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
            ArtImage(s.thumbnail, Modifier.size(48.dp), px = 144, radius = Radius.xs)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.Start) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    EqualizerGlyph(animating = !app.player.paused)
                    Text(s.title, font = Typo.rowTitle, color = Palette.accentText, lineLimit = 1)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (s.explicit == true) ExplicitBadge()
                    Text(s.artists, font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
                }
            }
            // `Spacer(minLength: 0)`: the HStack's spacing sits before it too.
            Spacer(Modifier.width(0.dp))
            Button({ app.player.togglePause() }, Modifier.testTag("queue-play").semantics { contentDescription = if (app.player.paused) "Play" else "Pause" }) {
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(32.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(if (app.player.paused) "play" else "pause", Modifier.offset(x = if (app.player.paused) 1.dp else 0.dp), fill = true, size = 14.dp, tint = Color.Black)
                    }
                }
            }
        }
    }

    @Composable
    fun row(s: SongItem, index: Int, blockId: Int, block: List<PlayerStore.Upcoming>, pos: Int, playOnly: Boolean = false) {
        val moving = reorder.block == blockId && reorder.from == pos
        // The rows between where it was and where it would land make room.
        val shift = if (reorder.block == blockId && !moving) {
            val t = reorder.target
            if (reorder.from < pos && pos <= t) -64f else if (t <= pos && pos < reorder.from) 64f else 0f
        } else 0f
        val shown by animateFloatAsState(shift, Motion.spring(), label = "make-room")
        val selected = selection.contains(index)
        Row(
            Modifier.zIndex(if (moving) 1f else 0f)
                .graphicsLayer { translationY = (if (moving) reorder.dy else shown).dp.toPx() }
                .fillMaxWidth().height(64.dp)
                // A tap plays that row (Spotify); in Edit mode it selects it instead.
                .onTapGesture {
                    if (!editing) app.player.playIndex(index)
                    else if (!playOnly) selection = if (selected) selection - index else selection + index
                }
                .padding(start = 20.dp, end = if (playOnly) 12.dp else 0.dp).testTag("queue-row").semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(editing && !playOnly, enter = expandHorizontally(Motion.quick()) + fadeIn(Motion.quick()), exit = shrinkHorizontally(Motion.quick()) + fadeOut(Motion.quick())) {
                // The list's selection circle (accent when ticked).
                Box(Modifier.size(22.dp).then(if (selected) Modifier.background(Palette.accent, CircleShape) else Modifier.border(1.5.dp, Color(hex = "#5a5a5e"), CircleShape)),
                    contentAlignment = Alignment.Center) {
                    if (selected) Icon("check", size = 13.dp, tint = Color.White)
                }
            }
            ArtImage(s.thumbnail, Modifier.size(48.dp), px = 144, radius = Radius.xs)
            // The list's reorder control leaves the text 2 pt less than the handle drawn here (measured on the snapshots).
            Column(Modifier.weight(1f).padding(end = 2.dp), verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.Start) {
                Text(s.title, font = Typo.rowTitle, color = Palette.text, lineLimit = 1)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Smart Shuffle suggestion: accent sparkle before the artist (Spotify).
                    if (isSuggestion(s)) Icon("sparkle", fill = true, size = 12.dp, tint = Palette.accent)
                    if (s.explicit == true) ExplicitBadge()
                    Text(s.reason ?: s.artists, font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
                }
            }
            if (isSuggestion(s) && !editing) {
                // Both buttons are children of the row's HStack on iOS: its 12 pt spacing sits between them too.
                Row(horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                    Button({
                        Haptics.impact(Haptics.Style.light)
                        app.settings.smartShuffle = app.settings.smartShuffle.copy(recIds = app.settings.smartShuffle.recIds.filter { it != s.videoId })
                        scope.launch { tryOrNull { app.core.smartShuffleRemove(videoId = s.videoId) }?.let { app.settings.smartShuffle = it } }
                        app.showToast("Removed suggestion")
                    }, Modifier.semantics { contentDescription = "Remove suggestion" }) {
                        Box(Modifier.size(width = 36.dp, height = 44.dp), contentAlignment = Alignment.Center) { Icon("minus-circle", size = 22.dp, tint = Palette.subdued) }
                    }
                    Button({
                        Haptics.impact(Haptics.Style.light)
                        app.settings.smartShuffle = app.settings.smartShuffle.copy(recIds = app.settings.smartShuffle.recIds.filter { it != s.videoId })
                        scope.launch {
                            tryOrNull { app.core.smartShuffleKeep(videoId = s.videoId) }?.let { app.settings.smartShuffle = it }
                            if (!app.library.isLiked(s.videoId)) app.toggleLike(s)
                        }
                    }, Modifier.semantics { contentDescription = "Keep suggestion" }) {
                        Box(Modifier.size(width = 36.dp, height = 44.dp), contentAlignment = Alignment.Center) { Icon("plus-circle", size = 22.dp, tint = Palette.subdued) }
                    }
                }
            }
            // The list's reorder handle (three bars): drag it to move the row within its block.
            if (!playOnly) Box(
                Modifier.size(width = 50.dp, height = 64.dp)
                    .dragGesture(
                        minimumDistance = 0f,
                        onChanged = { v ->
                            if (reorder.block == null) { reorder.block = blockId; reorder.from = pos; reorder.count = block.size; Haptics.selection() }
                            reorder.dy = v.translation.height.coerceIn(-pos * 64f, (block.size - 1 - pos) * 64f)
                        },
                        onEnded = {
                            val to = reorder.target
                            reorder.block = null; reorder.from = -1; reorder.dy = 0f
                            move(block, pos, to)
                        },
                    )
                    .clearAndSetSemantics { contentDescription = "Reorder" },
                contentAlignment = Alignment.CenterStart,
            ) {
                Canvas(Modifier.padding(start = 11.dp).size(width = 22.dp, height = 12.dp)) {
                    for (i in 0..2) {
                        val y = size.height * i / 2f
                        drawLine(Color(hex = "#5a5a5e"), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx(), cap = StrokeCap.Round)
                    }
                }
            }
        }
    }

    /// ~108×56, radius 12, 24 pt icon over a 12 pt label; accent when active.
    @Composable
    fun glassButton(t: String, icon: String, on: Boolean, modifier: Modifier, enabled: Boolean = true, action: () -> Unit) {
        Button(action, modifier.alpha(if (enabled) 1f else 0.4f).testTag("queue-${t.lowercase()}"), style = PressScale(), enabled = enabled) {
            ForegroundStyle(if (on) Palette.accent else Palette.text) {
                Column(Modifier.fillMaxWidth().height(56.dp).background(Color.White.opacity(0.10), RoundedRectangle(12.dp)),
                       verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(icon, size = 24.dp)
                    Text(t, font = Typo.font(12, Typo.Weight.medium), lineLimit = 1)
                }
            }
        }
    }

    Box(Modifier.fillMaxSize().testTag("queue"), contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.fillMaxSize().background(Color.Black.opacity(0.35)).onTapGesture { close() }.clearAndSetSemantics {})
        ForegroundStyle(Palette.text) {
            Column(
                Modifier.padding(horizontal = 8.dp).padding(top = insets.top + 8.dp, bottom = 8.dp)
                    .offset { IntOffset(0, drag.value.dp.roundToPx()) }
                    .fillMaxSize()
                    // Dark Liquid Glass: blur of Now Playing behind, darkened so rows stay legible. (A SwiftUI
                    // material in a view blurs less than a sheet's glass, and sees the scrim under it.)
                    .clip(shape).material(backdrop, Material.ultraThin, radius = 28.dp, dim = 0.45f).background(Color.Black.opacity(0.15)).background(Color(hex = "#121212").opacity(0.72))
                    .stroke(0.5.dp, Color.White.opacity(0.08), shape)
                    .onTapGesture {},
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier.fillMaxWidth().dragGesture(
                        minimumDistance = 6f,
                        onChanged = { v -> scope.launch { drag.snapTo(max(0f, v.translation.height)) } },
                        onEnded = { v ->
                            if (v.translation.height > 140 || v.predictedEndTranslation.height > 400) close()
                            scope.launch { drag.animateTo(0f, Motion.spring()) }
                        },
                    ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Grabber (36×5 at 6 pt); also the explicit close for TalkBack.
                    Button({ close() }, Modifier.testTag("queue-close").semantics { contentDescription = "Close queue" }) {
                        Box(Modifier.size(width = 80.dp, height = 16.dp), contentAlignment = Alignment.TopCenter) {
                            Box(Modifier.padding(top = 6.dp).size(width = 36.dp, height = 5.dp).background(Color.White.opacity(0.35), Capsule))
                        }
                    }
                    // header
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp).padding(top = Space.m, bottom = Space.s), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.Start) {
                            Text("Queue", font = Typo.font(22, Typo.Weight.bold))
                            val src = p.queue.sourceName
                            if (!src.isNullOrEmpty()) {
                                Text(buildAnnotatedString {
                                    withStyle(SpanStyle(color = Palette.muted)) { append("Playing from: ") }
                                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(src) }
                                }, font = Typo.font(14), lineLimit = 1)
                            }
                        }
                        Spacer(Modifier.width(Space.m))
                        Button({ editing = !editing; if (!editing) selection = emptySet() }, Modifier.testTag("queue-edit")) {
                            Box(Modifier.height(32.dp).background(Color.White.opacity(0.14), Capsule).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                                Text(if (editing) "Done" else "Edit", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                            }
                        }
                    }
                }
                // `List` (plain style): 64 pt rows, a section header's own 22 pt of room above it.
                LazyVStack(Modifier.weight(1f).fillMaxWidth()) {
                    if (earlier.isNotEmpty()) {
                        item(key = "h-earlier") {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (showEarlier) sectionTitle(p.queue.sourceName?.let { "Earlier from: $it" } ?: "Earlier", Modifier.weight(1f))
                                Button({ showEarlier = !showEarlier }, Modifier.testTag("queue-earlier"), style = DefaultButtonStyle) {
                                    Text(if (showEarlier) "Hide" else if (earlier.size == 1) "Show 1 earlier song" else "Show ${earlier.size} earlier songs",
                                         Modifier.padding(top = Space.m, bottom = Space.xs), font = Typo.font(14, Typo.Weight.bold), color = Palette.subdued)
                                }
                            }
                        }
                        // Play-only rows: not movable, not selectable for Remove.
                        if (showEarlier) for ((pos, u) in earlier.withIndex()) item(key = "e-${u.index}-${u.song.videoId}") { row(u.song, u.index, 3, earlier, pos, playOnly = true) }
                    }
                    p.current?.let { cur -> item(key = "now") { nowRow(cur) } }
                    if (queued.isNotEmpty()) {
                        item(key = "h-queued") {
                            Row(Modifier.fillMaxWidth().padding(top = 22.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                                sectionTitle("Next in queue", Modifier.weight(1f))
                                // "Queue cleared · Undo" (lane P1; `restore_queued`).
                                Button({ QueueUndo.clear(app) }, Modifier.testTag("queue-clear"), style = DefaultButtonStyle) {
                                    Text("Clear queue", font = Typo.font(14, Typo.Weight.bold), color = Palette.subdued)
                                }
                            }
                        }
                        for ((pos, u) in queued.withIndex()) item(key = "q-${u.index}-${u.song.videoId}") { row(u.song, u.index, 0, queued, pos) }
                    }
                    if (rest.isNotEmpty()) {
                        item(key = "h-rest") {
                            sectionTitle(p.queue.sourceName?.let { "Next from: $it" } ?: "Next up", Modifier.padding(top = 22.dp).padding(horizontal = 20.dp))
                        }
                        for ((pos, u) in rest.withIndex()) item(key = "q-${u.index}-${u.song.videoId}") { row(u.song, u.index, 1, rest, pos) }
                    }
                    if (auto.isNotEmpty()) {
                        item(key = "h-auto") {
                            Column(Modifier.padding(top = 22.dp).padding(horizontal = 20.dp).testTag("queue-autoplay").semantics(mergeDescendants = true) {},
                                   verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.Start) {
                                sectionTitle(if (upNext) "Next up" else "Next: Autoplay")
                                if (!upNext) {
                                    Text("Similar songs keep playing when your music ends.", font = Typo.font(13), color = Palette.subdued)
                                }
                            }
                        }
                        for ((pos, u) in auto.withIndex()) item(key = "q-${u.index}-${u.song.videoId}") { row(u.song, u.index, 2, auto, pos) }
                    }
                }
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    // The Edit toggle runs under `withAnimation(Motion.quick)`: the two button sets cross-fade.
                    Crossfade(editing, animationSpec = Motion.quick(), label = "queueFooter") { editing ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = Space.l).padding(top = Space.s).padding(bottom = footerBottom), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        if (editing) {
                            val songs = selection.sorted().mapNotNull { app.player.queue.items.getOrNull(it) }
                            glassButton("Remove", icon = "minus-circle", on = false, modifier = Modifier.weight(1f), enabled = selection.isNotEmpty()) {
                                for (i in selection.sortedDescending()) app.player.remove(at = i)
                                selection = emptySet()
                            }
                            glassButton("Add to playlist", icon = "music-notes-plus", on = false, modifier = Modifier.weight(1f), enabled = selection.isNotEmpty()) {
                                app.sheet = SheetSubject.AddToPlaylist(songs); selection = emptySet()
                            }
                        } else {
                            glassButton("Shuffle", icon = "shuffle", on = app.player.shuffle, modifier = Modifier.weight(1f)) {
                                val on = !app.player.shuffle
                                app.player.toggleShuffle()
                                showPill(if (on) "Queue shuffled" else "Shuffle is off")
                            }
                            glassButton("Repeat", icon = if (app.player.repeatMode == RepeatMode.one) "repeat-once" else "repeat", on = app.player.repeatMode != RepeatMode.off, modifier = Modifier.weight(1f)) { app.player.cycleRepeat() }
                            glassButton("Timer", icon = "timer", on = app.settings.sleep.mode != null, modifier = Modifier.weight(1f)) { app.sheet = SheetSubject.SleepTimer }
                        }
                    }
                    }
                    androidx.compose.animation.AnimatedVisibility(pill != null, Modifier.offset(y = (-38).dp),
                        enter = fadeIn(Motion.quick()) + scaleIn(Motion.quick(), initialScale = 0.9f),
                        exit = fadeOut(Motion.quick()) + scaleOut(Motion.quick(), targetScale = 0.9f)) {
                        Box(Modifier.height(30.dp).background(Color(hex = "#2a2a2a"), Capsule).padding(horizontal = 12.dp).testTag("queue-pill"), contentAlignment = Alignment.Center) {
                            Text(lastPill, font = Typo.font(13, Typo.Weight.bold), color = Palette.text)
                        }
                    }
                }
            }
        }
        // The app's toasts sit under Now Playing; the queue shows its own ("Queue cleared · Undo")
        // above the footer buttons.
        var lastToast by remember { mutableStateOf(app.toast) }
        app.toast?.let { lastToast = it }
        AnimatedVisibility(app.toast != null, Modifier.zIndex(2f), enter = Motion.slideIn(Edge.bottom, fade = true), exit = Motion.slideOut(Edge.bottom, fade = true)) {
            lastToast?.let { ToastView(it, Modifier.padding(horizontal = 8.dp).padding(bottom = footerBottom + 84.dp)) }
        }
    }
}
