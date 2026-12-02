// Spotless for Android, on the shared Rust core (`RealCoreClient` over UniFFI). `EncoreApp.swift`'s
// views: the root (the app once a core is up, or the core-failed screen), the launch cover and
// the wiring that runs when the first screen is up. The core's start, the launch arguments and
// the diagnostics bundle are in AppContainer.kt.
package app.spotless.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.spotless.R
import app.spotless.components.Icon
import app.spotless.components.PressScale
import app.spotless.design.Button
import app.spotless.design.stroke
import app.spotless.design.Capsule
import app.spotless.design.ForegroundStyle
import app.spotless.design.Palette
import app.spotless.design.ProgressView
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.design.easeOut
import app.spotless.shell.RootView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/// `EncoreApp.body`: the app, or the error screen, under the launch cover.
@Composable
fun EncoreApp(container: AppContainer) {
    Box(Modifier.fillMaxSize()) {
        when (val s = container.boot.state) {
            is CoreBoot.State.Ready -> AppRoot(container, s.app)
            is CoreBoot.State.Failed -> CoreStartFailedView(failure = s.failure) { container.boot.retry() }
        }
        LaunchCover()
    }
}

/// stream: pod-fixes. The launch screen's own picture as the first frame (the window background
/// of `Theme.Spotless`: the launch colour and the mark, centred), faded out once the UI under it
/// is up. The hand-off is then a fade, not a cut to a different picture.
@Composable
private fun LaunchCover() {
    var shown by remember { mutableStateOf(true) }
    val alpha = remember { Animatable(1f) }
    if (!shown) return
    Box(Modifier.fillMaxSize().alpha(alpha.value).background(launchBackground()).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        LaunchMark()
    }
    LaunchedEffect(Unit) {
        delay(150)
        alpha.animateTo(0f, easeOut(0.3))
        shown = false
    }
}

/// The app once a core is up.
@Composable
private fun AppRoot(container: AppContainer, app: AppModel) {
    ProvideApp(app) { RootView() }
    LaunchedEffect(app) { container.started(app) }
    // Device sync polls fast in front and slowly behind; coming back syncs at once.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, app) {
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) container.setForeground(true) else if (e == Lifecycle.Event.ON_STOP) container.setForeground(false)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

// MARK: the error screen

/// What a person sees when the core can't start: one plain sentence, Try again, and a way to send
/// the log (the share sheet with `diagnostics.txt`: the error, the device, the recent log lines).
@Composable
fun CoreStartFailedView(failure: CoreStartFailure, retry: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var retrying by remember { mutableStateOf(false) }
    ForegroundStyle(Palette.text) {
        Column(
            Modifier.fillMaxSize().background(Palette.base).systemBarsPadding().padding(Space.gutter).testTag("core-failed"),
            verticalArrangement = Arrangement.spacedBy(Space.m, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon("info", Modifier.padding(bottom = Space.s), fill = true, size = 56.dp, tint = Palette.subdued)
            Text("Spotless couldn't start", Modifier.testTag("core-failed-title").semantics { heading() }, font = Typo.font(22, Typo.Weight.bold), textAlign = TextAlign.Center)
            Text("Your library couldn't be opened. Try again. If it keeps happening, send the diagnostics so we can fix it.",
                Modifier.padding(horizontal = Space.xl), font = Typo.font(15), color = Palette.subdued, textAlign = TextAlign.Center)
            Button({
                retrying = true
                // A beat so the press reads, then the attempt (on the main thread, like launch).
                scope.launch { delay(150); retry(); retrying = false }
            }, Modifier.padding(top = Space.l).testTag("core-retry"), style = PressScale(), enabled = !retrying) {
                Box(Modifier.height(48.dp).background(Color.White, Capsule).padding(horizontal = 24.dp).widthIn(min = 160.dp), contentAlignment = Alignment.Center) {
                    if (retrying) ProgressView(tint = Color.Black) else Text("Try again", font = Typo.font(16, Typo.Weight.bold), color = Color.Black)
                }
            }
            Button({ shareDiagnostics(context, failure) }, Modifier.testTag("core-diagnostics")) {
                Box(Modifier.height(44.dp).stroke(1.dp, Palette.dim, Capsule).padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                    Text("Send diagnostics", font = Typo.font(15, Typo.Weight.bold), color = Palette.text)
                }
            }
            Button({
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                clipboard?.setPrimaryClip(ClipData.newPlainText("Log path", Diagnostics.logFile?.path ?: ""))
            }, Modifier.testTag("core-copy-log")) {
                Text("Copy log path", font = Typo.font(13, Typo.Weight.semibold), color = Palette.subdued)
            }
        }
    }
}

/// `ShareLink(item: Diagnostics.write(failure), subject:, message:)`: the system share sheet. The
/// file goes as an attachment where a FileProvider is declared, else its text goes in the message.
private fun shareDiagnostics(context: Context, failure: CoreStartFailure) {
    val file = Diagnostics.write(failure)
    val send = Intent(Intent.ACTION_SEND)
        .putExtra(Intent.EXTRA_SUBJECT, "Spotless diagnostics")
    val uri = try { FileProvider.getUriForFile(context, "${context.packageName}.files", file) } catch (_: Throwable) { null }
    if (uri != null) {
        send.setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TEXT, "Spotless couldn't start on my phone.")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } else {
        send.setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Spotless couldn't start on my phone.\n\n" + Diagnostics.report(failure))
    }
    try { context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) {}
}

@Composable
private fun launchBackground(): Color = colorResource(R.color.launch_background)

/// iOS's `LaunchMark2` (120 pt): the accent disc with the Spotless note.
@Composable
private fun LaunchMark() {
    Box(Modifier.size(120.dp).background(Palette.accent, CircleShape)) {
        Image(painterResource(R.drawable.spotless_glyph), contentDescription = null, modifier = Modifier.fillMaxSize())
    }
}
