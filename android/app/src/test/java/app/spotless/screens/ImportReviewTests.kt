// The import's flow and view logic (ImportReviewTests.swift and the assertions of
// ImportSnapshotTests.swift; their snapshots are compared by hand through ImportActivity): the
// summary, the check list, Looks right / Leave out through `import_pick`, Looks good (create), and
// the Done line of a re-imported playlist.
package app.spotless.screens

import app.spotless.app.AppModel
import app.spotless.app.MainTest
import app.spotless.core.CoreEvent
import app.spotless.core.ImportListPreview
import app.spotless.core.ImportResult
import app.spotless.core.ImportRow
import app.spotless.core.ImportSnapshot
import app.spotless.core.MockCoreClient
import app.spotless.design.Metrics
import app.spotless.shell.chromeHeight
import kotlinx.coroutines.delay
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ImportReviewTests : MainTest() {
    private val link = "https://open.spotify.com/user/alex"
    private val json = Json { ignoreUnknownKeys = true }

    @Before fun resetFlow() = ImportFlow.shared.reset()

    private suspend fun mockApp(): AppModel = AppModel(core = MockCoreClient().also { it.importStepMs = 10 }).also { it.start() }

    /// The export read and matched on the mock core, sitting in review.
    private suspend fun review(app: AppModel) {
        val f = ImportFlow.shared
        f.live = false
        f.readFile("/tmp/my_spotify_data.zip", app)
        f.start(app)
        repeat(40) { if (app.core.importStatus()?.phase != "review") delay(150) }
        f.snapshot = app.core.importStatus()
        f.openReview(app)
    }

    // MARK: ImportSnapshotTests

    @Test fun testLinkStep() = run {
        val app = mockApp()
        ImportFlow.shared.handle(mapOf("step" to "link"), app)
        assertEquals(ImportFlow.Step.link, ImportFlow.shared.step)
        assertEquals(ImportFlow.Step.welcome, ImportFlow.shared.back)
        ImportFlow.shared.handle(mapOf("step" to "export"), app)
        assertEquals(ImportFlow.Step.export, ImportFlow.shared.step)
    }

    @Test fun testProfilePreview() = run {
        val app = mockApp()
        val f = ImportFlow.shared
        f.link = link
        f.read(app)
        assertEquals(ImportFlow.Step.preview, f.step)
        assertEquals(10, f.picked.size)
        assertEquals("Import 10 playlists", importButtonTitle(f.preview!!.lists, f.picked))
    }

    @Test fun testLinkError() = run {
        val app = mockApp()
        val f = ImportFlow.shared
        f.link = "not a link"
        f.read(app)
        assertEquals("That link didn't work. In Spotify, use Share › Copy link.", f.error)
        assertEquals(ImportFlow.Step.welcome, f.step)
        assertFalse(f.busy)
    }

    @Test fun testExportPreview() = run {
        val app = mockApp()
        val f = ImportFlow.shared
        f.readFile("/tmp/my_spotify_data.zip", app)
        assertNotNull(f.preview?.history)
        assertEquals("Import 6 items", importButtonTitle(f.preview!!.lists, f.picked))
        assertTrue(importNote(f.preview)!!.startsWith("Your listening history ("))
    }

    @Test fun testButtonTitles() {
        fun l(kind: String) = ImportListPreview(kind = kind, name = "x", count = 1, skipped = 0, truncated = false)
        assertEquals("Import album", importButtonTitle(listOf(l("album")), setOf(0)))
        assertEquals("Import playlist", importButtonTitle(listOf(l("playlist")), setOf(0)))
        assertEquals("Import 1 playlist", importButtonTitle(listOf(l("playlist"), l("liked")), setOf(0)))
        assertEquals("Import 2 items", importButtonTitle(listOf(l("playlist"), l("liked")), setOf(0, 1)))
        assertEquals("Jan 2021", monthYear(1_610_000_000.0))
    }

    @Test fun testNotNowMarksDone() = run {
        val app = mockApp()
        ImportFlow.install()
        app.router.handle("encore://import", app)
        assertTrue(app.importOpen)
        app.importOfferAnswered()
        delay(100)
        assertFalse(app.shouldOfferImport())
    }

    // MARK: ImportReviewTests

    /// The summary leads: "N songs matched", Looks good, and one quiet link. No rows are loaded
    /// until the link is used (stream onboard).
    @Test fun testReviewSummary() = run {
        val app = mockApp()
        review(app)
        val f = ImportFlow.shared
        assertEquals(ImportFlow.Step.review, f.step)
        assertTrue("nothing loaded before Check", f.rows.isEmpty())
        val s = f.snapshot!!
        assertEquals(s.matched + s.check, f.readyCount)
        assertEquals("Check ${s.check} uncertain ones", f.checkTitle)
        assertEquals("Adds 5 playlists and your Liked Songs to Your Library.", f.addsLine)
        assertEquals("Create 5 playlists", f.createTitle)
    }

    @Test fun testSummaryLinkWithoutUncertainOnes() = run {
        val app = mockApp()
        review(app)
        val f = ImportFlow.shared
        f.snapshot = f.snapshot?.copy(check = 0)
        assertEquals("See ${f.snapshot?.missing ?: 0} not found", f.checkTitle)
        f.snapshot = f.snapshot?.copy(missing = 0)
        assertEquals("See all songs", f.checkTitle)
    }

    /// The check list: uncertain first, then not found; the matched ones only on request.
    @Test fun testCheckList() = run {
        val app = mockApp()
        review(app)
        val f = ImportFlow.shared
        f.openCheck(app)
        assertEquals(ImportFlow.Step.check, f.step)
        assertEquals(ImportFlow.Step.review, f.back)
        assertNull(f.tiers["matched"])
        assertFalse(f.tiers["check"]?.isEmpty() ?: true)
        assertFalse(f.tiers["missing"]?.isEmpty() ?: true)
        assertTrue(f.tiers["check"]!!.all { it.tier == "check" && it.pick != null && it.candidates.isNotEmpty() })
        assertTrue(f.tiers["missing"]!!.all { it.pick == null })
        assertEquals("uncertain ones lead", "check", f.rows.firstOrNull()?.tier)
    }

    @Test fun testCheckListShowsMatched() = run {
        val app = mockApp()
        review(app)
        val f = ImportFlow.shared
        f.openCheck(app)
        f.loadRows(app, tier = "matched")
        assertTrue(f.tiers["matched"]!!.all { it.candidates.isEmpty() && it.pick != null })
        assertEquals("matched", f.rows.lastOrNull()?.tier)
    }

    @Test fun testSettledRows() = run {
        val app = mockApp()
        review(app)
        val f = ImportFlow.shared
        f.openCheck(app)
        val rows = f.rows
        f.choosing = rows[0]
        f.choose(rows[0], rows[0].candidates[1], app) // another candidate
        f.choose(rows[1], null, app)                  // left out
        f.choose(rows[2], rows[2].pick, app)          // looks right
        assertEquals(true, f.settled[f.rows[0].key])
        assertEquals(f.rows[0].candidates[1].videoId, f.rows[0].pick?.videoId)
        assertEquals(false, f.settled[f.rows[1].key])
        assertEquals(true, f.settled[f.rows[2].key])
        assertNull(f.choosing)
    }

    @Test fun testPickMovesCounts() = run {
        val app = mockApp()
        review(app)
        val f = ImportFlow.shared
        f.openCheck(app)
        val before = f.snapshot!!
        f.choose(f.rows[0], null, app)
        assertEquals(before.check - 1, f.snapshot?.check)
        assertEquals(before.missing + 1, f.snapshot?.missing)
        f.choose(f.rows[1], f.rows[1].pick, app)
        assertEquals(before.matched + 1, f.snapshot?.matched)
        // The core's rows follow: the left-out one is under Not found now.
        val missing = app.core.importRows(tier = "missing")
        assertTrue(missing.any { it.key == f.rows[0].key })
    }

    @Test fun testCreateGoesToDone() = run {
        val app = mockApp()
        review(app)
        val f = ImportFlow.shared
        f.create(app)
        assertTrue(f.creating)
        assertEquals(ImportFlow.Step.progress, f.step)
        val s = app.core.importStatus()
        assertEquals("done", s?.phase)
        assertEquals(6, s?.results?.size)
    }

    @Test fun testCancelStopsOnDone() = run {
        val app = mockApp()
        val f = ImportFlow.shared
        f.live = false
        f.link = link
        f.read(app)
        f.start(app)
        assertEquals(ImportFlow.Step.progress, f.step)
        assertTrue(f.cancel(app))
        assertEquals("cancelled", f.snapshot?.phase)
        assertEquals(ImportFlow.Step.done, f.step)
    }

    // MARK: the bar while the screen is closed

    @Test fun testBarFollowsAHiddenImport() = run {
        ImportFlow.install()
        val app = mockApp()
        val f = ImportFlow.shared
        val plain = chromeHeight(app)
        f.link = link
        f.read(app)
        f.start(app)
        assertEquals(ImportFlow.Stage.matching, f.stage)
        assertEquals("pages end above the bar", plain + ImportBanner.height + Metrics.miniGap, chromeHeight(app))

        // Nobody polls: the events alone bring it to the point where it waits for you.
        repeat(60) { if (f.stage != ImportFlow.Stage.ready) delay(50) }
        assertEquals(ImportFlow.Stage.ready, f.stage)
        assertEquals("Import ready. Tap to finish", ImportBanner.text(f.snapshot))
        assertEquals("Your Spotify import is ready.", app.toast?.text)

        f.resume(app)
        assertTrue(app.importOpen)
        assertEquals(ImportFlow.Step.review, f.step)

        // A Spotify link opened meanwhile doesn't lose the import that waits.
        f.handle(mapOf("step" to "link"), app)
        assertEquals(ImportFlow.Stage.ready, f.stage)
        f.resume(app)
        assertEquals(ImportFlow.Step.review, f.step)

        // Over while hidden: a message, no bar, and the next opening isn't about this one.
        app.importOpen = false
        app.apply(CoreEvent.ImportProgress(f.snapshot!!.copy(phase = "done")))
        assertNull(f.stage)
        assertEquals("Your Spotify playlists are in your library.", app.toast?.text)
        assertEquals(plain, chromeHeight(app))
        assertEquals(ImportFlow.Step.welcome, f.step)
        f.resume(app)
        assertEquals("the message's Open", ImportFlow.Step.done, f.step)
    }

    @Test fun testBarText() {
        val s = ImportSnapshot(phase = "matching", total = 0, done = 0, matched = 0, check = 0, missing = 0,
                               lists = emptyList(), recent = emptyList(), step = listOf(0, 0), results = emptyList())
        assertEquals("Importing from Spotify", ImportBanner.text(s))
        assertEquals("Importing 120 of 400", ImportBanner.text(s.copy(total = 400, done = 120)))
        assertTrue(ImportBanner.text(s.copy(total = 400, done = 120, waitingUntil = 1_760_000_000)).startsWith("Import paused until "))
        assertEquals("Adding to Your Library", ImportBanner.text(s.copy(phase = "creating")))
    }

    @Test fun testResultLines() {
        fun r(added: Int, missing: Int, updated: Boolean?) =
            resultLine(ImportResult(kind = "playlist", name = "x", id = "LOCALPLAYLIST:1", local = true, added = added, missing = missing, removed = 0, updated = updated))
        assertEquals("8 songs", r(8, 0, null))
        assertEquals("Already imported • 1 new song", r(1, 0, true))
        assertEquals("Already imported • 0 new songs • 2 not found", r(0, 2, true))
        assertEquals("1 song • 1 not found", r(1, 1, false))
        assertEquals("Already in your Liked Songs",
                     resultLine(ImportResult(kind = "liked", name = "Liked Songs", id = "VLLM", local = true, added = 0, missing = 0, removed = 0)))
    }

    @Test fun testYouTubeLinks() {
        assertEquals("abc123", youTubeVideoId("https://music.youtube.com/watch?v=abc123&list=x"))
        assertEquals("xyz789", youTubeVideoId("https://youtu.be/xyz789?si=1"))
        assertEquals("sh0rt", youTubeVideoId("https://www.youtube.com/shorts/sh0rt"))
        assertNull(youTubeVideoId("Get Lucky Daft Punk"))
        assertNull(youTubeVideoId("https://open.spotify.com/track/1"))
    }

    @Test fun testDecodesCoreRows() {
        val text = """
        [{"key":"4uLU6hMCjMI75M1A2tKUQC","title":"Get Lucky","artists":"Daft Punk, Pharrell Williams","album":"Random Access Memories",
          "durationMs":369000,"tier":"check","pick":{"video_id":"5NV6Rdv1a3I","title":"Get Lucky","artists":"Daft Punk"},
          "candidates":[{"video_id":"5NV6Rdv1a3I","title":"Get Lucky","artists":"Daft Punk"}]}]
        """
        val rows = json.decodeFromString(ListSerializer(ImportRow.serializer()), text)
        assertEquals("5NV6Rdv1a3I", rows.firstOrNull()?.pick?.videoId)
        assertEquals("6:09", mmss(rows.firstOrNull()?.durationMs))
        val done = json.decodeFromString(ImportResult.serializer(), """{"kind":"playlist","name":"x","id":"LOCALPLAYLIST:3","local":true,"added":1,"missing":0,"removed":0,"updated":true}""")
        assertEquals(true, done.updated)
    }
}
