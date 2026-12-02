// Not a Swift file: what iOS gives an app through `UIBackgroundModes: audio` and draws itself from
// `MPNowPlayingInfoCenter`. On Android the app has to run a foreground service (type
// `mediaPlayback`) to keep playing behind the screen, with the screen off, in Doze, and after its
// task was swiped away, and it posts the media notification itself.
//
// The service owns nothing but the notification: the session, the state and every decision are
// `PlaybackBridge`'s (one per process, like the core), which calls `sync` after each publish.
// - playing: foreground, the notification ongoing;
// - paused: the notification stays (play resumes from it, as from the iOS lock screen); after ten
//   minutes the service leaves the foreground so the system may reclaim the app, as iOS suspends it;
// - nothing playing, or the session ended (task swiped away while paused, notification dismissed):
//   the service stops and the notification goes.
package app.spotless.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.spotless.R

class PlaybackService : Service() {
    companion object {
        private const val CHANNEL = "playback"
        private const val ID = 1
        private const val PAUSED_FOREGROUND_MS = 10 * 60 * 1000L
        private const val A_TOGGLE = "app.spotless.playback.TOGGLE"
        private const val A_NEXT = "app.spotless.playback.NEXT"
        private const val A_PREVIOUS = "app.spotless.playback.PREVIOUS"
        private const val A_BACK = "app.spotless.playback.BACK15"
        private const val A_FORWARD = "app.spotless.playback.FORWARD15"
        private const val A_DISMISSED = "app.spotless.playback.DISMISSED"

        private var instance: PlaybackService? = null
        private var starting = false
        val running: Boolean get() = instance != null

        /// After every publish (main thread): start, refresh or stop the service to match.
        fun sync(context: Context) {
            val b = PlaybackBridge.shared
            instance?.let { it.refresh(); return }
            val st = b.nowState
            if (st == null || st.paused || b.sessionEnded || starting) return
            starting = true
            try {
                ContextCompat.startForegroundService(context, Intent(context, PlaybackService::class.java))
            } catch (e: Throwable) {
                // Started from the background without an exemption: the sound still plays for as
                // long as the process lives; the next start in front brings the service up.
                starting = false
                audioTrace("service start refused: ${e.javaClass.simpleName}")
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var inForeground = false
    private val demote = Runnable {
        if (PlaybackBridge.shared.paused && inForeground) {
            audioTrace("service: paused for a while, leaving the foreground")
            stopForeground(STOP_FOREGROUND_DETACH)
            inForeground = false
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        starting = false
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Playback", NotificationManager.IMPORTANCE_LOW).apply {
                description = "What's playing, with play, pause and skip"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            })
        }
        audioTrace("service created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val b = PlaybackBridge.shared
        // `startForegroundService` must be answered with `startForeground`, whatever the state.
        if (!inForeground && intent?.action == null) goForeground(build())
        when (intent?.action) {
            A_TOGGLE -> b.remote("toggle") { PlaybackBridge.RemoteAction.Toggle }
            A_NEXT -> b.remote("next") { PlaybackBridge.RemoteAction.Next }
            A_PREVIOUS -> b.remote("previous") { PlaybackBridge.RemoteAction.Previous }
            A_BACK -> b.remote("skip-15") { PlaybackBridge.RemoteAction.Relative(-15.0) }
            A_FORWARD -> b.remote("skip+15") { PlaybackBridge.RemoteAction.Relative(15.0) }
            A_DISMISSED -> b.endSession("notification dismissed")
        }
        refresh()
        return START_NOT_STICKY
    }

    /// The task was swiped away. Playing: carry on (the notification is the way back and the way
    /// to pause). Paused: iOS would have killed the app; end the session.
    override fun onTaskRemoved(rootIntent: Intent?) {
        val b = PlaybackBridge.shared
        audioTrace("task removed (playing=${!b.paused})")
        if (b.paused) b.endSession("task removed while paused")
    }

    override fun onDestroy() {
        main.removeCallbacks(demote)
        if (instance === this) instance = null
        audioTrace("service destroyed")
        super.onDestroy()
    }

    internal fun refresh() {
        val b = PlaybackBridge.shared
        val st = b.nowState
        if (st == null || b.sessionEnded) {
            main.removeCallbacks(demote)
            stopForeground(STOP_FOREGROUND_REMOVE)
            inForeground = false
            getSystemService(NotificationManager::class.java).cancel(ID)
            stopSelf()
            return
        }
        val n = build()
        if (!st.paused) {
            main.removeCallbacks(demote)
            goForeground(n)
        } else {
            notify(n)
            if (inForeground) {
                main.removeCallbacks(demote)
                main.postDelayed(demote, PAUSED_FOREGROUND_MS)
            }
        }
    }

    private fun goForeground(n: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            else startForeground(ID, n)
            inForeground = true
        } catch (e: Throwable) {
            // Resumed in the background without an exemption (Android 12+): show it anyway.
            audioTrace("foreground refused: ${e.javaClass.simpleName}")
            notify(n)
        }
    }

    private fun notify(n: Notification) {
        try { getSystemService(NotificationManager::class.java).notify(ID, n) } catch (_: Throwable) {}
    }

    private fun action(name: String, code: Int): PendingIntent =
        PendingIntent.getService(this, code, Intent(this, PlaybackService::class.java).setAction(name),
                                 PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /// Spotify's notification: cover, title, artists, previous / play-pause / next (an episode:
    /// ±15 s in their place). No like, shuffle or repeat, as on the iOS lock screen.
    private fun build(): Notification {
        val b = PlaybackBridge.shared
        val st = b.nowState
        val paused = st?.paused ?: true
        val episode = b.episodeNow
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.spotless_glyph)
            .setContentTitle(st?.now?.title ?: getString(R.string.app_name))
            .setContentText(st?.now?.let { NowPlayingInfo.artistLine(it) })
            .setSubText(st?.now?.album?.trim()?.takeIf { it.isNotEmpty() })
            .setLargeIcon(b.artworkNow)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setOngoing(!paused)
            .setContentIntent(b.session?.controller?.sessionActivity)
            .setDeleteIntent(action(A_DISMISSED, 6))
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (episode) builder.addAction(R.drawable.ph_arrow_counter_clockwise, "Back 15 seconds", action(A_BACK, 4))
        else builder.addAction(R.drawable.ph_skip_back, "Previous", action(A_PREVIOUS, 3))
        if (paused) builder.addAction(R.drawable.ph_play_fill, "Play", action(A_TOGGLE, 1))
        else builder.addAction(R.drawable.ph_pause, "Pause", action(A_TOGGLE, 1))
        if (episode) builder.addAction(R.drawable.ph_arrow_clockwise, "Forward 15 seconds", action(A_FORWARD, 5))
        else builder.addAction(R.drawable.ph_skip_forward, "Next", action(A_NEXT, 2))
        val style = androidx.media.app.NotificationCompat.MediaStyle().setShowActionsInCompactView(0, 1, 2)
        b.session?.sessionToken?.let { style.setMediaSession(it) }
        builder.setStyle(style)
        return builder.build()
    }
}
