// Stream ios-sync2: the signed-in YouTube account's library and playlist edits, the desktop's
// `get_library*` / `add_to_playlist` / `remove_*_from_playlist` / `move_in_playlist` /
// `create_playlist` / `edit_playlist_details` / `delete_playlist` / `subscribe` /
// `set_album_saved` / `playlist_index` / `lib_mark_synced`. Its own interface, like `AccountClient`,
// so `CoreClient` stays as it is; both clients implement it. The store is App/YouTubeLibrary.kt.
//
// The existing playlist calls (`addToPlaylist(id, songs)`, `removeFromPlaylistVideos(id, videoIds)`,
// `updatePlaylist`, `deletePlaylist`) take either kind of id: a playlist on this phone goes to the
// `lib_*` commands, one on the account comes here (`isLocalPlaylistId`), as the desktop's
// `addToOne` routes it.
package app.spotless.core

/// A playlist kept on this phone (no account owns it).
fun isLocalPlaylistId(id: String): Boolean = id.startsWith("LOCALPLAYLIST:")

interface YouTubeLibraryClient {
    suspend fun getLibrary(): List<BrowseItem>                                              // get_library
    suspend fun getLibraryAlbums(): List<BrowseItem>                                        // get_library_albums
    suspend fun getLibraryArtists(): List<BrowseItem>                                       // get_library_artists
    suspend fun getLibrarySubscriptions(): List<BrowseItem>                                 // get_library_subscriptions
    suspend fun subscribe(channelId: String, subscribed: Boolean)                           // subscribe
    /// An album's like (its `OLAK5uy_…` audio playlist) or a saved playlist's.
    suspend fun setAlbumSaved(playlistId: String, saved: Boolean)                           // set_album_saved
    /// videoId → your own playlists holding it (no network).
    suspend fun playlistIndex(): Map<String, List<String>>                                  // playlist_index
    /// Re-crawl your playlists when the index is stale, then answer it.
    suspend fun syncPlaylistIndex(): Map<String, List<String>>                              // sync_playlist_index
    /// Library playlists you can't edit (saved from someone else).
    suspend fun readonlyPlaylists(): List<String>                                           // readonly_playlists
    /// A new playlist on the account (`local: false`); answers its id. Swift `createPlaylist(title:)`.
    suspend fun createYouTubePlaylist(title: String): String                                // create_playlist
    /// `public`: true / false sets who can see it on YouTube (null leaves it).
    suspend fun editPlaylistDetails(playlistId: String, name: String?, description: String?, public: Boolean?) // edit_playlist_details
    /// Swift `deletePlaylist(playlistId:)`.
    suspend fun deleteYouTubePlaylist(playlistId: String)                                   // delete_playlist
    /// False when YouTube already had it (nothing added).
    suspend fun addToPlaylist(playlistId: String, videoId: String): Boolean                 // add_to_playlist
    suspend fun removeFromPlaylist(playlistId: String, videoId: String, setVideoId: String) // remove_from_playlist
    /// `(videoId, setVideoId)` pairs, all or nothing.
    suspend fun removeManyFromPlaylist(playlistId: String, tracks: List<Pair<String, String>>) // remove_many_from_playlist
    /// `before` null moves it to the end.
    suspend fun moveInPlaylist(playlistId: String, setVideoId: String, before: String?)     // move_in_playlist
    /// A save on this phone that the account now holds too.
    suspend fun markSynced(ids: List<String>)                                               // lib_mark_synced
    /// The thumbs YouTube keeps (`rate`): a like mirrored to the account.
    suspend fun rate(videoId: String, rating: Rating)                                       // rate

    /// Every song, one add each (YouTube's add takes one video). Answers how many it took.
    suspend fun addToYouTubePlaylist(id: String, songs: List<SongItem>): Int {
        var added = 0
        for (s in songs) if (addToPlaylist(playlistId = id, videoId = s.videoId)) added += 1
        return added
    }

    /// Take these videos out of an account playlist: its rows are found by `setVideoId` on the
    /// playlist's page, then removed in one request.
    suspend fun removeFromYouTubePlaylist(id: String, videoIds: List<String>, page: PlaylistPage) {
        val want = videoIds.toSet()
        val tracks = page.items.filter { it.videoId in want }.mapNotNull { s -> s.setVideoId?.let { s.videoId to it } }
        if (tracks.isEmpty()) return
        removeManyFromPlaylist(playlistId = id, tracks = tracks)
    }

    /// Reorder an account playlist to `target` (setVideoIds), one move per row out of place.
    suspend fun reorderYouTubePlaylist(id: String, from: List<String>, to: List<String>) {
        for ((row, before) in playlistMoves(from, to)) moveInPlaylist(playlistId = id, setVideoId = row, before = before)
    }
}

/// The plan `reorderYouTubePlaylist` follows, pure (tests): each move as (setVideoId, before).
fun playlistMoves(from: List<String>, to: List<String>): List<Pair<String, String>> {
    val now = from.filter { it in to }.toMutableList()
    val out = ArrayList<Pair<String, String>>()
    for ((i, want) in to.withIndex()) {
        if (!(i < now.size && now[i] != want)) continue
        out.add(want to now[i])
        now.removeAll { it == want }
        now.add(i, want)
    }
    return out
}

/// `get_library` rows that belong to the account (the snapshot already has the rest). Swift keeps
/// these on the store (`YouTubeLibrary.isAccountRow` / `.onRepeatId`), which forwards here.
fun youTubeIsAccountRow(item: BrowseItem): Boolean =
    item.kind == BrowseKind.playlist && item.id != likedPlaylistId && item.id != youTubeOnRepeatId && !isLocalPlaylistId(item.id)
const val youTubeOnRepeatId = "LIMUSIC_ON_REPEAT"
