// Settings ported from the desktop (parity audit): the Podcasts page (SponsorBlock and its
// categories, ad-free YouTube versions, OPML import/export) and Export library (Account page).
package app.spotless.screens

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.spotless.app.LocalAppModel
import app.spotless.components.Chip
import app.spotless.components.ShareSheet
import app.spotless.core.CoreFailure
import app.spotless.core.PodcastSettings
import app.spotless.core.SettingKey
import app.spotless.core.sponsorBlockCategories
import app.spotless.design.Button
import app.spotless.design.stroke
import app.spotless.design.Capsule
import app.spotless.design.Haptics
import app.spotless.design.Palette
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

// MARK: podcasts

/// Settings › Podcasts (desktop Settings › Podcasts).
@Composable
fun ColumnScope.PodcastsSettings() {
    val app = LocalAppModel.current
    val context = LocalContext.current
    var pods by remember { mutableStateOf<PodcastSettings?>(null) }
    var twins by remember { mutableStateOf(true) }

    fun patch(sponsorblock: Boolean? = null, categories: List<String>? = null) {
        val prev = pods
        if (sponsorblock != null) pods = pods?.copy(sponsorblock = sponsorblock)
        if (categories != null) pods = pods?.copy(sponsorblockCategories = categories)
        app.scope.launch {
            try { pods = app.core.podcastSetSettings(sponsorblock = sponsorblock, categories = categories) } catch (e: CancellationException) { throw e } catch (_: Throwable) {
                pods = prev
                app.showToast("Couldn't change that setting")
            }
        }
    }

    fun importOpml(xml: String?) {
        if (xml == null) { app.showToast("Couldn't read that file"); return }
        app.scope.launch {
            try {
                val r = app.core.podcastOpmlImport(xml = xml)
                app.showToast(if (r.added == 0) "You already follow all ${r.found} podcasts"
                              else "Following ${r.added} new ${if (r.added == 1) "podcast" else "podcasts"}")
            } catch (e: CancellationException) { throw e } catch (error: Throwable) {
                app.showToast((error as? CoreFailure)?.message ?: "Couldn't import that file")
            }
        }
    }

    fun exportOpml() {
        app.scope.launch {
            try {
                val xml = app.core.podcastOpmlExport()
                val file = withContext(Dispatchers.IO) {
                    File(exportsDir(context), "Spotless Podcasts.opml").also { it.writeText(xml) }
                }
                ShareSheet.presentFile(context, file)
            } catch (e: CancellationException) { throw e } catch (_: Throwable) { app.showToast("Couldn't export your podcasts") }
        }
    }

    // `.fileImporter`: the system document picker.
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            app.scope.launch {
                val xml = withContext(Dispatchers.IO) {
                    try {
                        val data = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        data?.let { d -> try { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(d)).toString() } catch (_: Exception) { String(d, Charsets.ISO_8859_1) } }
                    } catch (_: Exception) { null }
                }
                importOpml(xml)
            }
        }
    }

    val s = app.settings
    SettingsHeader(title = "Sponsored segments")
    SettingsToggleRow(title = "Skip sponsored segments", subtitle = "Skip sponsor reads and other segments in YouTube podcast episodes (SponsorBlock).",
                      isOn = pods?.sponsorblock ?: false, enabled = pods != null, onChange = { on -> patch(sponsorblock = on) })
    val p = pods
    if (p != null && p.sponsorblock) {
        ChipFlow(Modifier.padding(horizontal = Space.gutter).padding(bottom = Space.s), spacing = Space.s) {
            for (c in sponsorBlockCategories) {
                val on = p.sponsorblockCategories.contains(c.id)
                Chip(title = c.label, modifier = Modifier.testTag("sb-${c.id}").semantics { selected = on }, selected = on) {
                    Haptics.selection()
                    patch(categories = if (on) p.sponsorblockCategories.filter { it != c.id } else p.sponsorblockCategories + c.id)
                }
            }
        }
    }
    SettingsHeader(title = "Ad-free episodes")
    SettingsToggleRow(title = "Play ad-free YouTube versions", subtitle = "When a podcast episode is also on YouTube, play that version, without the ads inserted into the feed.",
                      isOn = twins, onChange = { on ->
                          twins = on
                          app.scope.launch { twins = try { app.core.podcastSetYouTubeMatch(on) } catch (e: CancellationException) { throw e } catch (_: Throwable) { !on } }
                      })
    SettingsHeader(title = "Video podcasts")
    SettingsToggleRow(title = "Play as audio only", subtitle = "Video podcasts start without the picture. You can still switch to video in Now Playing.",
                      isOn = s.bool(SettingKey.podcastAudioOnly), onChange = { s.set(SettingKey.podcastAudioOnly, it) })
    SettingsHeader(title = "Your shows")
    SettingsNote(text = "Move the podcasts you follow between Spotless and other podcast apps with an OPML file.")
    Row(Modifier.padding(horizontal = Space.gutter).padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
        SettingsPill(title = "Import OPML", id = "opml-import") {
            try { importer.launch(arrayOf("text/x-opml", "text/x-opml+xml", "text/xml", "application/xml", "text/plain", "application/octet-stream")) } catch (_: Exception) {}
        }
        SettingsPill(title = "Export OPML", id = "opml-export") { exportOpml() }
    }
    LaunchedEffect(Unit) {
        pods = try { app.core.podcastSettings() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
        twins = try { app.core.podcastYouTubeMatch() } catch (e: CancellationException) { throw e } catch (_: Throwable) { true }
    }
}

/// Where exports are written before they are shared (iOS: the temporary directory).
internal fun exportsDir(context: Context): File = File(context.cacheDir, "exports").also { it.mkdirs() }

// MARK: export library

/// Settings › Account › "Export library" (desktop Settings › Library): Liked Songs and playlists as
/// CSV, M3U and XSPF in a zip, handed to the share sheet (Save to Files, Drive, Mail, …).
@Composable
fun ExportLibraryRow() {
    val app = LocalAppModel.current
    val context = LocalContext.current
    var busy by remember { mutableStateOf(false) }

    SettingsNavRow(icon = "export", title = if (busy) "Exporting…" else "Export library", subtitle = "Liked Songs and playlists as CSV, M3U and XSPF files") {
        if (busy) return@SettingsNavRow
        busy = true
        app.scope.launch {
            try {
                val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                val file = File(exportsDir(context), "Spotless Library $day.zip")
                withContext(Dispatchers.IO) { file.delete() }
                try {
                    val r = app.core.libExport(path = file.path)
                    ShareSheet.presentFile(context, File(r.path))
                } catch (e: CancellationException) { throw e } catch (_: Throwable) { app.showToast("Couldn't export your library") }
            } finally { busy = false }
        }
    }
}

// MARK: helpers

/// The outlined pill button the settings pages use for actions.
@Composable
fun SettingsPill(title: String, modifier: Modifier = Modifier, id: String? = null, action: () -> Unit) {
    Button(action, modifier.testTag(id ?: title)) {
        Box(Modifier.height(36.dp).stroke(1.dp, Palette.dim, Capsule).padding(horizontal = Space.l), contentAlignment = Alignment.Center) {
            Text(title, font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
        }
    }
}

/// Chips that wrap onto as many rows as they need.
@Composable
fun ChipFlow(modifier: Modifier = Modifier, spacing: Dp = 8.dp, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
        val items = measurables.map { it.measure(Constraints()) }
        class Row(var items: MutableList<Int> = mutableListOf(), var y: Int = 0, var width: Int = 0, var height: Int = 0)
        val rows = mutableListOf(Row())
        for (i in items.indices) {
            val size = items[i]
            if (rows.last().items.isNotEmpty() && rows.last().width + gap + size.width > width) {
                val last = rows.last()
                rows.add(Row(y = last.y + last.height + gap))
            }
            val r = rows.last()
            r.width += (if (r.items.isEmpty()) 0 else gap) + size.width
            r.height = max(r.height, size.height)
            r.items.add(i)
        }
        val w = if (constraints.hasBoundedWidth) constraints.maxWidth else rows.maxOf { it.width }
        layout(w, rows.last().let { it.y + it.height }) {
            for (row in rows) {
                var x = 0
                for (i in row.items) {
                    items[i].place(x, row.y)
                    x += items[i].width + gap
                }
            }
        }
    }
}

/// Share a file the app just wrote (an export): Save to Files, Drive, Mail, …
/// (Swift: `ShareSheet.presentFile(url)`; the file goes out through the app's FileProvider.)
fun ShareSheet.presentFile(context: Context, file: File) {
    Haptics.impact(Haptics.Style.light)
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val type = when (file.extension.lowercase()) { "zip" -> "application/zip"; "opml" -> "text/x-opml"; else -> "application/octet-stream" }
        val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TITLE, file.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri(file.name, uri)
        val chooser = Intent.createChooser(send, null)
        if (context !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    } catch (_: Exception) {}
}
