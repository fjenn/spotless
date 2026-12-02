// Now Playing's music video / video podcast (stream ios-video, video-pods): the video in place of
// the cover, the "Switch to video" / "Switch to audio" pill, and the full-screen landscape view.
// State: `VideoStore`.
package app.spotless.shell

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.spotless.app.LocalAppModel
import app.spotless.app.SheetSubject
import app.spotless.app.tryOrNull
import app.spotless.components.Icon
import app.spotless.components.PlayCircleButton
import app.spotless.components.PressScale
import app.spotless.design.ArtImage
import app.spotless.design.stroke
import app.spotless.design.Button
import app.spotless.design.Color
import app.spotless.design.Capsule
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.Metrics
import app.spotless.design.Palette
import app.spotless.design.ProgressView
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.design.dragGesture
import app.spotless.design.easeOut
import app.spotless.design.onTapGesture
import app.spotless.design.opacity
import app.spotless.design.swiftSpring
import app.spotless.playback.VideoStore
import app.spotless.playback.VideoSurface
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max

/// Spotify's pill under the cover: "Switch to video" on a song with a music video, "Switch to
/// audio" while the video plays. Only where there is a video (and not offline / Data Saver).
@Composable
fun NPVideoSwitch(modifier: Modifier = Modifier, compact: Boolean = false) {
    val video = VideoStore.shared
    val on = video.side
    Button(
        { video.pick(!on) },
        modifier.testTag("np-video-switch").semantics {
            contentDescription = if (on) "Switch to audio" else "Switch to video"
            stateDescription = if (on) "video" else "audio"
        },
        style = PressScale(scale = 0.95f),
    ) {
        Row(
            Modifier.height(32.dp).background(Color.Black.opacity(if (compact) 0.45 else 0.28), Capsule)
                .stroke(0.5.dp, Color.White.opacity(0.14), Capsule).padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (on) "music-note" else "monitor-play", size = 16.dp, tint = Palette.text)
            Text(if (on) "Switch to audio" else "Switch to video", font = Typo.font(13, Typo.Weight.bold), color = Palette.text)
        }
    }
}

/// The 16:9 rounded box in the middle of the cover's square slot (what `NPVideoFrame` draws).
internal val VideoFrameShape: Shape = object : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val h = size.width * 9f / 16f
        val inner = RoundedRectangle(Radius.l).createOutline(Size(size.width, h), layoutDirection, density)
        val path = Path().apply { addOutline(inner); translate(androidx.compose.ui.geometry.Offset(0f, (size.height - h) / 2f)) }
        return Outline.Generic(path)
    }
}

/// The video in the cover's square slot (inside `NPArtwork`'s carousel): 16:9, centred, so the
/// title row never moves. The video's own poster frame shows until mpv has drawn its first frame,
/// then the picture fades in.
@Composable
fun NPVideoFrame(width: Dp) {
    val app = LocalAppModel.current
    val video = VideoStore.shared
    /// The video version's frame (the queue row trades art on a switch), else the cover.
    val s = app.player.current
    val poster = if (s?.isVideo == true) s.thumbnail else (s?.counterpartThumbnail ?: s?.thumbnail)
    Box(Modifier.size(width), contentAlignment = Alignment.Center) {
        Box(Modifier.size(width = width, height = width * 9f / 16f).clip(RoundedRectangle(Radius.l)).background(Color.Black), contentAlignment = Alignment.Center) {
            ArtImage(poster, Modifier.fillMaxSize().alpha(if (video.frameUp) 0f else 1f), px = 1080, radius = 0.dp)
            VideoSurface(active = !video.fullscreen && app.router.nowPlayingOpen, modifier = Modifier.fillMaxSize().alpha(if (video.frameUp) 1f else 0f))
            if (!video.frameUp && video.switching != null) {
                ProgressView(tint = Color.White)
            }
        }
    }
}

/// Spotify's controls over the inline video: a tap on the video dims it and shows the expand
/// arrows at the bottom right, the only way (besides turning the phone) into full screen. They hide
/// after 3 s or on a second tap (`NPArtwork` owns that). Spotify also has captions and a quality
/// gear there; the core has neither for these videos, so there are no buttons for them.
@Composable
fun NPVideoChrome(expand: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedRectangle(Radius.l)), contentAlignment = Alignment.BottomEnd) {
        Box(Modifier.fillMaxSize().background(Color.Black.opacity(0.45)))
        Button(expand, Modifier.padding(4.dp).testTag("np-video-expand").semantics { contentDescription = "Full screen" }, style = PressScale(scale = 0.9f)) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("arrows-out-simple", size = 22.dp, tint = Color.White) }
        }
    }
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/// `.statusBarHidden(true).persistentSystemOverlays(.hidden)` for as long as this is on screen.
@Composable
private fun HideSystemBars() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.context.activity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

/// The full-screen video (Spotify's video podcasts): landscape, the picture letterboxed edge to
/// edge. A tap shows a dim overlay: show name and ⋯ at the top, −15 / play / +15 in the middle
/// (previous / next for a music video), title + show and collapse at the bottom over the chaptered
/// scrubber. It hides after 3 s of playing. Collapse or a swipe down: back to Now Playing.
@Composable
fun VideoFullscreen() {
    val app = LocalAppModel.current
    val scope = rememberCoroutineScope()
    var chrome by remember { mutableStateOf(true) }
    /// Bumped by every control press, so the overlay stays 3 s after the last one.
    var pokes by remember { mutableStateOf(0) }
    /// Points.
    val dy = remember { Animatable(0f) }
    val video = VideoStore.shared
    val p = app.player

    HideSystemBars()
    LaunchedEffect(chrome, p.paused, pokes) {
        if (!chrome || p.paused) return@LaunchedEffect
        delay(3_000)
        chrome = false
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            // The picture follows the finger down; past ~100 pt or a flick it collapses.
            .dragGesture(
                minimumDistance = 16f,
                onChanged = { v -> if (v.translation.height > abs(v.translation.width)) scope.launch { dy.snapTo(v.translation.height) } },
                onEnded = { v ->
                    if (dy.value > 100 || (dy.value > 20 && v.velocity.height > 800)) {
                        VideoStore.shared.exitFullscreen()
                        scope.launch { dy.snapTo(0f) }
                    } else {
                        scope.launch { dy.animateTo(0f, swiftSpring(response = 0.3, dampingFraction = 0.85)) }
                    }
                },
            )
            .onTapGesture { chrome = !chrome }
            .testTag("np-video-fullscreen"),
    ) {
        Box(Modifier.fillMaxSize().offset { IntOffset(0, max(0f, dy.value).dp.roundToPx()) }.background(Color.Black), contentAlignment = Alignment.Center) {
            ArtImage(p.current?.thumbnail, Modifier.aspectRatio(16f / 9f).alpha(if (video.frameUp) 0f else 1f), px = 1080, radius = 0.dp)
            VideoSurface(active = true, modifier = Modifier.fillMaxSize().alpha(if (video.frameUp) 1f else 0f))
        }
        AnimatedVisibility(chrome, enter = fadeIn(easeOut(0.2)), exit = fadeOut(easeOut(0.3))) {
            FullscreenOverlay(poke = { pokes += 1 })
        }
    }
}

@Composable
private fun FullscreenOverlay(poke: () -> Unit) {
    val app = LocalAppModel.current
    val scope = rememberCoroutineScope()
    val p = app.player
    val s = p.current
    val episode = s?.isEpisode == true
    val show = s?.artists ?: p.now?.artists ?: ""
    val press = PressScale(scale = 0.9f)

    /// ⋯: back to Now Playing, and its options sheet there (sheets are portrait).
    fun more() {
        val song = app.player.current ?: return
        VideoStore.shared.exitFullscreen()
        Haptics.impact(Haptics.Style.medium)
        app.sheet = SheetSubject.Track(song, context = null)
    }

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color.Black.opacity(0.5)))
        ForegroundStyle(Palette.text) {
            // Now Playing ignores the safe area: room for the camera cutout (landscape inset ~62 pt
            // on either side) and the gesture bar.
            Column(Modifier.fillMaxSize().padding(horizontal = 64.dp).padding(top = Space.m, bottom = Space.l), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (episode) show else (p.queue.sourceName ?: show), Modifier.weight(1f), font = Typo.font(15, Typo.Weight.bold), lineLimit = 1)
                    Button({ more() }, Modifier.testTag("np-video-more").semantics { contentDescription = "More options" }) {
                        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("dots-three", size = 26.dp) }
                    }
                }
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(64.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (episode) {
                        Button({ poke(); scope.launch { tryOrNull { app.core.seekRelative(-15.0) } } }, Modifier.semantics { contentDescription = "Back 15 seconds" }, style = press) { SkipSeconds(forward = false) }
                    } else {
                        Button({ poke(); p.skipPrevious() }, Modifier.semantics { contentDescription = "Previous" }, style = press) {
                            Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) { Icon("skip-back", fill = true, size = 32.dp) }
                        }
                    }
                    PlayCircleButton(playing = !p.paused, modifier = Modifier.testTag("np-video-play"), size = Metrics.npPlayButton, color = Color.White, loading = p.loading) { poke(); p.togglePause() }
                    if (episode) {
                        Button({ poke(); scope.launch { tryOrNull { app.core.seekRelative(15.0) } } }, Modifier.semantics { contentDescription = "Forward 15 seconds" }, style = press) { SkipSeconds(forward = true) }
                    } else {
                        Button({ poke(); p.skipNext() }, Modifier.semantics { contentDescription = "Next" }, style = press) {
                            Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) { Icon("skip-forward", fill = true, size = 32.dp) }
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.Start) {
                        Text(s?.title ?: p.now?.title ?: "", font = Typo.font(17, Typo.Weight.bold), lineLimit = 1)
                        Text(show, font = Typo.font(14), color = Palette.text.opacity(0.7), lineLimit = 1)
                    }
                    Spacer(Modifier.widthIn(min = Space.l))
                    Button({ VideoStore.shared.exitFullscreen() }, Modifier.testTag("np-video-collapse").semantics { contentDescription = "Exit full screen" }) {
                        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("arrows-in-simple", size = 24.dp) }
                    }
                }
                Scrubber(showsChapter = true, onDrag = poke)
            }
        }
    }
}

/// stream: video-pods. The mini player's live picture (Now Playing closed): 16:9 in the cover's
/// place, the poster until mpv's first frame (Spotify's video podcasts).
@Composable
fun MiniVideoThumb() {
    val app = LocalAppModel.current
    val video = VideoStore.shared
    Box(
        Modifier.size(width = Metrics.miniCover * 16f / 9f, height = Metrics.miniCover).clip(RoundedRectangle(Radius.s)).background(Color.Black)
            .testTag("mini-video")
            .clearAndSetSemantics {
                contentDescription = if (video.isEpisode) "Episode video" else "Music video"
                stateDescription = if (video.frameUp) "playing" else "loading"
            },
    ) {
        ArtImage(app.player.current?.thumbnail ?: app.player.now?.thumbnail, Modifier.fillMaxSize().alpha(if (video.frameUp) 0f else 1f), px = 240, radius = 0.dp)
        VideoSurface(active = !app.router.nowPlayingOpen, modifier = Modifier.fillMaxSize().alpha(if (video.frameUp) 1f else 0f))
    }
}
