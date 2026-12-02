// Library folders (a pushed page that is the same list, titled with the folder name, with a ···
// menu to rename or delete it) and the naming screen for a new playlist or folder (Spotify: "Give
// your playlist a name"), which also renames a folder. Deleting a folder keeps its playlists and
// offers Undo (`lib_folder_delete` / `lib_folder_restore`, stream ios-p2).
package app.spotless.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.spotless.shell.chromeInsetBottom
import app.spotless.app.AppModel
import app.spotless.app.ConfirmRequest
import app.spotless.app.LibrarySort
import app.spotless.app.LocalAppModel
import app.spotless.app.Route
import app.spotless.app.SheetSubject
import app.spotless.app.Tab
import app.spotless.components.Icon
import app.spotless.components.PressScale
import app.spotless.core.Folder
import app.spotless.design.Button
import app.spotless.design.stroke
import app.spotless.design.Capsule
import app.spotless.design.Color
import app.spotless.design.Detent
import app.spotless.design.Divider
import app.spotless.design.FocusOnAppear
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.LazyVStack
import app.spotless.design.LocalDismiss
import app.spotless.design.Palette
import app.spotless.design.PresentationBackground
import app.spotless.design.PresentationCornerRadius
import app.spotless.design.PresentationDetents
import app.spotless.design.PresentationDragIndicator
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.Sheet
import app.spotless.design.Space
import app.spotless.design.SubmitLabel
import app.spotless.design.Text
import app.spotless.design.TextField
import app.spotless.design.Typo
import app.spotless.design.onTapGesture
import app.spotless.shell.SheetGlass
import kotlinx.coroutines.launch

@Composable
fun FolderView(id: String) {
    val app = LocalAppModel.current
    val dismiss = LocalDismiss.current
    var menuOpen by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }

    val folder: Folder? = app.library.snapshot.folders?.firstOrNull { it.id == id }

    fun items(): List<LibItem> {
        val members = folder?.items ?: emptyList()
        val all = LibraryRows.all(app).filter { members.contains(it.id) }
        return LibraryRows.sort(all, if (app.librarySort == LibrarySort.custom) LibrarySort.custom else app.librarySort)
    }

    fun confirmDelete() {
        val name = folder?.name ?: "this folder"
        app.confirm = ConfirmRequest(title = "Delete $name?", message = "The playlists in it stay in Your Library.", action = "Delete") {
            app.scope.launch { FolderActions.delete(id = id, name = name, app = app) { dismiss() } }
        }
    }

    val list = items().distinctBy { it.id }
    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxSize().background(Palette.base).statusBarsPadding()) {
            Row(Modifier.padding(horizontal = Space.s + 2.dp).padding(vertical = Space.s),
                horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                Button({ dismiss() }, Modifier.semantics { contentDescription = "Back" }.testTag("back")) {
                    Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) { Icon("caret-left", size = 22.dp) }
                }
                Text(folder?.name ?: "Folder", Modifier.weight(1f), font = Typo.font(18, Typo.Weight.bold), lineLimit = 1)
                // `Spacer()`: 8 pt at least, after the HStack's spacing.
                Spacer(Modifier.width(8.dp))
                Button({ menuOpen = true }, Modifier.semantics { contentDescription = "More options" }.testTag("folder-menu")) {
                    Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) { Icon("dots-three", size = 24.dp) }
                }
                Button({ app.sheet = SheetSubject.NewPlaylist }, Modifier.semantics { contentDescription = "Create playlist" }) { Icon("plus", size = 24.dp) }
            }
            LazyVStack(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = chromeInsetBottom())) {
                item(key = "sort") {
                    // (The scroll view stacks its children 8 pt apart: the sort row, the list, the empty state.)
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).onTapGesture { app.sheet = SheetSubject.Sort }.semantics { role = Role.Button }
                        .padding(horizontal = Space.gutter).padding(vertical = Space.s),
                        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon("arrows-down-up", size = 14.dp)
                        Text(app.librarySort.rawValue, font = Typo.font(13, Typo.Weight.semibold))
                    }
                }
                items(list, key = { it.id }) { LibraryRow(item = it) }
                if (list.isEmpty()) {
                    item(key = "empty") {
                        Column(Modifier.fillMaxWidth().padding(top = 8.dp + 60.dp), verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("This folder is empty", font = Typo.font(16, Typo.Weight.bold))
                            Text("Add playlists to it from their menu.", font = Typo.meta, color = Palette.subdued)
                        }
                    }
                }
            }
        }
    }
    Sheet(isPresented = menuOpen, onDismiss = { menuOpen = false }) {
        PresentationDetents(Detent.height(220.dp))
        PresentationDragIndicator(true)
        PresentationBackground { SheetGlass() }
        PresentationCornerRadius(Radius.glassSheet)
        FolderMenu(name = folder?.name ?: "Folder", rename = { menuOpen = false; renaming = true },
            delete = { menuOpen = false; confirmDelete() })
    }
    Sheet(isPresented = renaming, onDismiss = { renaming = false }) {
        NameSheet(kind = NameSheetKind.renameFolder(id = id, current = folder?.name ?: ""))
    }
}

/** Folder Delete with Undo, shared by the folder page and its tests. */
object FolderActions {
    suspend fun delete(id: String, name: String, app: AppModel, leave: () -> Unit) {
        try {
            val snapshot = app.core.deleteFolder(id = id)
            leave()
            app.library.refresh()
            Haptics.impact(Haptics.Style.light)
            app.showToast("Deleted $name", action = "Undo") {
                app.scope.launch {
                    try {
                        app.core.restoreFolder(snapshot)
                        app.library.refresh()
                    } catch (e: Exception) { app.showToast("Couldn't restore $name") }
                }
            }
        } catch (e: Exception) {
            app.showToast("Couldn't delete $name")
        }
    }

    suspend fun rename(id: String, to: String, app: AppModel) {
        try {
            app.core.renameFolder(id = id, name = to)
            app.library.refresh()
        } catch (e: Exception) {
            app.showToast("Couldn't rename the folder")
        }
    }
}

/** The folder's ··· sheet (Spotify: the folder name, then Rename and Delete). */
@Composable
private fun FolderMenu(name: String, rename: () -> Unit, delete: () -> Unit) {
    @Composable
    fun row(icon: String, title: String, id: String, action: () -> Unit) {
        Button({ Haptics.selection(); action() }, Modifier.testTag(id), style = SettingsPressStyle) {
            Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = Space.gutter),
                horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, size = 24.dp, tint = Palette.subdued)
                Text(title, font = Typo.sheetItem)
            }
        }
    }
    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.padding(horizontal = Space.gutter).padding(top = Space.xl).padding(bottom = Space.m),
                horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.background(Palette.elevatedHighlight, RoundedRectangle(Radius.xs)).size(48.dp), contentAlignment = Alignment.Center) {
                    Icon("folder", size = 28.dp, tint = Palette.subdued)
                }
                Text(name, font = Typo.font(16, Typo.Weight.bold), lineLimit = 1)
            }
            Divider(color = Palette.border)
            row("pencil-simple", "Rename folder", id = "folder-rename", rename)
            row("trash", "Delete folder", id = "folder-delete", delete)
        }
    }
}

sealed class NameSheetKind {
    data object playlist : NameSheetKind()
    data object folder : NameSheetKind()
    /** Rename an existing folder (the field starts with its name; the button says Save). */
    data class renameFolder(val id: String, val current: String) : NameSheetKind()
}

/** Full-height naming screen: centred prompt, a large underlined field, Cancel and an accent Create. */
@Composable
fun NameSheet(kind: NameSheetKind) {
    val app = LocalAppModel.current
    val dismiss = LocalDismiss.current
    var name by remember {
        mutableStateOf(when (kind) {
            NameSheetKind.playlist -> "My playlist #${app.library.snapshot.playlists.size + 1}"
            NameSheetKind.folder -> "New folder"
            is NameSheetKind.renameFolder -> kind.current
        })
    }
    val focused = remember { FocusRequester() }

    val isRename = kind is NameSheetKind.renameFolder
    val prompt = when (kind) {
        NameSheetKind.playlist -> "Give your playlist a name"
        NameSheetKind.folder -> "Give your folder a name"
        is NameSheetKind.renameFolder -> "Rename this folder"
    }

    fun create() {
        val n = name.trim(' ', '\t')
        if (n.isEmpty()) return
        dismiss()
        if (kind is NameSheetKind.renameFolder) {
            if (n != kind.current) app.scope.launch { FolderActions.rename(id = kind.id, to = n, app = app) }
            return
        }
        app.scope.launch {
            val route: Route? = when (kind) {
                NameSheetKind.playlist -> runCatching { app.core.createPlaylist(name = n) }.getOrNull()?.let { Route.Playlist(it.id) }
                else -> runCatching { app.core.createFolder(name = n) }.getOrNull()?.let { Route.Folder(it.id) }
            }
            app.library.refresh()
            if (route == null) return@launch
            app.router.dismissOverlays()
            app.router.tab = Tab.library
            app.router.setPath(Tab.library, listOf(route))
        }
    }

    ForegroundStyle(Palette.text) {
        Column(
            Modifier.fillMaxSize().imePadding().background(Brush.verticalGradient(0f to Color(hex = "#3a3a3a"), 0.5f to Palette.base, 1f to Palette.base)),
            verticalArrangement = Arrangement.spacedBy(Space.xl), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            Text(prompt, font = Typo.font(24, Typo.Weight.bold), textAlign = TextAlign.Center)
            Column(Modifier.padding(horizontal = Space.xxl), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TextField(name, { name = it }, Modifier.fillMaxWidth().testTag("name-field"),
                    font = Typo.font(34, Typo.Weight.bold), textAlign = TextAlign.Center,
                    focus = focused, submitLabel = SubmitLabel.done, onSubmit = ::create,
                    tint = Palette.accent)
                Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.subdued))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.CenterVertically) {
                Button({ dismiss() }, style = PressScale()) {
                    Box(Modifier.stroke(1.dp, Palette.dim, Capsule).height(44.dp).padding(horizontal = 26.dp), contentAlignment = Alignment.Center) {
                        Text("Cancel", font = Typo.font(15, Typo.Weight.bold), color = Palette.text, lineLimit = 1)
                    }
                }
                Button(::create, Modifier.testTag("name-create"), style = PressScale()) {
                    Box(Modifier.background(Palette.accent, Capsule).height(44.dp).padding(horizontal = 28.dp), contentAlignment = Alignment.Center) {
                        Text(if (isRename) "Save" else "Create", font = Typo.font(15, Typo.Weight.bold), color = Color.Black, lineLimit = 1)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.weight(1f))
        }
    }
    FocusOnAppear(focused)
}
