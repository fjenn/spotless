// stream: audiobooks — LibriVox books (crates/core/src/audiobooks): the book page, the chapter row
// and Now Playing's chapter card. A chapter is a podcast episode (`PODURL:` + MP3), so playback,
// resume, speed and downloads are the podcast path.
// The models (`Audiobook`, `AudiobookResume`, `AudiobookPage`, `audiobookId(fromShow:)`) are in
// `app.spotless.core` (ModelsFeatures.kt) and the saved books store (`AudiobookStore`) in
// `app.spotless.app` (FeatureStores.kt), because the layers below the screens hold them.
package app.spotless.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.spotless.app.AppModel
import app.spotless.app.ConfirmRequest
import app.spotless.app.FriendlyError
import app.spotless.app.LocalAppModel
import app.spotless.app.friendlyError
import app.spotless.components.EqualizerGlyph
import app.spotless.components.Icon
import app.spotless.components.PlayCircleButton
import app.spotless.core.AudiobookPage
import app.spotless.core.DownloadCollection
import app.spotless.core.PlayContext
import app.spotless.core.PodcastEpisode
import app.spotless.core.episodeLength
import app.spotless.design.ArtImage
import app.spotless.design.stroke
import app.spotless.design.Axis
import app.spotless.design.Button
import app.spotless.design.Color
import app.spotless.design.Capsule
import app.spotless.design.ContinuousRoundedRectangle
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/// Play the book from chapter `index` (default: where it was left); the chapter's saved position
/// resumes in the core like any episode's.
fun playBook(app: AppModel, page: AudiobookPage, at: Int? = null) {
    val i = at ?: page.resume.index
    if (i !in page.chapters.indices) return
    if (app.player.now?.videoId == page.chapters[i].id) { app.player.togglePause(); return }
    app.player.play(page.chapters.map { it.song }, at = i, context = PlayContext(kind = PlayContext.Kind.audiobook, id = page.book.id, title = page.book.title))
}

fun toggleBookDownload(app: AppModel, page: AudiobookPage) {
    val id = "abook:${page.book.id}"
    if (app.downloads.isCollectionDownloaded(id)) {
        app.confirm = ConfirmRequest(title = "Remove from Downloads?", message = "You won't be able to play this offline.", action = "Remove") {
            app.downloads.remove(id)
        }
    } else {
        app.downloads.add(DownloadCollection(id = id, kind = "audiobook", title = page.book.title, subtitle = page.book.author, thumbnail = page.book.thumbnail),
                          songs = page.chapters.map { it.song })
        Haptics.impact(Haptics.Style.light)
    }
}

// MARK: chapter row

/// Number (equalizer while playing), title, "18 min" / "5 min left" with a progress line, a check
/// once heard. A tap plays the chapter.
@Composable
fun BookChapterRow(chapter: PodcastEpisode, number: Int, modifier: Modifier = Modifier, onPlay: () -> Unit) {
    val app = LocalAppModel.current
    val p = app.podcasts.progressOf(chapter)
    val dur = chapter.durationSecs ?: p.durationSecs
    val current = app.player.now?.videoId == chapter.id
    Button(onPlay, modifier.testTag("book-chapter").semantics(mergeDescendants = true) { contentDescription = "Chapter $number, ${chapter.title}" }, style = PlainButtonStyle) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(vertical = Space.s + 2.dp), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) {
                if (current) EqualizerGlyph(animating = !app.player.paused)
                else Text("$number", font = Typo.font(15).monospacedDigit(), color = Palette.subdued, lineLimit = 1)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(chapter.title, font = Typo.rowTitle, color = if (current) Palette.accentText else Palette.text, lineLimit = 2)
                FontStyle(Typo.font(13), Palette.subdued) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (p.played) {
                            Icon("check-circle", fill = true, size = 14.dp, tint = Palette.accent)
                            Text("Finished", color = Palette.accentText, lineLimit = 1)
                        } else if (p.started) {
                            ProgressLine(fraction = p.fraction, modifier = Modifier.width(52.dp), color = Palette.text)
                            Text("${episodeLength(max(0.0, dur - p.positionSecs))} left", lineLimit = 1)
                        } else if (dur > 0) {
                            Text(episodeLength(dur), lineLimit = 1)
                        }
                    }
                }
            }
            // `Spacer(minLength: 0)`: the HStack's spacing sits before it too.
            Spacer(Modifier.width(0.dp))
            Icon(if (current && !app.player.paused) "pause-circle" else "play-circle", fill = true, size = 30.dp, tint = Palette.text)
        }
    }
}

// MARK: book page

@Composable
fun AudiobookView(id: String) {
    val app = LocalAppModel.current
    var page by remember { mutableStateOf<AudiobookPage?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var aboutExpanded by remember { mutableStateOf(false) }

    fun play() {
        val p = page ?: return
        if (p.chapters.any { it.id == app.player.now?.videoId }) { app.player.togglePause(); return }
        playBook(app, p)
    }

    @Composable
    fun header(offset: Float, playing: Boolean) {
        val shrink = max(0.6f, min(1f, 1 - offset / 400))
        val pg = page
        val book = pg?.book
        val saved = book?.let { app.books.isSaved(it.id) } ?: false
        val downloaded = book?.let { app.downloads.isCollectionDownloaded("abook:${it.id}") } ?: false
        val resume = pg?.resume
        val resuming = resume?.let { it.started && !it.finished } ?: false
        ForegroundStyle(Palette.text) {
            Column(Modifier.padding(horizontal = Space.gutter).padding(bottom = Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                ArtImage(
                    url = book?.thumbnail,
                    modifier = Modifier.padding(top = 96.dp).padding(bottom = Space.s).fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally)
                        .alpha(min(1f, max(0f, 1.4f - offset / 220)))
                        .graphicsLayer { scaleX = shrink; scaleY = shrink; transformOrigin = TransformOrigin(0.5f, 1f) }
                        .shadow(Color.Black.opacity(0.5), radius = 20.dp, y = 8.dp, shape = ContinuousRoundedRectangle(Radius.m))
                        .size(220.dp),
                    px = 720, radius = Radius.m,
                )
                Text(book?.title ?: " ", Modifier.semantics { heading() }, font = Typo.font(24, Typo.Weight.bold), lineLimit = 3)
                Text(book?.author ?: " ", font = Typo.font(15, Typo.Weight.semibold))
                book?.narrator?.let { n -> Text("Read by $n", font = Typo.font(13), color = Palette.subdued) }
                Text(listOf("Audiobook", book?.durationSecs?.let { episodeLength(it) } ?: "", book?.chapterCount?.let { "$it chapters" } ?: "")
                    .filter { it.isNotEmpty() }.joinToString(" • "),
                    font = Typo.font(13), color = Palette.subdued)
                Row(Modifier.padding(top = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.l + 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button({
                        val b = book ?: return@Button
                        val on = app.books.toggleSaved(b)
                        Haptics.impact(Haptics.Style.light)
                        app.showToast(if (on) "Added to Your Library" else "Removed from Your Library")
                    }, Modifier.testTag("book-save").semantics { contentDescription = if (saved) "Remove from Your Library" else "Add to Your Library" }, enabled = book != null) {
                        Icon(if (saved) "check-circle" else "plus-circle", fill = saved, size = 28.dp, tint = if (saved) Palette.accent else Palette.subdued)
                    }
                    Button({ pg?.let { toggleBookDownload(app, it) } }, Modifier.semantics { contentDescription = if (downloaded) "Remove download" else "Download" }, enabled = pg != null) {
                        Icon("arrow-circle-down", fill = downloaded, size = 28.dp, tint = if (downloaded) Palette.accent else Palette.subdued)
                    }
                    Spacer(Modifier.weight(1f))
                    PlayCircleButton(playing = playing,
                        modifier = Modifier.playAnchor().testTag("entity-play").semantics { contentDescription = if (playing) "Pause" else if (resuming) "Resume" else "Play" },
                        action = ::play)
                }
                if (resuming && pg != null && resume != null && resume.index in pg.chapters.indices) {
                    Button(::play, Modifier.testTag("book-resume"), style = PlainButtonStyle) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Resume:", font = Typo.font(13), color = Palette.subdued, lineLimit = 1)
                            Text(pg.chapters[resume.index].title, Modifier.weight(1f, fill = false), font = Typo.font(13, Typo.Weight.bold), color = Palette.text, lineLimit = 1)
                            val f = pg.book.progress
                            if (f != null && f >= 0.01) Text("• ${(f * 100).roundToInt()}% heard", font = Typo.font(13), color = Palette.subdued, lineLimit = 1)
                        }
                    }
                }
                val d = book?.description
                if (!d.isNullOrEmpty()) {
                    Column(Modifier.padding(top = Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                        Text("About this audiobook", font = Typo.font(18, Typo.Weight.bold))
                        Text(d, Modifier.animateContentSize(Motion.quick()), font = Typo.font(14), color = Palette.subdued, lineLimit = if (aboutExpanded) Int.MAX_VALUE else 4)
                        Button({ aboutExpanded = !aboutExpanded }) {
                            Text(if (aboutExpanded) "Show less" else "Show more", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                        }
                        ScrollView(axis = Axis.horizontal) {
                            Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                                for (g in (book?.genres ?: emptyList()) + listOf(book?.language ?: "", "Public domain • LibriVox").filter { it.isNotEmpty() }) {
                                    Box(Modifier.background(Color(hex = "#2a2a2a"), Capsule).height(30.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                                        Text(g, font = Typo.font(13), lineLimit = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val pg = page
    val playingThis = pg?.chapters?.any { it.id == app.player.now?.videoId } ?: false
    Box(Modifier.testTag("audiobook-page")) {
        EntityScaffoldLazy(title = pg?.book?.title ?: "", artURL = pg?.book?.thumbnail, isPlayingThis = playingThis, onPlay = ::play,
            header = { off -> header(off, playing = playingThis && !app.player.paused) }) {
            // A long book has a hundred chapters: lazy rows of the page's list.
            if (pg != null) {
                val keys = uniqueKeys(pg.chapters.map { it.id })
                item(key = "book-chapters-title") {
                    Text("Chapters", Modifier.padding(horizontal = Space.gutter).padding(top = Space.l).padding(bottom = Space.xs), font = Typo.font(18, Typo.Weight.bold))
                }
                itemsIndexed(pg.chapters, key = { i, _ -> keys[i] }, contentType = { _, _ -> "chapter" }) { i, c ->
                    BookChapterRow(chapter = c, number = i + 1) { playBook(app, pg, at = i) }
                }
            } else {
                item(key = "book-loading") { EntityLoadState(failed = failed) { failed = false; attempt += 1 } }
            }
        }
    }
    LaunchedEffect("$id#$attempt#${app.player.now?.videoId ?: ""}") {
        try {
            page = app.core.audiobookPage(id = id)
            failed = false
        } catch (error: Throwable) {
            if (FriendlyError.isCancellation(error)) throw error
            friendlyError(error, "Couldn't load this audiobook")
            failed = page == null
        }
    }
}

// MARK: Now Playing

/** `.padding(.horizontal, -x)`: the view is laid out `x` wider on each side than the room it takes. */
private fun Modifier.horizontalBleed(x: Dp): Modifier = layout { m, c ->
    val extra = x.roundToPx()
    val p = m.measure(c.copy(minWidth = c.minWidth + extra * 2, maxWidth = if (c.hasBoundedWidth) c.maxWidth + extra * 2 else c.maxWidth))
    layout((p.width - extra * 2).coerceAtLeast(0), p.height) { p.place(-extra, 0) }
}

/// The playing book's chapters around the current one, "Show all" for the rest. Hidden for
/// anything that isn't a book chapter.
@Composable
fun BookChaptersCard(modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    var page by remember { mutableStateOf<AudiobookPage?>(null) }
    var expanded by remember { mutableStateOf(false) }
    val now = if (app.player.current?.isEpisode == true) app.player.current?.videoId else null
    Column(modifier) {
        val pg = page
        val active = if (pg != null && now != null) pg.chapters.indexOfFirst { it.id == now } else -1
        if (pg != null && active >= 0 && pg.chapters.size > 1) {
            val start = if (expanded) 0 else max(0, min(active, pg.chapters.size - 3))
            val end = if (expanded) pg.chapters.size else min(pg.chapters.size, start + 3)
            ForegroundStyle(Palette.text) {
                Column(
                    Modifier.testTag("np-book-chapters").padding(horizontal = Space.gutter).fillMaxWidth()
                        .background(Palette.elevatedHighlight, RoundedRectangle(Radius.xl)).padding(Space.l),
                    verticalArrangement = Arrangement.spacedBy(Space.s),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Chapters", font = Typo.font(16, Typo.Weight.bold))
                            Text("${pg.book.title} • ${active + 1} of ${pg.chapters.size}", font = Typo.font(13), color = Palette.subdued, lineLimit = 1)
                        }
                        if (pg.chapters.size > 3) {
                            Button({ expanded = !expanded }) {
                                Box(Modifier.stroke(1.dp, Palette.muted, Capsule).height(32.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                                    Text(if (expanded) "Show less" else "Show all", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                                }
                            }
                        }
                    }
                    Column(Modifier.animateContentSize(Motion.quick())) {
                        for (i in start until end) {
                            key(i) { BookChapterRow(chapter = pg.chapters[i], number = i + 1, modifier = Modifier.horizontalBleed(Space.gutter)) { playBook(app, pg, at = i) } }
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(now) {
        if (now == null || !now.startsWith("PODURL:")) { page = null; return@LaunchedEffect }
        if (page?.chapters?.any { it.id == now } == true) return@LaunchedEffect
        page = try { app.core.audiobookForChapter(id = now) } catch (error: Throwable) { if (FriendlyError.isCancellation(error)) throw error; null }
    }
}
