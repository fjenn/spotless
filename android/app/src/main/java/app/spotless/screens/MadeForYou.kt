// Made for you hub (hero header + shelves of the generated mixes) and What's New (the Home bell):
// Spotify iOS layouts over the smart2 commands (`madeForYou`, `whatsNew`, `whatsNewMarkSeen`).
package app.spotless.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.spotless.app.LocalAppModel
import app.spotless.app.Route
import app.spotless.app.SheetSubject
import app.spotless.app.friendlyError
import app.spotless.components.Chip
import app.spotless.components.Icon
import app.spotless.components.PlayCircleButton
import app.spotless.components.SectionTitle
import app.spotless.components.SheetRow
import app.spotless.components.TrackRow
import app.spotless.core.BrowseItem
import app.spotless.core.BrowseKind
import app.spotless.core.CollectionMeta
import app.spotless.core.MfyCard
import app.spotless.core.MfyKind
import app.spotless.core.PlayContext
import app.spotless.core.PodcastEpisode
import app.spotless.core.SavedKind
import app.spotless.core.SongItem
import app.spotless.core.WhatsNew
import app.spotless.core.WhatsNewEpisode
import app.spotless.core.WhatsNewRelease
import app.spotless.core.episodeDate
import app.spotless.core.episodeLength
import app.spotless.design.ScrollEdgeEffect
import app.spotless.design.ArtImage
import app.spotless.design.Button
import app.spotless.design.Color
import app.spotless.design.Detent
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.LazyVStack
import app.spotless.design.LocalDismiss
import app.spotless.design.Metrics
import app.spotless.design.Oklab
import app.spotless.design.Palette
import app.spotless.design.PlainButtonStyle
import app.spotless.design.PresentationBackground
import app.spotless.design.PresentationCornerRadius
import app.spotless.design.PresentationDetents
import app.spotless.design.PresentationDragIndicator
import app.spotless.design.Radius
import app.spotless.design.Refreshable
import app.spotless.design.RoundedRectangle
import app.spotless.design.ScrollView
import app.spotless.design.Sheet
import app.spotless.design.Space
import app.spotless.design.SpotlessMarkGlyph
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.design.onTapGesture
import app.spotless.design.opacity
import app.spotless.design.shadow
import app.spotless.shell.SheetGlass
import app.spotless.shell.chromeInset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.floor

/**
 * Our mark: the dark-pink disc and black beamed note of the Spotless master
 * (assets/brand/spotless.svg; the app icon puts it on a black tile). The "Spotless" owner badge
 * on Made for you pages and the corner of generated covers; `size` is the disc's diameter.
 * The drawing itself is `app.spotless.design.SpotlessMarkGlyph` (shared with the generated covers).
 */
@Composable
fun SpotlessMark(modifier: Modifier = Modifier, size: Dp = 24.dp) = SpotlessMarkGlyph(size, modifier)

fun isMadeForYouId(id: String): Boolean = id.startsWith("MFY_") || id == "LIMUSIC_ON_REPEAT"
// `isDailyMixId` (Home's live Your Mix tiles, `dailymix:`) lives with the Router: `app.spotless.app.isDailyMixId`.

/** Back chevron in a dark disc, for pages with their own header. */
@Composable
fun BackButton(modifier: Modifier = Modifier) {
    val dismiss = LocalDismiss.current
    Button({ dismiss() }, modifier.semantics { contentDescription = "Back" }.testTag("back")) {
        Box(Modifier.size(34.dp).background(Color.Black.opacity(0.35), CircleShape), contentAlignment = Alignment.Center) {
            Icon("caret-left", size = 22.dp, tint = Palette.text)
        }
    }
}

// MARK: Made for you

@Composable
fun MadeForYouView() {
    val app = LocalAppModel.current
    var cards by remember { mutableStateOf(emptyList<MfyCard>()) }
    var loaded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    fun items(kinds: List<MfyKind>): List<BrowseItem> =
        cards.filter { kinds.contains(it.kind) }.map {
            BrowseItem(kind = BrowseKind.playlist, id = it.id, title = it.title, subtitle = it.description, thumbnail = it.thumbnail)
        }

    ForegroundStyle(Palette.text) {
        Box(Modifier.fillMaxSize().background(Palette.base)) {
            ScrollView(Modifier.fillMaxSize(), edgeVeil = false) {
                Column(Modifier.fillMaxWidth().chromeInset(), verticalArrangement = Arrangement.spacedBy(Space.xl)) {
                    Hero(cards)
                    if (cards.isEmpty()) {
                        if (loaded && !failed) {
                            Column(Modifier.testTag("mfy-empty").fillMaxWidth().padding(horizontal = Space.gutter),
                                verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("Your mixes are on the way", font = Typo.font(16, Typo.Weight.bold))
                                Text("Play some music you like and Made for you fills up with mixes built from it.",
                                    font = Typo.font(14), color = Palette.subdued, textAlign = TextAlign.Center)
                            }
                        } else {
                            EntityLoadState(failed = failed) { failed = false; loaded = false; attempt += 1 }
                        }
                    }
                    Shelf("Your Mixes", items(listOf(MfyKind.daily)))
                    Shelf("Discover new music", items(listOf(MfyKind.discoverWeekly, MfyKind.releaseRadar)))
                    Shelf("Unique for you", items(listOf(MfyKind.onRepeat, MfyKind.repeatRewind)))
                    Text("Made for you updates on its own: Your Mixes every day, Weekly Discoveries on Mondays, New Release Mix on Fridays.",
                        Modifier.padding(horizontal = Space.gutter), font = Typo.meta, color = Palette.subdued)
                }
            }
            ScrollEdgeEffect()
            BackButton(Modifier.statusBarsPadding().padding(start = Space.s + 2.dp).padding(top = 4.dp))
        }
    }
    LaunchedEffect(attempt) {
        // The cached mixes show at once; the fresh list replaces them. A failed read keeps the
        // cache, and only an empty page turns into the error with Try again.
        if (cards.isEmpty()) cards = app.settings.madeForYou
        try {
            val c = app.core.madeForYou()
            cards = c; app.settings.madeForYou = c
            failed = false
            loaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (error: Exception) {
            friendlyError(error, "Couldn't load Made for you")
            failed = true
            loaded = true
        }
    }
}

@Composable
private fun Hero(cards: List<MfyCard>) {
    val app = LocalAppModel.current
    Box(Modifier.fillMaxWidth().height(360.dp), contentAlignment = Alignment.BottomStart) {
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(Oklab.gradient(listOf(Color(hex = "#2d46b9"), Color(hex = "#1e3264").opacity(0.85), Palette.base)))))
        // A fan of the first covers, Spotify-hub style.
        Row(Modifier.fillMaxWidth().padding(bottom = 120.dp), horizontalArrangement = Arrangement.spacedBy((-40).dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            for ((i, c) in cards.take(3).withIndex()) {
                ArtImage(c.thumbnail, Modifier.zIndex(if (i == 1) 1f else 0f).graphicsLayer { rotationZ = (i - 1) * 8f }
                    .shadow(Color.Black.opacity(0.4), radius = 10.dp, y = 6.dp, shape = RoundedRectangle(Radius.s)).size(110.dp), px = 320, radius = Radius.s)
            }
        }
        Column(Modifier.padding(horizontal = Space.gutter), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            Text("Made for you", Modifier.semantics { heading() }, font = Typo.font(40, Typo.Weight.black), lineLimit = 1, minimumScaleFactor = 0.7f)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                SpotlessMark(size = 22.dp)
                Text("Made for ${app.localUser}", font = Typo.metaBold)
            }
            Button({ app.sheet = SheetSubject.AboutRecommendations }, Modifier.testTag("mfy-about-recs"), style = PlainButtonStyle) {
                Row(Modifier.defaultMinSize(minHeight = 32.dp), horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalAlignment = Alignment.CenterVertically) {
                    Icon("info", size = 16.dp, tint = Palette.subdued)
                    Text("About recommendations", font = Typo.metaBold, color = Palette.subdued)
                }
            }
        }
    }
}

@Composable
private fun Shelf(title: String, items: List<BrowseItem>) {
    if (items.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
            SectionTitle(title = title)
            CardShelf(items = items)
        }
    }
}

// MARK: What's New

@Composable
fun WhatsNewView() {
    val app = LocalAppModel.current
    var data by remember { mutableStateOf<WhatsNew?>(null) }
    var filter by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    val music: List<WhatsNewRelease> = if (filter == "Podcasts & Shows") emptyList() else data?.music ?: emptyList()
    val pods: List<WhatsNewEpisode> = if (filter == "Music") emptyList() else data?.podcasts ?: emptyList()

    fun LazyListScope.section(title: String, m: List<WhatsNewRelease>, p: List<WhatsNewEpisode>) {
        if (m.isNotEmpty() || p.isNotEmpty()) {
            item(key = "title-$title") {
                Text(title, Modifier.padding(horizontal = Space.gutter).padding(top = Space.l).padding(bottom = Space.xs), font = Typo.font(20, Typo.Weight.bold))
            }
            // Spotify interleaves by date; releases first, then episodes, both newest first.
            items(m, key = { "$title-r-${it.id}" }) { ReleaseRow(release = it) }
            items(p, key = { "$title-e-${it.id}" }) { NewEpisodeRow(episode = it.episode) }
        }
    }

    ForegroundStyle(Palette.text) {
        Refreshable({
            try { data = app.core.whatsNewRefreshed(); failed = false } catch (e: CancellationException) { throw e } catch (error: Exception) {
                // Pulled on purpose: say it didn't work, keep what's on screen.
                app.fail(friendlyError(error, "Couldn't check for new releases"))
                if (data == null) failed = true
            }
        }) {
            Column(Modifier.fillMaxSize().background(Palette.base).statusBarsPadding()) {
                Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = Space.s + 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                    BackButton()
                    Text("What's New", Modifier.weight(1f), font = Typo.font(20, Typo.Weight.bold))
                }
                Text("The latest releases from artists, podcasts, and shows you follow.",
                    Modifier.padding(horizontal = Space.gutter).padding(top = Space.s), font = Typo.meta, color = Palette.subdued)
                Row(Modifier.padding(horizontal = Space.gutter, vertical = Space.m), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    if (filter != null) {
                        Button({ filter = null }, Modifier.semantics { contentDescription = "Clear filter" }) {
                            Box(Modifier.size(Metrics.chipHeight).background(Color(hex = "#2a2a2a"), CircleShape), contentAlignment = Alignment.Center) { Icon("x", size = 16.dp) }
                        }
                    }
                    for (c in listOf("Music", "Podcasts & Shows").filter { filter == null || filter == it }) {
                        Chip(c, selected = filter == c) { filter = if (filter == c) null else c }
                    }
                }
                LazyVStack(Modifier.fillMaxWidth().weight(1f)) {
                    if (data == null) item { EntityLoadState(failed = failed) { failed = false; attempt += 1 } }
                    section("New", music.filter { it.isNew }, pods.filter { it.isNew })
                    section("Earlier", music.filter { !it.isNew }, pods.filter { !it.isNew })
                    if (data != null && music.isEmpty() && pods.isEmpty()) {
                        item {
                            Box(Modifier.fillMaxWidth().padding(top = 80.dp), contentAlignment = Alignment.Center) {
                                Text("Nothing new yet", Modifier.testTag("whatsnew-empty"), font = Typo.font(16, Typo.Weight.bold))
                            }
                        }
                    }
                    item { Spacer(Modifier.chromeInset()) }
                }
            }
        }
    }
    LaunchedEffect(attempt) {
        try {
            data = app.core.whatsNew()
            failed = false
        } catch (e: CancellationException) {
            throw e
        } catch (error: Exception) {
            friendlyError(error, "Couldn't load What's New")
            failed = true
            return@LaunchedEffect
        }
        // Nothing stored yet but you follow someone (the scheduled scan runs every few hours):
        // scan now, like a pull to refresh, instead of "Nothing new yet" for a new follow.
        val follows = app.library.snapshot.saved.any { it.kind == SavedKind.artist } || app.podcasts.follows.isNotEmpty()
        if (follows && (data?.let { it.music.isEmpty() && it.podcasts.isEmpty() } ?: true)) {
            try { data = app.core.whatsNewRefreshed() } catch (e: CancellationException) { throw e } catch (error: Exception) {
                // The stored (empty) list still shows; the scheduled scan tries again.
                friendlyError(error, "Couldn't check for new releases")
            }
        }
        // Opening the page clears the bell's dot; this visit still shows what was new.
        try { app.core.whatsNewMarkSeen(); app.settings.whatsNewCount = 0 } catch (e: CancellationException) { throw e } catch (error: Exception) {
            friendlyError(error, "Couldn't clear the What's New dot")
        }
    }
}

/**
 * "Today", "2 days ago", "3 weeks ago", else the year (a release first filed at the first scan);
 * the desktop's `releaseWhen`.
 */
fun whatsNewWhen(firstSeen: Double, year: Int, now: Double = System.currentTimeMillis() / 1000.0): String {
    if (firstSeen <= 0) return year.toString()
    val days = floor((now - firstSeen) / 86_400).toInt()
    if (days <= 0) return "Today"
    if (days == 1) return "Yesterday"
    if (days < 7) return "$days days ago"
    if (days < 30) return "${days / 7} week${if (days < 14) "" else "s"} ago"
    return year.toString()
}

@Composable
private fun ReleaseRow(release: WhatsNewRelease) {
    val app = LocalAppModel.current
    val card = BrowseItem(kind = BrowseKind.album, id = release.id, title = release.title, subtitle = release.artist, thumbnail = release.thumbnail)
    fun play() {
        if (app.player.queue.sourceId == release.id) { app.player.togglePause(); return }
        app.scope.launch {
            try {
                val page = app.core.getAlbum(id = release.id)
                if (page.items.isEmpty()) { app.fail("This release has no songs to play yet."); return@launch }
                app.player.play(page.items, at = 0, context = PlayContext(kind = PlayContext.Kind.album, id = release.id, title = page.title ?: release.title))
            } catch (e: CancellationException) {
                throw e
            } catch (error: Exception) {
                app.fail(friendlyError(error, "Couldn't play this"))
            }
        }
    }
    val saved = app.library.isSaved(release.id)
    Column(Modifier.testTag("whatsnew-release").fillMaxWidth().onTapGesture { app.router.push(Route.Album(release.id)) }
        .padding(horizontal = Space.gutter).padding(vertical = Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.Top) {
            ArtImage(release.thumbnail, Modifier.size(64.dp), px = 200, radius = Radius.s)
            Column(Modifier.weight(1f).padding(end = Space.m), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(whatsNewWhen(release.firstSeen, year = release.year), font = Typo.font(12, Typo.Weight.semibold), color = Palette.subdued)
                Text(release.title, font = Typo.font(16, Typo.Weight.bold), lineLimit = 2)
                Text("${release.releaseType} • ${release.artist}", font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
            }
        }
        Row(Modifier.padding(start = 64.dp + Space.m), horizontalArrangement = Arrangement.spacedBy(Space.l + 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Button({
                val on = app.library.toggleSaved(card)
                Haptics.impact(Haptics.Style.light)
                app.showToast(if (on) "Added to Your Library" else "Removed from Your Library")
            }, Modifier.semantics { contentDescription = if (saved) "Remove from Your Library" else "Save to Your Library" }) {
                Icon(if (saved) "check-circle" else "plus-circle", fill = saved, size = 24.dp, tint = if (saved) Palette.accent else Palette.subdued)
            }
            Button({ app.sheet = SheetSubject.Collection(card) }, Modifier.semantics { contentDescription = "More options" }) {
                Icon("dots-three", size = 24.dp, tint = Palette.subdued)
            }
            Spacer(Modifier.weight(1f))
            PlayCircleButton(playing = app.player.queue.sourceId == release.id && !app.player.paused, size = 32.dp, color = Color.White) { play() }
        }
    }
}

@Composable
private fun NewEpisodeRow(episode: PodcastEpisode) {
    val app = LocalAppModel.current
    val saved = app.podcasts.isSaved(episode)
    val playing = app.player.now?.videoId == episode.id
    Column(Modifier.fillMaxWidth().onTapGesture { app.router.push(Route.Episode(episode.id)) }
        .padding(horizontal = Space.gutter).padding(vertical = Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.Top) {
            ArtImage(episode.thumbnail, Modifier.size(64.dp), px = 200, radius = Radius.s)
            Column(Modifier.weight(1f).padding(end = Space.m), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(episode.title, font = Typo.font(16, Typo.Weight.bold), color = if (playing) Palette.accentText else Palette.text, lineLimit = 2)
                Text(episode.showTitle, font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
            }
        }
        Text(listOf(episodeDate(episode.publishedAt), episode.durationSecs?.let { episodeLength(it) } ?: "").filter { it.isNotEmpty() }.joinToString(" • "),
            font = Typo.meta, color = Palette.subdued)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.l + 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Button({
                val on = app.podcasts.toggleSaved(episode)
                Haptics.impact(Haptics.Style.light)
                app.showToast(if (on) "Added to Your Episodes" else "Removed from Your Episodes")
            }, Modifier.semantics { contentDescription = if (saved) "Remove from Your Episodes" else "Save to Your Episodes" }) {
                Icon(if (saved) "check-circle" else "plus-circle", fill = saved, size = 24.dp, tint = if (saved) Palette.accent else Palette.subdued)
            }
            Button({ app.sheet = SheetSubject.Episode(episode) }, Modifier.semantics { contentDescription = "More options" }) {
                Icon("dots-three", size = 24.dp, tint = Palette.subdued)
            }
            Spacer(Modifier.weight(1f))
            PlayCircleButton(playing = playing && !app.player.paused, size = 32.dp, color = Color.White) {
                if (playing) app.player.togglePause() else {
                    app.player.play(listOf(episode.song), at = 0, context = PlayContext(kind = PlayContext.Kind.song, id = null, title = episode.showTitle))
                }
            }
        }
    }
}

// MARK: Your Mix

/**
 * A Home "Your Mix" tile as a page: the desktop's `routes/mix/[id]` in the playlist page's
 * layout (EntityScaffold). Songs from `smart_mix`; Play / Shuffle play them with a `daily_mix`
 * context, as the desktop does, so the mix lands in Recents and Home's shortcuts.
 */
@Composable
fun DailyMixView(id: String, title: String, subtitle: String?, art: String?) {
    val app = LocalAppModel.current
    var songs by remember { mutableStateOf<List<SongItem>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var moreOpen by remember { mutableStateOf(false) }

    val items: List<SongItem> = songs ?: emptyList()
    val cover: String? = art ?: songs?.firstOrNull()?.thumbnail
    val context = PlayContext(kind = PlayContext.Kind.dailyMix, id = id, title = title)
    /** The core keeps no source id for a mix (it is no YouTube playlist): the queue named after it. */
    val playingThis = songs != null && app.player.queue.sourceId == null && app.player.queue.sourceName == title
    val meta: String = run {
        val m = if (items.isEmpty()) "" else CollectionMeta.songs(items, approx = true)
        if (m.isEmpty()) "Made for ${app.localUser}" else "Made for ${app.localUser} • $m"
    }

    suspend fun load() {
        try {
            songs = app.core.smartMix(id = id, size = null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (songs == null) failed = true else app.showToast("Couldn't refresh this mix")
        }
    }

    fun play(start: Int?, shuffle: Boolean = false) {
        if (items.isEmpty()) return
        val at = start ?: (if (shuffle) items.indices.random() else app.opener(items))
        app.player.play(items, at = at, context = context, shuffle = shuffle)
    }

    fun onPlay() {
        if (playingThis) { app.player.togglePause(); return }
        play(null)
    }

    fun save(list: List<SongItem>) {
        app.scope.launch {
            try {
                val p = app.core.createPlaylist(name = title)
                app.core.addToPlaylist(id = p.id, songs = list)
                app.library.refresh()
                app.showToast("Added to Your Library", action = "View") { app.router.push(Route.Playlist(p.id)) }
            } catch (_: Exception) {
                app.showToast("Couldn't save this mix")
            }
        }
    }

    val moreRows: List<SheetRow> = run {
        val list = items; val t = title
        listOf(
            SheetRow(icon = "queue", title = "Add to queue") { app.queue(list, from = t) },
            SheetRow(icon = "list-plus", title = "Play next") { app.playNext(list, from = t) },
            SheetRow(icon = "music-notes-plus", title = "Save as playlist") { save(list) },
            SheetRow(icon = "arrow-clockwise", title = "Refresh mix") { attempt += 1 },
        )
    }

    EntityScaffoldLazy(title = title, artURL = cover, modifier = Modifier.testTag("mix-page"), isPlayingThis = playingThis, onPlay = ::onPlay,
        header = { off ->
            EntityHeader(offset = off, cover = { ArtImage(cover, Modifier.fillMaxSize(), px = 720, radius = Radius.s) }, title = title,
                owner = "Spotless", ownerArt = null, ownerBadge = { SpotlessMark(size = 24.dp) }, meta = meta,
                description = subtitle, actions = {
                    Button({ moreOpen = true }, Modifier.testTag("mix-more").semantics { contentDescription = "More options" }, enabled = items.isNotEmpty()) {
                        Icon("dots-three", size = 24.dp)
                    }
                }, playing = playingThis && !app.player.paused,
                onShuffle = { play(null, shuffle = true) }, shuffleOn = if (playingThis) app.player.shuffle else app.startsShuffled, onPlay = ::onPlay)
        },
    ) {
        if (songs == null) {
            item { EntityLoadState(failed = failed) { failed = false; attempt += 1 } }
        } else if (items.isEmpty()) {
            item {
                Column(Modifier.fillMaxWidth().padding(top = Space.xxl), verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("This mix is empty right now", font = Typo.font(16, Typo.Weight.bold))
                    Text("Play a few more songs and try again.", font = Typo.font(14), color = Palette.subdued)
                }
            }
        }
        itemsIndexed(items) { i, s ->
            TrackRow(song = s, context = context, onTap = { play(i) })
        }
    }
    LaunchedEffect(id, attempt) { load() }
    Sheet(isPresented = moreOpen, onDismiss = { moreOpen = false }) {
        PresentationDetents(Detent.medium)
        PresentationDragIndicator(true)
        PresentationBackground { SheetGlass() }
        PresentationCornerRadius(Radius.glassSheet)
        RadioMoreSheet(title = title, art = cover, subtitle = subtitle ?: "Spotless", rows = moreRows)
    }
}
