// A Home shelf's "Show all" page: Spotify iOS opens every shelf as a two-column grid of its cards
// under a back bar with the shelf's title. Reads the shelf from `HomeStore`, so it stays current
// (offline that's the core's offline Home).
package app.spotless.screens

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.spotless.app.HomeStore
import app.spotless.app.LocalAppModel
import app.spotless.app.SheetSubject
import app.spotless.app.tryOrNull
import app.spotless.components.Icon
import app.spotless.components.MediaCard
import app.spotless.components.PressScale
import app.spotless.core.BrowseKind
import app.spotless.core.PlayContext
import app.spotless.core.ShelfItem
import app.spotless.core.likedPlaylistId
import app.spotless.design.Button
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.LazyVStack
import app.spotless.design.LocalDismiss
import app.spotless.design.Palette
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.shell.chromeInset
import kotlin.math.floor

object ShelfGridView {
    fun audiobookGenre(id: String): String? {
        if (id == "ab_popular") return "popular"
        for (p in listOf("abgenre:", "ab_genre:")) if (id.startsWith(p)) return id.drop(p.length)
        return null
    }
}

@Composable
fun ShelfGridView(id: String, title: String) {
    val app = LocalAppModel.current
    val dismiss = LocalDismiss.current
    /** A podcast category (`podcat:<genre>`): its shows, from the core (`podcast_category`). */
    var category by remember { mutableStateOf<List<ShelfItem>?>(null) }

    val list: List<ShelfItem> = category ?: app.home.shelf(id)?.items ?: emptyList()

    fun tap(it: ShelfItem, list: List<ShelfItem>) {
        val b = homeBrowseItem(it)
        if (b.kind == BrowseKind.song) {
            val songs = list.filter { s -> s.kind == "song" }.map { s -> homeBrowseItem(s).asSong }
            app.player.play(songs, at = songs.indexOfFirst { s -> s.videoId == it.id }.coerceAtLeast(0), context = PlayContext(kind = PlayContext.Kind.song, id = null, title = title))
        } else {
            app.router.open(b)
        }
    }

    ForegroundStyle(Palette.text) {
        Column(Modifier.testTag("shelf-grid").fillMaxSize().background(Palette.base).statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.s + 2.dp).padding(vertical = Space.s),
                horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                Button({ dismiss() }, Modifier.semantics { contentDescription = "Back" }.testTag("back")) {
                    Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) { Icon("caret-left", size = 22.dp) }
                }
                Text(title, Modifier.weight(1f).padding(end = Space.s + 8.dp), font = Typo.font(18, Typo.Weight.bold), lineLimit = 1)
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val card = floor((maxWidth - Space.gutter * 2 - Space.l).value / 2).dp
                LazyVStack(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = Space.s), spacing = Space.xl, horizontalAlignment = Alignment.CenterHorizontally) {
                    items(list.chunked(2), key = { row -> row.first().id }) { row ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.Top) {
                            for (it in row) {
                                EntityPressable(onTap = { tap(it, list) }, onLongPress = {
                                    Haptics.impact(Haptics.Style.medium)
                                    val b = homeBrowseItem(it)
                                    app.sheet = if (b.kind == BrowseKind.song) SheetSubject.Track(b.asSong, context = null) else SheetSubject.Collection(b)
                                }, modifier = Modifier.testTag("shelf-grid-item"), style = PressScale()) {
                                    MediaCard(title = it.title, modifier = Modifier.width(card), subtitle = it.subtitle, thumbnail = it.thumbnail, circle = it.kind == "artist",
                                        size = card, liked = it.kind == "liked" || HomeStore.key(it.id) == likedPlaylistId)
                                }
                            }
                        }
                    }
                    if (list.isEmpty()) {
                        item { Text("Nothing here right now", Modifier.padding(top = 60.dp), font = Typo.font(16, Typo.Weight.bold)) }
                    }
                    item { Spacer(Modifier.chromeInset()) }
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        // stream: audiobooks — a genre tile (`abgenre:<subject>`) or an audiobook shelf's
        // Show all: that genre's whole list (`audiobook_genre`).
        val genre = ShelfGridView.audiobookGenre(id)
        if (genre != null) {
            category = tryOrNull { app.core.audiobookGenre(genre = genre) }?.map {
                ShelfItem(kind = "audiobook", id = it.id, title = it.title, subtitle = it.author, thumbnail = it.thumbnail, explicit = false)
            } ?: emptyList()
            return@LaunchedEffect
        }
        if (!id.startsWith("podcat:")) return@LaunchedEffect
        category = tryOrNull { app.core.podcastCategory(genre = id.drop("podcat:".length)) } ?: emptyList()
    }
}
