// The review step of the Spotify import (stream ios-import-review; simplified by stream onboard).
// The summary leads: "N songs matched ✓" and Looks good (`import_create`). Behind a quiet link,
// one list of the uncertain and not-found songs (and every match on request); tap a song for its
// other candidates, a YouTube Music search, or Leave out. Nothing is written before Looks good;
// a pick is remembered for later imports.
//
// `ImportRow` and the core calls (`importRows`, `importPick`, the mock's review) live in
// `app.spotless.core` (ModelsFeatures.kt, RealCoreClient.kt, MockCoreClient+Extensions.kt).
package app.spotless.screens

import androidx.compose.ui.text.input.KeyboardCapitalization
import app.spotless.design.SubmitLabel
import app.spotless.design.stroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.spotless.app.AppModel
import app.spotless.app.LocalAppModel
import app.spotless.components.Chip
import app.spotless.components.Icon
import app.spotless.components.PressScale
import app.spotless.core.ImportRow
import app.spotless.core.ImportSnapshot
import app.spotless.core.SongItem
import app.spotless.core.formatted
import app.spotless.design.ArtImage
import app.spotless.design.Button
import app.spotless.design.Capsule
import app.spotless.design.Detent
import app.spotless.design.ForegroundStyle
import app.spotless.design.LazyVStack
import app.spotless.design.LocalDismiss
import app.spotless.design.Metrics
import app.spotless.design.Palette
import app.spotless.design.PlainButtonStyle
import app.spotless.design.PresentationBackground
import app.spotless.design.PresentationDetents
import app.spotless.design.PresentationDragIndicator
import app.spotless.design.ProgressView
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.ScrollView
import app.spotless.design.Sheet
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.TextField
import app.spotless.design.Typo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.net.URI
import java.util.Locale

/// 3:45 from milliseconds.
fun mmss(ms: Int?): String? {
    if (ms == null || ms <= 0) return null
    val s = ms / 1000
    return "${s / 60}:" + String.format(Locale.US, "%02d", s % 60)
}

// MARK: flow

/// Matching is done: the summary ("N songs matched", Looks good). The rows load when asked for.
@Suppress("UNUSED_PARAMETER")
suspend fun ImportFlow.openReview(app: AppModel) {
    settled = emptyMap()
    tiers = emptyMap()
    val lists = snapshot?.lists ?: emptyList()
    name = if (lists.size == 1) ImportFlow.listName(lists[0]) else ""
    onAccount = false
    go(ImportFlow.Step.review)
}

/// Only Liked Songs and history: nothing to name or place (the desktop's `onlyLiked`).
val ImportFlow.onlyLiked: Boolean get() = (snapshot?.lists ?: emptyList()).all { it.kind == "liked" || it.kind == "history" }

/// The rows that need a look: uncertain first, then not found.
suspend fun ImportFlow.openCheck(app: AppModel) {
    go(ImportFlow.Step.check)
    val s = snapshot
    if ((s?.check ?: 0) > 0) loadRows(app, tier = "check")
    if ((s?.missing ?: 0) > 0) loadRows(app, tier = "missing")
    if ((s?.check ?: 0) + (s?.missing ?: 0) == 0) loadRows(app, tier = "matched")
}

/// One tier's rows (`import_rows`). Kept as loaded: a row settled here stays where it was.
suspend fun ImportFlow.loadRows(app: AppModel, tier: String) {
    if (tiers[tier] != null) return
    rowsLoading = true
    try {
        tiers = tiers + (tier to app.core.importRows(tier = tier))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        this.error = "The songs couldn't be loaded."
    } finally {
        rowsLoading = false
    }
}

/// A song for the row (kept from now on, in later imports too), or `null` to leave it out.
suspend fun ImportFlow.choose(row: ImportRow, song: SongItem?, app: AppModel) {
    try {
        snapshot = app.core.importPick(key = row.key, song = song)
        if (song != null) {
            tiers = tiers.mapValues { (_, list) -> list.map { if (it.key == row.key) it.copy(pick = song) else it } }
        }
        settled = settled + (row.key to (song != null))
        choosing = null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        this.error = "That change couldn't be saved."
    }
}

/// Write everything (`import_create`); the progress step follows it to Done. Like the desktop:
/// Liked Songs carries its playlist name, a single playlist the name typed here, and signed
/// in it goes where you picked (signed out always on this phone).
suspend fun ImportFlow.create(app: AppModel) {
    if (creating) return
    creating = true
    val names = HashMap<Int, String>()
    val lists = snapshot?.lists ?: emptyList()
    lists.forEachIndexed { i, l -> if (l.kind == "liked") names[i] = "Liked Songs from Spotify" }
    val typed = name.trim(' ')
    if (lists.size == 1 && lists[0].kind == "playlist" && typed.isNotEmpty()) names[0] = typed
    val local = !app.account.signedIn || !onAccount
    try {
        app.core.importCreate(names = names, local = local)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        creating = false
        this.error = "The import couldn't be saved."
        return
    }
    go(ImportFlow.Step.progress)
    // Follow it to Done here too: the progress view's own task can lose the race with the
    // step change and never start (seen live), which left the screen on "Adding…".
    if (live) app.scope.launch { poll(app) }
}

/// Songs that go in: matched plus the uncertain ones (their best pick), minus those left out.
val ImportFlow.readyCount: Int
    get() {
        val s = snapshot
        return (s?.matched ?: 0) + (s?.check ?: 0)
    }

/// What "Looks good" adds, in one line: "5 playlists, your Liked Songs and listening history".
val ImportFlow.addsLine: String
    get() {
        val lists = snapshot?.lists ?: emptyList()
        val playlists = lists.count { it.kind == "playlist" || it.kind == "album" }
        val parts = ArrayList<String>()
        if (playlists > 0) parts.add(if (playlists == 1) "1 playlist" else "$playlists playlists")
        if (lists.any { it.kind == "liked" }) parts.add("your Liked Songs")
        if (lists.any { it.kind == "history" }) parts.add("your listening history")
        if (parts.isEmpty()) return ""
        val joined = if (parts.size > 1) parts.dropLast(1).joinToString(", ") + " and " + parts.last() else parts[0]
        return "Adds $joined to Your Library."
    }

/// The quiet link under Looks good.
val ImportFlow.checkTitle: String
    get() {
        val s = snapshot
        val check = s?.check ?: 0; val missing = s?.missing ?: 0
        if (check > 0) return "Check $check uncertain one${if (check == 1) "" else "s"}"
        if (missing > 0) return "See $missing not found"
        return "See all songs"
    }

/// The label "Looks good" carried before stream onboard (kept for callers and tests).
val ImportFlow.createTitle: String
    get() {
        val lists = snapshot?.lists ?: emptyList()
        val playlists = lists.count { it.kind == "playlist" || it.kind == "album" }
        if (playlists > 1) return "Create $playlists playlists"
        if (playlists == 1) return "Create playlist"
        return if (lists.any { it.kind == "liked" }) "Add to Liked Songs" else "Add listening history"
    }

// MARK: review summary

/// "N songs matched ✓" and one button. The details sit behind a quiet link (ImportCheckStep).
@Composable
fun ImportReviewStep(flow: ImportFlow) {
    val app = LocalAppModel.current
    val s = flow.snapshot
    val missing = s?.missing ?: 0
    Column(Modifier.fillMaxSize().testTag("import-review").padding(horizontal = Space.xl), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.heightIn(min = Space.xl).weight(1f))
        Box(Modifier.padding(bottom = Space.xl).size(88.dp).background(Palette.accent, CircleShape), contentAlignment = Alignment.Center) {
            Icon("check", size = 44.dp, tint = Color.Black)
        }
        OnboardHeader("${flow.readyCount.formatted()} songs matched", line = flow.addsLine, center = true)
        if (missing > 0) {
            Text("$missing ${if (missing == 1) "isn't" else "aren't"} on YouTube Music and will be left out.",
                 Modifier.padding(top = Space.m), font = Typo.font(14), color = Palette.dim, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.heightIn(min = Space.xl).weight(1f))
        ImportReviewOptions(flow, s)
        Spacer(Modifier.weight(1f))
        flow.error?.let { e ->
            Text(e, Modifier.padding(bottom = Space.s), font = Typo.font(14), color = Palette.negative)
        }
        Column(Modifier.padding(bottom = Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            OnboardPrimaryButton("Looks good", Modifier.testTag("import-create"), busy = flow.creating) { app.scope.launch { flow.create(app) } }
            OnboardTextButton(flow.checkTitle, Modifier.testTag("import-check")) { app.scope.launch { flow.openCheck(app) } }
        }
    }
}

/// The desktop's review options: rename a single imported playlist, and signed in, where the
/// playlists go ("On this phone" or "On YouTube Music").
@Composable
private fun ImportReviewOptions(flow: ImportFlow, s: ImportSnapshot?) {
    val app = LocalAppModel.current
    val single = (s?.lists?.size ?: 0) == 1 && !flow.onlyLiked
    val place = app.account.signedIn && !flow.onlyLiked
    if (single || place) {
        Column(
            Modifier.fillMaxWidth().background(Palette.highlight, RoundedRectangle(Radius.l)).padding(Space.l),
            verticalArrangement = Arrangement.spacedBy(Space.m), horizontalAlignment = Alignment.Start,
        ) {
            if (single) {
                Box(Modifier.fillMaxWidth().height(44.dp).background(Palette.tinted, RoundedRectangle(Radius.s)).padding(horizontal = Space.m), contentAlignment = Alignment.CenterStart) {
                    TextField(flow.name, { flow.name = it },
                              Modifier.fillMaxWidth().semantics { contentDescription = "Playlist name" }.testTag("import-name"),
                              prompt = "Playlist name", promptColor = Palette.dim, font = Typo.font(16), color = Palette.text)
                }
            }
            if (place) {
                Text("Save playlists", font = Typo.font(14), color = Palette.subdued)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    // iOS: "On this iPhone".
                    Chip("On this phone", Modifier.testTag("import-where-device"), selected = !flow.onAccount) { flow.onAccount = false }
                    Chip("On YouTube Music", Modifier.testTag("import-where-account"), selected = flow.onAccount) { flow.onAccount = true }
                }
            }
        }
    }
}

// MARK: check

/// The songs worth a look, one list: "Not sure", then "Not found", then on request every match.
@Composable
fun ImportCheckStep(flow: ImportFlow) {
    val app = LocalAppModel.current
    val s = flow.snapshot
    Column(Modifier.fillMaxSize().testTag("import-check-list")) {
        LazyVStack(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = Space.l)) {
            item {
                OnboardHeader("Check your songs", Modifier.padding(horizontal = Space.xl).padding(top = Space.s, bottom = Space.l),
                              line = "Tap a song to pick a different match.")
            }
            for ((tier, title) in listOf("check" to "Not sure", "missing" to "Not on YouTube Music", "matched" to "Matched")) {
                val rows = flow.tiers[tier]
                if (rows != null && rows.isNotEmpty()) {
                    item(key = "section-$tier") {
                        Text("$title · ${rows.size.formatted()}",
                             Modifier.semantics { heading() }.testTag("import-section-$tier")
                                 .padding(horizontal = Space.xl).padding(top = Space.l, bottom = Space.xs),
                             font = Typo.font(16, Typo.Weight.bold))
                    }
                    items(rows, key = { it.id }) { row ->
                        ImportReviewRow(row, mark = flow.settled[row.key],
                                        open = { flow.choosing = row },
                                        keep = { app.scope.launch { flow.choose(row, row.pick, app) } })
                    }
                }
            }
            if (flow.rowsLoading) {
                item {
                    Box(Modifier.fillMaxWidth().padding(vertical = Space.xl), contentAlignment = Alignment.Center) { ProgressView(tint = Palette.subdued) }
                }
            }
            if (flow.tiers["matched"] == null && (s?.matched ?: 0) > 0 && !flow.rowsLoading) {
                item {
                    OnboardTextButton("Show ${(s?.matched ?: 0).formatted()} matched songs", Modifier.testTag("import-show-matched").padding(top = Space.l)) {
                        app.scope.launch { flow.loadRows(app, tier = "matched") }
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().background(Palette.base).padding(horizontal = Space.xl).padding(top = Space.m, bottom = Space.s)) {
            OnboardPrimaryButton("Done", Modifier.testTag("import-check-done")) { flow.go(ImportFlow.Step.review) }
        }
    }
    Sheet(item = flow.choosing, onDismiss = { flow.choosing = null }) { row ->
        PresentationDetents(Detent.large)
        PresentationDragIndicator()
        PresentationBackground(Palette.base)
        ImportChooseSheet(flow, row)
    }
}

/// One Spotify track and the YouTube Music song it became. Tap: other candidates (and Leave out).
/// An uncertain row has one quiet "Looks right" check on the right.
/// `mark`: `true` kept ("Looks right" or a new pick), `false` left out, `null` untouched.
@Composable
fun ImportReviewRow(row: ImportRow, mark: Boolean?, open: () -> Unit, keep: () -> Unit) {
    val out = mark == false
    val pick = row.pick
    Row(
        Modifier.fillMaxWidth().alpha(if (out) 0.45f else 1f).heightIn(min = 68.dp).padding(start = Space.xl, end = Space.m),
        horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(open, Modifier.weight(1f).testTag("import-row-${row.key}"), style = PlainButtonStyle) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                if (pick != null && !out) {
                    ArtImage(pick.thumbnail, Modifier.size(Metrics.rowArt), px = 144, radius = Radius.xs)
                } else {
                    Box(Modifier.size(Metrics.rowArt).background(Palette.elevatedHighlight, RoundedRectangle(Radius.xs)), contentAlignment = Alignment.Center) {
                        Icon("music-note", size = 20.dp, tint = Palette.dim)
                    }
                }
                Column(Modifier.weight(1f).padding(end = Space.m), verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.Start) {
                    Text(row.title, font = Typo.rowTitle, color = Palette.text, lineLimit = 1)
                    // Who it is on Spotify, then what it became here (or why there is nothing).
                    if (out) {
                        Text("Left out", font = Typo.font(14), color = Palette.dim, lineLimit = 1)
                    } else if (pick != null) {
                        val differs = pick.title.lowercase() != row.title.lowercase()
                        Text(if (differs) "Matched to ${pick.title}" else listOfNotNull(row.artists, pick.duration).filter { it.isNotEmpty() }.joinToString(" • "),
                             font = Typo.font(14), color = Palette.subdued, lineLimit = 1)
                    } else {
                        Text("${row.artists} • Tap to search", font = Typo.font(14), color = Palette.subdued, lineLimit = 1)
                    }
                }
            }
        }
        if (row.tier == "check" && pick != null && mark == null) {
            Button(keep, Modifier.semantics { contentDescription = "Looks right" }.testTag("import-keep-${row.key}")) {
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("check-circle", size = 28.dp, tint = Palette.subdued) }
            }
        } else if (mark == true) {
            Box(Modifier.size(44.dp).semantics { contentDescription = "Kept" }, contentAlignment = Alignment.Center) {
                Icon("check-circle", fill = true, size = 28.dp, tint = Palette.accent)
            }
        } else if (pick == null || out) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("caret-right", size = 16.dp, tint = Palette.dim) }
        }
    }
}

// MARK: candidates

/// The other songs a track could be, and a YouTube Music search (or a pasted YouTube link).
@Composable
fun ImportChooseSheet(flow: ImportFlow, row: ImportRow) {
    val app = LocalAppModel.current
    val dismiss = LocalDismiss.current
    val focus = LocalFocusManager.current

    var query by remember { mutableStateOf("${row.title} ${row.artists}") }
    var results by remember { mutableStateOf<List<SongItem>?>(null) }
    var searching by remember { mutableStateOf(false) }

    /// The current pick first, then the core's other candidates.
    val candidates = (listOfNotNull(row.pick) + row.candidates).distinctBy { it.videoId }

    suspend fun search() {
        val q = query.trim()
        if (q.isEmpty()) return
        searching = true
        try {
            val id = youTubeVideoId(q)
            val s = if (id != null) try { app.core.song(videoId = id) } catch (e: CancellationException) { throw e } catch (_: Throwable) { null } else null
            if (s != null) { results = listOf(s); return }
            results = try { app.core.search(query = q) } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }
        } finally {
            searching = false
        }
    }

    @Composable
    fun candidateRow(s: SongItem) {
        val current = s.videoId == row.pick?.videoId && flow.settled[row.key] != false
        Row(
            Modifier.fillMaxWidth().height(Metrics.rowHeight).padding(start = Space.gutter, end = Space.s),
            horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically,
        ) {
            Button({ app.scope.launch { flow.choose(row, s, app) } }, Modifier.weight(1f).testTag("import-candidate-${s.videoId}"), style = PlainButtonStyle) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                    ArtImage(s.thumbnail, Modifier.size(Metrics.rowArt), px = 144, radius = Radius.xs)
                    Column(Modifier.weight(1f).padding(end = Space.m), verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.Start) {
                        Text(s.title, font = Typo.rowTitle, color = if (current) Palette.accentText else Palette.text, lineLimit = 1)
                        Text(listOfNotNull(s.artists, s.album, s.duration).filter { it.isNotEmpty() }.joinToString(" • "),
                             font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
                    }
                    if (current) Icon("check-circle", fill = true, size = 22.dp, tint = Palette.accent)
                }
            }
            Button({ app.player.playSingle(s) }, Modifier.semantics { contentDescription = "Play ${s.title}" }) {
                Box(Modifier.size(width = 40.dp, height = 44.dp), contentAlignment = Alignment.Center) { Icon("play-circle", size = 28.dp, tint = Palette.subdued) }
            }
        }
    }

    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxSize().testTag("import-choose")) {
            Box(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = Space.gutter), contentAlignment = Alignment.Center) {
                Text("Choose a match", Modifier.semantics { heading() }, font = Typo.font(16, Typo.Weight.bold))
                Button({ dismiss() }, Modifier.align(Alignment.CenterStart)) {
                    Text("Cancel", font = Typo.font(16), color = Palette.text)
                }
            }
            ScrollView(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(bottom = Space.xxl), horizontalAlignment = Alignment.Start) {
                    Column(Modifier.padding(horizontal = Space.gutter).padding(bottom = Space.l), verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.Start) {
                        Text("From Spotify", font = Typo.font(13, Typo.Weight.bold), color = Palette.subdued)
                        Text(row.title, font = Typo.font(20, Typo.Weight.bold))
                        Text(listOfNotNull(row.artists, row.album, mmss(row.durationMs)).joinToString(" • "),
                             font = Typo.rowSubtitle, color = Palette.subdued)
                    }
                    // The search field.
                    Row(
                        Modifier.padding(horizontal = Space.gutter).padding(bottom = Space.s).fillMaxWidth().height(40.dp)
                            .background(Palette.elevatedHighlight, RoundedRectangle(Radius.m)).padding(horizontal = Space.m),
                        horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon("magnifying-glass", size = 18.dp, tint = Palette.subdued)
                        TextField(query, { query = it },
                                  Modifier.weight(1f).semantics { contentDescription = "Search YouTube Music" }.testTag("import-search"),
                                  prompt = "Search YouTube Music", promptColor = Palette.subdued, font = Typo.font(14), tint = Palette.accent,
                                  submitLabel = SubmitLabel.search, autocorrectionDisabled = true, autocapitalization = KeyboardCapitalization.None, onSubmit = { focus.clearFocus(); app.scope.launch { search() } })
                        if (searching) ProgressView(tint = Palette.subdued) else if (query.isNotEmpty()) {
                            Button({ query = ""; results = null }, Modifier.semantics { contentDescription = "Clear search" }) {
                                Icon("x", size = 16.dp, tint = Palette.subdued)
                            }
                        }
                    }
                    Text("Paste a YouTube link if the song is only up as a video.",
                         Modifier.padding(horizontal = Space.gutter).padding(bottom = Space.l), font = Typo.font(12), color = Palette.dim)
                    Text(if (results == null) "Suggestions" else "Results",
                         Modifier.padding(horizontal = Space.gutter).padding(bottom = Space.s), font = Typo.font(16, Typo.Weight.bold))
                    val list = results ?: candidates
                    if (list.isEmpty()) {
                        Box(Modifier.fillMaxWidth().padding(vertical = Space.xl), contentAlignment = Alignment.Center) {
                            Text(if (searching) "Searching…" else if (results == null) "No suggestions. Try a search." else "No songs found.",
                                 font = Typo.rowSubtitle, color = Palette.subdued)
                        }
                    }
                    for (s in list) candidateRow(s)
                    if (row.pick != null && flow.settled[row.key] != false) {
                        Box(Modifier.fillMaxWidth().padding(top = Space.xl), contentAlignment = Alignment.Center) {
                            Button({ app.scope.launch { flow.choose(row, null, app) } }, Modifier.testTag("import-leave-out"), style = PressScale()) {
                                Box(Modifier.height(44.dp).stroke(1.dp, Palette.dim, Capsule).padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                                    Text("Leave this song out", font = Typo.font(15, Typo.Weight.bold), color = Palette.text)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/// The video id in a pasted YouTube / YouTube Music link (watch?v=, youtu.be/, shorts/).
fun youTubeVideoId(text: String): String? {
    val c = try { URI(text.trim(' ')) } catch (_: Throwable) { return null }
    val host = c.host?.lowercase() ?: return null
    if (!host.contains("youtu")) return null
    val v = c.rawQuery?.split("&")?.firstOrNull { it.startsWith("v=") }?.removePrefix("v=")
    if (!v.isNullOrEmpty()) return v
    val parts = (c.path ?: "").split("/").filter { it.isNotEmpty() }
    if (host.endsWith("youtu.be") && parts.isNotEmpty()) return parts[0]
    if (parts.firstOrNull() == "shorts" && parts.size > 1) return parts[1]
    return null
}
