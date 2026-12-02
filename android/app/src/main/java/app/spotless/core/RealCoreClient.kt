// The real core: `CoreClient` over the shared Rust core (`crates/core`) through UniFFI
// (`crates/ffi`), reached through `CoreBridge`.
//
// Every call is the desktop's own: `invoke(cmd, args)` takes the command and argument names of
// `ui/src/lib/api.ts` and answers the JSON the desktop UI gets, which the models in Models*.kt
// decode (they mirror api.ts). Where the app's models are shaped differently from the core's
// answer (the library snapshot, the play context), the adaptation is here and nowhere else.
// Events arrive through the bridge with the desktop's names and payloads.
//
// Swift spreads this class over extensions (RealCoreClient+Sync, CoreClient+Browse / +Polish /
// +Ported, DeviceSync, AccountClient, YouTubeLibraryClient, ImportReview); a Kotlin class is one
// file, so they are all here, under the same section names.
package app.spotless.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.serializer
import kotlin.math.max

/// What the engine side of the core offers beyond `CoreClient` (PlaybackBridge, debug menu). Only
/// the real core has an audio output; the mock doesn't implement it.
interface AudioEngineControl {
    /// Reopen mpv's audio output (interruption end, route change).
    fun aoReload()
    /// The output driver; `pcm` / `null` for tests. `pcmFile`: where `ao=pcm` writes.
    fun setAudioOutput(ao: String, pcmFile: String?)
    /// Player volume 0–100.
    fun setVolume(volume: Int)
    /// The position right now (not the last `position` event).
    val position: Double
    /// Check the loopback stream proxies, rebuilding one the system reclaimed while suspended.
    /// Blocking (a self-connect, at most a few hundred ms): call off the main thread. True when one was dead.
    fun checkProxies(reason: String): Boolean
    /// Debug: close the proxy listeners the way the system does.
    fun killProxies()
    /// Debug: kill the audio proxy right after the next stream URL is handed out.
    fun killProxyOnNextLoad()
    /// What the engine can do here.
    val capabilities: AudioCaps
}

/// The UI hides controls the engine can't run (`app.audioCaps`).
data class AudioCaps(val pitch: Boolean, val reverb: Boolean, val speed: Boolean, val eqFlavor: String) {
    companion object {
        /// The mock, and iOS's MPVKit build: speed only.
        val iosDefault = AudioCaps(pitch = false, reverb = false, speed = true, eqFlavor = "portable")
    }
}

/// A core error with the core's message (`CoreError.Failed`).
class CoreFailure(override val message: String) : Exception(message) {
    val errorDescription: String get() = message
    override fun equals(other: Any?): Boolean = other is CoreFailure && other.message == message
    override fun hashCode(): Int = message.hashCode()
    override fun toString(): String = message
}

/// Made for you covers the app draws itself (`MfyCoverArt`): `mfy:<title>#<n>`, the title
/// percent-encoded down to letters and digits. (Swift: MockCoreClient+Features.swift.)
fun mfyCoverURL(title: String, n: Int): String {
    val sb = StringBuilder("mfy:")
    var i = 0
    while (i < title.length) {
        val cp = title.codePointAt(i)
        val len = Character.charCount(cp)
        if (Character.isLetterOrDigit(cp)) sb.appendCodePoint(cp)
        else for (b in title.substring(i, i + len).toByteArray(Charsets.UTF_8)) sb.append('%').append(String.format("%02X", b.toInt() and 0xff))
        i += len
    }
    return sb.append('#').append(n).toString()
}

/// `[String: Any?]` → JSON, as Swift's `jsonObject(_:)`: scalars as they are, lists and maps by
/// element, and any `@Serializable` value through its serializer.
@Suppress("UNCHECKED_CAST")
internal fun jsonObject(v: Any): JsonElement = when (v) {
    is JsonElement -> v
    is String -> JsonPrimitive(v)
    is Boolean -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    is Pair<*, *> -> JsonArray(listOf(v.first?.let { jsonObject(it) } ?: JsonNull, v.second?.let { jsonObject(it) } ?: JsonNull))
    is List<*> -> JsonArray(v.map { e -> e?.let { jsonObject(it) } ?: JsonNull })
    is Map<*, *> -> JsonObject(v.entries.filter { it.value != null }.associate { it.key.toString() to jsonObject(it.value!!) })
    else -> CoreJson.encodeToJsonElement(CoreJson.serializersModule.serializer(v.javaClass) as KSerializer<Any>, v)
}

/// A settings value as a string, whatever JSON scalar the core stored (Swift's `LooseString`).
internal fun looseString(e: JsonElement): String {
    val p = e as? JsonPrimitive ?: return ""
    if (p is JsonNull) return ""
    if (p.isString) return p.content
    if (p.content == "true" || p.content == "false") return p.content
    val d = p.content.toDoubleOrNull() ?: return ""
    return if (d == d.rounded()) d.toLong().toString() else d.toString()
}

class RealCoreClient(val core: CoreBridge) : CoreClient, AudioEngineControl, AccountClient, YouTubeLibraryClient {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var target: CoreEventListener? = null
    private val flow = MutableSharedFlow<RawCoreEvent>(extraBufferCapacity = 1024, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val events: SharedFlow<RawCoreEvent> get() = flow

    /// A picked document copied somewhere the core can read, answering the copy's path
    /// (`importReadFile`). AppContainer installs the ContentResolver copy; the default takes `url`
    /// as a file path already.
    @Volatile var copyPickedFile: suspend (String) -> String = { it }

    init {
        // The UniFFI listener: hands every event (name + desktop JSON) to the app's listener.
        scope.launch(Dispatchers.Unconfined) {
            core.events.collect { (name, json) ->
                target?.onEvent(name, json)
                flow.tryEmit(RawCoreEvent(name, json))
            }
        }
        Discography.coreDiscography = { core.discography(it) }
    }

    companion object {
        /// Installed by the core module's adapter (android/core) before `start`.
        @Volatile var bridgeFactory: CoreBridgeFactory? = null

        /// Starts the core: database, transport, player and background services.
        fun create(config: CoreConfig, secrets: SecretStore?): RealCoreClient {
            val factory = bridgeFactory ?: throw CoreFailure("The core isn't linked into this build.")
            return RealCoreClient(factory.create(config, secrets))
        }

        /// The standard Android locations: files/Encore (backed up), cache/Encore (purgeable), and
        /// the app's external Documents folder for exports.
        fun start(context: android.content.Context): RealCoreClient {
            val support = java.io.File(context.filesDir, "Encore").apply { mkdirs() }
            val caches = java.io.File(context.cacheDir, "Encore").apply { mkdirs() }
            val export = context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS)?.path
            trustSystemRoots(support)
            return create(CoreConfig(dataDir = support.path, cacheDir = caches.path, exportDir = export), KeychainStore(context))
        }

        /// mpv opens podcast and audiobook enclosures itself, over https, and the libmpv built for
        /// Android has no CA store (the mpv-android app ships a cacert.pem for the same reason). The
        /// system's trusted roots, as one PEM file, named in SPOTLESS_CA_FILE for the core
        /// (crates/player `new_mpv`). Written on first launch, then refreshed in the background.
        private fun trustSystemRoots(support: java.io.File) {
            val file = java.io.File(support, "cacert.pem")
            fun write() {
                try {
                    val store = java.security.KeyStore.getInstance("AndroidCAStore").apply { load(null) }
                    val encoder = java.util.Base64.getMimeEncoder(64, "\n".toByteArray())
                    val pem = StringBuilder()
                    for (alias in store.aliases()) {
                        val cert = store.getCertificate(alias) ?: continue
                        pem.append("-----BEGIN CERTIFICATE-----\n").append(encoder.encodeToString(cert.encoded)).append("\n-----END CERTIFICATE-----\n")
                    }
                    if (pem.isEmpty()) return
                    val tmp = java.io.File(support, "cacert.pem.tmp")
                    tmp.writeText(pem.toString())
                    if (!tmp.renameTo(file)) { file.writeText(pem.toString()); tmp.delete() }
                } catch (_: Throwable) {}
            }
            if (!file.isFile || file.length() == 0L) write()
            else if (System.currentTimeMillis() - file.lastModified() > 7L * 24 * 3600 * 1000) Thread({ write() }, "ca-roots").start()
            try { android.system.Os.setenv("SPOTLESS_CA_FILE", file.path, true) } catch (_: Throwable) {}
        }

        /// Made for you covers are SVG files the core draws for the desktop; the app draws the same
        /// design natively (`MfyCoverArt`, `mfy:<title>#<n>`), so point those at it.
        fun mfyArt(id: String, title: String, thumb: String?): String? {
            if (!(id.startsWith("MFY_") || (thumb?.let { !it.contains("://") && it.contains(".svg") } ?: false))) return thumb
            val n = id.split("_").lastOrNull { it.isNotEmpty() }?.toIntOrNull() ?: 0
            var seed = 0L
            var i = 0
            while (i < id.length) {
                val cp = id.codePointAt(i)
                seed = (seed * 31 + cp) and 0xffff
                i += Character.charCount(cp)
            }
            return mfyCoverURL(title, n + (seed % 7).toInt())
        }
    }

    /// The first screen is up: a restored queue may start (the core's `play_on_start`).
    fun uiMounted() = core.uiMounted()

    // MARK: invoke

    /// One api.ts command. `args` are its camelCase arguments (`@Serializable` values or plain JSON); nulls are left out.
    suspend fun call(cmd: String, args: Map<String, Any?> = emptyMap()): String {
        val obj = HashMap<String, JsonElement>()
        for ((k, v) in args) {
            if (v == null) continue
            obj[k] = jsonObject(v)
        }
        val body = JsonObject(obj).toString()
        try {
            return core.invoke(cmd, body)
        } catch (e: CoreFailure) {
            coreLog.error("$cmd failed: ${e.message}")
            throw e
        }
    }

    suspend fun <T> call(cmd: String, args: Map<String, Any?>, serializer: KSerializer<T>): T {
        val data = call(cmd, args)
        try { return decodeCore(serializer, data) } catch (e: Exception) {
            coreLog.error("$cmd: undecodable answer: $e")
            throw e
        }
    }

    suspend inline fun <reified T> get(cmd: String, vararg args: Pair<String, Any?>): T = call(cmd, mapOf(*args), serializer<T>())

    /// `call(…, as: Lossy<T>.self).items`.
    suspend inline fun <reified T> lossy(cmd: String, vararg args: Pair<String, Any?>): List<T> {
        val data = call(cmd, mapOf(*args))
        try { return lossyList(foundationNumbers(CoreJson.parseToJsonElement(data)).jsonArray, serializer<T>()) } catch (e: Exception) {
            coreLog.error("$cmd: undecodable answer: $e")
            throw e
        }
    }

    private suspend fun run(cmd: String, vararg args: Pair<String, Any?>) { call(cmd, mapOf(*args)) }

    private fun lossyField(e: JsonElement, s: KSerializer<*>): List<Any?> = lossyList(e.jsonArray, s)

    // MARK: browse / search

    override suspend fun search(query: String): List<SongItem> = get("search", "query" to query, "recordHistory" to false)
    // stream: search2
    override suspend fun searchOverview(query: String): SearchOverview = get("search_overview", "query" to query, "recordHistory" to false)
    override suspend fun searchLyrics(query: String): List<LyricMatch> = get("search_lyrics", "query" to query)
    override suspend fun searchBlendLyrics(query: String, songs: List<SongItem>, lyric: List<LyricMatch>, interacted: Boolean, topTitle: String?): LyricBlend =
        get("search_blend_lyrics", "query" to query, "songs" to songs, "lyric" to lyric, "interacted" to interacted, "topTitle" to topTitle)
    override suspend fun searchPage(query: String, filter: String, continuation: String?): SearchPage =
        get("search_page", "query" to query, "filter" to filter, "continuation" to continuation)
    override suspend fun searchAll(query: String, recordHistory: Boolean): SearchResults =
        get("search_all", "query" to query, "recordHistory" to recordHistory)
    override suspend fun searchSuggestions(query: String): SearchSuggestions = get("search_suggestions", "query" to query)
    override suspend fun getHome(params: String?): HomePage = get("get_home", "params" to params)
    override suspend fun smartHome(): List<Shelf> = lossy<Shelf>("smart_home").map { s ->
        s.copy(items = s.items.map { it.copy(thumbnail = mfyArt(it.id, it.title, it.thumbnail)) })
    }
    override suspend fun getMoods(): List<MoodSection> = get("get_moods")
    override suspend fun getMoodArt(params: List<String>): Map<String, String> = get("get_mood_art", "params" to params)
    override suspend fun getAlbum(id: String): AlbumPage = get("get_album", "id" to id)
    override suspend fun getArtist(id: String): ArtistPage = get("get_artist", "id" to id)
    override suspend fun getPlaylist(id: String): PlaylistPage = get("get_playlist", "id" to id)
    override suspend fun getLyrics(videoId: String, title: String, artists: String, duration: Double?): Lyrics? =
        get<Lyrics?>("get_lyrics", "videoId" to videoId, "title" to title, "artists" to artists, "duration" to duration)

    // MARK: library

    /// The core's `LibrarySnapshot` (pins are rows, the private session an object); the app's is flatter.
    @Serializable
    private data class CoreSnapshot(
        val likedIds: List<String>,
        val playlists: JsonElement,
        val folders: JsonElement? = null,
        val pins: JsonElement,
        val saved: JsonElement,
        val lastPlayed: Map<String, Double>,
        val privateSession: Private? = null,
        /// Hidden everywhere (the core's `hidden_ids`).
        val hiddenSongIds: List<String>? = null,
    ) {
        @Serializable data class Pin(val itemId: String)
        @Serializable data class Private(val enabled: Boolean)
    }

    override suspend fun librarySnapshot(): LibrarySnapshot {
        val s = call("lib_snapshot", emptyMap(), CoreSnapshot.serializer())
        return LibrarySnapshot(
            likedIds = s.likedIds, playlists = lossyList(s.playlists.jsonArray, LibPlaylist.serializer()),
            saved = lossyList(s.saved.jsonArray, SavedItem.serializer()),
            pinnedIds = lossyList(s.pins.jsonArray, CoreSnapshot.Pin.serializer()).map { it.itemId }, lastPlayed = s.lastPlayed,
            folders = s.folders?.takeIf { it !is JsonNull }?.let { lossyList(it.jsonArray, Folder.serializer()) },
            privateSession = s.privateSession?.enabled, hiddenIds = s.hiddenSongIds,
        )
    }

    override suspend fun recentContexts(limit: Int): List<RecentContext> = lossy("lib_recent_contexts", "limit" to limit)

    override suspend fun setLiked(song: SongItem, liked: Boolean) {
        if (liked) run("lib_like", "songs" to listOf(song)) else run("lib_unlike", "videoIds" to listOf(song.videoId))
        // The desktop's `setRating`: the like is this phone's, mirrored to the YouTube account
        // best-effort. Signed out the core refuses at once (no request), so that's not logged.
        val args = JsonObject(mapOf("videoId" to JsonPrimitive(song.videoId), "rating" to JsonPrimitive(if (liked) "like" else "indifferent"))).toString()
        scope.launch { try { core.invoke("rate", args) } catch (_: Exception) {} }
    }

    override suspend fun setSaved(item: BrowseItem, saved: Boolean) {
        if (saved) run("lib_save", "card" to item) else run("lib_unsave", "id" to item.id)
    }

    override suspend fun createPlaylist(name: String): LibPlaylist = get("lib_playlist_create", "name" to name)

    // MARK: playback

    override suspend fun getQueue(): QueueState = get("get_queue")
    override suspend fun getPlayback(): PlaybackSnapshot = get("get_playback")

    /// The core's `PlayContext` (Recents, "PLAYING FROM", the radio after the list) for the kinds it
    /// knows; a search result list or a single song has none.
    @Serializable
    private data class CoreContext(val kind: String, val id: String, val title: String, val thumbnail: String? = null)

    override suspend fun playPlaylist(items: List<SongItem>, start: Int, context: PlayContext, shuffle: Boolean, startSecs: Double?) {
        var ctx: CoreContext? = null
        val id = context.id
        if (id != null && context.kind in listOf(PlayContext.Kind.playlist, PlayContext.Kind.album, PlayContext.Kind.artist, PlayContext.Kind.liked,
                                                 PlayContext.Kind.radio, PlayContext.Kind.dailyMix, PlayContext.Kind.audiobook)) {
            ctx = CoreContext(kind = context.kind.rawValue, id = id, title = context.title, thumbnail = items.firstOrNull()?.thumbnail)
        }
        // A Your Mix is no YouTube playlist: like the desktop's mix page, no source id (autoplay
        // would ask YouTube about `dailymix:…`); the context alone records it for Recents and Home.
        // stream: audiobooks — nor is a book.
        val sourceId = if (context.kind == PlayContext.Kind.dailyMix || context.kind == PlayContext.Kind.audiobook) null else context.id
        run("play_playlist", "items" to items, "start" to start, "sourceId" to sourceId,
            "sourceName" to context.title, "shuffle" to shuffle, "context" to ctx, "startSecs" to startSecs)
    }
    override suspend fun playSingle(song: SongItem, from: String?) = run("play", "item" to song, "from" to from)
    override fun hintPlay(song: SongItem) {
        scope.launch { try { run("hint_play", "item" to song) } catch (_: Exception) {} }
    }
    override suspend fun playIndex(index: Int) = run("play_index", "index" to index)
    override suspend fun startRadio(song: SongItem) = run("start_radio", "kind" to "song", "id" to song.videoId, "name" to song.title)
    override suspend fun nextTrack() = run("next_track")
    override suspend fun prevTrack() = run("prev_track")
    override suspend fun togglePause() = run("toggle_pause")
    override suspend fun seek(position: Double) = run("seek", "position" to position)
    override suspend fun toggleShuffle() = run("toggle_shuffle")
    override suspend fun setRepeat(mode: RepeatMode) = run("set_repeat", "mode" to mode.rawValue)
    override suspend fun addToQueue(items: List<SongItem>, from: String?) = run("add_to_queue", "items" to items, "from" to from)
    override suspend fun playNext(items: List<SongItem>, from: String?) = run("play_next", "items" to items, "from" to from)
    override suspend fun removeFromQueue(index: Int) = run("remove_from_queue", "index" to index)
    override suspend fun moveInQueue(from: Int, to: Int) = run("move_in_queue", "from" to from, "to" to to)

    /// The core keeps the episode and music speeds apart and applies the playing item's own
    /// (crates/core/src/speeds.rs), so each call says which one it changes.
    override suspend fun setSpeed(rate: Double) = run("set_playback_params", "speed" to rate, "target" to "episode")
    override suspend fun setPlaybackParams(effects: PlaybackEffects) =
        run("set_playback_params", "speed" to effects.speed, "semitones" to effects.semitones, "reverb" to effects.reverb, "target" to "music")
    override suspend fun seekRelative(seconds: Double) = seek(position = max(0.0, core.position() + seconds))

    // MARK: podcasts

    override suspend fun podcastSearch(query: String): PodcastSearchResults = get("podcast_search", "query" to query)
    override suspend fun podcastShow(id: String, sort: EpisodeSort): PodcastShowPage = get("podcast_show", "id" to id, "sort" to sort.rawValue)
    override suspend fun podcastEpisode(id: String): PodcastEpisode = get("podcast_episode", "id" to id)
    override suspend fun podcastChapters(id: String, durationSecs: Double?): PodcastChapters =
        get("podcast_chapters", "id" to id, "durationSecs" to durationSecs?.takeIf { it > 0 })
    override suspend fun podcastEpisodeVideo(id: String): EpisodeVideo? = get<EpisodeVideo?>("podcast_episode_video", "id" to id)
    override suspend fun podcastFollow(show: PodcastShow, follow: Boolean) {
        if (follow) run("podcast_follow", "show" to show) else run("podcast_unfollow", "id" to show.id)
    }
    override suspend fun podcastFollows(): List<PodcastShow> = get("podcast_follows")
    override suspend fun podcastSavedEpisodes(): List<PodcastEpisode> = get("podcast_saved_episodes")
    override suspend fun podcastNewEpisodes(limit: Int): List<PodcastEpisode> = get("podcast_new_episodes", "limit" to limit)
    override suspend fun podcastContinueListening(limit: Int): List<PodcastEpisode> = get("podcast_continue_listening", "limit" to limit)
    override suspend fun podcastSaveEpisode(episode: PodcastEpisode, saved: Boolean) = run("podcast_save_episode", "episode" to episode, "saved" to saved)
    override suspend fun podcastMarkPlayed(id: String, played: Boolean): EpisodeProgress = get("podcast_mark_played", "id" to id, "played" to played)

    // MARK: audio

    override suspend fun audioSettings(): AudioSettings = get("audio_settings")
    override suspend fun eqInfo(): EqInfo = get("audio_eq_info")
    override suspend fun setEq(enabled: Boolean, gains: List<Double>, commit: Boolean): EqState =
        get("set_eq", "enabled" to enabled, "gains" to gains, "commit" to commit)
    override suspend fun setEqPreset(name: String): EqState = get("set_eq_preset", "name" to name)
    override suspend fun setCrossfade(seconds: Int): Int = get<Double>("set_crossfade_secs", "secs" to seconds.toDouble()).rounded().toInt()
    override suspend fun setNormalize(on: Boolean) = run("set_normalize_volume", "on" to on)
    override suspend fun setVolumeLevel(level: VolumeLevel) = run("set_volume_level", "level" to level.rawValue)
    override suspend fun setSleepTimer(minutes: Int?, endOfTrack: Boolean): SleepState =
        get("set_sleep_timer", "minutes" to minutes?.toDouble(), "endOfTrack" to endOfTrack)
    override suspend fun cancelSleepTimer(): SleepState = get("cancel_sleep_timer")

    // MARK: smart

    override suspend fun smartSettings(): SmartSettings = get("smart_settings")
    override suspend fun smartSetSetting(key: String, value: String) = run("smart_set_setting", "key" to key, "value" to value)
    override suspend fun madeForYou(): List<MfyCard> = lossy<MfyCard>("made_for_you").map { it.copy(thumbnail = mfyArt(it.id, it.title, it.thumbnail)) }
    override suspend fun smartMix(id: String, size: Int?): List<SongItem> = get("smart_mix", "id" to id, "size" to size)
    override suspend fun whatsNew(): WhatsNew = get("whats_new")
    override suspend fun whatsNewMarkSeen() = run("whats_new_mark_seen")
    override suspend fun smartShuffleState(): SmartShuffleState = get("smart_shuffle_state")
    override suspend fun smartShuffleSet(on: Boolean): SmartShuffleState = get("smart_shuffle_set", "on" to on)

    // MARK: downloads

    override suspend fun downloadsSnapshot(): DownloadsSnapshot = get("downloads_snapshot")
    override suspend fun downloadsAdd(collection: DownloadCollection, songs: List<SongItem>?) = run("downloads_add", "collection" to collection, "songs" to songs)
    override suspend fun downloadsRemove(id: String) = run("downloads_remove", "id" to id)
    override suspend fun downloadsRemoveAll() = run("downloads_remove_all")
    override suspend fun downloadsSetSettings(patch: DownloadSettingsPatch): DownloadsSnapshot = get("downloads_set_settings", "patch" to patch)

    // MARK: library extras

    override suspend fun setPinned(id: String, kind: String, pinned: Boolean) {
        if (pinned) run("lib_pin", "itemId" to id, "kind" to kind) else run("lib_unpin", "itemId" to id)
    }
    override suspend fun createFolder(name: String): Folder = get("lib_folder_create", "name" to name)
    override suspend fun setPrivateSession(on: Boolean) = run("lib_set_private_session", "enabled" to on)

    // MARK: settings

    override suspend fun getSettings(): Map<String, String> = get<Map<String, JsonElement>>("get_settings").mapValues { looseString(it.value) }
    override suspend fun setSetting(key: String, value: String) = run("set_setting", "key" to key, "value" to value)

    // MARK: Spotify import

    override suspend fun importRead(link: String): ImportPreview = get("import_read", "link" to link)
    /// A picked file may live in another app's provider: copy it somewhere readable first.
    override suspend fun importReadFile(url: String): ImportPreview = get("import_read", "path" to copyPickedFile(url))
    override suspend fun importStart(lists: List<Int>): ImportSnapshot = get("import_start", "lists" to lists)
    override suspend fun importStatus(): ImportSnapshot? = get<ImportSnapshot?>("import_status")

    // MARK: formerly UI-local

    override suspend fun smartShuffleRemove(videoId: String): SmartShuffleState = get("smart_shuffle_remove", "videoId" to videoId)
    override suspend fun smartShuffleKeep(videoId: String): SmartShuffleState = get("smart_shuffle_keep", "videoId" to videoId)
    override suspend fun cacheSize(): Double = get("cache_size")
    override suspend fun clearCaches() = run("clear_caches")
    override suspend fun moveToFolder(itemId: String, folderId: String?) = run("lib_folder_set_item", "itemId" to itemId, "folderId" to folderId)
    override suspend fun podcastShowMore(id: String, continuation: String, sort: EpisodeSort): PodcastEpisodePage =
        get("podcast_show_more", "id" to id, "continuation" to continuation, "sort" to sort.rawValue)
    override suspend fun addToPlaylist(id: String, songs: List<SongItem>) {
        if (!isLocalPlaylistId(id)) { addToYouTubePlaylist(id, songs); return }
        run("lib_playlist_add", "id" to id, "songs" to songs)
    }
    override suspend fun startRadio(kind: String, id: String, name: String?) = run("start_radio", "kind" to kind, "id" to id, "name" to name)

    override suspend fun clearQueued() = run("clear_queued")
    override suspend fun setHidden(song: SongItem, hidden: Boolean) {
        if (hidden) run("lib_hide_song", "videoId" to song.videoId, "song" to song) else run("lib_unhide_song", "videoId" to song.videoId)
    }
    override suspend fun whatsNewRefreshed(): WhatsNew = get("whats_new", "refresh" to true)
    override suspend fun updatePlaylist(id: String, name: String?, description: String?) {
        if (!isLocalPlaylistId(id)) return editPlaylistDetails(playlistId = id, name = name, description = description, public = null)
        run("lib_playlist_update", "id" to id, "name" to name, "description" to description)
    }
    override suspend fun deletePlaylist(id: String) {
        if (!isLocalPlaylistId(id)) return deleteYouTubePlaylist(playlistId = id)
        run("lib_playlist_delete", "id" to id)
    }
    override suspend fun restorePlaylist(id: String) = run("lib_playlist_restore", "id" to id)
    override suspend fun playlistEntries(id: String): List<PlaylistEntry> = get("lib_playlist_entries", "id" to id)
    override suspend fun removeFromPlaylist(id: String, rowIds: List<Long>) = run("lib_playlist_remove", "id" to id, "rowIds" to rowIds)
    override suspend fun setPlaylistOrder(id: String, rowIds: List<Long>) = run("lib_playlist_set_order", "id" to id, "rowIds" to rowIds)

    // MARK: entity pages (stream magic-ib)

    override suspend fun playlistRecommendations(playlistId: String, n: Int, refresh: Int): List<Recommendation> =
        lossy("playlist_recommendations", "playlistId" to playlistId, "n" to n, "refresh" to refresh)
    override suspend fun getPlaylist(id: String, sort: String?, desc: Boolean): PlaylistPage = get("get_playlist", "id" to id, "sort" to sort, "desc" to desc)
    override suspend fun setPlaylistSort(playlistId: String, sort: String) = run("set_playlist_sort", "playlistId" to playlistId, "sort" to sort)
    override suspend fun podcastHome(): List<Shelf> = lossy("podcast_home")
    override suspend fun podcastCategory(genre: String): List<ShelfItem> = get("podcast_category", "genre" to genre)
    // stream: audiobooks
    override suspend fun audiobookSearch(query: String): List<Audiobook> = lossy("audiobook_search", "query" to query)
    override suspend fun audiobookHome(): List<Shelf> = lossy("audiobook_home")
    override suspend fun audiobookGenre(genre: String): List<Audiobook> = lossy("audiobook_genre", "genre" to genre)
    override suspend fun audiobookPage(id: String): AudiobookPage = get("audiobook_page", "id" to id)
    override suspend fun audiobookForChapter(id: String): AudiobookPage? = get<AudiobookPage?>("audiobook_for_chapter", "id" to id)
    override suspend fun audiobookSave(book: Audiobook, saved: Boolean) = run("audiobook_save", "book" to book, "saved" to saved)
    override suspend fun audiobookSaved(): List<Audiobook> = lossy("audiobook_saved")
    override suspend fun smartHomeLocal(): List<Shelf> = lossy<Shelf>("smart_home_local").map { s ->
        s.copy(items = s.items.map { it.copy(thumbnail = mfyArt(it.id, it.title, it.thumbnail)) })
    }
    override suspend fun playableFlags(items: List<SongItem>): Map<String, Boolean> = get("playable_flags", "items" to items)

    /// The artist page's shelves with their "more" targets (the app's `ArtistCarousel` drops them).
    @Serializable
    data class MoreShelf(val kind: String? = null, val items: JsonElement, val moreBrowseId: String? = null, val moreParams: String? = null)
    @Serializable
    private data class CoreArtist(val name: String? = null, val sections: List<MoreShelf>, val topSongs: JsonElement)

    /// Every release (each shelf through its "more" page) and the top songs, into the core's chips.
    override suspend fun artistDiscography(id: String): Discography = coroutineScope {
        val a = call("get_artist", mapOf("id" to id), CoreArtist.serializer())
        // Swift decodes `Lossy` with the page: a shelf whose items aren't an array fails the call.
        a.sections.forEach { it.items.jsonArray }
        val top = lossyList(a.topSongs.jsonArray, SongItem.serializer())
        val albums = async { releases(a.sections.firstOrNull { it.kind == "albums" }) }
        val singles = async { releases(a.sections.firstOrNull { it.kind == "singles" }) }
        Discography.build(albums = albums.await(), singles = singles.await(), topSongs = top, artistName = a.name ?: "")
    }

    /// One release shelf in full through its "more" page; a shelf whose page fails keeps its first ten.
    private suspend fun releases(s: MoreShelf?): List<BrowseItem> {
        if (s == null) return emptyList()
        val own = lossyList(s.items.jsonArray, BrowseItem.serializer())
        val more = s.moreBrowseId ?: return own
        val all = try { lossy<BrowseItem>("get_browse_grid", "id" to more, "params" to s.moreParams) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { return own }
        return all.ifEmpty { own }
    }

    // MARK: stream magic-ib (I-B2): the SYNC-GAPS bridge (Swift: RealCoreClient+Sync.swift)

    override suspend fun restoreQueued(items: List<SongItem>): Int = get("restore_queued", "items" to items)
    override suspend fun smartTagsLiked(): LikedChips = get("smart_tags_liked")
    override suspend fun enhanceState(playlistId: String): EnhanceState = get("enhance_state", "playlistId" to playlistId)
    override suspend fun enhanceSet(playlistId: String, on: Boolean, len: Int): EnhanceState =
        get("enhance_set", "playlistId" to playlistId, "on" to on, "len" to len)
    override suspend fun enhanceRemove(playlistId: String, videoId: String): EnhanceState =
        get("enhance_remove", "playlistId" to playlistId, "videoId" to videoId)
    override suspend fun enhanceKeep(playlistId: String, videoId: String): EnhanceState =
        get("enhance_keep", "playlistId" to playlistId, "videoId" to videoId)
    override suspend fun deletedPlaylists(): List<DeletedPlaylist> = get("lib_deleted_playlists")
    override suspend fun recentTracks(limit: Int?): List<RecentTrack> = lossy("lib_recent_tracks", "limit" to limit)
    override suspend fun recentPlayContexts(limit: Int?): List<RecentPlayContext> = lossy("recent_play_contexts", "limit" to limit)
    override suspend fun listeningStats(since: Long): ListeningStats = get("listening_stats", "since" to since)
    override suspend fun topArtists(limit: Int): List<TopArtist> = get("top_artists", "limit" to limit)
    override suspend fun clearListeningHistory() = run("clear_listening_history")
    override suspend fun blockedArtists(): List<BlockedArtist> = get("get_blocked_artists")
    override suspend fun blockArtist(id: String?, name: String): List<BlockedArtist> = get("block_artist", "id" to id, "name" to name)
    override suspend fun unblockArtist(key: String): List<BlockedArtist> = get("unblock_artist", "key" to key)
    override suspend fun renameFolder(id: String, name: String) = run("lib_folder_rename", "id" to id, "name" to name)
    override suspend fun deleteFolder(id: String): FolderSnapshot = get("lib_folder_delete", "id" to id)
    override suspend fun restoreFolder(snapshot: FolderSnapshot): Folder =
        get("lib_folder_restore", "snapshot" to CoreJson.encodeToJsonElement(FolderSnapshot.serializer(), snapshot))
    override suspend fun setPlaylistCover(playlistId: String, path: String?): PlaylistCoverResult =
        get("set_playlist_cover", "playlistId" to playlistId, "path" to path)
    override suspend fun playlistMore(token: String): PlaylistMore = get("get_playlist_more", "token" to token)
    @Serializable private data class ContinuationPage(val continuation: String? = null)
    override suspend fun playlistContinuation(id: String): String? =
        call("get_playlist", mapOf("id" to id), ContinuationPage.serializer()).continuation

    // Lane D1's commands (radio page, single pick, credits, taste exclusion).
    override suspend fun radioTracks(kind: String, id: String, name: String?): RadioPage = get("radio_tracks", "kind" to kind, "id" to id, "name" to name)
    override suspend fun playSingleAt(song: SongItem, from: String?, start: Double?) = run("play_single_at", "item" to song, "from" to from, "start" to start)
    override suspend fun songCredits(song: SongItem): SongCredits = get("song_credits", "item" to song)
    override suspend fun tasteSetExcluded(id: String, kind: String, title: String?, videoIds: List<String>, excluded: Boolean) =
        run("taste_set_excluded", "id" to id, "kind" to kind, "title" to title, "videoIds" to videoIds, "excluded" to excluded)
    override suspend fun tasteExcluded(): List<String> = get("taste_excluded")

    // MARK: Search › Browse (Swift: CoreClient+Browse.swift)

    /// `country`: ISO alpha-2 (`ZZ` = Global), remembered by the core once picked; null = the last one.
    override suspend fun getCharts(country: String?): ChartsPage = get("get_charts", "country" to country)
    override suspend fun getNewReleases(): NewReleasesPage = get("get_new_releases")
    override suspend fun getBrowseSections(browseId: String, params: String?): SectionsPage = get("get_browse_sections", "browseId" to browseId, "params" to params)
    override suspend fun getArtistAppearsOn(id: String, songsId: String): List<BrowseItem> = lossy("get_artist_appears_on", "id" to id, "songsId" to songsId)

    // MARK: the "Add to playlist" picker (Swift: CoreClient+Polish.swift)

    override suspend fun playlistsContaining(videoId: String): List<String> = get("lib_playlists_containing", "videoId" to videoId)
    override suspend fun removeFromPlaylistVideos(id: String, videoIds: List<String>) {
        if (!isLocalPlaylistId(id)) return removeFromYouTubePlaylist(id, videoIds = videoIds, page = getPlaylist(id))
        run("lib_playlist_remove_videos", "id" to id, "videoIds" to videoIds)
    }
    override suspend fun song(videoId: String): SongItem = get("song", "videoId" to videoId)
    override suspend fun downloadedSongs(collectionId: String): List<SongItem> = get("downloads_collection_songs", "id" to collectionId)
    /// Matching is done (phase `review`): write the lists, likes, saves and history, here or on
    /// the YouTube account (the desktop's ImportDialog `create`).
    override suspend fun importCreate(names: Map<Int, String>, local: Boolean) {
        val named = names.mapKeys { it.key.toString() }
        run("import_create", "options" to mapOf("names" to named, "local" to local))
    }
    /// First run: offer the import? The core's rule (`library::import_offer`), shared with the Mac.
    override suspend fun importOffer(): Boolean = get("import_offer")
    override suspend fun importOfferDone() = run("import_offer_done")

    // MARK: import review (Swift: Screens/ImportReview.swift)

    override suspend fun importRows(tier: String): List<ImportRow> = get("import_rows", "tier" to tier)
    override suspend fun importPick(key: String, song: SongItem?): ImportSnapshot = get("import_pick", "key" to key, "song" to song)

    // MARK: parity port (Swift: CoreClient+Ported.swift)

    override suspend fun podcastSettings(): PodcastSettings = get("podcast_settings")
    override suspend fun podcastSetSettings(sponsorblock: Boolean?, categories: List<String>?): PodcastSettings {
        val patch = HashMap<String, Any?>()
        if (sponsorblock != null) patch["sponsorblock"] = sponsorblock
        if (categories != null) patch["sponsorblockCategories"] = categories
        return get("podcast_set_settings", "settings" to patch)
    }
    override suspend fun podcastYouTubeMatch(): Boolean = get("podcast_youtube_match")
    override suspend fun podcastSetYouTubeMatch(on: Boolean): Boolean = get("podcast_set_youtube_match", "on" to on)
    override suspend fun podcastOpmlImport(xml: String): OpmlImportReport = get("podcast_opml_import", "xml" to xml)
    override suspend fun podcastOpmlExport(): String = get("podcast_opml_export")

    override suspend fun lyricsProviders(): List<LyricsProvider> = get("lyrics_providers")
    override suspend fun chooseLyricsSource(videoId: String, title: String, artists: String, duration: Double?, source: String?): Lyrics? =
        get<Lyrics?>("choose_lyrics_source", "videoId" to videoId, "title" to title, "artists" to artists, "duration" to duration, "source" to source)
    override suspend fun setLyricsOffset(videoId: String, offsetMs: Int): Int = get("set_lyrics_offset", "videoId" to videoId, "offsetMs" to offsetMs)

    override suspend fun importResolve(link: String): SpotifyResolved = get("import_resolve", "link" to link)
    override suspend fun libExport(path: String): LibraryExportReport = get("lib_export", "path" to path)

    // MARK: device sync (Swift: DeviceSync.swift)

    override suspend fun syncStatus(): SyncStatus = get("sync_status")
    override suspend fun syncStartPairing(): SyncPairingStart = get("sync_start_pairing")
    override suspend fun syncCancelPairing(): SyncStatus = get("sync_cancel_pairing")
    override suspend fun syncJoin(code: String?, qr: String?, host: String?, port: Int?): SyncStatus =
        get("sync_join", "code" to code, "qr" to qr, "host" to host, "port" to port)
    override suspend fun syncUnpair(): SyncStatus = get("sync_unpair")
    override suspend fun syncNow(): SyncStatus = get("sync_now")
    override suspend fun syncSetActive(active: Boolean): SyncStatus = get("sync_set_active", "active" to active)

    // MARK: account (Swift: AccountClient.swift)

    override suspend fun getAccount(): YouTubeAccount = get("get_account")
    override suspend fun accountSignIn(cookie: String, expectAccount: String?): YouTubeAccount =
        get("account_sign_in", "cookie" to cookie, "expectAccount" to expectAccount)
    override suspend fun signOut(): YouTubeAccount = get("sign_out")
    override suspend fun accountIdentities(): List<AccountIdentity> = get("get_account_identities")
    override suspend fun switchAccount(selectionKey: String): YouTubeAccount = get("switch_account", "selectionKey" to selectionKey)
    override suspend fun accountWatch() = run("account_watch")

    // MARK: the YouTube account's library (Swift: YouTubeLibraryClient.swift)

    /// The account's rows only: Liked Songs, Your Rotation and this phone's playlists come from the
    /// library snapshot, as on the desktop's sidebar.
    override suspend fun getLibrary(): List<BrowseItem> = lossy<BrowseItem>("get_library").filter(::youTubeIsAccountRow)
    override suspend fun getLibraryAlbums(): List<BrowseItem> = lossy("get_library_albums")
    override suspend fun getLibraryArtists(): List<BrowseItem> = lossy("get_library_artists")
    override suspend fun getLibrarySubscriptions(): List<BrowseItem> = lossy("get_library_subscriptions")
    override suspend fun subscribe(channelId: String, subscribed: Boolean) = run("subscribe", "channelId" to channelId, "subscribed" to subscribed)
    override suspend fun setAlbumSaved(playlistId: String, saved: Boolean) = run("set_album_saved", "playlistId" to playlistId, "saved" to saved)
    override suspend fun playlistIndex(): Map<String, List<String>> = get("playlist_index")
    override suspend fun syncPlaylistIndex(): Map<String, List<String>> = get("sync_playlist_index")
    override suspend fun readonlyPlaylists(): List<String> = get("readonly_playlists")
    override suspend fun createYouTubePlaylist(title: String): String = get("create_playlist", "title" to title, "local" to false)
    override suspend fun editPlaylistDetails(playlistId: String, name: String?, description: String?, public: Boolean?) =
        run("edit_playlist_details", "playlistId" to playlistId, "name" to name, "description" to description, "public" to public)
    override suspend fun deleteYouTubePlaylist(playlistId: String) = run("delete_playlist", "playlistId" to playlistId)
    override suspend fun addToPlaylist(playlistId: String, videoId: String): Boolean = get("add_to_playlist", "playlistId" to playlistId, "videoId" to videoId)
    override suspend fun removeFromPlaylist(playlistId: String, videoId: String, setVideoId: String) =
        run("remove_from_playlist", "playlistId" to playlistId, "videoId" to videoId, "setVideoId" to setVideoId)
    override suspend fun removeManyFromPlaylist(playlistId: String, tracks: List<Pair<String, String>>) =
        run("remove_many_from_playlist", "playlistId" to playlistId, "tracks" to tracks.map { listOf(it.first, it.second) })
    override suspend fun moveInPlaylist(playlistId: String, setVideoId: String, before: String?) =
        run("move_in_playlist", "playlistId" to playlistId, "setVideoId" to setVideoId, "beforeSetVideoId" to before)
    override suspend fun markSynced(ids: List<String>) = run("lib_mark_synced", "ids" to ids)
    override suspend fun rate(videoId: String, rating: Rating) = run("rate", "videoId" to videoId, "rating" to rating.rawValue)

    // MARK: events

    override fun setListener(listener: CoreEventListener?) { target = listener }

    // MARK: engine (AudioEngineControl)

    override fun aoReload() {
        try { core.aoReload() } catch (e: Exception) { coreLog.error("ao-reload failed: $e") }
    }
    override fun setAudioOutput(ao: String, pcmFile: String?) {
        try { core.setAudioOutput(ao, pcmFile) } catch (e: Exception) { coreLog.error("ao=$ao failed: $e") }
    }
    override fun setVolume(volume: Int) {
        try { core.setVolume(volume.toLong()) } catch (e: Exception) { coreLog.error("volume failed: $e") }
    }
    override val position: Double get() = core.position()
    override fun checkProxies(reason: String): Boolean = core.checkProxies(reason)
    override fun killProxies() = core.debugKillProxies()
    override fun killProxyOnNextLoad() = core.debugKillProxyOnLoad()
    /// Probed once by the player (a short decode); cached here.
    override val capabilities: AudioCaps by lazy {
        val c = core.audioCapabilities()
        AudioCaps(pitch = c.pitch, reverb = c.reverb, speed = c.speed, eqFlavor = c.eqFlavor)
    }
}
