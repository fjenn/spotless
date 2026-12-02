// Engine comparison only, never in the product path. On iOS this measures option (b) of
// docs/streams/ios-video.md: an AVPlayer on the same loopback video stream, muted and slaved to
// mpv's audio clock (`-avProbe <seconds>`). That comparison settled the engine for both phones (mpv
// draws its own picture), and there is no AVPlayer here to run it against, so on Android the
// argument is only acknowledged: the numbers for mpv's own picture come from `videoBench`.
package app.spotless.playback

import android.util.Log
import app.spotless.app.AppModel
import app.spotless.app.LaunchArguments

object VideoEngineProbe {
    fun startIfAsked(@Suppress("UNUSED_PARAMETER") app: AppModel) {
        val secs = LaunchArguments.integer("avProbe") ?: return
        if (secs <= 0) return
        log("not available on Android (no second engine to compare): use videoBench $secs")
    }

    private fun log(s: String) { Log.i("SpotlessVideo", "AVPROBE $s") }
}
