// Settings and privacy (Spotify iOS 2025/26 layout): the avatar side menu, the settings list, the
// shared row components the pages use, and the sleep timer sheet (Now Playing ⋯ / queue Timer).
package app.spotless.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.spotless.app.AppModel
import app.spotless.app.LocalAppModel
import app.spotless.app.Route
import app.spotless.app.SettingsPage
import app.spotless.components.Icon
import app.spotless.core.DeviceSyncText
import app.spotless.core.nowSecs
import app.spotless.design.Button
import app.spotless.design.stroke
import app.spotless.design.ButtonStyle
import app.spotless.design.Divider
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.LocalDismiss
import app.spotless.design.Motion
import app.spotless.design.Palette
import app.spotless.design.ScrollView
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Toggle
import app.spotless.design.Typo
import app.spotless.design.onTapGesture
import app.spotless.shell.chromeInset
import app.spotless.shell.timecode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

// MARK: scaffold + rows

/// A pushed settings page: back chevron, centred 16/700 title, scrolling content on #121212.
@Composable
fun SettingsScaffold(title: String, content: @Composable ColumnScope.() -> Unit) {
    val dismiss = LocalDismiss.current
    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxSize().background(Palette.base).statusBarsPadding()) {
            Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
                Text(title, Modifier.padding(horizontal = 56.dp), font = Typo.font(16, Typo.Weight.bold), lineLimit = 1)
                Row(Modifier.fillMaxWidth().padding(horizontal = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                    Button({ dismiss() }, Modifier.semantics { contentDescription = "Back" }.testTag("back")) {
                        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("caret-left", size = 22.dp) }
                    }
                    Spacer(Modifier.weight(1f))
                }
            }
            ScrollView(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(bottom = Space.xl).chromeInset(), horizontalAlignment = Alignment.Start) { content() }
            }
        }
    }
}

/// Bold section header inside a page ("Audio quality", "Downloads").
@Composable
fun SettingsHeader(title: String) {
    Text(title, Modifier.padding(horizontal = Space.gutter).padding(top = Space.xl).padding(bottom = Space.s).semantics { heading() },
        font = Typo.font(18, Typo.Weight.bold))
}

/// A short subdued explainer paragraph under a header or a row.
@Composable
fun SettingsNote(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(horizontal = Space.gutter).padding(vertical = Space.xs), font = Typo.font(13), color = Palette.subdued)
}

@Composable
private fun rowText(title: String, subtitle: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.Start) {
        Text(title, font = Typo.font(16), color = Palette.text)
        if (!subtitle.isNullOrEmpty()) {
            Text(subtitle, font = Typo.font(13), color = Palette.subdued)
        }
    }
}

/// `isOn: $binding` → `isOn` plus `onChange`; `.disabled(b)` → `enabled = !b`.
@Composable
fun SettingsToggleRow(title: String, subtitle: String? = null, isOn: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Toggle(isOn, onChange, Modifier.padding(horizontal = Space.gutter).heightIn(min = 60.dp).testTag("toggle-$title"), tint = Palette.accent, enabled = enabled) {
        // SwiftUI keeps 8 pt between the label and the switch.
        Box(Modifier.padding(end = Space.s)) { rowText(title, subtitle) }
    }
}

/// Navigation row: optional icon, title, subtitle, caret.
@Composable
fun SettingsNavRow(icon: String? = null, title: String, subtitle: String? = null, value: String? = null, action: () -> Unit) {
    Button(action, Modifier.testTag("settings-row-$title"), style = SettingsPressStyle) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).heightIn(min = if (icon == null) 56.dp else 64.dp),
            horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Icon(icon, size = 24.dp, tint = Palette.subdued)
            Box(Modifier.weight(1f)) { rowText(title, subtitle) }
            Spacer(Modifier.width(Space.s))
            if (value != null) Text(value, font = Typo.font(14), color = Palette.subdued)
            Icon("caret-right", size = 16.dp, tint = Palette.dim)
        }
    }
}

/// One choice in a Spotify radio list (empty ring / accent check).
@Composable
fun SettingsRadioRow(title: String, subtitle: String? = null, selected: Boolean, modifier: Modifier = Modifier, action: () -> Unit) {
    Button({ action() }, modifier.semantics { this.selected = selected }, style = SettingsPressStyle) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).heightIn(min = 56.dp),
            horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { rowText(title, subtitle) }
            Spacer(Modifier.width(Space.s))
            Box(contentAlignment = Alignment.Center) {
                if (selected) {
                    Box(Modifier.size(22.dp).background(Palette.accent, CircleShape), contentAlignment = Alignment.Center) {
                        Icon("check", size = 13.dp, tint = Color.Black)
                    }
                } else {
                    Box(Modifier.size(22.dp).stroke(1.5.dp, Palette.dim, CircleShape))
                }
            }
        }
    }
}

object SettingsPressStyle : ButtonStyle {
    @Composable override fun body(isPressed: Boolean): Modifier = Modifier.background(if (isPressed) Palette.tinted else Color.Transparent)
}

// `SettingsStore.binding(key, default:)`: Compose has no bindings; the rows take
// `isOn = s.bool(key, default)` and `onChange = { s.set(key, it) }`.

// MARK: settings list

private val settingsRows: List<Triple<SettingsPage, String, String>> = listOf(
    Triple(SettingsPage.account, "user-circle", "YouTube account • Import • Export library"),
    Triple(SettingsPage.contentDisplay, "device-mobile", "Explicit content • Unplayable songs"),
    Triple(SettingsPage.playback, "play-circle", "Crossfade • Autoplay • Equalizer"),
    Triple(SettingsPage.podcasts, "microphone", "Skip sponsors • Ad-free episodes • OPML"),
    Triple(SettingsPage.privacy, "lock", "Private session • Listening history"),
    Triple(SettingsPage.dataSaver, "cell-signal-full", "Data Saver • Offline mode"),
    Triple(SettingsPage.audioQuality, "waveform", "Wi-Fi • Cellular • Downloads"),
    Triple(SettingsPage.storage, "hard-drives", "Downloads • Cache"),
    Triple(SettingsPage.recoverPlaylists, "arrow-counter-clockwise", "Restore playlists you deleted"),
    Triple(SettingsPage.about, "info", "Version • Credits • Licenses"),
)

@Composable
fun SettingsView() {
    val app = LocalAppModel.current
    SettingsScaffold(title = "Settings and privacy") {
        // First, so linking a Mac is easy to find (Screens/Devices.kt).
        DevicesSection()
        Button({ app.router.push(Route.SettingsPage(SettingsPage.account)) }, Modifier.padding(bottom = Space.s), style = SettingsPressStyle) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(vertical = Space.m),
                horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                ProfileAvatar(size = 56.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.Start) {
                    Text(app.localUser, font = Typo.font(18, Typo.Weight.bold))
                    Text(profileSubtitle(app), font = Typo.font(13), color = Palette.subdued)
                }
                // `Spacer()`: 8 pt at least, after the HStack's spacing.
                Spacer(Modifier.width(8.dp))
                Icon("caret-right", size = 16.dp, tint = Palette.dim)
            }
        }
        for ((page, icon, sub) in settingsRows) {
            SettingsNavRow(icon = icon, title = page.title, subtitle = sub) { app.router.push(Route.SettingsPage(page)) }
        }
    }
    LaunchedEffect(Unit) { app.settings.refresh(); app.devices.refresh() }
}

/// Under your name: the YouTube handle when signed in, else that the profile is local.
fun profileSubtitle(app: AppModel): String {
    if (!app.account.signedIn) return "Local profile"
    val a = app.account.account
    return a.handle ?: a.email ?: "YouTube account"
}

// MARK: avatar side menu

/// Spotify's left drawer from the avatar: profile, What's new (with the New dot), Settings and privacy.
@Composable
fun SideMenu() {
    val app = LocalAppModel.current
    val scope = rememberCoroutineScope()
    val dx = remember { Animatable(0f) }
    var drag by remember { mutableStateOf(0f) }

    val open = app.router.sideMenuOpen
    val shown by animateFloatAsState(if (open) 1f else 0f, Motion.spring(), label = "sideMenu")
    fun close() { app.router.sideMenuOpen = false } // `shown` animates it (Motion.spring)
    fun go(r: Route) {
        app.router.push(r)
        close()
    }
    // Closed and at rest: nothing to draw, nothing to hit (`.allowsHitTesting(open)`, `.accessibilityHidden(!open)`).
    if (!open && shown == 0f) return
    BackHandler(enabled = open) { close() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = min(maxWidth.value * 0.85f, 340f)
        val wPx = w * androidx.compose.ui.platform.LocalDensity.current.density
        val x = min(0f, dx.value)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = (0.6f * (1 + x / wPx) * shown).coerceIn(0f, 1f)))
            .then(if (open) Modifier.onTapGesture { close() } else Modifier))
        Box(
            Modifier.width(w.dp).fillMaxHeight()
                .offset { androidx.compose.ui.unit.IntOffset(((1 - shown) * (-wPx - 20 * density) + shown * x).toInt(), 0) }
                .background(Palette.highlight)
                .draggable(rememberDraggableState { d ->
                    drag += d
                    scope.launch { dx.snapTo(min(0f, drag)) }
                }, Orientation.Horizontal, enabled = open,
                    onDragStarted = { drag = 0f },
                    onDragStopped = { v ->
                        // SwiftUI's predictedEndTranslation: where the drag would coast to.
                        if (drag < -wPx * 0.3f || drag + v * 0.25f < -wPx * 0.6f) close()
                        dx.animateTo(0f, Motion.spring())
                    })
                .statusBarsPadding().testTag("side-menu"),
            contentAlignment = Alignment.TopStart,
        ) {
            ForegroundStyle(Palette.text) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(top = Space.l).padding(bottom = Space.l),
                        horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                        ProfileAvatar(size = 48.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.Start) {
                            Text(app.localUser, font = Typo.font(18, Typo.Weight.bold))
                            Text(profileSubtitle(app), font = Typo.font(13), color = Palette.subdued)
                        }
                    }
                    Divider()
                    menuRow("lightning", "What's new", dot = app.settings.whatsNewCount > 0) { go(Route.WhatsNew) }
                    menuRow("clock-counter-clockwise", "Recents", dot = false) { go(Route.History) }
                    menuRow("chart-bar", "Listening stats", dot = false) { go(Route.Stats) }
                    menuRow("gear", "Settings and privacy", dot = false) { go(Route.Settings) }
                    // Device sync: link a Mac, or (linked) its status at the top of Settings.
                    menuRow("devices", DeviceSyncText.menuTitle(paired = app.devices.paired), dot = false, modifier = Modifier.testTag("side-menu-devices")) {
                        if (app.devices.paired) go(Route.Settings) else { close(); app.devices.open() }
                    }
                }
            }
        }
    }
}

@Composable
private fun menuRow(icon: String, title: String, dot: Boolean, modifier: Modifier = Modifier, action: () -> Unit) {
    Button(action, modifier, style = SettingsPressStyle) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).height(56.dp),
            horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, size = 24.dp)
            Text(title, font = Typo.font(16, Typo.Weight.medium))
            if (dot) Box(Modifier.size(8.dp).background(Palette.announcement, CircleShape).semantics { contentDescription = "New" })
            Spacer(Modifier.weight(1f))
        }
    }
}

// MARK: sleep timer

private val sleepOptions: List<Pair<String, Int?>> = listOf("5 minutes" to 5, "10 minutes" to 10, "15 minutes" to 15, "30 minutes" to 30,
                                                            "45 minutes" to 45, "1 hour" to 60, "End of track" to null)

/// Spotify's sleep timer list. When a timer runs, a live countdown header and "Turn off timer".
@Composable
fun SleepTimerSheet() {
    val app = LocalAppModel.current
    val dismiss = LocalDismiss.current
    val sleep = app.settings.sleep

    @Composable
    fun row(title: String, action: () -> Unit) {
        Button({
            Haptics.selection()
            dismiss()
            action()
        }, style = SettingsPressStyle) {
            Text(title, Modifier.fillMaxWidth().wrapContentWidth(Alignment.Start).padding(horizontal = Space.gutter).height(52.dp).wrapContentHeight(Alignment.CenterVertically),
                font = Typo.sheetItem)
        }
    }

    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxWidth().testTag("sleep-timer"), horizontalAlignment = Alignment.Start) {
            Box(Modifier.fillMaxWidth().padding(top = Space.xl).padding(bottom = Space.m), contentAlignment = Alignment.Center) {
                val mode = sleep.mode
                if (mode != null) {
                    // TimelineView(.periodic(from: .now, by: 1))
                    var now by remember { mutableStateOf(nowSecs()) }
                    LaunchedEffect(Unit) { while (true) { delay(1000); now = nowSecs() } }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.Start) {
                        Text("Sleep timer", font = Typo.font(16, Typo.Weight.bold))
                        Text(if (mode.kind == "endOfTrack") "Stops at the end of this track"
                             else "${timecode(max(0.0, (mode.endsAt ?: 0.0) - now))} left",
                            font = Typo.font(14).monospacedDigit(), color = Palette.accentText)
                    }
                } else {
                    Text("Sleep timer", font = Typo.font(16, Typo.Weight.bold))
                }
            }
            Divider()
            ScrollView(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(vertical = Space.xs), horizontalAlignment = Alignment.Start) {
                    if (sleep.mode != null) {
                        row("Turn off timer") { app.settings.cancelSleep(); app.showToast("Sleep timer is off") }
                    }
                    for ((title, minutes) in sleepOptions) {
                        row(title) {
                            app.settings.setSleep(minutes = minutes, endOfTrack = minutes == null)
                            app.showToast(if (minutes == null) "Sleep timer set: end of track" else "Sleep timer set: $title")
                        }
                    }
                }
            }
        }
    }
}
