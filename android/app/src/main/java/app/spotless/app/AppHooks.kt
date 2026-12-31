// Not a Swift file. The App layer calls a few singletons that other layers own in the Swift app
// (Playback's `PlaybackBridge` / `DownloadKeeper` / `AudioTraceFile`, the import screen's
// `ImportFlow`, the share sheet, the debug audio menu, the sign-in web view). Those layers are
// ported by other agents; until each installs itself here the hook is a no-op, so this layer
// compiles and tests alone. Every hook names its owner.
package app.spotless.app

import app.spotless.core.CoreClient
import app.spotless.core.CoreEvent
import app.spotless.core.ImportSnapshot
import app.spotless.core.SongItem
import java.net.HttpCookie

object AppHooks {
    // Playback agent: `PlaybackBridge.shared.handle(ev)` — every core event, before the stores see it.
    @Volatile var playbackHandle: ((CoreEvent) -> Unit)? = null
    // Playback agent: `PlaybackBridge.configureSession()` — audio focus / session before the core starts.
    @Volatile var playbackConfigureSession: (() -> Unit)? = null
    // Playback agent: `PlaybackBridge.shared.attach(app)` (MediaSession, audio focus, noisy receiver).
    @Volatile var playbackAttach: ((AppModel) -> Unit)? = null
    // Playback agent: `PlaybackBridge.shared.seed(from: app.player)`.
    @Volatile var playbackSeed: ((PlayerStore) -> Unit)? = null
    // Playback agent: `DownloadKeeper.shared.attach(app)` — iOS BackgroundTasks; Android: a
    // WorkManager / foreground-service keeper for downloads that outlive the screen.
    @Volatile var downloadKeeperAttach: ((AppModel) -> Unit)? = null
    // Playback agent: `DownloadKeeper.shared.userStartedDownload(title:)`.
    @Volatile var userStartedDownload: ((String) -> Unit)? = null
    // Playback agent: `AudioTraceFile.append(line)` — <cache>/Encore/audio.log (`Diagnostics.logFile`).
    @Volatile var audioTrace: ((String) -> Unit)? = null
    // Screens agent, SpotifyImport: `ImportFlow.shared.handle(params, app:)`.
    @Volatile var importFlowHandle: ((Map<String, String>, AppModel) -> Unit)? = null
    // Screens agent, SpotifyImport: `ImportFlow.shared.follow(snapshot, app:)`.
    @Volatile var importFlowFollow: ((ImportSnapshot, AppModel) -> Unit)? = null
    // Components agent, ShareSheet: `ShareSheet.present(.song(s), app:)`.
    @Volatile var shareSong: ((SongItem, AppModel) -> Unit)? = null
    // Playback agent, DebugAudio: `DebugAudio.Action(rawValue:)` + `DebugAudio.fire`; true when the name was one.
    @Volatile var debugAudioFire: ((String) -> Boolean)? = null
    // Screens agent, YouTubeSignIn: `WebSession.forget(store:)` — clear the WebView's Google / YouTube cookies (`mock`: the throwaway store).
    @Volatile var forgetWebSession: (suspend (mock: Boolean) -> Unit)? = null
    // Screens agent, YouTubeSignIn: `SessionRefresher().run()` — the WebView's fresh youtube.com cookies, null when it couldn't.
    @Volatile var sessionRefresher: (suspend () -> List<HttpCookie>?)? = null
}

/// `core is MockCoreClient`.
internal val CoreClient.isMockCore: Boolean get() = this is app.spotless.core.MockCoreClient
