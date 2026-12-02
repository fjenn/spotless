// The update notice (desktop: `ui/src/routes/+layout.svelte`, the floating box above the player):
// "Version {version} is available." with Install / Later, "Installing…" while it runs. iOS has
// none (TestFlight / AltStore update it); a sideloaded APK updates itself (app/Updater.kt).
package app.spotless.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.spotless.app.AppUpdate
import app.spotless.app.AppUpdater
import app.spotless.components.PressScale
import app.spotless.design.Button
import app.spotless.design.Capsule
import app.spotless.design.Palette
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.design.opacity
import app.spotless.design.shadow

@Composable
fun UpdateBanner(update: AppUpdate, modifier: Modifier = Modifier) {
    val updater = AppUpdater.shared
    Row(
        modifier
            .padding(horizontal = Space.s)
            .shadow(Color.Black.opacity(0.35), radius = 12.dp, y = 4.dp, shape = RoundedRectangle(Radius.l))
            .background(Palette.menu, RoundedRectangle(Radius.l))
            .fillMaxWidth().heightIn(min = 56.dp)
            .padding(horizontal = Space.l, vertical = Space.s)
            .testTag("update-banner"),
        horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(updater.message(update), Modifier.weight(1f), font = Typo.font(14), color = Color.White, lineLimit = 2)
        Button({ updater.install() }, Modifier.testTag("update-install"), style = PressScale(), enabled = !updater.installing) {
            Box(Modifier.height(32.dp).background(Color.White, Capsule).padding(horizontal = Space.l), contentAlignment = Alignment.Center) {
                Text(if (updater.installing) "Installing…" else "Install", font = Typo.font(13, Typo.Weight.bold), color = Color.Black, lineLimit = 1)
            }
        }
        if (!updater.installing) {
            Button({ updater.dismiss() }, Modifier.testTag("update-later")) {
                Box(Modifier.height(32.dp), contentAlignment = Alignment.Center) {
                    Text("Later", font = Typo.font(14), color = Palette.subdued, lineLimit = 1)
                }
            }
        }
    }
}
