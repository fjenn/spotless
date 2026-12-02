// Picture in Picture for videos (iOS: stream video-pods): leave the app with a video showing (a
// video podcast or a music video) and the picture keeps playing in a floating window; close it and
// the sound carries on alone.
//
// iOS can't hand mpv's Metal output to PiP, so it pulls frames out of mpv and feeds them to an
// `AVSampleBufferDisplayLayer`. Android's Picture in Picture shows the activity itself, shrunk: mpv
// keeps drawing into the same surface, and none of that frame path exists here (`setVideoPip` and
// `pipFrame` are never called). What is left is when PiP may start and what happens around it:
// - a video is showing and playing → the activity may enter PiP on leaving the app (Android 12+:
//   `setAutoEnterEnabled`; before: `onUserLeaveHint`), from the video's rectangle, at 16:9;
// - in PiP, `VideoStore.pipActive` is on and the root shows only the picture (`PiPVideoOverlay`);
// - play / pause / skip in the window are the media session's (PlaybackBridge.kt): the system
//   draws them for an activity in PiP with an active session;
// - expanded: back to Now Playing. Closed: the picture goes, the sound carries on.
package app.spotless.playback

import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import androidx.lifecycle.Lifecycle
import app.spotless.app.PlayerStore
import java.lang.ref.WeakReference

class VideoPiP private constructor() {
    companion object {
        val shared = VideoPiP()
    }

    private var activity: WeakReference<ComponentActivity>? = null
    private var store: VideoStore? = null
    private var player: PlayerStore? = null
    private var engine: VideoEngine? = null
    private var openNowPlaying: (() -> Unit)? = null
    private var enabled = false
    private var lastParams: Triple<Boolean, Rect?, Boolean>? = null

    /// The app's activity was created (PlaybackBridge's activity callbacks).
    fun register(a: ComponentActivity) {
        activity = WeakReference(a)
        lastParams = null
        a.addOnPictureInPictureModeChangedListener(Consumer<PictureInPictureModeChangedInfo> { info ->
            if (activity?.get() !== a) return@Consumer
            if (info.isInPictureInPictureMode) started()
            // Expanded, the activity is on screen again; closed, it was stopped first.
            else stopped(restored = a.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        })
        // Before Android 12 there is no automatic entry: Home with a video playing asks for it.
        a.addOnUserLeaveHintListener {
            if (Build.VERSION.SDK_INT < 31 && auto) enter()
        }
        apply()
    }

    fun attach(store: VideoStore, player: PlayerStore, engine: VideoEngine?, openNowPlaying: () -> Unit) {
        this.store = store
        this.player = player
        this.engine = engine
        this.openNowPlaying = openNowPlaying
    }

    /// A video is showing: PiP may start (automatically, on leaving the app). Off: no PiP.
    fun setEnabled(on: Boolean) {
        if (on == enabled) return
        enabled = on
        apply()
    }

    /// The play state moved: PiP only starts on its own while the video plays (as AVKit's
    /// automatic start does); its buttons follow the media session.
    fun playbackChanged() { apply() }

    private val supported: Boolean
        get() = activity?.get()?.packageManager?.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) == true
    val possible: Boolean get() = enabled && supported
    /// Leaving the app now would start PiP.
    private val auto: Boolean get() = possible && player?.paused == false && engine?.draws == true

    private fun params(): PictureInPictureParams {
        val b = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
        sourceRect()?.let { b.setSourceRectHint(it) }
        if (Build.VERSION.SDK_INT >= 31) {
            b.setAutoEnterEnabled(auto)
            b.setSeamlessResizeEnabled(true)
        }
        return b.build()
    }

    /// Where the picture is on screen, for the transition into the floating window.
    private fun sourceRect(): Rect? {
        val box = VideoHost.shared.current ?: return null
        val r = Rect()
        return if (box.getGlobalVisibleRect(r) && !r.isEmpty) r else null
    }

    private fun apply() {
        val a = activity?.get() ?: return
        if (!supported) return
        val key = Triple(auto, sourceRect(), enabled)
        if (key == lastParams) return
        lastParams = key
        try { a.setPictureInPictureParams(params()) } catch (_: Throwable) {}
    }

    private fun enter() {
        val a = activity?.get() ?: return
        try { a.enterPictureInPictureMode(params()) } catch (e: Throwable) { Log.i("SpotlessVideo", "VIDEO_PIP failed ${e.message}") }
    }

    /// For the emulator check (`am broadcast -a app.spotless.video.pip`): start PiP by hand, or
    /// bring the app back from it.
    fun toggleByHand() {
        val a = activity?.get() ?: return
        if (!supported) {
            Log.i("SpotlessVideo", "VIDEO_PIP unsupported here")
            return
        }
        if (a.isInPictureInPictureMode) {
            a.startActivity(android.content.Intent(a, a.javaClass).addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        } else enter()
    }

    private fun started() {
        store?.pipActive = true
        Log.i("SpotlessVideo", "VIDEO_PIP started")
    }

    private fun stopped(restored: Boolean) {
        store?.pipActive = false
        // Closed with the app in the background: the picture is hidden (mpv stops decoding it).
        store?.reapply()
        if (restored) openNowPlaying?.invoke()
        Log.i("SpotlessVideo", "VIDEO_PIP stopped restored=$restored")
    }
}

/// In Picture in Picture the floating window is the whole activity: the root puts this on top of
/// everything, and it shows the picture alone while `VideoStore.pipActive`.
@Composable
fun PiPVideoOverlay() {
    if (!VideoStore.shared.pipActive) return
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        VideoSurface(active = true, modifier = Modifier.fillMaxSize(), pip = true)
    }
}
