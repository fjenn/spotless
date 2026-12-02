// DEV ONLY: stream: audiobooks — the mock's LibriVox books (two fixture books, saved set and
// chapter progress in memory). Same shapes as `crates/core/src/audiobooks`.
package app.spotless.core

private val mockBooksLock = Any()
private var mockSavedBooks: MutableList<String> = ArrayList()

internal val mockBooksValue: List<Audiobook> = listOf(
    Audiobook(id = "pride_and_prejudice_librivox", title = "Pride and Prejudice", author = "Jane Austen", narrator = "Various narrators",
              thumbnail = "https://archive.org/services/img/pride_and_prejudice_librivox",
              description = "Pride and Prejudice is the most famous of Jane Austen's novels, and its opening is one of the most famous lines in English literature.",
              durationSecs = 47204.0, chapterCount = 6, genres = listOf("Romance"), language = "English", saved = false),
    Audiobook(id = "adventures_holmes", title = "The Adventures of Sherlock Holmes", author = "Sir Arthur Conan Doyle", narrator = "Ruth Golding",
              thumbnail = "https://archive.org/services/img/adventures_holmes",
              description = "Twelve stories of the great detective.", durationSecs = 37800.0, chapterCount = 6, genres = listOf("Mystery"), language = "English", saved = false),
)

abstract class MockCoreAudiobooks(fixtures: FixtureSource) : MockCoreFeatures(fixtures) {
    private fun mockChapters(b: Audiobook): List<PodcastEpisode> = (1..6).map { i ->
        val url = "https://archive.org/download/${b.id}/chapter_${i}_64kb.mp3"
        val id = "PODURL:$url"
        val p = withLock { fs.progress[id] } ?: EpisodeProgress(positionSecs = 0.0, durationSecs = 0.0, fraction = 0.0, played = false, updatedAt = 0.0)
        PodcastEpisode(id = id, showId = "abook:${b.id}", showTitle = b.title, title = "Chapter $i", publishedAt = null,
                       durationSecs = 900 + (i * 60).toDouble(), description = null, thumbnail = b.thumbnail, videoId = null,
                       enclosureUrl = url, guid = null, isVideo = false, progress = p, saved = false)
    }

    /// Dev only, roughly the core's rule: the started chapter, else the first unheard one.
    private fun mockResume(ch: List<PodcastEpisode>): AudiobookResume {
        val i = ch.indexOfFirst { it.progress.started }
        if (i >= 0) return AudiobookResume(index = i, started = true, finished = false)
        val any = ch.any { it.progress.played }
        return AudiobookResume(index = if (any) (ch.indexOfFirst { !it.progress.played }.takeIf { it >= 0 } ?: 0) else 0, started = any, finished = false)
    }

    private fun savedFlag(b: Audiobook): Audiobook = b.copy(saved = synchronized(mockBooksLock) { mockSavedBooks.contains(b.id) })

    override suspend fun audiobookSearch(query: String): List<Audiobook> {
        val q = query.lowercase()
        return mockBooksValue.filter { it.title.lowercase().contains(q) || it.author.lowercase().contains(q) || q.isEmpty() }.map(::savedFlag)
    }

    override suspend fun audiobookHome(): List<Shelf> {
        fun card(b: Audiobook) = ShelfItem(kind = "audiobook", id = b.id, title = b.title, subtitle = b.author, thumbnail = b.thumbnail, explicit = false)
        // The core's genre tiles (audiobooks/ia.rs): the shared palette in order.
        val p = mockBrowseTilesPalette
        val genres = listOf(Triple("mystery", "Mystery", p[0]), Triple("romance", "Romance", p[1]), Triple("adventure", "Adventure", p[2]), Triple("children", "Kids", p[6]))
        val out = ArrayList<Shelf>()
        val saved = audiobookSaved()
        if (saved.isNotEmpty()) out.add(Shelf(id = "ab_saved", title = "Your audiobooks", layout = Shelf.Layout.cards, source = "local", items = saved.map(::card)))
        out.add(Shelf(id = "ab_popular", title = "Popular audiobooks", layout = Shelf.Layout.cards, source = "youtube", items = mockBooksValue.map(::card)))
        out.add(Shelf(id = "ab_genres", title = "Browse by genre", layout = Shelf.Layout.moods, source = "local",
                      items = genres.mapIndexed { i, g ->
                          // The core's rule: a genre's top book is its tile's art.
                          ShelfItem(kind = "audiobook_genre", id = g.first, title = g.second, thumbnail = mockBooksValue[i % mockBooksValue.size].thumbnail,
                                    explicit = false, params = g.first, color = g.third)
                      }))
        out.add(Shelf(id = "ab_genre:mystery", title = "Mystery", subtitle = "Audiobooks", layout = Shelf.Layout.cards, source = "youtube", items = listOf(card(mockBooksValue[1]))))
        return out
    }

    override suspend fun audiobookGenre(genre: String): List<Audiobook> = mockBooksValue.map(::savedFlag)

    override suspend fun audiobookPage(id: String): AudiobookPage {
        val b = mockBooksValue.firstOrNull { it.id == id } ?: throw CoreFailure("This audiobook has no chapters to play")
        val ch = mockChapters(b)
        return AudiobookPage(book = savedFlag(b), chapters = ch, resume = mockResume(ch), librivoxUrl = "https://librivox.org/")
    }

    override suspend fun audiobookForChapter(id: String): AudiobookPage? {
        val b = mockBooksValue.firstOrNull { id.contains("/${it.id}/") } ?: return null
        return audiobookPage(b.id)
    }

    override suspend fun audiobookSave(book: Audiobook, saved: Boolean) {
        synchronized(mockBooksLock) {
            mockSavedBooks.removeAll { it == book.id }
            if (saved) mockSavedBooks.add(0, book.id)
        }
    }

    override suspend fun audiobookSaved(): List<Audiobook> {
        val ids = synchronized(mockBooksLock) { mockSavedBooks.toList() }
        return ids.mapNotNull { id -> mockBooksValue.firstOrNull { it.id == id } }.map { it.copy(saved = true) }
    }
}
