// Lane P3 (docs/compare/SYNC-GAPS.md §3): the friendly-error mapping (a replay of the desktop's
// `ui/src/lib/neterr.check.ts`), no silent mock fallback (the error screen), and every user action
// that fails reverts its optimistic UI and toasts. Port of ios/Encore/EncoreTests/HardeningTests.swift
// (not ported: the error-screen snapshot, and the Add to playlist cases, whose `AddToPlaylistSave`
// lives with the picker in Components).
package app.spotless.app

import app.spotless.core.BrowseItem
import app.spotless.core.BrowseKind
import app.spotless.core.CoreEvent
import app.spotless.core.CoreFailure
import app.spotless.core.MockCoreClient
import app.spotless.core.PlayContext
import app.spotless.core.SongItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.junit.Assert.*
import org.junit.Test

// MARK: friendly errors (same cases as neterr.check.ts)

class FriendlyErrorTests {
    private val W = FriendlyError.words
    private val REQWEST = "http: error sending request for url (https://music.youtube.com/youtubei/v1/browse)"

    @Test fun testWordingMatchesTheDesktop() {
        // ui/src/lib/neterr.ts DEFAULT_ERROR_WORDS, word for word.
        assertEquals("Can't reach YouTube Music. Check your connection.", W.unreachable)
        assertEquals("YouTube is busy right now. Try again in a moment.", W.rateLimited)
        assertEquals("Sign in to do that.", W.signIn)
        assertEquals("YouTube didn't allow that.", W.forbidden)
        assertEquals("That isn't available any more.", W.notFound)
        assertEquals("Something went wrong. Try again.", W.generic)
    }

    @Test fun testTheNetworkIsRecognised() {
        assertTrue(FriendlyError.isUnreachable(REQWEST))
        assertTrue(FriendlyError.isUnreachable("http: request or response body error for url (https://music.youtube.com/)"))
        assertTrue(FriendlyError.isUnreachable("could not reach YouTube. Check your connection and try again (no client answered)"))
        for (other in listOf(
            "Your YouTube Music session expired, open the account menu and sign in again.",
            "This track is already in the playlist.",
            "http: HTTP status client error (404 Not Found) for url (https://music.youtube.com/)",
            "json: invalid type: null, expected a string at line 1 column 8",
            "Couldn't load this track. The stream link was refused.",
            "this file is no longer on your disk: /home/me/gone.flac",
        )) {
            assertFalse(other, FriendlyError.isUnreachable(other))
        }
    }

    @Test fun testFriendlySentencesPassThrough() {
        for (fine in listOf(
            "This album has no radio.",
            "YouTube has no radio for this.",
            "Couldn't load this track. The stream link was refused.",
            "Your YouTube Music session expired, open the account menu and sign in again.",
        )) {
            assertTrue(fine, FriendlyError.looksFriendly(fine))
            assertEquals(fine, friendlyError(fine, "Couldn't start radio"))
        }
    }

    @Test fun testRawTextNeverReachesTheToast() {
        for (raw in listOf(
            "http: HTTP status client error (404 Not Found) for url (https://music.youtube.com/)",
            "json: invalid type: null, expected a string at line 1 column 8",
            "DataCloneError: Failed to execute 'structuredClone' on 'Window': #<Object> could not be cloned.",
            "no metadata client",
            "unknown radio kind: banana",
            "[object Object]",
            "TypeError: Cannot read properties of undefined (reading 'id')",
        )) {
            assertFalse(raw, FriendlyError.looksFriendly(raw))
            assertEquals(raw, "Couldn't start radio. Try again.", friendlyError(raw, "Couldn't start radio"))
            assertFalse("no raw text without a context either: $raw", friendlyError(raw).contains(":"))
        }
    }

    @Test fun testFailureFamilies() {
        assertEquals("the network wins over the context", W.unreachable, friendlyError(REQWEST, "Couldn't start radio"))
        assertEquals(W.rateLimited, friendlyError("HTTP 429 Too Many Requests"))
        assertEquals(W.signIn, friendlyError("http: HTTP status client error (401 Unauthorized)"))
        assertEquals(W.forbidden, friendlyError("http: HTTP status client error (403 Forbidden)"))
        assertEquals("404 without context", W.notFound, friendlyError("http: HTTP status client error (404 Not Found) for url (x)"))
        assertEquals("no double full stop", "Couldn't save. Try again.", friendlyError("oops", "Couldn't save."))
    }

    @Test fun testSwiftErrorsAndTheCoresOwnMessage() {
        class Boom : Exception()
        assertEquals("an exception with no context is the generic sentence", W.generic, friendlyError(Boom()))
        assertTrue("the raw text keeps the type for the log", FriendlyError.raw(Boom()).startsWith("Boom: "))
        assertEquals("the core's message as is", "nope", FriendlyError.raw(CoreFailure("nope")))
        assertEquals("This album has no radio.", friendlyError(CoreFailure("This album has no radio.")))
        assertEquals(W.unreachable, friendlyError(CoreFailure(REQWEST), "Couldn't play this"))
        assertTrue(FriendlyError.isCancellation(CancellationException()))
    }
}

// MARK: no silent mock fallback

class CoreBootTests : MainTest() {
    @Test fun testAFailedStartIsAnErrorScreenNeverTheMock() = run {
        var tries = 0
        val boot = CoreBoot { tries += 1; throw CoreFailure("database: unable to open database file (code 14)") }
        assertNull("no app, so no fixtures dressed up as your library", boot.app)
        assertEquals("database: unable to open database file (code 14)", boot.failure?.raw)
        boot.retry()
        assertEquals("Try again starts the core again", 2, tries)
        assertNotNull(boot.failure)
    }

    @Test fun testRetryRecovers() = run {
        var fail = true
        val boot = CoreBoot {
            if (fail) throw CoreFailure("locked")
            MockCoreClient()
        }
        assertNotNull(boot.failure)
        fail = false
        boot.retry()
        assertNotNull(boot.app)
        assertNull(boot.failure)
        boot.retry()
        assertEquals("a running app is never restarted", 2, boot.attempts)
    }

    @Test fun testTestsGetTheMock() {
        assertTrue("unit tests run on the mock", CoreBoot.usesMock)
        assertTrue(CoreBoot.makeCore(null) is MockCoreClient)
    }

    @Test fun testDiagnosticsCarryTheError() {
        val f = CoreStartFailure(raw = "database: disk I/O error")
        val report = Diagnostics.report(f)
        assertTrue(report.contains("database: disk I/O error"))
        assertTrue(report.contains("Android:"))
        val file = Diagnostics.write(f)
        assertEquals("diagnostics.txt", file.name)
        assertTrue(file.readText().contains("disk I/O error"))
    }
}

// MARK: revert and toast

class RevertAndToastTests : MainTest() {
    private lateinit var app: AppModel

    private fun test(block: suspend () -> Unit) = run {
        app = AppModel(core = MockCoreClient())
        app.start()
        try { block() } finally { CoreFaults.failing = emptySet() }
    }

    private fun failing(vararg actions: String) { CoreFaults.failing = actions.toSet() }
    private val toast: String? get() = app.toast?.text
    private fun song(id: String) = SongItem(videoId = id, title = "Song $id", artists = "A")

    @Test fun testFaultsAreScopedToTheNamedAction() = test {
        failing("like")
        val real = CoreActions(app.core)
        assertNotNull("the mock honours an injected fault", real.attempt("like") {})
        assertNull("only for the named action", real.attempt("other") {})
    }

    @Test fun testLikeRevertsTheHeart() = test {
        failing("like")
        val s = song("p3-like")
        app.toggleLike(s)
        assertTrue("optimistic: the heart fills at once", app.library.isLiked(s.videoId))
        settle(app.library.actions)
        assertFalse("and empties again when the core refuses", app.library.isLiked(s.videoId))
        assertEquals("Couldn't update Liked Songs. Try again.", toast)
    }

    @Test fun testLikeThatWorksStays() = test {
        val s = song("p3-like-ok")
        app.toggleLike(s)
        settle(app.library.actions)
        assertTrue(app.library.isLiked(s.videoId))
        assertEquals("Added to Liked Songs", toast)
    }

    @Test fun testPinReverts() = test {
        failing("pin")
        val before = app.library.snapshot.pinnedIds
        val item = BrowseItem(kind = BrowseKind.playlist, id = "LOCALPLAYLIST:p3", title = "P3")
        app.library.setPinned(item, true)
        assertEquals(item.id, app.library.snapshot.pinnedIds.first())
        settle(app.library.actions)
        assertEquals(before, app.library.snapshot.pinnedIds)
        assertEquals("Couldn't pin this. Try again.", toast)
    }

    @Test fun testSaveReports() = test {
        failing("save")
        val item = BrowseItem(kind = BrowseKind.album, id = "MPREb_p3", title = "Album")
        app.library.toggleSaved(item)
        settle(app.library.actions)
        assertFalse(app.library.isSaved(item.id))
        assertEquals("Couldn't update Your Library. Try again.", toast)
    }

    @Test fun testPlayReports() = test {
        failing("play")
        app.player.play(listOf(song("a")), at = 0, context = PlayContext(kind = PlayContext.Kind.song, id = null, title = "x"))
        settle(app.player.actions)
        assertEquals("Couldn't play this. Try again.", toast)
        app.player.playSingle(song("b"))
        settle(app.player.actions)
        assertEquals("Couldn't play this song. Try again.", toast)
    }

    @Test fun testPauseReverts() = test {
        failing("pause")
        val was = app.player.paused
        app.player.togglePause()
        assertNotEquals(was, app.player.paused)
        settle(app.player.actions)
        assertEquals(was, app.player.paused)
        assertNotNull(toast)
    }

    @Test fun testQueueNeverSaysAddedWhenItWasnt() = test {
        failing("queue")
        app.queue(listOf(song("q")))
        settle(app.player.actions)
        assertEquals("Couldn't add to queue. Try again.", toast)
        delay(100)
        assertEquals("no late \"Added to queue\"", "Couldn't add to queue. Try again.", toast)
    }

    @Test fun testQueueThatWorksSaysSo() = test {
        app.queue(listOf(song("q2")))
        settle(app.player.actions)
        delay(100)
        assertEquals("Added to queue", toast)
    }

    @Test fun testPlaybackErrorIsFriendly() = test {
        app.apply(CoreEvent.PlaybackError("http: HTTP status client error (403 Forbidden) for url (https://rr1---sn.googlevideo.com/x)"))
        assertEquals("YouTube didn't allow that.", toast)
        app.apply(CoreEvent.PlaybackError("mpv: loading failed (code -13)"))
        assertEquals("Couldn't play this song. Try again.", toast)
    }

    // MARK: podcasts, downloads, settings

    @Test fun testFollowAndSaveEpisodeRevert() = test {
        failing("follow", "saveEpisode")
        val show = app.podcasts.follows.firstOrNull() ?: error("the mock follows some shows")
        assertFalse(app.podcasts.toggleFollow(show))
        assertFalse(app.podcasts.isFollowed(show.id))
        settle(app.podcasts.actions)
        assertTrue("unfollow refused: still followed", app.podcasts.isFollowed(show.id))
        assertEquals("Couldn't unfollow this show. Try again.", toast)

        val ep = app.podcasts.saved.firstOrNull() ?: error("the mock saves some episodes")
        app.podcasts.toggleSaved(ep)
        settle(app.podcasts.actions)
        assertTrue(app.podcasts.isSaved(ep))
        assertEquals("Couldn't update Your Episodes. Try again.", toast)
    }

    @Test fun testSettingReverts() = test {
        failing("setting")
        app.settings.set("p3_switch", true)
        assertTrue(app.settings.bool("p3_switch"))
        settle(app.settings.actions)
        assertFalse("the switch moves back", app.settings.bool("p3_switch"))
        assertEquals("Couldn't save that setting. Try again.", toast)
    }
}
