// Stream ios-p2: the optional YouTube account (desktop: `src-tauri/src/session.rs`).
//
// Sign-in is Google's own page in a `WebView`: the user types into Google, never into Spotless,
// and the app never sees the password. When the web view lands back on music.youtube.com, the
// youtube.com cookies are read out of `CookieManager` and handed to the core as one `Cookie`
// header (`account_sign_in`), which validates them, picks the channel and seals them into the
// Keystore, the same path as the desktop's login window.
//
// The web view's cookie store is persistent (`CookieManager`, one per app), like the desktop's:
// when YouTube rejects the session later (`session-rejected`), a hidden web view reloads
// music.youtube.com from that same store, Google rotates the short-lived cookies, and the fresh
// jar is signed in again for the same account (`refresh_session`).
//
// `AccountStore` (in this file on iOS) is app/FeatureStores.kt; it reaches this file through
// `AppHooks.forgetWebSession` / `AppHooks.sessionRefresher`, set by `WebSession.install()`.
package app.spotless.screens

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.spotless.app.AppEnvironment
import app.spotless.app.AppHooks
import app.spotless.app.LocalAppModel
import app.spotless.components.Avatar
import app.spotless.core.YouTubeCookies
import app.spotless.design.ArtImage
import app.spotless.design.Button
import app.spotless.design.Divider
import app.spotless.design.ForegroundStyle
import app.spotless.design.LocalDismiss
import app.spotless.design.Palette
import app.spotless.design.ProgressView
import app.spotless.design.ScrollView
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpCookie
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

// MARK: web session

object WebSession {
    /// Google's sign-in, continuing to YouTube Music (the desktop's `LOGIN_URL`).
    const val loginURL = "https://accounts.google.com/ServiceLogin?service=youtube&continue=https://music.youtube.com/"
    const val musicURL = "https://music.youtube.com/"
    const val musicHost = "music.youtube.com"

    /// Chrome's own UA: WebView's default carries the `; wv` and `Version/4.0` tokens, and Google
    /// refuses sign-in from what it takes for an embedded browser (desktop `LOGIN_UA`; on iPhone
    /// Mobile Safari's UA, here the same device's Chrome).
    fun userAgent(context: Context): String = chromeUserAgent(try { WebSettings.getDefaultUserAgent(context) } catch (_: Throwable) { fallbackUserAgent })

    /// A WebView UA with its embedded-browser tokens taken out.
    fun chromeUserAgent(webViewUA: String): String = webViewUA.replace("; wv)", ")").replace(Regex("Version/\\d+(\\.\\d+)* "), "")

    private const val fallbackUserAgent = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    /// One throwaway store per launch for the mock (nothing reaches disk, nor the real `CookieManager`).
    @Volatile var mockStore: List<HttpCookie> = emptyList()

    /// The cookies a browser would send to music.youtube.com (the header keeps only youtube.com's;
    /// `CookieManager` answers names and values, already narrowed to the ones that match the URL,
    /// the most specific first).
    suspend fun cookies(mock: Boolean): List<HttpCookie> {
        if (mock) return mockStore
        return withContext(Dispatchers.Main) {
            val raw = try { CookieManager.getInstance().getCookie(musicURL) } catch (_: Throwable) { null }
            parse(raw)
        }
    }

    /// `name=value; name2=value2` → cookies on `.youtube.com`; the first of a repeated name wins.
    fun parse(header: String?): List<HttpCookie> {
        val out = ArrayList<HttpCookie>()
        val seen = HashSet<String>()
        for (pair in (header ?: "").split(";")) {
            val i = pair.indexOf('=')
            if (i <= 0) continue
            val name = pair.substring(0, i).trim()
            val value = pair.substring(i + 1).trim()
            if (name.isEmpty() || !seen.add(name)) continue
            try { out.add(HttpCookie(name, value).apply { domain = ".youtube.com"; path = "/" }) } catch (_: IllegalArgumentException) {}
        }
        return out
    }

    /// The sites whose data is the Google session (iOS filters its data records by these names).
    private val googleNames = listOf("google", "youtube", "gstatic", "googleusercontent")
    /// Where the sign-in leaves cookies. `CookieManager` can't list its cookies, only answer for a URL.
    private val googleHosts = listOf(
        "www.youtube.com", "music.youtube.com", "m.youtube.com", "accounts.youtube.com", "youtube.com",
        "accounts.google.com", "www.google.com", "myaccount.google.com", "mail.google.com", "play.google.com", "google.com",
        "www.gstatic.com", "gstatic.com", "googleusercontent.com",
    )

    /// Drop the Google / YouTube data from the store (sign-out), and only that, as iOS does: the
    /// cookies of Google's and YouTube's hosts are expired one by one and their origins' web
    /// storage deleted; anything another site left in the WebView stays.
    suspend fun forget(mock: Boolean) {
        if (mock) { mockStore = emptyList(); return }
        withContext(Dispatchers.Main) {
            try {
                val cm = CookieManager.getInstance()
                for (host in googleHosts) {
                    val url = "https://$host/"
                    val names = (cm.getCookie(url) ?: "").split(";").mapNotNull { it.substringBefore('=', "").trim().ifEmpty { null } }.distinct()
                    // The cookie's own domain isn't told: expire it host-only and on every parent domain.
                    val labels = host.split(".")
                    val domains = (0..labels.size - 2).map { labels.drop(it).joinToString(".") }
                    for (name in names) {
                        cm.setCookie(url, "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/; Secure")
                        if (!name.startsWith("__Host-")) for (d in domains) {
                            cm.setCookie(url, "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/; Domain=.$d; Secure")
                        }
                    }
                }
                cm.flush()
                val storage = WebStorage.getInstance()
                storage.getOrigins { origins ->
                    for (origin in origins?.keys ?: emptySet<Any?>()) {
                        val o = origin?.toString() ?: continue
                        if (googleNames.any { o.contains(it) }) storage.deleteOrigin(o)
                    }
                }
            } catch (_: Throwable) {}
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(web: WebView) {
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.userAgentString = userAgent(web.context)
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(web, true)
    }

    /// The App layer's hooks (`AppHooks`): what `AccountStore.signOut` and `refreshSession` call.
    /// Called once at launch (MainActivity), before the core starts.
    fun install() {
        AppHooks.forgetWebSession = { mock -> forget(mock) }
        AppHooks.sessionRefresher = { SessionRefresher().run() }
    }
}

/// The hidden web view behind `refreshSession`: loads YouTube Music from the persistent store
/// and answers its cookies once the page settles (nil on timeout or failure).
private class SessionRefresher {
    suspend fun run(): List<HttpCookie>? = withContext(Dispatchers.Main) {
        val context = AppEnvironment.context ?: return@withContext null
        val done = CompletableDeferred<List<HttpCookie>?>()
        val scope: CoroutineScope = this
        val web = try { WebView(context) } catch (_: Throwable) { return@withContext null }
        try {
            WebSession.configure(web)
            web.layout(0, 0, 390, 844)
            web.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) {
                    if (Uri.parse(url ?: "").host != WebSession.musicHost) return
                    scope.launch {
                        // The rotated cookies can land a beat after the load finishes.
                        delay(1500)
                        CookieManager.getInstance().flush()
                        done.complete(WebSession.cookies(mock = false))
                    }
                }
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) done.complete(null)
                }
            }
            web.loadUrl(WebSession.musicURL)
            withTimeoutOrNull(45_000) { done.await() }
        } finally {
            web.stopLoading()
            web.destroy()
        }
    }
}

// MARK: sign-in sheet

/// "Sign in to YouTube Music": Google's page full screen, Cancel at the top. Lands on
/// music.youtube.com → reads the cookies → signs in → (picks a channel) → closes.
@Composable
fun YouTubeSignInSheet() {
    val app = LocalAppModel.current
    val dismiss = LocalDismiss.current
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf<String?>(null) }

    fun finish() {
        if (!app.account.signedIn) return
        dismiss()
        app.account.account.displayName?.let { n -> app.showToast("Signed in as $n") }
    }

    val store = app.account
    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxSize().background(Palette.sheet)) {
            Box(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).height(52.dp), contentAlignment = Alignment.Center) {
                Text(if (store.identities.isEmpty()) "Sign in to YouTube Music" else "Choose a channel", font = Typo.font(16, Typo.Weight.bold))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Button({ dismiss() }, Modifier.testTag("signin-cancel")) { Text("Cancel", font = Typo.font(15)) }
                    Spacer(Modifier.weight(1f))
                    if (loading || store.busy) ProgressView(tint = Palette.subdued)
                }
            }
            Divider()
            val f = failed
            if (store.identities.isNotEmpty()) {
                ChannelPicker()
            } else if (f != null) {
                Column(Modifier.fillMaxSize().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.m, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Couldn't sign in", font = Typo.font(18, Typo.Weight.bold))
                    Text(f, font = Typo.font(14), color = Palette.subdued, textAlign = TextAlign.Center)
                    Button({ failed = null }) { Text("Try again", font = Typo.font(15, Typo.Weight.bold)) }
                }
            } else {
                SignInWebView(mock = store.isMock, onLoading = { loading = it }, modifier = Modifier.fillMaxSize().navigationBarsPadding().imePadding().testTag("signin-web")) { cookies ->
                    try {
                        if (!store.complete(with = cookies)) return@SignInWebView false
                        if (store.identities.isEmpty()) finish()
                        true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        failed = "Google signed you in, but YouTube Music didn't accept the session. Try again in a moment."
                        true
                    }
                }
            }
        }
    }
    val signedIn = store.signedIn
    LaunchedEffect(signedIn) { if (signedIn) finish() }
}

/// A multi-channel Google account: pick the channel to use (desktop `ChannelPicker`).
@Composable
private fun ChannelPicker() {
    val app = LocalAppModel.current
    ScrollView(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding(), horizontalAlignment = Alignment.Start) {
            SettingsNote(text = "This Google account has more than one YouTube channel. Pick the one Spotless should use.", modifier = Modifier.padding(vertical = Space.s))
            for (idn in app.account.identities) {
                Button({
                    app.scope.launch {
                        try { app.account.pick(idn) } catch (e: CancellationException) { throw e } catch (_: Throwable) { app.showToast("Couldn't switch to that channel") }
                    }
                }, Modifier.testTag("channel-${idn.selectionKey}"), style = SettingsPressStyle) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).heightIn(min = 64.dp),
                        horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                        AccountPhoto(url = idn.thumbnail, name = idn.name, size = 44.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = Alignment.Start) {
                            Text(idn.name, font = Typo.font(16))
                            (idn.handle ?: idn.email)?.let { h -> Text(h, font = Typo.font(13), color = Palette.subdued) }
                        }
                    }
                }
            }
        }
    }
}

private const val mockPage = """
<html><head><meta name="viewport" content="width=device-width"></head>
<body style="background:#121212;color:#fff;font-family:sans-serif;text-align:center;padding-top:30vh">
<p>Test sign-in (mock core)</p></body></html>
"""

/// The web view. `onLanded` gets the store's cookies each time a page on music.youtube.com
/// finishes, polled a few times (they can appear a beat late, as on the desktop); it answers
/// true once it's done with them.
@Composable
private fun SignInWebView(mock: Boolean, onLoading: (Boolean) -> Unit, modifier: Modifier = Modifier, onLanded: suspend (List<HttpCookie>) -> Boolean) {
    val scope = rememberCoroutineScope()
    val setLoading by rememberUpdatedState(onLoading)
    val landed by rememberUpdatedState(onLanded)
    var web by remember { mutableStateOf<WebView?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            web?.let { it.stopLoading(); it.webViewClient = WebViewClient(); it.destroy() }
        }
    }
    AndroidView(modifier = modifier, factory = { ctx ->
        val w = WebView(ctx)
        WebSession.configure(w)
        w.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        var handled = false
        w.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) { setLoading(true) }

            override fun onPageFinished(view: WebView, url: String?) {
                setLoading(false)
                if (handled || Uri.parse(url ?: "").host != WebSession.musicHost) return
                scope.launch {
                    for (n in 0 until 6) {
                        if (handled) break
                        val cookies = WebSession.cookies(mock)
                        if (landed(cookies)) { handled = true; return@launch }
                        delay(500)
                    }
                    // On music.youtube.com but not signed in yet: keep watching the next loads.
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) setLoading(false)
            }
        }
        if (mock) {
            // The mock stands in for Google: it puts a signed-in jar in the (throwaway) cookie
            // store and "lands" on music.youtube.com, so everything after the password runs for real.
            WebSession.mockStore = listOf("SAPISID" to "mocksapisid", "SID" to "mocksid", "__Secure-3PSIDTS" to "mockts").map { (name, value) ->
                HttpCookie(name, value).apply { domain = ".youtube.com"; path = "/"; secure = true; maxAge = 3600 }
            }
            w.loadDataWithBaseURL(WebSession.musicURL, mockPage, "text/html", "utf-8", WebSession.musicURL)
        } else {
            w.loadUrl(WebSession.loginURL)
        }
        web = w
        w
    })
}

// MARK: avatar

/// The account's photo (a circle), else the initial on a tinted disc.
@Composable
fun AccountPhoto(url: String?, name: String, size: Dp = 48.dp) {
    if (!url.isNullOrEmpty()) {
        ArtImage(url, Modifier.size(size), px = (size.value * 3).toInt(), radius = 0.dp, circle = true, placeholderIcon = "ph-user")
    } else {
        Box(Modifier.size(size).background(Color(0xFFFF6437), CircleShape), contentAlignment = Alignment.Center) {
            Text(name.take(1).uppercase(), font = Typo.font(size.value * 0.45f, Typo.Weight.bold), color = Color.Black)
        }
    }
}

/// The profile avatar in Settings: the YouTube account's photo when signed in, else the app's.
@Composable
fun ProfileAvatar(size: Dp) {
    val app = LocalAppModel.current
    if (app.account.signedIn) {
        AccountPhoto(url = app.account.account.thumbnail, name = app.localUser, size = size)
    } else {
        Avatar(size = size, opensMenu = false)
    }
}
