// DEV ONLY: the mock's side of the actions stream ios-wire moved from UI-local state onto the core
// (Smart Shuffle −/+, Storage, move to folder, more show episodes, add to playlist, collection radio).
package app.spotless.core

import kotlin.math.max
import kotlin.random.Random

abstract class MockCoreWire(fixtures: FixtureSource) : MockCoreE2E(fixtures) {
    override suspend fun smartShuffleRemove(videoId: String): SmartShuffleState {
        val s = withLock {
            fs.smartShuffle = fs.smartShuffle.copy(recIds = fs.smartShuffle.recIds.filter { it != videoId })
            val i = items.indexOfFirst { it.videoId == videoId }
            if (i >= 0 && i != current) {
                items.removeAt(i)
                if (i < current) current -= 1
            }
            fs.smartShuffle
        }
        emit("queue-changed", withLock { queuePayload() })
        emit("smart-shuffle-changed", s)
        return s
    }

    override suspend fun smartShuffleKeep(videoId: String): SmartShuffleState {
        val s = withLock {
            fs.smartShuffle = fs.smartShuffle.copy(recIds = fs.smartShuffle.recIds.filter { it != videoId })
            fs.smartShuffle
        }
        withLock { items.firstOrNull { it.videoId == videoId } }?.let { setLiked(it, liked = true) }
        emit("smart-shuffle-changed", s)
        return s
    }

    override suspend fun cacheSize(): Double = withLock { (fs.settings["mock_cache_bytes"] ?: "").toDoubleOrNull() ?: 184_000_000.0 }
    override suspend fun clearCaches() { withLock { fs.settings["mock_cache_bytes"] = "0" } }

    override suspend fun moveToFolder(itemId: String, folderId: String?) {
        withLock {
            for (i in fs.folders.indices) fs.folders[i] = fs.folders[i].copy(items = fs.folders[i].items.filter { it != itemId })
            if (folderId != null) {
                val i = fs.folders.indexOfFirst { it.id == folderId }
                if (i >= 0) fs.folders[i] = fs.folders[i].copy(items = fs.folders[i].items + itemId)
            }
            for (p in playlists) if (p.meta.id == itemId) p.meta = p.meta.copy(folderId = folderId)
        }
        emit("library-changed", mapOf("scope" to "folders"))
    }

    /// The fixture holds one page of episodes: there is never a next one.
    override suspend fun podcastShowMore(id: String, continuation: String, sort: EpisodeSort): PodcastEpisodePage =
        PodcastEpisodePage(episodes = emptyList(), continuation = null)

    override suspend fun addToPlaylist(id: String, songs: List<SongItem>) {
        if (!isLocalPlaylistId(id) && withLock { ytIndexLocked(id) } != null) { addToYouTubePlaylist(id, songs = songs); return }
        withLock {
            val p = playlists.firstOrNull { it.meta.id == id } ?: return@withLock
            p.items = p.items + songs
            p.meta = p.meta.copy(count = p.items.size, updatedAt = nowSecs())
        }
        emit("library-changed", mapOf("scope" to "playlists"))
    }

    override suspend fun startRadio(kind: String, id: String, name: String?) {
        val list = poolSlice(Random.nextInt(max(pool.size, 1)), 25)
        playPlaylist(items = list, start = 0, context = PlayContext(kind = PlayContext.Kind.radio, id = id, title = "${name ?: ""} Radio"), shuffle = false)
    }
}
