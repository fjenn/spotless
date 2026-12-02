// Downloads on Android, as far as the system allows (iOS: stream ios-polish):
// - The files live in files/Encore/Downloads (the core's downloads dir). The app has no backup at
//   all (`allowBackup="false"`), so there is nothing to exclude: they can always be fetched again.
// - The core's own HTTP stack does the fetching. While audio plays the playback service keeps the
//   process running, so downloads simply carry on. Without audio:
//   - a download the user starts is a foreground service of type `dataSync` (the system's progress
//     notification; it keeps the app running in the background until the queue is empty), where
//     iOS 26 uses a `BGContinuedProcessingTask`;
//   - leaving the app with downloads pending starts the same service, where older iOS buys ~30 s
//     with `beginBackgroundTask`.
// - Cellular: the core's network monitor marks metered networks, and the queue waits there unless
//   Settings › Download using cellular is on (`download_on_metered`).
package app.spotless.playback

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.spotless.R
import app.spotless.app.AppModel
import app.spotless.core.RealCoreClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

internal fun downloadLog(s: String) { Log.i("SpotlessDownloads", s) }

class DownloadKeeper private constructor() {
    companion object {
        val shared = DownloadKeeper()
    }

    private var context: Context? = null
    internal var app: AppModel? = null
        private set
    private var observing = false
    /// The download service is up (iOS: `continuedRunning` / a live background task).
    internal var continuedRunning = false
    /// What the user last started, for the notification's first line.
    internal var subtitle: String? = null

    /// Tracks still to fetch (queued + in flight).
    val pending: Int
        get() {
            val d = app?.downloads ?: return 0
            return d.snapshot.queued + d.active.size
        }

    fun install(application: Application) { context = application }

    fun attach(app: AppModel) {
        this.app = app
        if (observing) return
        observing = true
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) { enteredBackground() }
        })
    }

    // MARK: background

    private fun enteredBackground() {
        if (pending <= 0 || continuedRunning) return
        downloadLog("background: $pending downloads pending, download service started")
        start(null)
    }

    /// The user just started a download: keep the queue going if they leave the app.
    fun userStartedDownload(title: String) {
        if (continuedRunning) return
        start(title)
    }

    private fun start(title: String?) {
        val ctx = context ?: return
        // The mock (tests, the gallery) downloads nothing.
        if (app?.core !is RealCoreClient) return
        subtitle = title
        try {
            ContextCompat.startForegroundService(ctx, Intent(ctx, DownloadService::class.java))
            continuedRunning = true
            downloadLog("download service requested for ${title ?: "the pending queue"}")
        } catch (e: Throwable) {
            downloadLog("download service unavailable: ${e.javaClass.simpleName}")
        }
    }
}

/// The system's progress UI for the download queue, and what keeps the process alive for it.
class DownloadService : Service() {
    private companion object {
        const val CHANNEL = "downloads"
        const val ID = 2
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loop: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            })
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val keeper = DownloadKeeper.shared
        try {
            val n = build(keeper.subtitle, 0, 0)
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(ID, n)
        } catch (e: Throwable) {
            downloadLog("download service refused: ${e.javaClass.simpleName}")
            finish(false)
            return START_NOT_STICKY
        }
        if (loop == null) loop = scope.launch { run() }
        return START_NOT_STICKY
    }

    private suspend fun run() {
        val keeper = DownloadKeeper.shared
        val began = System.nanoTime()
        while (true) {
            val app = keeper.app ?: break
            app.downloads.refresh()
            val cols = app.downloads.snapshot.collections
            val total = cols.sumOf { it.total }
            val done = cols.sumOf { it.done }
            val text = if (total > 0) "${min(done, total)} of $total songs" else keeper.subtitle
            try { getSystemService(NotificationManager::class.java).notify(ID, build(text, max(total, 1), min(done, total))) } catch (_: Throwable) {}
            // The tap that started this reaches the core a moment later: don't leave before it has.
            if (keeper.pending == 0 && (System.nanoTime() - began) > 5_000_000_000L) break
            delay(1000)
        }
        downloadLog("download service ended (queue finished)")
        finish(true)
    }

    /// Android 15: a `dataSync` service gets six hours a day; the system says when they are up.
    override fun onTimeout(startId: Int, fgsType: Int) {
        downloadLog("download service ended (expired: true)")
        finish(false)
    }

    private fun finish(@Suppress("UNUSED_PARAMETER") success: Boolean) {
        DownloadKeeper.shared.continuedRunning = false
        loop?.cancel()
        loop = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        DownloadKeeper.shared.continuedRunning = false
        scope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }

    private fun build(text: String?, total: Int, done: Int): Notification =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ph_arrow_circle_down)
            .setContentTitle("Downloading")
            .setContentText(text)
            .setProgress(total, done, total == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(packageManager.getLaunchIntentForPackage(packageName)?.let {
                android.app.PendingIntent.getActivity(this, 0, it, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
            })
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
}
