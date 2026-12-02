// The app's only door to the core. Mirrors the mobile subset of the desktop `api.ts` (commands in,
// events out). `MockCoreClient` answers it from the desktop devmock fixtures; `RealCoreClient`
// answers it from the shared Rust core through `CoreBridge` (UniFFI), and nothing above this file
// changes.
//
// Swift tells overloads apart by argument label; the JVM can't, so three calls carry a longer name
// here: `removeFromPlaylistVideos` (Swift `removeFromPlaylist(id:videoIds:)`), and on
// `YouTubeLibraryClient` `createYouTubePlaylist` / `deleteYouTubePlaylist`.
package app.spotless.core

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/// The playing context a track list was started from (the "PLAYING FROM …" header, queue "Next from").
@Serializable
data class PlayContext(val kind: Kind, val id: String? = null, val title: String) {
    @Serializable
    enum class Kind(val rawValue: String) {
        playlist("playlist"), album("album"), artist("artist"), liked("liked"), search("search"), radio("radio"), song("song"),
        @SerialName("daily_mix") dailyMix("daily_mix"), audiobook("audiobook"),
    }
}

/// Same shape as the UniFFI callback interface: event name plus the JSON payload the desktop's
/// Tauri event carries (`queue-changed`, `now-playing`, `position`, `playback-state`, ...).
fun interface CoreEventListener {
    fun onEvent(name: String, json: String)
}

/// One event as it left the core: its name and JSON payload.
data class RawCoreEvent(val name: String, val json: String)

interface CoreClient {
    // browse / search
    suspend fun search(query: String): List<SongItem>
    suspend fun searchAll(query: String, recordHistory: Boolean): SearchResults
    suspend fun searchSuggestions(query: String): SearchSuggestions
    // stream: search2 — the mock composes the All view from its fixtures; the real core answers it.
    suspend fun searchOverview(query: String): SearchOverview {
        val r = searchAll(query, recordHistory = false)
        val p = try { podcastSearch(query) } catch (_: Exception) { PodcastSearchResults.empty }
        // Songs stay cards here (`songs: []` makes the Top list use `results.songs`): a card → song → card round trip
        // would rebuild the artist line from its runs.
        return SearchOverview(query = query, correction = null, results = r, songs = emptyList(), songsContinuation = null,
                              shows = p.shows, episodes = p.episodes, podsPending = false, topShow = null, podcastsFirst = false, tryThese = null)
    }
    suspend fun searchPage(query: String, filter: String, continuation: String?): SearchPage =
        searchPageFromAll(query, filter, continuation)
    suspend fun searchLyrics(query: String): List<LyricMatch> = emptyList()
    suspend fun searchBlendLyrics(query: String, songs: List<SongItem>, lyric: List<LyricMatch>, interacted: Boolean, topTitle: String?): LyricBlend =
        LyricBlend(songs = songs, leadTop = false, added = emptyList())
    suspend fun getHome(params: String?): HomePage
    suspend fun smartHome(): List<Shelf>
    suspend fun getMoods(): List<MoodSection>
    suspend fun getMoodArt(params: List<String>): Map<String, String>
    suspend fun getAlbum(id: String): AlbumPage
    suspend fun getArtist(id: String): ArtistPage
    suspend fun getPlaylist(id: String): PlaylistPage
    suspend fun getLyrics(videoId: String, title: String, artists: String, duration: Double?): Lyrics?

    // library
    suspend fun librarySnapshot(): LibrarySnapshot
    suspend fun recentContexts(limit: Int): List<RecentContext>
    suspend fun setLiked(song: SongItem, liked: Boolean)
    suspend fun setSaved(item: BrowseItem, saved: Boolean)
    suspend fun createPlaylist(name: String): LibPlaylist

    // playback
    suspend fun getQueue(): QueueState
    suspend fun getPlayback(): PlaybackSnapshot
    /// `startSecs` opens the start row that far in (a chapter tapped before its episode plays), in
    /// the same call, so it holds while the stream resolves. Core `play_playlist`.
    suspend fun playPlaylist(items: List<SongItem>, start: Int, context: PlayContext, shuffle: Boolean, startSecs: Double? = null)
    /// A single pick (a search result, a Home card, a song link): this song only, then Autoplay.
    /// `from` labels "Playing from" (the search query). Core `play`.
    suspend fun playSingle(song: SongItem, from: String?)
    /// stream: firstaudio. A finger came down on this song's row: resolve its stream now, so the
    /// tap (if it is one) starts from the cache. Fire and forget; the core rations it. Core `hint_play`.
    fun hintPlay(song: SongItem) {}
    suspend fun playIndex(index: Int)
    suspend fun startRadio(song: SongItem)
    suspend fun nextTrack()
    suspend fun prevTrack()
    suspend fun togglePause()
    suspend fun seek(position: Double)
    suspend fun toggleShuffle()
    suspend fun setRepeat(mode: RepeatMode)
    suspend fun addToQueue(items: List<SongItem>, from: String?)
    suspend fun playNext(items: List<SongItem>, from: String?)
    suspend fun removeFromQueue(index: Int)
    suspend fun moveInQueue(from: Int, to: Int)

    // playback extras (episodes: speed + 15 s skips; api.ts setPlaybackParams / seek)
    suspend fun setSpeed(rate: Double)
    /// Music: tempo, pitch and reverb at once (`set_playback_params`).
    suspend fun setPlaybackParams(effects: PlaybackEffects)
    suspend fun seekRelative(seconds: Double)

    // podcasts (api.ts podcast*)
    suspend fun podcastSearch(query: String): PodcastSearchResults
    suspend fun podcastShow(id: String, sort: EpisodeSort): PodcastShowPage
    suspend fun podcastEpisode(id: String): PodcastEpisode
    suspend fun podcastChapters(id: String, durationSecs: Double?): PodcastChapters // stream: chapters
    suspend fun podcastEpisodeVideo(id: String): EpisodeVideo? // stream: video-pods
    suspend fun podcastFollow(show: PodcastShow, follow: Boolean)
    suspend fun podcastFollows(): List<PodcastShow>
    suspend fun podcastSavedEpisodes(): List<PodcastEpisode>
    suspend fun podcastNewEpisodes(limit: Int): List<PodcastEpisode>
    suspend fun podcastContinueListening(limit: Int): List<PodcastEpisode>
    suspend fun podcastSaveEpisode(episode: PodcastEpisode, saved: Boolean)
    suspend fun podcastMarkPlayed(id: String, played: Boolean): EpisodeProgress

    // audio (api.ts audio stream)
    suspend fun audioSettings(): AudioSettings
    suspend fun eqInfo(): EqInfo
    suspend fun setEq(enabled: Boolean, gains: List<Double>, commit: Boolean): EqState
    suspend fun setEqPreset(name: String): EqState
    suspend fun setCrossfade(seconds: Int): Int
    suspend fun setNormalize(on: Boolean)
    suspend fun setVolumeLevel(level: VolumeLevel)
    suspend fun setSleepTimer(minutes: Int?, endOfTrack: Boolean): SleepState
    suspend fun cancelSleepTimer(): SleepState

    // smart (smart.md, smart2.md)
    suspend fun smartSettings(): SmartSettings
    suspend fun smartSetSetting(key: String, value: String)
    suspend fun madeForYou(): List<MfyCard>
    /// A Home "Your Mix" tile's songs (`smart_mix`; id `dailymix:<artist keys>`).
    suspend fun smartMix(id: String, size: Int?): List<SongItem>
    suspend fun whatsNew(): WhatsNew
    suspend fun whatsNewMarkSeen()
    suspend fun smartShuffleState(): SmartShuffleState
    suspend fun smartShuffleSet(on: Boolean): SmartShuffleState

    // downloads (downloads.md)
    suspend fun downloadsSnapshot(): DownloadsSnapshot
    suspend fun downloadsAdd(collection: DownloadCollection, songs: List<SongItem>?)
    suspend fun downloadsRemove(id: String)
    suspend fun downloadsRemoveAll()
    suspend fun downloadsSetSettings(patch: DownloadSettingsPatch): DownloadsSnapshot

    // library extras (lib_pin / lib_unpin / lib_folder_create / lib_set_private_session)
    suspend fun setPinned(id: String, kind: String, pinned: Boolean)
    suspend fun createFolder(name: String): Folder
    suspend fun setPrivateSession(on: Boolean)

    // settings key/value (get_settings / set_setting)
    suspend fun getSettings(): Map<String, String>
    suspend fun setSetting(key: String, value: String)

    // Spotify import (import_read / import_read_file / import_start / import_status)
    suspend fun importRead(link: String): ImportPreview
    /// `url`: a picked document (a `content://` uri or a file path).
    suspend fun importReadFile(url: String): ImportPreview
    suspend fun importStart(lists: List<Int>): ImportSnapshot
    suspend fun importStatus(): ImportSnapshot?

    // The last actions that were UI-local (stream ios-wire): Smart Shuffle −/+, Storage, folders,
    // more show episodes, add to playlist, artist/album radio.
    suspend fun smartShuffleRemove(videoId: String): SmartShuffleState   // smart_shuffle_remove
    suspend fun smartShuffleKeep(videoId: String): SmartShuffleState     // smart_shuffle_keep
    suspend fun cacheSize(): Double                                      // cache_size (bytes)
    suspend fun clearCaches()                                            // clear_caches
    suspend fun moveToFolder(itemId: String, folderId: String?)          // lib_folder_set_item
    suspend fun podcastShowMore(id: String, continuation: String, sort: EpisodeSort): PodcastEpisodePage // podcast_show_more
    suspend fun addToPlaylist(id: String, songs: List<SongItem>)         // lib_playlist_add
    suspend fun startRadio(kind: String, id: String, name: String?)      // start_radio (artist | album | playlist)

    // Own-playlist editing (Spotify: Edit playlist, Delete with Undo) and the queue's Clear queue
    // (stream ios-e2e).
    suspend fun whatsNewRefreshed(): WhatsNew                              // whats_new {refresh: true}
    suspend fun setHidden(song: SongItem, hidden: Boolean)                 // lib_hide_song / lib_unhide_song
    suspend fun clearQueued()                                              // clear_queued
    suspend fun updatePlaylist(id: String, name: String?, description: String?) // lib_playlist_update
    suspend fun deletePlaylist(id: String)                                 // lib_playlist_delete
    suspend fun restorePlaylist(id: String)                                // lib_playlist_restore
    suspend fun playlistEntries(id: String): List<PlaylistEntry>           // lib_playlist_entries
    suspend fun removeFromPlaylist(id: String, rowIds: List<Long>)         // lib_playlist_remove
    suspend fun setPlaylistOrder(id: String, rowIds: List<Long>)           // lib_playlist_set_order
    // Stream ios-polish: the "Add to playlist" picker (checkmarks, uncheck removes).
    suspend fun playlistsContaining(videoId: String): List<String>       // lib_playlists_containing
    /// Swift `removeFromPlaylist(id:videoIds:)`.
    suspend fun removeFromPlaylistVideos(id: String, videoIds: List<String>) // lib_playlist_remove_videos
    suspend fun song(videoId: String): SongItem                          // song (shared links)
    suspend fun downloadedSongs(collectionId: String): List<SongItem>    // downloads_collection_songs
    /// `names`: a new name per list index; `local`: on this phone rather than the YouTube account.
    suspend fun importCreate(names: Map<Int, String>, local: Boolean)    // import_create
    suspend fun importOffer(): Boolean                                   // import_offer
    suspend fun importOfferDone()                                        // import_offer_done
    // Stream ios-import-review: the review step.
    suspend fun importRows(tier: String): List<ImportRow>                // import_rows (matched | check | missing)
    suspend fun importPick(key: String, song: SongItem?): ImportSnapshot // import_pick (null leaves it out)

    // Stream magic-ib: entity pages (EntityModels.kt).
    /// "Recommended" under your own playlist; `refresh` counts presses of Refresh (next seeds).
    suspend fun playlistRecommendations(playlistId: String, n: Int, refresh: Int): List<Recommendation> // playlist_recommendations
    /// A playlist in YouTube's stored order (`sort`: default | newest | oldest | title | artist | album).
    suspend fun getPlaylist(id: String, sort: String?, desc: Boolean): PlaylistPage   // get_playlist {sort, desc}
    /// Write the order back to YouTube: playlists you own there only (the core refuses the rest).
    suspend fun setPlaylistSort(playlistId: String, sort: String)                     // set_playlist_sort
    /// Albums + Singles & EPs, each expanded through its "more" page (get_artist + get_browse_grid).
    suspend fun artistDiscography(id: String): Discography
    /// videoId → may play (hidden, blocked artist, explicit with the filter on).
    suspend fun playableFlags(items: List<SongItem>): Map<String, Boolean>            // playable_flags
    /// Home's local shelves only (shortcuts, recents, jump back in, mixes): no network, a few ms.
    /// The instant revalidate after a `home-changed` `played` (gap #2, lane I-C).
    suspend fun smartHomeLocal(): List<Shelf>                                           // smart_home_local
    /// stream: home-tiles-pods — Home's Podcasts chip: your shows plus suggestions (`smart::podhome`).
    suspend fun podcastHome(): List<Shelf>                                              // podcast_home
    /// A podcast category tile's page: Apple's top shows in that genre.
    suspend fun podcastCategory(genre: String): List<ShelfItem>                         // podcast_category {genre}

    // stream: audiobooks — LibriVox books (crates/core/src/audiobooks).
    suspend fun audiobookSearch(query: String): List<Audiobook>                         // audiobook_search {query}
    suspend fun audiobookHome(): List<Shelf>                                            // audiobook_home
    suspend fun audiobookGenre(genre: String): List<Audiobook>                          // audiobook_genre {genre}
    suspend fun audiobookPage(id: String): AudiobookPage                                // audiobook_page {id}
    suspend fun audiobookForChapter(id: String): AudiobookPage?                         // audiobook_for_chapter {id}
    suspend fun audiobookSave(book: Audiobook, saved: Boolean)                          // audiobook_save {book, saved}
    suspend fun audiobookSaved(): List<Audiobook>                                       // audiobook_saved

    // Lane D1's commands (UI follows separately).
    /// A radio's tracks without playing (`kind`: song | artist | album | playlist).
    suspend fun radioTracks(kind: String, id: String, name: String?): RadioPage       // radio_tracks
    /// One song from `start` seconds (a song link's `t=`), then Autoplay.
    suspend fun playSingleAt(song: SongItem, from: String?, start: Double?)           // play_single_at
    suspend fun songCredits(song: SongItem): SongCredits                              // song_credits
    /// Exclude a song or playlist (`kind`: song | playlist) from the taste profile, or include it again.
    suspend fun tasteSetExcluded(id: String, kind: String, title: String?, videoIds: List<String>, excluded: Boolean) // taste_set_excluded
    suspend fun tasteExcluded(): List<String>                                         // taste_excluded

    // Stream magic-ib, I-B2 (SYNC-GAPS §1): the bridge for lanes P1–P3 (SyncModels.kt).
    /// Clear-queue Undo: put the cleared rows back; answers how many.
    suspend fun restoreQueued(items: List<SongItem>): Int                             // restore_queued
    suspend fun smartTagsLiked(): LikedChips                                          // smart_tags_liked
    suspend fun enhanceState(playlistId: String): EnhanceState                        // enhance_state
    suspend fun enhanceSet(playlistId: String, on: Boolean, len: Int): EnhanceState   // enhance_set
    suspend fun enhanceRemove(playlistId: String, videoId: String): EnhanceState      // enhance_remove
    suspend fun enhanceKeep(playlistId: String, videoId: String): EnhanceState        // enhance_keep
    suspend fun deletedPlaylists(): List<DeletedPlaylist>                             // lib_deleted_playlists
    suspend fun recentTracks(limit: Int?): List<RecentTrack>                          // lib_recent_tracks
    suspend fun recentPlayContexts(limit: Int?): List<RecentPlayContext>              // recent_play_contexts
    /// `since`: unix seconds (0 = all time).
    suspend fun listeningStats(since: Long): ListeningStats                           // listening_stats
    suspend fun topArtists(limit: Int): List<TopArtist>                               // top_artists
    suspend fun clearListeningHistory()                                               // clear_listening_history
    suspend fun blockedArtists(): List<BlockedArtist>                                 // get_blocked_artists
    suspend fun blockArtist(id: String?, name: String): List<BlockedArtist>           // block_artist
    suspend fun unblockArtist(key: String): List<BlockedArtist>                       // unblock_artist
    suspend fun renameFolder(id: String, name: String)                                // lib_folder_rename
    suspend fun deleteFolder(id: String): FolderSnapshot                              // lib_folder_delete
    suspend fun restoreFolder(snapshot: FolderSnapshot): Folder                       // lib_folder_restore
    /// `path`: a local image file (null drops the custom cover).
    suspend fun setPlaylistCover(playlistId: String, path: String?): PlaylistCoverResult // set_playlist_cover
    /// A YouTube playlist's next page; `token` is the page's continuation.
    suspend fun playlistMore(token: String): PlaylistMore                             // get_playlist_more
    /// The first page's continuation token (the app's `PlaylistPage` model doesn't carry it).
    suspend fun playlistContinuation(id: String): String?                             // get_playlist (continuation)

    // Stream ios-sync2: Search › Browse pages and Appears on (CoreClient+Browse.kt).
    suspend fun getCharts(country: String?): ChartsPage                               // get_charts
    suspend fun getNewReleases(): NewReleasesPage                                     // get_new_releases
    /// A genre/mood page (`browseId` = `moodsCategoryId`, `params` from the tile).
    suspend fun getBrowseSections(browseId: String, params: String?): SectionsPage    // get_browse_sections
    /// Releases by others the artist is on (`songsId`: the artist page's `topSongsId`).
    suspend fun getArtistAppearsOn(id: String, songsId: String): List<BrowseItem>     // get_artist_appears_on

    // Parity port (CoreClient+Ported.kt): Settings › Podcasts, the lyrics ⋯ menu, Spotify links, Export library.
    suspend fun podcastSettings(): PodcastSettings                                    // podcast_settings
    /// Partial: null leaves a field as it is.
    suspend fun podcastSetSettings(sponsorblock: Boolean?, categories: List<String>?): PodcastSettings // podcast_set_settings
    suspend fun podcastYouTubeMatch(): Boolean                                        // podcast_youtube_match
    suspend fun podcastSetYouTubeMatch(on: Boolean): Boolean                          // podcast_set_youtube_match
    suspend fun podcastOpmlImport(xml: String): OpmlImportReport                      // podcast_opml_import
    suspend fun podcastOpmlExport(): String                                           // podcast_opml_export
    suspend fun lyricsProviders(): List<LyricsProvider>                               // lyrics_providers
    /// `source` null: back to automatic.
    suspend fun chooseLyricsSource(videoId: String, title: String, artists: String, duration: Double?, source: String?): Lyrics? // choose_lyrics_source
    /// Answers the offset kept (the core clamps it).
    suspend fun setLyricsOffset(videoId: String, offsetMs: Int): Int                  // set_lyrics_offset
    suspend fun importResolve(link: String): SpotifyResolved                          // import_resolve
    /// The library zip (CSV, M3U, XSPF) written to `path`.
    suspend fun libExport(path: String): LibraryExportReport                          // lib_export

    // Device sync (docs/SYNC.md; Core/DeviceSync.kt). Errors are the core's codes (`wrong_code:2`, `not_pairing`, `no_host`).
    suspend fun syncStatus(): SyncStatus                                              // sync_status
    suspend fun syncStartPairing(): SyncPairingStart                                  // sync_start_pairing
    suspend fun syncCancelPairing(): SyncStatus                                       // sync_cancel_pairing
    /// `qr`: a `spotless://pair` link; `host`/`port`: a device showing a code, found on the local network.
    suspend fun syncJoin(code: String?, qr: String?, host: String?, port: Int?): SyncStatus // sync_join
    suspend fun syncUnpair(): SyncStatus                                              // sync_unpair
    suspend fun syncNow(): SyncStatus                                                 // sync_now
    suspend fun syncSetActive(active: Boolean): SyncStatus                            // sync_set_active

    // events
    /// The one synchronous listener (Swift's `setListener`): `EventBridge` in App/Stores.kt.
    fun setListener(listener: CoreEventListener?)
    /// Every event as a flow, for any number of collectors (nothing is replayed).
    val events: SharedFlow<RawCoreEvent>

    /// The account half of the client (Core/AccountClient.kt).
    val asAccount: AccountClient? get() = this as? AccountClient

    /// A chip's page built from `searchAll` (fakes without `search_page`).
    suspend fun searchPageFromAll(query: String, filter: String, continuation: String?): SearchPage {
        var page = SearchPage(filter = filter, query = query, songs = emptyList(), items = emptyList(), shows = emptyList(), episodes = emptyList(), continuation = null)
        if (continuation != null) return page
        val r = searchAll(query, recordHistory = false)
        when (filter) {
            "songs" -> page = page.copy(items = r.songs)
            "artists" -> page = page.copy(items = r.artists)
            "albums" -> page = page.copy(items = r.albums)
            "playlists" -> page = page.copy(items = r.playlists)
            "podcasts" -> page = page.copy(shows = try { podcastSearch(query).shows } catch (_: Exception) { emptyList() })
            "episodes" -> page = page.copy(episodes = try { podcastSearch(query).episodes } catch (_: Exception) { emptyList() })
        }
        return page
    }
}

@Serializable
data class QueueIndex(
    val currentIndex: Int,
    val shuffle: Boolean? = null,
    val repeat: RepeatMode? = null,
    val sourceName: String? = null,
    val sourceId: String? = null,
    val current: SongItem? = null,
)

@Serializable
data class QueueAppended(val items: List<SongItem>, val len: Int, val currentIndex: Int)

/// Decoded form of the event stream, for the stores.
sealed class CoreEvent {
    data class QueueChanged(val queue: QueueState) : CoreEvent()
    /// The pointer moved, the rows didn't (`queue-index`; api.ts `QueueIndex`).
    data class QueueIndexChanged(val index: QueueIndex) : CoreEvent()
    /// Autoplay appended rows (`queue-appended`).
    data class QueueAppendedRows(val appended: QueueAppended) : CoreEvent()
    data class PlaybackError(val message: String) : CoreEvent()
    data class NowPlayingChanged(val now: NowPlaying) : CoreEvent()
    data class Position(val position: Double) : CoreEvent()
    data class Duration(val duration: Double) : CoreEvent()
    data class PlaybackState(val paused: Boolean) : CoreEvent()
    data class RatingChanged(val videoId: String, val rating: Rating) : CoreEvent()
    data class LibraryChanged(val scope: String) : CoreEvent()
    data class PodcastProgress(val id: String, val progress: EpisodeProgress) : CoreEvent()
    data object DownloadsChanged : CoreEvent()
    data class DownloadsProgress(val active: List<DownloadProgress>) : CoreEvent()
    data class DownloadsNetwork(val network: DownloadNetwork) : CoreEvent()
    data class SleepTimer(val state: SleepState) : CoreEvent()
    data class SmartShuffle(val state: SmartShuffleState) : CoreEvent()
    data class WhatsNewChanged(val newCount: Int) : CoreEvent()
    data object MadeForYouChanged : CoreEvent()
    /// YouTube's shelves that missed Home's time budget have landed: reload Home (`home-changed`).
    data object HomeChanged : CoreEvent()
    data class ImportProgress(val snapshot: ImportSnapshot) : CoreEvent()
    data class PlaybackParams(val effects: PlaybackEffects) : CoreEvent()
    /// Device sync's status changed (`sync-changed`); remote data also fires library/home events.
    data class SyncChanged(val status: SyncStatus) : CoreEvent()
    data class Unknown(val name: String) : CoreEvent()

    companion object {
        @Serializable private data class Pos(val position: Double)
        @Serializable private data class Dur(val duration: Double)
        @Serializable private data class Rate(val videoId: String, val rating: Rating)
        @Serializable private data class Scope(val scope: String)
        @Serializable private data class M(val message: String)
        @Serializable private data class P(val id: String, val progress: EpisodeProgress)
        @Serializable private data class N(val newCount: Int)
        @Serializable private data class S(val status: SyncStatus)

        fun decode(name: String, json: String): CoreEvent {
            fun <T> d(f: () -> T): T? = try { f() } catch (_: Exception) { null }
            val j = CoreJson
            // Whole numbers the core wrote as floats read as integers, as `JSONDecoder` reads them.
            @Suppress("NAME_SHADOWING")
            val json = try { j.encodeToString(JsonElement.serializer(), foundationNumbers(j.parseToJsonElement(json))) } catch (_: Exception) { json }
            val event: CoreEvent? = when (name) {
                "queue-changed" -> d { QueueChanged(j.decodeFromString(QueueState.serializer(), json)) }
                "queue-index" -> d { QueueIndexChanged(j.decodeFromString(QueueIndex.serializer(), json)) }
                "queue-appended" -> d { QueueAppendedRows(j.decodeFromString(QueueAppended.serializer(), json)) }
                "playback-error" -> d { PlaybackError(j.decodeFromString(M.serializer(), json).message) }
                "now-playing" -> d { NowPlayingChanged(j.decodeFromString(NowPlaying.serializer(), json)) }
                "position" -> d { Position(j.decodeFromString(Pos.serializer(), json).position) }
                "duration" -> d { Duration(j.decodeFromString(Dur.serializer(), json).duration) }
                "playback-state" -> d { PlaybackState(paused = j.decodeFromString(String.serializer(), json) == "paused") }
                "rating" -> d { j.decodeFromString(Rate.serializer(), json).let { RatingChanged(it.videoId, it.rating) } }
                "library-changed" -> d { LibraryChanged(j.decodeFromString(Scope.serializer(), json).scope) }
                "podcasts:progress" -> d { j.decodeFromString(P.serializer(), json).let { PodcastProgress(it.id, it.progress) } }
                "downloads:changed" -> DownloadsChanged
                "downloads:progress" -> d { DownloadsProgress(j.decodeFromString(ListSerializer(DownloadProgress.serializer()), json)) }
                "downloads:network" -> d { DownloadsNetwork(j.decodeFromString(DownloadNetwork.serializer(), json)) }
                "sleep-timer" -> d { SleepTimer(j.decodeFromString(SleepState.serializer(), json)) }
                "smart-shuffle-changed" -> d { SmartShuffle(j.decodeFromString(SmartShuffleState.serializer(), json)) }
                "whats-new-changed" -> d { WhatsNewChanged(j.decodeFromString(N.serializer(), json).newCount) }
                "made-for-you-changed" -> MadeForYouChanged
                "home-changed" -> HomeChanged
                "import-progress" -> d { ImportProgress(j.decodeFromString(ImportSnapshot.serializer(), json)) }
                "sync-changed" -> d { SyncChanged(j.decodeFromString(S.serializer(), json).status) }
                "playback-params" -> d { PlaybackParams(j.decodeFromString(PlaybackEffects.serializer(), json)) }
                else -> null
            }
            return event ?: Unknown(name)
        }
    }
}
