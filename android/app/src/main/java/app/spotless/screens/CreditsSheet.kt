// Lane P1: "Show credits" (SYNC-GAPS §2, the desktop's `kit/CreditsDialog.svelte`). The song, then
// each role YouTube Music credits ("Performed by", "Written by", "Produced by") with its people,
// then "Source". A name YouTube links to a channel opens that artist and has Follow; any other
// name searches for it. Data: `song_credits`, one fetch per song per session (`CreditsCache`).
package app.spotless.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.spotless.app.AppModel
import app.spotless.app.LocalAppModel
import app.spotless.components.ComponentHooks
import app.spotless.components.PressScale
import app.spotless.core.BrowseItem
import app.spotless.core.BrowseKind
import app.spotless.core.CoreClient
import app.spotless.core.SongCredits
import app.spotless.core.SongItem
import app.spotless.design.Button
import app.spotless.design.stroke
import app.spotless.design.Capsule
import app.spotless.design.Detent
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.Palette
import app.spotless.design.PlainButtonStyle
import app.spotless.design.PresentationBackground
import app.spotless.design.PresentationCornerRadius
import app.spotless.design.PresentationDetents
import app.spotless.design.PresentationDragIndicator
import app.spotless.design.ProgressView
import app.spotless.design.Radius
import app.spotless.design.ScrollView
import app.spotless.design.Sheet
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.shell.SheetGlass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.URLEncoder

/**
 * Credits don't change while the app runs: one answer per song, shared by the sheet and the Now
 * Playing card. A failure isn't kept, so the next ask tries again. Main thread only.
 */
class CreditsCache {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var done = HashMap<String, SongCredits>()
    private var running = HashMap<String, Deferred<SongCredits>>()

    fun cached(videoId: String): SongCredits? = done[videoId]

    suspend fun load(song: SongItem, core: CoreClient): SongCredits {
        done[song.videoId]?.let { return it }
        val t = running[song.videoId] ?: scope.async { core.songCredits(song) }
        running[song.videoId] = t
        try {
            val c = t.await()
            done[song.videoId] = c
            return c
        } finally {
            running.remove(song.videoId)
        }
    }

    fun reset() { done = HashMap(); running = HashMap() }

    companion object {
        val shared = CreditsCache()
    }
}

/** Opening a credited name: the artist page when YouTube links one, else a search for the name. */
fun openCreditName(app: AppModel, name: String, artistId: String?) {
    fun esc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    val link = if (artistId != null) "spotless://artist/${esc(artistId)}" else "spotless://search?q=${esc(name)}"
    app.router.handle(link, app)
}

/** The outline Follow / Following pill (Spotify's, as on About the artist). */
@Composable
fun FollowPill(name: String, artistId: String) {
    val app = LocalAppModel.current
    val following = app.library.isSaved(artistId)
    Button({
        Haptics.impact(Haptics.Style.light)
        app.library.toggleSaved(BrowseItem(kind = BrowseKind.artist, id = artistId, title = name, subtitle = "Artist"))
    }, Modifier.testTag("credits-follow").semantics { contentDescription = if (following) "Following $name" else "Follow $name" }, style = PlainButtonStyle) {
        Box(Modifier.height(32.dp).stroke(1.dp, if (following) Palette.text else Palette.muted, Capsule).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            Text(if (following) "Following" else "Follow", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
        }
    }
}

@Composable
fun CreditsSheet(song: SongItem, /** Close the sheet (it is presented over any other sheet). */ close: () -> Unit = {}) {
    val app = LocalAppModel.current
    var credits by remember(song.videoId) { mutableStateOf<SongCredits?>(null) }
    var failed by remember(song.videoId) { mutableStateOf(false) }
    var retry by remember { mutableStateOf(0) }

    @Composable
    fun person(p: SongCredits.Person) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
            Button({
                close()
                openCreditName(app, name = p.name, artistId = p.artistId)
            }, Modifier.weight(1f).testTag("credits-name"), style = PlainButtonStyle) {
                Box(Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp), contentAlignment = Alignment.CenterStart) {
                    Text(p.name, font = Typo.rowTitle, lineLimit = 1)
                }
            }
            p.artistId?.let { id -> FollowPill(name = p.name, artistId = id) }
        }
    }

    ForegroundStyle(Palette.text) {
        ScrollView(Modifier.testTag("credits-sheet").fillMaxSize(), bounceBasedOnSize = true) {
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(bottom = Space.xxl)) {
                Text("Credits", Modifier.fillMaxWidth().padding(top = Space.xl).padding(bottom = Space.l).semantics { heading() },
                    font = Typo.font(16, Typo.Weight.bold), textAlign = TextAlign.Center)
                Column(Modifier.padding(bottom = Space.xl), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(song.title, font = Typo.font(22, Typo.Weight.bold), lineLimit = 2)
                    Text(song.artists, font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
                }
                val c = credits
                if (c != null) {
                    if (c.sections.isEmpty()) {
                        Text("YouTube Music has no credits for this song.", font = Typo.font(14), color = Palette.subdued)
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(Space.xl)) {
                            for (s in c.sections) {
                                Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                                    Text(s.title, Modifier.padding(bottom = Space.xs).semantics { heading() }, font = Typo.font(16, Typo.Weight.bold))
                                    for (p in s.people) person(p)
                                }
                            }
                            val src = c.source
                            if (!src.isNullOrEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                                    Text("Source", font = Typo.font(16, Typo.Weight.bold))
                                    Text(src, font = Typo.font(14), color = Palette.subdued)
                                }
                            }
                        }
                    }
                } else if (failed) {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
                        Text("Couldn't load the credits.", font = Typo.font(14), color = Palette.subdued)
                        Button({ failed = false; retry += 1 }, Modifier.testTag("credits-retry"), style = PressScale()) {
                            Box(Modifier.height(40.dp).background(Color.White, Capsule).padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                                Text("Try again", font = Typo.font(14, Typo.Weight.bold), color = Color.Black)
                            }
                        }
                    }
                } else {
                    Box(Modifier.fillMaxWidth().padding(top = Space.xl), contentAlignment = Alignment.Center) {
                        ProgressView(Modifier.testTag("credits-loading"), tint = Palette.subdued)
                    }
                }
            }
        }
    }
    LaunchedEffect(song.videoId, retry) {
        try { credits = CreditsCache.shared.load(song, core = app.core) } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
    }
}

/**
 * iOS presents the credits from UIKit, over whatever is on screen. Here `present` raises a sheet
 * that `CreditsPresenter.Host()` draws: the app's root (and any debug activity) places `Host()`
 * once inside `ProvideApp`, which also installs the Components layer's "Show credits" hook.
 */
object CreditsPresenter {
    private var presented: SongItem? by mutableStateOf(null)

    /** Present the credits over whatever is on screen (after an action sheet has gone, so wait). */
    fun present(song: SongItem, app: AppModel, afterSheet: Boolean = true) {
        app.scope.launch {
            if (afterSheet) delay(450)
            presented = song
        }
    }

    fun install() {
        ComponentHooks.presentCredits = { s, app -> present(s, app) }
    }

    @Composable
    fun Host() {
        SideEffect { if (ComponentHooks.presentCredits == null) install() }
        Sheet(item = presented, onDismiss = { presented = null }) { song ->
            PresentationDetents(Detent.medium, Detent.large)
            PresentationDragIndicator(true)
            PresentationBackground { SheetGlass() }
            PresentationCornerRadius(Radius.glassSheet)
            CreditsSheet(song = song, close = { presented = null })
        }
    }
}
