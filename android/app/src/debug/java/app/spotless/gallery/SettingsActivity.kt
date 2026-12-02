// Debug builds only: the settings group's screens (Settings and its pages, Devices and the linking
// sheet, the YouTube sign-in sheet, the side menu, the sleep timer) over the mock core, one per
// `-e page <name>`, to hold against ios/Encore/EncoreTests/__Snapshots__/{Settings,DeviceSync}SnapshotTests.
//
//   android/scripts/shot.sh out.png -n app.spotlessmusic.android.settings/app.spotless.gallery.SettingsActivity -e page playback
//   pages: settings | account | account-signed-in | content | playback | privacy | quality | storage |
//          datasaver | about | eq | eq-rock | podcasts | recover | side-menu | side-menu-linked | sleep |
//          devices-linked | devices-error | link-intro | link-show | link-show-expired | link-show-tries |
//          link-enter | link-linked | link-scan | error-wrong | error-expired | error-unreachable |
//          error-network | welcome | hint | signin
package app.spotless.gallery

import android.graphics.Color as PlatformColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.spotless.app.AppEnvironment
import app.spotless.app.AppModel
import app.spotless.app.ProvideApp
import app.spotless.app.SettingsPage
import app.spotless.app.SheetSubject
import app.spotless.components.Marquee
import app.spotless.components.ShareSheet
import app.spotless.core.FixtureSource
import app.spotless.core.MockCoreClient
import app.spotless.design.Alert
import app.spotless.design.ArtworkCache
import app.spotless.design.ButtonRole
import app.spotless.design.Detent
import app.spotless.design.DialogButton
import app.spotless.design.FullScreenCover
import app.spotless.design.LocalOverlayBackdrop
import app.spotless.design.Material
import app.spotless.design.Palette
import app.spotless.design.PresentationBackground
import app.spotless.design.PresentationCornerRadius
import app.spotless.design.PresentationDetents
import app.spotless.design.PresentationDragIndicator
import app.spotless.design.Radius
import app.spotless.design.Sheet
import app.spotless.design.Space
import app.spotless.design.SpotlessTheme
import app.spotless.design.material
import app.spotless.screens.DeviceLinkHint
import app.spotless.screens.DeviceLinkWelcome
import app.spotless.screens.LinkDeviceSheet
import app.spotless.screens.SettingsPageView
import app.spotless.screens.SettingsView
import app.spotless.screens.SideMenu
import app.spotless.screens.SleepTimerSheet
import app.spotless.screens.WebSession
import app.spotless.screens.linkCodeAutoFocus
import kotlinx.coroutines.delay
import java.net.HttpCookie

class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(PlatformColor.TRANSPARENT), SystemBarStyle.dark(PlatformColor.TRANSPARENT))
        super.onCreate(savedInstanceState)
        // Deterministic covers and titles at rest, no keyboard, as in the iOS snapshot tests.
        ArtworkCache.stubbed = true
        Marquee.atRest = true
        linkCodeAutoFocus = intent.getStringExtra("keyboard") == "1"
        ShareSheet.attach(this)
        AppEnvironment.context = applicationContext
        WebSession.install()
        val page = intent.getStringExtra("page") ?: "settings"
        val mock = MockCoreClient(FixtureSource.assets(this))
        val app = AppModel(mock)
        setContent {
            SpotlessTheme {
                ProvideApp(app) {
                    var ready by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) {
                        app.start()
                        app.toast = null
                        val d = app.devices
                        fun link(s: String) = app.router.handle("spotless://$s", app)
                        when (page) {
                            "account-signed-in" -> app.account.complete(with = listOf(HttpCookie("SAPISID", "s").apply { domain = ".youtube.com"; path = "/" }))
                            "eq-rock" -> { app.settings.refresh(); app.settings.setEqPreset("Rock"); delay(200) }
                            "devices-linked", "side-menu-linked", "link-linked" -> { mock.mockSyncLink(lastSyncAgo = if (page == "devices-linked") 120.0 else 5.0); d.refresh() }
                            "devices-error" -> { mock.mockSyncLink(pending = 12, error = "relay: timeout", lastSyncAgo = 600.0); d.refresh() }
                        }
                        when (page) {
                            "side-menu", "side-menu-linked" -> app.router.sideMenuOpen = true
                            "sleep" -> app.sheet = SheetSubject.SleepTimer
                            "link-intro" -> link("link-device")
                            "link-show" -> { link("link-device?step=show"); delay(200); d.nowOverride = (d.shown?.expiresAt ?: 0.0) - 299 }
                            "link-show-expired" -> link("link-device?step=show&end=expired")
                            "link-show-tries" -> link("link-device?step=show&end=tries")
                            "link-enter" -> link("link-device?step=enter&code=482")
                            "link-scan" -> link("link-device?step=scan")
                            "link-linked" -> link("link-device?step=success")
                            "error-wrong" -> link("link-device?step=enter&error=wrong_code:2")
                            "error-expired" -> link("link-device?step=enter&error=not_pairing")
                            "error-unreachable" -> link("link-device?step=enter&code=482913&error=no_host")
                            "error-network" -> link("link-device?step=enter&code=482913&error=local_network")
                            "welcome" -> d.welcomeOpen = true
                            "hint" -> d.forceHint = true
                            "signin" -> app.account.signInOpen = true
                        }
                        ready = true
                    }
                    Box(Modifier.fillMaxSize().background(Palette.base)) {
                        if (ready) {
                            val sub = SettingsPage.entries.firstOrNull { it.rawValue == page.removeSuffix("-signed-in").removeSuffix("-rock") }
                            when {
                                page == "signin" -> SettingsPageView(SettingsPage.account)
                                page == "hint" -> Box(Modifier.statusBarsPadding().padding(Space.gutter)) { if (app.devices.showsHint) DeviceLinkHint() }
                                sub != null -> SettingsPageView(sub)
                                else -> SettingsView()
                            }
                            // What Shell/RootView puts around the screens.
                            SideMenu()
                            Sheet(item = app.sheet, onDismiss = { app.sheet = null }) { s ->
                                PresentationDragIndicator(true)
                                PresentationBackground { SheetGlass() }
                                PresentationCornerRadius(Radius.glassSheet)
                                if (s == SheetSubject.SleepTimer) { PresentationDetents(Detent.height(470.dp)); SleepTimerSheet() }
                            }
                            Sheet(isPresented = app.devices.sheetOpen, onDismiss = { app.devices.closed() }) {
                                PresentationDetents(Detent.large)
                                PresentationDragIndicator(true)
                                PresentationBackground { SheetGlass() }
                                PresentationCornerRadius(Radius.glassSheet)
                                LinkDeviceSheet()
                            }
                            FullScreenCover(isPresented = app.devices.welcomeOpen, onDismiss = { app.devices.welcomeOpen = false }) { DeviceLinkWelcome() }
                            val c = app.confirm
                            var last by remember { mutableStateOf(c) }
                            if (c != null) last = c
                            Alert(last?.title ?: "", isPresented = c != null, onDismiss = { app.confirm = null }, message = last?.message,
                                buttons = listOf(DialogButton("Cancel", ButtonRole.cancel), DialogButton(last?.action ?: "", ButtonRole.destructive) { last?.run?.invoke() }))
                        }
                    }
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun SheetGlass() {
    Box(Modifier.fillMaxSize().material(LocalOverlayBackdrop.current, Material.ultraThin).background(Color(0xFF1C1C1C).copy(alpha = 0.78f)))
}
