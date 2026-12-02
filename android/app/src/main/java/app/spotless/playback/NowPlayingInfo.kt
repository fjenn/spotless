// The system's Now Playing (the media notification, the lock screen, Quick Settings' media
// controls, Bluetooth / Android Auto / Wear through the MediaSession), built the way Spotify fills it:
// - title, with the "E" badge for an explicit song (`METADATA_KEY_IS_EXPLICIT`);
// - every artist joined with ", " ("Kanye West, PARTYNEXTDOOR"), not YouTube's " & " byline;
// - square artwork, ready with (or right after) the first publish, the next track's prefetched;
// - elapsed + rate on every jump, so the system's own extrapolation keeps the scrubber honest.
// `PlaybackBridge` owns the state and the session; this file is the pure metadata builder, the
// artwork store, and a read-back for on-device checks.
// iOS: `MPNowPlayingInfoCenter`'s dictionary; Android: `MediaMetadataCompat` + `PlaybackStateCompat`.
package app.spotless.playback

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import androidx.media.utils.MediaConstants
import app.spotless.core.NowPlaying
import app.spotless.design.sizedArt
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/// What the bridge knows at publish time, as plain values.
data class NowPlayingState(
    val now: NowPlaying,
    val paused: Boolean,
    val position: Double,
    val duration: Double,
    val speed: Double = 1.0,
)

object NowPlayingInfo {
    /// Spotify lists every artist, comma-separated. The core's runs are already split into names
    /// (joiners like " & " / " x " / "feat." dropped, "Simon & Garfunkel" kept whole); without runs
    /// the plain byline stays as YouTube wrote it.
    fun artistLine(n: NowPlaying): String {
        val seen = HashSet<String>()
        val names = (n.artistRuns ?: emptyList())
            .map { it.text.trim() }
            .filter { it.isNotEmpty() && seen.add(it.lowercase()) }
        return if (names.isEmpty()) n.artists else names.joinToString(", ")
    }

    /// The elapsed time the system gets: inside the track, 0 for a live broadcast.
    fun elapsed(s: NowPlayingState): Double {
        if (s.now.live == true) return 0.0
        var e = max(0.0, s.position)
        if (s.duration > 0) e = min(e, s.duration)
        return e
    }

    fun metadata(s: NowPlayingState, artwork: Bitmap?): MediaMetadataCompat {
        val n = s.now
        val live = n.live == true
        val artist = artistLine(n)
        val b = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, n.title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist)
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, n.title)
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, artist)
            .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, n.videoId)
        if (n.explicit == true) {
            b.putLong(MediaConstants.METADATA_KEY_IS_EXPLICIT, MediaConstants.METADATA_VALUE_ATTRIBUTE_PRESENT)
        }
        n.album?.trim()?.takeIf { it.isNotEmpty() }?.let { b.putString(MediaMetadataCompat.METADATA_KEY_ALBUM, it) }
        // No duration is how a live stream is told apart: the system draws no scrubber.
        b.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, if (!live && s.duration > 0) (s.duration * 1000).toLong() else -1L)
        if (artwork != null) {
            b.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, artwork)
            b.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, artwork)
        }
        return b.build()
    }

    /// Elapsed + rate (0 while paused), stamped now: the system extrapolates from these.
    fun playbackState(s: NowPlayingState, actions: Long, custom: List<PlaybackStateCompat.CustomAction> = emptyList()): PlaybackStateCompat {
        val b = PlaybackStateCompat.Builder()
            .setActions(actions)
            .setState(if (s.paused) PlaybackStateCompat.STATE_PAUSED else PlaybackStateCompat.STATE_PLAYING,
                      (elapsed(s) * 1000).toLong(), if (s.paused) 0f else s.speed.toFloat(), SystemClock.elapsedRealtime())
        for (c in custom) b.addCustomAction(c)
        return b.build()
    }

    /// "m:ss" / "h:mm:ss" → seconds.
    fun parseClock(s: String?): Double {
        if (s == null) return 0.0
        return s.split(":").fold(0.0) { acc, part -> acc * 60 + (part.toDoubleOrNull() ?: 0.0) }
    }

    /// The art URL the system gets: a googleusercontent cover asked at lock-screen size.
    fun artURL(thumbnail: String?): String? {
        if (thumbnail.isNullOrEmpty()) return null
        return sizedArt(thumbnail, 720) ?: thumbnail
    }

    /// What the system actually holds right now, read back from the session's own controller:
    /// the on-device check (next to `adb shell dumpsys media_session`).
    fun dump(reason: String, session: MediaSessionCompat?, extra: String = ""): String {
        val c = session?.controller
        val m = c?.metadata
        val st = c?.playbackState
        fun text(k: String) = m?.getString(k) ?: "-"
        val art = m?.getBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART)?.let { "${it.width}x${it.height}" } ?: "none"
        val state = when (st?.state) {
            PlaybackStateCompat.STATE_PLAYING -> "playing"
            PlaybackStateCompat.STATE_PAUSED -> "paused"
            PlaybackStateCompat.STATE_STOPPED -> "stopped"
            null, PlaybackStateCompat.STATE_NONE -> "none"
            else -> "other"
        }
        val a = st?.actions ?: 0L
        val cmds = listOf(
            "play" to PlaybackStateCompat.ACTION_PLAY, "pause" to PlaybackStateCompat.ACTION_PAUSE,
            "toggle" to PlaybackStateCompat.ACTION_PLAY_PAUSE, "next" to PlaybackStateCompat.ACTION_SKIP_TO_NEXT,
            "prev" to PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS, "seek" to PlaybackStateCompat.ACTION_SEEK_TO,
            "skip+" to PlaybackStateCompat.ACTION_FAST_FORWARD, "skip-" to PlaybackStateCompat.ACTION_REWIND,
            "like" to PlaybackStateCompat.ACTION_SET_RATING, "repeat" to PlaybackStateCompat.ACTION_SET_REPEAT_MODE,
            "shuffle" to PlaybackStateCompat.ACTION_SET_SHUFFLE_MODE,
        ).filter { a and it.second != 0L }.joinToString(",") { it.first }
        val dur = m?.getLong(MediaMetadataCompat.METADATA_KEY_DURATION) ?: -1L
        return "NPDUMP reason=$reason title=\"${text(MediaMetadataCompat.METADATA_KEY_TITLE)}\" " +
            "artist=\"${text(MediaMetadataCompat.METADATA_KEY_ARTIST)}\" album=\"${text(MediaMetadataCompat.METADATA_KEY_ALBUM)}\" " +
            "explicit=${if ((m?.getLong(MediaConstants.METADATA_KEY_IS_EXPLICIT) ?: 0L) == 1L) 1 else 0} artwork=$art " +
            "duration=${if (dur > 0) String.format(Locale.US, "%.2f", dur / 1000.0) else "-"} " +
            "elapsed=${st?.let { String.format(Locale.US, "%.2f", it.position / 1000.0) } ?: "-"} " +
            "rate=${st?.let { String.format(Locale.US, "%.2f", it.playbackSpeed) } ?: "-"} live=${if (m != null && dur <= 0) 1 else 0} " +
            "state=$state commands=$cmds active=${if (session?.isActive == true) 1 else 0} $extra"
    }
}

/// Notification artwork, kept ready: a few bitmaps by URL (current, next, previous), so a queue
/// advance publishes its cover in the same metadata as its title. Main thread.
class NowPlayingArtwork(private val context: () -> Context?) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val cache = HashMap<String, Bitmap>()
    private val order = ArrayList<String>()
    private val inflight = HashMap<String, Deferred<Bitmap?>>()
    private val limit = 6

    fun cached(url: String?): Bitmap? = url?.let { cache[it] }

    suspend fun load(url: String): Bitmap? {
        cache[url]?.let { return it }
        inflight[url]?.let { return it.await() }
        // Stored by the task itself (main thread), before any waiter resumes: a caller woken first
        // must find it in `cached` already.
        val t = scope.async {
            val art = fetch(url)?.let { squared(it) }
            if (art != null) store(url, art)
            inflight.remove(url)
            art
        }
        inflight[url] = t
        return t.await()
    }

    /// Warm the next/previous covers so a skip never shows an empty square.
    fun prefetch(urls: List<String?>) {
        for (u in urls.filterNotNull()) {
            if (cache[u] == null && inflight[u] == null) scope.launch { load(u) }
        }
    }

    private suspend fun fetch(url: String): Bitmap? {
        val ctx = context() ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val req = ImageRequest.Builder(ctx).data(url).allowHardware(false).size(720).build()
                (SingletonImageLoader.get(ctx).execute(req) as? SuccessResult)?.image?.toBitmap()
            } catch (_: Throwable) { null }
        }
    }

    private fun store(url: String, art: Bitmap) {
        cache[url] = art
        order.remove(url)
        order.add(url)
        while (order.size > limit) cache.remove(order.removeAt(0))
    }

    companion object {
        /// Spotify's cover is always square; a video thumbnail (16:9, or 4:3 letterboxed) is cropped
        /// to its centre so the notification and lock screen don't show bars.
        fun squared(img: Bitmap): Bitmap {
            val w = img.width; val h = img.height
            if (abs(w - h) <= max(w, h) / 50) return img
            var side = min(w, h)
            // A 4:3 YouTube `hqdefault` frames a 16:9 picture between black bars: crop inside them.
            if (w > h && abs(w.toDouble() / h.toDouble() - 4.0 / 3.0) < 0.02) side = w * 9 / 16
            return try { Bitmap.createBitmap(img, (w - side) / 2, (h - side) / 2, side, side) } catch (_: Throwable) { img }
        }
    }
}

/// One line to logcat (tag `SpotlessAudio`; the verify script reads these) and the diagnostics
/// file (`audio.log`).
fun audioTrace(s: String) {
    Log.i("SpotlessAudio", s)
    AudioTraceFile.append(s)
}

/// The audio trace on disk too (`<cache>/Encore/audio.log`, one rollover to `.1` at 512 KB): logcat
/// only keeps the recent past, so a relaunch from the launcher or the notification would leave no
/// `NOWPLAYING` lines. Read with `adb shell run-as app.spotlessmusic.android cat cache/Encore/audio.log`.
object AudioTraceFile {
    private val queue = Executors.newSingleThreadExecutor { r -> Thread(r, "spotless.audio-trace").apply { isDaemon = true } }
    @Volatile private var file: File? = null
    private val stamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun install(context: Context) {
        file = File(File(context.cacheDir, "Encore"), "audio.log")
    }

    fun append(line: String) {
        val f = file ?: return
        val now = Date()
        queue.execute {
            try {
                f.parentFile?.mkdirs()
                if (f.length() > 512 * 1024) {
                    val old = File(f.path + ".1")
                    old.delete()
                    f.renameTo(old)
                }
                f.appendText("${stamp.format(now)} $line\n")
            } catch (_: Throwable) {}
        }
    }
}
