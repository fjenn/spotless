// DEV ONLY: the feature-stream half of the mock, ported from the desktop devmock (`devmock/state.ts`
// podcasts, `devmock/smart2.ts`, `devmock/downloads.ts`) plus the audio, folders, settings and import
// commands. Same rules as the Rust side where they matter to the UI: episode resume/played rules,
// Smart Shuffle's suggestion after every 3 songs, the 3-at-a-time download queue.
// (`mfyCoverURL` lives in RealCoreClient.kt.)
package app.spotless.core

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.File
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

class MockMfy(val card: MfyCard, val tracks: List<SongItem>)
/// state 0 queued, 1 running, 2 done
class MockDlTrack(val song: SongItem, var state: Int, var done: Double, val total: Double)
class MockDlCollection(val c: DownloadCollection, val addedAt: Double, val members: List<String>)

class MockFeatureState {
    // podcasts
    var showPage: PodcastShowPage? = null
    var searchResults: PodcastSearchResults = PodcastSearchResults.empty
    var fullEpisode: PodcastEpisode? = null
    var follows: MutableList<PodcastShow> = ArrayList()
    var savedEpisodes: MutableSet<String> = LinkedHashSet()
    var progress: MutableMap<String, EpisodeProgress> = HashMap()
    var lastProgressSave: Double = 0.0
    // playback / audio
    var speed: Double = 1.0
    var effects = PlaybackEffects()
    var eq = EqState(enabled = false, gains = listOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0), preset = "Flat", preamp = 0.0)
    var normalize = true
    var level: VolumeLevel = VolumeLevel.normal
    var crossfade = 0
    var sleep: SleepState = SleepState.off
    // smart
    var smart = SmartSettings(shuffleMode = "standard", explicitFilter = false, privateSession = false)
    var mfy: MutableList<MockMfy> = ArrayList()
    var whatsNewSeenAt: Double = 0.0
    var smartShuffle: SmartShuffleState = SmartShuffleState.off
    // downloads
    var dlTracks: MutableMap<String, MockDlTrack> = LinkedHashMap()
    var dlCollections: MutableList<MockDlCollection> = ArrayList()
    var dlNetwork = DownloadNetwork(online = true, metered = false, offline = false, offlineMode = false, allowMetered = false, paused = false)
    var dlQuality = "HIGH"
    internal var dlTimer: Job? = null
    // library extras
    var folders: MutableList<Folder> = ArrayList()
    // settings
    var settings: MutableMap<String, String> = HashMap()
    // import
    var importSnap: ImportSnapshot? = null
    var importPreview: ImportPreview? = null
    var importRows: MutableList<ImportRow> = ArrayList()
    // stream magic-ib, I-B2
    var enhance: MutableMap<String, EnhanceState> = HashMap()
    var blocked: MutableList<BlockedArtist> = ArrayList()
    var historyCleared = false
    // stream ios-sync2: the signed-in account's library (YouTubeLibraryClient.swift)
    var yt = MockYouTubeState()
}

@Serializable private data class ProgressPayload(val id: String, val progress: EpisodeProgress)
@Serializable private data class NewReleasesFixture(val sections: List<HomeSection>)

/// The genre and mood tile colours, in order (Swift: `BrowseTiles.palette`, Screens/SearchView.swift).
internal val mockBrowseTilesPalette = listOf("#be123c", "#15803d", "#9d2bb0", "#0e6ba8", "#a16207", "#3f7d20",
                                             "#b0279f", "#d6246e", "#0b7a75", "#6a2fd8", "#1f4fa8", "#c2410c")

/// "1:02:05" (Swift's `timecode`, Shell/NowPlaying.swift).
private fun mockTimecode(s: Double): String {
    val t = floor(s).toInt()
    return if (t >= 3600) String.format(Locale.US, "%d:%02d:%02d", t / 3600, t / 60 % 60, t % 60) else String.format(Locale.US, "%d:%02d", t / 60, t % 60)
}

/// Swift's `HomeStore.key`: Liked Songs goes by two ids.
private fun homeKey(id: String): String = if (id == "liked") likedPlaylistId else id

/// The mock's genre/mood for an artist (the core looks tags up on MusicBrainz / Last.fm).
internal fun mockTagsFor(artists: String): List<Pair<String, SmartChip.Kind>> {
    val a = artists.lowercase()
    if (a.contains("daft punk")) return listOf("Electronic" to SmartChip.Kind.genre, "Dance" to SmartChip.Kind.genre, "Energetic" to SmartChip.Kind.mood)
    if (a.contains("radiohead")) return listOf("Alternative" to SmartChip.Kind.genre, "Rock" to SmartChip.Kind.genre, "Melancholic" to SmartChip.Kind.mood)
    if (a.contains("pearl jam") || a.contains("blink") || a.contains("kravitz") || a.contains("nirvana")) return listOf("Rock" to SmartChip.Kind.genre, "Energetic" to SmartChip.Kind.mood)
    return listOf("Pop" to SmartChip.Kind.genre, "Chill" to SmartChip.Kind.mood)
}

/// The core's offline Home (`smart::home::offline_shelves`), for the mock: the notice, the
/// playable shortcuts, "Downloaded" newest first, and the downloaded recently played songs.
internal fun mockOfflineShelves(shelves: List<Shelf>, downloads: List<DownloadCollectionStatus>, done: Set<String>): List<Shelf> {
    val have = downloads.map { homeKey(it.id) }.toSet()
    val known = HashMap<String, ShelfItem>()
    for (it in shelves.flatMap { s -> s.items }) if (known[homeKey(it.id)] == null) known[homeKey(it.id)] = it
    val cards = downloads.sortedByDescending { it.addedAt }.map { d ->
        if (d.kind == "liked" || homeKey(d.id) == likedPlaylistId) {
            return@map ShelfItem(kind = "liked", id = "liked", title = "Liked Songs", subtitle = "${d.total} songs", explicit = false)
        }
        val k = known[homeKey(d.id)]
        val title = if (d.title.isEmpty() || d.title == d.id) (k?.title ?: d.title) else d.title
        ShelfItem(kind = k?.kind ?: d.kind, id = d.id, title = title, subtitle = d.subtitle ?: k?.subtitle,
                  thumbnail = d.thumbnail ?: k?.thumbnail, explicit = false)
    }
    val out = arrayListOf(Shelf(id = "offline", title = "You're offline",
                                subtitle = if (cards.isEmpty()) "Download music to listen without a connection. It shows up here."
                                    else "Only music on this device plays until you're back online.",
                                layout = Shelf.Layout.notice, source = "local", items = emptyList()))
    shelves.firstOrNull { it.layout == Shelf.Layout.shortcuts }?.let { s0 ->
        val s = s0.copy(items = s0.items.filter { have.contains(homeKey(it.id)) })
        if (s.items.isNotEmpty()) out.add(s)
    }
    if (cards.isNotEmpty()) out.add(Shelf(id = "downloaded", title = "Downloaded", layout = Shelf.Layout.cards, source = "local", items = cards))
    shelves.firstOrNull { it.id == "recently_played" }?.let { s0 ->
        val s = s0.copy(items = s0.items.filter { if (it.kind == "song") done.contains(it.id) else have.contains(homeKey(it.id)) })
        if (s.items.isNotEmpty()) out.add(s)
    }
    return out
}

private fun startOfDay(secs: Double): Calendar = Calendar.getInstance().apply {
    timeInMillis = (secs * 1000).toLong()
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}

abstract class MockCoreFeatures(fixtures: FixtureSource) : MockCoreExtensions(fixtures) {
    /// The simulated matching's step (12 of them): 250 ms on the phone, as in Swift.
    var importStepMs: Long = 250

    // MARK: seed

    fun seedFeatures() {
        val day = 86_400.0
        fs.showPage = get("podcast_show_huberman")
        fs.searchResults = get("podcast_search_huberman") ?: PodcastSearchResults.empty
        fs.fullEpisode = get("podcast_episode_huberman")
        val shows = ArrayList<PodcastShow>()
        fs.showPage?.show?.let { shows.add(it.copy(followed = true)) }
        for (s in fs.searchResults.shows) {
            if (shows.size >= 4) continue
            if (!shows.any { it.id == s.id } && (s.title + s.author).contains("podcast", ignoreCase = true)) shows.add(s.copy(followed = true))
        }
        fs.follows = shows
        val eps = fs.showPage?.episodes ?: emptyList()
        for ((i, e) in eps.drop(1).take(2).withIndex()) {
            val dur = e.durationSecs ?: 3600.0
            val pos = (dur * (if (i == 0) 0.25 else 0.62)).rounded()
            fs.progress[e.id] = EpisodeProgress(positionSecs = pos, durationSecs = dur, fraction = pos / dur, played = false, updatedAt = now - (i + 1).toDouble() * day)
        }
        if (eps.size > 4) {
            val d = eps[4].durationSecs ?: 3600.0
            fs.progress[eps[4].id] = EpisodeProgress(positionSecs = d, durationSecs = d, fraction = 1.0, played = true, updatedAt = now - 6 * day)
        }
        for (e in eps.take(2)) fs.savedEpisodes.add(e.id)

        // Made for you (smart2.ts build()).
        val related: List<BrowseItem> = listOf("daft_punk", "radiohead")
            .mapNotNull { get<ArtistPage>("artist_$it")?.sections?.firstOrNull { s -> s.items.firstOrNull()?.kind == BrowseKind.artist }?.items }.flatten()
        for (i in 0 until 6) {
            val x = related.getOrNull(i * 2)?.title ?: "Daft Punk"
            val y = related.getOrNull(i * 2 + 1)?.title ?: "Radiohead"
            val title = "Your Mix ${i + 1}"
            fs.mfy.add(MockMfy(MfyCard(id = "MFY_DAILY_${i + 1}", kind = MfyKind.daily, title = title, description = "$x, $y and more",
                                       thumbnail = mfyCoverURL(title, i), trackCount = 50, generatedAt = now - 3600, nextRefresh = now + day),
                               poolSlice(i * 7, 50)))
        }
        data class Extra(val id: String, val kind: MfyKind, val title: String, val desc: String, val n: Int, val c: Int)
        val extra = listOf(
            Extra("MFY_DISCOVER_WEEKLY", MfyKind.discoverWeekly, "Weekly Discoveries", "Music new to you, picked from what you play. New every Monday.", 30, 6),
            Extra("MFY_RELEASE_RADAR", MfyKind.releaseRadar, "New Release Mix", "The latest from artists you follow and play most. New every Friday.", 24, 7),
            Extra("LIMUSIC_ON_REPEAT", MfyKind.onRepeat, "Your Rotation", "The songs you can't stop playing right now.", 25, 9),
            Extra("MFY_REPEAT_REWIND", MfyKind.repeatRewind, "Throwback Mix", "Past favourites you haven't played in a while.", 30, 8),
        )
        for (e in extra) {
            fs.mfy.add(MockMfy(MfyCard(id = e.id, kind = e.kind, title = e.title, description = e.desc, thumbnail = mfyCoverURL(e.title, e.c),
                                       trackCount = e.n, generatedAt = now - 3600, nextRefresh = now + 7 * day), poolSlice(e.c * 5, e.n)))
        }
        fs.whatsNewSeenAt = now - 2 * day
        fs.settings = hashMapOf(SettingKey.streamQuality to "auto", SettingKey.cellularQuality to "auto", SettingKey.dataSaver to "false",
                                SettingKey.gapless to "true", SettingKey.canvas to "true", SettingKey.youtubeAccount to "",
                                SettingKey.downloadCellular to "false")
        // The onboarding flag outlives the mock (the real core persists every setting).
        UserDefaults.standard.string("mock." + SettingKey.importDone)?.let { fs.settings[SettingKey.importDone] = it }
        // Downloads: Late Night Drive starts out downloaded (devmock/downloads.ts).
        playlists.firstOrNull()?.let { p ->
            addDownloadLocked(DownloadCollection(id = p.meta.id, kind = "playlist", title = p.meta.name, thumbnail = p.meta.thumbnail), p.items, instant = true)
        }
        fs.folders = arrayListOf(Folder(id = "FOLDER:1", name = "Workout", parentId = null, position = 0, createdAt = now - 20 * day, updatedAt = now - 2 * day,
                                        items = listOf("LOCALPLAYLIST:5", "LOCALPLAYLIST:7")))
        for (p in playlists) if (p.meta.id in listOf("LOCALPLAYLIST:5", "LOCALPLAYLIST:7")) p.meta = p.meta.copy(folderId = "FOLDER:1")
    }

    // MARK: playback hooks (called from the main mock file)

    /// Resume point for the current row: 5 s before the saved position, none under 10 s or once played.
    fun resumePositionLocked(): Double {
        val s = nowSong ?: return 0.0
        if (s.isEpisode != true) return 0.0
        val p = fs.progress[s.videoId] ?: return 0.0
        if (!(p.positionSecs >= 10 && !p.played)) return 0.0
        return max(0.0, p.positionSecs - 5)
    }

    override fun skipReasonsLocked(): Map<String, String>? {
        val out = LinkedHashMap<String, String>()
        if (fs.smart.explicitFilter) for (s in items) if (s.explicit == true) out[s.videoId] = "explicit"
        if (fs.dlNetwork.offline) {
            val done = fs.dlTracks.filter { it.value.state == 2 }.keys
            for (s in items) if (!done.contains(s.videoId)) out[s.videoId] = "offline"
        }
        return out.ifEmpty { null }
    }

    /// Sleep "end of track": pause instead of advancing. Returns true when it fired.
    fun sleepAtTrackEnd(): Boolean {
        val fire = withLock {
            if (fs.sleep.mode?.kind != "endOfTrack") return@withLock false
            fs.sleep = SleepState.off; paused = true; position = 0.0
            true
        }
        if (fire) { emit("sleep-timer", SleepState.off); emit("playback-state", "paused") }
        return fire
    }

    fun featureTick(position: Double) {
        val p = position
        // Episode progress, saved every 5 s like the Rust tracker.
        val saved = withLock {
            val s = nowSong
            if (s == null || s.isEpisode != true || abs(p - fs.lastProgressSave) < 5) return@withLock null
            fs.lastProgressSave = p
            val d = duration
            val played = d - p <= 30 || p / d >= 0.95
            val pr = EpisodeProgress(positionSecs = p, durationSecs = d, fraction = if (played) 1.0 else p / d, played = played, updatedAt = nowSecs())
            fs.progress[s.videoId] = pr
            s.videoId to pr
        }
        if (saved != null) emit("podcasts:progress", ProgressPayload(id = saved.first, progress = saved.second))
        // Timed sleep.
        val stop = withLock {
            val end = fs.sleep.mode?.endsAt
            if (fs.sleep.mode?.kind != "at" || end == null || nowSecs() < end) return@withLock false
            fs.sleep = SleepState.off; paused = true
            true
        }
        if (stop) { emit("sleep-timer", SleepState.off); emit("playback-state", "paused") }
    }

    override suspend fun setSpeed(rate: Double) {
        val r = min(3.0, max(0.5, rate))
        withLock { fs.speed = r; fs.settings[SettingKey.speed] = r.toString() }
        emit("playback-params", mapOf("speed" to r))
    }

    override suspend fun setPlaybackParams(effects: PlaybackEffects) {
        val e = effects.copy(speed = min(2.0, max(0.5, effects.speed)))
        withLock { fs.speed = e.speed; fs.effects = e }
        emit("playback-params", e)
    }

    override suspend fun seekRelative(seconds: Double) {
        val p = withLock { position = max(0.0, min(position + seconds, duration)); position }
        emit("position", mapOf("position" to p))
    }

    // MARK: podcasts

    private fun decorate(e: PodcastEpisode): PodcastEpisode =
        e.copy(progress = fs.progress[e.id] ?: EpisodeProgress(positionSecs = 0.0, durationSecs = e.durationSecs ?: 0.0, fraction = 0.0, played = false, updatedAt = 0.0),
               saved = fs.savedEpisodes.contains(e.id))

    fun allEpisodesLocked(): List<PodcastEpisode> {
        val list = (fs.showPage?.episodes ?: emptyList()).toMutableList()
        for (e in fs.searchResults.episodes) if (!list.any { it.id == e.id }) list.add(e)
        fs.fullEpisode?.let { f -> if (!list.any { it.id == f.id }) list.add(f) }
        return list.map(::decorate)
    }

    override suspend fun podcastSearch(query: String): PodcastSearchResults {
        pause()
        return withLock {
            PodcastSearchResults(shows = fs.searchResults.shows.map { s -> s.copy(followed = fs.follows.any { it.id == s.id }) },
                                 episodes = fs.searchResults.episodes.map(::decorate))
        }
    }

    override suspend fun podcastShow(id: String, sort: EpisodeSort): PodcastShowPage {
        pause()
        return withLock {
            var p = fs.showPage ?: throw MockError.missing(id)
            if (id != p.show.id) {
                val other = fs.follows.firstOrNull { it.id == id } ?: fs.searchResults.shows.firstOrNull { it.id == id }
                if (other != null) {
                    // the fixture holds one show's episodes; other shows reuse them, retitled
                    p = p.copy(show = other, episodes = p.episodes.map { it.copy(showTitle = other.title, showId = other.id) })
                }
            }
            val episodes = p.episodes.map(::decorate)
            p.copy(show = p.show.copy(followed = fs.follows.any { it.id == p.show.id }),
                   episodes = if (sort == EpisodeSort.oldest) episodes.reversed() else episodes,
                   sort = sort, continuation = null)
        }
    }

    override suspend fun podcastEpisode(id: String): PodcastEpisode {
        pause()
        return withLock {
            val e = allEpisodesLocked().firstOrNull { it.id == id } ?: fs.fullEpisode?.let(::decorate) ?: throw MockError.missing(id)
            if (e.description == null || e.id == fs.fullEpisode?.id) e.copy(description = fs.fullEpisode?.description ?: e.description) else e
        }
    }

    /// stream: video-pods. The core's rule (`podcasts::video`) over the fixtures: a YouTube episode
    /// shows itself, an RSS one only a video enclosure; none offline or on Data Saver.
    override suspend fun podcastEpisodeVideo(id: String): EpisodeVideo? = withLock {
        if (fs.dlNetwork.offline || fs.settings[SettingKey.dataSaver] == "true") return@withLock null
        val auto = fs.settings[SettingKey.podcastAudioOnly] != "true"
        if (!id.startsWith("PODURL:")) return@withLock EpisodeVideo(videoId = id, url = null, auto = auto)
        val video = allEpisodesLocked().firstOrNull { it.id == id }?.isVideo == true
        if (video) EpisodeVideo(videoId = null, url = id.drop(7), auto = auto) else null
    }

    /// stream: chapters. Five chapters for every episode (the devmock's set), spread over the
    /// fixture's own length so snapshots don't depend on when the player learnt the duration.
    override suspend fun podcastChapters(id: String, durationSecs: Double?): PodcastChapters {
        val known = withLock { allEpisodesLocked().firstOrNull { it.id == id }?.durationSecs ?: fs.fullEpisode?.durationSecs }
        val d = if ((known ?: 0.0) > 0) known!! else 3600.0
        val at = listOf(0.0, 0.08, 0.31, 0.55, 0.8).map { (it * d).rounded() }
        val titles = listOf("Introduction", "How sleep works", "Light in the morning", "Caffeine timing", "Listener questions")
        // YouTube's automatic chapters (the fixture's episodes are YouTube videos); lengths in the
        // core's "2min" / "1hr 5min" wording.
        fun length(s: Double): String {
            val m = max(1, (s / 60).rounded().toInt())
            return if (m < 60) "${m}min" else if (m % 60 == 0) "${m / 60}hr" else "${m / 60}hr ${m % 60}min"
        }
        return PodcastChapters(source = "youtube", chapters = at.indices.map { i ->
            val end = if (i + 1 < at.size) at[i + 1] else d
            PodcastChapter(startSecs = at[i], endSecs = end, title = titles[i], startLabel = mockTimecode(at[i]), durationLabel = length(end - at[i]))
        }, autoGenerated = true)
    }

    override suspend fun podcastFollow(show: PodcastShow, follow: Boolean) {
        withLock {
            fs.follows.removeAll { it.id == show.id }
            if (follow) fs.follows.add(0, show.copy(followed = true))
        }
        emit("library-changed", mapOf("scope" to "podcasts"))
    }

    override suspend fun podcastFollows(): List<PodcastShow> = withLock { fs.follows.toList() }

    // stream: home-tiles-pods — the core's Podcasts chip (smart::podhome) from the podcast fixtures.
    override suspend fun podcastHome(): List<Shelf> = withLock {
        val eps = allEpisodesLocked()
        fun ep(e: PodcastEpisode): ShelfItem =
            ShelfItem(kind = "episode", id = e.id, title = e.title, subtitle = e.showTitle, thumbnail = e.thumbnail, explicit = false,
                      song = e.song, params = e.showId)
        fun show(s: PodcastShow): ShelfItem =
            ShelfItem(kind = "podcast", id = s.id, title = s.title, subtitle = s.author, thumbnail = s.thumbnail, explicit = false)
        val fresh = eps.filter { !it.progress.played }
        val started = eps.filter { it.progress.fraction > 0 && !it.progress.played }
        val tiles = started.map { ep(it).copy(progress = it.progress.fraction) }.toMutableList()
        for (e in fresh) if (!tiles.any { it.id == e.id }) tiles.add(ep(e).copy(newEpisode = true))
        val shows = fs.searchResults.shows.filter { s -> !fs.follows.any { it.title == s.title } }
        // The core's category tiles (smart/podhome.rs): the shared palette in order.
        val p = mockBrowseTilesPalette
        val cats = listOf(Triple("1303", "Comedy", p[0]), Triple("1489", "News", p[1]), Triple("1488", "True Crime", p[2]),
                          Triple("1324", "Society & Culture", p[3]), Triple("1545", "Sports", p[4]), Triple("1321", "Business", p[5]))
        val shelves = listOf(
            Shelf(id = "shortcuts", title = "", layout = Shelf.Layout.shortcuts, source = "local", items = tiles.take(8)),
            Shelf(id = "pod_new", title = "New episodes", layout = Shelf.Layout.cards, source = "local", items = fresh.take(12).map(::ep)),
            Shelf(id = "pod_for_you", title = "Episodes for you", layout = Shelf.Layout.cards, source = "apple", items = fs.searchResults.episodes.take(12).map(::ep)),
            Shelf(id = "pod_shows", title = "Your shows", layout = Shelf.Layout.cards, source = "local", items = fs.follows.map(::show)),
            Shelf(id = "pod_like", title = "Shows you might like", layout = Shelf.Layout.cards, source = "apple", items = shows.take(10).map(::show)),
            Shelf(id = "pod_because", title = "Because you listened to ${fs.follows.firstOrNull()?.title ?: "Huberman Lab"}", layout = Shelf.Layout.cards,
                  source = "apple", items = shows.drop(5).take(10).map(::show)),
            Shelf(id = "pod_top", title = "Top podcasts", layout = Shelf.Layout.cards, source = "apple", items = shows.reversed().map(::show)),
            Shelf(id = "pod_categories", title = "Podcast categories", layout = Shelf.Layout.moods, source = "apple",
                  items = cats.mapIndexed { i, c ->
                      ShelfItem(kind = "podcast_category", id = "podcat:${c.first}", title = c.second, thumbnail = if (shows.isEmpty()) null else shows[i % shows.size].thumbnail,
                                explicit = false, params = c.first, color = c.third)
                  }),
        )
        shelves.filter { it.items.isNotEmpty() }
    }
    override suspend fun podcastCategory(genre: String): List<ShelfItem> =
        withLock { fs.searchResults.shows.map { ShelfItem(kind = "podcast", id = it.id, title = it.title, subtitle = it.author, thumbnail = it.thumbnail, explicit = false) } }
    override suspend fun podcastSavedEpisodes(): List<PodcastEpisode> = withLock { allEpisodesLocked().filter { it.saved } }
    override suspend fun podcastNewEpisodes(limit: Int): List<PodcastEpisode> =
        withLock { allEpisodesLocked().filter { !it.progress.played }.take(limit) }
    override suspend fun podcastContinueListening(limit: Int): List<PodcastEpisode> =
        withLock { allEpisodesLocked().filter { it.progress.fraction > 0 && !it.progress.played }.take(limit) }

    override suspend fun podcastSaveEpisode(episode: PodcastEpisode, saved: Boolean) {
        withLock { if (saved) fs.savedEpisodes.add(episode.id) else fs.savedEpisodes.remove(episode.id) }
        emit("library-changed", mapOf("scope" to "episodes"))
    }

    override suspend fun podcastMarkPlayed(id: String, played: Boolean): EpisodeProgress {
        val p = withLock {
            val d = allEpisodesLocked().firstOrNull { it.id == id }?.durationSecs ?: 0.0
            val p = EpisodeProgress(positionSecs = if (played) d else 0.0, durationSecs = d, fraction = if (played) 1.0 else 0.0, played = played, updatedAt = nowSecs())
            fs.progress[id] = p
            p
        }
        emit("podcasts:progress", ProgressPayload(id = id, progress = p))
        return p
    }

    // MARK: audio

    override suspend fun audioSettings(): AudioSettings =
        withLock { AudioSettings(eq = fs.eq, normalize = fs.normalize, level = fs.level, crossfadeSecs = fs.crossfade, device = "auto", sleep = sleepNowLocked()) }

    private fun sleepNowLocked(): SleepState {
        val s = fs.sleep
        val end = s.mode?.endsAt ?: return s
        return s.copy(remaining = max(0.0, end - nowSecs()))
    }

    override suspend fun eqInfo(): EqInfo =
        EqInfo(bands = EQ.bands.map { EqBandInfo(kind = it.kind.rawValue, freq = it.freq, q = it.q) },
               presets = EQ.presets.map { EqPreset(name = it.first, gains = it.second) }, maxDb = EQ.maxDb)

    override suspend fun setEq(enabled: Boolean, gains: List<Double>, commit: Boolean): EqState = withLock {
        val g = gains.map { EQ.clamp(it) }
        fs.eq = EqState(enabled = enabled, gains = g, preset = EQ.presetName(g), preamp = EQ.autoPreamp(g))
        fs.eq
    }

    override suspend fun setEqPreset(name: String): EqState {
        val g = EQ.presets.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second ?: List(6) { 0.0 }
        return setEq(enabled = true, gains = g, commit = true)
    }

    override suspend fun setCrossfade(seconds: Int): Int = withLock { fs.crossfade = max(0, min(12, seconds)); fs.crossfade }
    override suspend fun setNormalize(on: Boolean) { withLock { fs.normalize = on } }
    override suspend fun setVolumeLevel(level: VolumeLevel) { withLock { fs.level = level } }

    override suspend fun setSleepTimer(minutes: Int?, endOfTrack: Boolean): SleepState {
        val s = withLock {
            if (endOfTrack) fs.sleep = SleepState(mode = SleepMode(kind = "endOfTrack", endsAt = null), remaining = null, fadeSecs = 8.0)
            else if (minutes != null) {
                val end = nowSecs() + (minutes * 60).toDouble()
                fs.sleep = SleepState(mode = SleepMode(kind = "at", endsAt = end), remaining = (minutes * 60).toDouble(), fadeSecs = 8.0)
            } else fs.sleep = SleepState.off
            fs.sleep
        }
        emit("sleep-timer", s)
        return s
    }

    override suspend fun cancelSleepTimer(): SleepState = setSleepTimer(minutes = null, endOfTrack = false)

    // MARK: smart

    override suspend fun smartSettings(): SmartSettings = withLock { fs.smart }

    override suspend fun smartSetSetting(key: String, value: String) {
        withLock {
            if (key == "shuffle_mode") fs.smart = fs.smart.copy(shuffleMode = value)
            if (key == "explicit_filter") fs.smart = fs.smart.copy(explicitFilter = value == "true")
        }
        emit("queue-changed", withLock { queuePayload() })
    }

    /// `mockLiveMixes 1`: before Made for you's first build, as the core is then: no stored mixes,
    /// and Home's "Made for you" shelf holds the live Your Mix tiles (`mockDailyMixShelf`).
    val mockLiveMixes: Boolean get() = UserDefaults.standard.bool("mockLiveMixes")

    override suspend fun madeForYou(): List<MfyCard> = if (mockLiveMixes) emptyList() else withLock { fs.mfy.map { it.card } }

    /// The core's live Your Mix tiles (home.rs: kind `daily_mix`, id `dailymix:<artist keys>`).
    fun mockDailyMixShelfLocked(): Shelf {
        val tiles = (0 until 3).map { i ->
            val songs = poolSlice(i * 7, 20)
            val artists = songs.map { it.artists }.distinct().take(3)
            ShelfItem(kind = "daily_mix", id = "dailymix:mock${i + 1}a,mock${i + 1}b", title = "Your Mix ${i + 1}",
                      subtitle = artists.joinToString(", ") + " and more",
                      thumbnail = songs.firstOrNull()?.thumbnail, explicit = false)
        }
        return Shelf(id = "made_for_you", title = "Made for you", layout = Shelf.Layout.cards, source = "local", items = tiles)
    }

    override suspend fun smartMix(id: String, size: Int?): List<SongItem> {
        pause()
        if (!id.startsWith("dailymix:")) throw MockError.missing(id)
        val n = id.drop("dailymix:mock".length).take(1).toIntOrNull() ?: 1
        return withLock { poolSlice((n - 1) * 7, min(max(size ?: 50, 10), 100) / 2).map(::withRating) }
    }

    fun mfyPageLocked(id: String): PlaylistPage? {
        val m = fs.mfy.firstOrNull { it.card.id == id } ?: return null
        return PlaylistPage(title = m.card.title, subtitle = "Made for you • ${m.tracks.size} songs", thumbnail = m.card.thumbnail,
                            description = m.card.description, cover = m.card.thumbnail, items = m.tracks.map(::withRating), owned = false, collaborative = false)
    }

    override suspend fun whatsNew(): WhatsNew {
        pause()
        return withLock {
            val albums = (get<NewReleasesFixture>("new_releases")?.sections ?: emptyList()).flatMap { it.items }.filter { it.kind == BrowseKind.album }
            val seen = fs.whatsNewSeenAt
            val music = albums.take(8).mapIndexed { i, al ->
                val firstSeen = if (i < 3) now - i.toDouble() * 20_000 else if (i < 6) now - (i + 2).toDouble() * 86_400 else 0.0
                val run = al.artistRuns?.firstOrNull { it.id != null }
                val sub = al.subtitle ?: ""
                val type = if (sub.contains("single", ignoreCase = true)) "Single" else if (sub.contains("EP")) "EP" else "Album"
                WhatsNewRelease(id = al.id, title = al.title, subtitle = al.subtitle, thumbnail = al.thumbnail,
                                artist = run?.text ?: sub.split(" • ").lastOrNull() ?: "", artistId = run?.id ?: "UCdaftpunk",
                                year = 2026, firstSeen = firstSeen, followed = true, ytNew = i < 3, position = i, releaseType = type,
                                isNew = firstSeen > seen)
            }
            val pods = allEpisodesLocked().take(6).map { WhatsNewEpisode(episode = it, isNew = (it.publishedAt ?: 0.0) > seen) }
            WhatsNew(music = music, podcasts = pods, seenAt = seen,
                     newCount = music.count { it.isNew } + pods.count { it.isNew })
        }
    }

    override suspend fun whatsNewMarkSeen() {
        withLock { fs.whatsNewSeenAt = now + 1 }
        emit("whats-new-changed", mapOf("newCount" to 0))
    }

    override suspend fun smartShuffleState(): SmartShuffleState = withLock { fs.smartShuffle }

    /// On: shuffle + a suggestion after every 3 songs (own playlists / Liked Songs only).
    override suspend fun smartShuffleSet(on: Boolean): SmartShuffleState {
        val s = withLock {
            val recSet = fs.smartShuffle.recIds.toSet()
            items = items.filterIndexed { i, e -> i <= current || !recSet.contains(e.videoId) }.toMutableList()
            if (!on) {
                shuffle = false
                fs.smartShuffle = SmartShuffleState.off
                return@withLock fs.smartShuffle
            }
            val src = sourceId ?: ""
            if (!(src.startsWith("LOCALPLAYLIST:") || src == likedPlaylistId)) throw MockError.missing("Smart Shuffle works in your own playlists")
            shuffle = true
            val have = items.map { it.videoId }.toSet()
            var recs = (get<List<SongItem>>("search_songs_daft_punk") ?: emptyList()).filter { !have.contains(it.videoId) }
            if (recs.size < 10) recs = poolSlice(7, 20).map { it.copy(videoId = it.videoId + "~rec") }
            val ids = ArrayList<String>()
            var at = current + 1; var run = 0; var r = 0
            while (at < items.size && r < recs.size) {
                run += 1; at += 1
                if (run == 3) { items.add(min(at, items.size), recs[r]); ids.add(recs[r].videoId); at += 1; r += 1; run = 0 }
            }
            fs.smartShuffle = SmartShuffleState(on = true, sourceId = src, recIds = ids)
            fs.smartShuffle
        }
        emit("queue-changed", withLock { queuePayload() })
        emit("smart-shuffle-changed", s)
        return s
    }

    // MARK: downloads

    private fun listFor(c: DownloadCollection): List<SongItem> {
        if (c.id == likedPlaylistId) return liked.map { it.song }
        playlists.firstOrNull { it.meta.id == c.id }?.let { return it.items }
        fs.mfy.firstOrNull { it.card.id == c.id }?.let { return it.tracks }
        if (c.kind == "album") index("album_index")[c.id]?.let { slug -> get<AlbumPage>("album_$slug")?.let { return it.items } }
        if (c.kind == "playlist") index("playlist_index")[c.id]?.let { slug -> get<PlaylistPage>("playlist_$slug")?.let { return it.items } }
        return emptyList()
    }

    fun addDownloadLocked(c: DownloadCollection, songs: List<SongItem>, instant: Boolean) {
        val ids = songs.map { it.videoId }.distinct()
        fs.dlCollections.removeAll { it.c.id == c.id }
        fs.dlCollections.add(MockDlCollection(c, nowSecs(), ids))
        for (s in songs) {
            if (fs.dlTracks[s.videoId] != null) continue
            val first = if (s.videoId.isEmpty()) 7 else s.videoId.codePointAt(0)
            val total = 3_000_000 + ((first.toLong() * 7919) % 4_000_000).toDouble()
            fs.dlTracks[s.videoId] = MockDlTrack(s, if (instant) 2 else 0, if (instant) total else 0.0, total)
        }
    }

    private fun statusLocked(): List<DownloadCollectionStatus> = fs.dlCollections.map { c ->
        val ts = c.members.mapNotNull { fs.dlTracks[it] }
        val done = ts.filter { it.state == 2 }
        DownloadCollectionStatus(id = c.c.id, kind = c.c.kind, title = c.c.title, subtitle = c.c.subtitle, thumbnail = c.c.thumbnail,
                                 total = ts.size, done = done.size, failed = 0, bytes = done.sumOf { it.total }, addedAt = c.addedAt)
    }

    fun offlineHomeLocked(shelves: List<Shelf>): List<Shelf> =
        mockOfflineShelves(shelves, downloads = statusLocked(), done = fs.dlTracks.filter { it.value.state == 2 }.keys.toSet())

    private fun snapshotLocked(): DownloadsSnapshot {
        val all = fs.dlTracks.values.toList()
        val done = all.filter { it.state == 2 }
        return DownloadsSnapshot(collections = statusLocked(), count = done.size, bytes = done.sumOf { it.total },
                                 queued = all.size - done.size, failed = 0, done = done.map { it.song.videoId },
                                 active = all.filter { it.state == 1 }.map { DownloadProgress(videoId = it.song.videoId, done = it.done, total = it.total) },
                                 network = fs.dlNetwork, dir = "Application Support/Downloads", quality = fs.dlQuality)
    }

    override suspend fun downloadsSnapshot(): DownloadsSnapshot = withLock { snapshotLocked() }

    override suspend fun downloadsAdd(collection: DownloadCollection, songs: List<SongItem>?) {
        val list = songs ?: listFor(collection)
        withLock {
            addDownloadLocked(collection, list, instant = false)
            // The core's rule: a downloaded episode is saved to Your Episodes.
            if (collection.kind == "episode") fs.savedEpisodes.add(collection.id)
        }
        emit("downloads:changed", mapOf("changed" to true))
        startDownloadTicker()
    }

    private fun pruneLocked() {
        val held = fs.dlCollections.flatMap { it.members }.toSet()
        fs.dlTracks.keys.retainAll(held)
    }

    override suspend fun downloadsRemove(id: String) {
        withLock { fs.dlCollections.removeAll { it.c.id == id }; pruneLocked() }
        emit("downloads:changed", mapOf("changed" to true))
    }

    override suspend fun downloadsRemoveAll() {
        withLock { fs.dlCollections = ArrayList(); fs.dlTracks = LinkedHashMap() }
        emit("downloads:changed", mapOf("changed" to true))
    }

    override suspend fun downloadsSetSettings(patch: DownloadSettingsPatch): DownloadsSnapshot {
        val s = withLock {
            var n = fs.dlNetwork
            patch.offlineMode?.let { n = n.copy(offlineMode = it) }
            patch.allowMetered?.let { n = n.copy(allowMetered = it); fs.settings[SettingKey.downloadCellular] = it.toString() }
            patch.quality?.let { fs.dlQuality = it }
            n = n.copy(offline = n.offlineMode || !n.online)
            n = n.copy(paused = n.offline || (n.metered && !n.allowMetered))
            fs.dlNetwork = n
            snapshotLocked()
        }
        emit("downloads:network", s.network)
        emit("queue-changed", withLock { queuePayload() })
        return s
    }

    /// The fake queue: 3 tracks at a time, ~1 MB/s each (devmock/downloads.ts).
    private fun startDownloadTicker() {
        withLock {
            if (fs.dlTimer != null) return@withLock
            val ref = WeakReference(this)
            fs.dlTimer = scope.launch {
                while (true) {
                    delay(330)
                    (ref.get() ?: break).downloadTick()
                }
            }
        }
    }

    private fun downloadTick() {
        val (live, finished, idle) = withLock {
            if (fs.dlNetwork.paused) return@withLock Triple(emptyList<DownloadProgress>(), 0, false)
            val running = fs.dlTracks.filter { it.value.state == 1 }.keys.toMutableList()
            for (id in fs.dlTracks.filter { it.value.state == 0 }.keys.sorted().take(max(0, 3 - running.size))) {
                fs.dlTracks[id]?.state = 1; running.add(id)
            }
            var finished = 0
            for (id in running) {
                val t = fs.dlTracks[id] ?: continue
                t.done = min(t.total, t.done + 330_000)
                if (t.done >= t.total) { t.state = 2; finished += 1 }
            }
            val live = fs.dlTracks.values.filter { it.state == 1 }.map { DownloadProgress(videoId = it.song.videoId, done = it.done, total = it.total) }
            Triple(live, finished, running.isEmpty())
        }
        if (live.isNotEmpty() || finished > 0) emit("downloads:progress", live)
        if (finished > 0) emit("downloads:changed", mapOf("changed" to true))
        if (idle) withLock { fs.dlTimer?.cancel(); fs.dlTimer = null }
    }

    // MARK: library extras

    override suspend fun setPinned(id: String, kind: String, pinned: Boolean) {
        withLock {
            pins.removeAll { it == id }
            if (pinned) pins.add(0, id)
            for (p in playlists) if (p.meta.id == id) p.meta = p.meta.copy(pinned = pinned)
        }
        emit("library-changed", mapOf("scope" to "pins"))
    }

    override suspend fun createFolder(name: String): Folder {
        val f = withLock {
            val t = nowSecs()
            val f = Folder(id = "FOLDER:${fs.folders.size + 1}", name = name, parentId = null, position = fs.folders.size, createdAt = t, updatedAt = t, items = emptyList())
            fs.folders.add(0, f)
            f
        }
        emit("library-changed", mapOf("scope" to "folders"))
        return f
    }

    override suspend fun setPrivateSession(on: Boolean) {
        withLock { fs.smart = fs.smart.copy(privateSession = on) }
        emit("library-changed", mapOf("scope" to "private"))
    }

    // MARK: settings

    override suspend fun getSettings(): Map<String, String> = withLock { fs.settings.toMap() }
    override suspend fun setSetting(key: String, value: String) {
        withLock { fs.settings[key] = value }
        if (key == SettingKey.importDone) UserDefaults.standard.set(value, "mock.$key")
    }

    /// The core's `library::import_offer`: an empty library and the offer never answered.
    override suspend fun importOffer(): Boolean = withLock {
        fs.settings[SettingKey.importDone] != "true" && liked.isEmpty() && playlists.isEmpty() && saved.isEmpty()
    }
    override suspend fun importOfferDone() = setSetting(key = SettingKey.importDone, value = "true")

    // MARK: import (canned answers in the shapes import2.md documents)

    override suspend fun importRead(link: String): ImportPreview {
        pause()
        val l = link.lowercase()
        if (!(l.contains("spotify.com") || l.startsWith("spotify:"))) throw MockError.missing("not a Spotify link")
        val p = withLock {
            val covers = poolSlice(3, 10).map { it.thumbnail }
            val names = listOf("Running 2026", "Chill Evenings", "Throwbacks", "Indie Finds", "Dinner Jazz", "Focus", "Summer '25", "Car Singalongs", "Rainy Days", "Party Starters")
            if (l.contains("/user/")) {
                val profile = SpotifyProfile(id = "you", name = "Alex", avatar = null,
                                             playlists = names.mapIndexed { i, n -> SpotifyProfile.P(id = "sp$i", name = n, cover = covers[i]) }, total = 23)
                return@withLock ImportPreview(lists = names.mapIndexed { i, n -> ImportListPreview(kind = "playlist", name = n, owner = "Alex", cover = covers[i], count = 0, skipped = 0, truncated = false, lazy = true) },
                                              profile = profile)
            }
            ImportPreview(lists = listOf(ImportListPreview(kind = "playlist", name = "Indie Finds", owner = "Alex", cover = covers[0], count = 42, skipped = 1, truncated = false)))
        }
        withLock { fs.importPreview = p }
        return p
    }

    override suspend fun importReadFile(url: String): ImportPreview {
        pause()
        val p = withLock {
            val covers = poolSlice(11, 6).map { it.thumbnail }
            val lists = listOf(ImportListPreview(kind = "liked", name = "Liked Songs", count = 812, skipped = 0, truncated = false)) +
                listOf("Running 2026", "Chill Evenings", "Throwbacks", "Indie Finds", "Dinner Jazz").mapIndexed { i, n ->
                    ImportListPreview(kind = "playlist", name = n, owner = "Alex", cover = covers[i], count = 20 + i * 9, skipped = 0, truncated = false)
                }
            val ext = url.substringAfterLast('/').substringAfterLast('.', "").lowercase()
            ImportPreview(lists = lists, albums = 64, artists = 31,
                          history = if (ext == "csv") null else ImportHistorySummary(plays = 18_402, songs = 3_211, from = now - 365 * 86_400, to = now - 86_400))
        }
        withLock { fs.importPreview = p }
        return p
    }

    override suspend fun importStart(lists: List<Int>): ImportSnapshot {
        val snap = withLock {
            val picked = lists.mapNotNull { fs.importPreview?.lists?.getOrNull(it) }
            val total = max(1, picked.sumOf { max(it.count, 25) })
            val s = ImportSnapshot(phase = "matching", total = total, done = 0, matched = 0, check = 0, missing = 0,
                                   lists = picked.map { ImportSnapshot.L(kind = it.kind, name = it.name, count = it.count, cover = it.cover) },
                                   recent = emptyList(), step = listOf(0, picked.size), message = null, results = emptyList())
            fs.importSnap = s
            s
        }
        // Simulated matching: ~3 s to done.
        val ref = WeakReference(this)
        val step = importStepMs
        scope.launch {
            for (i in 1..12) {
                delay(step)
                val self = ref.get() ?: return@launch
                val s = self.withLock {
                    val s0 = self.fs.importSnap ?: return@withLock null
                    val done = s0.total * i / 12
                    val matched = (done.toDouble() * 0.94).toInt(); val check = (done.toDouble() * 0.04).toInt()
                    var recent = s0.recent
                    self.poolSlice(i * 3, 1).firstOrNull()?.let { song ->
                        recent = listOf(ImportSnapshot.R(title = song.title, artists = song.artists, tier = "matched", thumbnail = song.thumbnail)) + recent
                    }
                    var s = s0.copy(done = done, matched = matched, check = check, missing = done - matched - check, recent = recent.take(4))
                    // Matched: the review step waits for `importCreate` (stream ios-import-review).
                    if (i == 12) s = self.mockReview(s)
                    self.fs.importSnap = s
                    s
                }
                if (s != null) self.emit("import-progress", s)
            }
        }
        return snap
    }

    override suspend fun importStatus(): ImportSnapshot? = withLock { fs.importSnap }

    // MARK: entity pages (stream magic-ib)

    /// Ten songs from the pool that aren't in the playlist; each Refresh moves to the next ten
    /// (the core's seed voting moves to the next seeds the same way).
    override suspend fun playlistRecommendations(playlistId: String, n: Int, refresh: Int): List<Recommendation> {
        pause()
        return withLock {
            val inList = (playlists.firstOrNull { it.meta.id == playlistId }?.items ?: emptyList()).map { it.videoId }.toSet()
            val candidates = pool.filter { !inList.contains(it.videoId) }
            if (candidates.isEmpty()) return@withLock emptyList()
            val start = (refresh * n + 7) % candidates.size
            // Like the core: an empty playlist is seeded from your listening.
            val basis = if (inList.isEmpty()) "listening" else "playlist"
            (0 until min(n, candidates.size)).map { i ->
                val s = candidates[(start + i) % candidates.size]
                Recommendation(song = withRating(s), votes = 3 - i % 3, because = emptyList(), basis = basis)
            }
        }
    }

    override suspend fun getPlaylist(id: String, sort: String?, desc: Boolean): PlaylistPage {
        val page = getPlaylist(id)
        return if (sort == "newest") page.copy(items = page.items.reversed()) else page
    }

    /// Like the core: a playlist on this phone has no YouTube order to write.
    override suspend fun setPlaylistSort(playlistId: String, sort: String) {
        if (playlistId.startsWith("LOCALPLAYLIST:") || playlistId == likedPlaylistId) throw MockError.missing(playlistId)
        withLock { fs.settings["ytsort.$playlistId"] = sort }
    }

    override suspend fun artistDiscography(id: String): Discography = Discography.of(getArtist(id))

    override suspend fun smartHomeLocal(): List<Shelf> = smartHome().filter { it.source == "local" }

    /// 50 pool songs starting from the seed (the core's radio + finishing pass, in miniature).
    override suspend fun radioTracks(kind: String, id: String, name: String?): RadioPage {
        pause()
        return withLock {
            val start = pool.indexOfFirst { it.videoId == id }.takeIf { it >= 0 } ?: Math.floorMod(id.hashCode(), max(pool.size, 1))
            val items = poolSlice(start, 50)
            val artists = items.map { it.artists }.distinct().take(3)
            RadioPage(title = "${name ?: items.firstOrNull()?.title ?: "Song"} Radio", playlistId = "RDAMVM$id",
                      seed = if (kind == "song") items.firstOrNull() else null, thumbnail = items.firstOrNull()?.thumbnail,
                      description = if (artists.isEmpty()) null else "With " + artists.joinToString(", "), items = items)
        }
    }
    override suspend fun playSingleAt(song: SongItem, from: String?, start: Double?) =
        playPlaylist(items = listOf(song), start = 0, context = PlayContext(kind = PlayContext.Kind.song, id = null, title = from ?: song.title), shuffle = false,
                     startSecs = start)
    override suspend fun songCredits(song: SongItem): SongCredits {
        val names = song.artists.split(", ")
        val first = names.firstOrNull() ?: song.artists
        // `people` is what the core derives from the sections (`credits::credit_people`).
        return SongCredits(sections = listOf(
            SongCredits.Section(title = "Performed by", people = names.map { SongCredits.Person(name = it, artistId = song.artistId) }),
            SongCredits.Section(title = "Written by", people = listOf(SongCredits.Person(name = first, artistId = null))),
        ), source = "Mock Records",
           people = names.mapIndexed { i, n -> SongCredits.Row(name = n, artistId = song.artistId, roles = if (i == 0) listOf("Main Artist", "Writer") else listOf("Main Artist")) })
    }
    override suspend fun tasteSetExcluded(id: String, kind: String, title: String?, videoIds: List<String>, excluded: Boolean) {
        withLock {
            val ids = (fs.settings["taste_excluded"] ?: "").split(",").filter { it.isNotEmpty() }.toMutableSet()
            if (excluded) ids.add(id) else ids.remove(id)
            fs.settings["taste_excluded"] = ids.sorted().joinToString(",")
        }
    }
    override suspend fun tasteExcluded(): List<String> =
        withLock { (fs.settings["taste_excluded"] ?: "").split(",").filter { it.isNotEmpty() } }

    override suspend fun playableFlags(items: List<SongItem>): Map<String, Boolean> = withLock {
        val out = LinkedHashMap<String, Boolean>()
        for (s in items) if (!out.containsKey(s.videoId)) out[s.videoId] = !(mockHidden.contains(s.videoId) || (fs.smart.explicitFilter && s.explicit == true))
        out
    }

    // MARK: SYNC-GAPS bridge (stream magic-ib, I-B2)

    override suspend fun restoreQueued(items: List<SongItem>): Int {
        val rows = items
        withLock {
            val at = min(this.items.size, current + 1)
            this.items.addAll(at, rows.map { it.copy(queued = true) })
        }
        emit("queue-changed", withLock { queuePayload() })
        return rows.size
    }

    /// Chips with at least 5 liked tracks, most tracks first (the core's rule), at most 8.
    override suspend fun smartTagsLiked(): LikedChips = withLock {
        val kinds = HashMap<String, SmartChip.Kind>()
        val ids = LinkedHashMap<String, MutableList<String>>()
        for (l in liked) {
            for ((t, k) in mockTagsFor(l.song.artists)) { kinds[t] = k; ids.getOrPut(t) { ArrayList() }.add(l.song.videoId) }
        }
        val chips = ArrayList<SmartChip>()
        for ((label, v) in ids) if (v.size >= 5) chips.add(SmartChip(label = label, kind = kinds[label] ?: SmartChip.Kind.genre, videoIds = v))
        chips.sortWith { a, b -> if (a.videoIds.size == b.videoIds.size) a.label.compareTo(b.label) else b.videoIds.size.compareTo(a.videoIds.size) }
        LikedChips(chips = chips.take(8), done = liked.size, total = liked.size)
    }

    override suspend fun enhanceState(playlistId: String): EnhanceState =
        withLock { fs.enhance[playlistId] ?: EnhanceState(playlistId = playlistId, on = false, recs = emptyList(), at = 0) }
    /// One suggestion per two songs (the core's ratio), from songs not in the playlist.
    override suspend fun enhanceSet(playlistId: String, on: Boolean, len: Int): EnhanceState {
        val e = withLock {
            val have = (playlists.firstOrNull { it.meta.id == playlistId }?.items ?: emptyList()).map { it.videoId }.toSet()
            val recs = if (on) pool.filter { !have.contains(it.videoId) }.take(max(1, len / 2)) else emptyList()
            val e = EnhanceState(playlistId = playlistId, on = on, recs = recs, at = nowSecs().toLong())
            fs.enhance[playlistId] = e
            e
        }
        emit("enhance-changed", e)
        return e
    }
    override suspend fun enhanceRemove(playlistId: String, videoId: String): EnhanceState = enhanceDrop(playlistId, videoId)
    override suspend fun enhanceKeep(playlistId: String, videoId: String): EnhanceState = enhanceDrop(playlistId, videoId)
    private fun enhanceDrop(playlistId: String, videoId: String): EnhanceState {
        val e = withLock {
            val e0 = fs.enhance[playlistId] ?: EnhanceState(playlistId = playlistId, on = false, recs = emptyList(), at = 0)
            val e = e0.copy(recs = e0.recs.filter { it.videoId != videoId })
            fs.enhance[playlistId] = e
            e
        }
        emit("enhance-changed", e)
        return e
    }

    override suspend fun deletedPlaylists(): List<DeletedPlaylist> = withLock {
        val t = now.toLong()
        mockTrash.values.map { p ->
            DeletedPlaylist(id = p.meta.id, name = p.meta.name, count = p.items.size, thumbnail = p.meta.thumbnail,
                            deletedAt = t, purgeAt = t + 30 * 86_400)
        }.sortedBy { it.name }
    }

    override suspend fun recentTracks(limit: Int?): List<RecentTrack> = withLock {
        if (fs.historyCleared) return@withLock emptyList()
        // Anchored to today's local noon, not "now", so the Today / Yesterday grouping (and its
        // snapshot) doesn't depend on the time of day the tests run.
        val noon = startOfDay(now).timeInMillis / 1000 + 12 * 3_600
        liked.take(limit ?: 50).mapIndexed { i, l ->
            RecentTrack(song = l.song, playedAt = noon - i.toLong() * 60, plays = 1 + i % 4) // minutes apart from noon: one "Today" group at any hour
        }
    }

    /// The contexts you played from: the mock's recents, newest first.
    override suspend fun recentPlayContexts(limit: Int?): List<RecentPlayContext> = withLock {
        if (fs.historyCleared) return@withLock emptyList()
        recents.take(limit ?: 50).mapNotNull { r ->
            val c = r.card ?: return@mapNotNull null
            val liked = c.id == likedPlaylistId
            RecentPlayContext(kind = if (liked) "liked" else c.kind.rawValue, id = c.id, title = if (liked) "Liked Songs" else c.title,
                              subtitle = c.subtitle, thumbnail = c.thumbnail, params = null, plays = 1, playedAt = r.playedAt.toLong())
        }
    }

    override suspend fun listeningStats(since: Long): ListeningStats {
        val recent = recentTracks(limit = 50)
        val artists = topArtists(limit = 8)
        if (recent.isEmpty()) {
            return ListeningStats(secs = 0, prevSecs = null, plays = 0, songs = 0, newSongs = 0, artists = 0, days = emptyList(),
                                  hours = List(168) { 0 }, topSongs = emptyList(), topArtists = emptyList(), topAlbums = emptyList(), firstAt = null, streak = 0)
        }
        // A deterministic history counted back from today (90 days of it): a steady pattern, so
        // the charts have something to draw and the snapshots stay stable.
        val today = startOfDay(now)
        fun dayBack(back: Int): Date = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, -back) }.time
        val first = dayBack(89)
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val days = ArrayList<CorePair<String, Int>>()
        for (back in 89 downTo 0) {
            val d = dayBack(back)
            if (d.time / 1000 < since - 86_400) continue
            val secs = if (back % 9 == 4) 0 else 900 + (back * 37 % 11) * 420
            if (secs > 0) days.add(CorePair(fmt.format(d), secs))
        }
        val secs = days.sumOf { it.second }
        val hours = (0 until 168).map { i ->
            val d = i / 24; val h = i % 24
            val base = if (h in 18..23) 900 else if (h in 7..9) 500 else if (h in 12..16) 300 else if (h < 2) 200 else 0
            base + (if (d == 5) base / 2 else 0)
        }
        val albums = LinkedHashMap<String, ListeningStats.TopAlbum>()
        for (r in recent) {
            val id = r.song.albumId ?: continue
            val title = r.song.album ?: continue
            val a = albums[id] ?: ListeningStats.TopAlbum(id = id, title = title, artist = r.song.artists, thumbnail = r.song.thumbnail, plays = 0, secs = 0)
            albums[id] = a.copy(plays = a.plays + r.plays, secs = a.secs + r.plays * r.song.seconds.toInt())
        }
        val plays = recent.sumOf { it.plays } * 4
        // The followed shows, as the core tallies episodes into shows.
        val pods = withLock { fs.follows.toList() }.take(3).mapIndexed { i, s ->
            ListeningStats.TopPodcast(id = s.id, name = s.title, thumbnail = s.thumbnail, plays = 6 - i * 2, secs = 14_400 - i * 4_800)
        }
        val podSecs = pods.sumOf { it.secs }
        return ListeningStats(secs = secs, podcastSecs = podSecs, episodes = pods.sumOf { it.plays }, prevSecs = if (since > 0) secs * 4 / 5 else null,
                              plays = plays, songs = recent.size, newSongs = recent.size / 3,
                              artists = recent.map { it.song.artists }.toSet().size, days = days, hours = hours,
                              topSongs = recent.sortedByDescending { it.plays }.take(10).map { ListeningStats.TopSong(song = it.song, plays = it.plays * 4, secs = it.song.seconds.toInt() * it.plays * 4) },
                              topArtists = artists,
                              topAlbums = albums.values.sortedWith { a, b -> if (a.secs == b.secs) a.id.compareTo(b.id) else b.secs.compareTo(a.secs) }.take(6),
                              topPodcasts = pods, firstAt = first.time / 1000, streak = 3, bestStreak = 12)
    }

    override suspend fun topArtists(limit: Int): List<TopArtist> {
        val recent = recentTracks(limit = 50)
        val plays = LinkedHashMap<String, Int>()
        for (r in recent) plays[r.song.artists] = (plays[r.song.artists] ?: 0) + r.plays
        return plays.entries.sortedWith { a, b -> if (a.value == b.value) a.key.compareTo(b.key) else b.value.compareTo(a.value) }.take(limit)
            .map { TopArtist(name = it.key, id = null, thumbnail = null, plays = it.value, secs = it.value * 200) }
    }

    override suspend fun clearListeningHistory() { withLock { fs.historyCleared = true } }

    override suspend fun blockedArtists(): List<BlockedArtist> = withLock { fs.blocked.toList() }
    override suspend fun blockArtist(id: String?, name: String): List<BlockedArtist> = withLock {
        val b = BlockedArtist(id = id, name = name.trim(' ', '\t'))
        if (!fs.blocked.any { it.key == b.key }) fs.blocked.add(b)
        fs.blocked.toList()
    }
    override suspend fun unblockArtist(key: String): List<BlockedArtist> = withLock { fs.blocked.removeAll { it.key == key }; fs.blocked.toList() }

    override suspend fun renameFolder(id: String, name: String) {
        withLock { for (i in fs.folders.indices) if (fs.folders[i].id == id) fs.folders[i] = fs.folders[i].copy(name = name) }
        emit("library-changed", mapOf("scope" to "folders"))
    }
    override suspend fun deleteFolder(id: String): FolderSnapshot {
        val snap = withLock {
            val i = fs.folders.indexOfFirst { it.id == id }
            if (i < 0) throw MockError.missing(id)
            val f = fs.folders.removeAt(i)
            val members = playlists.filter { it.meta.folderId == id }
            for (p in members) p.meta = p.meta.copy(folderId = null)
            FolderSnapshot(folder = f, childFolders = emptyList(), items = members.mapIndexed { n, p -> CorePair(p.meta.id, n) })
        }
        emit("library-changed", mapOf("scope" to "folders"))
        return snap
    }
    override suspend fun restoreFolder(snapshot: FolderSnapshot): Folder {
        withLock {
            fs.folders.add(snapshot.folder)
            val ids = snapshot.items.map { it.first }.toSet()
            for (p in playlists) if (ids.contains(p.meta.id)) p.meta = p.meta.copy(folderId = snapshot.folder.id)
        }
        emit("library-changed", mapOf("scope" to "folders"))
        return snapshot.folder
    }

    override suspend fun setPlaylistCover(playlistId: String, path: String?): PlaylistCoverResult {
        val url = path?.let { File(it).toURI().toString().replaceFirst(Regex("^file:/(?!/)"), "file:///") }
        val thumb = withLock {
            val p = playlists.firstOrNull { it.meta.id == playlistId } ?: return@withLock null
            p.meta = p.meta.copy(thumbnail = url ?: p.items.firstOrNull()?.thumbnail)
            p.items.firstOrNull()?.thumbnail
        }
        emit("library-changed", mapOf("scope" to "playlists"))
        return PlaylistCoverResult(cover = url, thumbnail = thumb)
    }

    /// The fixtures are one page each: there is never a next one.
    override suspend fun playlistMore(token: String): PlaylistMore = PlaylistMore(items = emptyList(), continuation = null)
    override suspend fun playlistContinuation(id: String): String? = null
}
