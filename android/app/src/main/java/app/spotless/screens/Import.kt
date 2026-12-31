// Spotify import onboarding: the optional first-run step (desktop `settings/Welcome.svelte`).
// Stream onboard redesigned it to Spotify sign-up calm: one idea per screen, one big primary
// button, short plain copy (docs/streams/onboard.md).
//
//   welcome  "Bring your music from Spotify?"
//            [Paste your Spotify profile link] all your public playlists
//            [Use your Spotify data file] also private playlists and Liked Songs      Not now
//   link     "Paste your profile link" (or any playlist or album link): one field + Continue;
//            "Show me how" opens a 4-step sheet on copying the profile link in Spotify
//   export   3 numbered steps + Choose file
//   preview  what to bring (a single list skips the checklist)
//   progress one ring                                review  "N songs matched ✓" [Looks good]
//   check    the uncertain / not found rows (and, on request, the matched ones)
//   done     a short summary + Go to Your Library
//
// Reopened from Settings or `encore://import`.
package app.spotless.screens

import androidx.compose.ui.text.input.KeyboardCapitalization
import app.spotless.design.SubmitLabel
import app.spotless.design.stroke
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.spotless.app.AppEnvironment
import app.spotless.app.AppHooks
import app.spotless.app.AppModel
import app.spotless.app.ConfirmRequest
import app.spotless.app.CoreActions
import app.spotless.app.FriendlyError
import app.spotless.app.LocalAppModel
import app.spotless.app.Tab
import app.spotless.app.errorLog
import app.spotless.app.friendlyError
import app.spotless.app.importCancel
import app.spotless.components.Icon
import app.spotless.components.LikedCover
import app.spotless.components.PressScale
import app.spotless.core.ImportListPreview
import app.spotless.core.ImportPreview
import app.spotless.core.ImportResult
import app.spotless.core.ImportRow
import app.spotless.core.ImportSnapshot
import app.spotless.core.formatted
import app.spotless.design.ArtImage
import app.spotless.design.Button
import app.spotless.design.ButtonRole
import app.spotless.design.Capsule
import app.spotless.design.Color
import app.spotless.design.ConfirmationDialog
import app.spotless.design.Detent
import app.spotless.design.DialogButton
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.Metrics
import app.spotless.design.Motion
import app.spotless.design.Palette
import app.spotless.design.PresentationBackground
import app.spotless.design.PresentationDetents
import app.spotless.design.PresentationDragIndicator
import app.spotless.design.ProgressView
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.ScrollView
import app.spotless.design.Sheet
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.TextField
import app.spotless.design.Typo
import app.spotless.design.easeOut
import app.spotless.design.onTapGesture
import app.spotless.design.opacity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class ImportFlow {
    companion object {
        val shared = ImportFlow()

        /// `AppHooks.importFlowHandle` (Router's `encore://import`, Links' file and Spotify links):
        /// `ImportFlow.shared.handle(params, app:)`. Call once at launch, before any link is handled.
        fun install() {
            AppHooks.importFlowHandle = { params, app -> shared.handle(params, app) }
            AppHooks.importFlowFollow = { snapshot, app -> shared.follow(snapshot, app) }
        }

        /// A list's name as the import shows it (the desktop's `listName`).
        fun listName(l: ImportSnapshot.L): String =
            if (l.kind == "liked") "Liked Songs" else if (l.kind == "history") "Listening history" else l.name
    }

    enum class Step { welcome, link, export, preview, progress, review, check, done }
    enum class Stage { matching, ready, creating }

    var step by mutableStateOf(Step.welcome)
    var link by mutableStateOf("")
    var preview by mutableStateOf<ImportPreview?>(null)
    var picked by mutableStateOf<Set<Int>>(emptySet())
    var snapshot by mutableStateOf<ImportSnapshot?>(null)
    /// Where an import that isn't over is, for the bar above the mini player (`ImportBanner`). Apart
    /// from `snapshot`, which changes four times a second: every page's bottom inset reads this.
    val stage: Stage? by derivedStateOf {
        when (snapshot?.phase) {
            "matching" -> Stage.matching
            "review" -> Stage.ready
            "creating" -> Stage.creating
            else -> null
        }
    }
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
    /// `import_create` sent for this job.
    var creating by mutableStateOf(false)
    /// Tests freeze the progress step by turning polling off.
    var live by mutableStateOf(true)
    // Review (streams ios-import-review, onboard): the rows loaded per tier, the calls made in this
    // sitting (`true` kept, `false` left out) and the row whose candidates are open.
    var tiers by mutableStateOf<Map<String, List<ImportRow>>>(emptyMap())
    var rowsLoading by mutableStateOf(false)
    var settled by mutableStateOf<Map<String, Boolean>>(emptyMap())
    var choosing by mutableStateOf<ImportRow?>(null)
    /// Review options (the desktop's): the single playlist's name, and signed in, YouTube Music
    /// rather than this phone.
    var name by mutableStateOf("")
    var onAccount by mutableStateOf(false)
    /// `encore://import?…&step=done`: skip the review and create with the best picks.
    var autoCreate by mutableStateOf(false)
    /// The link step's "Show me how" sheet (how to copy your profile link in Spotify).
    var guide by mutableStateOf(false)
    /// `encore://import?…&step=check`: open the check list once matching is done (screenshots, tests).
    var autoCheck by mutableStateOf(false)
    /// `import_cancel` in flight (the Cancel button shows a spinner and can't be pressed twice).
    var cancelling by mutableStateOf(false)
    private var polling = false
    /// The phase the last `import-progress` event gave.
    private var lastPhase: String? = null

    /// Uncertain first, then not found, then (once asked for) the matched ones.
    val rows: List<ImportRow> get() = listOf("check", "missing", "matched").flatMap { tiers[it] ?: emptyList() }

    fun reset() {
        step = Step.welcome; live = true; link = ""; preview = null; picked = emptySet(); snapshot = null; error = null; busy = false; creating = false
        tiers = emptyMap(); rowsLoading = false; settled = emptyMap(); choosing = null; autoCreate = false; autoCheck = false; cancelling = false
        guide = false; lastPhase = null
    }

    /// `reset`, but an import that isn't over keeps its bar.
    fun restart() {
        val s = if (stage != null) snapshot else null
        reset()
        snapshot = s
    }

    /// How far the matching (or the writing) is, 0...1.
    val fraction: Double
        get() {
            val s = snapshot ?: return 0.0
            if ((creating || s.phase == "creating") && s.step.size == 2 && s.step[1] > 0) return s.step[0].toDouble() / s.step[1].toDouble()
            return if (s.total > 0) s.done.toDouble() / s.total.toDouble() else 0.0
        }

    /// The step change fades (`withAnimation(live ? Motion.spring : nil)`): `ImportOnboarding`
    /// reads `live` for the transition.
    fun go(s: Step) {
        error = null
        step = s
    }

    /// Where the back arrow goes.
    val back: Step?
        get() = when (step) {
            Step.link, Step.export -> Step.welcome
            Step.preview -> Step.welcome
            Step.check -> Step.review
            else -> null
        }

    suspend fun read(app: AppModel) {
        val links = link.split(' ', '\n', ',').filter { it.isNotEmpty() }
        if (links.isEmpty()) return
        busy = true; error = null
        try {
            var merged: ImportPreview? = null
            for (l in links) {
                val p = app.core.importRead(link = l)
                val m = merged
                merged = if (m != null) m.copy(lists = m.lists + p.lists, profile = m.profile ?: p.profile) else p
            }
            show(merged)
        } catch (e: CancellationException) {
            throw e
        } catch (error: Throwable) {
            errorLog.error("import read: ${FriendlyError.raw(error)}")
            this.error = if (FriendlyError.isUnreachable(FriendlyError.raw(error))) FriendlyError.words.unreachable
                else "That link didn't work. In Spotify, use Share › Copy link."
        } finally {
            busy = false
        }
    }

    /// `url`: a file path, or the picker's `content://` uri (the core client copies it somewhere
    /// it can read; iOS: the security-scoped resource).
    suspend fun readFile(url: String, app: AppModel) {
        busy = true; error = null
        try {
            show(app.core.importReadFile(url = url))
        } catch (e: CancellationException) {
            throw e
        } catch (error: Throwable) {
            errorLog.error("import file: ${FriendlyError.raw(error)}")
            this.error = "That file couldn't be read. Choose my_spotify_data.zip from Spotify's email."
        } finally {
            busy = false
        }
    }

    private fun show(p: ImportPreview?) {
        if (p == null) return
        preview = p
        picked = p.lists.indices.toSet()
        go(Step.preview)
    }

    suspend fun start(app: AppModel) {
        try {
            snapshot = app.core.importStart(lists = picked.sorted())
            go(Step.progress)
        } catch (e: CancellationException) {
            throw e
        } catch (error: Throwable) {
            this.error = friendlyError(error, "The import couldn't start")
        }
    }

    /// Stops the import (`import_cancel`): the matches found so far stay remembered, and the done
    /// step says it stopped. A refusal stays on the progress step with the reason.
    suspend fun cancel(app: AppModel): Boolean {
        if (cancelling) return false
        cancelling = true
        try {
            val actions = CoreActions(core = app.core)
            val e = actions.attempt("importCancel") { app.core.importCancel() }
            if (e != null) {
                error = friendlyError(e, "Couldn't stop the import")
                return false
            }
            snapshot = snapshot?.copy(phase = "cancelled")
            go(Step.done)
            return true
        } finally {
            cancelling = false
        }
    }

    /// Polls the job while the progress step shows (`import-progress` events arrive too).
    suspend fun poll(app: AppModel) {
        // One loop at a time: the progress view's task and `create` both start it.
        if (polling) return
        polling = true
        try {
            while (live && step == Step.progress && currentCoroutineContext().isActive) {
                val s = try { app.core.importStatus() } catch (e: CancellationException) { throw e } catch (_: Throwable) { null }
                if (s != null && live && step == Step.progress) {
                    snapshot = s
                    // Matching finished: the review step, where picks can change before anything is
                    // written (`create`). Links asking for `step=done` take the best picks straight away.
                    if (s.phase == "review" && !creating) {
                        if (autoCreate) { create(app); continue }
                        openReview(app)
                        if (autoCheck) openCheck(app)
                        return
                    }
                    if (s.phase in listOf("done", "failed", "cancelled")) { go(Step.done); return }
                }
                delay(300)
            }
        } finally {
            polling = false
        }
    }

    /// `import-progress`: keeps the bar going while this screen is closed, and says once when the
    /// import needs you or is over.
    fun follow(s: ImportSnapshot, app: AppModel) {
        if (!live) return
        val changed = s.phase != lastPhase
        lastPhase = s.phase
        snapshot = s
        if (!changed || app.importOpen) return
        // Over while closed: Open shows how it ended, every other way in starts afresh.
        if (stage == null) { reset(); snapshot = s; lastPhase = s.phase }
        val open: () -> Unit = { app.scope.launch { resume(app) } }
        when (s.phase) {
            "review" -> app.showToast("Your Spotify import is ready.", action = "Open", run = open)
            "done" -> app.showToast("Your Spotify playlists are in your library.", action = "Open", run = open)
            "failed" -> {
                Haptics.error()
                app.showToast("The Spotify import stopped. Songs found so far are remembered.", action = "Open", run = open)
            }
        }
    }

    /// Opens the screen on the step the import is at (the bar, the messages above).
    suspend fun resume(app: AppModel) {
        when (snapshot?.phase) {
            "matching", "creating" -> step = Step.progress
            "review" -> if (step != Step.review && step != Step.check) openReview(app)
            "done", "failed" -> step = Step.done
        }
        app.importOpen = true
    }

    /// `encore://import?step=link|export|preview|progress|review|done&link=…` (screenshots, tests).
    fun handle(params: Map<String, String>, app: AppModel) {
        restart()
        // encore://import?file=<path>[&step=progress|review|check|done]: the Files-picker path with a known
        // file (emulator end-to-end with a synthetic export; also "Open in Spotless" from Files).
        val f = params["file"]
        if (f != null) {
            val start = (params["step"] ?: "") in listOf("progress", "review", "check", "done")
            autoCreate = params["step"] == "done"
            autoCheck = params["step"] == "check"
            app.scope.launch {
                // A bare name is in the app's files directory (iOS: Documents).
                val url = if (f.contains("://") || f.startsWith("/")) f.removePrefix("file://")
                    else File(AppEnvironment.context?.filesDir, f).path
                readFile(url, app)
                if (start) this@ImportFlow.start(app)
            }
            return
        }
        params["link"]?.let { link = it }
        when (val target = params["step"]) {
            "link" -> step = Step.link
            "export" -> step = Step.export
            "preview", "progress", "review", "done" -> {
                autoCreate = target == "done"
                app.scope.launch {
                    if (link.isEmpty()) link = "https://open.spotify.com/user/alex"
                    read(app)
                    if (target != "preview") start(app)
                }
            }
            else -> {}
        }
    }
}

// MARK: shared pieces

/// The one big accent button at the foot of a step.
@Composable
fun OnboardPrimaryButton(title: String, modifier: Modifier = Modifier, detail: String? = null, busy: Boolean = false, enabled: Boolean = true, action: () -> Unit) {
    Button(action, modifier, style = PressScale(), enabled = enabled && !busy) {
        Row(
            Modifier.fillMaxWidth().height(if (detail == null) 52.dp else 60.dp)
                .background(if (enabled) Palette.accent else Palette.accent.opacity(0.4), Capsule),
            horizontalArrangement = Arrangement.spacedBy(Space.s, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (busy) ProgressView(tint = Color.Black)
            Column(verticalArrangement = Arrangement.spacedBy(1.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, font = Typo.font(16, Typo.Weight.bold), color = Color.Black)
                if (detail != null) Text(detail, font = Typo.font(13), color = Color.Black.opacity(0.7))
            }
        }
    }
}

/// The outlined second choice (Spotify's "Continue with…" buttons).
@Composable
fun OnboardSecondaryButton(title: String, modifier: Modifier = Modifier, detail: String? = null, action: () -> Unit) {
    Button(action, modifier, style = PressScale()) {
        Column(
            Modifier.fillMaxWidth().height(if (detail == null) 52.dp else 60.dp).stroke(1.dp, Palette.dim, Capsule),
            verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, font = Typo.font(16, Typo.Weight.bold), color = Palette.text)
            if (detail != null) Text(detail, font = Typo.font(13), color = Palette.subdued)
        }
    }
}

/// A quiet text button ("Not now", "Check 5 uncertain ones").
@Composable
fun OnboardTextButton(title: String, modifier: Modifier = Modifier, enabled: Boolean = true, action: () -> Unit) {
    Button(action, modifier, style = PressScale(), enabled = enabled) {
        Box(Modifier.fillMaxWidth().height(44.dp), contentAlignment = Alignment.Center) {
            Text(title, font = Typo.font(15, Typo.Weight.bold), color = Palette.subdued)
        }
    }
}

/// A step's big title and its one line underneath.
/// (In the rows below, a text column that ends a spaced `HStack` before `Spacer(minLength: 0)` keeps
/// the stack's spacing after it, as SwiftUI lays it out: the `padding(end = …)` on those columns.)
@Composable
fun OnboardHeader(title: String, modifier: Modifier = Modifier, line: String? = null, center: Boolean = false) {
    val align = if (center) TextAlign.Center else TextAlign.Start
    Column(
        modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.s),
        horizontalAlignment = if (center) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Text(title, Modifier.semantics { heading() }, font = Typo.font(28, Typo.Weight.bold), textAlign = align)
        if (line != null) Text(line, font = Typo.font(16), color = Palette.subdued, textAlign = align)
    }
}

/// Where onboarding shows the Spotless logo (the brand mark, 64 pt).
@Composable
fun OnboardLogoSpot(modifier: Modifier = Modifier) {
    SpotlessMark(modifier, size = 64.dp)
}

/// Spotify's own pages inside the app (iOS: SFSafariViewController; here a Custom Tab, the same
/// thing on Android): the user signs in there themselves; Spotless never sees the page, its
/// cookies or anything typed into it.
object SafariPage {
    fun open(context: Context, url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        // The Custom Tabs protocol without the androidx.browser library: a browser that knows it
        // opens in-app with our bar colour, any other opens the page as usual.
        val extras = Bundle()
        extras.putBinder("android.support.customtabs.extra.SESSION", null)
        extras.putInt("android.support.customtabs.extra.TOOLBAR_COLOR", Palette.base.toArgb())
        intent.putExtras(extras)
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { context.startActivity(intent) } catch (e: Throwable) { errorLog.error("open page: $e") }
    }
}

/// `.shadow(color:radius:y:)` under a square cover.
private fun Modifier.coverShadow(color: Color, radius: Dp, y: Dp): Modifier = drawBehind {
    drawIntoCanvas { canvas ->
        val paint = Paint()
        paint.asFrameworkPaint().apply {
            this.color = Color.Transparent.toArgb()
            setShadowLayer(radius.toPx(), 0f, y.toPx(), color.toArgb())
        }
        canvas.drawRect(0f, 0f, size.width, size.height, paint)
    }
}

/// `.padding(.horizontal, -x)`: the content is laid out wider than its slot, centred on it.
private fun Modifier.outdent(x: Dp): Modifier = layout { measurable, constraints ->
    val extra = (x * 2).roundToPx()
    val p = measurable.measure(constraints.copy(minWidth = constraints.minWidth + extra, maxWidth = constraints.maxWidth + extra))
    layout(p.width - extra, p.height) { p.place(-extra / 2, 0) }
}

// MARK: the flow

@Composable
fun ImportOnboarding() {
    val app = LocalAppModel.current
    val flow = remember { ImportFlow.shared }

    fun finish(toLibrary: Boolean) {
        app.importOfferAnswered()
        app.importOpen = false
        if (toLibrary) {
            app.router.dismissOverlays()
            app.router.tab = Tab.library
            app.router.paths = app.router.paths + (Tab.library to emptyList())
            app.scope.launch { app.library.refresh() }
        }
        app.scope.launch { delay(600); flow.restart() }
    }

    // Android Back follows the back arrow where there is one (elsewhere the cover's own Back closes it).
    val back = flow.back
    BackHandler(enabled = back != null) { back?.let { flow.go(it) } }

    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxSize().background(Palette.base).statusBarsPadding().navigationBarsPadding().imePadding().testTag("import")) {
            // Back on the left where there is a way back; a close X on the review summary ("later": the
            // matches wait in the core, and the bar above the mini player leads back to them).
            // Everything else ends with its own button.
            Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = Space.s), verticalAlignment = Alignment.CenterVertically) {
                if (back != null) {
                    Button({ flow.go(back) }, Modifier.semantics { contentDescription = "Back" }.testTag("import-back")) {
                        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("caret-left", size = 24.dp) }
                    }
                }
                Spacer(Modifier.weight(1f))
                if (flow.step == ImportFlow.Step.review) {
                    Button({ app.importOfferAnswered(); app.importOpen = false }, Modifier.semantics { contentDescription = "Close" }.testTag("import-close")) {
                        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("x", size = 22.dp) }
                    }
                }
            }
            AnimatedContent(
                flow.step, Modifier.weight(1f).fillMaxWidth(),
                transitionSpec = {
                    (if (flow.live) fadeIn(Motion.spring()) else fadeIn(snap())) togetherWith
                        (if (flow.live) fadeOut(Motion.spring()) else fadeOut(snap())) using null
                },
                label = "import-step",
            ) { step ->
                Box(Modifier.fillMaxSize()) {
                    when (step) {
                        ImportFlow.Step.welcome -> ImportWelcome(flow, notNow = { finish(toLibrary = false) })
                        ImportFlow.Step.link -> ImportLinkStep(flow)
                        ImportFlow.Step.export -> ImportExportStep(flow)
                        ImportFlow.Step.preview -> ImportPreviewStep(flow)
                        ImportFlow.Step.progress -> ImportProgressStep(flow)
                        ImportFlow.Step.review -> ImportReviewStep(flow)
                        ImportFlow.Step.check -> ImportCheckStep(flow)
                        ImportFlow.Step.done -> ImportDoneStep(flow, finish = ::finish)
                    }
                }
            }
        }
    }
}

/// A step's scrolling body with its buttons pinned to the bottom (above the keyboard too).
@Composable
private fun StepLayout(content: @Composable () -> Unit, footer: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        ScrollView(Modifier.weight(1f).fillMaxWidth(), bounceBasedOnSize = true) {
            Box(Modifier.fillMaxWidth().padding(horizontal = Space.xl).padding(top = Space.s, bottom = Space.xl)) { content() }
        }
        Column(
            Modifier.fillMaxWidth().background(Palette.base).padding(horizontal = Space.xl).padding(top = Space.m, bottom = Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.s),
        ) { footer() }
    }
}

// MARK: 1. welcome

@Composable
private fun ImportWelcome(flow: ImportFlow, notNow: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = Space.xl), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.heightIn(min = Space.xl).weight(1f))
        OnboardLogoSpot(Modifier.padding(bottom = Space.xl))
        OnboardHeader("Bring your music from Spotify?",
                      line = "Your playlists and Liked Songs, ready to play here. No Spotify login.", center = true)
        Spacer(Modifier.heightIn(min = Space.xl).weight(1f))
        Spacer(Modifier.weight(1f))
        Column(Modifier.padding(bottom = Space.s), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            OnboardPrimaryButton("Paste your Spotify profile link", Modifier.testTag("import-link"), detail = "Brings in all your public playlists") { flow.go(ImportFlow.Step.link) }
            OnboardSecondaryButton("Use your Spotify data file", Modifier.testTag("import-everything"), detail = "Also private playlists and Liked Songs") { flow.go(ImportFlow.Step.export) }
            OnboardTextButton("Not now", Modifier.testTag("import-skip"), action = notNow)
        }
    }
}

// MARK: 2a. link

@Composable
private fun ImportLinkStep(flow: ImportFlow) {
    val app = LocalAppModel.current
    val context = LocalContext.current
    val focus = LocalFocusManager.current

    StepLayout(content = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.xl), horizontalAlignment = Alignment.Start) {
            OnboardHeader("Paste your profile link", line = "Or any playlist or album link.")
            Row(
                Modifier.fillMaxWidth().background(Palette.elevatedHighlight, RoundedRectangle(Radius.l)).heightIn(min = 56.dp)
                    .padding(start = Space.l, end = Space.s, top = Space.s, bottom = Space.s),
                horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically,
            ) {
                TextField(
                    flow.link, { flow.link = it },
                    Modifier.weight(1f).semantics { contentDescription = "Spotify link" }.testTag("import-link-field"),
                    prompt = "open.spotify.com/…", promptColor = Palette.dim, font = Typo.font(16), lineLimit = 1..4,
                    keyboardType = KeyboardType.Uri, submitLabel = SubmitLabel.go, autocorrectionDisabled = true, autocapitalization = KeyboardCapitalization.None, tint = Palette.accent,
                )
                if (flow.link.isEmpty()) {
                    Button({
                        val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.primaryClip
                        clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.let { if (it.isNotEmpty()) flow.link = it }
                    }, Modifier.testTag("import-paste")) {
                        Box(Modifier.height(32.dp).background(Palette.text, Capsule).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                            Text("Paste", font = Typo.font(14, Typo.Weight.bold), color = Color.Black)
                        }
                    }
                } else {
                    Button({ flow.link = "" }, Modifier.semantics { contentDescription = "Clear" }) {
                        Icon("x-circle", fill = true, size = 22.dp, tint = Palette.dim)
                    }
                }
            }
            Button({ flow.guide = true }, Modifier.testTag("import-show-how"), style = PressScale()) {
                Row(
                    Modifier.height(36.dp).stroke(1.dp, Palette.dim, Capsule).padding(horizontal = Space.l),
                    horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon("info", size = 18.dp, tint = Palette.text)
                    Text("Show me how", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                }
            }
            flow.error?.let { e ->
                Text(e, Modifier.testTag("import-error"), font = Typo.font(14), color = Palette.negative)
            }
        }
    }, footer = {
        OnboardPrimaryButton("Continue", Modifier.testTag("import-continue"), busy = flow.busy, enabled = flow.link.trim().isNotEmpty()) {
            focus.clearFocus()
            app.scope.launch { flow.read(app) }
        }
    })
    Sheet(isPresented = flow.guide, onDismiss = { flow.guide = false }) {
        PresentationDragIndicator()
        PresentationBackground(Palette.base)
        ProfileLinkGuide { flow.guide = false }
    }
}

/// "Show me how": finding and copying your profile link in the Spotify app, four numbered rows.
@Composable
private fun ProfileLinkGuide(done: () -> Unit) {
    /// The sheet hugs its content (measured), so there's no empty half-screen under the steps.
    var height by remember { mutableStateOf(560.dp) }
    val density = LocalDensity.current
    PresentationDetents(Detent.height(height))

    @Composable
    fun row(n: Int, icon: String, title: String, body: String) {
        Row(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "Step $n. $title. $body" },
            horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.Top,
        ) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.matchParentSize().background(Palette.elevatedHighlight, RoundedRectangle(Radius.l)))
                Icon(icon, size = 24.dp, tint = Palette.text)
                Box(Modifier.align(Alignment.BottomEnd).offset(x = 6.dp, y = 6.dp).size(20.dp).background(Palette.accent, CircleShape), contentAlignment = Alignment.Center) {
                    Text("$n", font = Typo.font(12, Typo.Weight.bold), color = Color.Black)
                }
            }
            Column(Modifier.weight(1f).padding(end = Space.l).padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(Space.xs), horizontalAlignment = Alignment.Start) {
                Text(title, font = Typo.font(17, Typo.Weight.bold))
                Text(body, font = Typo.font(15), color = Palette.subdued)
            }
        }
    }

    ForegroundStyle(Palette.text) {
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.wrapContentHeight(Alignment.Top, unbounded = true)
                    .onSizeChanged { height = with(density) { it.height.toDp() } }
                    .padding(horizontal = Space.xl).padding(top = Space.xxl, bottom = Space.s),
                verticalArrangement = Arrangement.spacedBy(Space.xxl), horizontalAlignment = Alignment.Start,
            ) {
                OnboardHeader("Copy your profile link", line = "It takes a few seconds in the Spotify app.")
                Column(verticalArrangement = Arrangement.spacedBy(Space.xl), horizontalAlignment = Alignment.Start) {
                    row(1, "user-circle", "Tap your profile picture", "Open Spotify. It's at the top left.")
                    row(2, "user", "Tap View profile", "At the top of the menu, under your name.")
                    row(3, "share-network", "Tap ⋯, then Share", "⋯ is next to Edit. Then tap Copy link.")
                    row(4, "link", "Come back and tap Paste", "All your public playlists come with it.")
                }
                OnboardPrimaryButton("Got it", Modifier.testTag("import-guide-done"), action = done)
            }
        }
    }
}

// MARK: 2b. data file

/// Spotify's privacy page, where the account data is requested.
const val importPrivacyPage = "https://www.spotify.com/account/privacy/"
/// The picker's types (iOS: `.zip, .json, .commaSeparatedText, .plainText`).
val importFileTypes = arrayOf("application/zip", "application/x-zip-compressed", "application/json", "text/csv", "text/comma-separated-values", "text/plain")

@Composable
private fun ImportExportStep(flow: ImportFlow) {
    val app = LocalAppModel.current
    val context = LocalContext.current
    // The Storage Access Framework picker (iOS: `.fileImporter`).
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) app.scope.launch { flow.readFile(uri.toString(), app) }
    }

    /// One numbered step on a thin line that joins it to the next.
    @Composable
    fun step(n: Int, title: String, body: String, last: Boolean, extra: (@Composable () -> Unit)? = null) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.Top) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(32.dp).background(Palette.text, CircleShape), contentAlignment = Alignment.Center) {
                    Text("$n", font = Typo.font(15, Typo.Weight.bold), color = Color.Black)
                }
                if (!last) Box(Modifier.width(2.dp).weight(1f).background(Palette.elevatedHighlight))
            }
            Column(Modifier.weight(1f).padding(end = Space.l).padding(bottom = if (last) 0.dp else Space.xl), verticalArrangement = Arrangement.spacedBy(Space.xs), horizontalAlignment = Alignment.Start) {
                Text(title, Modifier.padding(top = 5.dp), font = Typo.font(17, Typo.Weight.bold))
                Text(body, font = Typo.font(15), color = Palette.subdued)
                if (extra != null) Box(Modifier.padding(top = Space.s)) { extra() }
            }
        }
    }

    StepLayout(content = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.xxl), horizontalAlignment = Alignment.Start) {
            OnboardHeader("Get your Spotify data file",
                          line = "It has everything: private playlists, Liked Songs and what you play most.")
            Column(horizontalAlignment = Alignment.Start) {
                step(1, "Ask Spotify for it", "Sign in on Spotify's privacy page and request your account data.", last = false) {
                    Button({ SafariPage.open(context, importPrivacyPage) }, Modifier.testTag("import-open-spotify"), style = PressScale()) {
                        Box(Modifier.height(36.dp).stroke(1.dp, Palette.dim, Capsule).padding(horizontal = Space.l), contentAlignment = Alignment.Center) {
                            Text("Open Spotify", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                        }
                    }
                }
                step(2, "Wait for the email", "It usually takes a few days. You can close Spotless meanwhile.", last = false)
                step(3, "Choose the file", "Save my_spotify_data.zip from the email to Files, then choose it below.", last = true)
            }
            flow.error?.let { e ->
                Text(e, Modifier.testTag("import-error"), font = Typo.font(14), color = Palette.negative)
            }
        }
    }, footer = {
        OnboardPrimaryButton("Choose file", Modifier.testTag("import-choose-file"), busy = flow.busy) { picker.launch(importFileTypes) }
    })
}

// MARK: 3. what to bring

@Composable
private fun ImportPreviewStep(flow: ImportFlow) {
    val app = LocalAppModel.current
    val lists = flow.preview?.lists ?: emptyList()

    /// One playlist or album link: no checklist, just what it is.
    @Composable
    fun single(l: ImportListPreview) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.l), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.padding(top = Space.xl).coverShadow(Color.Black.opacity(0.5), radius = 16.dp, y = 8.dp)) {
                if (l.kind == "liked") LikedCover(size = 200.dp) else {
                    ArtImage(l.cover, Modifier.size(200.dp), px = 600, radius = Radius.s)
                }
            }
            OnboardHeader(l.name, line = if (l.count > 0) "${l.count.formatted()} songs" else null, center = true)
            if (l.truncated) {
                Text("Spotify shares the first 100 songs of a link. Your data file has all of them.",
                     font = Typo.font(13), color = Palette.dim, textAlign = TextAlign.Center)
            }
        }
    }

    fun subtitle(l: ImportListPreview): String {
        val h = flow.preview?.history
        if (l.kind == "history" && h != null) {
            return "${h.plays.formatted()} plays since ${monthYear(h.from)}"
        }
        val kind = if (l.kind == "liked") "Your likes" else l.kind.replaceFirstChar { it.uppercase() }
        if (l.lazy == true || l.count == 0) return kind
        return "$kind • ${l.count.formatted()} songs"
    }

    @Composable
    fun listRow(i: Int, l: ImportListPreview) {
        val on = flow.picked.contains(i)
        Row(
            Modifier.fillMaxWidth().alpha(if (on) 1f else 0.6f)
                .onTapGesture {
                    Haptics.selection()
                    flow.picked = if (on) flow.picked - i else flow.picked + i
                }
                .testTag("import-list-$i")
                .height(Metrics.rowHeight).padding(horizontal = Space.xl),
            horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (l.kind == "liked") LikedCover(size = 48.dp) else if (l.kind == "history") HistoryTile() else {
                ArtImage(l.cover, Modifier.size(48.dp), px = 144, radius = Radius.xs)
            }
            Column(Modifier.weight(1f).padding(end = Space.m), verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.Start) {
                Text(if (l.kind == "history") "Listening history" else l.name, font = Typo.rowTitle, lineLimit = 1)
                Text(subtitle(l), font = Typo.rowSubtitle, color = Palette.subdued, lineLimit = 1)
            }
            Icon(if (on) "check-circle" else "plus-circle", fill = on, size = 26.dp, tint = if (on) Palette.accent else Palette.dim)
        }
    }

    @Composable
    fun many(lists: List<ImportListPreview>) {
        val p = flow.preview
        val all = flow.picked.size == lists.size
        Column(verticalArrangement = Arrangement.spacedBy(Space.l), horizontalAlignment = Alignment.Start) {
            p?.profile?.let { prof ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).background(Color(0xFFF573A0), CircleShape), contentAlignment = Alignment.Center) {
                        Text(prof.name.take(1), font = Typo.font(22, Typo.Weight.bold), color = Color.Black)
                    }
                    Text(prof.name, font = Typo.font(16, Typo.Weight.bold))
                }
            }
            OnboardHeader("Choose what to bring", line = "Tap to leave anything out.")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${flow.picked.size} of ${lists.size} selected", font = Typo.font(14), color = Palette.subdued)
                Spacer(Modifier.weight(1f))
                Button({ flow.picked = if (all) emptySet() else lists.indices.toSet() }) {
                    Text(if (all) "Clear all" else "Select all", font = Typo.font(14, Typo.Weight.bold), color = Palette.text)
                }
            }
            Column(Modifier.outdent(Space.xl)) {
                lists.forEachIndexed { i, l -> listRow(i, l) }
            }
            importNote(p)?.let { Text(it, font = Typo.font(13), color = Palette.dim) }
        }
    }

    StepLayout(content = {
        if (lists.size == 1) single(lists[0]) else many(lists)
    }, footer = {
        OnboardPrimaryButton(importButtonTitle(lists, flow.picked), Modifier.testTag("import-start"), enabled = flow.picked.isNotEmpty()) {
            app.scope.launch { flow.start(app) }
        }
    })
}

/// The one small print line: what else comes along, or what a profile page leaves out.
fun importNote(p: ImportPreview?): String? {
    if (p == null) return null
    val parts = ArrayList<String>()
    val h = p.history
    if (h != null && p.lists.none { it.kind == "history" }) {
        parts.add("Your listening history (${h.plays.formatted()} plays) shapes Home from day one.")
    }
    val a = p.albums; val r = p.artists
    if (a != null && r != null && a + r > 0) {
        parts.add("Your $a saved ${if (a == 1) "album" else "albums"} and $r followed ${if (r == 1) "artist" else "artists"} come along too.")
    }
    val prof = p.profile
    if (prof != null && prof.total > prof.playlists.size) {
        parts.add("Spotify shows ${prof.playlists.size} of your ${prof.total} playlists on a profile. Your data file has the rest.")
    }
    return if (parts.isEmpty()) null else parts.joinToString(" ")
}

/// The preview step's button: "Import playlist", "Import 5 playlists", "Import 6 items".
fun importButtonTitle(lists: List<ImportListPreview>, picked: Set<Int>): String {
    val n = picked.size
    if (lists.size == 1) return if (lists[0].kind == "album") "Import album" else "Import playlist"
    val allPlaylists = picked.all { it in lists.indices && lists[it].kind == "playlist" }
    return if (allPlaylists) "Import $n playlist${if (n == 1) "" else "s"}" else "Import $n item${if (n == 1) "" else "s"}"
}

fun monthYear(unix: Double): String {
    val f = SimpleDateFormat("MMM yyyy", Locale.US)
    return f.format(Date((unix * 1000).toLong()))
}

// MARK: 4. progress

@Composable
private fun ImportProgressStep(flow: ImportFlow) {
    val app = LocalAppModel.current
    var confirmCancel by remember { mutableStateOf(false) }

    val s = flow.snapshot
    val creating = flow.creating || s?.phase == "creating"
    val f = flow.fraction
    /// The last song found, so the screen visibly moves.
    val nowLine = s?.recent?.firstOrNull()?.takeIf { !creating }?.let { "${it.title} • ${it.artists}" } ?: ""
    val shown by animateFloatAsState(f.toFloat(), if (flow.live) easeOut(0.3) else snap(), label = "import-ring")

    Column(Modifier.fillMaxSize().testTag("import-progress").padding(horizontal = Space.xl), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.heightIn(min = Space.xl).weight(1f))
        OnboardHeader(if (creating) "Adding to Your Library" else "Finding your songs",
                      line = if (creating) "Almost there." else "Each song is matched on YouTube Music.", center = true)
        Box(Modifier.padding(vertical = Space.xxl).size(220.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.matchParentSize()) {
                val w = 10.dp.toPx()
                drawCircle(Palette.elevatedHighlight, radius = size.minDimension / 2, style = Stroke(w))
                drawArc(Palette.accent, startAngle = -90f, sweepAngle = 360f * shown.coerceIn(0f, 1f), useCenter = false,
                        topLeft = Offset.Zero, size = Size(size.width, size.height), style = Stroke(w, cap = StrokeCap.Round))
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${(f * 100).roundToInt()}%", font = Typo.font(44, Typo.Weight.bold).monospacedDigit())
                if (!creating) {
                    Text("${(s?.done ?: 0).formatted()} of ${(s?.total ?: 0).formatted()}", font = Typo.font(14), color = Palette.subdued)
                }
            }
        }
        Box(Modifier.height(20.dp), contentAlignment = Alignment.Center) {
            Text(nowLine, font = Typo.font(14), color = Palette.subdued, lineLimit = 1)
        }
        Spacer(Modifier.heightIn(min = Space.xl).weight(1f))
        Spacer(Modifier.weight(1f))
        Text("You can keep listening while this runs.", Modifier.padding(bottom = Space.s), font = Typo.font(13), color = Palette.dim)
        flow.error?.let { e ->
            Text(e, Modifier.testTag("import-error").padding(bottom = Space.s), font = Typo.font(13), color = Palette.negative, textAlign = TextAlign.Center)
        }
        OnboardSecondaryButton("Hide", Modifier.testTag("import-hide")) { app.importOpen = false }
        // Not while the songs are being written: stopping halfway would leave half a playlist.
        if (!creating) {
            OnboardTextButton(if (flow.cancelling) "Stopping…" else "Cancel import", Modifier.testTag("import-cancel"), enabled = !flow.cancelling) { confirmCancel = true }
        }
        Spacer(Modifier.height(Space.s))
    }
    ConfirmationDialog("Stop the import?", isPresented = confirmCancel, onDismiss = { confirmCancel = false }, titleVisible = true,
        message = "Songs found so far are remembered.",
        buttons = listOf(
            DialogButton("Stop import", ButtonRole.destructive) { app.scope.launch { flow.cancel(app) } },
            DialogButton("Keep going", ButtonRole.cancel),
        ))
    LaunchedEffect(Unit) { flow.poll(app) }
}

// MARK: the bar

/// The import while its screen is closed: a slim bar above the mini player with how far it is, or
/// that it waits for you. A tap opens the screen again; it goes away when the import ends.
@Composable
fun ImportBanner(modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    val flow = ImportFlow.shared
    val ready = flow.stage == ImportFlow.Stage.ready
    val shown by animateFloatAsState(flow.fraction.toFloat(), easeOut(0.3), label = "import-bar")

    fun askToStop() {
        app.confirm = ConfirmRequest(title = "Stop the import?", message = "Songs found so far are remembered.", action = "Stop import") {
            app.scope.launch {
                if (flow.cancel(app)) flow.reset() else flow.error?.let { app.fail(it) }
            }
        }
    }

    ForegroundStyle(Palette.text) {
        Row(
            modifier.fillMaxWidth().height(ImportBanner.height).clip(RoundedRectangle(Radius.m)).background(Color(hex = "#2a2a2a"))
                .drawBehind {
                    val line = 2.dp.toPx()
                    if (!ready) drawRect(Palette.accent, Offset(0f, size.height - line), Size(size.width * shown.coerceIn(0f, 1f), line))
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button({ app.scope.launch { flow.resume(app) } }, Modifier.weight(1f).testTag("import-banner")) {
                Row(Modifier.fillMaxSize().padding(horizontal = Space.m), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (ready) "check-circle" else "download-simple", fill = ready, size = 20.dp, tint = if (ready) Palette.accent else Palette.text)
                    Text(ImportBanner.text(flow.snapshot), Modifier.weight(1f), font = Typo.font(13, Typo.Weight.bold).monospacedDigit(), lineLimit = 1)
                }
            }
            if (ready) {
                // Until you finish it or stop it, a matched import waits.
                Button({ askToStop() }, Modifier.semantics { contentDescription = "Stop import" }.testTag("import-banner-stop")) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("x", size = 18.dp) }
                }
            }
        }
    }
}

object ImportBanner {
    val height: Dp = 44.dp

    fun text(s: ImportSnapshot?): String = when (s?.phase) {
        "matching" -> {
            val until = s.waitingUntil
            if (s.total == 0) "Importing from Spotify" // a profile's playlists are still being read
            else if (until != null) "Import paused until ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(until * 1000))}"
            else "Importing ${s.done.formatted()} of ${s.total.formatted()}"
        }
        "review" -> "Import ready. Tap to finish"
        "creating" -> "Adding to Your Library"
        "done" -> "Import done"
        else -> "Import stopped"
    }
}

// MARK: done

@Composable
private fun ImportDoneStep(flow: ImportFlow, finish: (Boolean) -> Unit) {
    val s = flow.snapshot
    val results = s?.results ?: emptyList()
    val failed = s?.phase == "failed" || s?.phase == "cancelled"
    // Listening history isn't a playlist: its plays go to Recently played and the taste profile.
    val added = results.filter { it.kind != "history" }.sumOf { it.added }
    StepLayout(content = {
        Column(Modifier.fillMaxWidth().testTag("import-done"), verticalArrangement = Arrangement.spacedBy(Space.l), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(if (failed) "info" else "seal-check", Modifier.padding(top = Space.xl), fill = true, size = 64.dp, tint = if (failed) Palette.subdued else Palette.accent)
            OnboardHeader(if (failed) "The import stopped" else "You're all set",
                          line = if (failed) "Songs found so far are remembered. Try again from Settings."
                              else if (added > 0) "${added.formatted()} song${if (added == 1) "" else "s"} are in Your Library." else "Your library is up to date.",
                          center = true)
            Column(Modifier.fillMaxWidth().padding(top = Space.s)) {
                for (r in results) {
                    Row(Modifier.fillMaxWidth().height(Metrics.rowHeight), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                        if (r.kind == "liked") LikedCover(size = 48.dp) else if (r.kind == "history") HistoryTile() else {
                            ArtImage(s?.lists?.firstOrNull { it.name == r.name }?.cover, Modifier.size(48.dp), px = 144, radius = Radius.xs)
                        }
                        Column(Modifier.weight(1f).padding(end = Space.m), verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.Start) {
                            Text(if (r.kind == "history") "Listening history" else r.name, font = Typo.rowTitle, lineLimit = 1)
                            Text(resultLine(r), font = Typo.rowSubtitle, color = Palette.subdued)
                        }
                    }
                }
            }
        }
    }, footer = {
        OnboardPrimaryButton("Go to Your Library", Modifier.testTag("import-go-library")) { finish(true) }
    })
}

/// A Done row's line. A playlist imported before got the new songs only (`updated`).
fun resultLine(r: ImportResult): String {
    if (r.kind == "history") return "${r.added} plays in Recently played"
    if (r.kind == "liked" && r.added == 0) return "Already in your Liked Songs"
    val songs = "${r.added} song${if (r.added == 1) "" else "s"}"
    val head = if (r.updated == true) "Already imported • ${r.added} new song${if (r.added == 1) "" else "s"}" else songs
    return head + (if (r.missing > 0) " • ${r.missing} not found" else "")
}

/// The 48 pt tile for the "Listening history" list.
@Composable
fun HistoryTile(modifier: Modifier = Modifier) {
    Box(modifier.size(48.dp).background(Palette.elevatedHighlight, RoundedRectangle(Radius.xs)), contentAlignment = Alignment.Center) {
        Icon("clock-counter-clockwise", size = 22.dp, tint = Palette.text)
    }
}
