// Android audio plumbing around the core's player (iOS: docs/research/23-ios-plan.md §2.3):
// - audio focus (`AVAudioSession`'s stand-in): mpv plays through AudioTrack and never asks, so the
//   bridge requests focus when playback starts and follows its loss;
// - the media notification / lock screen / Quick Settings (`MediaSession`), from the core's events;
// - remote commands (headset and Bluetooth buttons, the notification, Android Auto, Wear) back
//   into the core;
// - interruptions (calls, the assistant, alarms: transient focus loss), route changes (headphones
//   out → pause, `ACTION_AUDIO_BECOMING_NOISY`), with mpv's `ao-reload` where its output stalls;
// - what keeps playback alive behind the screen: the foreground service (PlaybackService.kt), a
//   partial wake lock and a Wi-Fi lock while playing.
// Engine-agnostic: works over `CoreClient` (the mock gets a media session too); the real core adds
// `AudioEngineControl` for the output itself, and only it gets the service, focus and locks.
package app.spotless.playback

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaRouter
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.spotless.R
import app.spotless.app.AppModel
import app.spotless.app.LaunchArguments
import app.spotless.app.PlayerStore
import app.spotless.core.AudioEngineControl
import app.spotless.core.CoreEvent
import app.spotless.core.NowPlaying
import app.spotless.design.SavedArt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.Locale
import kotlin.math.abs

class PlaybackBridge private constructor() {
    companion object {
        val shared = PlaybackBridge()

        /// Before the core starts. iOS activates its audio session here; Android has none to
        /// activate (focus is asked for when playback starts), so this only records the route.
        fun configureSession() {
            val b = shared
            val am = b.audio ?: return
            audioTrace("session ready usage=media route=${routeName(am)}")
        }

        fun routeName(am: AudioManager): String =
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).joinToString("+") { typeName(it.type) }.ifEmpty { "none" }

        private fun typeName(t: Int): String = when (t) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "Receiver"
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Headphones"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "BluetoothA2DP"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "BluetoothHFP"
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USBAudio"
            AudioDeviceInfo.TYPE_HDMI -> "HDMI"
            AudioDeviceInfo.TYPE_TELEPHONY -> "Telephony"
            else -> "type$t"
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var context: Context? = null
        private set
    var app: AppModel? = null
        private set
    private val engine: AudioEngineControl? get() = app?.core as? AudioEngineControl
    private var audio: AudioManager? = null
    /// The system's Now Playing (`MPNowPlayingInfoCenter` + `MPRemoteCommandCenter`).
    var session: MediaSessionCompat? = null
        private set
    private var attached = false
    /// The activity on screen, for the notification permission, the orientation and PiP.
    private var activityRef: WeakReference<Activity>? = null
    val activity: Activity? get() = activityRef?.get()
    /// The app is in front (iOS `applicationState != .background`).
    var foreground = false
        private set

    // what the lock screen shows
    private var now: NowPlaying? = null
    internal var paused = true
        private set
    private var duration: Double = 0.0
    private var position: Double = 0.0
    /// Wall clock of the last `position` we published, to tell a seek from normal progress.
    private var publishedAt = System.nanoTime()
    private var publishedPosition: Double = 0.0
    /// Notification covers, current + neighbours (NowPlayingInfo.kt).
    private val art = NowPlayingArtwork { context }
    private var artTask: Job? = null
    private var statePublish: Job? = null
    private var speed: Double = 1.0

    // interruptions
    /// Playing when an interruption began: resume when it ends with "should resume".
    var interruptedWhilePlaying = false
        private set
    /// Focus couldn't be taken back (a call still up): retry on foreground.
    private var pendingReactivation = false
    private var stallCheck: Job? = null
    /// We hold audio focus (iOS: the session is active).
    private var hasFocus = false
    /// The session was ended (the task swiped away while paused, the notification dismissed):
    /// nothing is shown again until something plays.
    private var ended = false

    // MARK: session

    /// Once per process, from `Application.onCreate`.
    fun install(application: Application) {
        context = application
        audio = application.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, b: Bundle?) {
                // The app's own screen (not the debug component gallery).
                if (a is ComponentActivity && !a.javaClass.name.contains(".gallery.")) {
                    activityRef = WeakReference(a)
                    OrientationLock.attach(a)
                    VideoPiP.shared.register(a)
                }
            }
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {
                if (activityRef?.get() === a) activityRef = null
            }
        })
    }

    /// The first screen is up. Called again with a new `AppModel` when the activity was rebuilt
    /// over the running core (the task swiped away while a song played, then reopened): the bridge
    /// keeps its state and talks to the new stores.
    fun attach(app: AppModel) {
        if (this.app === app) return
        this.app = app
        if (attached) {
            // The stores of a rebuilt activity start from the core's snapshot; ours is current.
            updateRemoteAvailability()
            return
        }
        attached = true
        val ctx = context ?: return
        val s = MediaSessionCompat(ctx, "Spotless")
        ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.let {
            s.setSessionActivity(android.app.PendingIntent.getActivity(ctx, 0, it, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT))
        }
        session = s
        // Headphones pulled / Bluetooth gone (iOS: route change, `oldDeviceUnavailable`).
        ContextCompat.registerReceiver(ctx, object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { handleRouteChange(RouteChange.oldDeviceUnavailable) }
        }, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        var first = true
        audio?.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                // Registration itself reports every device already there: not a route change.
                if (first) { first = false; AudioRoute.shared.update(ctx); return }
                if (added.any { it.isSink }) handleRouteChange(RouteChange.newDeviceAvailable)
            }
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                if (removed.any { it.isSink }) handleRouteChange(RouteChange.routeConfigurationChange)
            }
        }, main)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                foreground = true
                checkProxies("foreground")
                didBecomeActive()
            }
            override fun onStop(owner: LifecycleOwner) {
                foreground = false
                log("background (playing=${!paused})")
                resync("background")
            }
        })
        setupRemoteCommands()
        AudioRoute.shared.update(ctx)
        DebugAudio.listen(this)
        // `traceAudio`: a position line every 2 s (the verify script reads these, also in the background).
        if (LaunchArguments.bool("traceAudio")) {
            val tick = object : Runnable {
                override fun run() {
                    val state = if (foreground) "foreground" else "background"
                    log(String.format(Locale.US, "POS t=%.1f pos=%.2f paused=%s app=%s id=%s", System.currentTimeMillis() / 1000.0,
                                      engine?.position ?: position, if (paused) "1" else "0", state, now?.videoId ?: "-"))
                    main.postDelayed(this, 2000)
                }
            }
            main.postDelayed(tick, 2000)
        }
    }

    private fun log(s: String) = audioTrace(s)

    /// A suspended app's listening sockets can be reclaimed, which kills the core's loopback
    /// stream proxies: every track then fails to open. Check (and rebuild) them whenever the app
    /// comes back or focus is taken back. Off the main thread: the check is a blocking connect.
    fun checkProxies(reason: String) {
        val engine = engine ?: return
        scope.launch(Dispatchers.IO) {
            val dead = try { engine.checkProxies(reason) } catch (_: Throwable) { false }
            if (dead) audioTrace("proxy: rebuilt ($reason)")
        }
    }

    // MARK: core events → Now Playing

    /// Called for every core event (AppModel.apply), in order.
    fun handle(ev: CoreEvent) {
        when (ev) {
            is CoreEvent.NowPlayingChanged -> {
                val n = ev.now
                val changed = n.videoId != now?.videoId
                now = n
                if (changed) {
                    position = 0.0; publishedPosition = 0.0
                    duration = NowPlayingInfo.parseClock(n.duration)
                    speed = 1.0
                }
                updateRemoteAvailability()
                publish(if (changed) "track" else "meta")
                if (changed) prefetchNeighbours()
                claimNowPlaying()
            }
            is CoreEvent.Duration -> {
                if (abs(ev.duration - duration) <= 0.5) return
                duration = ev.duration
                publish("duration")
            }
            is CoreEvent.PlaybackState -> {
                val p = ev.paused
                if (p == paused) return
                paused = p
                if (!p) interruptedWhilePlaying = false
                position = engine?.position ?: position
                // Coalesced: at launch mpv reports `playing` while idle and the core corrects it to
                // `paused` a moment later; publishing both flashed the notification for a restored track.
                statePublish?.cancel()
                statePublish = scope.launch {
                    delay(120)
                    publish(if (paused) "pause" else "play")
                }
            }
            is CoreEvent.Position -> {
                position = ev.position
                // Publish only on a jump (seek, restart); the system extrapolates from elapsed + rate.
                val expected = publishedPosition + (if (paused) 0.0 else (System.nanoTime() - publishedAt) / 1e9 * speed)
                if (abs(ev.position - expected) > 1) publish("seek")
            }
            is CoreEvent.PlaybackParams -> {
                speed = ev.effects.speed
                publish("rate")
            }
            is CoreEvent.RatingChanged -> if (ev.videoId == now?.videoId) now = now?.copy(rating = ev.rating)
            is CoreEvent.QueueChanged, is CoreEvent.QueueIndexChanged, is CoreEvent.QueueAppendedRows -> prefetchNeighbours()
            else -> {}
        }
    }

    /// After the stores have applied this event (they run right after the bridge): warm the covers
    /// a skip either way would publish.
    private fun prefetchNeighbours() {
        main.post {
            val p = app?.player ?: return@post
            val near = listOfNotNull(p.next, p.previous)
            for (s in near) SavedArt.know(s.thumbnail, s.videoId)
            art.prefetch(near.map { NowPlayingInfo.artURL(it.thumbnail) })
        }
    }

    /// Cold launch: the core restores the last track paused, possibly before this listener was
    /// attached. Spotify shows that track on the lock screen, paused, right away; so do we.
    fun seed(player: PlayerStore) {
        if (now != null) return
        val n = player.now ?: return
        now = n
        paused = player.paused
        position = player.position
        duration = if (player.duration > 0) player.duration else NowPlayingInfo.parseClock(n.duration)
        updateRemoteAvailability()
        publish("restore")
        prefetchNeighbours()
        claimNowPlaying()
    }

    /// iOS only makes an app the Now Playing app once its session has rendered audio, and plays a
    /// quarter second of silence to claim it for a restored track. Android needs no sound: an
    /// active session with a paused state is enough for the headset's play button to find us.
    /// Once per launch: set by the claim itself, or by any real playback.
    private var claimed = false
    private fun claimNowPlaying() {
        if (engine == null || claimed || now == null) return
        claimed = true
        if (!ended) session?.isActive = true
    }

    private fun publish(reason: String) {
        val s = session ?: return
        val n = now
        if (n == null) {
            s.setMetadata(null)
            s.setPlaybackState(PlaybackStateCompat.Builder().setState(PlaybackStateCompat.STATE_NONE, 0, 0f).build())
            s.isActive = false
            syncSystem()
            return
        }
        val url = NowPlayingInfo.artURL(n.thumbnail)
        SavedArt.know(url, n.videoId)
        val artwork = art.cached(url)
        if (artwork == null && url != null) loadArtwork(url)
        val state = NowPlayingState(now = n, paused = paused, position = position, duration = duration, speed = speed)
        s.setMetadata(NowPlayingInfo.metadata(state, artwork))
        s.setPlaybackState(NowPlayingInfo.playbackState(state, remoteActions, remoteCustomActions))
        if (!paused) { claimed = true; ended = false }
        if (!ended && (claimed || engine == null)) s.isActive = true
        publishedAt = System.nanoTime()
        publishedPosition = position
        log(String.format(Locale.US, "NOWPLAYING reason=%s title=\"%s\" artist=\"%s\" explicit=%s duration=%.1f elapsed=%.1f rate=%.2f artwork=%s state=%s",
                          reason, n.title, NowPlayingInfo.artistLine(n), if (n.explicit == true) "1" else "0", duration, position,
                          if (paused) 0.0 else speed, if (artwork == null) "no" else "yes", if (paused) "paused" else "playing"))
        syncSystem()
    }

    /// Republish the real clock (after a long background, an unlock, a stall): the system only
    /// extrapolates from the last elapsed + rate.
    fun resync(reason: String) {
        if (now == null) return
        engine?.position?.let { p -> if (p > 0 || position == 0.0) position = p }
        publish(reason)
    }

    private fun loadArtwork(url: String) {
        artTask?.cancel()
        artTask = scope.launch {
            if (art.load(url) == null) return@launch
            if (NowPlayingInfo.artURL(now?.thumbnail) == url) publish("artwork")
        }
    }

    // MARK: what the notification reads (PlaybackService.kt)

    internal val nowState: NowPlayingState?
        get() = now?.let { NowPlayingState(now = it, paused = paused, position = position, duration = duration, speed = speed) }
    internal val artworkNow: Bitmap? get() = art.cached(NowPlayingInfo.artURL(now?.thumbnail))
    internal val episodeNow: Boolean get() = now?.isEpisode ?: (app?.player?.current?.isEpisode == true)
    internal val sessionEnded: Boolean get() = ended

    // MARK: service, focus, locks (what iOS gets from its audio session and background mode)

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    /// Follows every publish. Playing: focus, the locks that keep the stream coming with the screen
    /// off, and the foreground service. Paused: the locks go, the notification stays.
    private fun syncSystem() {
        val ctx = context ?: return
        if (engine == null) return
        val playing = now != null && !paused
        if (playing) {
            if (!requestFocus()) {
                // A call is up: don't play over it (iOS refuses to start the session).
                log("audio focus refused: staying paused")
                setPaused(true)
                return
            }
            holdLocks(ctx, true)
            askForNotifications()
        } else {
            holdLocks(ctx, false)
        }
        PlaybackService.sync(ctx)
    }

    private fun holdLocks(ctx: Context, on: Boolean) {
        if (on) {
            if (wakeLock == null) {
                wakeLock = (ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager)
                    ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "spotless:playback")?.apply { setReferenceCounted(false) }
                @Suppress("DEPRECATION")
                wifiLock = (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
                    ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "spotless:playback")?.apply { setReferenceCounted(false) }
            }
            try { if (wakeLock?.isHeld == false) wakeLock?.acquire() } catch (_: Throwable) {}
            try { if (wifiLock?.isHeld == false) wifiLock?.acquire() } catch (_: Throwable) {}
        } else {
            try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Throwable) {}
            try { if (wifiLock?.isHeld == true) wifiLock?.release() } catch (_: Throwable) {}
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change -> handleFocus(change) }
    private val focusRequest: AudioFocusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            // Ducking (a navigation prompt, a notification sound) is the system's: it lowers us
            // itself, as iOS does, and the listener hears nothing.
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener(focusListener, main)
            .build()
    }

    private fun requestFocus(): Boolean {
        if (hasFocus) return true
        val am = audio ?: return true
        hasFocus = am.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (hasFocus) log("audio focus gained")
        return hasFocus
    }

    private fun abandonFocus() {
        if (!hasFocus) return
        hasFocus = false
        audio?.abandonAudioFocusRequest(focusRequest)
    }

    /// Focus changes are Android's interruptions: a transient loss (a call, the assistant, an
    /// alarm) is `.began`, and getting focus back is `.ended` with `shouldResume`. A permanent loss
    /// (another player started) is `.began` with no end: stay paused until the user plays.
    internal fun handleFocus(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                hasFocus = false
                handleInterruption(Interruption.Began("loss"))
                interruptedWhilePlaying = false
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                hasFocus = false
                handleInterruption(Interruption.Began("transient"))
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasFocus = true
                handleInterruption(Interruption.Ended(shouldResume = true))
            }
            else -> {} // AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK: the system ducks.
        }
    }

    /// The notification permission (Android 13+), asked once at the first play, where the
    /// notification first matters. Refused, playback and the session work all the same.
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < 33) return
        val ctx = context ?: return
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        if (LaunchArguments.contains("-uitest") || LaunchArguments.string("deeplink") != null) return
        val prefs = ctx.getSharedPreferences("playback", Context.MODE_PRIVATE)
        if (prefs.getBoolean("asked_notifications", false)) return
        val a = activity ?: return
        if (!foreground) return
        prefs.edit().putBoolean("asked_notifications", true).apply()
        try { ActivityCompat.requestPermissions(a, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4711) } catch (_: Throwable) {}
    }

    /// Where iOS would stop being the Now Playing app: the task was swiped away while paused (iOS
    /// kills the app), or the paused notification was dismissed. Nothing is shown and nothing is
    /// held until something plays again.
    internal fun endSession(reason: String) {
        val ctx = context ?: return
        log("session ended ($reason)")
        ended = true
        interruptedWhilePlaying = false
        pendingReactivation = false
        if (!paused) setPaused(true)
        abandonFocus()
        holdLocks(ctx, false)
        session?.isActive = false
        PlaybackService.sync(ctx)
    }

    // MARK: remote commands

    private var remoteActions: Long = 0
    private var remoteCustomActions: List<PlaybackStateCompat.CustomAction> = emptyList()

    private fun setupRemoteCommands() {
        session?.setCallback(object : MediaSessionCompat.Callback() {
            override fun onPlay() { remote("play") { if (it.paused) RemoteAction.Toggle else RemoteAction.None } }
            override fun onPause() { remote("pause") { if (it.paused) RemoteAction.None else RemoteAction.Toggle } }
            override fun onStop() { remote("pause") { if (it.paused) RemoteAction.None else RemoteAction.Toggle } }
            override fun onSkipToNext() { remote("next") { RemoteAction.Next } }
            override fun onSkipToPrevious() { remote("previous") { RemoteAction.Previous } }
            override fun onSeekTo(pos: Long) { remote("seek ${pos / 1000}") { RemoteAction.Seek(pos / 1000.0) } }
            override fun onFastForward() { remote("skip+15") { RemoteAction.Relative(15.0) } }
            override fun onRewind() { remote("skip-15") { RemoteAction.Relative(-15.0) } }
            override fun onCustomAction(action: String?, extras: Bundle?) {
                when (action) {
                    "skip+15" -> remote("skip+15") { RemoteAction.Relative(15.0) }
                    "skip-15" -> remote("skip-15") { RemoteAction.Relative(-15.0) }
                }
            }
        }, main)
        // Spotify's notification shows previous / play-pause / next only: no like, repeat or
        // shuffle (those actions are simply never offered).
        MPRemoteDispatch.handlers[MPRemoteDispatch.Cmd.toggle] = { remote("toggle") { RemoteAction.Toggle } }
        MPRemoteDispatch.handlers[MPRemoteDispatch.Cmd.next] = { remote("next") { RemoteAction.Next } }
        updateRemoteAvailability()
    }

    /// Music: previous / next. Episodes: ±15 s skips in their place, like Spotify. A live broadcast
    /// has nothing to scrub.
    private fun updateRemoteAvailability() {
        val episode = episodeNow
        var a = PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or PlaybackStateCompat.ACTION_PLAY_PAUSE
        a = a or if (episode) PlaybackStateCompat.ACTION_FAST_FORWARD or PlaybackStateCompat.ACTION_REWIND
                 else PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
        if (now?.live != true) a = a or PlaybackStateCompat.ACTION_SEEK_TO
        remoteActions = a
        // Android 13+ draws the notification's buttons from the session: the ±15 s pair takes the
        // previous / next slots.
        remoteCustomActions = if (!episode) emptyList() else listOf(
            PlaybackStateCompat.CustomAction.Builder("skip-15", "Back 15 seconds", R.drawable.ph_arrow_counter_clockwise).build(),
            PlaybackStateCompat.CustomAction.Builder("skip+15", "Forward 15 seconds", R.drawable.ph_arrow_clockwise).build(),
        )
    }

    sealed class RemoteAction {
        data object None : RemoteAction()
        data object Toggle : RemoteAction()
        data object Next : RemoteAction()
        data object Previous : RemoteAction()
        data class Seek(val t: Double) : RemoteAction()
        data class Relative(val d: Double) : RemoteAction()
    }

    /// False when there is nothing to act on (iOS: `.noActionableNowPlayingItem` / `.commandFailed`).
    internal fun remote(name: String, decide: (PlaybackBridge) -> RemoteAction): Boolean {
        val app = app ?: return false
        if (now == null) { log("remote $name: nothing playing"); return false }
        val action = decide(this)
        log("remote $name")
        val core = app.core
        when (action) {
            RemoteAction.None -> {}
            RemoteAction.Toggle -> {
                // Don't wait for the event: the lock screen should flip at once.
                paused = !paused; position = engine?.position ?: position
                if (!paused) interruptedWhilePlaying = false
                app.player.paused = paused
                publish(if (paused) "pause" else "play")
                scope.launch { try { core.togglePause() } catch (_: Throwable) {} }
            }
            RemoteAction.Next -> { app.player.lastDirection = 1; scope.launch { try { core.nextTrack() } catch (_: Throwable) {} } }
            RemoteAction.Previous -> { app.player.lastDirection = -1; scope.launch { try { core.prevTrack() } catch (_: Throwable) {} } }
            is RemoteAction.Seek -> {
                position = action.t; publish("seek")
                scope.launch { try { core.seek(position = action.t) } catch (_: Throwable) {} }
            }
            is RemoteAction.Relative -> scope.launch { try { core.seekRelative(action.d) } catch (_: Throwable) {} }
        }
        return true
    }

    // MARK: interruptions, routes, resets

    sealed class Interruption {
        data class Began(val reason: String) : Interruption()
        data class Ended(val shouldResume: Boolean) : Interruption()
    }

    fun handleInterruption(info: Interruption) {
        when (info) {
            is Interruption.Began -> {
                log("interruption began (reason=${info.reason}, playing=${!paused})")
                if (!paused) {
                    interruptedWhilePlaying = true
                    setPaused(true)
                }
            }
            is Interruption.Ended -> {
                log("interruption ended (shouldResume=${info.shouldResume}, wasPlaying=$interruptedWhilePlaying)")
                if (!info.shouldResume || !interruptedWhilePlaying) {
                    interruptedWhilePlaying = false
                    return
                }
                resumeAfterInterruption()
            }
        }
    }

    /// Take focus back and play. iOS also reopens mpv's AudioUnit here; an AudioTrack survives an
    /// interruption, so there is nothing to reopen. Focus can still be refused (the call isn't
    /// really over): retry when foregrounded.
    private fun resumeAfterInterruption() {
        if (!requestFocus()) {
            log("reactivate failed; retry on foreground")
            pendingReactivation = true
            return
        }
        pendingReactivation = false
        checkProxies("session-activated")
        interruptedWhilePlaying = false
        if (paused) setPaused(false)
        log("resumed after interruption")
    }

    private fun didBecomeActive() {
        checkProxies("active")
        resync("foreground")
        if (pendingReactivation) {
            log("foreground: retrying the deferred resume")
            resumeAfterInterruption()
        } else if (interruptedWhilePlaying && audio?.isMusicActive == false) {
            // The focus gain sometimes never arrives. Don't start audio on our own; just make sure
            // the output is usable when the user taps play.
            // The flag stays: a late gain for this same interruption still resumes, and playing by
            // hand clears it.
            log("foreground: interruption end not seen yet; staying paused")
        }
    }

    enum class RouteChange { newDeviceAvailable, oldDeviceUnavailable, routeConfigurationChange }

    fun handleRouteChange(reason: RouteChange) {
        val ctx = context ?: return
        log("route change reason=${reason.name} to=${audio?.let { routeName(it) } ?: "?"}")
        AudioRoute.shared.update(ctx)
        when (reason) {
            RouteChange.oldDeviceUnavailable -> {
                // Headphones pulled / Bluetooth gone: pause, never blast the speaker (Apple, Spotify).
                if (!paused) { setPaused(true); log("paused: old device unavailable") }
            }
            RouteChange.newDeviceAvailable, RouteChange.routeConfigurationChange -> checkStall()
        }
    }

    /// After a new route: if the clock doesn't move within 1.5 s while playing, reopen the output.
    private fun checkStall() {
        stallCheck?.cancel()
        val engine = engine ?: return
        if (paused) return
        val start = engine.position
        stallCheck = scope.launch {
            delay(1500)
            if (paused) return@launch
            if (abs(engine.position - start) < 0.2) {
                log("output stalled on the new route: ao-reload")
                engine.aoReload()
            }
        }
    }

    /// iOS: `mediaServicesWereResetNotification`. Android's audio server restarts under an
    /// AudioTrack without telling apps; this is the same repair on request (the debug menu).
    fun handleMediaServicesReset() {
        log("media services were reset: rebuilding mpv's output")
        configureSession()
        engine?.aoReload()
        setupRemoteCommands()
        publish("reset")
    }

    private fun setPaused(p: Boolean) {
        val app = app ?: return
        if (p == paused) return
        paused = p
        position = engine?.position ?: position
        app.player.paused = p
        publish(if (p) "pause" else "play")
        scope.launch { try { app.core.togglePause() } catch (_: Throwable) {} }
    }

    // MARK: helpers

    /// For the debug menu and logs.
    val stateLine: String
        get() = "now=${now?.title ?: "-"} paused=$paused pos=${String.format(Locale.US, "%.1f", engine?.position ?: position)} " +
            "interrupted=$interruptedWhilePlaying focus=$hasFocus route=${audio?.let { routeName(it) } ?: "?"}"

    internal fun dump(reason: String): String =
        NowPlayingInfo.dump(reason, session, "focus=${if (hasFocus) 1 else 0} service=${if (PlaybackService.running) 1 else 0} " +
            "route=${audio?.let { routeName(it) } ?: "?"} app=${if (foreground) "active" else "background"}")
}

/// Where the audio goes, for the player chrome (Spotify: when the output isn't the phone, the
/// mini player's second line becomes the device name in accent and the devices glyph turns accent).
class AudioRoute private constructor() {
    companion object {
        val shared = AudioRoute()

        /// The selected route's name when it isn't part of the phone ("Living Room", "Pixel Buds").
        fun externalName(route: MediaRouter.RouteInfo?): String? {
            if (route == null) return null
            val external = route.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_BLUETOOTH ||
                route.playbackType == MediaRouter.RouteInfo.PLAYBACK_TYPE_REMOTE
            if (!external) return null
            val name = route.name?.toString()?.trim() ?: ""
            if (name.isNotEmpty()) return name
            return if (route.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_BLUETOOTH) "Bluetooth" else "External device"
        }
    }

    /// The output's name when it isn't the phone itself (Bluetooth, Cast, a remote route);
    /// null on the built-in speaker, the earpiece and wired headphones.
    var externalName: String? by mutableStateOf(null)
        private set
    private var live: String? = null
    /// Tests and screenshots: pretend the output is this device (`fakeRoute "Kitchen"`).
    var fake: String? = LaunchArguments.string("fakeRoute")?.takeIf { it.isNotEmpty() }
        set(v) { field = v; externalName = v ?: live }

    init { externalName = fake }

    fun update(context: Context) {
        live = try {
            val mr = context.getSystemService(Context.MEDIA_ROUTER_SERVICE) as? MediaRouter
            externalName(mr?.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO))
        } catch (_: Throwable) { null }
        if (fake == null) fake = LaunchArguments.string("fakeRoute")?.takeIf { it.isNotEmpty() }
        externalName = fake ?: live
    }
}

/// The system output switcher (Bluetooth, Cast): Android's stand-in for Spotify Connect's device list.
object RoutePicker {
    fun show(context: Context) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                if (android.media.MediaRouter2.getInstance(context).showSystemOutputSwitcher()) return
            }
            if (Build.VERSION.SDK_INT >= 31) {
                context.sendBroadcast(Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG")
                    .setPackage("com.android.systemui").putExtra("package_name", context.packageName))
                return
            }
            if (Build.VERSION.SDK_INT >= 29) {
                context.startActivity(Intent("com.android.settings.panel.action.MEDIA_OUTPUT")
                    .putExtra("com.android.settings.panel.extra.PACKAGE_NAME", context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            }
            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) {}
    }
}

/// Make this (the devices glyph) open the system output switcher.
fun Modifier.routePickerOverlay(): Modifier = composed {
    val context = LocalContext.current
    this.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { RoutePicker.show(context) }
        .semantics { contentDescription = "Connect to a device" }
}
