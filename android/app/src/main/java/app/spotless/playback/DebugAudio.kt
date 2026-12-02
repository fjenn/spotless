// Synthetic audio events for tests (iOS plan §6 "Interruptions/route changes"): the emulator can't
// place a call or unplug headphones on cue, so these run PlaybackBridge's own handlers with the
// values the system would deliver.
//
// Triggers: the Debug menu (spotless://debug), or from the command line in a debug build:
//   adb shell am broadcast -a app.spotless.debug.interruption-began -p app.spotlessmusic.android
// Names: interruption-began, interruption-ended-resume, interruption-ended, route-old-unavailable,
// route-new-available, media-reset, remote-toggle, remote-next, seek-near-end, state, np-dump,
// kill-proxy, kill-proxy-on-load.
// In any build: `spotless://debug?audio=<name>`.
package app.spotless.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.spotless.BuildConfig
import app.spotless.core.AudioEngineControl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

object DebugAudio {
    enum class Action(val rawValue: String) {
        interruptionBegan("interruption-began"),
        interruptionEndedResume("interruption-ended-resume"),
        interruptionEnded("interruption-ended"),
        routeOldUnavailable("route-old-unavailable"),
        routeNewAvailable("route-new-available"),
        mediaReset("media-reset"),
        remoteToggle("remote-toggle"),
        remoteNext("remote-next"),
        seekNearEnd("seek-near-end"),
        state("state"),
        npDump("np-dump"),
        killProxy("kill-proxy"),
        killProxyOnLoad("kill-proxy-on-load");

        val id: String get() = rawValue
        val title: String
            get() = when (this) {
                interruptionBegan -> "Interruption began"
                interruptionEndedResume -> "Interruption ended (should resume)"
                interruptionEnded -> "Interruption ended (no resume)"
                routeOldUnavailable -> "Route: headphones unplugged"
                routeNewAvailable -> "Route: new device"
                mediaReset -> "Media services reset"
                remoteToggle -> "Remote: play/pause"
                remoteNext -> "Remote: next track"
                seekNearEnd -> "Seek to 10 s before the end"
                state -> "Log state"
                npDump -> "Log system Now Playing"
                killProxy -> "Kill the stream proxies (as the system does when suspended)"
                killProxyOnLoad -> "Kill the audio proxy after the next load"
            }

        companion object {
            fun of(rawValue: String): Action? = entries.firstOrNull { it.rawValue == rawValue }
        }
    }

    fun fire(a: Action) {
        val bridge = PlaybackBridge.shared
        audioTrace("debug: ${a.rawValue}")
        when (a) {
            // A call, the assistant: transient focus loss, then focus back.
            Action.interruptionBegan -> bridge.handleFocus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            Action.interruptionEndedResume -> bridge.handleFocus(AudioManager.AUDIOFOCUS_GAIN)
            Action.interruptionEnded -> bridge.handleInterruption(PlaybackBridge.Interruption.Ended(shouldResume = false))
            // `ACTION_AUDIO_BECOMING_NOISY` is the system's to send; this is what its receiver calls.
            Action.routeOldUnavailable -> bridge.handleRouteChange(PlaybackBridge.RouteChange.oldDeviceUnavailable)
            Action.routeNewAvailable -> bridge.handleRouteChange(PlaybackBridge.RouteChange.newDeviceAvailable)
            Action.mediaReset -> bridge.handleMediaServicesReset()
            Action.remoteToggle -> MPRemoteDispatch.send(MPRemoteDispatch.Cmd.toggle)
            Action.remoteNext -> MPRemoteDispatch.send(MPRemoteDispatch.Cmd.next)
            Action.seekNearEnd -> {
                val app = bridge.app
                if (app != null && app.player.duration > 15) {
                    val t = app.player.duration - 10
                    CoroutineScope(Dispatchers.Main).launch { try { app.core.seek(position = t) } catch (_: Throwable) {} }
                }
            }
            Action.state -> audioTrace("state: ${bridge.stateLine}")
            Action.npDump -> audioTrace(bridge.dump("debug"))
            Action.killProxy -> (bridge.app?.core as? AudioEngineControl)?.killProxies()
            Action.killProxyOnLoad -> (bridge.app?.core as? AudioEngineControl)?.killProxyOnNextLoad()
        }
    }

    /// Broadcast triggers (`am broadcast -a app.spotless.debug.<name>`), debug builds only.
    fun listen(@Suppress("UNUSED_PARAMETER") bridge: PlaybackBridge) {
        if (!BuildConfig.DEBUG) return
        val ctx = bridge.context ?: return
        val prefix = "app.spotless.debug."
        val filter = IntentFilter()
        for (a in Action.entries) filter.addAction(prefix + a.rawValue)
        ContextCompat.registerReceiver(ctx, object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                val a = i?.action?.removePrefix(prefix)?.let { Action.of(it) } ?: return
                fire(a)
            }
        }, filter, ContextCompat.RECEIVER_EXPORTED)
    }
}

/// Fires the same handlers the notification and a headset would.
object MPRemoteDispatch {
    enum class Cmd { toggle, next }
    val handlers = HashMap<Cmd, () -> Unit>()
    fun send(c: Cmd): Boolean {
        val h = handlers[c] ?: return false
        h()
        return true
    }
}

/// spotless://debug: the buttons, plus the live state line.
@Composable
fun DebugAudioMenu(dismiss: () -> Unit) {
    var state by remember { mutableStateOf(PlaybackBridge.shared.stateLine) }
    val text = TextStyle(color = Color.White, fontSize = 16.sp)
    val header = TextStyle(color = Color(0xFFB3B3B3), fontSize = 13.sp, fontWeight = FontWeight.Bold)
    Column(Modifier.fillMaxSize().background(Color(0xFF121212)).systemBarsPadding().verticalScroll(rememberScrollState())) {
        BasicText("Debug", style = text.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold), modifier = Modifier.padding(16.dp))
        BasicText("AUDIO SESSION", style = header, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        for (a in DebugAudio.Action.entries) {
            BasicText(a.title, style = text, modifier = Modifier.fillMaxWidth().testTag("debug-${a.rawValue}")
                .clickable { DebugAudio.fire(a); state = PlaybackBridge.shared.stateLine }.padding(horizontal = 16.dp, vertical = 12.dp))
        }
        BasicText("STATE", style = header, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        BasicText(state, style = text.copy(fontSize = 13.sp, fontFamily = FontFamily.Monospace), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        BasicText("Done", style = text.copy(fontWeight = FontWeight.Bold), modifier = Modifier.fillMaxWidth().testTag("debug-done")
            .clickable { dismiss() }.padding(16.dp))
    }
}
