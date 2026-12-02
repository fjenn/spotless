// DEV ONLY: the mock's side of own-playlist editing and Clear queue (stream ios-e2e).
package app.spotless.core

abstract class MockCoreE2E(fixtures: FixtureSource) : MockCoreAudiobooks(fixtures) {
    override suspend fun whatsNewRefreshed(): WhatsNew = whatsNew()

    override suspend fun setHidden(song: SongItem, hidden: Boolean) {
        withLock { if (hidden) mockHidden.add(song.videoId) else mockHidden.remove(song.videoId) }
        emit("library-changed", mapOf("scope" to "hidden"))
    }

    override suspend fun clearQueued() {
        withLock {
            val cur = items.getOrNull(current)?.videoId
            items.removeAll { it.queued == true && it.videoId != cur }
            if (cur != null) items.indexOfFirst { it.videoId == cur }.takeIf { it >= 0 }?.let { current = it }
        }
        emit("queue-changed", withLock { queuePayload() })
    }

    override suspend fun updatePlaylist(id: String, name: String?, description: String?) {
        if (!isLocalPlaylistId(id) && withLock { ytIndexLocked(id) } != null) return editPlaylistDetails(playlistId = id, name = name, description = description, public = null)
        withLock {
            val p = playlists.firstOrNull { it.meta.id == id } ?: return@withLock
            if (name != null) p.meta = p.meta.copy(name = name)
            if (description != null) p.meta = p.meta.copy(description = description)
            p.meta = p.meta.copy(updatedAt = nowSecs())
        }
        emit("library-changed", mapOf("scope" to "playlists"))
    }

    override suspend fun deletePlaylist(id: String) {
        if (!isLocalPlaylistId(id) && withLock { ytIndexLocked(id) } != null) return deleteYouTubePlaylist(playlistId = id)
        withLock {
            val i = playlists.indexOfFirst { it.meta.id == id }
            if (i >= 0) mockTrash[id] = playlists.removeAt(i)
        }
        emit("library-changed", mapOf("scope" to "playlists"))
    }

    override suspend fun restorePlaylist(id: String) {
        withLock { mockTrash.remove(id)?.let { playlists.add(0, it) } }
        emit("library-changed", mapOf("scope" to "playlists"))
    }

    override suspend fun playlistEntries(id: String): List<PlaylistEntry> = withLock {
        val items = playlists.firstOrNull { it.meta.id == id }?.items ?: emptyList()
        items.mapIndexed { i, s -> PlaylistEntry(rowId = (i + 1).toLong(), position = i.toLong(), addedAt = 0, song = s) }
    }

    /// The mock's row ids are 1-based positions at the time of reading.
    override suspend fun removeFromPlaylist(id: String, rowIds: List<Long>) {
        withLock {
            val p = playlists.firstOrNull { it.meta.id == id } ?: return@withLock
            val drop = rowIds.map { it.toInt() - 1 }.toSet()
            p.items = p.items.filterIndexed { i, _ -> !drop.contains(i) }
            p.meta = p.meta.copy(count = p.items.size)
        }
        emit("library-changed", mapOf("scope" to "playlists"))
    }

    override suspend fun setPlaylistOrder(id: String, rowIds: List<Long>) {
        withLock {
            val p = playlists.firstOrNull { it.meta.id == id } ?: return@withLock
            val old = p.items
            p.items = rowIds.mapNotNull { r -> old.getOrNull(r.toInt() - 1) }
            p.meta = p.meta.copy(count = p.items.size)
        }
        emit("library-changed", mapOf("scope" to "playlists"))
    }
}
