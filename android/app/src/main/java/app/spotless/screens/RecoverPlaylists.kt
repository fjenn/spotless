// Stream ios-p2: Settings › Recover playlists (desktop magic-d4 `settings/RecoverPlaylists.svelte`).
// A deleted playlist stays recoverable for 30 days, not only while its Undo toast is up. Each row
// has its song count and the days left; Restore puts it back in Your Library.
package app.spotless.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.spotless.app.LocalAppModel
import app.spotless.app.Route
import app.spotless.app.Tab
import app.spotless.core.DeletedPlaylist
import app.spotless.design.ArtImage
import app.spotless.design.stroke
import app.spotless.design.Button
import app.spotless.design.Capsule
import app.spotless.design.Palette
import app.spotless.design.Radius
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Date
import kotlin.math.ceil
import kotlin.math.max

/** Like the Swift view, this emits its rows into the settings page's column. */
@Composable
fun RecoverPlaylistsSettings() {
    val app = LocalAppModel.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<DeletedPlaylist>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        failed = false
        try { list = app.core.deletedPlaylists() } catch (e: CancellationException) { throw e } catch (e: Exception) { failed = true }
    }

    suspend fun restore(p: DeletedPlaylist) {
        busy = p.id
        try {
            app.core.restorePlaylist(id = p.id)
            list = list?.filter { it.id != p.id }
            app.library.refresh()
            app.showToast("Restored ${p.name}", action = "View") {
                app.router.dismissOverlays()
                app.router.tab = Tab.library
                app.router.setPath(Tab.library, listOf(Route.Playlist(p.id)))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            app.showToast("Couldn't restore this playlist. Try again.")
        } finally {
            busy = null
        }
    }

    @Composable
    fun row(p: DeletedPlaylist) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = Space.gutter).testTag("recover-row"),
            horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
            ArtImage(url = p.thumbnail, modifier = Modifier.size(48.dp), px = 160, radius = Radius.xs)
            Column(Modifier.weight(1f).padding(end = Space.s + Space.m), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(p.name, font = Typo.font(16), lineLimit = 1)
                Text(RecoverPlaylistsSettings.meta(p), font = Typo.font(13), color = Palette.subdued, lineLimit = 1)
            }
            Button({ scope.launch { restore(p) } }, Modifier.alpha(if (busy == p.id) 0.5f else 1f).testTag("restore-${p.id}"), enabled = busy != p.id) {
                Box(Modifier.stroke(1.dp, Palette.dim, Capsule).height(32.dp).padding(horizontal = Space.l), contentAlignment = Alignment.Center) {
                    Text("Restore", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                }
            }
        }
    }

    SettingsNote(text = "Playlists you delete can be restored for 30 days.", modifier = Modifier.padding(top = Space.m))
    val l = list
    if (l != null) {
        if (l.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(top = Space.xxl).testTag("recover-empty"),
                verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("No deleted playlists", font = Typo.font(16, Typo.Weight.bold))
                Text("Playlists you delete show up here for 30 days.", font = Typo.font(14), color = Palette.subdued)
            }
        }
        for (p in l) row(p)
    } else {
        EntityLoadState(failed = failed) { scope.launch { load() } }
    }
    LaunchedEffect(Unit) { load() }
}

object RecoverPlaylistsSettings {
    /** "12 songs • 29 days left". */
    fun meta(p: DeletedPlaylist, now: Date = Date()): String {
        val days = max(0, ceil((p.purgeAt.toDouble() - now.time / 1000.0) / 86_400).toInt())
        return "${p.count} song${if (p.count == 1) "" else "s"} • $days day${if (days == 1) "" else "s"} left"
    }
}
