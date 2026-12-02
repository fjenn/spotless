// Friendly error sentences: the port of the desktop's `ui/src/lib/neterr.ts` (lane magic-d1,
// MAGIC-GAPS #21). Spotify never shows an exception ("Couldn't start radio. Try again."), but the raw
// text still matters for a bug report, so it goes to the log and the diagnostics file
// (`<cache>/Encore/audio.log`). Keep the wording and the patterns in step with `neterr.ts`:
// `FriendlyErrorTests` replays `neterr.check.ts`.
//
// The one call for everyone: `friendlyError(error, "Couldn't start radio")`. A store action that
// failed goes through `CoreActions.run`, which also reverts the optimistic UI and toasts.
package app.spotless.app

import app.spotless.core.CoreClient
import app.spotless.core.CoreFailure
import app.spotless.core.CoreLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

val errorLog = CoreLogger("spotless.error")

object FriendlyError {
    /// Plain-language wording for each failure family (`DEFAULT_ERROR_WORDS` on the desktop).
    data class Words(
        val unreachable: String = "Can't reach YouTube Music. Check your connection.",
        val rateLimited: String = "YouTube is busy right now. Try again in a moment.",
        val signIn: String = "Sign in to do that.",
        val forbidden: String = "YouTube didn't allow that.",
        val notFound: String = "That isn't available any more.",
        /// The fallback when nothing better fits. A caller's own `context` beats it.
        val generic: String = "Something went wrong. Try again.",
    )
    val words = Words()

    private fun test(r: Regex, s: String): Boolean = r.containsMatchIn(s)

    /// What a dead connection looks like by the time it reaches here (reqwest, rustypipe, the
    /// loopback proxy, mpv and the orchestrator's own `Unreachable`).
    private val unreachable = Regex(
        """(?:\b(?:http|json): )?(?:error sending request|request or response body error|error trying to connect|dns error|failed to lookup address|connection (?:refused|reset|closed)|network is unreachable|no route to host|operation timed out|could not reach YouTube)""",
        RegexOption.IGNORE_CASE)
    /// Things only a program says (case-sensitive, like the desktop's).
    private val technical = Regex(
        """(?:\b[A-Z][a-zA-Z]*Error\b|\bError:|\berror:|\bexception\b|\bpanicked\b|::|=>|\{|\}|\[object |\bundefined\b|\bnull\b|\bNaN\b|\bhttps?://|\bstatus(?: code)? \d{3}\b|\bHTTP \d{3}\b|\b[45]\d\d\b|\bjson\b|\bserde\b|\binvalid type\b|\bmissing field\b|\bunknown variant\b|\bexpected\b.*\bat line\b|\bstructuredClone\b|\bfailed to (?:execute|parse|deserialize|decode)\b|\bcommand \w+ not found\b|\bPOST\b|\bGET\b)""")
    private val rateLimited = Regex("""\b429\b|too many requests|rate.?limit""", RegexOption.IGNORE_CASE)
    private val needsSignIn = Regex("""\b401\b|sign.?in required|login required|not signed in|unauthori[sz]ed""", RegexOption.IGNORE_CASE)
    private val forbidden = Regex("""\b403\b|forbidden|permission denied""", RegexOption.IGNORE_CASE)
    private val notFound = Regex("""\b404\b|not found|no longer available|unavailable""", RegexOption.IGNORE_CASE)
    private val startsLikeSentence = Regex("""^[A-Z“"'‘]""")
    private val endsLikeSentence = Regex("""[.!?…)”"']$""")

    /// Is this error the network rather than the request?
    fun isUnreachable(raw: String): Boolean = test(unreachable, raw)

    /// Already a sentence for a person: short, starts with a capital, ends in a full stop, no code.
    fun looksFriendly(msg: String): Boolean {
        val m = msg.trim()
        return m.isNotEmpty() && m.codePointCount(0, m.length) <= 140 && test(startsLikeSentence, m) && test(endsLikeSentence, m) && !test(technical, m)
    }

    /// Any thrown value as text: the core's own message, a string, or "Type: description".
    fun raw(e: Any?): String = when (e) {
        is CoreFailure -> e.message
        is CharSequence -> e.toString()
        is Throwable -> "${e.javaClass.simpleName}: ${e.message ?: e.toString()}"
        else -> e.toString()
    }

    /// The sentence to show for `e`. A message that is already friendly passes through (the core's
    /// own "This album has no radio." is), a known failure family gets its sentence, and anything
    /// else becomes `context` ("Couldn't start radio.") plus "Try again.", or the generic sentence.
    fun message(e: Any?, context: String? = null, words: Words = this.words): String {
        val raw = raw(e)
        if (isUnreachable(raw)) return words.unreachable
        // Only words someone wrote pass through (the core's message, a string): an exception's
        // "Type: description" can look like a sentence without being one.
        if (isText(e) && looksFriendly(raw)) return raw.trim()
        if (test(rateLimited, raw)) return words.rateLimited
        if (test(needsSignIn, raw)) return words.signIn
        if (test(forbidden, raw)) return words.forbidden
        if (test(notFound, raw) && context == null) return words.notFound
        var c = context?.trim(' ', '\t')
        if (!c.isNullOrEmpty()) {
            if (c.endsWith(".") || c.endsWith("!")) c = c.dropLast(1)
            return "$c. Try again."
        }
        return words.generic
    }

    private fun isText(e: Any?): Boolean = e is CharSequence || e is CoreFailure

    /// A cancelled task (a page closed mid-load) is not a failure anyone should hear about.
    fun isCancellation(e: Throwable): Boolean = e is CancellationException
}

/// The friendly sentence for `error`, with the raw text logged when it was rewritten (the
/// desktop's `toast.fail(e, context)` minus the toast). Use it for every error a person sees.
fun friendlyError(error: Any?, context: String? = null): String {
    val raw = FriendlyError.raw(error)
    val out = FriendlyError.message(error, context)
    if (out != raw.trim()) {
        errorLog.error("${context ?: "error"}: $raw")
        AppHooks.audioTrace?.invoke("ERROR ${context ?: "error"}: $raw")
    }
    return out
}

// MARK: store actions

/// Test-only failure injection, honoured by the mock core alone (the real core ignores it): unit
/// tests set `failing`, UI tests pass `-fail like,addToPlaylist` (or `*` for everything).
object CoreFaults {
    @Volatile var failing: Set<String> = LaunchArguments.string("fail")?.split(",")?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

    fun check(action: String, core: CoreClient) {
        if (!(core.isMockCore && (failing.contains(action) || failing.contains("*")))) return
        throw CoreFailure("http: HTTP status server error (500 Internal Server Error) for $action")
    }
}

/// How a store runs one user action on the core. On failure the optimistic UI is reverted, the
/// raw error is logged and a friendly sentence is reported (`AppModel` toasts it with the error
/// buzz). Never a silent swallow for something a person did.
class CoreActions(val core: CoreClient) {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /// Where failure sentences go; `AppModel` points it at its toast.
    var report: (String) -> Unit = {}
    /// The latest action, for tests to await.
    var last: Deferred<Boolean>? = null
        private set

    /// Runs `op`; returns the error (null on success). No revert, no report.
    suspend fun attempt(action: String, op: suspend () -> Unit): Throwable? =
        try { CoreFaults.check(action, core); op(); null } catch (e: Throwable) { e }

    /// Runs `op` in the background; on failure `revert()`, then report `friendlyError(e, context)`.
    fun run(action: String, context: String, revert: (() -> Unit)? = null, op: suspend () -> Unit): Deferred<Boolean> {
        val t = scope.async { perform(action, context, revert, op) }
        last = t
        return t
    }

    /// The same, awaited in place: true on success.
    suspend fun perform(action: String, context: String, revert: (() -> Unit)? = null, op: suspend () -> Unit): Boolean {
        val e = attempt(action, op) ?: return true
        revert?.invoke()
        if (FriendlyError.isCancellation(e)) return false
        report(friendlyError(e, context))
        return false
    }
}
