// Debug builds only: the design primitives and components over the mock core, one page per
// `-e page <name>` so each can be screenshotted and held against the iOS snapshots
// (ios/Encore/EncoreTests/__Snapshots__). See android/PORTING.md.
//
//   adb shell am start -n app.spotlessmusic.android/app.spotless.gallery.GalleryActivity -e page components
//   pages: components | track-sheet | collection-sheet | create-sheet | sort-sheet | large-sheet |
//          alert | dialog | menu | nav | icons
package app.spotless.gallery

import android.graphics.Color as PlatformColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.spotless.app.AppModel
import app.spotless.app.ProvideApp
import app.spotless.app.SheetSubject
import app.spotless.components.ActionSheet
import app.spotless.components.Avatar
import app.spotless.components.Chip
import app.spotless.components.DownloadGlyph
import app.spotless.components.EqualizerGlyph
import app.spotless.components.ExplicitBadge
import app.spotless.components.FittedActionSheet
import app.spotless.components.Icon
import app.spotless.components.LibraryGlyph
import app.spotless.components.LikedCover
import app.spotless.components.Marquee
import app.spotless.components.MediaCard
import app.spotless.components.PlayCircleButton
import app.spotless.components.ProgressRing
import app.spotless.components.SectionTitle
import app.spotless.components.ShareSheet
import app.spotless.components.TrackRow
import app.spotless.app.DownloadState
import app.spotless.core.BrowseItem
import app.spotless.core.BrowseKind
import app.spotless.core.FixtureSource
import app.spotless.core.MockCoreClient
import app.spotless.core.PlayContext
import app.spotless.core.SongItem
import app.spotless.core.likedPlaylistId
import app.spotless.design.Alert
import app.spotless.design.ArtImage
import app.spotless.design.ArtworkCache
import app.spotless.design.ButtonRole
import app.spotless.design.ConfirmationDialog
import app.spotless.design.Detent
import app.spotless.design.DialogButton
import app.spotless.design.LazyVStack
import app.spotless.design.LocalDismiss
import app.spotless.design.LocalOverlayBackdrop
import app.spotless.design.Material
import app.spotless.design.Menu
import app.spotless.design.NavigationStack
import app.spotless.design.Palette
import app.spotless.design.PhosphorIcons
import app.spotless.design.PhosphorGlyph
import app.spotless.design.PresentationBackground
import app.spotless.design.PresentationCornerRadius
import app.spotless.design.PresentationDetents
import app.spotless.design.PresentationDragIndicator
import app.spotless.design.ProgressView
import app.spotless.design.Radius
import app.spotless.design.SFSymbol
import app.spotless.design.ScrollView
import app.spotless.design.Sheet
import app.spotless.design.Space
import app.spotless.design.SpotlessTheme
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.design.material
import app.spotless.design.rememberBackdrop
import app.spotless.design.backdropSource
import androidx.compose.ui.draw.blur
import app.spotless.design.onTapGesture

class GalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(PlatformColor.TRANSPARENT), SystemBarStyle.dark(PlatformColor.TRANSPARENT))
        super.onCreate(savedInstanceState)
        // Deterministic covers and titles at rest, as in the iOS snapshot tests.
        ArtworkCache.stubbed = intent.getStringExtra("art") != "live"
        Marquee.atRest = true
        ShareSheet.attach(this)
        val page = intent.getStringExtra("page") ?: "components"
        val app = AppModel(MockCoreClient(FixtureSource.assets(this)))
        setContent {
            SpotlessTheme {
                ProvideApp(app) {
                    var songs by remember { mutableStateOf(emptyList<SongItem>()) }
                    LaunchedEffect(Unit) {
                        app.start()
                        songs = (app.core as MockCoreClient).pool.take(40)
                        // The first song is liked, the second playing: the row states the snapshots show.
                        songs.getOrNull(1)?.let { if (!app.library.isLiked(it.videoId)) app.toggleLike(it) }
                        app.toast = null
                    }
                    Box(Modifier.fillMaxSize().background(Palette.base)) {
                        if (songs.isNotEmpty()) Page(page, app, songs)
                    }
                }
            }
        }
    }
}

/** The glass the Shell puts behind sheets (RootView.swift `SheetGlass`). */
@Composable
private fun SheetGlass() {
    Box(Modifier.fillMaxSize().material(LocalOverlayBackdrop.current, Material.ultraThin).background(Color(0xFF1C1C1C).copy(alpha = 0.78f)))
}

@Composable
private fun GlassSheet(isPresented: Boolean, onDismiss: () -> Unit, vararg detents: Detent, content: @Composable () -> Unit) {
    Sheet(isPresented, onDismiss) {
        if (detents.isNotEmpty()) PresentationDetents(*detents)
        PresentationDragIndicator(true)
        PresentationBackground { SheetGlass() }
        PresentationCornerRadius(Radius.glassSheet)
        content()
    }
}

@Composable
private fun SongList(app: AppModel, songs: List<SongItem>, header: String = "Late Night Drive") {
    val ctx = PlayContext(kind = PlayContext.Kind.playlist, id = "LOCALPLAYLIST:1", title = header)
    LazyVStack(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(bottom = 120.dp)) {
        item { Text(header, Modifier.padding(horizontal = Space.gutter, vertical = Space.l), font = Typo.largeTitle) }
        items(songs, key = { it.videoId }) { s -> TrackRow(song = s, context = ctx, onTap = { app.sheet = SheetSubject.Track(s, ctx) }) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Page(page: String, app: AppModel, songs: List<SongItem>) {
    when (page) {
        "components" -> Components(app, songs)
        "track-sheet", "collection-sheet", "create-sheet", "sort-sheet", "large-sheet" -> {
            SongList(app, songs)
            LaunchedEffect(page) {
                app.sheet = when (page) {
                    "track-sheet" -> SheetSubject.Track(songs[1], PlayContext(kind = PlayContext.Kind.playlist, id = "VLPLx", title = "Late Night Drive"))
                    "collection-sheet" -> SheetSubject.Collection(BrowseItem(kind = BrowseKind.playlist, id = "LOCALPLAYLIST:1", title = "Late Night Drive", subtitle = "Playlist • Alex"))
                    "create-sheet" -> SheetSubject.Create
                    "sort-sheet" -> SheetSubject.Sort
                    else -> SheetSubject.NewPlaylist
                }
            }
            val s = app.sheet
            Sheet(item = s, onDismiss = { app.sheet = null }) { subject ->
                PresentationDragIndicator(true)
                PresentationBackground { SheetGlass() }
                PresentationCornerRadius(Radius.glassSheet)
                when (subject) {
                    SheetSubject.Create, SheetSubject.Sort -> FittedActionSheet(subject)
                    SheetSubject.NewPlaylist -> {
                        PresentationDetents(Detent.large)
                        val dismiss = LocalDismiss.current
                        Column(Modifier.fillMaxSize().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.l)) {
                            Text("Give your playlist a name", font = Typo.pageTitle)
                            Text("A .large sheet: edge-attached, drag down to dismiss.", font = Typo.rowSubtitle, color = Palette.subdued)
                            Chip("Close") { dismiss() }
                        }
                    }
                    else -> { PresentationDetents(Detent.medium, Detent.large); ActionSheet(subject) }
                }
            }
        }
        "material" -> {
            // A material strip over the list (a sibling above the backdrop source), and a plain blur for reference.
            val backdrop = rememberBackdrop()
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().backdropSource(backdrop)) { SongList(app, songs) }
                Box(Modifier.align(Alignment.Center).fillMaxWidth().height(160.dp).material(backdrop, Material.ultraThin))
                Text("blur(6)", Modifier.align(Alignment.BottomCenter).padding(bottom = 60.dp).blur(6.dp), font = Typo.largeTitle)
            }
        }
        "alert" -> {
            SongList(app, songs)
            var open by remember { mutableStateOf(true) }
            Alert("Remove from Downloads?", open, { open = false }, message = "You won't be able to play this offline.",
                buttons = listOf(DialogButton("Cancel", ButtonRole.cancel), DialogButton("Remove", ButtonRole.destructive)))
        }
        "dialog" -> {
            SongList(app, songs)
            var open by remember { mutableStateOf(true) }
            ConfirmationDialog("Sign out of YouTube?", open, { open = false }, titleVisible = true,
                buttons = listOf(DialogButton("Sign out", ButtonRole.destructive), DialogButton("Cancel", ButtonRole.cancel)))
        }
        "menu" -> Column(Modifier.fillMaxSize().statusBarsPadding().padding(Space.gutter), verticalArrangement = Arrangement.spacedBy(Space.xl)) {
            Menu(content = {
                Button("Show lyrics earlier", systemImage = "minus") {}
                Button("Show lyrics later", systemImage = "plus") {}
                Button("Reset timing", systemImage = "arrow.counterclockwise") {}
                Divider()
                Menu("Lyrics source", systemImage = "music.mic") {
                    Button("LRCLIB", checked = true) {}
                    Button("YouTube Music") {}
                }
                Button("Delete", icon = "trash", role = ButtonRole.destructive) {}
            }) { Row(verticalAlignment = Alignment.CenterVertically) { Icon("dots-three", size = 28.dp); Text("  Menu (tap)", font = Typo.rowTitle) } }
            SongListStatic(songs)
        }
        "nav" -> {
            var path by remember { mutableStateOf(listOf<Int>()) }
            NavigationStack(path, onPop = { path = path.dropLast(1) }, root = {
                Column(Modifier.fillMaxSize().statusBarsPadding().padding(Space.gutter), verticalArrangement = Arrangement.spacedBy(Space.l)) {
                    Text("Root", font = Typo.largeTitle)
                    Chip("Push a page") { path = path + 1 }
                    SongListStatic(songs)
                }
            }) { n ->
                val dismiss = LocalDismiss.current
                Column(Modifier.fillMaxSize().background(Color(0xFF20302A)).statusBarsPadding().padding(Space.gutter), verticalArrangement = Arrangement.spacedBy(Space.l)) {
                    Icon("caret-left", Modifier.onTapGesture { dismiss() }, size = 28.dp)
                    Text("Page $n (depth ${path.size})", font = Typo.largeTitle)
                    Text("Swipe from the left edge, or use Back.", font = Typo.rowSubtitle, color = Palette.subdued)
                    Chip("Push another") { path = path + (n + 1) }
                    Chip("Pop to root") { path = emptyList() }
                }
            }
        }
        "icons" -> ScrollView(Modifier.fillMaxSize().statusBarsPadding()) {
            Column(Modifier.padding(Space.gutter), verticalArrangement = Arrangement.spacedBy(Space.l)) {
                Text("Phosphor (${PhosphorIcons.size})", font = Typo.sectionTitle)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (name in PhosphorIcons.keys.sorted()) PhosphorGlyph(name, 24.dp)
                }
                Text("SF Symbols", font = Typo.sectionTitle)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    for (n in listOf("arrow.down", "checkmark", "plus", "minus", "arrow.counterclockwise", "music.mic", "timer", "wifi.slash", "link", "laptopcomputer.and.iphone", "bookmark.fill")) {
                        SFSymbol(n, size = 20.dp)
                    }
                }
                Spacer(Modifier.height(100.dp))
            }
        }
        else -> Components(app, songs)
    }
}

@Composable
private fun SongListStatic(songs: List<SongItem>) {
    Column { for (s in songs.take(6)) TrackRow(song = s, onTap = {}) }
}

@Composable
private fun Components(app: AppModel, songs: List<SongItem>) {
    ScrollView(Modifier.fillMaxSize().statusBarsPadding()) {
        Column(Modifier.fillMaxWidth().padding(vertical = Space.l), verticalArrangement = Arrangement.spacedBy(Space.l)) {
            Row(Modifier.padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                Avatar()
                Text("Your Library", Modifier.weight(1f), font = Typo.largeTitle)
                Icon("magnifying-glass", size = 26.dp)
                Icon("plus", size = 26.dp)
            }
            Row(Modifier.padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                Chip("Playlists"); Chip("Podcasts", selected = true); Chip("Audiobooks"); Chip("Albums")
            }
            SectionTitle("Jump back in", showAll = true)
            Row(Modifier.padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.l)) {
                MediaCard(title = songs[0].album ?: songs[0].title, subtitle = "Album • ${songs[0].artists}", thumbnail = songs[0].thumbnail, size = 110.dp)
                MediaCard(title = songs[3].artists, subtitle = "Artist", thumbnail = songs[3].thumbnail, circle = true, size = 110.dp)
                MediaCard(title = "Liked Songs", subtitle = "Playlist", liked = true, size = 110.dp)
            }
            Column {
                TrackRow(song = songs[0], onTap = {})
                TrackRow(song = songs[1], onTap = {})
                TrackRow(song = songs[2].copy(explicit = true), index = 3, showArt = false, onTap = {})
                TrackRow(song = songs[4].copy(unavailable = true), onTap = {})
            }
            Row(Modifier.padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.CenterVertically) {
                PlayCircleButton(playing = false) {}
                PlayCircleButton(playing = true) {}
                PlayCircleButton(playing = false, loading = true) {}
                DownloadGlyph(DownloadState.None); DownloadGlyph(DownloadState.Downloading(0.4)); DownloadGlyph(DownloadState.Done); DownloadGlyph(DownloadState.Failed(2))
                ExplicitBadge(); EqualizerGlyph(animating = false); LibraryGlyph(); LibraryGlyph(filled = true)
                ProgressView()
            }
            Row(Modifier.padding(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.CenterVertically) {
                ArtImage(url = "mfy:Daily Mix 1#0", modifier = Modifier.size(96.dp))
                ArtImage(url = "mfy:On Repeat#3", modifier = Modifier.size(96.dp))
                ArtImage(url = null, modifier = Modifier.size(64.dp))
                LikedCover(size = 64.dp)
            }
            Box(Modifier.padding(horizontal = Space.gutter).width(220.dp)) {
                Marquee("A very long song title that does not fit in its box at all", font = Typo.miniTitle)
            }
        }
    }
}
