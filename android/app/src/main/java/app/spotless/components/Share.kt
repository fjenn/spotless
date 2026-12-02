// Share (Spotify iOS: Share in every sheet and in Now Playing → the system share sheet).
// The shared item is the music.youtube.com link, which opens for anyone; a "Copy Spotless link"
// action copies the spotless:// link, which opens the same screen in Spotless (Links).
package app.spotless.components

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon as PlatformIcon
import android.os.Build
import android.service.chooser.ChooserAction
import androidx.core.content.ContextCompat
import app.spotless.R
import app.spotless.app.AppHooks
import app.spotless.app.AppModel
import app.spotless.core.BrowseItem
import app.spotless.core.BrowseKind
import app.spotless.core.PodcastEpisode
import app.spotless.core.PodcastShow
import app.spotless.core.SongItem
import app.spotless.core.likedPlaylistId
import app.spotless.design.Haptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/** What is being shared, and its two links. */
data class ShareLinks(val title: String, val web: String?, val app: String) {
    companion object {
        fun song(s: SongItem): ShareLinks {
            if (s.isEpisode == true) return ShareLinks(title = s.title, web = null, app = encore("episode", s.videoId))
            return ShareLinks(title = "${s.title} · ${s.artists}", web = "https://music.youtube.com/watch?v=${s.videoId}", app = encore("song", s.videoId))
        }

        fun item(c: BrowseItem): ShareLinks {
            val id = c.id
            return when (c.kind) {
                BrowseKind.song -> song(c.asSong)
                BrowseKind.album -> ShareLinks(title = c.title, web = "https://music.youtube.com/browse/${esc(id)}", app = encore("album", id))
                BrowseKind.artist -> ShareLinks(title = c.title, web = "https://music.youtube.com/channel/${esc(id)}", app = encore("artist", id))
                BrowseKind.playlist -> {
                    if (id == likedPlaylistId) return ShareLinks(title = "Liked Songs", web = null, app = encore("liked", null))
                    // Own playlists live on this phone only: the link opens them here.
                    val web = if (id.startsWith("LOCALPLAYLIST") || id.startsWith("MFY_")) null
                    else "https://music.youtube.com/playlist?list=${esc(if (id.startsWith("VL")) id.drop(2) else id)}"
                    ShareLinks(title = c.title, web = web, app = encore("playlist", id))
                }
                BrowseKind.podcast -> ShareLinks(title = c.title, web = null, app = encore("show", id))
                BrowseKind.episode -> ShareLinks(title = c.title, web = null, app = encore("episode", id))
                BrowseKind.audiobook -> ShareLinks(title = c.title, web = "https://archive.org/details/${esc(id)}", app = encore("audiobook", id))
            }
        }

        fun show(s: PodcastShow): ShareLinks = ShareLinks(title = s.title, web = s.feedUrl, app = encore("show", s.id))
        fun episode(e: PodcastEpisode): ShareLinks = ShareLinks(title = e.title, web = null, app = encore("episode", e.id))

        /** `.urlPathAllowed` minus `/?#`. */
        private fun esc(s: String): String {
            val keep = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~!$&'()*+,;=:@"
            val out = StringBuilder()
            for (b in s.toByteArray(Charsets.UTF_8)) {
                val c = (b.toInt() and 0xff).toChar()
                if (b >= 0 && keep.indexOf(c) >= 0) out.append(c) else out.append('%').append("%02X".format(b.toInt() and 0xff))
            }
            return out.toString()
        }
        private fun encore(host: String, id: String?): String = "spotless://$host${id?.let { "/" + esc(it) } ?: ""}"
    }
}

object ShareSheet {
    /** Set by the last presentation; tests and the share deep link read it. */
    @Volatile var lastLinks: ShareLinks? = null

    private const val copyAction = "app.spotlessmusic.android.copy-link"
    private var context: WeakReference<Context>? = null
    private var model: WeakReference<AppModel>? = null

    /** Called once by the activity: where share sheets come up from, and the App layer's share hook. */
    fun attach(activity: Context) {
        context = WeakReference(activity)
        AppHooks.shareSong = { s, app -> present(ShareLinks.song(s), app) }
        val app = activity.applicationContext
        ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val link = i.getStringExtra("link") ?: lastLinks?.app ?: return
                (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Spotless link", link))
                model?.get()?.showToast("Link copied")
            }
        }, IntentFilter(copyAction), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** Present the system share sheet over whatever is on screen (sheets included). */
    fun present(links: ShareLinks, app: AppModel) {
        lastLinks = links
        model = WeakReference(app)
        Haptics.impact(Haptics.Style.light)
        val ctx = context?.get() ?: return
        val primary = links.web ?: links.app
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, primary)
            .putExtra(Intent.EXTRA_SUBJECT, links.title).putExtra(Intent.EXTRA_TITLE, links.title)
        val chooser = Intent.createChooser(send, null)
        if (Build.VERSION.SDK_INT >= 34) {
            // "Copy Spotless link": the spotless:// link to the same screen.
            val pi = PendingIntent.getBroadcast(ctx, 0, Intent(copyAction).setPackage(ctx.packageName).putExtra("link", links.app),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val action = ChooserAction.Builder(PlatformIcon.createWithResource(ctx, R.drawable.ph_link), "Copy Spotless link", pi).build()
            chooser.putExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS, arrayOf(action))
        }
        if (ctx !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { ctx.startActivity(chooser) } catch (_: Exception) {}
    }

    /** After an action sheet row: wait for the sheet to finish dismissing, then present. */
    fun presentAfterSheet(links: ShareLinks, app: AppModel) {
        app.scope.launch { delay(450); present(links, app) }
    }
}
