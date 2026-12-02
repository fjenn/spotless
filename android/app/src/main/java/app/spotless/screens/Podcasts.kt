// Podcasts (docs/streams/podcasts.md on iOS): show page, episode page, Your Episodes / New Episodes,
// the episode row (save, download, ⋯, play; progress bar + "N min left"; played check), the playback
// speed sheet, the episode/show sheets, search results and the Home "Podcasts" chip.
// Episodes play as queue rows built by `PodcastEpisode.song` (`is_episode`), with no source id.
package app.spotless.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.spotless.app.AppHooks
import app.spotless.app.AppModel
import app.spotless.app.ConfirmRequest
import app.spotless.app.DownloadState
import app.spotless.app.FriendlyError
import app.spotless.app.LocalAppModel
import app.spotless.app.Route
import app.spotless.app.SheetSubject
import app.spotless.app.friendlyError
import app.spotless.components.ComponentHooks
import app.spotless.components.DownloadGlyph
import app.spotless.components.Icon
import app.spotless.components.MediaCard
import app.spotless.components.PlayCircleButton
import app.spotless.components.PressScale
import app.spotless.components.RowDownloadGlyph
import app.spotless.components.ShareLinks
import app.spotless.components.ShareSheet
import app.spotless.components.SheetRow
import app.spotless.components.retryDownloads
import app.spotless.core.DownloadCollection
import app.spotless.core.EpisodeSort
import app.spotless.core.PlayContext
import app.spotless.core.PodcastChapter
import app.spotless.core.PodcastEpisode
import app.spotless.core.PodcastSearchResults
import app.spotless.core.PodcastShow
import app.spotless.core.PodcastShowPage
import app.spotless.core.SongItem
import app.spotless.core.chapterAt
import app.spotless.core.episodeDate
import app.spotless.core.episodeLength
import app.spotless.design.ArtImage
import app.spotless.design.stroke
import app.spotless.design.Button
import app.spotless.design.Color
import app.spotless.design.Capsule
import app.spotless.design.ContinuousRoundedRectangle
import app.spotless.design.Divider
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.LazyHStack
import app.spotless.design.LazyVStack
import app.spotless.design.LocalContentColor
import app.spotless.design.LocalDismiss
import app.spotless.design.LocalFont
import app.spotless.design.Menu
import app.spotless.design.Metrics
import app.spotless.design.Motion
import app.spotless.design.Palette
import app.spotless.design.PlainButtonStyle
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.ScrollView
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.design.opacity
import app.spotless.design.shadow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.math.BigDecimal
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// MARK: helpers

/// `startSecs` starts the episode that far in (a chapter or show-notes timestamp), in the play call.
fun playEpisodes(app: AppModel, list: List<PodcastEpisode>, at: Int, startSecs: Double? = null) {
    val i = at
    if (i !in list.indices) return
    if (app.player.now?.videoId == list[i].id) {
        if (startSecs != null) app.player.seek(startSecs) else app.player.togglePause()
        return
    }
    app.player.play(list.map { it.song }, at = i, context = PlayContext(kind = PlayContext.Kind.song, id = null, title = list[i].showTitle), startSecs = startSecs)
}

/// Download an episode, or (Spotify asks first) remove its download; Retry once it failed. The core
/// also saves a downloaded episode to Your Episodes; removing the download keeps it saved.
fun toggleEpisodeDownload(app: AppModel, e: PodcastEpisode) { toggleEpisodeDownload(app, song = e.song, episode = e) }

/// From a queue row (search results, Now Playing): `episode` is only there to show it saved at once.
fun toggleEpisodeDownload(app: AppModel, song: SongItem, episode: PodcastEpisode? = null) {
    val s = song
    when (app.downloads.state(s.videoId)) {
        is DownloadState.Failed -> retryDownloads(app)
        DownloadState.Done, is DownloadState.Downloading ->
            app.confirm = ConfirmRequest(title = "Remove from Downloads?", message = "You won't be able to play this offline.", action = "Remove") {
                app.downloads.remove(s.videoId)
            }
        DownloadState.None -> {
            if (episode != null && !app.podcasts.isSaved(episode)) app.podcasts.saved = listOf(episode) + app.podcasts.saved
            val podcasts = app.podcasts
            app.downloads.add(DownloadCollection(id = s.videoId, kind = "episode", title = s.title, subtitle = s.artists, thumbnail = s.thumbnail),
                              songs = listOf(s)) { podcasts.refresh() }
            Haptics.impact(Haptics.Style.light)
            AppHooks.userStartedDownload?.invoke(s.title)
        }
    }
}

/// The episode sheet's Download row, with the toggle's states.
fun episodeDownloadRow(app: AppModel, song: SongItem, episode: PodcastEpisode? = null): SheetRow {
    val s = song
    val (icon, title, on) = when (app.downloads.state(s.videoId)) {
        DownloadState.None -> Triple("arrow-circle-down", "Download", false)
        is DownloadState.Downloading -> Triple("arrow-circle-down", "Downloading…", true)
        DownloadState.Done -> Triple("arrow-circle-down", "Remove download", true)
        is DownloadState.Failed -> Triple("arrow-clockwise", "Retry download", false)
    }
    return SheetRow(icon = icon, fill = on, title = title, tint = if (on) Palette.accent else Palette.text) {
        toggleEpisodeDownload(app, song = s, episode = episode)
    }
}

/**
 * Not in the Swift file: the `…` sheet (Components) reaches the podcast rows through
 * `ComponentHooks`; the app root calls this once.
 */
fun installPodcastHooks() {
    ComponentHooks.episodeDownloadRow = { app, song -> episodeDownloadRow(app, song = song) }
    ComponentHooks.episodeSheetRows = { app, e -> episodeSheetRows(app, e) }
    ComponentHooks.showSheetRows = { app, s -> showSheetRows(app, s) }
}

/** `.font(f).foregroundStyle(c)` on a container. */
@Composable
internal fun FontStyle(font: Typo.Font, color: Color = LocalContentColor.current, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalFont provides font, LocalContentColor provides color, content = content)

/** `.onAppear { }` on a row of a plain (not lazy) stack: runs each time the row scrolls into the window. */
internal fun Modifier.onAppear(action: () -> Unit): Modifier = composed {
    val run by rememberUpdatedState(action)
    var visible by remember { mutableStateOf(false) }
    onGloballyPositioned { c ->
        val now = c.isAttached && !c.boundsInWindow().isEmpty
        if (now && !visible) run()
        visible = now
    }
}

/**
 * `.simultaneousGesture(LongPressGesture(minimumDuration:).onEnded { })` on a button: fires while
 * the finger is still down; the button's own tap is then dropped.
 */
internal fun Modifier.simultaneousLongPress(minimumDuration: Double, action: () -> Unit): Modifier = composed {
    val run by rememberUpdatedState(action)
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val ended = withTimeoutOrNull((minimumDuration * 1000).toLong()) {
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    if (e.changes.all { !it.pressed }) break
                    if (e.changes.any { (it.position - down.position).getDistance() > viewConfiguration.touchSlop }) break
                }
            }
            if (ended == null) {
                run()
                while (true) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    e.changes.forEach { it.consume() }
                    if (e.changes.all { !it.pressed }) break
                }
            }
        }
    }
}

/// The episode row / page download toggle: outline arrow, accent ring while downloading, solid accent.
@Composable
fun EpisodeDownloadButton(episode: PodcastEpisode, modifier: Modifier = Modifier, size: Dp = 24.dp) {
    val app = LocalAppModel.current
    val state = app.downloads.state(episode.id)
    Button({ toggleEpisodeDownload(app, episode) },
        modifier.testTag("episode-download").semantics {
            contentDescription = if (state == DownloadState.None) "Download" else if (state == DownloadState.Done) "Remove download" else "Downloading"
        }, style = PressScale(scale = 0.9f)) { DownloadGlyph(state = state, size = size) }
}

/// "Nov 3 • 38 min" / progress / played, as one line.
@Composable
fun EpisodeMeta(episode: PodcastEpisode, modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    val p = app.podcasts.progressOf(episode)
    val dur = episode.durationSecs ?: p.durationSecs
    FontStyle(Typo.font(13), Palette.subdued) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            RowDownloadGlyph(videoId = episode.id)
            if (p.played) {
                Icon("check-circle", fill = true, size = 14.dp, tint = Palette.accent)
                Text("Played", color = Palette.accentText, lineLimit = 1)
                Text("• ${episodeDate(episode.publishedAt)}", Modifier.weight(1f, fill = false), lineLimit = 1)
            } else if (p.started) {
                Text(episodeDate(episode.publishedAt), lineLimit = 1)
                Text("•", lineLimit = 1)
                ProgressLine(fraction = p.fraction, modifier = Modifier.width(52.dp))
                Text("${episodeLength(max(0.0, dur - p.positionSecs))} left", Modifier.weight(1f, fill = false), lineLimit = 1)
            } else {
                Text(listOf(episodeDate(episode.publishedAt), if (dur > 0) episodeLength(dur) else "").filter { it.isNotEmpty() }.joinToString(" • "),
                    Modifier.weight(1f, fill = false), lineLimit = 1)
            }
        }
    }
}

/// Thin progress bar for a started episode.
@Composable
fun ProgressLine(fraction: Double, modifier: Modifier = Modifier, color: Color = Palette.accent) {
    Canvas(modifier.height(3.dp).semantics { contentDescription = "${(fraction * 100).toInt()} percent played" }) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(Color.White.opacity(0.3), size = size, cornerRadius = r)
        drawRoundRect(color, size = Size(max(3.dp.toPx(), size.width * min(1.0, max(0.0, fraction)).toFloat()), size.height), cornerRadius = r)
    }
}

/// Spotify iOS episode row: art + title + show, description, meta, then save / download / ⋯ and play.
@Composable
fun EpisodeRow(episode: PodcastEpisode, modifier: Modifier = Modifier, showShowTitle: Boolean = true, showDescription: Boolean = true, onPlay: () -> Unit) {
    val app = LocalAppModel.current
    val isCurrent = app.player.now?.videoId == episode.id
    val saved = app.podcasts.isSaved(episode)
    val playing = isCurrent && !app.player.paused
    Box(
        modifier.fillMaxWidth().testTag("episode-row")
            .pointerInput(episode.id) {
                detectTapGestures(
                    onLongPress = { Haptics.impact(Haptics.Style.medium); app.sheet = SheetSubject.Episode(episode) },
                    onTap = { app.router.push(Route.Episode(episode.id)) },
                )
            }
    ) {
        Column(Modifier.padding(horizontal = Space.gutter).padding(vertical = Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.Top) {
                ArtImage(url = episode.thumbnail, modifier = Modifier.size(56.dp), px = 200, radius = Radius.m)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(episode.title, font = Typo.font(15, Typo.Weight.bold), color = if (isCurrent) Palette.accentText else Palette.text, lineLimit = 2)
                    if (showShowTitle) Text(episode.showTitle, font = Typo.font(13), color = Palette.subdued, lineLimit = 1)
                }
                // Spacer(minLength: 0): the HStack still puts its spacing before it.
                Spacer(Modifier.width(0.dp))
            }
            val d = episode.description
            if (showDescription && !d.isNullOrEmpty()) {
                Text(plainText(d), font = Typo.font(13), color = Palette.subdued, lineLimit = 2)
            }
            EpisodeMeta(episode = episode)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xl), verticalAlignment = Alignment.CenterVertically) {
                Button({
                    val on = app.podcasts.toggleSaved(episode)
                    Haptics.impact(Haptics.Style.light)
                    app.showToast(if (on) "Added to Your Episodes" else "Removed from Your Episodes")
                }, Modifier.semantics { contentDescription = if (saved) "Remove from Your Episodes" else "Add to Your Episodes" }, style = PlainButtonStyle) {
                    Icon(if (saved) "check-circle" else "plus-circle", fill = saved, size = 24.dp, tint = if (saved) Palette.accent else Palette.subdued)
                }
                EpisodeDownloadButton(episode = episode)
                Button({ app.sheet = SheetSubject.Episode(episode) }, Modifier.semantics { contentDescription = "More options for ${episode.title}" }, style = PlainButtonStyle) {
                    Icon("dots-three", size = 24.dp, tint = Palette.subdued)
                }
                Spacer(Modifier.weight(1f))
                Button(onPlay, Modifier.testTag("episode-play").semantics { contentDescription = if (playing) "Pause" else "Play ${episode.title}" },
                    style = PressScale(scale = 0.92f)) {
                    Box(Modifier.size(32.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(if (playing) "pause" else "play", Modifier.offset(x = if (playing) 0.dp else 1.dp), fill = true, size = 14.dp, tint = Color.Black)
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = Space.gutter).fillMaxWidth().height(0.5.dp).background(Palette.border))
    }
}

// MARK: show notes (sanitised HTML → AnnotatedString with tappable links and timestamps)

private val entities: List<Pair<String, String>> = listOf("&nbsp;" to " ", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&#39;" to "'", "&#x27;" to "'", "&amp;" to "&")

fun decodeEntities(s: String): String = entities.fold(s) { acc, e -> acc.replace(e.first, e.second) }

/// The notes without markup (for 2-line previews).
fun plainText(html: String): String {
    var s = html.replace(Regex("""<br\s*/?>|</p>"""), " ")
    s = s.replace(Regex("""<[^>]+>"""), "")
    return decodeEntities(s).replace(Regex("""\s+"""), " ").trim(' ', '\t')
}

/// `<a href="#t=SECS" data-seek="SECS">` become `encore-seek://SECS` links; other links stay.
/// The links are `LinkAnnotation.Url`s: the page's `LocalUriHandler` (SwiftUI's `openURL`) opens them.
fun showNotes(html: String): AnnotatedString {
    var s = html.replace(Regex("""<br\s*/?>"""), "\n")
    s = s.replace(Regex("""</p>\s*"""), "\n\n")
    s = s.replace(Regex("""<li[^>]*>"""), "• ")
    s = s.replace(Regex("""</li>"""), "\n")
    val out = AnnotatedString.Builder()
    val link = Regex("""<a\b([^>]*)>(.*?)</a>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    var last = 0
    fun text(raw: String): String = decodeEntities(raw.replace(Regex("""<[^>]+>"""), ""))
    for (m in link.findAll(s)) {
        out.append(text(s.substring(last, m.range.first)))
        val attrs = m.groupValues[1]
        val piece = text(m.groupValues[2])
        val seek = attrs.firstMatch("""data-seek="(\d+(?:\.\d+)?)"""") ?: attrs.firstMatch("""href="#t=(\d+(?:\.\d+)?)"""")
        val href = attrs.firstMatch("""href="([^"]+)"""")?.let { decodeEntities(it) }
        if (seek != null) {
            out.pushLink(LinkAnnotation.Url("encore-seek://$seek", TextLinkStyles(SpanStyle(color = Palette.accentText))))
            out.append(piece)
            out.pop()
        } else if (href != null && isUrl(href)) {
            out.pushLink(LinkAnnotation.Url(href, TextLinkStyles(SpanStyle(color = Palette.text, textDecoration = TextDecoration.Underline))))
            out.append(piece)
            out.pop()
        } else {
            out.append(piece)
        }
        last = m.range.last + 1
    }
    out.append(text(s.substring(last)))
    return out.toAnnotatedString()
}

/// `URL(string:)` takes it.
private fun isUrl(s: String): Boolean = s.isNotEmpty() && try { java.net.URI(s); true } catch (_: Exception) { false }

private fun String.firstMatch(pattern: String): String? = Regex(pattern).find(this)?.groupValues?.getOrNull(1)

/** Show-notes text: links open through `LocalUriHandler`, the text can be selected (`.textSelection(.enabled)`). */
@Composable
private fun NotesText(notes: AnnotatedString, font: Typo.Font, lineLimit: Int, modifier: Modifier = Modifier, selectable: Boolean = false) {
    val body = @Composable { Text(notes, modifier.animateContentSize(Motion.quick()), font = font, color = Palette.subdued, lineLimit = lineLimit) }
    if (selectable) SelectionContainer { body() } else body()
}

// MARK: show page

@Composable
fun ShowView(id: String) {
    val app = LocalAppModel.current
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf<PodcastShowPage?>(null) }
    var sort by remember { mutableStateOf(EpisodeSort.newest) }
    var aboutExpanded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var moreFailed by remember { mutableStateOf(false) }
    val loadingMore = remember { booleanArrayOf(false) }

    /// The next page when the list nears its end (`podcast_show_more`).
    fun loadMore() {
        val p = page ?: return
        val token = p.continuation ?: return
        if (loadingMore[0]) return
        loadingMore[0] = true
        scope.launch {
            try {
                val more = app.core.podcastShowMore(id = id, continuation = token, sort = sort)
                val now = page
                if (now == null || now.continuation != token) return@launch
                page = now.copy(episodes = now.episodes + more.episodes, continuation = more.continuation)
            } catch (error: Throwable) {
                if (FriendlyError.isCancellation(error)) throw error
                friendlyError(error, "Couldn't load more episodes")
                moreFailed = true
            } finally {
                loadingMore[0] = false
            }
        }
    }

    /// Spotify plays the latest unplayed episode (or resumes the one in progress).
    fun playLatest() {
        val eps = page?.episodes ?: emptyList()
        val current = eps.indexOfFirst { it.id == app.player.now?.videoId }
        if (current >= 0) { playEpisodes(app, eps, at = current); return }
        val i = eps.indexOfFirst { app.podcasts.progressOf(it).started }.takeIf { it >= 0 }
            ?: eps.indexOfFirst { !app.podcasts.progressOf(it).played }.takeIf { it >= 0 } ?: 0
        playEpisodes(app, eps, at = i)
    }

    @Composable
    fun header(offset: Float, playing: Boolean) {
        val shrink = max(0.6f, min(1f, 1 - offset / 400))
        val show = page?.show
        val followed = show?.let { app.podcasts.isFollowed(it.id) } ?: false
        Column(Modifier.padding(horizontal = Space.gutter).padding(bottom = Space.s), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            ArtImage(
                url = show?.thumbnail,
                modifier = Modifier.padding(top = 96.dp).padding(bottom = Space.s).fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally)
                    .alpha(min(1f, max(0f, 1.4f - offset / 220)))
                    .graphicsLayer { scaleX = shrink; scaleY = shrink; transformOrigin = TransformOrigin(0.5f, 1f) }
                    .shadow(Color.Black.opacity(0.5), radius = 20.dp, y = 8.dp, shape = ContinuousRoundedRectangle(Radius.l))
                    .size(200.dp),
                px = 720, radius = Radius.l,
            )
            Text(show?.title ?: " ", Modifier.semantics { heading() }, font = Typo.font(26, Typo.Weight.bold), lineLimit = 2)
            Text(show?.author ?: " ", font = Typo.font(14, Typo.Weight.semibold), color = Palette.subdued)
            ForegroundStyle(Palette.subdued) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.l + 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button({
                        val sh = show ?: return@Button
                        val on = app.podcasts.toggleFollow(sh)
                        Haptics.impact(Haptics.Style.light)
                        app.showToast(if (on) "Added to Your Library" else "Removed from Your Library")
                    }, Modifier.testTag("show-follow"), enabled = show != null) { // nothing to follow until the show has loaded
                        Box(Modifier.stroke(1.dp, if (followed) Palette.text else Palette.dim, Capsule).height(32.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                            Text(if (followed) "Following" else "Follow", font = Typo.font(13, Typo.Weight.bold), color = Palette.text)
                        }
                    }
                    Button({ show?.let { app.sheet = SheetSubject.Show(it) } }, Modifier.semantics { contentDescription = "More options" }) { Icon("dots-three", size = 26.dp) }
                    Spacer(Modifier.weight(1f))
                    PlayCircleButton(playing = playing, modifier = Modifier.playAnchor().testTag("entity-play"), action = ::playLatest)
                }
            }
            val d = show?.description
            if (!d.isNullOrEmpty()) {
                Column(Modifier.padding(top = Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    Text("About", font = Typo.font(18, Typo.Weight.bold))
                    Text(d, Modifier.animateContentSize(Motion.quick()), font = Typo.font(14), color = Palette.subdued, lineLimit = if (aboutExpanded) Int.MAX_VALUE else 3)
                    Button({ aboutExpanded = !aboutExpanded }) {
                        Text(if (aboutExpanded) "Show less" else "Show more", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                    }
                }
            }
        }
    }

    val eps = page?.episodes ?: emptyList()
    val keys = remember(eps) { uniqueKeys(eps.map { it.id }) }
    val playingThis = eps.any { it.id == app.player.now?.videoId }
    EntityScaffoldLazy(title = page?.show?.title ?: "", artURL = page?.show?.thumbnail, isPlayingThis = playingThis, onPlay = ::playLatest,
        header = { off -> header(off, playing = playingThis && !app.player.paused) }) {
        // A show has hundreds of episodes: the rows are lazy items of the page's list (a `LazyVStack` on iOS).
        item(key = "show-episodes-title") {
            Row(Modifier.padding(horizontal = Space.gutter).padding(top = Space.l).padding(bottom = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                Text("All episodes", font = Typo.font(18, Typo.Weight.bold))
                Spacer(Modifier.weight(1f))
                Menu(Modifier.testTag("show-sort"), content = {
                    Button("Newest first", checked = sort == EpisodeSort.newest) { sort = EpisodeSort.newest }
                    Button("Oldest first", checked = sort == EpisodeSort.oldest) { sort = EpisodeSort.oldest }
                }) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon("arrows-down-up", size = 14.dp, tint = Palette.text)
                        Text(if (sort == EpisodeSort.newest) "Newest" else "Oldest", font = Typo.font(13, Typo.Weight.semibold), color = Palette.text)
                    }
                }
            }
        }
        itemsIndexed(eps, key = { i, _ -> keys[i] }, contentType = { _, _ -> "episode" }) { i, e ->
            EpisodeRow(episode = e, modifier = Modifier.onAppear { if (i >= eps.size - 3) loadMore() }, showShowTitle = false) { playEpisodes(app, eps, at = i) }
        }
        item(key = "show-episodes-end") {
          Column(Modifier.fillMaxWidth()) {
            val p = page
            if (p == null) EntityLoadState(failed = failed) { failed = false; attempt += 1 }
            if (p != null && p.episodes.isEmpty()) {
                Text("No episodes yet", Modifier.padding(top = Space.xxl).fillMaxWidth().testTag("show-empty"), font = Typo.font(16, Typo.Weight.bold), textAlign = TextAlign.Center)
            }
            if (moreFailed) {
                Button({ moreFailed = false; loadMore() }, Modifier.testTag("show-more-retry")) {
                    Box(Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.Center) {
                        Text("Couldn't load more episodes. Try again", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                    }
                }
            }
          }
        }
    }
    LaunchedEffect("$id|${sort.rawValue}#$attempt") {
        try {
            page = app.core.podcastShow(id = id, sort = sort)
            failed = false
        } catch (error: Throwable) {
            if (FriendlyError.isCancellation(error)) throw error
            friendlyError(error, "Couldn't load this show")
            failed = true
        }
    }
}

/// Lazy-list keys from ids: an id that comes twice (a feed that repeats an episode) gets its position added.
internal fun uniqueKeys(ids: List<String>): List<String> {
    val seen = HashSet<String>()
    return ids.mapIndexed { i, id -> if (seen.add(id)) id else "$id#$i" }
}

// MARK: chapters (stream: chapters)

/// Chapter rows: optional art, title (accent while it plays) and start time. A tap jumps there.
@Composable
fun ChapterRows(
    chapters: List<PodcastChapter>,
    modifier: Modifier = Modifier,
    active: Int = -1,
    /// Index of `chapters[0]` in the full list, when showing a slice.
    offset: Int = 0,
    onPick: (PodcastChapter) -> Unit,
) {
    Column(modifier) {
        chapters.forEachIndexed { i, c ->
            val on = offset + i == active
            Button({ onPick(c) }, Modifier.semantics(mergeDescendants = true) { contentDescription = "${c.title}, ${c.startLabel}"; selected = on }, style = PlainButtonStyle) {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                    c.img?.let { ArtImage(url = it, modifier = Modifier.size(40.dp), px = 144, radius = Radius.xs) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(c.title, font = Typo.rowTitle, color = if (on) Palette.accentText else Palette.text, lineLimit = 2)
                        Text(c.startLabel, font = Typo.rowSubtitle.monospacedDigit(), color = Palette.subdued)
                    }
                    // Spacer(minLength: 0): the HStack still puts its spacing before it.
                    Spacer(Modifier.width(0.dp))
                }
            }
        }
    }
}

/// Spotify's Chapters sheet for the playing episode: "Chapters" (and "These chapters are
/// auto-generated." when YouTube made them), then a row per chapter: its frame (YouTube's chapter
/// thumbnail, else the episode's art), the title on up to two lines and its length; the playing one
/// in accent. A tap jumps there.
@Composable
fun ChaptersSheet() {
    val app = LocalAppModel.current
    val dismiss = LocalDismiss.current
    val p = app.player
    val id = if (p.current?.isEpisode == true) p.current?.videoId ?: "" else ""
    val list = app.podcasts.chapters[id] ?: emptyList()
    val active = chapterAt(list, p.position)
    val art = p.current?.thumbnail ?: p.now?.thumbnail
    val state = rememberLazyListState()

    @Composable
    fun row(c: PodcastChapter, on: Boolean, art: String?) {
        Button({
            Haptics.selection()
            app.player.seek(c.startSecs)
            dismiss()
        }, Modifier.semantics(mergeDescendants = true) { contentDescription = listOfNotNull(c.title, c.durationLabel).joinToString(", "); selected = on }, style = PlainButtonStyle) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                ArtImage(url = c.img ?: art, modifier = Modifier.clipToBounds().size(width = 80.dp, height = 45.dp), px = 240, radius = Radius.xs)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(c.title, font = Typo.rowTitle, color = if (on) Palette.accentText else Palette.text, lineLimit = 2, textAlign = TextAlign.Start)
                    val d = c.durationLabel
                    if (!d.isNullOrEmpty()) Text(d, font = Typo.rowSubtitle, color = Palette.subdued)
                }
                // Spacer(minLength: 0): the HStack still puts its spacing before it.
                Spacer(Modifier.width(0.dp))
            }
        }
    }

    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxSize().testTag("chapters-sheet")) {
            Column(Modifier.padding(horizontal = Space.gutter).padding(top = Space.xl).padding(bottom = Space.m), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Chapters", Modifier.semantics { heading() }, font = Typo.font(20, Typo.Weight.bold))
                if (app.podcasts.chaptersAuto.contains(id)) {
                    Text("These chapters are auto-generated.", Modifier.testTag("chapters-auto"), font = Typo.font(13), color = Palette.subdued)
                }
            }
            LazyVStack(Modifier.weight(1f).fillMaxWidth(), state = state,
                contentPadding = PaddingValues(bottom = Space.l + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())) {
                itemsIndexed(list, key = { _, c -> c.startSecs }) { i, c -> row(c, on = i == active, art = art) }
            }
        }
    }
    // `.onAppear { if active > 2 { proxy.scrollTo(active, anchor: .center) } }`
    LaunchedEffect(Unit) {
        if (active > 2) {
            state.scrollToItem(active)
            val info = state.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.index == active } ?: return@LaunchedEffect
            state.scrollBy(-((info.viewportEndOffset - info.viewportStartOffset) - item.size) / 2f)
        }
    }
}

// MARK: episode page

@Composable
fun EpisodeView(id: String) {
    val app = LocalAppModel.current
    var episode by remember { mutableStateOf<PodcastEpisode?>(null) }
    var notesExpanded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var allChapters by remember { mutableStateOf(false) }

    fun play() { episode?.let { playEpisodes(app, listOf(it), at = 0) } }

    /// A tapped timestamp: seek if this episode plays, otherwise start it there.
    fun seek(secs: Double) {
        val e = episode ?: return
        playEpisodes(app, listOf(e), at = 0, startSecs = secs)
    }

    @Composable
    fun header(offset: Float, isCurrent: Boolean) {
        val e = episode
        val saved = e?.let { app.podcasts.isSaved(it) } ?: false
        Column(Modifier.padding(horizontal = Space.gutter).padding(bottom = Space.s), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            Row(Modifier.padding(top = 112.dp).fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                ArtImage(url = e?.thumbnail, modifier = Modifier.shadow(Color.Black.opacity(0.45), radius = 16.dp, y = 6.dp, shape = ContinuousRoundedRectangle(Radius.l)).size(120.dp),
                    px = 480, radius = Radius.l)
            }
            Text(e?.title ?: " ", Modifier.semantics { heading() }, font = Typo.font(22, Typo.Weight.bold), lineLimit = 4)
            Button({ e?.showId?.let { app.router.push(Route.Show(it)) } }, style = PlainButtonStyle) {
                Text(e?.showTitle ?: " ", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
            }
            if (e != null) EpisodeMeta(episode = e)
            ForegroundStyle(Palette.subdued) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.l + 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button({
                        if (e == null) return@Button
                        val on = app.podcasts.toggleSaved(e)
                        Haptics.impact(Haptics.Style.light)
                        app.showToast(if (on) "Added to Your Episodes" else "Removed from Your Episodes")
                    }, Modifier.semantics { contentDescription = if (saved) "Remove from Your Episodes" else "Add to Your Episodes" }) {
                        Icon(if (saved) "check-circle" else "plus-circle", fill = saved, size = 26.dp, tint = if (saved) Palette.accent else Palette.subdued)
                    }
                    if (e != null) EpisodeDownloadButton(episode = e, size = 26.dp)
                    Button({ if (e != null) ShareSheet.present(ShareLinks.episode(e), app) }, Modifier.semantics { contentDescription = "Share" }) { Icon("export", size = 26.dp) }
                    Button({ if (e != null) app.sheet = SheetSubject.Episode(e) }, Modifier.semantics { contentDescription = "More options" }) { Icon("dots-three", size = 26.dp) }
                    Spacer(Modifier.weight(1f))
                    PlayCircleButton(playing = isCurrent && !app.player.paused, modifier = Modifier.playAnchor().testTag("entity-play"), action = ::play)
                }
            }
        }
    }

    val e = episode
    val isCurrent = app.player.now?.videoId == id
    val chapters = app.podcasts.chapters[id] ?: emptyList()
    // `.environment(\.openURL, …)`: a timestamp link seeks; anything else opens as usual.
    val system = LocalUriHandler.current
    val doSeek by rememberUpdatedState<(Double) -> Unit>(::seek)
    val openURL = remember(system) {
        object : UriHandler {
            override fun openUri(uri: String) {
                val secs = if (uri.startsWith("encore-seek://")) uri.removePrefix("encore-seek://").toDoubleOrNull() else null
                if (secs != null) doSeek(secs) else system.openUri(uri)
            }
        }
    }
    EntityScaffold(title = e?.title ?: "", artURL = e?.thumbnail, isPlayingThis = isCurrent, onPlay = ::play,
        header = { off -> header(off, isCurrent = isCurrent) }) {
        Column(Modifier.padding(horizontal = Space.gutter).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            if (e == null) EntityLoadState(failed = failed) { failed = false; attempt += 1 }
            if (e != null) Text("Episode description", Modifier.padding(top = Space.l), font = Typo.font(18, Typo.Weight.bold))
            val d = e?.description
            if (d != null) {
                CompositionLocalProvider(LocalUriHandler provides openURL) {
                    NotesText(remember(d) { showNotes(d) }, font = Typo.font(15), lineLimit = if (notesExpanded) Int.MAX_VALUE else 8, selectable = true)
                }
                Button({ notesExpanded = !notesExpanded }) {
                    Text(if (notesExpanded) "Show less" else "Show more", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                }
            }
            if (chapters.isNotEmpty()) {
                Text("Chapters", Modifier.padding(top = Space.l).semantics { heading() }, font = Typo.font(18, Typo.Weight.bold))
                ChapterRows(chapters = if (allChapters) chapters else chapters.take(5), modifier = Modifier.animateContentSize(Motion.quick()).testTag("episode-chapters"),
                    active = if (isCurrent) chapterAt(chapters, app.player.position) else -1) { seek(it.startSecs) }
                if (chapters.size > 5) {
                    Button({ allChapters = !allChapters }) {
                        Text(if (allChapters) "Show fewer chapters" else "Show all ${chapters.size} chapters", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                    }
                }
            }
            val showId = e?.showId
            if (e != null && showId != null) {
                Button({ app.router.push(Route.Show(showId)) }, Modifier.padding(top = Space.l).fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally)) {
                    Box(Modifier.stroke(1.dp, Palette.dim, Capsule).height(36.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                        Text("See all episodes", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                    }
                }
            }
        }
    }
    LaunchedEffect(id) { app.podcasts.loadChapters(id) }
    LaunchedEffect("$id#$attempt") {
        try {
            episode = app.core.podcastEpisode(id = id)
            failed = false
        } catch (error: Throwable) {
            if (FriendlyError.isCancellation(error)) throw error
            friendlyError(error, "Couldn't load this episode")
            failed = true
        }
    }
}

// MARK: Now Playing's "About this episode" (stream: pod-fixes)

/// Under the player, where a song has its lyrics card: the date · length line and the show notes
/// (5 lines, Show more), as the desktop's `EpisodeCard` and Spotify do.
@Composable
fun EpisodeAboutCard(modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    var episode by remember { mutableStateOf<PodcastEpisode?>(null) }
    var expanded by remember { mutableStateOf(false) }
    val id = if (app.player.current?.isEpisode == true) app.player.current?.videoId else null
    ForegroundStyle(Palette.text) {
        Column(
            modifier.padding(horizontal = Space.gutter).fillMaxWidth().background(Palette.elevatedHighlight, RoundedRectangle(Radius.xl)).padding(Space.l).testTag("np-episode-about"),
            verticalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            Text("About this episode", font = Typo.font(16, Typo.Weight.bold))
            val e = episode
            if (e != null && e.id == id) {
                EpisodeMeta(episode = e)
                val d = e.description
                if (!d.isNullOrEmpty()) {
                    NotesText(remember(d) { showNotes(d) }, font = Typo.font(14), lineLimit = if (expanded) Int.MAX_VALUE else 5)
                    if (d.length > 220) {
                        Button({ expanded = !expanded }) {
                            Text(if (expanded) "Show less" else "Show more", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(id) {
        expanded = false
        if (id == null) { episode = null; return@LaunchedEffect }
        episode = try { app.core.podcastEpisode(id = id) } catch (error: Throwable) { if (FriendlyError.isCancellation(error)) throw error; null }
    }
}

// MARK: Your Episodes / New Episodes

enum class EpisodeListKind { saved, new }

@Composable
fun EpisodeListView(kind: EpisodeListKind) {
    val app = LocalAppModel.current
    val eps = if (kind == EpisodeListKind.saved) app.podcasts.saved else app.podcasts.newEpisodes
    val title = if (kind == EpisodeListKind.saved) "Your Episodes" else "New Episodes"
    val tint = if (kind == EpisodeListKind.saved) Palette.accentTile else Color(hex = "#7d4bb8")
    val keys = remember(eps) { uniqueKeys(eps.map { it.id }) }
    EntityScaffoldLazy(title = title, artURL = null, fixedTint = tint, isPlayingThis = eps.any { it.id == app.player.now?.videoId },
        onPlay = { playEpisodes(app, eps, at = 0) },
        header = { off ->
            EntityHeader(offset = off, cover = { EpisodeListTile(kind = kind, size = 240.dp) }, title = title,
                meta = if (kind == EpisodeListKind.saved) "${eps.size} episodes" else "Episodes from the shows you follow",
                actions = {}, playing = eps.any { it.id == app.player.now?.videoId } && !app.player.paused,
                onShuffle = {}, onPlay = { playEpisodes(app, eps, at = 0) })
        }) {
        if (eps.isEmpty()) item(key = "episodes-empty") {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.padding(top = 48.dp).padding(horizontal = Space.xxl), verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (kind == EpisodeListKind.saved) "Add to Your Episodes" else "No new episodes", font = Typo.font(18, Typo.Weight.bold))
                    Text(if (kind == EpisodeListKind.saved) "Save episodes to listen to later. Tap + on any episode." else "Follow shows to see their newest episodes here.",
                        font = Typo.meta, color = Palette.subdued, textAlign = TextAlign.Center)
                }
            }
        }
        itemsIndexed(eps, key = { i, _ -> keys[i] }, contentType = { _, _ -> "episode" }) { i, e ->
            EpisodeRow(episode = e) { playEpisodes(app, eps, at = i) }
        }
    }
    LaunchedEffect(Unit) { app.podcasts.refresh() }
}

/// The Your Episodes (deep pink, bookmark) / New Episodes (purple, bell) tile.
@Composable
fun EpisodeListTile(kind: EpisodeListKind, size: Dp, modifier: Modifier = Modifier) {
    // bottomLeading → topTrailing
    val colors = if (kind == EpisodeListKind.saved) listOf(Palette.accentTileDeep, Palette.accentTile) else listOf(Color(hex = "#5038a0"), Color(hex = "#a78bfa"))
    Box(
        modifier.size(size).clip(RoundedRectangle(Radius.s)).background(Brush.linearGradient(colors,
            start = androidx.compose.ui.geometry.Offset(0f, Float.POSITIVE_INFINITY), end = androidx.compose.ui.geometry.Offset(Float.POSITIVE_INFINITY, 0f))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (kind == EpisodeListKind.saved) "bookmark-simple" else "bell", fill = true, size = size * 0.4f, tint = if (kind == EpisodeListKind.saved) Palette.accent else Color.White)
    }
}

// MARK: speed sheet

@Composable
fun SpeedSheet() {
    val app = LocalAppModel.current
    val dismiss = LocalDismiss.current
    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxSize().testTag("speed-sheet")) {
            Text("Playback speed", Modifier.padding(horizontal = Space.gutter).padding(top = Space.xl).padding(bottom = Space.m), font = Typo.font(16, Typo.Weight.bold))
            Divider()
            ScrollView(Modifier.weight(1f)) {
                Column(Modifier.padding(vertical = Space.s).navigationBarsPadding()) {
                    for (r in SpeedSheet.rates) {
                        val on = abs(app.settings.speed - r) < 0.01
                        Button({
                            Haptics.selection()
                            app.settings.setSpeed(r)
                            dismiss()
                        }, Modifier.semantics { selected = on }, style = PlainButtonStyle) {
                            Row(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = Space.gutter), verticalAlignment = Alignment.CenterVertically) {
                                Text(speedLabel(r), font = Typo.font(16, if (on) Typo.Weight.bold else Typo.Weight.regular), color = if (on) Palette.accentText else Palette.text)
                                Spacer(Modifier.weight(1f))
                                if (on) Icon("check", size = 20.dp, tint = Palette.accent)
                            }
                        }
                    }
                }
            }
        }
    }
}

object SpeedSheet {
    val rates: List<Double> = listOf(0.5, 0.8, 1.0, 1.2, 1.5, 1.8, 2.0, 2.5, 3.0)
}

fun speedLabel(r: Double): String {
    val s = if (r == Math.rint(r)) r.toInt().toString() else BigDecimal(r.toString()).stripTrailingZeros().toPlainString()
    return "${s}x"
}

// MARK: sheets

fun episodeSheetRows(app: AppModel, e: PodcastEpisode): List<SheetRow> {
    val saved = app.podcasts.isSaved(e)
    val played = app.podcasts.progressOf(e).played
    val r = mutableListOf(
        SheetRow(icon = if (saved) "check-circle" else "plus-circle", fill = saved, title = if (saved) "Remove from Your Episodes" else "Add to Your Episodes",
                 tint = if (saved) Palette.accent else Palette.text) {
            val on = app.podcasts.toggleSaved(e)
            app.showToast(if (on) "Added to Your Episodes" else "Removed from Your Episodes")
        },
        SheetRow(icon = "check-circle", fill = played, title = if (played) "Mark as unplayed" else "Mark as played") { app.podcasts.markPlayed(e, !played) },
        episodeDownloadRow(app, song = e.song, episode = e),
        SheetRow(icon = "queue", title = "Add to queue") { app.queue(listOf(e.song), from = e.showTitle) },
    )
    e.showId?.let { s ->
        r.add(SheetRow(icon = "microphone", title = "Go to show") { app.router.nowPlayingOpen = false; app.router.push(Route.Show(s)) })
    }
    r.add(SheetRow(icon = "share-network", title = "Share") { ShareSheet.presentAfterSheet(ShareLinks.episode(e), app) })
    return r
}

fun showSheetRows(app: AppModel, s: PodcastShow): List<SheetRow> {
    val followed = app.podcasts.isFollowed(s.id)
    return listOf(
        SheetRow(icon = if (followed) "check-circle" else "plus-circle", fill = followed, title = if (followed) "Unfollow" else "Follow",
                 tint = if (followed) Palette.accent else Palette.text) {
            val on = app.podcasts.toggleFollow(s)
            app.showToast(if (on) "Added to Your Library" else "Removed from Your Library")
        },
        SheetRow(icon = "check-circle", title = "Mark all as played") {
            app.scope.launch { if (app.podcasts.markAllPlayed(showId = s.id)) app.showToast("Marked all episodes as played") }
        },
        SheetRow(icon = "share-network", title = "Share") { ShareSheet.presentAfterSheet(ShareLinks.show(s), app) },
    )
}

// MARK: search ("Podcasts & Shows" chip)

@Composable
fun PodcastSearchResultsView(query: String, modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    var results by remember { mutableStateOf<PodcastSearchResults?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val state = rememberLazyListState()
    // `.scrollDismissesKeyboard(.immediately)`
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(state.isScrollInProgress) { if (state.isScrollInProgress) keyboard?.hide() }

    LazyVStack(modifier.fillMaxSize(), state = state) {
        val r = results
        if (r == null) item { EntityLoadState(failed = failed) { failed = false; attempt += 1 } }
        if (r != null && r.shows.isEmpty() && r.episodes.isEmpty()) item {
            Text("No podcasts found for “$query”", Modifier.padding(top = Space.xxl).padding(horizontal = Space.gutter).fillMaxWidth(),
                font = Typo.font(16, Typo.Weight.bold), textAlign = TextAlign.Center)
        }
        if (r != null && r.shows.isNotEmpty()) {
            item { Text("Podcasts", Modifier.padding(horizontal = Space.gutter).padding(vertical = Space.s), font = Typo.font(18, Typo.Weight.bold)) }
            item {
                LazyHStack(contentPadding = PaddingValues(horizontal = Space.gutter), spacing = Space.l) {
                    items(r.shows.take(10), key = { it.id }) { s ->
                        Button({ app.router.push(Route.Show(s.id)) },
                            Modifier.testTag("show-card").simultaneousLongPress(0.45) { Haptics.impact(Haptics.Style.medium); app.sheet = SheetSubject.Show(s) },
                            style = PressScale()) {
                            MediaCard(title = s.title, subtitle = s.author, thumbnail = s.thumbnail, size = Metrics.cardSmall)
                        }
                    }
                }
            }
        }
        if (r != null && r.episodes.isNotEmpty()) {
            item { Text("Episodes", Modifier.padding(horizontal = Space.gutter).padding(top = Space.l), font = Typo.font(18, Typo.Weight.bold)) }
            itemsIndexed(r.episodes, key = { _, e -> e.id }) { i, e ->
                EpisodeRow(episode = e, showDescription = false) { playEpisodes(app, r.episodes, at = i) }
            }
        }
    }
    LaunchedEffect("$query#$attempt") {
        // Debounced: the directories rate-limit (podcasts.md).
        delay(300)
        try {
            results = app.core.podcastSearch(query = query)
            failed = false
        } catch (error: Throwable) {
            if (FriendlyError.isCancellation(error)) throw error
            friendlyError(error, "Couldn't search podcasts")
            results = null
            failed = true
        }
    }
}
