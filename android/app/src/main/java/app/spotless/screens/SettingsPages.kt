// The Settings sub-pages (Spotify iOS layout): account, content and display, playback, privacy,
// data-saving and offline, media quality, storage, recover playlists, about, and the equalizer.
// Every switch here does something (stream ios-p2): Canvas, Gapless, notifications and "Recently
// played artists" had nothing behind them on iPhone and are gone.
package app.spotless.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.StatFs
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.spotless.BuildConfig
import app.spotless.app.ConfirmRequest
import app.spotless.app.LocalAppModel
import app.spotless.app.Route
import app.spotless.app.SettingsPage
import app.spotless.app.StreamQuality
import app.spotless.core.DownloadSettingsPatch
import app.spotless.core.EQ
import app.spotless.core.EqState
import app.spotless.core.SettingKey
import app.spotless.core.VolumeLevel
import app.spotless.design.Button
import app.spotless.design.ButtonRole
import app.spotless.app.AppUpdater
import app.spotless.design.Capsule
import app.spotless.design.ConfirmationDialog
import app.spotless.design.DialogButton
import app.spotless.design.Haptics
import app.spotless.design.Palette
import app.spotless.design.Sheet
import app.spotless.design.Slider
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.design.opacity
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun SettingsPageView(page: SettingsPage) {
    val app = LocalAppModel.current
    SettingsScaffold(title = page.title) {
        when (page) {
            SettingsPage.account -> AccountSettings()
            SettingsPage.contentDisplay -> ContentSettings()
            SettingsPage.playback -> PlaybackSettings()
            SettingsPage.privacy -> PrivacySettings()
            SettingsPage.audioQuality -> QualitySettings()
            SettingsPage.equalizer -> EqualizerSettings()
            SettingsPage.storage -> StorageSettings()
            SettingsPage.dataSaver -> DataSaverSettings()
            SettingsPage.recoverPlaylists -> RecoverPlaylistsSettings()
            SettingsPage.about -> AboutSettings()
            SettingsPage.podcasts -> PodcastsSettings()
        }
    }
    LaunchedEffect(Unit) {
        app.settings.refresh()
        app.downloads.refresh()
    }
}

// MARK: account

@Composable
private fun ColumnScope.AccountSettings() {
    val app = LocalAppModel.current
    var confirmSignOut by remember { mutableStateOf(false) }

    @Composable
    fun pill(title: String, id: String, action: () -> Unit) {
        SettingsPill(title = title, id = id, modifier = Modifier.padding(horizontal = Space.gutter).padding(top = Space.s), action = action)
    }

    val store = app.account
    val a = store.account
    SettingsHeader(title = "Your profile")
    Row(Modifier.padding(horizontal = Space.gutter).padding(vertical = Space.s),
        horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
        ProfileAvatar(size = 48.dp)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.Start) {
            Text(app.localUser, font = Typo.font(16, Typo.Weight.bold))
            Text(if (store.signedIn) "Signed in to YouTube Music" else "Local profile", font = Typo.font(13), color = Palette.subdued)
        }
    }
    // iOS: "…on this iPhone."
    SettingsNote(text = "Spotless works without an account. Your library, likes and history are stored on this phone.")
    SettingsHeader(title = "YouTube account")
    if (store.signedIn) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).heightIn(min = 56.dp).testTag("youtube-account"),
            horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
            AccountPhoto(url = a.thumbnail, name = a.displayName ?: "Y", size = 40.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.Start) {
                Text(a.displayName ?: "YouTube account", font = Typo.font(16))
                val sub = a.handle ?: a.email
                if (sub != null && sub != a.displayName) {
                    Text(sub, font = Typo.font(13), color = Palette.subdued)
                }
            }
        }
        // iOS: "…this iPhone's library only."
        SettingsNote(text = "Your YouTube Music likes, playlists and subscriptions work here. Sign out to go back to this phone's library only.")
        pill("Sign out", id = "youtube-signout") { confirmSignOut = true }
    } else if (a.signedIn && a.selectionRequired == true) {
        SettingsNote(text = "Signed in to Google. Pick which YouTube channel to use.")
        pill("Choose a channel", id = "youtube-choose") {
            app.scope.launch {
                store.identities = try { app.core.asAccount?.accountIdentities() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null } ?: emptyList()
                store.signInOpen = true
            }
        }
    } else {
        SettingsNote(text = "Optional. Sign in to bring your YouTube Music likes, playlists and subscriptions. You sign in on Google's own page; Spotless never sees your password.")
        pill("Sign in to YouTube Music", id = "youtube-signin") { store.signInOpen = true }
    }
    SettingsHeader(title = "Import and export")
    SettingsNavRow(icon = "download-simple", title = "Import from Spotify", subtitle = "Playlists, Liked Songs and listening history") {
        app.importOpen = true
    }
    ExportLibraryRow()
    Sheet(isPresented = store.signInOpen, onDismiss = { store.signInOpen = false }) { YouTubeSignInSheet() }
    ConfirmationDialog("Sign out of YouTube?", isPresented = confirmSignOut, onDismiss = { confirmSignOut = false }, titleVisible = true,
        // iOS: "Your library on this iPhone stays as it is."
        message = "Your library on this phone stays as it is.",
        buttons = listOf(DialogButton("Sign out", ButtonRole.destructive) {
            app.scope.launch {
                try {
                    app.account.signOut()
                    app.showToast("Signed out of YouTube")
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { app.showToast("Couldn't sign out. Try again.") }
            }
        }))
}

// `CoreClient.asAccount`, `AppModel.hidesUnplayable` and `SettingKey.showUnplayable` (extensions in
// the Swift file) live with their types: core/CoreClient.kt, app/Stores.kt, core/ModelsFeatures.kt.

// MARK: content and display

@Composable
private fun ColumnScope.ContentSettings() {
    val app = LocalAppModel.current
    val s = app.settings
    SettingsHeader(title = "Explicit content")
    SettingsToggleRow(title = "Allow explicit content", subtitle = "Turn on to play explicit content. Explicit content is labeled with the E tag.",
                      isOn = !s.smart.explicitFilter, onChange = { s.setSmart("explicit_filter", if (it) "false" else "true") })
    SettingsHeader(title = "Display")
    SettingsToggleRow(title = "Show unplayable songs",
                      subtitle = "Show songs that can't play right now (hidden, explicit, or not downloaded while offline), greyed out. Turn off to leave them out of lists.",
                      isOn = s.bool(SettingKey.showUnplayable, default = true), onChange = { s.set(SettingKey.showUnplayable, it) })
}

// MARK: playback

@Composable
private fun ColumnScope.PlaybackSettings() {
    val app = LocalAppModel.current
    var crossfade by remember { mutableStateOf<Double?>(null) }

    val s = app.settings
    val secs = crossfade ?: (s.audio?.crossfadeSecs ?: 0).toDouble()
    SettingsHeader(title = "Track transitions")
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(vertical = Space.s),
        verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = Alignment.Start) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Crossfade", font = Typo.font(16))
            Spacer(Modifier.weight(1f))
            Text(if (secs == 0.0) "Off" else "${secs.toInt()} s", font = Typo.font(14).monospacedDigit(), color = Palette.subdued)
        }
        Text("Lets songs blend into each other.", font = Typo.font(13), color = Palette.subdued)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
            Text("0 s", font = Typo.font(12), color = Palette.subdued)
            Slider(value = secs, onValueChange = { crossfade = Math.rint(it) }, range = 0.0..12.0, modifier = Modifier.weight(1f).testTag("crossfade"), step = 1.0,
                onEditingChanged = { editing ->
                    val c = crossfade
                    if (!editing && c != null) { s.setCrossfade(c.toInt()); crossfade = null }
                }, tint = Palette.accent)
            Text("12 s", font = Typo.font(12), color = Palette.subdued)
        }
    }
    SettingsToggleRow(title = "Autoplay similar content", subtitle = "Enjoy nonstop listening. When your audio ends, we'll play you something similar.",
                      isOn = s.bool("autoplay", default = true), onChange = { s.set("autoplay", it) })
    SettingsHeader(title = "Shuffle")
    // The desktop's "Keep shuffle on across queues" (core setting `sticky_shuffle`): on, a song
    // picked in another playlist starts it shuffled. Android had no switch for it.
    SettingsToggleRow(title = "Keep shuffle on across queues",
                      subtitle = "Leave off and shuffle applies only to what's playing: opening an album or playlist afterwards plays it in order.",
                      isOn = s.bool("sticky_shuffle"), onChange = { s.set("sticky_shuffle", it) })
    SettingsToggleRow(title = "Smart Shuffle suggestions", subtitle = "Shuffle in your own playlists adds recommendations that fit.",
                      isOn = s.smart.shuffleMode == "smart", onChange = { s.setSmart("shuffle_mode", if (it) "smart" else "standard") })
    SettingsToggleRow(title = "Allow explicit content", isOn = !s.smart.explicitFilter,
                      onChange = { s.setSmart("explicit_filter", if (it) "false" else "true") })
    SettingsHeader(title = "Volume")
    SettingsToggleRow(title = "Normalize volume", subtitle = "Set the same volume level for all songs and podcasts.",
                      isOn = s.audio?.normalize ?: true, onChange = { s.setNormalize(it) })
    if (s.audio?.normalize ?: true) {
        for (l in VolumeLevel.entries) {
            SettingsRadioRow(title = l.rawValue.replaceFirstChar { it.uppercase() },
                             subtitle = if (l == VolumeLevel.loud) "Might reduce dynamics. Lower quality in loud environments." else null,
                             selected = (s.audio?.level ?: VolumeLevel.normal) == l) { s.setLevel(l) }
        }
    }
    SettingsHeader(title = "Sound")
    SettingsNavRow(icon = "equalizer", title = "Equalizer", subtitle = "Adjust the sound to your liking",
                   value = if (s.audio?.eq?.enabled ?: false) (s.audio?.eq?.preset ?: "Custom") else "Off") {
        app.router.push(Route.SettingsPage(SettingsPage.equalizer))
    }
}

// MARK: privacy

@Composable
private fun ColumnScope.PrivacySettings() {
    val app = LocalAppModel.current
    val s = app.settings
    SettingsHeader(title = "Listening activity")
    SettingsToggleRow(title = "Private session", subtitle = "Plays in a private session don't shape your Home, Made for you or Recently played.",
                      isOn = s.smart.privateSession, onChange = { s.setPrivateSession(it) })
    SettingsHeader(title = "Listening history")
    // iOS: "…stays on this iPhone."
    SettingsNote(text = "Your listening history stays on this phone. Spotless uses it only to build Home, Made for you and Smart Shuffle; nothing is sent anywhere.")
    SettingsNavRow(icon = "clock-counter-clockwise", title = "Recents", subtitle = "What you've played lately, and your top artists") {
        app.router.push(Route.History)
    }
    SettingsPill(title = "Clear listening history", id = "clear-history", modifier = Modifier.padding(horizontal = Space.gutter).padding(top = Space.s)) {
        app.confirm = ConfirmRequest(title = "Clear listening history?",
                                     message = "Recents, your top artists and the stats built from them start over. Your library stays.",
                                     action = "Clear") {
            app.scope.launch {
                try {
                    app.core.clearListeningHistory()
                    app.homeSerial += 1
                    app.showToast("Listening history cleared")
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { app.showToast("Couldn't clear your listening history") }
            }
        }
    }
}

// MARK: data saving and offline

@Composable
private fun ColumnScope.DataSaverSettings() {
    val app = LocalAppModel.current
    val s = app.settings
    val d = app.downloads
    SettingsHeader(title = "Data Saver")
    SettingsToggleRow(title = "Data Saver", subtitle = "Sets your streaming quality to Low on Wi-Fi and cellular.",
                      isOn = s.bool(SettingKey.dataSaver), onChange = { on ->
                          s.set(SettingKey.dataSaver, on)
                          StreamQuality.shared.apply()
                      })
    // stream: video-pods. Data Saver and offline already mean no video; this is the choice.
    SettingsHeader(title = "Video podcasts")
    SettingsToggleRow(title = "Play as audio only", subtitle = "Video podcasts start without the picture. You can still switch to video in Now Playing.",
                      isOn = s.bool(SettingKey.podcastAudioOnly), onChange = { on ->
                          s.set(SettingKey.podcastAudioOnly, on)
                      })
    SettingsNavRow(icon = "microphone", title = "Podcasts", subtitle = "Skip sponsors • Ad-free episodes • OPML") {
        app.router.push(Route.SettingsPage(SettingsPage.podcasts))
    }
    SettingsHeader(title = "Offline")
    SettingsToggleRow(title = "Offline mode", subtitle = "When you go offline, you'll only be able to play the music and podcasts you've downloaded.",
                      isOn = d.snapshot.network.offlineMode, onChange = { on ->
                          d.snapshot = d.snapshot.copy(network = d.snapshot.network.copy(offlineMode = on))
                          d.set(DownloadSettingsPatch(offlineMode = on))
                      })
    SettingsToggleRow(title = "Download using cellular", subtitle = "Recommended setting: Off",
                      isOn = d.snapshot.network.allowMetered, onChange = { on ->
                          d.snapshot = d.snapshot.copy(network = d.snapshot.network.copy(allowMetered = on))
                          d.set(DownloadSettingsPatch(allowMetered = on))
                      })
    SettingsNavRow(icon = "hard-drives", title = "Storage", subtitle = "Downloads and cache") { app.router.push(Route.SettingsPage(SettingsPage.storage)) }
}

// MARK: media quality

@Composable
private fun ColumnScope.QualitySettings() {
    val app = LocalAppModel.current

    @Composable
    fun list(key: String) {
        val saver = app.settings.bool(SettingKey.dataSaver)
        val cur = if (saver) "low" else StreamQuality.normalized(app.settings.values[key])
        for (c in StreamQuality.choices) {
            SettingsRadioRow(title = c.title, selected = cur == c.id, modifier = Modifier.testTag("quality-$key-${c.id}")) {
                app.settings.set(key, c.id)
                if (saver && c.id != "low") app.settings.set(SettingKey.dataSaver, false)
                StreamQuality.shared.apply()
            }
        }
    }

    val s = app.settings
    val d = app.downloads
    val saver = s.bool(SettingKey.dataSaver)
    SettingsHeader(title = "Wi-Fi streaming")
    list(SettingKey.streamQuality)
    SettingsHeader(title = "Cellular streaming")
    list(SettingKey.cellularQuality)
    if (saver) {
        SettingsNote(text = "Data Saver is on: streaming quality is Low. Pick a quality to turn it off.")
    }
    SettingsHeader(title = "Download")
    SettingsRadioRow(title = "Normal", subtitle = "Smaller files, up to about 128 kbit/s", selected = d.snapshot.quality == "LOW") {
        d.snapshot = d.snapshot.copy(quality = "LOW"); d.set(DownloadSettingsPatch(quality = "LOW"))
    }
    SettingsRadioRow(title = "High", subtitle = "Best quality YouTube offers, about 160 kbit/s", selected = d.snapshot.quality != "LOW") {
        d.snapshot = d.snapshot.copy(quality = "HIGH"); d.set(DownloadSettingsPatch(quality = "HIGH"))
    }
    SettingsToggleRow(title = "Download using cellular", subtitle = "Recommended setting: Off",
                      isOn = d.snapshot.network.allowMetered, onChange = { on ->
                          d.snapshot = d.snapshot.copy(network = d.snapshot.network.copy(allowMetered = on))
                          d.set(DownloadSettingsPatch(allowMetered = on))
                      })
    SettingsNote(text = "Higher quality uses more data and storage.")
}

// MARK: storage

/// `ByteCountFormatter.string(fromByteCount:countStyle: .file)`: decimal units, "Zero KB",
/// no decimals up to KB, one for MB, two from GB, trailing zeros dropped.
internal fun byteCount(bytes: Double): String {
    val b = bytes.toLong()
    if (b == 0L) return "Zero KB"
    if (b < 1000) return "$b bytes"
    val units = listOf("KB" to 0, "MB" to 1, "GB" to 2, "TB" to 2)
    var v = b / 1000.0
    var i = 0
    while (v >= 999.5 && i < units.lastIndex) { v /= 1000; i += 1 }
    var t = String.format(Locale.US, "%.${units[i].second}f", v)
    if (t.contains('.')) t = t.trimEnd('0').trimEnd('.')
    return "$t ${units[i].first}"
}

@Composable
private fun ColumnScope.StorageSettings() {
    val app = LocalAppModel.current
    val context = LocalContext.current
    var cacheBytes by remember { mutableStateOf(0.0) }

    /// iOS: the volume's capacity for important usage; here what the app's own volume has free.
    val freeSpace: Double = remember {
        try { StatFs(context.filesDir.path).availableBytes.toDouble() } catch (_: Throwable) { 32_000_000_000.0 }
    }

    @Composable
    fun legend(c: Color, title: String, value: String) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(c, CircleShape))
            Text(title, font = Typo.font(14))
            Spacer(Modifier.weight(1f))
            Text(value, font = Typo.font(14).monospacedDigit(), color = Palette.subdued)
        }
    }

    @Composable
    fun actionButton(title: String, action: () -> Unit) {
        SettingsPill(title = title, modifier = Modifier.padding(horizontal = Space.gutter).padding(top = Space.s), action = action)
    }

    val dl = app.downloads.snapshot.bytes
    val free = freeSpace
    val total = max(1.0, dl + cacheBytes + free)
    val fmt: (Double) -> String = { byteCount(it) }
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(top = Space.xl),
        verticalArrangement = Arrangement.spacedBy(Space.m), horizontalAlignment = Alignment.Start) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(8.dp)) {
            val w = maxWidth
            Row(Modifier.fillMaxSize().clip(Capsule), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Box(Modifier.width(max(2f, (w.value * dl / total).toFloat()).dp).fillMaxHeight().background(Palette.accent))
                Box(Modifier.width(max(2f, (w.value * cacheBytes / total).toFloat()).dp).fillMaxHeight().background(Palette.announcement))
                Box(Modifier.weight(1f).fillMaxHeight().background(Palette.elevatedHighlight))
            }
        }
        legend(Palette.accent, "Downloads", fmt(dl))
        legend(Palette.announcement, "Cache", fmt(cacheBytes))
        legend(Palette.elevatedHighlight, "Free", fmt(free))
    }
    SettingsHeader(title = "Downloads")
    SettingsNote(text = "${app.downloads.snapshot.count} songs and episodes, ${fmt(dl)}.")
    actionButton("Remove all downloads") {
        app.confirm = ConfirmRequest(title = "Remove all downloads?", message = "You won't be able to play them offline.", action = "Remove") {
            app.downloads.removeAll()
            app.showToast("Downloads removed")
        }
    }
    SettingsHeader(title = "Cache")
    SettingsNote(text = "Temporary audio and artwork that make playback start faster.")
    actionButton("Clear cache") {
        app.scope.launch {
            try { app.core.clearCaches() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) {}
            cacheBytes = try { app.core.cacheSize() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { 0.0 }
            app.showToast("Cache cleared")
        }
    }
    LaunchedEffect(Unit) { cacheBytes = try { app.core.cacheSize() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { 0.0 } }
}

// MARK: about

/// iOS credits MPVKit and swift-snapshot-testing; this build ships mpv-android's libmpv instead.
private val credits: List<Pair<String, String>> = listOf(
    "YouTube Music" to "Catalogue, artwork and audio",
    "mpv and mpv-android" to "Audio playback (LGPL/GPL)",
    "UniFFI" to "Rust core bindings (MPL-2.0)",
    "SponsorBlock" to "Skipping sponsor segments in episodes (CC BY-NC-SA)",
    "iTunes Search API" to "Podcast directory",
    "Phosphor Icons" to "Icons (MIT)",
    "Figtree" to "Typeface (OFL)",
    "ZXing" to "QR codes (Apache-2.0)",
)

internal fun openURL(context: Context, url: String) {
    try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
}

@Composable
private fun ColumnScope.AboutSettings() {
    val context = LocalContext.current
    val version = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

    Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Version", font = Typo.font(16))
        Spacer(Modifier.weight(1f))
        Text(version, font = Typo.font(14), color = Palette.subdued)
    }
    SettingsNote(text = "Spotless is free and open source software under the GPL-3.0. No ads, no account.")
    // Updates (desktop: Settings › General "Update notifications" and Settings › About "Check for
    // updates", `ui/src/lib/locales/en.json`). iOS has neither: TestFlight / AltStore update it.
    val app = LocalAppModel.current
    val updater = AppUpdater.shared
    SettingsHeader(title = "Updates")
    SettingsToggleRow(title = "Update notifications", subtitle = "Show a banner when a new version of Spotless is available.",
                      isOn = app.settings.bool("update_banner", default = true), onChange = { app.settings.set("update_banner", it) })
    SettingsNavRow(icon = "arrow-clockwise", title = if (updater.checking) "Checking for updates..." else "Check for updates") {
        app.scope.launch { updater.checkInteractive() }
    }
    updater.result?.let { r ->
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(bottom = Space.s).testTag("update-result"),
            horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
            Text(r.message, Modifier.weight(1f), font = Typo.font(13), color = if (r.error) Palette.negative else Palette.subdued)
            if (r.available) {
                Button({ updater.install() }, Modifier.testTag("update-install-row"), enabled = !updater.installing) {
                    Box(Modifier.height(32.dp).background(Color.White, Capsule).padding(horizontal = Space.l), contentAlignment = Alignment.Center) {
                        Text(if (updater.installing) "Installing…" else "Install", font = Typo.font(13, Typo.Weight.bold), color = Color.Black, lineLimit = 1)
                    }
                }
            }
        }
    }
    SettingsHeader(title = "Credits")
    for ((name, what) in credits) {
        Column(Modifier.padding(horizontal = Space.gutter).heightIn(min = 56.dp), verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.Start) {
            Text(name, font = Typo.font(16))
            Text(what, font = Typo.font(13), color = Palette.subdued)
        }
    }
    SettingsHeader(title = "Legal")
    SettingsNavRow(icon = "file-text", title = "Licenses", subtitle = "Third-party software notices") {
        openURL(context, "https://www.gnu.org/licenses/gpl-3.0.html")
    }
    SettingsNavRow(icon = "code", title = "Source code", subtitle = "GPL-3.0") {
        openURL(context, "https://github.com/fjenn")
    }
}

// MARK: equalizer

@Composable
private fun ColumnScope.EqualizerSettings() {
    val app = LocalAppModel.current
    val s = app.settings
    val eq = s.audio?.eq ?: EqState(enabled = false, gains = List(6) { 0.0 }, preset = "Flat", preamp = 0.0)
    SettingsToggleRow(title = "Equalizer", subtitle = "Tune the sound with six bands or a preset.",
                      isOn = eq.enabled, onChange = { s.setEq(enabled = it, gains = eq.gains, commit = true) })
    EqGraph(gains = eq.gains, modifier = Modifier.padding(top = Space.m).padding(horizontal = Space.s).fillMaxWidth().height(240.dp), disabled = !eq.enabled) { gains, commit ->
        s.setEq(enabled = true, gains = gains, commit = commit)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).alpha(if (eq.enabled) 1f else 0.4f), verticalAlignment = Alignment.CenterVertically) {
        Text(if (eq.preamp < 0) String.format(Locale.US, "Pre-gain %.1f dB", eq.preamp) else " ", font = Typo.font(12), color = Palette.subdued)
        Spacer(Modifier.weight(1f))
        Button({ s.setEqPreset("Flat") }, enabled = eq.enabled) { Text("Reset", font = Typo.font(13, Typo.Weight.bold), color = Palette.subdued) }
    }
    SettingsHeader(title = "Presets")
    val current = eq.preset ?: "Custom"
    if (eq.preset == null) {
        SettingsRadioRow(title = "Custom", selected = true) {}
    }
    Column(Modifier.alpha(if (eq.enabled) 1f else 0.5f)) {
        for ((name, _) in EQ.presets) {
            SettingsRadioRow(title = name, selected = eq.enabled && current == name) { s.setEqPreset(name) }
        }
    }
}

/** `.position(x:y:)`: the view's centre at (x, y) of its parent, taking no room. */
private fun Modifier.position(x: Dp, y: Dp): Modifier = layout { m, _ ->
    val p = m.measure(Constraints())
    layout(0, 0) { p.place(x.roundToPx() - p.width / 2, y.roundToPx() - p.height / 2) }
}

/// The response curve (desktop `EqGraph.svelte`): log frequency axis, ±12 dB (with headroom), a
/// accent curve with a soft fill, and a draggable handle per band at its gain.
/// `onChange` is (gains, commit): commit=false while dragging, true on release.
@Composable
fun EqGraph(gains: List<Double>, modifier: Modifier = Modifier, disabled: Boolean = false, onChange: (List<Double>, Boolean) -> Unit) {
    var live by remember { mutableStateOf<List<Double>?>(null) }
    var dragging by remember { mutableStateOf<Int?>(null) }
    val change by rememberUpdatedState(onChange)
    val gainsNow by rememberUpdatedState(gains)
    val disabledNow by rememberUpdatedState(disabled)

    val padX = 26f
    val padTop = 12f
    val labelH = 24f
    val range = EQ.maxDb * 1.25

    val g = live ?: gains
    val density = LocalDensity.current.density
    // SwiftUI's `.opacity` fades each view of the ZStack on its own (the graph, each handle, each
    // label), not the group: the curve shows through a faded handle.
    val fade = if (disabled) 0.4f else 1f
    BoxWithConstraints(modifier.testTag("eq-graph")) {
        // All in points, as the Swift code; the canvas scales by the density.
        val w = maxWidth.value; val h = maxHeight.value
        val plotH = h - padTop - labelH - 8
        val x: (Double) -> Float = { padX + EQ.freqToX(it).toFloat() * (w - 2 * padX) }
        val y: (Double) -> Float = { padTop + ((range - max(-range, min(range, it))) / (2 * range)).toFloat() * plotH }
        Canvas(Modifier.fillMaxSize().pointerInput(w, h) {
            awaitEachGesture {
                val down = awaitFirstDown()
                if (disabledNow) return@awaitEachGesture
                down.consume()
                val startX = down.position.x / density
                val i = EQ.bands.indices.minBy { abs(x(EQ.bands[it].freq) - startX) }
                dragging = i
                Haptics.selection()
                fun moved(py: Float) {
                    val db = range - ((py / density - padTop) / plotH).toDouble() * 2 * range
                    val n = (live ?: gainsNow).toMutableList()
                    val next = EQ.clamp(Math.rint(db * 2) / 2)
                    if (i >= n.size || n[i] == next) return
                    n[i] = next
                    live = n
                    change(n, false)
                }
                moved(down.position.y)
                while (true) {
                    val e = awaitPointerEvent()
                    val c = e.changes.firstOrNull { it.id == down.id } ?: break
                    if (!c.pressed) break
                    c.consume()
                    moved(c.position.y)
                }
                live?.let { change(it, true) }
                dragging = null
                live = null
            }
        }) {
            fun pt(px: Float, py: Float) = Offset(px * density, py * density)
            if (fade < 1f) drawIntoCanvas { it.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = fade }) }
            val gridColor = Color.White.opacity(0.08)
            for (db in listOf(EQ.maxDb, -EQ.maxDb)) drawLine(gridColor, pt(padX, y(db)), pt(w - padX, y(db)), 1 * density)
            for (b in EQ.bands) drawLine(gridColor, pt(x(b.freq), y(range)), pt(x(b.freq), y(-range)), 1 * density)
            drawLine(Color.White.opacity(0.22), pt(padX, y(0.0)), pt(w - padX, y(0.0)), 1 * density)
            val freqs = EQ.logFrequencies(160)
            val curve = Path()
            for ((i, f) in freqs.withIndex()) {
                val p = pt(x(f), y(EQ.responseDb(g, f)))
                if (i == 0) curve.moveTo(p.x, p.y) else curve.lineTo(p.x, p.y)
            }
            val fill = Path().apply {
                addPath(curve)
                pt(x(freqs.last()), y(0.0)).let { lineTo(it.x, it.y) }
                pt(x(freqs[0]), y(0.0)).let { lineTo(it.x, it.y) }
                close()
            }
            drawPath(fill, Brush.verticalGradient(0f to Palette.accent.opacity(0.45), 0.5f to Palette.accent.opacity(0.12), 1f to Palette.accent.opacity(0.45),
                startY = padTop * density, endY = (padTop + plotH) * density))
            drawPath(curve, Palette.accent, style = Stroke(2.5f * density, cap = StrokeCap.Round, join = StrokeJoin.Round))
            if (fade < 1f) drawIntoCanvas { it.restore() }
            for ((i, b) in EQ.bands.withIndex()) {
                val gi = if (i < g.size) g[i] else 0.0
                val c = pt(x(b.freq), y(gi))
                drawCircle(Palette.accent.copy(alpha = (if (dragging == i) 0.35f else 0.2f) * fade), (if (dragging == i) 15f else 12f) * density, c)
                // .shadow(color: .black.opacity(0.4), radius: 2, y: 1)
                drawCircle(Color.Black.copy(alpha = 0.25f * fade), 8f * density, c + Offset(0f, 1f * density))
                drawCircle(Color.White.copy(alpha = fade), 7f * density, c)
            }
        }
        for (b in EQ.bands) {
            Text(EQ.freqLabel(b.freq), Modifier.position(x(b.freq).dp, (h - labelH / 2).dp).alpha(fade), font = Typo.font(11, Typo.Weight.medium), color = Palette.subdued, lineLimit = 1)
        }
    }
}
