// Observable app state over `CoreClient`: the phone's counterpart of the desktop's
// `player.svelte.ts` and `library.svelte.ts`. Views read these; every mutation goes through the core.
// Swift's `@Observable` properties are Compose state here, so composables that read them recompose.
package app.spotless.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.spotless.core.AudioCaps
import app.spotless.core.AudioEngineControl
import app.spotless.core.AlbumPage
import app.spotless.core.BrowseItem
import app.spotless.core.BrowseKind
import app.spotless.core.CoreClient
import app.spotless.core.CoreEvent
import app.spotless.core.CoreEventListener
import app.spotless.core.LibrarySnapshot
import app.spotless.core.NowPlaying
import app.spotless.core.PlayContext
import app.spotless.core.PlaybackEffects
import app.spotless.core.PlaylistPage
import app.spotless.core.PodcastEpisode
import app.spotless.core.PodcastShow
import app.spotless.core.QueueState
import app.spotless.core.Rating
import app.spotless.core.RecentContext
import app.spotless.core.RepeatMode
import app.spotless.core.SettingKey
import app.spotless.core.SongItem
import app.spotless.core.UserDefaults
import app.spotless.core.likedPlaylistId
import app.spotless.core.nowSecs
import app.spotless.design.Haptics
import app.spotless.design.SavedArt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

/// One main-dispatcher scope per store: where Swift starts `@MainActor` Tasks.
internal fun mainScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

/// `try? await …`: null on any failure except cancellation.
internal suspend fun <T> tryOrNull(f: suspend () -> T): T? =
    try { f() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { null }

/// Forwards core events (any thread) to the main-dispatcher stores.
class EventBridge(app: AppModel) : CoreEventListener {
    private val app = WeakReference(app)
    override fun onEvent(name: String, json: String) {
        val ev = CoreEvent.decode(name, json)
        val a = app.get() ?: return
        a.scope.launch { app.get()?.apply(ev) }
    }
}

class PlayerStore(val core: CoreClient) {
    private val scope = mainScope()
    var queue: QueueState by mutableStateOf(QueueState.empty)
    private val nowState = mutableStateOf<NowPlaying?>(null)
    var now: NowPlaying?
        get() = nowState.value
        set(n) { nowState.value = n; n?.let { SavedArt.know(it.thumbnail, it.videoId) } }
    var paused by mutableStateOf(true)
    var position: Double by mutableStateOf(0.0)
    var duration: Double by mutableStateOf(0.0)
    /// Bumped on every track change; drives the mini player carousel direction.
    var changeSerial by mutableStateOf(0)
    var lastDirection: Int by mutableStateOf(1)
    /// The kind of the last context you started (Now Playing's "PLAYING FROM …" line).
    var contextKind: PlayContext.Kind? by mutableStateOf(null)

    /// Told about every context you start (Home's shortcuts and Your Library's Recents move at once).
    var onPlayContext: ((PlayContext, String?) -> Unit)? = null
    /// Every user action goes through here: failures revert and toast (`FriendlyError.kt`).
    val actions = CoreActions(core)

    val current: SongItem? get() = queue.items.getOrNull(queue.currentIndex)
    val previous: SongItem? get() = queue.items.getOrNull(queue.currentIndex - 1)
    val next: SongItem? get() = queue.items.getOrNull(queue.currentIndex + 1)
    val hasTrack: Boolean get() = now != null
    /// stream: instant. The picked track is on screen and its audio is on the way (state.rs
    /// `show_loading`): the play buttons show their loading state.
    val loading: Boolean get() = now?.loading == true
    /// stream: instant. Tap → mini player and tap → audible, in ms, for the e2e probe's timing.
    var tapAt: Long? = null
    var tapId: String? = null
    var tapUiMs: Int? = null
    var tapAudioMs: Int? = null
    var taps = 0
    fun tapped(id: String?) { tapAt = System.nanoTime(); tapId = id; tapUiMs = null; tapAudioMs = null; taps += 1 }
    fun timeTap() {
        val t = tapAt ?: return
        val id = tapId ?: return
        val ms = ((System.nanoTime() - t) / 1_000_000).toInt()
        if (tapUiMs == null && now?.videoId == id && current?.videoId == id) tapUiMs = ms
        if (tapUiMs != null && !loading && !paused && position > 0.05) { tapAudioMs = ms; tapAt = null }
    }
    /// stream: pod-fixes. Now Playing offers lyrics for what's playing (the core says; episodes don't).
    val showsLyrics: Boolean get() = now?.showsLyrics ?: true
    val progress: Double get() = if (duration > 0) min(1.0, position / duration) else 0.0
    val shuffle: Boolean get() = queue.shuffle ?: false
    val repeatMode: RepeatMode get() = queue.repeat ?: RepeatMode.off

    data class Upcoming(val index: Int, val song: SongItem)
    val upcoming: List<Upcoming>
        get() = queue.items.withIndex().filter { it.index > queue.currentIndex }.map { Upcoming(it.index, it.value) }

    /// The rows before the playing one: still in the queue (Previous walks them), shown folded in
    /// the queue sheet (issue #3).
    val earlier: List<Upcoming>
        get() = queue.items.withIndex().filter { it.index < queue.currentIndex }.map { Upcoming(it.index, it.value) }

    suspend fun refresh() {
        tryOrNull { core.getQueue() }?.let { queue = it }
        tryOrNull { core.getPlayback() }?.let { p -> now = p.now; paused = p.paused; position = p.position; duration = p.duration }
    }

    /// `startSecs` opens the row at `index` that far in (stream: pod-fixes).
    fun play(items: List<SongItem>, at: Int, context: PlayContext, shuffle: Boolean = false, startSecs: Double? = null) {
        onPlayContext?.invoke(context, items.firstOrNull()?.thumbnail)
        contextKind = context.kind
        tapped(items.getOrNull(at)?.videoId)
        actions.run("play", "Couldn't play this") {
            core.playPlaylist(items = items, start = at, context = context, shuffle = shuffle, startSecs = startSecs)
        }
    }
    /// A single pick: Spotify plays only this song (the list it sat in is "what you might have
    /// meant", not a queue) and Autoplay carries on with similar songs.
    fun playSingle(song: SongItem, from: String? = null) {
        tapped(song.videoId)
        actions.run("play", "Couldn't play this song") { core.playSingle(song, from = from) }
    }
    fun togglePause() {
        val was = paused
        paused = !paused
        actions.run("pause", if (was) "Couldn't play this" else "Couldn't pause", revert = { paused = was }) { core.togglePause() }
    }
    fun skipNext() { lastDirection = 1; actions.run("skip", "Couldn't skip this song") { core.nextTrack() } }
    fun skipPrevious() { lastDirection = -1; actions.run("skip", "Couldn't go back") { core.prevTrack() } }
    fun seek(t: Double) {
        val was = position
        position = t
        actions.run("seek", "Couldn't jump to that point", revert = { position = was }) { core.seek(position = t) }
    }
    fun toggleShuffle() { actions.run("shuffle", "Couldn't change shuffle") { core.toggleShuffle() } }
    fun cycleRepeat() {
        val next = when (repeatMode) { RepeatMode.off -> RepeatMode.all; RepeatMode.all -> RepeatMode.one; RepeatMode.one -> RepeatMode.off }
        actions.run("repeat", "Couldn't change repeat") { core.setRepeat(next) }
    }
    fun playIndex(i: Int) {
        lastDirection = if (i >= queue.currentIndex) 1 else -1
        tapped(queue.items.getOrNull(i)?.videoId)
        actions.run("play", "Couldn't play this") { core.playIndex(i) }
    }
    /// Queue edits report back (true = done), so "Added to queue" only shows once it is.
    fun addToQueue(s: List<SongItem>, from: String? = null): Deferred<Boolean> =
        actions.run("queue", "Couldn't add to queue") { core.addToQueue(s, from = from) }
    fun playNext(s: List<SongItem>, from: String? = null): Deferred<Boolean> =
        actions.run("queue", "Couldn't add to queue") { core.playNext(s, from = from) }
    /// Spotify's "Clear queue": drops the songs you queued, keeps the context.
    fun clearQueued() { actions.run("queue", "Couldn't clear the queue") { core.clearQueued() } }
    fun remove(at: Int) { actions.run("queue", "Couldn't remove that from the queue") { core.removeFromQueue(index = at) } }
    /// The list moved under your finger already: a refused move puts it back as the core has it.
    fun move(from: Int, to: Int) {
        actions.run("queue", "Couldn't move that song", revert = { scope.launch { refresh() } }) {
            core.moveInQueue(from = from, to = to)
        }
    }
    fun radio(s: SongItem) { actions.run("radio", "Couldn't start radio") { core.startRadio(song = s) } }
}

class LibraryStore(val core: CoreClient, val prefs: UserDefaults? = null) {
    var snapshot: LibrarySnapshot by mutableStateOf(LibrarySnapshot.empty)
    var likedIds: Set<String> by mutableStateOf(emptySet())
    var recents: List<RecentContext> by mutableStateOf(emptyList())
    /// Spotify's Recents also moves on a like (Liked Songs) and on starting a context, before the
    /// core has recorded the play: id → seconds. Kept across launches (likes have no play record).
    var touches: Map<String, Double> by mutableStateOf(emptyMap())

    val actions = CoreActions(core)

    init {
        touches = (prefs?.objectForKey(touchesKey) as? Map<*, *>)
            ?.mapNotNull { (k, v) -> if (k is String && v is Number) k to v.toDouble() else null }?.toMap() ?: emptyMap()
    }

    /// Marks a library item as just used (Recents sort). Liked Songs' ids are folded to one.
    fun touch(id: String, at: Double = nowSecs()) {
        val key = if (id == "liked") likedPlaylistId else id
        var t = touches + (key to at)
        // Only the newest 200 matter for a Recents sort.
        if (t.size > 200) t = t.entries.sortedByDescending { it.value }.take(200).associate { it.key to it.value }
        touches = t
        prefs?.set(touches, touchesKey)
    }

    /// The Recents key for an item: the latest of the core's play and touch records, `base` (an own
    /// playlist's last edit) and a local touch. Seconds (milliseconds from the core are folded).
    fun recentsKey(id: String, base: Double = 0.0): Double {
        fun secs(v: Double): Double = if (v > 1e12) v / 1000 else v
        return maxOf(secs(snapshot.lastPlayed[id] ?: 0.0), secs(snapshot.lastTouched?.get(id) ?: 0.0), secs(base), touches[id] ?: 0.0)
    }

    suspend fun refresh() {
        tryOrNull { core.librarySnapshot() }?.let { snapshot = it; likedIds = it.likedIds.toSet() }
        tryOrNull { core.recentContexts(limit = 50) }?.let { recents = it }
    }

    fun isLiked(id: String?): Boolean = id?.let { likedIds.contains(it) } ?: false
    fun isHidden(id: String): Boolean = snapshot.hiddenIds?.contains(id) ?: false
    fun isSaved(id: String): Boolean = snapshot.saved.any { it.id == id }

    /// Returns the new state. Optimistic, like the desktop: the heart flips at once and flips back
    /// (with a toast) if the core refuses.
    fun toggleLike(song: SongItem): Boolean {
        val on = !likedIds.contains(song.videoId)
        val revert = flipLike(song, on)
        actions.run("like", "Couldn't update Liked Songs", revert = revert) {
            core.setLiked(song, liked = on)
            refresh()
        }
        return on
    }

    /// The same without a toast, awaited: callers that batch several changes report once (Add to
    /// playlist). Returns the error, null when it worked; the heart is back where it was on failure.
    suspend fun setLikedQuietly(song: SongItem, on: Boolean): Throwable? {
        if (likedIds.contains(song.videoId) == on) return null
        val revert = flipLike(song, on)
        val e = actions.attempt("like") { core.setLiked(song, liked = on) }
        if (e != null) revert()
        return e
    }

    private fun flipLike(song: SongItem, on: Boolean): () -> Unit {
        val id = song.videoId
        val touched = touches[likedPlaylistId]
        if (on) { likedIds = likedIds + id; touch(likedPlaylistId) } else likedIds = likedIds - id
        return {
            likedIds = if (on) likedIds - id else likedIds + id
            if (on) {
                touches = if (touched == null) touches - likedPlaylistId else touches + (likedPlaylistId to touched)
                prefs?.set(touches, touchesKey)
            }
        }
    }

    fun setPinned(item: BrowseItem, on: Boolean) {
        val before = snapshot.pinnedIds
        snapshot = snapshot.copy(pinnedIds = if (on) listOf(item.id) + before else before.filter { it != item.id })
        val kind = if (item.id == likedPlaylistId) "liked" else item.kind.rawValue
        actions.run("pin", if (on) "Couldn't pin this" else "Couldn't unpin this", revert = { snapshot = snapshot.copy(pinnedIds = before) }) {
            core.setPinned(id = item.id, kind = kind, pinned = on)
            refresh()
        }
    }

    /// Returns the new state. Your Library shows it once the core has it; a refusal toasts.
    fun toggleSaved(item: BrowseItem): Boolean {
        val on = !isSaved(item.id)
        actions.run("save", "Couldn't update Your Library") {
            core.setSaved(item, saved = on)
            refresh()
        }
        return on
    }

    companion object {
        const val touchesKey = "library_touches"
    }
}

/// One toast at a time, above the mini player (Spotify: "Added to Liked Songs" / "Added to queue").
class ToastMessage(
    val text: String,
    val action: String? = null,
    /// What tapping the action does ("Change" opens Add to playlist).
    val run: (() -> Unit)? = null,
) {
    val id: UUID = UUID.randomUUID()
    override fun equals(other: Any?): Boolean = other is ToastMessage && other.id == id
    override fun hashCode(): Int = id.hashCode()
}

enum class LibrarySort(val rawValue: String) {
    recents("Recents"), added("Recently added"), alphabetical("Alphabetical"), creator("Creator"), custom("Custom order");

    companion object {
        val allCases: List<LibrarySort> = entries
        fun fromRaw(raw: String): LibrarySort? = entries.firstOrNull { it.rawValue == raw }
    }
}

/// What a bottom-sheet action menu is about.
sealed class SheetSubject {
    data class Track(val song: SongItem, val context: PlayContext? = null) : SheetSubject()
    data class Collection(val item: BrowseItem) : SheetSubject()
    data object Create : SheetSubject()
    data object Sort : SheetSubject()
    data class Episode(val episode: PodcastEpisode) : SheetSubject()
    data class Show(val show: PodcastShow) : SheetSubject()
    data object SleepTimer : SheetSubject()
    data object Speed : SheetSubject()
    /// The playing episode's chapters (Spotify's Chapters sheet).
    data object Chapters : SheetSubject()
    /// Music's Speed & pitch (tempo, pitch, reverb).
    data object Effects : SheetSubject()
    data object AboutRecommendations : SheetSubject()
    data object NewFolder : SheetSubject()
    data object NewPlaylist : SheetSubject()
    /// Spotify's "Add to playlist" picker (also "Saved in" from a liked song's check button).
    data class AddToPlaylist(val songs: List<SongItem>) : SheetSubject()
    /// Own playlists: Edit playlist, and Add to this playlist (id, name).
    data class EditPlaylist(val playlistId: String) : SheetSubject()
    data class AddSongs(val playlistId: String, val name: String) : SheetSubject()

    val id: String
        get() = when (this) {
            is Track -> "t:${song.videoId}"
            is Collection -> "c:${item.id}"
            Create -> "create"
            Sort -> "sort"
            is Episode -> "e:${episode.id}"
            is Show -> "s:${show.id}"
            SleepTimer -> "sleep"
            Speed -> "speed"
            Chapters -> "chapters"
            Effects -> "effects"
            AboutRecommendations -> "aboutRecs"
            NewFolder -> "newFolder"
            NewPlaylist -> "newPlaylist"
            is AddToPlaylist -> "add:${songs.joinToString(",") { it.videoId }}"
            is EditPlaylist -> "edit:$playlistId"
            is AddSongs -> "addSongs:$playlistId"
        }
}

/// A confirm dialog (Spotify uses system alerts for destructive actions).
class ConfirmRequest(val title: String, val message: String? = null, val action: String, val run: () -> Unit) {
    val id: UUID = UUID.randomUUID()
}

/// `prefs` keeps Your Library's view state and Recents touches; null keeps them in memory only.
/// By default the real core persists to the standard defaults and the mock (UI tests,
/// snapshots) doesn't, so one test's grid or sort never leaks into the next.
class AppModel(val core: CoreClient, prefs: UserDefaults? = defaultPrefs(core)) {
    internal val scope = mainScope()
    val viewPrefs = LibraryViewPrefs(prefs)
    val player = PlayerStore(core)
    val library = LibraryStore(core, prefs)
    val podcasts = PodcastStore(core)
    /// stream: audiobooks — saved books (Your Library, the book page's save button).
    val books = AudiobookStore(core)
    val downloads = DownloadStore(core)
    val settings = SettingsStore(core)
    /// The optional YouTube account (stream ios-p2).
    val account = AccountStore(core, settings)
    /// Device sync: Settings › Devices, the linking sheet, the welcome and the Home hint.
    val devices = DeviceSyncStore(core, prefs)
    val router = Router()
    var toast: ToastMessage? by mutableStateOf(null)
    /// Music's tempo, pitch and reverb for this session (Speed & pitch, `setEffects`).
    @set:JvmName("setEffectsValue") var effects: PlaybackEffects by mutableStateOf(PlaybackEffects.original)
    var sheet: SheetSubject? by mutableStateOf(null)
    var confirm: ConfirmRequest? by mutableStateOf(null)
    /// Spotify import onboarding (the optional first-run step; also from Settings).
    var importOpen by mutableStateOf(false)

    private var _librarySorts: Map<String, LibrarySort> by mutableStateOf(emptyMap())
    /// Your Library's sort, one per chip (Spotify remembers each filter's own sort), kept across
    /// launches with the chip and the grid/list choice (`LibraryViewPrefs`).
    var librarySorts: Map<String, LibrarySort>
        get() = _librarySorts
        set(v) { _librarySorts = v; viewPrefs.save(sorts = v) }
    var librarySort: LibrarySort
        get() {
            val s = librarySorts[libraryFilter ?: LibraryViewPrefs.allKey] ?: LibrarySort.recents
            // Custom order only exists for playlists.
            return if (s == LibrarySort.custom && libraryFilter != "Playlists") LibrarySort.recents else s
        }
        set(v) { librarySorts = librarySorts + ((libraryFilter ?: LibraryViewPrefs.allKey) to v) }

    private var _libraryFilter: String? by mutableStateOf(null)
    private var _librarySubFilter: String? by mutableStateOf(null)
    /// Your Library's chip (Playlists | Podcasts | Albums | Artists | Downloaded), its second-level
    /// chip, and the inline search (null = closed). Deep link: encore://library?filter=&sub=&q=
    var libraryFilter: String?
        get() = _libraryFilter
        set(v) { _libraryFilter = v; saveLibraryFilter() }
    var librarySubFilter: String?
        get() = _librarySubFilter
        set(v) { _librarySubFilter = v; saveLibraryFilter() }
    var librarySearch: String? by mutableStateOf(null)
    private var _libraryGrid by mutableStateOf(false)
    var libraryGrid: Boolean
        get() = _libraryGrid
        set(v) { _libraryGrid = v; viewPrefs.save(grid = v) }

    /// Going offline switched Your Library to Downloaded: the chip to go back to once online
    /// (a pair of nulls = no chip). Never saved: a relaunch opens on your own choice.
    private var filterBeforeOffline: Pair<String?, String?>? = null
    /// Home's shelves (kept here so a shelf's "Show all" page and offline mode can read them).
    val home = HomeStore(core)
    /// Bumped when Home should reload (`home-changed`, Made for you rebuilt): HomeView watches it.
    var homeSerial by mutableStateOf(0)
    private var bridge: EventBridge? = null
    private var toastTask: Job? = null

    init {
        val saved = viewPrefs.load()
        _librarySorts = saved.sorts
        _libraryFilter = saved.filter
        _librarySubFilter = saved.sub
        _libraryGrid = saved.grid
        val b = EventBridge(this)
        bridge = b
        core.setListener(b)
        player.onPlayContext = { ctx, thumb -> contextStarted(ctx, thumbnail = thumb) }
        for (a in listOf(player.actions, library.actions, podcasts.actions, books.actions, downloads.actions, settings.actions)) {
            a.report = { sentence -> fail(sentence) }
        }
        downloads.onOfflineChange = { off -> offlineChanged(off) }
    }

    /// Your own name for "Playlist • <you>" and the Creator sort: the signed-in YouTube account,
    /// else a name set in Settings (`profile_name`), else "You" (the desktop's `ownerName`).
    val localUser: String
        get() {
            for (k in listOf(SettingKey.youtubeAccount, "profile_name")) {
                val n = settings.values[k]?.trim(' ', '\t')
                if (!n.isNullOrEmpty()) return n
            }
            return "You"
        }

    private fun saveLibraryFilter() {
        // While offline forced Downloaded, keep the chip you chose on disk.
        val before = filterBeforeOffline
        if (before != null) viewPrefs.save(filter = before.first, sub = before.second) else viewPrefs.save(filter = libraryFilter, sub = librarySubFilter)
    }

    /// A context started playing: it becomes Home's first shortcut and the newest Recents row at
    /// once (Spotify), and `home-changed` from the core revalidates Home afterwards.
    fun contextStarted(ctx: PlayContext, thumbnail: String?) {
        val item = HomeStore.shortcut(ctx, thumbnail = thumbnail) ?: return
        home.touch(item)
        library.touch(if (item.id == "liked") likedPlaylistId else item.id)
    }

    /// Network flipped (or offline mode toggled): Library leans on Downloaded while offline and
    /// goes back to your chip once online; Home rebuilds from downloads, or reloads.
    fun offlineChanged(offline: Boolean) {
        val before = filterBeforeOffline
        if (offline) {
            if (before == null && libraryFilter != "Downloaded") {
                filterBeforeOffline = libraryFilter to librarySubFilter
                libraryFilter = "Downloaded"
                librarySubFilter = null
            }
        } else if (before != null) {
            filterBeforeOffline = null
            // Only if you stayed on Downloaded: a chip you picked while offline wins.
            if (libraryFilter == "Downloaded") { libraryFilter = before.first; librarySubFilter = before.second } else saveLibraryFilter()
        }
        homeSerial += 1
    }

    suspend fun start() {
        // First: the covers saved with downloads, for the song that comes back with the queue. The
        // calls below can wait on the network, which may be gone (issue #8).
        downloads.refresh()
        library.refresh()
        player.refresh()
        settings.refresh()
        // Spotify pins Liked Songs to the top of Your Library on a new account: once, on first run.
        if (settings.values["ios_pins_seeded"] != "true") {
            if (library.snapshot.pinnedIds.isEmpty()) {
                library.setPinned(BrowseItem(kind = BrowseKind.playlist, id = likedPlaylistId, title = "Liked Songs"), true)
            }
            tryOrNull { core.setSetting(key = "ios_pins_seeded", value = "true") }
        }
        podcasts.refresh()
        books.refresh()
        account.start()
        devices.refresh()
        StreamQuality.shared.attach(this)
    }

    /// First launch: offer the Spotify import. One rule with the Mac, in the core: an empty library
    /// and the offer never answered (`import_offer`).
    suspend fun shouldOfferImport(): Boolean = tryOrNull { core.importOffer() } ?: false

    /// The first-run offer was answered (imported, or closed): never again, on either app.
    fun importOfferAnswered() {
        settings.values = settings.values + (SettingKey.importDone to "true")
        scope.launch { tryOrNull { core.importOfferDone() } }
    }

    fun apply(ev: CoreEvent) {
        AppHooks.playbackHandle?.invoke(ev)
        when (ev) {
            is CoreEvent.QueueChanged -> player.queue = ev.queue
            is CoreEvent.QueueIndexChanged -> {
                // Same rows, new pointer (every advance and skip): keep the list, refresh the flags.
                val i = ev.index
                var q = player.queue.copy(currentIndex = i.currentIndex)
                i.shuffle?.let { q = q.copy(shuffle = it) }
                i.repeat?.let { q = q.copy(repeat = it) }
                i.sourceName?.let { q = q.copy(sourceName = it) }
                val c = i.current
                if (c != null && q.items.getOrNull(i.currentIndex)?.videoId == c.videoId) {
                    q = q.copy(items = q.items.toMutableList().also { it[i.currentIndex] = c })
                }
                player.queue = q
            }
            is CoreEvent.QueueAppendedRows -> {
                val a = ev.appended
                player.queue = player.queue.copy(items = player.queue.items + a.items, currentIndex = a.currentIndex)
                if (player.queue.items.size != a.len) scope.launch { player.refresh() }
            }
            is CoreEvent.PlaybackError -> {
                if (player.loading) player.now = player.now?.copy(loading = false) // stream: instant: it gave up
                fail(friendlyError(ev.message, "Couldn't play this song"))
            }
            is CoreEvent.NowPlayingChanged -> {
                val n = ev.now
                if (n.videoId != player.now?.videoId) {
                    player.changeSerial += 1
                    player.queue.items.firstOrNull { it.videoId == n.videoId }?.let { home.touchSong(it) }
                }
                player.now = n // the core puts this item's own speed on (speeds.rs)
            }
            is CoreEvent.Position -> player.position = ev.position
            is CoreEvent.Duration -> player.duration = ev.duration
            is CoreEvent.PlaybackState -> player.paused = ev.paused
            is CoreEvent.RatingChanged -> {
                if (ev.rating == Rating.like) {
                    if (!library.likedIds.contains(ev.videoId)) library.touch(likedPlaylistId)
                    library.likedIds = library.likedIds + ev.videoId
                } else library.likedIds = library.likedIds - ev.videoId
            }
            is CoreEvent.LibraryChanged -> scope.launch {
                if (ev.scope == "podcasts" || ev.scope == "episodes") podcasts.refresh() else library.refresh()
            }
            is CoreEvent.PodcastProgress -> podcasts.progress = podcasts.progress + (ev.id to ev.progress)
            CoreEvent.DownloadsChanged -> {
                scope.launch { downloads.refresh() }
                // Offline, Home is your downloads (the core's `offline_home`).
                if (downloads.offline) homeSerial += 1
            }
            is CoreEvent.DownloadsProgress -> {
                val m = LinkedHashMap<String, app.spotless.core.DownloadProgress>()
                for (p in ev.active) if (!m.containsKey(p.videoId)) m[p.videoId] = p
                downloads.active = m
            }
            is CoreEvent.DownloadsNetwork -> {
                // Not "offline": say what it is, once, when the queue stops.
                val notice = ev.network.throttleNotice
                if (notice != null && downloads.snapshot.network.throttleNotice == null) showToast(notice)
                downloads.setNetwork(ev.network)
            }
            is CoreEvent.SleepTimer -> settings.sleep = ev.state
            is CoreEvent.SmartShuffle -> settings.smartShuffle = ev.state
            is CoreEvent.WhatsNewChanged -> settings.whatsNewCount = ev.newCount
            CoreEvent.MadeForYouChanged -> {
                homeSerial += 1
                // A failed rebuild read keeps the mixes you have rather than blanking the page.
                scope.launch { tryOrNull { core.madeForYou() }?.let { settings.madeForYou = it } }
            }
            CoreEvent.HomeChanged -> homeSerial += 1
            is CoreEvent.ImportProgress -> {} // the import screen polls `importStatus` while open
            // Spotify keeps one speed for podcasts; music has its own session effects (`effects`).
            // Only an episode's rate is the remembered one.
            is CoreEvent.PlaybackParams -> if (currentIsEpisode) settings.speed = ev.effects.speed
            is CoreEvent.SyncChanged -> devices.apply(ev.status)
            is CoreEvent.Unknown -> account.handle(event = ev.name)
        }
        player.timeTap() // stream: instant
    }

    private val currentIsEpisode: Boolean
        get() {
            val id = player.now?.videoId ?: return false
            return player.queue.items.firstOrNull { it.videoId == id }?.isEpisode == true
        }

    /// Speed & pitch (music): applies now unless an episode is playing, and stays for every song
    /// until changed back or the app restarts (the desktop's session effects).
    fun setEffects(e: PlaybackEffects) {
        val before = effects
        effects = e
        // Always to the core, as the music's: it applies them now only if a song is playing.
        player.actions.run("effects", "Couldn't change the sound", revert = { effects = before }) {
            core.setPlaybackParams(e)
        }
    }

    fun showToast(text: String, action: String? = null, run: (() -> Unit)? = null) {
        toast = ToastMessage(text = text, action = action, run = run) // the toast host animates it in (Motion.spring)
        toastTask?.cancel()
        toastTask = scope.launch {
            delay(if (run == null) 3_000 else 5_000)
            toast = null
        }
    }

    /// A user action failed: the error buzz and the friendly sentence (`friendlyError`).
    fun fail(sentence: String) {
        Haptics.error()
        showToast(sentence)
    }

    fun toggleLike(song: SongItem) {
        val on = library.toggleLike(song)
        Haptics.impact(Haptics.Style.light)
        if (on) {
            showToast("Added to Liked Songs", action = "Change") { sheet = SheetSubject.AddToPlaylist(listOf(song)) }
        } else {
            showToast("Removed from Liked Songs")
        }
    }

    /// The ⊕ / accent check button (Now Playing, mini player): ⊕ likes; the check opens the
    /// "Saved in" picker, where Liked Songs can be unticked or playlists added (Spotify iOS).
    fun likeButton(song: SongItem) {
        if (library.isLiked(song.videoId)) {
            Haptics.impact(Haptics.Style.light)
            sheet = SheetSubject.AddToPlaylist(listOf(song))
        } else {
            toggleLike(song)
        }
    }

    fun playNext(songs: List<SongItem>, from: String? = null) {
        val t = player.playNext(songs, from = from)
        Haptics.impact(Haptics.Style.medium)
        scope.launch { if (t.await()) showToast(if (songs.size == 1) "Playing next" else "Playing ${songs.size} songs next") }
    }

    /// Would a list started now play shuffled? Shuffle stays on across queues (the setting, on by
    /// default), so a page's Shuffle and Play buttons go by this before the page plays.
    val startsShuffled: Boolean get() = player.shuffle && settings.bool("sticky_shuffle", default = true)
    /// The row a page's Play button opens with: the first, or any one when the list starts shuffled.
    fun opener(items: List<SongItem>): Int = if (startsShuffled) items.indices.randomOrNull() ?: 0 else 0

    fun queue(songs: List<SongItem>, from: String? = null) {
        val t = player.addToQueue(songs, from = from)
        scope.launch { if (t.await()) showToast(if (songs.size == 1) "Added to queue" else "Added ${songs.size} songs to queue") }
    }

    // MARK: extensions that live in Core / Screens in the Swift app

    /// Which audio controls to show (the engine says; the mock and a missing engine: speed only).
    /// (Swift: RealCoreClient.swift.)
    val audioCaps: AudioCaps get() = (core as? AudioEngineControl)?.capabilities ?: AudioCaps.iosDefault

    /// "Show unplayable songs" is off: lists leave out the rows `rowBlock` greys. (Swift: Screens/SettingsPages.swift.)
    val hidesUnplayable: Boolean get() = !settings.bool(SettingKey.showUnplayable, default = true)

    /// Entity pages that still open offline: the network page, else the downloaded copy (Spotify
    /// shows downloaded albums and playlists with no connection). (Swift: CoreClient+Polish.swift.)
    suspend fun loadAlbum(id: String): AlbumPage? {
        tryOrNull { core.getAlbum(id) }?.let { return it }
        val c = downloads.snapshot.collections.firstOrNull { it.id == id } ?: return null
        val songs = tryOrNull { core.downloadedSongs(collectionId = id) }
        if (songs.isNullOrEmpty()) return null
        return AlbumPage(title = c.title, artist = c.subtitle ?: songs.first().artists, artistId = songs.first().artistId,
                         subtitle = "Album", thumbnail = c.thumbnail ?: songs.first().thumbnail, items = songs, inLibrary = true)
    }

    suspend fun loadPlaylist(id: String): PlaylistPage? {
        tryOrNull { core.getPlaylist(id) }?.let { return it }
        val c = downloads.snapshot.collections.firstOrNull { it.id == id } ?: return null
        val songs = tryOrNull { core.downloadedSongs(collectionId = id) }
        if (songs.isNullOrEmpty()) return null
        return PlaylistPage(title = c.title, subtitle = c.subtitle, thumbnail = c.thumbnail ?: songs.first().thumbnail,
                            items = songs, owned = false, collaborative = false)
    }

    companion object {
        fun defaultPrefs(core: CoreClient): UserDefaults? {
            if (LaunchArguments.contains("-persistViews")) return UserDefaults.standard
            return if (core.isMockCore) null else UserDefaults.standard
        }
    }
}

// `Haptics` (Swift: this file) is `app.spotless.design.Haptics` on Android (the design agent's).

/// Your Library's view state on disk: the chip, its second-level chip, grid or list, and one sort
/// per chip. A null `defaults` keeps nothing (tests on the mock core).
class LibraryViewPrefs(val defaults: UserDefaults?) {
    private object K { const val filter = "library_filter"; const val sub = "library_sub"; const val grid = "library_grid"; const val sorts = "library_sorts" }

    data class Loaded(val filter: String?, val sub: String?, val grid: Boolean, val sorts: Map<String, LibrarySort>)

    fun load(): Loaded {
        val d = defaults ?: return Loaded(null, null, false, emptyMap())
        val raw = (d.objectForKey(K.sorts) as? Map<*, *>) ?: emptyMap<Any, Any>()
        val sorts = raw.mapNotNull { (k, v) -> if (k is String && v is String) LibrarySort.fromRaw(v)?.let { k to it } else null }.toMap()
        return Loaded(d.string(K.filter), d.string(K.sub), d.bool(K.grid), sorts)
    }
    fun save(filter: String?, sub: String?) {
        val d = defaults ?: return
        if (filter != null) d.set(filter, K.filter) else d.removeObject(K.filter)
        if (sub != null) d.set(sub, K.sub) else d.removeObject(K.sub)
    }
    fun save(grid: Boolean) { defaults?.set(grid, K.grid) }
    fun save(sorts: Map<String, LibrarySort>) { defaults?.set(sorts.mapValues { it.value.rawValue }, K.sorts) }

    companion object { const val allKey = "All" }
}
