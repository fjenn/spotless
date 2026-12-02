// Stream ios-p2: the optional YouTube account (the desktop's `get_account` / `sign_out` /
// channel picker, and `account_sign_in`, which takes the cookies the app's own sign-in web view
// read: crates/ffi/src/account.rs). Its own interface so the shared `CoreClient` stays as it is;
// both clients implement it.
package app.spotless.core

import kotlinx.serialization.Serializable
import java.net.HttpCookie

/// api.ts `Account`.
@Serializable
data class YouTubeAccount(
    val signedIn: Boolean,
    val name: String? = null,
    val handle: String? = null,
    val email: String? = null,
    val thumbnail: String? = null,
    val channelId: String? = null,
    val canSwitch: Boolean? = null,
    /// The cookie authenticated, but a multi-channel login isn't complete until one is picked.
    val selectionRequired: Boolean? = null,
) {
    /// What Settings calls the account: the channel name, else the handle or email.
    val displayName: String?
        get() {
            if (!signedIn) return null
            return listOfNotNull(name, handle, email).map { it.trim(' ', '\t') }.firstOrNull { it.isNotEmpty() }
        }

    companion object { val signedOut = YouTubeAccount(signedIn = false) }
}

/// api.ts `AccountIdentity`: one channel of a multi-channel Google account.
@Serializable
data class AccountIdentity(
    val selectionKey: String,
    val name: String,
    val handle: String? = null,
    val email: String? = null,
    val thumbnail: String? = null,
    val channelId: String? = null,
    val selected: Boolean? = null,
) {
    val id: String get() = selectionKey
}

interface AccountClient {
    suspend fun getAccount(): YouTubeAccount                                           // get_account
    /// The `Cookie` header of the youtube.com cookies the sign-in web view holds. `expectAccount`
    /// (a re-mint after `session-rejected`): only if it is still the same Google account.
    suspend fun accountSignIn(cookie: String, expectAccount: String?): YouTubeAccount  // account_sign_in
    suspend fun signOut(): YouTubeAccount                                              // sign_out
    suspend fun accountIdentities(): List<AccountIdentity>                             // get_account_identities
    suspend fun switchAccount(selectionKey: String): YouTubeAccount                    // switch_account
    /// Start the core's session upkeep (rotated cookies, keep-alive, `session-rejected`). Idempotent.
    suspend fun accountWatch()                                                         // account_watch
}

/// The desktop's `youtube_cookie_header` (src-tauri/src/session.rs), over cookies: only
/// youtube.com cookies (google.com ones included in the store never ride along), and the most
/// specific domain wins a name clash, the way a browser resolves one.
object YouTubeCookies {
    fun header(cookies: List<HttpCookie>): String {
        val jar = HashMap<String, String>()
        val sorted = cookies.sortedBy { bare(it.domain ?: "").length }
        for (c in sorted) {
            val d = bare(c.domain ?: "")
            if (d == "youtube.com" || d.endsWith(".youtube.com")) jar[c.name] = c.value
        }
        return jar.keys.sorted().joinToString("; ") { "$it=${jar[it]}" }
    }

    /// `innertube::cookie_sapisid`: the first SAPISID or `__Secure-3PAPISID` value, null when signed out.
    fun sapisid(header: String): String? {
        for (pair in header.split(";")) {
            if (pair.isEmpty()) continue
            val kv = pair.split("=", limit = 2).map { it.trim(' ', '\t') }
            if (kv.size == 2 && (kv[0] == "SAPISID" || kv[0] == "__Secure-3PAPISID") && kv[1].isNotEmpty()) return kv[1]
        }
        return null
    }

    private fun bare(domain: String): String = if (domain.startsWith(".")) domain.drop(1) else domain
}
