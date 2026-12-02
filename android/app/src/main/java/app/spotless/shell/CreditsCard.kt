// Lane P1: Spotify's "Credits" card under Now Playing (the desktop's `nowplaying/CreditsCard.svelte`,
// lane magic-d6). "Credits" with "Show all" (the credits sheet), then up to three people, one row
// each with all their roles ("Main Artist, Producer"), and Follow on names YouTube links to a
// channel. Hidden while it loads, when YouTube has none, and for episodes, as Spotify leaves it out.
// Hook (in `shell/NowPlaying.kt`, after About the artist): `CreditsCard()`
package app.spotless.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.spotless.app.LocalAppModel
import app.spotless.app.tryOrNull
import app.spotless.core.SongCredits
import app.spotless.core.SongItem
import app.spotless.design.Button
import app.spotless.design.ForegroundStyle
import app.spotless.design.Palette
import app.spotless.design.PlainButtonStyle
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.screens.CreditsCache
import app.spotless.screens.CreditsPresenter
import app.spotless.screens.FollowPill
import app.spotless.screens.openCreditName

@Composable
fun CreditsCard() {
    val app = LocalAppModel.current
    var credits by remember { mutableStateOf<SongCredits?>(null) }
    var forId by remember { mutableStateOf<String?>(null) }

    val song: SongItem? = app.player.current?.takeIf { it.isEpisode != true && it.videoId == (app.player.now?.videoId ?: it.videoId) }

    val people = (credits?.people ?: emptyList()).take(3)
    if (song != null && forId == song.videoId && people.isNotEmpty()) {
        ForegroundStyle(Palette.text) {
            Column(
                Modifier.padding(horizontal = Space.gutter).fillMaxWidth().background(Palette.elevatedHighlight, RoundedRectangle(Radius.xl))
                    .padding(Space.l).testTag("credits-card"),
                verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = Alignment.Start,
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Credits", Modifier.weight(1f), font = Typo.font(16, Typo.Weight.bold))
                    Button({ CreditsPresenter.present(song, app = app, afterSheet = false) }, Modifier.testTag("credits-show-all"), style = PlainButtonStyle) {
                        Text("Show all", font = Typo.font(14, Typo.Weight.bold), color = Palette.subdued)
                    }
                }
                for (p in people) key(p.name) { CreditRow(p) }
            }
        }
    }
    LaunchedEffect(song?.videoId) {
        if (song == null) { credits = null; forId = null; return@LaunchedEffect }
        CreditsCache.shared.cached(song.videoId)?.let { credits = it; forId = song.videoId; return@LaunchedEffect }
        val c = tryOrNull { CreditsCache.shared.load(song, core = app.core) }
        credits = c
        forId = song.videoId
    }
}

@Composable
private fun CreditRow(p: SongCredits.Row) {
    val app = LocalAppModel.current
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
        Button({ openCreditName(app, name = p.name, artistId = p.artistId) }, Modifier.weight(1f), style = PlainButtonStyle) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.Start) {
                Text(p.name, font = Typo.rowTitle, lineLimit = 1)
                Text(p.roles.joinToString(", "), font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
            }
        }
        p.artistId?.let { FollowPill(name = p.name, artistId = it) }
    }
}
