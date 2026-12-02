// Links into the app (stream ios-polish):
// - spotless:// (or the older encore://) song/<videoId>, encore://add-to-playlist[/<videoId>], encore://share[/<kind>/<id>],
//   encore://open?url=<https link>.
// - Web links, as they arrive from an app link, a pasted link in Search, or `-deeplink`:
//   music.youtube.com / youtube.com / youtu.be (watch, playlist, browse/MPRE…, browse/VL…, channel)
//   open the same screen. open.spotify.com: a track plays its match, an album or artist opens its
//   matched page, a playlist or profile opens the Spotify import (`openSpotify`).
package app.spotless.app

import app.spotless.core.CodeEntry
import app.spotless.core.CoreFailure
import app.spotless.core.PairingError
import app.spotless.core.PlayContext
import app.spotless.core.SpotifyResolved
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.min

/// Foundation's `URL` / `URLComponents`, as far as the links here need them (plain JVM, so the
/// link tests run without a device): scheme, host, the path's components and the query items,
/// percent-decoded.
class AppUrl private constructor(
    val absoluteString: String,
    val scheme: String?,
    val host: String?,
    /// The path's parts, decoded (Swift's `pathComponents` without the leading "/").
    val pathComponents: List<String>,
    /// name → value (null for a bare `?flag`), decoded, in order.
    val queryItems: List<Pair<String, String?>>,
) {
    /// A document handed to the app: a `file://` path or a `content://` uri.
    val isFileURL: Boolean get() = scheme?.lowercase().let { it == "file" || it == "content" }

    companion object {
        fun parse(raw: String): AppUrl {
            var rest = raw.trim()
            rest = rest.substringBefore('#')
            var scheme: String? = null
            val i = rest.indexOf("://")
            var hasAuthority = false
            if (i > 0 && rest.substring(0, i).all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }) {
                scheme = rest.substring(0, i); rest = rest.substring(i + 3); hasAuthority = true
            }
            val query = if (rest.contains('?')) rest.substringAfter('?') else null
            rest = rest.substringBefore('?')
            var host: String? = null
            var path = rest
            if (hasAuthority) {
                val slash = rest.indexOf('/')
                var authority = if (slash >= 0) rest.substring(0, slash) else rest
                path = if (slash >= 0) rest.substring(slash) else ""
                authority = authority.substringAfterLast('@')
                if (!authority.startsWith("[")) authority = authority.substringBefore(':')
                host = authority.ifEmpty { null }?.let { decode(it) }
            }
            val parts = path.split('/').filter { it.isNotEmpty() }.map { decode(it) }
            val items = query?.split('&')?.filter { it.isNotEmpty() }?.map { kv ->
                val eq = kv.indexOf('=')
                if (eq < 0) decode(kv) to null else decode(kv.substring(0, eq)) to decode(kv.substring(eq + 1))
            } ?: emptyList()
            return AppUrl(raw.trim(), scheme, host, parts, items)
        }

        /// `removingPercentEncoding`: null when a `%` isn't followed by two hex digits or the bytes aren't UTF-8.
        fun removingPercentEncoding(s: String): String? {
            if (!s.contains('%')) return s
            val out = java.io.ByteArrayOutputStream()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '%') {
                    if (i + 3 > s.length) return null
                    val v = s.substring(i + 1, i + 3).toIntOrNull(16) ?: return null
                    out.write(v); i += 3
                } else {
                    val cp = s.codePointAt(i)
                    val n = Character.charCount(cp)
                    out.write(s.substring(i, i + n).toByteArray(Charsets.UTF_8))
                    i += n
                }
            }
            return try {
                Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(out.toByteArray())).toString()
            } catch (_: Exception) { null }
        }

        private fun decode(s: String): String = removingPercentEncoding(s) ?: s
    }
}

/// Where a link points inside Spotless.
sealed class LinkTarget {
    data class Song(val id: String) : LinkTarget()
    data class Album(val id: String) : LinkTarget()
    data class Artist(val id: String) : LinkTarget()
    data class Playlist(val id: String) : LinkTarget()
    data class Spotify(val link: String) : LinkTarget()

    companion object {
        /// Parse an https link (or a bare `youtu.be/…` paste). null: not one of ours.
        fun parse(raw: String): LinkTarget? {
            var s = raw.trim()
            if (!s.contains("://")) s = "https://$s"
            val u = AppUrl.parse(s)
            val host = u.host?.lowercase() ?: return null
            val path = u.pathComponents
            fun q(k: String): String? = u.queryItems.firstOrNull { it.first == k }?.second
            return when (host) {
                "open.spotify.com", "spotify.link" -> Spotify(s)
                "youtu.be" -> path.firstOrNull()?.let { Song(it) }
                "music.youtube.com", "www.youtube.com", "youtube.com", "m.youtube.com" -> when (path.firstOrNull()) {
                    "watch" -> q("v")?.let { Song(it) }
                    "playlist" -> {
                        val list = q("list") ?: return null
                        if (list.startsWith("OLAK5uy_")) Album(list) else Playlist("VL$list")
                    }
                    "browse" -> {
                        val id = path.getOrNull(1) ?: return null
                        if (id.startsWith("MPRE")) return Album(id)
                        if (id.startsWith("VL")) return Playlist(id)
                        if (id.startsWith("UC")) return Artist(id)
                        Playlist(id)
                    }
                    "channel" -> path.getOrNull(1)?.let { Artist(it) }
                    "shorts", "embed", "live" -> path.getOrNull(1)?.let { Song(it) }
                    else -> null
                }
                else -> null
            }
        }
    }
}

/// http(s) links: open the matching screen, or say we can't.
fun Router.openWebLink(url: AppUrl, app: AppModel) {
    if (url.isFileURL) {
        // A Spotify export (zip / json / csv) opened in Spotless from Files or the share sheet.
        AppHooks.importFlowHandle?.invoke(mapOf("file" to url.absoluteString), app)
        app.importOpen = true
        return
    }
    val t = LinkTarget.parse(url.absoluteString) ?: return
    open(t, app)
}

fun Router.open(t: LinkTarget, app: AppModel) {
    dismissOverlays()
    app.sheet = null
    when (t) {
        is LinkTarget.Album -> push(Route.Album(t.id))
        is LinkTarget.Artist -> push(Route.Artist(t.id))
        is LinkTarget.Playlist -> push(Route.Playlist(t.id))
        is LinkTarget.Song -> playSong(t.id, app)
        is LinkTarget.Spotify -> openSpotify(t.link, app)
    }
}

/// A Spotify link (desktop `openSpotifyLink`): a track plays its YouTube Music match on its own
/// (Autoplay behind it), an album or artist opens the matched page, a playlist or profile goes
/// to the import. The core decides which (`import_resolve`).
private fun Router.openSpotify(link: String, app: AppModel) {
    fun toImport() {
        AppHooks.importFlowHandle?.invoke(mapOf("step" to "preview", "link" to link), app)
        app.importOpen = true
    }
    scope.launch {
        val resolved: SpotifyResolved = try { app.core.importResolve(link = link) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (error: Throwable) {
            // Not a link the core reads (a short spotify.link, say): the import knows more.
            if ((error as? CoreFailure)?.message == "not_spotify") { toImport(); return@launch }
            app.showToast("Couldn't find that on YouTube Music"); return@launch
        }
        when (resolved) {
            SpotifyResolved.Playlist -> toImport()
            is SpotifyResolved.Album -> push(Route.Album(resolved.id))
            is SpotifyResolved.Artist -> push(Route.Artist(resolved.id))
            is SpotifyResolved.Song -> {
                app.player.playSingle(resolved.song)
                nowPlayingOpen = true
            }
        }
    }
}

/// A shared song: play it (autoplay carries on as radio) and show Now Playing.
private fun Router.playSong(videoId: String, app: AppModel) {
    scope.launch {
        try {
            val s = app.core.song(videoId = videoId)
            // A single: the linked song only, then Autoplay seeded from it.
            app.player.playSingle(s)
            nowPlayingOpen = true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            app.showToast("Couldn't open that song")
        }
    }
}

/// encore:// hosts added by this stream (called from `handle`'s default branch).
fun Router.handleMore(host: String, id: String?, param: (String) -> String?, app: AppModel, url: AppUrl? = null) {
    when (host) {
        "song" -> if (id != null) open(LinkTarget.Song(id), app)
        "open" -> param("url")?.let { LinkTarget.parse(it) }?.let { open(it, app) }
        "add-to-playlist" ->
            // encore://add-to-playlist[/<videoId>]: the picker for that song (default: the current one).
            scope.launch {
                var song = app.player.current
                // Chained after a play link: wait for the track to land (real core: a search first).
                for (n in 0 until 60) {
                    if (!(song == null && id == null)) break
                    delay(500)
                    song = app.player.current
                }
                if (id != null) song = tryOrNull { app.core.song(videoId = id) } ?: song
                song?.let { app.sheet = SheetSubject.AddToPlaylist(listOf(it)) }
            }
        "play-album" -> {
            // encore://play-album/<id>[?index=n]: play an album (offline: its downloaded copy).
            if (id == null) return
            val index = (param("index") ?: "0").toIntOrNull() ?: 0
            scope.launch {
                val page = app.loadAlbum(id)
                if (page == null || page.items.isEmpty()) return@launch
                val i = min(index, page.items.size - 1)
                app.player.play(page.items, at = i, context = PlayContext(kind = PlayContext.Kind.album, id = id, title = page.title ?: ""))
            }
        }
        "pair" -> {
            // spotless://pair?v=1&code=…&addr=… (the QR another device shows, opened by the camera).
            app.router.dismissOverlays()
            val raw = url?.absoluteString ?: ""
            CodeEntry.pairLink(raw)?.let { app.devices.openJoin(qr = it) }
        }
        "link-device" -> {
            // spotless://link-device[?step=show|enter|scan|success&code=12&error=<core error>]: the
            // linking sheet (side menu, Settings; screenshots and tests reach each state).
            val d = app.devices
            when (param("step")) {
                "show" -> d.open(DeviceSyncStore.Step.showCode)
                "enter" -> d.open(DeviceSyncStore.Step.enterCode)
                "scan" -> d.open(DeviceSyncStore.Step.scan)
                "success" -> d.open(DeviceSyncStore.Step.success)
                else -> d.open()
            }
            param("code")?.let { d.digits = it }
            param("error")?.let { d.error = if (it == "local_network") PairingError.localNetwork else PairingError.from(it) }
            param("end")?.let { d.codeEnd = if (it == "tries") DeviceSyncStore.CodeEnd.tooManyTries else DeviceSyncStore.CodeEnd.expired }
        }
        "link-welcome" -> {
            app.devices.welcomeOpen = true
            // encore://share: the current song's share sheet (screenshots).
            // (As in Swift: this sits in the `link-welcome` case, there is no separate `share` case.)
            app.player.current?.let { AppHooks.shareSong?.invoke(it, app) }
        }
    }
}
