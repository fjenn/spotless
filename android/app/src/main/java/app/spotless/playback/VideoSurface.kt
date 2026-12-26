// Music videos on Android (iOS: stream ios-video): Spotify's "Switch to video" / "Switch to audio"
// in Now Playing, where the song has a music video.
//
// Engine: mpv draws the picture itself, into one `Surface` (`vo=gpu`, `gpu-context=android`,
// MediaCodec decode), from the same mpv instance that plays the sound (`crates/ffi/src/android.rs`).
// Picture and sound share one clock and the EQ chain stays in place, so Kotlin never syncs anything.
//
// The pieces:
// - `VideoEngine`: what the core offers (visibility, stats, the Song/Video switch).
// - `VideoStore.shared`: which side is picked, whether the picture may show (not offline, not on
//   Data Saver, app in the foreground, Now Playing open) and tells mpv; waits for the first frame.
// - `MPVTextureView`: the one view mpv draws into. A `TextureView`, so the picture fades, clips to
//   rounded corners and moves like any other view (a `SurfaceView` can do none of that). Unlike the
//   iOS layer its surface dies with the view: mpv is detached inside the destroy callback.
//   mpv letterboxes the picture itself inside whichever box `VideoHost` gives the view.
// - `OrientationLock`: Now Playing may turn to landscape (full-screen video) only while a video shows.
//   Full screen opens by turning the phone, or with the expand arrows in the video's controls
//   (which turn the screen itself).
package app.spotless.playback

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.graphics.SurfaceTexture
import android.util.Log
import android.view.OrientationEventListener
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.spotless.BuildConfig
import app.spotless.app.AppModel
import app.spotless.app.LaunchArguments
import app.spotless.app.StreamQuality
import app.spotless.core.CoreClient
import app.spotless.core.EpisodeSort
import app.spotless.core.EpisodeVideo
import app.spotless.core.MockCoreClient
import app.spotless.core.PlayContext
import app.spotless.core.PodcastEpisode
import app.spotless.core.RealCoreClient
import app.spotless.core.SettingKey
import app.spotless.core.SongItem
import app.spotless.core.ffi.EncoreCore
import app.spotless.core.ffi.SpotlessNative
import app.spotless.design.Haptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

// MARK: engine

/// mpv's picture, as the core exposes it. The real core and the mock both have one.
interface VideoEngine {
    /// Whether anyone can see the picture; off, mpv decodes no video at all.
    fun setVideoVisible(on: Boolean)
    fun videoStats(): VideoFrameStats
    /// The playing track's other version (its `counterpart`) from the same moment.
    suspend fun switchVersion()
    /// mpv draws for real here (the mock has no surface to attach).
    val draws: Boolean
}

data class VideoFrameStats(
    val outputUp: Boolean = false,
    val width: Int = 0,
    val height: Int = 0,
    val avsync: Double? = null,
    val dropped: Int = 0,
    val delayed: Int = 0,
    val fps: Double? = null,
    val hwdec: String = "",
    val codec: String = "",
    /// The core dropped the playing file's picture because it stalled playback (a seek into a
    /// video stream it couldn't fetch); the sound plays on alone.
    val pictureDropped: Boolean = false,
) {
    /// A decoded frame is on screen.
    val frameUp: Boolean get() = outputUp && width > 0
}

/// Swift: `extension RealCoreClient: VideoEngine`.
class RealVideoEngine(private val core: EncoreCore) : VideoEngine {
    override val draws: Boolean get() = true
    override fun setVideoVisible(on: Boolean) = core.setVideoVisible(on)
    override fun videoStats(): VideoFrameStats {
        val s = core.videoStats()
        return VideoFrameStats(outputUp = s.outputUp, width = s.width.toInt(), height = s.height.toInt(), avsync = s.avsync,
                               dropped = s.framesDropped.toInt(), delayed = s.framesDelayed.toInt(), fps = s.fps,
                               hwdec = s.hwdec, codec = s.codec, pictureDropped = s.dropped)
    }
    override suspend fun switchVersion() = core.switchVersion()
}

/// The mock has no picture: it swaps versions like the core does, and never reports a frame, so
/// Now Playing keeps the video's poster frame (stable snapshots).
class MockVideoEngine(private val mock: MockCoreClient) : VideoEngine {
    override val draws: Boolean get() = false
    override fun setVideoVisible(on: Boolean) {}
    override fun videoStats(): VideoFrameStats = VideoFrameStats()
    override suspend fun switchVersion() = mock.switchVersion()
}

/// `app.core as? VideoEngine`.
fun videoEngine(core: CoreClient): VideoEngine? = when (core) {
    is RealCoreClient -> (core.core as? UniffiCoreBridge)?.let { RealVideoEngine(it.ffi) }
    is MockCoreClient -> MockVideoEngine(core)
    else -> null
}

// MARK: state

class VideoStore private constructor() {
    companion object {
        val shared = VideoStore()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /// Snapshot state: a screen composed before `attach` reads "no video" and must hear about the model.
    private var app: AppModel? by mutableStateOf(null)
    private var engine: VideoEngine? = null
    /// "Switch to audio" on a video that has no song version hides the picture (the desktop's
    /// `video.want`). Session-sticky: whoever turns it off wants artwork on the next one too.
    var want by mutableStateOf(true)
    /// The side just picked, held while the other version loads.
    var switching: Boolean? by mutableStateOf(null)
    /// A decoded frame of the current video is on screen (until then its poster frame shows).
    var frameUp by mutableStateOf(false)
    var foreground by mutableStateOf(true)
    /// Now Playing shows the full-screen video in landscape (it owns the surface then). Set through
    /// `enterFullscreen()` / `exitFullscreen()` and by turning the phone (`rotated(landscape)`).
    var fullscreen by mutableStateOf(false)
        private set
    /// Full screen came from a tap with the phone upright: the screen stays landscape (the phone
    /// isn't turned) until collapse, a swipe down, or the phone turning landscape and back.
    var fullscreenByTap by mutableStateOf(false)
        private set
    /// Collapsed while the phone is still sideways: stay portrait until it is held upright again,
    /// else the screen would turn straight back into full screen.
    private var rotateBlocked by mutableStateOf(false)
    /// mpv was last told this.
    var visible by mutableStateOf(false)
        private set
    // ── stream: video-pods ──
    /// The playing episode's picture (the core's `podcasts::video`), and the episode it is for.
    var episodeVideo: EpisodeVideo? by mutableStateOf(null)
    var episodeVideoFor: String? by mutableStateOf(null)
    /// "Switch to audio" / "Switch to video" on an episode; null follows the setting (`auto`).
    /// Session-sticky, like `want`.
    var episodeWant: Boolean? by mutableStateOf(null)
    /// Picture in Picture is up: the activity is the floating window and shows only the picture.
    var pipActive by mutableStateOf(false)
    /// The track (videoId) whose picture couldn't be played, so it fell back to audio on its own:
    /// the core dropped a picture that stalled playback, e.g. a scrub in a downloaded episode
    /// with no connection for the video. "Switch to video" clears it and tries again.
    var fallbackFor: String? by mutableStateOf(null)
    private var episodeKey: String? = null
    // ── end stream: video-pods ──
    private var poll: Job? = null
    private var tracking: Job? = null
    private var lastAllowed: Boolean? = null
    /// A surface is attached to mpv (Android: the picture can only be asked for once it has
    /// somewhere to go, and must be let go before the surface dies).
    private var surfaceUp = false
    private var told = false
    private var turns: OrientationEventListener? = null
    /// The phone is held sideways (iOS `UIDevice.current.orientation.isLandscape`).
    private var deviceLandscape = false

    fun attach(app: AppModel) {
        if (this.app === app) return
        val first = this.app == null
        this.app = app
        engine = videoEngine(app.core)
        // Another AppModel (a rebuilt activity, tests that build their own): same store, its state starts over.
        want = true; switching = null; frameUp = false; visible = false; lastAllowed = null; fallbackFor = null
        episodeVideo = null; episodeVideoFor = null; episodeWant = null; episodeKey = null
        fullscreen = false; fullscreenByTap = false; rotateBlocked = false
        VideoPiP.shared.attach(store = this, player = app.player, engine = engine) { app.router.nowPlayingOpen = true }
        if (!first) { track(); return }
        // Background or a locked phone: mpv stops decoding the picture and the sound carries on.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) { foreground = false; apply() }
            override fun onStart(owner: LifecycleOwner) { foreground = true }
        })
        PlaybackBridge.shared.context?.let { ctx ->
            turns = object : OrientationEventListener(ctx) {
                override fun onOrientationChanged(degrees: Int) {
                    if (degrees == ORIENTATION_UNKNOWN) return
                    val o = when {
                        degrees <= 30 || degrees >= 330 -> DeviceOrientation.portrait
                        abs(degrees - 90) <= 30 || abs(degrees - 270) <= 30 -> DeviceOrientation.landscape
                        else -> return
                    }
                    deviceTurned(o)
                }
            }
        }
        track()
        installTestHooks()
        VideoEngineProbe.startIfAsked(app)
        LaunchArguments.integer("videoBench")?.let { VideoBench.start(seconds = it, store = this) }
    }

    // What the view reads.

    private val current: SongItem? get() = app?.player?.current
    val isVideo: Boolean get() = current?.isVideo == true
    /// No video offline, in offline mode or on Data Saver (Spotify). Offline includes no network
    /// at all: a downloaded episode has its sound on the phone but never its picture.
    val allowed: Boolean
        get() {
            val app = app ?: return false
            return !app.downloads.offline && !app.settings.bool(SettingKey.dataSaver) && StreamQuality.shared.online
        }
    /// stream: video-pods. The playing track is a podcast episode.
    val isEpisode: Boolean get() = current?.isEpisode == true
    /// The playing episode's picture, null for a song or an episode without video.
    val episodeSrc: EpisodeVideo? get() = if (isEpisode && episodeVideoFor == current?.videoId) episodeVideo else null
    /// There is a picture to show: a music video, or an episode with video.
    val hasPicture: Boolean get() = if (isEpisode) episodeSrc != null else isVideo
    /// The track has a music video to switch to, or is one; or it is an episode with video.
    val canSwitch: Boolean
        get() {
            val s = current ?: return false
            if (!allowed) return false
            if (s.isEpisode == true) return episodeSrc != null
            return s.isVideo == true || s.counterpart != null
        }
    /// Which side is picked: the user's choice, not what is on screen (the poster stands in). An
    /// episode starts on the side the setting picks.
    val side: Boolean
        get() {
            fallbackFor?.let { if (it == current?.videoId) return false }
            if (isEpisode) return episodeSrc?.let { episodeWant ?: it.auto } ?: false
            return switching ?: (isVideo && want)
        }
    /// Now Playing shows the video box instead of the cover.
    val showsVideo: Boolean get() = allowed && side
    /// Landscape turns Now Playing into the full-screen video.
    val landscapeAllowed: Boolean
        get() {
            val app = app ?: return false
            return showsVideo && hasPicture && app.router.nowPlayingOpen && !app.router.lyricsOpen && !app.router.queueOpen && app.sheet == null
        }
    /// stream: video-pods. With Now Playing closed, the mini player shows the live picture.
    val miniShowsVideo: Boolean get() = showsVideo && hasPicture && app?.router?.nowPlayingOpen == false

    // Full screen (Spotify's video podcasts): the expand arrows, or turning the phone.

    /// The expand arrows on Now Playing's video: the screen turns to landscape, the video full screen.
    fun enterFullscreen() {
        if (!landscapeAllowed || fullscreen) return
        Haptics.impact(Haptics.Style.light)
        fullscreen = true
        fullscreenByTap = !deviceLandscape
        rotateBlocked = false
        apply()
        OrientationLock.rotate(OrientationLock.Mask.landscape)
    }

    /// Collapse, a swipe down, or the video going away: back to Now Playing in portrait.
    fun exitFullscreen() {
        if (!fullscreen) return
        fullscreen = false
        fullscreenByTap = false
        rotateBlocked = deviceLandscape
        apply()
        OrientationLock.rotate(OrientationLock.Mask.portrait)
    }

    /// Now Playing's size turned: landscape opens full screen; upright closes one opened by turning.
    fun rotated(landscape: Boolean) {
        if (landscape && !fullscreen && landscapeAllowed && !rotateBlocked) {
            fullscreen = true
            fullscreenByTap = false
            apply()
        } else if (!landscape && fullscreen && !fullscreenByTap) {
            fullscreen = false
            apply()
        }
    }

    private enum class DeviceOrientation { portrait, landscape }

    private fun deviceTurned(o: DeviceOrientation) {
        val landscape = o == DeviceOrientation.landscape
        if (landscape == deviceLandscape) return
        deviceLandscape = landscape
        if (o == DeviceOrientation.portrait && rotateBlocked) { rotateBlocked = false; apply() }
        // Tapped into full screen, then the phone turned sideways: turning it back now collapses.
        if (landscape && fullscreen && fullscreenByTap) { fullscreenByTap = false; apply() }
    }

    /// What the system may turn to: landscape only in a tapped full screen, any way up (but
    /// upside down) while a video shows in Now Playing, else portrait.
    private val orientationMask: OrientationLock.Mask
        get() {
            if (fullscreen) return if (fullscreenByTap) OrientationLock.Mask.landscape else OrientationLock.Mask.allButUpsideDown
            return if (landscapeAllowed && !rotateBlocked) OrientationLock.Mask.allButUpsideDown else OrientationLock.Mask.portrait
        }

    /// Spotify's "Switch to video" / "Switch to audio".
    fun pick(on: Boolean) {
        if (on && fallbackFor != null) fallbackFor = null
        val s = current ?: return
        if (on == side) return
        Haptics.impact(Haptics.Style.light)
        // An episode only shows or hides its picture: the sound is the same either way.
        if (s.isEpisode == true) {
            episodeWant = on
            return
        }
        // No other version: show or hide the picture this track already is.
        if (s.counterpart == null || on == isVideo) {
            want = on
            return
        }
        if (on) want = true
        switching = on
        scope.launch {
            try { engine?.switchVersion() } catch (_: Throwable) { app?.showToast("Couldn't switch right now") }
            // The queue row flips when the core reports it; until then `switching` holds the side.
            var i = 0
            while (i < 40 && isVideo != on) { delay(100); i += 1 }
            switching = null
        }
    }

    // Telling mpv, whenever anything it depends on moves.

    private data class Wanted(
        val visible: Boolean, val allowed: Boolean, val mask: OrientationLock.Mask,
        val pip: Boolean, val paused: Boolean, val episodeKey: String?,
    )

    private fun wanted(): Wanted {
        val a = allowed
        val npOpen = app?.router?.nowPlayingOpen == true
        val open = npOpen && !(app?.router?.lyricsOpen ?: false) && !(app?.router?.queueOpen ?: false)
        // Someone can see it: Now Playing's box, the mini player (Now Playing closed), or PiP.
        val seen = (foreground && (open || !npOpen)) || pipActive
        val visible = a && showsVideo && hasPicture && seen
        // Which episode's picture to ask the core for, and when to ask again: once it has loaded (an
        // RSS episode's YouTube twin is found while it resolves) and when a rule input moves.
        var key: String? = null
        val s = current
        if (s != null && s.isEpisode == true) {
            val audioOnly = app?.settings?.values?.get(SettingKey.podcastAudioOnly) ?: ""
            key = "${s.videoId}|${app?.player?.loading == true}|$audioOnly|$a"
        }
        return Wanted(visible = visible, allowed = a, mask = orientationMask,
                      pip = visible, paused = app?.player?.paused ?: true, episodeKey = key)
    }

    /// Re-apply now (PiP closing in the background).
    fun reapply() { apply() }

    /// Ask the core for the playing episode's picture (stream: video-pods).
    private fun fetchEpisodeVideo(key: String?) {
        if (key == episodeKey) return
        episodeKey = key
        val s = current
        val core = app?.core
        if (key == null || s == null || core == null) {
            if (key == null) { episodeVideo = null; episodeVideoFor = null }
            return
        }
        val id = s.videoId
        val loading = app?.player?.loading == true
        if (loading && episodeVideoFor != id) { episodeVideo = null; episodeVideoFor = null }
        if (loading) return
        scope.launch {
            // A setting that just moved is written to the core asynchronously: let it land first.
            delay(150)
            if (episodeKey != key) return@launch
            val v = try { core.podcastEpisodeVideo(id) } catch (_: Throwable) { null }
            if (current?.videoId != id) return@launch
            episodeVideo = v
            episodeVideoFor = id
        }
    }

    /// Re-applies on every change of what `wanted()` reads.
    private fun track() {
        tracking?.cancel()
        tracking = scope.launch { snapshotFlow { wanted() }.collect { apply() } }
    }

    /// The picture can't play, the sound can: show the cover and keep playing (Spotify), once.
    private fun fallBackToAudio(offline: Boolean) {
        val id = current?.videoId ?: return
        if (fallbackFor == id) return
        fallbackFor = id
        app?.showToast(if (offline) "Video unavailable offline. Playing audio." else "Video unavailable right now. Playing audio.")
    }

    private fun apply() {
        // The video went away (Now Playing closed, a sheet, an episode without video): collapse.
        if (fullscreen && !landscapeAllowed) return exitFullscreen()
        val w = wanted()
        // The connection dropped with a picture on screen: the sound carries on from the phone
        // (a download) or the stream's buffer; say why the picture went.
        if (lastAllowed == true && !w.allowed && !StreamQuality.shared.online && side && hasPicture &&
            app?.downloads?.offline == false) {
            app?.showToast("Video unavailable offline. Playing audio.")
        }
        fetchEpisodeVideo(w.episodeKey)
        VideoPiP.shared.setEnabled(w.pip)
        VideoPiP.shared.playbackChanged()
        if (w.allowed != lastAllowed) {
            lastAllowed = w.allowed
            applySettings(w.allowed)
        }
        if (w.visible != visible) {
            visible = w.visible
            tell()
            if (!w.visible) frameUp = false
            startPolling(w.visible)
        }
        OrientationLock.set(w.mask)
        // The phone's turns only matter while a video could go full screen.
        val watch = w.mask != OrientationLock.Mask.portrait || fullscreen || rotateBlocked
        try { if (watch) turns?.enable() else { turns?.disable(); deviceLandscape = false } } catch (_: Throwable) {}
    }

    /// mpv hears "visible" only while it has a surface to draw into.
    private fun tell() {
        val on = visible && (surfaceUp || engine?.draws != true)
        if (on == told) return
        told = on
        engine?.setVideoVisible(on)
    }

    /// `MPVTextureView`: its surface was just attached to mpv.
    internal fun surfaceAttached() { surfaceUp = true; tell() }
    /// `MPVTextureView`: its surface is about to die. mpv stops decoding the picture first.
    internal fun surfaceGoing() { surfaceUp = false; tell(); frameUp = false }

    /// The core resolves a video row's picture only with `music_videos` on, and Spotify plays the
    /// song version unless you switch: `videos_first` stays off (else the queue turns to videos).
    private fun applySettings(allowed: Boolean) {
        val core = app?.core ?: return
        scope.launch {
            try { core.setSetting("videos_first", "false") } catch (_: Throwable) {}
            try { core.setSetting("music_videos", if (allowed) "true" else "false") } catch (_: Throwable) {}
        }
    }

    /// While the picture is wanted, watch for its first frame (and again after each track change).
    private fun startPolling(on: Boolean) {
        poll?.cancel()
        if (!on) return
        poll = scope.launch {
            var lastId = current?.videoId
            while (isActive) {
                val id = current?.videoId
                if (id != lastId) { lastId = id; frameUp = false }
                val stats = engine?.videoStats()
                if (stats?.pictureDropped == true) fallBackToAudio(offline = !StreamQuality.shared.online)
                val up = stats?.frameUp ?: false
                if (up != frameUp) frameUp = up
                delay(250)
            }
        }
    }

    fun stats(): VideoFrameStats? = engine?.videoStats()

    /// Emulator checks without touching the screen: `videoAuto` switches to the video as soon as
    /// the playing song has one; `adb shell am broadcast -a app.spotless.video.switch -p <package>`
    /// flips the side and `app.spotless.video.state` prints it (VIDEO_STATE lines, tag SpotlessVideo).
    private fun installTestHooks() {
        // `videoPick <videoId|albumId>`: play that song or video on its own (as a shared link
        // does), or an album from its first track with a music video. Then `videoAuto`.
        val pick = LaunchArguments.string("videoPick")
        val auto = LaunchArguments.bool("videoAuto")
        // stream: video-pods. `videoEpisode <id|first|feed URL>`: play that episode (or the first one
        // of the first followed show, or of that RSS feed) and open Now Playing.
        val episode = LaunchArguments.string("videoEpisode")
        val app = app
        if ((pick == null && !auto && episode == null) || app == null) return installSwitchNotifications()
        scope.launch {
            if (episode != null) {
                var eps: List<PodcastEpisode> = emptyList()
                if (episode == "first") {
                    val show = try { app.core.podcastFollows().firstOrNull() } catch (_: Throwable) { null }
                    if (show != null) eps = try { app.core.podcastShow(show.id, EpisodeSort.newest).episodes } catch (_: Throwable) { emptyList() }
                } else if (BuildConfig.DEBUG && episode.startsWith("http")) {
                    // The feed's own file, not its YouTube version: this check has to work without YouTube.
                    try { app.core.podcastSetYouTubeMatch(false) } catch (_: Throwable) {}
                    eps = try { app.core.podcastShow(episode, EpisodeSort.newest).episodes } catch (_: Throwable) { emptyList() }
                } else {
                    try { eps = listOf(app.core.podcastEpisode(episode)) } catch (_: Throwable) {}
                }
                val e = eps.firstOrNull() ?: run { videoState("episode failed $episode"); return@launch }
                app.player.play(eps.map { it.song }, at = 0, context = PlayContext(kind = PlayContext.Kind.song, id = null, title = e.showTitle))
                var i = 0
                while (i < 40 && app.player.current?.videoId != e.id) { delay(250); i += 1 }
                if (LaunchArguments.string("videoEpisodeOpen") != "0") app.router.nowPlayingOpen = true
                delay(500)
            }
            if (pick != null) {
                if (pick.startsWith("MPRE")) {
                    val a = try { app.core.getAlbum(pick) } catch (_: Throwable) { null } ?: run { videoState("album failed $pick"); return@launch }
                    val at = a.items.indexOfFirst { it.counterpart != null }.let { if (it < 0) 0 else it }
                    app.player.play(a.items, at = at, context = PlayContext(kind = PlayContext.Kind.album, id = pick, title = a.title ?: ""))
                    var i = 0
                    while (i < 40 && app.player.current?.videoId != a.items[at].videoId) { delay(250); i += 1 }
                } else {
                    val s = try { app.core.song(pick) } catch (_: Throwable) { null } ?: run { videoState("pick failed $pick"); return@launch }
                    app.player.playSingle(s)
                    var i = 0
                    while (i < 40 && app.player.current?.videoId != pick) { delay(250); i += 1 }
                }
                app.router.nowPlayingOpen = true
                delay(1000)
            }
            if (!auto) return@launch
            repeat(600) {
                if (canSwitch && !side) { pick(true); return@launch }
                delay(250)
            }
        }
        installSwitchNotifications()
    }

    private fun videoState(s: String) { Log.i("SpotlessVideo", "VIDEO_STATE $s") }

    /// Debug builds: broadcasts stand in for iOS's Darwin notifications.
    private fun installSwitchNotifications() {
        if (!BuildConfig.DEBUG) return
        val ctx = PlaybackBridge.shared.context ?: return
        val filter = IntentFilter()
        for (name in listOf("switch", "state", "pip", "fullscreen")) filter.addAction("app.spotless.video.$name")
        ContextCompat.registerReceiver(ctx, object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                val n = i?.action ?: return
                val v = shared
                if (n.endsWith("switch")) v.pick(!v.side)
                if (n.endsWith("pip")) VideoPiP.shared.toggleByHand()
                if (n.endsWith("fullscreen")) { if (v.fullscreen) v.exitFullscreen() else v.enterFullscreen() }
                val s = v.stats() ?: VideoFrameStats()
                val q = v.app?.player?.queue?.items ?: emptyList()
                videoState("episode=${v.isEpisode} src=${v.episodeSrc?.videoId ?: v.episodeSrc?.url ?: "-"} pip=${v.pipActive} pipPossible=${VideoPiP.shared.possible} " +
                    "id=${v.current?.videoId ?: "-"} twin=${v.current?.counterpart ?: "-"} paired=${q.count { it.counterpart != null }}/${q.size} " +
                    "side=${v.side} isVideo=${v.isVideo} canSwitch=${v.canSwitch} visible=${v.visible} surface=${v.surfaceUp} frameUp=${v.frameUp} " +
                    "mpv=${s.width}x${s.height} hwdec=${s.hwdec} codec=${s.codec} ${VideoHost.shared.stateLine}")
                if (i.getBooleanExtra("mpv", false)) {
                    val names = listOf("current-vo", "current-gpu-context", "hwdec-current", "video-codec", "video-params/pixelformat", "video-out-params/pixelformat", "video-out-params/w", "osd-width", "osd-height", "vo-configured", "vid", "estimated-vf-fps", "frame-drop-count", "decoder-frame-drop-count", "vo-delayed-frame-count", "track-list/count", "gpu-api", "opengl-es", "force-window", "wid", "af", "speed", "tls-ca-file")
                    videoState("mpv " + names.joinToString(" ") { "$it=${CoreLink.ffi?.debugMpvProperty(it)}" } + " " + VideoHost.shared.pixels())
                }
            }
        }, filter, ContextCompat.RECEIVER_EXPORTED)
    }
}

// MARK: the surface

/// The view mpv draws into. Its surface is attached to mpv when it appears and detached, inside
/// the destroy callback, before it dies (mpv must have let go by the time the callback returns;
/// the sound plays on).
class MPVTextureView(context: Context) : TextureView(context), TextureView.SurfaceTextureListener {
    private var surface: Surface? = null

    init {
        surfaceTextureListener = this
        // Not opaque: marked opaque, the compositor showed mpv's frames as plain black (their alpha
        // is not what an opaque layer expects). mpv clears to black itself, so nothing shows through.
        isOpaque = false
        contentDescription = "np-video-layer"
    }

    private val draws: Boolean get() = CoreLink.ffi != null

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        if (!draws) return
        val s = Surface(st)
        surface = s
        val ok = SpotlessNative.attachSurface(s)
        SpotlessNative.surfaceSize(width, height)
        Log.i("SpotlessVideo", "VIDEO_SURFACE attached ${width}x$height ok=$ok")
        if (ok) VideoStore.shared.surfaceAttached()
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        if (surface != null) SpotlessNative.surfaceSize(width, height)
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        val s = surface ?: return true
        surface = null
        VideoStore.shared.surfaceGoing()
        SpotlessNative.detachSurface()
        s.release()
        Log.i("SpotlessVideo", "VIDEO_SURFACE detached")
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
}

/// What a `VideoSurface` puts in the tree. The shared view lives in the box `VideoHost` picks, and
/// fills it.
class VideoBox(context: Context) : FrameLayout(context) {
    var active = false
        set(v) { if (v != field) { field = v; VideoHost.shared.changed(this) } }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        VideoHost.shared.changed(this)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        VideoHost.shared.changed(this)
    }
}

/// Which box shows the picture: the most recently activated box that is in a window. Compose
/// creates, updates and tears down the inline, full-screen and mini-player boxes in whatever order
/// it likes; here a late teardown of the old box can't take the picture from the new one, and a
/// box that joins the window after it was activated still gets it.
class VideoHost private constructor() {
    companion object {
        val shared = VideoHost()
    }

    private val active = ArrayList<WeakReference<VideoBox>>()
    private var view: MPVTextureView? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var pending = false

    fun changed(box: VideoBox) {
        active.removeAll { it.get() == null || it.get() === box }
        if (box.active) active.add(WeakReference(box))
        // Boxes report from inside their own attach and detach, where the tree must not be
        // changed: the picture moves on the next turn of the main loop.
        if (pending) return
        pending = true
        main.post { pending = false; settle() }
    }

    /// The box showing the picture now (tests, PiP's source rectangle).
    val current: VideoBox? get() = view?.parent as? VideoBox

    /// For VIDEO_STATE: a few pixels of what the view holds (is anything but black being drawn).
    internal fun pixels(): String {
        val b = try { view?.getBitmap(64, 36) } catch (_: Throwable) { null } ?: return "pixels=-"
        val at = listOf(8 to 8, 32 to 18, 56 to 28, 16 to 24, 48 to 10)
        return "pixels=" + at.joinToString(",") { (x, y) -> String.format("%06x", b.getPixel(x, y) and 0xffffff) }
    }

    /// For VIDEO_STATE.
    internal val stateLine: String
        get() {
            val v = view
            return "boxes=${active.count { it.get()?.isAttachedToWindow == true }}/${active.size} view=${if (v == null) "-" else "${v.width}x${v.height}"} " +
                "inBox=${v?.parent is VideoBox} available=${v?.isAvailable == true}"
        }

    private fun settle() {
        val target = active.lastOrNull { it.get()?.isAttachedToWindow == true }?.get()
        if (target == null) {
            // Nobody shows the picture: off the tree, so its surface (and mpv's hold on it) goes.
            (view?.parent as? ViewGroup)?.removeView(view)
            return
        }
        // One view per activity: a rebuilt activity gets its own.
        var v = view
        if (v == null || v.context !== target.context) {
            (v?.parent as? ViewGroup)?.removeView(v)
            v = MPVTextureView(target.context)
            view = v
        }
        if (v.parent === target) return
        (v.parent as? ViewGroup)?.removeView(v)
        target.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }
}

/// Asks for the shared picture in this box while `active`. Only one box is active at a time (the Now
/// Playing slot, the full-screen view, or the mini player); `VideoHost` settles any overlap.
///
/// In Picture in Picture the floating window is the whole activity, and only the `pip` surface (the
/// root's `PiPVideoOverlay`) may hold the picture: the boxes under it (Now Playing's slot, or the
/// full-screen view the small landscape window brings up) would otherwise take it and leave the
/// window black.
@Composable
fun VideoSurface(active: Boolean = true, modifier: Modifier = Modifier, pip: Boolean = false) {
    val on = if (VideoStore.shared.pipActive) pip else active
    AndroidView(
        factory = { VideoBox(it) },
        modifier = modifier,
        update = { it.active = on },
        onRelease = { it.active = false },
    )
}

// MARK: orientation

/// Portrait everywhere, except Now Playing with a video showing, where turning the phone (or
/// tapping the video) gives the full-screen video (Spotify). The activity is asked for `mask`
/// (`VideoStore.orientationMask`) through `requestedOrientation`.
object OrientationLock {
    enum class Mask { portrait, landscape, allButUpsideDown }

    var mask: Mask = Mask.portrait
        private set
    private var activity: WeakReference<Activity>? = null

    /// The app's activity was created: it starts in the current mask (portrait).
    fun attach(a: Activity) {
        activity = WeakReference(a)
        apply()
    }

    fun set(m: Mask) {
        if (m == mask) return
        mask = m
        apply()
    }

    /// Turn the screen without the phone turning (full screen from a tap, and back). On Android
    /// the mask itself does it: `landscape` and `portrait` are requests the system follows at once.
    fun rotate(to: Mask) {
        if (to == mask) apply()
    }

    private fun apply() {
        val a = activity?.get() ?: return
        val want = when (mask) {
            Mask.portrait -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            Mask.landscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            // Follows the phone unless the user locked rotation, as iOS does.
            Mask.allButUpsideDown -> ActivityInfo.SCREEN_ORIENTATION_USER
        }
        if (a.requestedOrientation != want) {
            try { a.requestedOrientation = want } catch (_: Throwable) {}
        }
    }
}

// MARK: measurements

/// `videoBench <seconds>`: log the picture's sync and drops once a second (VIDEO_BENCH lines, tag
/// SpotlessVideo), for the engine numbers. CPU is read from outside (`top`).
object VideoBench {
    fun start(seconds: Int, store: VideoStore) {
        CoroutineScope(Dispatchers.Main).launch {
            var t = 0
            var worst = 0.0
            var sum = 0.0
            var n = 0
            while (t < seconds) {
                delay(1000)
                t += 1
                val s = store.stats() ?: continue
                val a = s.avsync
                if (a != null && s.frameUp) { worst = max(worst, abs(a)); sum += abs(a); n += 1 }
                Log.i("SpotlessVideo", String.format(Locale.US, "VIDEO_BENCH t=%d up=%d %dx%d avsync=%s dropped=%d delayed=%d fps=%s hwdec=%s codec=%s",
                    t, if (s.frameUp) 1 else 0, s.width, s.height, a?.let { String.format(Locale.US, "%.4f", it) } ?: "-",
                    s.dropped, s.delayed, s.fps?.let { String.format(Locale.US, "%.2f", it) } ?: "-", s.hwdec, s.codec))
            }
            Log.i("SpotlessVideo", String.format(Locale.US, "VIDEO_BENCH done samples=%d mean_abs_avsync=%.4f worst_abs_avsync=%.4f", n, if (n > 0) sum / n else 0.0, worst))
        }
    }
}
