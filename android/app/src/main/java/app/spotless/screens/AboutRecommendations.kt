// "About recommendations" (the desktop's ui/src/lib/smart/AboutRecommendations.svelte): how the
// recommendations are made (on this iPhone, from your own listening) and the switches that control
// them. Opened from the Made for you hero (and `encore://about-recommendations`).
package app.spotless.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import app.spotless.app.LocalAppModel
import app.spotless.app.Route
import app.spotless.app.SettingsPage
import app.spotless.components.PressScale
import app.spotless.design.Button
import app.spotless.design.Capsule
import app.spotless.design.ForegroundStyle
import app.spotless.design.LocalDismiss
import app.spotless.design.Palette
import app.spotless.design.PlainButtonStyle
import app.spotless.design.ScrollView
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import androidx.compose.ui.unit.dp

@Composable
fun AboutRecommendationsSheet() {
    val app = LocalAppModel.current
    val dismiss = LocalDismiss.current

    /** Closes the sheet and opens that Settings page on the current tab. */
    fun go(page: SettingsPage) {
        dismiss()
        app.router.nowPlayingOpen = false
        app.router.push(Route.Settings)
        app.router.push(Route.SettingsPage(page))
    }

    val body = Typo.font(15)
    @Composable
    fun control(title: String, text: String, page: SettingsPage) {
        Button({ go(page) }, Modifier.fillMaxWidth(), style = PlainButtonStyle) {
            Text(buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Palette.text)) { append(title) }
                append(": $text")
            }, Modifier.fillMaxWidth(), font = body, color = Palette.subdued)
        }
    }

    ForegroundStyle(Palette.text) {
        // A sheet's content stays inside the bottom safe area on iOS.
        Column(Modifier.testTag("about-recs").fillMaxSize().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("About recommendations", Modifier.padding(top = Space.xl).padding(bottom = Space.l).semantics { heading() }, font = Typo.font(18, Typo.Weight.bold))
            ScrollView(Modifier.fillMaxWidth().weight(1f)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.l)) {
                    Text("Spotless's recommendations help you find music you'll love: your mixes, Weekly Discoveries, New Release Mix, Smart Shuffle, radio and autoplay.", font = body, color = Palette.subdued)
                    Text("They're worked out on this phone, from your own listening: what you play and how often, the songs you like, what you skip, what's in your playlists, the artists you follow, and any listening history you imported from Spotify. That history stays on this phone. Spotless only asks YouTube Music for songs related to a few of the tracks you play, then picks and orders them here. There are no ads and no paid promotion in your recommendations.", font = body, color = Palette.subdued)
                    Text("You're in control", Modifier.padding(top = Space.s).semantics { heading() }, font = Typo.font(16, Typo.Weight.bold), color = Palette.text)
                    control("Private session", "nothing you play counts toward your history or recommendations while it's on.", SettingsPage.privacy)
                    control("Explicit content", "turn it off and explicit songs are left out of your mixes and skipped in playback.", SettingsPage.contentDisplay)
                    control("Clear listening history", "forget every play counted on this phone. Your mixes start over from your likes and playlists.", SettingsPage.privacy)
                }
            }
            Button({ go(SettingsPage.privacy) }, Modifier.padding(vertical = Space.l).testTag("about-recs-settings"), style = PressScale()) {
                Box(Modifier.height(48.dp).background(Color.White, Capsule).padding(horizontal = Space.xxl), contentAlignment = Alignment.Center) {
                    Text("Open Settings", font = Typo.font(16, Typo.Weight.bold), color = Color.Black)
                }
            }
        }
    }
}
