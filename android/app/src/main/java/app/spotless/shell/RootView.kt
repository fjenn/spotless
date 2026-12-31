// The app shell: one NavigationStack per tab (all kept alive), the bottom chrome (fade, mini player,
// custom tab bar), toasts, bottom-sheet menus, and the Now Playing cover above everything.
package app.spotless.shell

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import app.spotless.BuildConfig
import app.spotless.app.AppModel
import app.spotless.app.ConfirmRequest
import app.spotless.app.E2E
import app.spotless.app.E2EProbe
import app.spotless.app.LocalAppModel
import app.spotless.app.Route
import app.spotless.app.SheetSubject
import app.spotless.app.Tab
import app.spotless.app.ToastMessage
import app.spotless.components.ActionSheet
import app.spotless.components.FittedActionSheet
import app.spotless.components.Icon
import app.spotless.components.LibraryGlyph
import app.spotless.components.PressScale
import app.spotless.core.audiobookId
import app.spotless.core.likedPlaylistId
import app.spotless.design.Alert
import app.spotless.design.Button
import app.spotless.design.Color
import app.spotless.design.ButtonRole
import app.spotless.design.Detent
import app.spotless.design.DialogButton
import app.spotless.design.Edge
import app.spotless.design.ForegroundStyle
import app.spotless.design.FullScreenCover
import app.spotless.design.LocalOverlayBackdrop
import app.spotless.design.Material
import app.spotless.design.Metrics
import app.spotless.design.Motion
import app.spotless.design.NavigationStack
import app.spotless.design.Palette
import app.spotless.design.PresentationBackground
import app.spotless.design.PresentationCornerRadius
import app.spotless.design.PresentationDetents
import app.spotless.design.PresentationDragIndicator
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.SFSymbol
import app.spotless.design.Sheet
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.design.allowsHitTesting
import app.spotless.design.material
import app.spotless.design.onTapGesture
import app.spotless.design.opacity
import app.spotless.design.shadow
import app.spotless.playback.DebugAudioMenu
import app.spotless.app.AppUpdate
import app.spotless.app.AppUpdater
import app.spotless.playback.PiPVideoOverlay
import app.spotless.playback.VideoStore
import app.spotless.screens.AboutRecommendationsSheet
import app.spotless.screens.AddSongsSheet
import app.spotless.screens.AddToPlaylistSheet
import app.spotless.screens.AlbumView
import app.spotless.screens.ArtistView
import app.spotless.screens.AudiobookView
import app.spotless.screens.ChaptersSheet
import app.spotless.screens.ChartsView
import app.spotless.screens.CreditsPresenter
import app.spotless.screens.DailyMixView
import app.spotless.screens.DeviceLinkWelcome
import app.spotless.screens.EditPlaylistSheet
import app.spotless.screens.EffectsSheet
import app.spotless.screens.EpisodeListKind
import app.spotless.screens.EpisodeListView
import app.spotless.screens.EpisodeView
import app.spotless.screens.FolderView
import app.spotless.screens.HistoryView
import app.spotless.screens.HomeView
import app.spotless.screens.ImportBanner
import app.spotless.screens.ImportFlow
import app.spotless.screens.ImportOnboarding
import app.spotless.screens.LibraryView
import app.spotless.screens.LinkDeviceSheet
import app.spotless.screens.MadeForYouView
import app.spotless.screens.MoodView
import app.spotless.screens.NameSheet
import app.spotless.screens.NameSheetKind
import app.spotless.screens.NewReleasesView
import app.spotless.screens.PlaylistView
import app.spotless.screens.RadioView
import app.spotless.screens.SearchResultsView
import app.spotless.screens.SearchView
import app.spotless.screens.SettingsPageView
import app.spotless.screens.SettingsView
import app.spotless.screens.ShelfGridView
import app.spotless.screens.ShowView
import app.spotless.screens.SideMenu
import app.spotless.screens.SleepTimerSheet
import app.spotless.screens.SpeedSheet
import app.spotless.screens.StatsView
import app.spotless.screens.WhatsNewView

@Composable
fun RootView() {
    val app = LocalAppModel.current
    val router = app.router
    val navInset = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.fillMaxSize().background(Palette.base))
        // The tabs' own layer, so the order among them stays below the chrome.
        Box(Modifier.fillMaxSize()) {
            for (tab in listOf(Tab.home, Tab.search, Tab.library)) {
                key(tab) {
                    val shown = router.tab == tab
                    Box(
                        Modifier.fillMaxSize()
                            // The tab on screen is the top one: a hidden tab above it would take its touches
                            // (Compose gives a touch to the topmost sibling that listens, even one that refuses it).
                            .zIndex(if (shown) 1f else 0f)
                            .alpha(if (shown) 1f else 0f)
                            .allowsHitTesting(shown)
                            .then(if (shown) Modifier else Modifier.clearAndSetSemantics {})
                    ) {
                        // Android Back pops the tab on screen only: a hidden tab's stack listens to nobody.
                        BackScope(active = shown) {
                            NavigationStack(path = router.path(tab), onPop = { router.pop() }, root = { TabRoot(tab) }) { Destination(it) }
                        }
                    }
                }
            }
        }
        // Black fade behind the tab bar and the mini player.
        // iOS hangs it 34 pt (the home indicator's inset) below the chrome: the same geometry above
        // the navigation bar here, and plain black under it when the bar is taller (three buttons).
        Column(Modifier.fillMaxWidth().offset(y = (34.dp - navInset).coerceAtLeast(0.dp))) {
            Box(
                Modifier.fillMaxWidth().height(chromeHeight(app) + 110.dp)
                    .background(Brush.verticalGradient(0f to Color.Black.opacity(0.0), 0.38f to Color.Black.opacity(0.85), 0.62f to Color.Black))
            )
            Box(Modifier.fillMaxWidth().height((navInset - 34.dp).coerceAtLeast(0.dp)).background(Color.Black))
        }
        BottomChrome(Modifier.navigationBarsPadding())
        Box(Modifier.fillMaxSize().zIndex(2.5f)) { SideMenu() }
        Box(Modifier.fillMaxSize().zIndex(3f)) { NowPlayingCover() }
        // Above Now Playing too, so an Undo from its ··· menu is visible (Spotify shows it there).
        var lastToast by remember { mutableStateOf<ToastMessage?>(null) }
        var lastUpdate by remember { mutableStateOf<AppUpdate?>(null) }
        app.toast?.let { lastToast = it }
        AnimatedVisibility(
            visible = app.toast != null, modifier = Modifier.zIndex(4f).navigationBarsPadding(),
            enter = Motion.slideIn(Edge.bottom, fade = true), exit = Motion.slideOut(Edge.bottom, fade = true, spec = Motion.quick()),
        ) {
            lastToast?.let { ToastView(it, Modifier.padding(bottom = if (router.nowPlayingOpen) 40.dp else chromeHeight(app) + 8.dp)) }
        }
        // The update notice (app/Updater.kt), where the toast shows; a toast covers it for its moment.
        AnimatedVisibility(
            visible = AppUpdater.shared.available != null && app.toast == null, modifier = Modifier.zIndex(3.5f).navigationBarsPadding(),
            enter = Motion.slideIn(Edge.bottom, fade = true), exit = Motion.slideOut(Edge.bottom, fade = true, spec = Motion.quick()),
        ) {
            (AppUpdater.shared.available ?: lastUpdate)?.let { lastUpdate = it; UpdateBanner(it, Modifier.padding(bottom = if (router.nowPlayingOpen) 40.dp else chromeHeight(app) + 8.dp)) }
        }
        // Picture in Picture: the floating window is the whole activity, and shows the picture alone.
        if (VideoStore.shared.pipActive) Box(Modifier.fillMaxSize().zIndex(5f)) { PiPVideoOverlay() }
        // iOS puts the probe in its own window; here it is the last node of the root.
        if (E2E.enabled) Box(Modifier.align(Alignment.TopStart).zIndex(6f)) { E2EProbe(app) }
    }

    // Android Back closes the layers above the tabs first (iOS: their close buttons and drags).
    // Keyed on the tab so they stay ahead of the tab's own stack, which registers when it shows, and
    // on being open so they register again, last, ahead of any handler a page added meanwhile.
    key(router.tab, router.sideMenuOpen, router.nowPlayingOpen && app.player.hasTrack) {
        BackHandler(enabled = router.sideMenuOpen) { router.sideMenuOpen = false }
        BackHandler(enabled = router.nowPlayingOpen && app.player.hasTrack) {
            when {
                router.queueOpen -> router.queueOpen = false
                router.lyricsOpen -> router.lyricsOpen = false
                VideoStore.shared.fullscreen -> VideoStore.shared.exitFullscreen()
                else -> router.nowPlayingOpen = false
            }
        }
    }

    Sheet(item = app.sheet, onDismiss = { app.sheet = null }) { subject ->
        detents(subject)?.let { PresentationDetents(*it) }
        PresentationDragIndicator()
        // Spotify 9.1.90: floating dark Liquid Glass sheets, inset 8 pt, radius ~36.
        PresentationBackground { SheetGlass() }
        PresentationCornerRadius(Radius.glassSheet)
        SheetContent(subject)
    }
    FullScreenCover(isPresented = app.importOpen, onDismiss = { app.importOpen = false }) { ImportOnboarding() }
    // `onDismiss:` runs once however the cover closed (its own buttons clear `importOpen`).
    var importWasOpen by remember { mutableStateOf(app.importOpen) }
    LaunchedEffect(app.importOpen) {
        if (importWasOpen && !app.importOpen) app.devices.importClosed()
        importWasOpen = app.importOpen
    }
    // Device sync: link a Mac (Screens/Devices.swift), and the first-run offer after the import.
    Sheet(isPresented = app.devices.sheetOpen, onDismiss = { app.devices.sheetOpen = false; app.devices.closed() }) {
        PresentationDetents(Detent.Large)
        PresentationDragIndicator()
        PresentationBackground { SheetGlass() }
        PresentationCornerRadius(Radius.glassSheet)
        LinkDeviceSheet()
    }
    FullScreenCover(isPresented = app.devices.welcomeOpen, onDismiss = { app.devices.welcomeOpen = false }) { DeviceLinkWelcome() }
    if (BuildConfig.DEBUG) {
        Sheet(isPresented = router.debugOpen, onDismiss = { router.debugOpen = false }) { DebugAudioMenu { router.debugOpen = false } }
    }
    // iOS presents the credits from UIKit over whatever is on screen: here the root hosts them.
    CreditsPresenter.Host()
    var lastConfirm by remember { mutableStateOf<ConfirmRequest?>(null) }
    app.confirm?.let { lastConfirm = it }
    val c = lastConfirm
    Alert(
        c?.title ?: "", isPresented = app.confirm != null, onDismiss = { app.confirm = null }, message = c?.message,
        buttons = listOf(DialogButton("Cancel", ButtonRole.cancel), DialogButton(c?.action ?: "", ButtonRole.destructive) { c?.run?.invoke() }),
    )
}

/// A hidden tab's navigation stack must not answer Android's Back: its content gets a back
/// dispatcher nothing ever presses.
@Composable
private fun BackScope(active: Boolean, content: @Composable () -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val real = LocalOnBackPressedDispatcherOwner.current
    val detached = remember(lifecycleOwner) {
        object : OnBackPressedDispatcherOwner {
            override val onBackPressedDispatcher = OnBackPressedDispatcher(null)
            override val lifecycle: Lifecycle get() = lifecycleOwner.lifecycle
        }
    }
    // One call site for both cases: the tab's content (its pages, their state and scroll positions)
    // stays the same composition when the tab hides and shows, as iOS keeps every tab alive.
    val owner = if (active && real != null) real else detached
    CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides owner, content = content)
}

@Composable
private fun SheetContent(s: SheetSubject) {
    when (s) {
        SheetSubject.SleepTimer -> SleepTimerSheet()
        SheetSubject.Speed -> SpeedSheet()
        SheetSubject.Chapters -> ChaptersSheet()
        SheetSubject.Effects -> EffectsSheet()
        SheetSubject.AboutRecommendations -> AboutRecommendationsSheet()
        SheetSubject.NewFolder -> NameSheet(kind = NameSheetKind.folder)
        SheetSubject.NewPlaylist -> NameSheet(kind = NameSheetKind.playlist)
        is SheetSubject.EditPlaylist -> EditPlaylistSheet(id = s.playlistId)
        is SheetSubject.AddSongs -> AddSongsSheet(id = s.playlistId, name = s.name)
        SheetSubject.Create, SheetSubject.Sort -> FittedActionSheet(subject = s)
        is SheetSubject.AddToPlaylist -> AddToPlaylistSheet(songs = s.songs)
        else -> ActionSheet(subject = s)
    }
}

/// nil: the sheet sets its own (content-fitted) detent.
private fun detents(s: SheetSubject): Array<Detent>? = when (s) {
    SheetSubject.Create, SheetSubject.Sort -> null
    SheetSubject.SleepTimer -> arrayOf(Detent.height(470.dp))
    SheetSubject.Speed -> arrayOf(Detent.height(420.dp))
    SheetSubject.Effects -> arrayOf(Detent.Large)
    SheetSubject.AboutRecommendations -> arrayOf(Detent.Large)
    SheetSubject.NewFolder, SheetSubject.NewPlaylist, is SheetSubject.AddToPlaylist, is SheetSubject.EditPlaylist, is SheetSubject.AddSongs -> arrayOf(Detent.Large)
    else -> arrayOf(Detent.Medium, Detent.Large)
}

@Composable
private fun TabRoot(tab: Tab) {
    when (tab) {
        Tab.home -> HomeView()
        Tab.search -> SearchView()
        Tab.library -> LibraryView()
        Tab.create -> {}
    }
}

@Composable
private fun Destination(r: Route) {
    when (r) {
        is Route.Album -> AlbumView(id = r.id)
        is Route.Artist -> ArtistView(id = r.id)
        is Route.Playlist -> PlaylistView(id = r.id)
        is Route.DailyMix -> DailyMixView(id = r.id, title = r.title, subtitle = r.subtitle, art = r.thumbnail)
        Route.Liked -> PlaylistView(id = likedPlaylistId)
        is Route.SearchResults -> SearchResultsView(query = r.query)
        is Route.Mood -> MoodView(params = r.params, title = r.title)
        // stream: audiobooks — a chapter's "show" is its book.
        is Route.Show -> { val b = audiobookId(fromShow = r.id); if (b != null) AudiobookView(id = b) else ShowView(id = r.id) }
        is Route.Audiobook -> AudiobookView(id = r.id)
        is Route.Episode -> EpisodeView(id = r.id)
        Route.YourEpisodes -> EpisodeListView(kind = EpisodeListKind.saved)
        Route.NewEpisodes -> EpisodeListView(kind = EpisodeListKind.new)
        Route.MadeForYou -> MadeForYouView()
        Route.WhatsNew -> WhatsNewView()
        Route.Charts -> ChartsView()
        Route.NewReleases -> NewReleasesView()
        is Route.Folder -> FolderView(id = r.id)
        Route.Settings -> SettingsView()
        is Route.SettingsPage -> SettingsPageView(page = r.page)
        // #27 "Show all" on Home shelves.
        is Route.Shelf -> ShelfGridView(id = r.id, title = r.title)
        is Route.Radio -> RadioView(kind = r.kind, id = r.id, name = r.name)
        Route.History -> HistoryView()
        Route.Stats -> StatsView()
    }
}

/// Dark glass behind sheets: the page blurs through, tinted near #1f1f1f so rows stay legible.
@Composable
fun SheetGlass() {
    Box(Modifier.fillMaxSize().material(LocalOverlayBackdrop.current, Material.ultraThin).background(Color(hex = "#1c1c1c").opacity(0.78)))
}

/// Bottom space screens reserve so content scrolls clear of the mini player, the offline and
/// import bars and the tab bar.
fun chromeHeight(app: AppModel): Dp =
    Metrics.tabBarHeight + (if (app.player.hasTrack) Metrics.miniPlayerHeight + Metrics.miniGap else 0.dp) +
        (if (app.downloads.offline) OfflineBanner.height + Metrics.miniGap else 0.dp) +
        (if (ImportFlow.shared.stage != null) ImportBanner.height + Metrics.miniGap else 0.dp)

/// `.chromeInset()`: put it on the content inside the scroll view (the `VStack`). It leaves the
/// room iOS's `safeAreaInset(edge: .bottom)` does, plus the system navigation bar (the bottom
/// safe area an iOS scroll view already keeps clear).
@Composable
fun Modifier.chromeInset(): Modifier = padding(bottom = chromeInsetBottom())

/// The same room as a value, for a lazy list's `contentPadding` (the one inset rule: every scrolled
/// page ends `chromeHeight` + 16 above the system navigation bar).
@Composable
fun chromeInsetBottom(): Dp {
    val navInset = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }
    return chromeHeight(LocalAppModel.current) + 16.dp + navInset
}

@Composable
fun BottomChrome(modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    val view = LocalView.current
    // `VStack(spacing: Metrics.miniGap)`: each bar brings its own gap, so a hidden one leaves none.
    Column(modifier.fillMaxWidth()) {
        AnimatedVisibility(
            app.downloads.offline,
            enter = Motion.slideIn(Edge.bottom, fade = true) + expandVertically(Motion.spring()),
            exit = Motion.slideOut(Edge.bottom, fade = true) + shrinkVertically(Motion.spring()),
        ) {
            OfflineBanner(offlineMode = app.downloads.snapshot.network.offlineMode,
                modifier = Modifier.padding(bottom = Metrics.miniGap).padding(horizontal = Metrics.miniPlayerInset))
        }
        AnimatedVisibility(
            ImportFlow.shared.stage != null,
            enter = Motion.slideIn(Edge.bottom, fade = true) + expandVertically(Motion.spring()),
            exit = Motion.slideOut(Edge.bottom, fade = true) + shrinkVertically(Motion.spring()),
        ) {
            ImportBanner(Modifier.padding(bottom = Metrics.miniGap).padding(horizontal = Metrics.miniPlayerInset))
        }
        AnimatedVisibility(
            app.player.hasTrack,
            enter = Motion.slideIn(Edge.bottom, fade = true) + expandVertically(Motion.spring()),
            exit = Motion.slideOut(Edge.bottom, fade = true) + shrinkVertically(Motion.spring()),
        ) {
            MiniPlayer(Modifier.padding(bottom = Metrics.miniGap).padding(horizontal = Metrics.miniPlayerInset))
        }
        TabBar()
    }
    val offline = app.downloads.offline
    var was by remember { mutableStateOf(offline) }
    LaunchedEffect(offline) {
        if (was == offline) return@LaunchedEffect
        was = offline
        // TalkBack hears the flip either way; the bar itself is the sighted cue.
        view.announceForAccessibility(if (offline) OfflineBanner.text(offlineMode = app.downloads.snapshot.network.offlineMode) else "Back online")
    }
}

/// Spotify's offline cue: a slim dark bar above the mini player for as long as there's no
/// connection (or Offline mode is on). Only downloads play meanwhile; rows that can't are greyed.
@Composable
fun OfflineBanner(offlineMode: Boolean, modifier: Modifier = Modifier) {
    ForegroundStyle(Palette.text) {
        Row(
            modifier.fillMaxWidth().height(OfflineBanner.height).background(Color(hex = "#2a2a2a"), RoundedRectangle(Radius.m))
                .padding(horizontal = Space.m).testTag("offline-banner").semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically,
        ) {
            SFSymbol("wifi.slash", size = 13.dp)
            Text(OfflineBanner.text(offlineMode = offlineMode), Modifier.weight(1f), font = Typo.font(13, Typo.Weight.bold), lineLimit = 1)
        }
    }
}

object OfflineBanner {
    val height: Dp = 32.dp
    fun text(offlineMode: Boolean): String = if (offlineMode) "Offline mode is on" else "No internet connection"
}

@Composable
fun TabBar(modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    Row(modifier.fillMaxWidth().padding(top = 2.dp).height(Metrics.tabBarHeight), verticalAlignment = Alignment.CenterVertically) {
        for (tab in Tab.entries) {
            val selected = app.router.tab == tab && tab != Tab.create
            Button(
                { if (tab == Tab.create) app.sheet = SheetSubject.Create else app.router.select(tab) },
                Modifier.weight(1f).testTag("tab-${tab.rawValue}").semantics { this.selected = selected },
                style = PressScale(scale = 0.92f),
            ) {
                ForegroundStyle(if (selected) Palette.text else Palette.subdued) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        when (tab) {
                            Tab.home -> Icon("house", fill = selected, size = Metrics.tabIcon)
                            Tab.search -> Icon("magnifying-glass", fill = selected, size = Metrics.tabIcon)
                            Tab.library -> LibraryGlyph(filled = selected, size = Metrics.tabIcon)
                            Tab.create -> Icon("plus", size = Metrics.tabIcon)
                        }
                        Text(tab.title, font = Typo.tabLabel, lineLimit = 1)
                    }
                }
            }
        }
    }
}

@Composable
fun ToastView(message: ToastMessage, modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    Row(
        modifier
            .onTapGesture {
                val run = message.run
                app.toast = null
                run?.invoke()
            }
            .padding(horizontal = Space.s)
            .shadow(Color.Black.opacity(0.35), radius = 12.dp, y = 4.dp, shape = RoundedRectangle(Radius.l))
            .background(Color.White, RoundedRectangle(Radius.l))
            .fillMaxWidth().heightIn(min = 48.dp)
            .padding(horizontal = Space.l)
            .testTag("toast").semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically,
    ) {
        // White toast, black 14/400 text; the action ("Change") 14/700 black at the right (Spotify).
        Text(message.text, Modifier.weight(1f), font = Typo.font(14), color = Color.Black, lineLimit = 2)
        // `Spacer(minLength: 0)`: the HStack's spacing sits before it too.
        Spacer(Modifier.width(0.dp))
        message.action?.let { Text(it, font = Typo.font(14, Typo.Weight.bold), color = Color.Black) }
    }
}
