// Not a Swift file. Two things the Swift views get for free:
//  - `@Environment(AppModel.self)`: `app.spotless.app.LocalAppModel.current` (`ProvideApp(app) { }`
//    provides it at the root; previews and the gallery provide one over the mock core).
//  - calls into Screens/ (the credits sheet, the podcast rows of the `…` sheet, "Delete playlist"):
//    the screens install themselves here when they are ported, as with `app.spotless.app.AppHooks`.
package app.spotless.components

import androidx.compose.runtime.ProvidableCompositionLocal
import app.spotless.app.AppModel
import app.spotless.core.PodcastEpisode
import app.spotless.core.PodcastShow
import app.spotless.core.SongItem

/** The App layer's `LocalAppModel` (the same object: this name only keeps this package's imports short). */
val LocalAppModel: ProvidableCompositionLocal<AppModel> get() = app.spotless.app.LocalAppModel

object ComponentHooks {
    // Screens agent, CreditsSheet: `CreditsPresenter.present(s, app:)`.
    @Volatile var presentCredits: ((SongItem, AppModel) -> Unit)? = null
    // Screens agent, Podcasts: `episodeDownloadRow(app, song:)`.
    @Volatile var episodeDownloadRow: ((AppModel, SongItem) -> SheetRow)? = null
    // Screens agent, Podcasts: `episodeSheetRows(app, e)`.
    @Volatile var episodeSheetRows: ((AppModel, PodcastEpisode) -> List<SheetRow>)? = null
    // Screens agent, Podcasts: `showSheetRows(app, sh)`.
    @Volatile var showSheetRows: ((AppModel, PodcastShow) -> List<SheetRow>)? = null
    // Screens agent, PlaylistEdit: `confirmDeletePlaylist(app, id:, name:)`.
    @Volatile var confirmDeletePlaylist: ((AppModel, String, String) -> Unit)? = null
}
