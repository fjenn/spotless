// Stream magic-ib: the parts of the entity pages Spotify adds after the basics. Find in playlist and
// Sort by (gap #25), the "Recommended" footer under your own playlists (gap #4), and the artist
// discography: the chip block on the artist page and the full discography page (gap #26).
package app.spotless.screens

import app.spotless.design.easeOut
import app.spotless.design.Motion
import kotlinx.coroutines.delay
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.spotless.app.LocalAppModel
import app.spotless.app.SheetSubject
import app.spotless.app.tryOrNull
import app.spotless.components.Chip
import app.spotless.components.ExplicitBadge
import app.spotless.components.Icon
import app.spotless.components.PressScale
import app.spotless.core.BrowseItem
import app.spotless.core.Discography
import app.spotless.core.PlayContext
import app.spotless.core.PlaylistViewSort
import app.spotless.core.Recommendation
import app.spotless.design.ArtImage
import app.spotless.design.stroke
import app.spotless.design.Axis
import app.spotless.design.Button
import app.spotless.design.ButtonStyle
import app.spotless.design.Capsule
import app.spotless.design.Detent
import app.spotless.design.FocusState
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.LazyVStack
import app.spotless.design.LocalDismiss
import app.spotless.design.Metrics
import app.spotless.design.NoButtonStyle
import app.spotless.design.Palette
import app.spotless.design.PlainButtonStyle
import app.spotless.design.PresentationBackground
import app.spotless.design.PresentationCornerRadius
import app.spotless.design.PresentationDetents
import app.spotless.design.PresentationDragIndicator
import app.spotless.design.ProgressView
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.ScrollView
import app.spotless.design.Space
import app.spotless.design.SubmitLabel
import app.spotless.design.Text
import app.spotless.design.TextField
import app.spotless.design.Typo
import app.spotless.design.opacity
import app.spotless.shell.SheetGlass
import app.spotless.shell.chromeInset

/**
 * A row that takes a tap and a long press (`.onTapGesture` + `.onLongPressGesture`, or a `Button`
 * with `.simultaneousGesture(LongPressGesture…)`); `style` is the button style of its label.
 * `onPress` runs when the finger lands (`onPressingChanged`).
 */
@Composable
internal fun EntityPressable(
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
    style: ButtonStyle = NoButtonStyle,
    onPress: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val tap by rememberUpdatedState(onTap)
    val long by rememberUpdatedState(onLongPress)
    val press by rememberUpdatedState(onPress)
    Box(
        modifier.then(style.body(pressed)).pointerInput(Unit) {
            detectTapGestures(
                onPress = { pressed = true; press?.invoke(); try { tryAwaitRelease() } finally { pressed = false } },
                onLongPress = { long() },
                onTap = { tap() },
            )
        },
        content = content,
    )
}

// MARK: find in playlist + sort

/**
 * Spotify's bar above a playlist's cover, revealed by pulling the page down: a translucent
 * "Find in playlist" field and a "Sort" button, both 36 pt, radius 6.
 */
@Composable
fun PlaylistFindBar(query: String, onQueryChange: (String) -> Unit, focused: FocusState, onSort: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).height(36.dp).background(Color.White.opacity(0.12), RoundedRectangle(Radius.m))
            .padding(start = Space.s + 2.dp, end = Space.xs),
            horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
            Icon("magnifying-glass", size = 16.dp, tint = Palette.text)
            TextField(query, onQueryChange, Modifier.weight(1f).testTag("find-in-playlist"), prompt = "Find in playlist", promptColor = Palette.text.opacity(0.85),
                font = Typo.font(14, Typo.Weight.medium), color = Palette.text, focused = focused, submitLabel = SubmitLabel.search,
                autocorrectionDisabled = true, autocapitalization = KeyboardCapitalization.None)
            if (query.isNotEmpty()) {
                Button({ onQueryChange("") }, Modifier.semantics { contentDescription = "Clear" }) {
                    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { Icon("x", size = 14.dp, tint = Palette.text) }
                }
            }
        }
        Button(onSort, Modifier.testTag("playlist-sort"), style = PressScale()) {
            Box(Modifier.height(36.dp).background(Color.White.opacity(0.12), RoundedRectangle(Radius.m)).padding(horizontal = Space.m + 2.dp), contentAlignment = Alignment.Center) {
                Text("Sort", font = Typo.font(14, Typo.Weight.medium), color = Palette.text)
            }
        }
    }
}

/** "Sort by" sheet: the options with an accent check on the current one (the library sort sheet's look). */
@Composable
fun PlaylistSortSheet(options: List<PlaylistViewSort>, selected: PlaylistViewSort, pick: (PlaylistViewSort) -> Unit) {
    val dismiss = LocalDismiss.current
    PresentationDetents(Detent.height((options.size * 52 + 84).dp))
    PresentationDragIndicator(true)
    PresentationBackground { SheetGlass() }
    PresentationCornerRadius(Radius.glassSheet)
    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxSize()) {
            Text("Sort by", Modifier.padding(horizontal = Space.gutter).padding(top = Space.xl).padding(bottom = Space.s), font = Typo.font(16, Typo.Weight.bold))
            for (s in options) {
                Button({
                    Haptics.selection()
                    pick(s)
                    dismiss()
                }, Modifier.testTag("sort-${s.rawValue}").semantics { this.selected = (s == selected) }, style = PlainButtonStyle) {
                    Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = Space.gutter), verticalAlignment = Alignment.CenterVertically) {
                        Text(s.label, Modifier.weight(1f), font = Typo.sheetItem, color = if (s == selected) Palette.accentText else Palette.text)
                        if (s == selected) Icon("check", size = 20.dp, tint = Palette.accent)
                    }
                }
            }
        }
    }
}

/** Find in playlist matched nothing (Spotify's wording). */
@Composable
fun FindNoMatch(query: String) {
    Column(Modifier.testTag("find-no-match").fillMaxWidth().padding(horizontal = Space.xxl, vertical = Space.xxl),
        verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Couldn't find \"$query\"", font = Typo.font(16, Typo.Weight.bold), textAlign = TextAlign.Center)
        Text("Try searching again using a different spelling or keyword.", font = Typo.font(14), color = Palette.subdued, textAlign = TextAlign.Center)
    }
}

// MARK: recommended footer

/**
 * "Recommended" under your own playlist: songs that fit it, each with an outline + that adds it
 * (the row leaves the list), and a Refresh pill for the next batch.
 */
@Composable
fun RecommendedSection(recs: List<Recommendation>, loading: Boolean, onAdd: (Recommendation) -> Unit, onRefresh: () -> Unit) {
    val app = LocalAppModel.current
    Column(Modifier.testTag("recommended").fillMaxWidth()) {
        Column(Modifier.padding(horizontal = Space.gutter).padding(top = Space.xxl).padding(bottom = Space.s), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Recommended", Modifier.semantics { heading() }, font = Typo.font(22, Typo.Weight.bold))
            Text(recommendedNote(recs), font = Typo.font(14), color = Palette.subdued)
        }
        if (loading && recs.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { ProgressView(tint = Palette.subdued) }
        }
        // `withAnimation(.easeOut(duration: 0.22)) { recs.removeAll … }`: an added row fades and the list
        // closes up. A row that left stays in `display` until its exit has run.
        var display by remember { mutableStateOf(recs) }
        val ids = recs.map { it.song.videoId }.toSet()
        LaunchedEffect(recs) {
            val merged = recs.toMutableList()
            for (o in display) if (o.song.videoId !in ids) merged.add(display.indexOf(o).coerceAtMost(merged.size), o)
            display = merged
            delay(300)
            display = recs
        }
        for (r in display) {
            androidx.compose.runtime.key(r.song.videoId) {
                AnimatedVisibility(r.song.videoId in ids, enter = fadeIn(Motion.quick()) + expandVertically(Motion.quick()),
                    exit = fadeOut(easeOut(0.22)) + shrinkVertically(easeOut(0.22))) {
                    RecommendedRow(rec = r, onAdd = { onAdd(r) }) {
                        val songs = recs.map { it.song }
                        app.player.play(songs, at = recs.indexOfFirst { it.song.videoId == r.song.videoId }.coerceAtLeast(0),
                            context = PlayContext(kind = PlayContext.Kind.song, id = null, title = "Recommended"))
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(top = Space.l), contentAlignment = Alignment.Center) {
            Button(onRefresh, Modifier.testTag("recommended-refresh"), style = PressScale(), enabled = !loading) {
                Box(Modifier.height(32.dp).stroke(1.dp, Palette.muted, Capsule).padding(horizontal = Space.l + 4.dp), contentAlignment = Alignment.Center) {
                    Text("Refresh", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                }
            }
        }
    }
}

/** The Recommended subtitle: what the core seeded the suggestions from. */
fun recommendedNote(recs: List<Recommendation>): String =
    if (recs.firstOrNull()?.basis == "listening") "Based on what you listen to" else "Based on what's in this playlist"

@Composable
fun RecommendedRow(rec: Recommendation, onAdd: () -> Unit, onTap: () -> Unit) {
    val app = LocalAppModel.current
    val s = rec.song
    val current = app.player.now?.videoId == s.videoId
    EntityPressable(onTap = onTap, onLongPress = {
        Haptics.impact(Haptics.Style.medium)
        app.sheet = SheetSubject.Track(s, context = null)
    }, modifier = Modifier.testTag("recommended-row")) {
        Row(Modifier.fillMaxWidth().height(Metrics.rowHeight).padding(start = Space.gutter, end = Space.gutter - 10.dp),
            horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
            ArtImage(s.thumbnail, Modifier.size(Metrics.rowArt), px = 144, radius = Radius.xs)
            // The HStack's spacing also sits around Swift's `Spacer(minLength: 0)`.
            Column(Modifier.weight(1f).padding(end = Space.m), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(s.title, font = Typo.rowTitle, color = if (current) Palette.accentText else Palette.text, lineLimit = 1)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (s.explicit == true) ExplicitBadge()
                    Text(s.artists, font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
                }
            }
            Button(onAdd, Modifier.testTag("recommended-add").semantics { contentDescription = "Add ${s.title} to this playlist" }, style = PlainButtonStyle) {
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("plus-circle", size = 24.dp, tint = Palette.subdued) }
            }
        }
    }
}

// MARK: discography

/** One release: 80 pt art, title 16/700 (2 lines), "2013 • Album". */
@Composable
fun DiscographyRow(item: BrowseItem, line: String) {
    val app = LocalAppModel.current
    EntityPressable(onTap = { app.router.open(item) }, onLongPress = {
        Haptics.impact(Haptics.Style.medium)
        app.sheet = SheetSubject.Collection(item)
    }, modifier = Modifier.testTag("release-row"), style = PlainButtonStyle) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
            ArtImage(item.thumbnail, Modifier.size(80.dp), px = 240, radius = Radius.xs)
            Column(Modifier.weight(1f).padding(end = Space.m), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(item.title, font = Typo.font(16, Typo.Weight.bold), color = Palette.text, lineLimit = 2)
                Text(line, font = Typo.font(14), color = Palette.subdued, lineLimit = 1)
            }
        }
    }
}

/**
 * The artist page's Discography block: chips (Popular releases · Albums · Singles and EPs), four
 * releases, then "See discography".
 */
@Composable
fun DiscographyBlock(disco: Discography, filter: Discography.Filter, onFilterChange: (Discography.Filter) -> Unit, seeAll: () -> Unit) {
    val current = if (disco.filters.contains(filter)) filter else (disco.filters.firstOrNull() ?: Discography.Filter.popular)
    Column(Modifier.fillMaxWidth().padding(top = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.m)) {
        Text("Discography", Modifier.padding(horizontal = Space.gutter).semantics { heading() }, font = Typo.font(22, Typo.Weight.bold))
        ScrollView(axis = Axis.horizontal) {
            Row(Modifier.padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                for (f in disco.filters) {
                    Chip(f.title, Modifier.testTag("disco-chip-${f.rawValue}").semantics { selected = f == current }, selected = f == current) { onFilterChange(f) }
                }
            }
        }
        Column {
            for (r in disco.items(current).take(4)) DiscographyRow(item = r.item, line = r.line)
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Button(seeAll, Modifier.testTag("see-discography"), style = PressScale()) {
                Box(Modifier.height(32.dp).stroke(1.dp, Palette.muted, Capsule).padding(horizontal = Space.l + 4.dp), contentAlignment = Alignment.Center) {
                    Text("See discography", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                }
            }
        }
    }
}

private val pageFilters = listOf(Discography.Filter.albums, Discography.Filter.singles, Discography.Filter.compilations)

/** Spotify's full discography page: All · Albums · Singles and EPs · Compilations, newest first. */
@Composable
fun DiscographyView(artistId: String, initial: Discography.Filter? = null) {
    val app = LocalAppModel.current
    var disco by remember { mutableStateOf<Discography?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    /** null: All. */
    var filter by remember { mutableStateOf(if (initial == Discography.Filter.popular) null else initial) }

    val rows: List<Discography.Release> = disco?.let { d -> filter?.let { d.items(it) } ?: d.all } ?: emptyList()

    ForegroundStyle(Palette.text) {
        Column(Modifier.testTag("discography-page").fillMaxSize().background(Palette.base).statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = Space.s + 2.dp),
                horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                BackButton()
                Column(Modifier.weight(1f)) {
                    Text("Discography", font = Typo.font(20, Typo.Weight.bold))
                    val name = disco?.artistName
                    if (!name.isNullOrEmpty()) Text(name, font = Typo.meta, color = Palette.subdued)
                }
            }
            ScrollView(Modifier.padding(vertical = Space.m), axis = Axis.horizontal) {
                Row(Modifier.padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    Chip("All", Modifier.testTag("disco-chip-all"), selected = filter == null) { filter = null }
                    for (f in pageFilters.filter { !(disco?.items(it)?.isEmpty() ?: true) }) {
                        Chip(f.title, Modifier.testTag("disco-chip-${f.rawValue}"), selected = filter == f) { filter = if (filter == f) null else f }
                    }
                }
            }
            LazyVStack(Modifier.fillMaxWidth().weight(1f)) {
                if (disco == null) item { EntityLoadState(failed = failed) { failed = false; attempt += 1 } }
                // `withAnimation(Motion.quick) { filter = f }`: rows fade and move.
                items(rows, key = { it.id }) { r ->
                    Box(Modifier.animateItem(fadeInSpec = Motion.quick(), placementSpec = Motion.quick(), fadeOutSpec = Motion.quick())) { DiscographyRow(item = r.item, line = r.line) }
                }
                item { Spacer(Modifier.chromeInset()) }
            }
        }
    }
    LaunchedEffect(attempt) {
        disco = tryOrNull { app.core.artistDiscography(id = artistId) }
        failed = disco == null
    }
}
