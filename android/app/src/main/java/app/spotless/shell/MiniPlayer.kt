// Floating mini player above the tab bar: artwork-tinted card, title/artist carousel (swipe left/right
// skips), tap or swipe up opens Now Playing, 2pt progress line along the bottom edge.
package app.spotless.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.spotless.app.LocalAppModel
import app.spotless.components.Icon
import app.spotless.components.Marquee
import app.spotless.core.SongItem
import app.spotless.design.ArtImage
import app.spotless.design.Axis
import app.spotless.design.Button
import app.spotless.design.Color
import app.spotless.design.Capsule
import app.spotless.design.ForegroundStyle
import app.spotless.design.Metrics
import app.spotless.design.Motion
import app.spotless.design.Palette
import app.spotless.design.ProgressView
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.design.artAccent
import app.spotless.design.dragGesture
import app.spotless.design.easeInOut
import app.spotless.design.easeOut
import app.spotless.design.onTapGesture
import app.spotless.design.opacity
import app.spotless.design.surface
import app.spotless.playback.AudioRoute
import app.spotless.playback.VideoStore
import app.spotless.playback.routePickerOverlay
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun MiniPlayer(modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    val scope = rememberCoroutineScope()
    val player = app.player
    val device = AudioRoute.shared.externalName
    val accent = artAccent(player.current?.thumbnail ?: player.now?.thumbnail)
    /// Points.
    val dx = remember { Animatable(0f) }
    val dy = remember { Animatable(0f) }
    var axis by remember { mutableStateOf<Axis?>(null) }
    var textWidth by remember { mutableStateOf(200f) }

    fun open() { app.router.nowPlayingOpen = true }

    /// Slide the strip all the way, then skip; the queue index's change snaps it back under the new track.
    fun commit(direction: Int, width: Float) {
        scope.launch { dx.animateTo(if (direction > 0) -width else width, easeOut(0.18)) }
        scope.launch {
            delay(150)
            if (direction > 0) player.skipNext() else player.playIndex(player.queue.currentIndex - 1)
            delay(800)
            if (dx.value != 0f) dx.animateTo(0f, Motion.spring())
        }
    }

    LaunchedEffect(player.queue.currentIndex) { dx.snapTo(0f) }

    val song = player.current
    val fill by animateColorAsState(accent?.surface(value = 0.36f, maxSaturation = 0.65f) ?: Color(hex = "#3a3a3a"), easeInOut(0.6), label = "mini")
    val shape = RoundedRectangle(Radius.m)
    Box(
        modifier
            .dragGesture(
                minimumDistance = 8f,
                onChanged = { v ->
                    if (axis == null) axis = if (abs(v.translation.width) > abs(v.translation.height)) Axis.horizontal else Axis.vertical
                    if (axis == Axis.horizontal) {
                        var x = v.translation.width
                        if (x > 0 && player.previous == null) x *= 0.25f
                        if (x < 0 && player.next == null) x *= 0.25f
                        scope.launch { dx.snapTo(x) }
                    } else {
                        scope.launch { dy.snapTo(v.translation.height) }
                    }
                },
                onEnded = { v ->
                    val was = axis
                    axis = null
                    if (was == Axis.vertical) {
                        val up = v.translation.height < -30 || v.predictedEndTranslation.height < -80
                        scope.launch { dy.animateTo(0f, Motion.spring()) }
                        if (up) open()
                    } else {
                        val w = textWidth
                        val fling = v.predictedEndTranslation.width
                        if ((v.translation.width < -w * 0.3f || fling < -w * 0.7f) && player.next != null) {
                            commit(direction = 1, width = w)
                        } else if ((v.translation.width > w * 0.3f || fling > w * 0.7f) && player.previous != null) {
                            commit(direction = -1, width = w)
                        } else {
                            scope.launch { dx.animateTo(0f, Motion.spring()) }
                        }
                    }
                },
            )
            .onTapGesture { open() }
            .offset { IntOffset(0, (min(0f, dy.value) * 0.25f).dp.roundToPx()) }
            .clip(shape)
            .background(fill)
            .height(Metrics.miniPlayerHeight)
            .testTag("mini-player"),
    ) {
        Row(
            Modifier.fillMaxWidth().fillMaxHeight().padding(start = Space.s, end = Space.xs + 2.dp),
            horizontalArrangement = Arrangement.spacedBy(Space.s + 2.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            // stream: video-pods. A video showing (video podcast, music video) plays here, live.
            if (VideoStore.shared.miniShowsVideo) {
                MiniVideoThumb()
            } else {
                ArtImage(song?.thumbnail ?: player.now?.thumbnail, Modifier.size(Metrics.miniCover), px = 120, radius = Radius.s)
            }
            BoxWithConstraints(
                Modifier.weight(1f).height(Metrics.miniCover).clipToBounds().testTag("mini-player-text")
                    .clearAndSetSemantics {
                        contentDescription = song?.let { "${it.title}, ${device?.let { d -> "playing on $d" } ?: it.artists}" } ?: ""
                        stateDescription = song?.title ?: ""
                    }
            ) {
                val w = maxWidth
                LaunchedEffect(w) { textWidth = w.value }
                // Previous · current · next titles side by side; the drag slides the strip.
                Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).offset { IntOffset((-w.value + dx.value).dp.roundToPx(), 0) }) {
                    TitleBlock(player.previous, w)
                    TitleBlock(player.current, w, live = true, paused = dx.value != 0f)
                    TitleBlock(player.next, w)
                }
            }
            // Buttons: 44 pt hit areas around 24 pt glyphs, trailing inset 8 (Spotify's ~47 pt pitch).
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Accent when the audio goes to another device (AirPlay, Bluetooth).
                Box(Modifier.testTag("mini-devices").routePickerOverlay().size(44.dp), contentAlignment = Alignment.Center) {
                    Icon("devices", size = 24.dp, tint = if (device == null) Palette.text else Palette.accent)
                }
                if (song != null) {
                    val liked = app.library.isLiked(song.videoId)
                    Button({ app.likeButton(song) },
                        Modifier.testTag("mini-like").semantics { contentDescription = if (liked) "Saved in Liked Songs" else "Add to Liked Songs" }) {
                        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                            Icon(if (liked) "check-circle" else "plus-circle", fill = liked, size = 24.dp, tint = if (liked) Palette.accent else Palette.text)
                        }
                    }
                }
                Button({ player.togglePause() },
                    Modifier.testTag("mini-play").semantics { contentDescription = if (player.loading) "Loading" else if (player.paused) "Play" else "Pause" }) {
                    // stream: instant: the tapped track is up already; this spins until it sounds.
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        if (player.loading) {
                            ProgressView(tint = Palette.text)
                        } else {
                            Icon(if (player.paused) "play" else "pause", fill = true, size = 24.dp, tint = Palette.text)
                        }
                    }
                }
            }
        }
        // 2 pt along the card's bottom inside edge, inset 8 left and right.
        Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = Space.s).fillMaxWidth().height(2.dp).clearAndSetSemantics {}) {
            Box(Modifier.fillMaxWidth().fillMaxHeight().background(Color.White.opacity(0.25), Capsule))
            Box(Modifier.fillMaxWidth(player.progress.toFloat().coerceIn(0f, 1f)).fillMaxHeight().background(Color.White, Capsule))
        }
    }
}

/// `live`: the playing item. Its long title marquees, and its second line names the output
/// device in accent when that isn't the phone. The neighbours stay plain (they're off-card).
@Composable
private fun TitleBlock(s: SongItem?, width: Dp, live: Boolean = false, paused: Boolean = false) {
    val device = AudioRoute.shared.externalName
    Column(Modifier.width(width).padding(end = 4.dp), verticalArrangement = Arrangement.spacedBy(1.dp), horizontalAlignment = Alignment.Start) {
        if (live) {
            Marquee(s?.title ?: "", font = Typo.miniTitle, paused = paused)
        } else {
            Text(s?.title ?: "", font = Typo.miniTitle, color = Palette.text, lineLimit = 1)
        }
        if (live && device != null) {
            ForegroundStyle(Palette.accent) {
                Row(Modifier.testTag("mini-device"), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon("speaker-high", fill = true, size = 12.dp)
                    Text(device, font = Typo.miniArtist, lineLimit = 1)
                }
            }
        } else {
            Text(s?.artists ?: "", font = Typo.miniArtist, color = Palette.text.opacity(0.7), lineLimit = 1)
        }
    }
}
