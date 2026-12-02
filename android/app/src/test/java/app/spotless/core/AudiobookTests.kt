// stream: audiobooks — the book models decode the core's JSON and the mock's saved books. The
// store half of testSaveToggleAndGenreIds (AudiobookStore, ShelfGridView, HomeStore.shortcut) is
// with the app/screens tests; testRealCoreAudiobooks is live-only (needs the Rust core).
package app.spotless.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AudiobookTests {
    /// The shape `audiobook_page` answers (crates/core/src/audiobooks): camelCase, nullable extras.
    @Test fun testPageDecodesCoreJson() {
        val json = """
        {"book":{"id":"pride_and_prejudice_librivox","title":"Pride and Prejudice","author":"Jane Austen","narrator":"Various narrators",
         "thumbnail":"https://archive.org/download/x/c.jpg","description":"A novel.","durationSecs":47204,"chapterCount":2,
         "genres":["Romance"],"language":"English","saved":true,"progress":0.25},
         "chapters":[{"id":"PODURL:https://archive.org/download/x/1.mp3","showId":"abook:pride_and_prejudice_librivox","showTitle":"Pride and Prejudice",
           "title":"Chapters 1-3","publishedAt":null,"durationSecs":1132,"description":null,"thumbnail":null,"videoId":null,
           "enclosureUrl":"https://archive.org/download/x/1.mp3","guid":null,"isVideo":false,
           "progress":{"positionSecs":300,"durationSecs":1132,"fraction":0.26,"played":false,"updatedAt":1700000000},"saved":false}],
         "resume":{"index":0,"started":true,"finished":false},"librivoxUrl":null}
        """
        val p = decodeJson<AudiobookPage>(json)
        assertEquals("Various narrators", p.book.narrator)
        assertEquals(0.25, p.book.progress!!, 0.0)
        assertEquals(true, p.chapters.firstOrNull()?.song?.isEpisode)
        assertEquals("pride_and_prejudice_librivox", audiobookId(fromShow = p.chapters.firstOrNull()?.showId))
        assertNull(audiobookId(fromShow = "https://feed"))
        assertTrue(p.resume.started)
        assertEquals(BrowseKind.audiobook, p.book.card.kind)
    }

    @Test fun testSaveToggleOnMock() = runBlocking {
        val core = MockCoreClient()
        val book = MockCoreClient.mockBooks[0]
        core.audiobookSave(book, saved = true)
        assertEquals(listOf(book.id), core.audiobookSaved().map { it.id })
        assertTrue(core.audiobookPage(book.id).book.saved)
        assertEquals("ab_saved", core.audiobookHome().first().id)
        core.audiobookSave(book, saved = false)
        assertTrue(core.audiobookSaved().isEmpty())
        val page = core.audiobookPage(book.id)
        assertEquals(6, page.chapters.size)
        assertEquals(book.id, core.audiobookForChapter(page.chapters[2].id)?.book?.id)
        assertEquals(listOf("ab_popular", "ab_genres", "ab_genre:mystery"), core.audiobookHome().map { it.id })
    }
}
