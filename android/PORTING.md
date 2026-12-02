# Porting the iPhone app to Android

The Android app is a 1:1 translation of the SwiftUI layer (`ios/Encore/Encore`) into Kotlin + Compose.
Same files, same type names, same parameters, same numbers, same words.
`ios/Encore/Encore/<Dir>/Foo.swift` → `android/app/src/main/java/app/spotless/<dir>/Foo.kt`.

## Rules
- Translate line by line, top to bottom, keeping the Swift comments. Don't redesign, don't "improve".
- Every string a user sees is copied verbatim from the Swift code. Points are dp. Font sizes never follow the system font scale.
- There is no Material dependency. Use only `androidx.compose.foundation` plus `app.spotless.design`. No ripples, no Material type or colours.
- Never define a model, store or helper twice: look in `app.spotless.core`, `.app`, `.design`, `.components` first. A Swift symbol owned by a layer that isn't ported yet gets a hook (`app.spotless.app.AppHooks`, `app.spotless.components.ComponentHooks`), never a copy.
- Commit only your own paths: `git add <paths> && git commit -m "…" -- <paths>`.

## SwiftUI → Compose
| SwiftUI | Compose (import from `app.spotless.design` unless noted) |
|---|---|
| `VStack(alignment: .leading, spacing: 8)` | `Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.Start)` |
| `HStack(spacing: 12)` (centre-aligned by default) | `Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically)` |
| `HStack(alignment: .firstTextBaseline)` | `Row` + `Modifier.alignByBaseline()` on each text |
| `ZStack(alignment: .bottom)` / `.overlay` / `.background { view }` | `Box(contentAlignment = …)`, children in back-to-front order; `Modifier.matchParentSize()` for a background view |
| `Spacer()` | `Spacer(Modifier.weight(1f))`, or `Modifier.weight(1f)` on the text that should truncate, **followed by `Spacer(Modifier.width(8.dp))`** (the spacer's minimum; `Spacer(minLength: 0)` → `width(0.dp)`): the HStack's spacing sits before the spacer too, so the text ends `spacing + minLength` earlier than a plain weighted one |
| `Text(s).font(Typo.rowTitle).foregroundStyle(c).lineLimit(1)` | `Text(s, font = Typo.rowTitle, color = c, lineLimit = 1)` (also `textAlign`, `minimumScaleFactor`, `tracking`) |
| `.foregroundStyle(c)` on a container | `ForegroundStyle(c) { … }` (sets `LocalContentColor`) |
| `Button { act } label: { … }.buttonStyle(PressScale())` | `Button({ act }, style = PressScale()) { … }`; `.plain` → `PlainButtonStyle`; own styles implement `ButtonStyle` |
| `.onTapGesture { }` | `Modifier.onTapGesture { }` |
| `.onLongPressGesture` / `DragGesture` | `Modifier.pointerInput { detectTapGestures(onLongPress = …) }` / `detectDragGestures` |
| `Image("ph-heart")`, `Icon(name: "heart", fill: true, size: 20)` | `Icon("heart", fill = true, size = 20.dp, tint = c)` (`app.spotless.components`) |
| `Image(systemName: "arrow.down").font(.system(size: 9, weight: .bold))` | `SFSymbol("arrow.down", size = 9.dp, weight = SymbolWeight.bold, tint = c)` |
| `ArtImage(url:px:radius:circle:).frame(width: 48, height: 48)` | `ArtImage(url, Modifier.size(48.dp), px = …, radius = …, circle = …)` |
| `.artAccent(url, into: $color)` | `val accent = artAccent(url)`; animate what you derive: `animateColorAsState(x, easeInOut(0.6))` |
| `Color(hex: "#282828")`, `.opacity(0.4)` on a colour | `Color(hex = "#282828")`, `c.opacity(0.4)` |
| `RoundedRectangle(cornerRadius: r, style: .continuous)`, `Capsule()`, `Circle()` | `RoundedRectangle(r)`, `Capsule`, `CircleShape`, used with `.clip(shape)` / `.background(c, shape)` |
| `.padding(.horizontal, 16).frame(height: 32).background(…)` | same order: `Modifier.padding(horizontal = 16.dp).height(32.dp).background(…)`. Modifier order is the Swift order |
| `.frame(maxWidth: .infinity, alignment: .leading)` | `Modifier.fillMaxWidth()` (+ `wrapContentWidth(Alignment.Start)` for the alignment) |
| `.opacity(x)` / `.offset` / `.scaleEffect` / `.clipped()` | `Modifier.alpha(x)` / `.offset` / `.graphicsLayer { scaleX = … }` / `.clipToBounds()` |
| `ScrollView { VStack { … } }` | `ScrollView { Column { … } }` (iOS deceleration; rubber band comes from the theme) |
| `ScrollView { LazyVStack }`, `List`, `ForEach` | `LazyVStack(spacing = …) { items(list, key = { it.id }) { … } }`; horizontal: `LazyHStack` |
| `.refreshable { await load() }` | `Refreshable({ load() }) { scroll container }` |
| `@Observable final class Store` | a plain class whose fields are `var x by mutableStateOf(…)` (already done in `app.spotless.app`) |
| `@Environment(AppModel.self) private var app` | `val app = LocalAppModel.current` (`app.spotless.app`) |
| `@State private var x = 0` / `@Binding` | `var x by remember { mutableStateOf(0) }` / a value plus an `(T) -> Unit` |
| `.task { await … }`, `.task(id: x)`, `.onChange(of: x)` | `LaunchedEffect(Unit) { … }`, `LaunchedEffect(x) { … }` |
| `Task { … }` in a store or action | `app.scope.launch { … }` |
| `withAnimation(Motion.spring) { x = y }` | `animate*AsState(target, Motion.spring())` or an `Animatable`; `.spring(response:dampingFraction:)` → `swiftSpring(r, d)`; `.easeOut(duration:)` → `easeOut(d)` |
| `.transition(Motion.slide(.bottom, fade: true))` | `AnimatedVisibility(visible, enter = Motion.slideIn(Edge.bottom, fade = true), exit = Motion.slideOut(…))` |
| `Haptics.impact(.light)` / `.selection()` / `.error()` | `Haptics.impact(Haptics.Style.light)` / `Haptics.selection()` / `Haptics.error()` |
| `Divider()` (also `.overlay(Palette.border)`), `ProgressView()` | `Divider()`, `ProgressView(tint = …)` (the iOS spinner) |
| `.accessibilityLabel("x")` / `.accessibilityIdentifier("id")` | `Modifier.semantics { contentDescription = "x" }` / `Modifier.testTag("id")` |
| `Rectangle().fill(.ultraThinMaterial)` | `Box(Modifier.material(backdrop, Material.ultraThin))`, see Materials |
| `.overlay(shape.stroke(c, lineWidth: w))` | `Modifier.stroke(w.dp, c, shape)`: straddles the edge as SwiftUI's `stroke` does. Compose's `border` draws inside and makes every pill and ring smaller: don't use it |
| `.shadow(...)` on a view made of several | SwiftUI's shadow is not a group effect: each view inside casts it. Give the shadow the cover's own shape and provide `LocalLeafShadow` around it so a glyph on top casts its own (`EntityHeader`) |
| `.opacity(x)` on a container whose children overlap | SwiftUI fades each view on its own; `Modifier.alpha` fades the flattened group. Where it shows (the EQ graph's handles over its curve), fade the parts |
| `.disabled(true)` on a `Button` | `enabled = false`: the label is drawn at half strength for the system styles (`DefaultButtonStyle`, `PlainButtonStyle`), as SwiftUI does |

## Insets, focus, text fields
- The safe area is rewritten once (`design/SafeArea.kt`, installed by `SpotlessTheme`): top = the real status bar / cutout + 10 dp (capped at the iPhone's 62 dp unless the real inset is taller), bottom = the real navigation bar, at least 34 dp. Every `statusBarsPadding()` / `WindowInsets.navigationBars` already sees those values: never add a platform fudge on a screen.
- `.frame(height: h).ignoresSafeArea()` on a background keeps height `h` from the screen's top (it does not grow by the inset).
- `Text` sets glyphs with CoreText's exact advances, cuts without a space before the ellipsis and applies iOS's two-line orphan rule (`TextRules`: a short last word takes the word before it along, unless the pair doesn't fit, it is a number, or it is longer than 10 characters): don't tie words or pad a text by hand to force a wrap.
- SwiftUI mixes gradient stops in Oklab: `Brush.verticalGradient(Oklab.gradient(listOf(a, b)))` for two different colours (a fade of one colour's alpha needs nothing).
- A card in a horizontal shelf (`LazyHStack`) is only as tall as the row's first card: provide `LocalCardRow` around `MediaCard` (see `CardRow` in LibraryHome.kt).
- iOS 26 veils content that scrolls under the status bar: `ScrollView` and `LazyVStack` draw that veil themselves once scrolled (`scrollEdgeVeil`). A page whose scrolled content lies under the bar at rest (the artist's picture, the Made for you hero) puts `ScrollEdgeEffect()` over its scroll container and turns the automatic one off (`edgeVeil = false`).
- A scrolled page fills the screen and scrolls under the status bar, as on iOS: the status-bar inset goes on the content (`Modifier.statusBarsPadding()` on the `Column` inside the `ScrollView`, or `contentPadding(top = …)` on a lazy list), never on the scroll container. A page with a fixed header puts `statusBarsPadding()` on the page's `Column`.
- Bottom: `Modifier.chromeInset()` on the scrolled content, or `chromeInsetBottom()` in a lazy list's `contentPadding` (`shell/RootView.kt`; both include the navigation bar).
- `TextField` (`design/TextField.kt`) is the only text field: `focused = rememberFocusState()` for `@FocusState`, `SubmitLabel`, `autocorrectionDisabled`, `autocapitalization`, `keyboardType`, `lineLimit`. `Toggle`/`Switch` are in `design/Controls.kt`, `Slider` in `design/Slider.kt`.
- What Swift calls across layers and Kotlin reaches through `AppHooks` / `ComponentHooks` is installed in `MainActivity.onCreate` (screens) and `SpotlessApplication` (playback).

## Sheets, dialogs, menus
Everything is drawn in the app's own window by `OverlayHost` (inside `SpotlessTheme`); nothing is a Material dialog.
- `.sheet(item: $app.sheet) { s in content }` → `Sheet(item = app.sheet, onDismiss = { app.sheet = null }) { s -> content }`; `isPresented:` has its own overload.
- The presentation modifiers become calls at the top of the sheet's content: `PresentationDetents(Detent.medium, Detent.large)`, `Detent.height(470.dp)`, `PresentationDragIndicator()`, `PresentationBackground { SheetGlass() }`, `PresentationCornerRadius(Radius.glassSheet)`, `InteractiveDismissDisabled()`.
- `SheetGlass` (RootView.swift) is `Box(Modifier.fillMaxSize().material(LocalOverlayBackdrop.current, Material.ultraThin).background(Color(hex = "#1c1c1c").opacity(0.78)))`.
- Look and drag are iOS 26's: floating panel 8 dp in at partial detents, edge-attached at `.large`, grabber, dim, rubber band, velocity settling, drag or flick down to dismiss, inner scroll hands over at its top. `@Environment(\.dismiss)` → `LocalDismiss.current`.
- `.fullScreenCover` → `FullScreenCover(isPresented, onDismiss) { … }`.
- `.alert(title, isPresented:) { Button("Cancel", role: .cancel) {}; Button(c.action, role: .destructive) { run() } } message: { Text(m) }` → `Alert(title, isPresented, onDismiss, message = m, buttons = listOf(DialogButton("Cancel", ButtonRole.cancel), DialogButton(c.action, ButtonRole.destructive) { run() }))`.
- `.confirmationDialog(title, isPresented:, titleVisibility: .visible) { … }` → `ConfirmationDialog(title, isPresented, onDismiss, titleVisible = true, buttons = …)`.
- `Menu { Button…; Divider(); Menu("Sub") { … } } label: { … }` → `Menu(content = { Button("Title", systemImage = "plus") { }; Divider(); Menu("Sub") { … } }) { label }`.
- The `…` context menus are `ActionSheet(subject)` / `FittedActionSheet(subject)` (`app.spotless.components`) inside a `Sheet`.

## Navigation
- `NavigationStack(path: router.binding(tab)) { root.navigationDestination(for: Route.self) { destination($0) } }` → `NavigationStack(path = router.path(tab), onPop = { router.pop() }, root = { … }) { route -> destination(route) }`.
- It gives UIKit's push/pop (page slides over, the one below drifts 30 % and dims), the interactive swipe from the left edge, and Android Back (predictive on 14+) driving the same pop. Don't add a `BackHandler` for pages; add one only for overlays (Now Playing, side menu) above the stack.
- Pages below the top stay composed, so their `remember` state and scroll position survive, as on iOS. The back chevron calls `LocalDismiss.current()`.

## Materials
`val backdrop = rememberBackdrop()`; put `Modifier.backdropSource(backdrop)` on the content that shows through and `Modifier.clip(shape).material(backdrop, Material.ultraThin)` on a **sibling drawn above it** (never a descendant). Sheets and menus use `LocalOverlayBackdrop.current` (the whole app). Android 12+ blurs; older versions get the tint, more opaque.

A material sees the page as iOS's does, already dimmed by whatever lies between: sheets provide `LocalMaterialDim` (their scrim, growing to 1 at `.large`, where iOS shows nothing of the page through the glass); a material inside a view passes `dim =` for a scrim under it. `ultraThin` blurs wide (90 dp) for sheets; pass `radius = 28.dp` for a SwiftUI material inside a view.

## Fonts, icons, assets
- Figtree comes from `ios/Encore/Encore/Resources/Fonts` (bundled as assets, no copy). Only `Typo.font(size, weight)` / the `Typo` roles; never a raw `TextStyle` (`font.textStyle()` when an API needs one).
- Icons are Phosphor everywhere: `res/drawable/ph_*.xml`, generated from the iOS asset catalog by `python3 scripts/gen-icons.py` (rerun it when iOS adds an icon; new SF Symbols go in its `EXTRA` table and in `SFSymbol.kt`).
- The devmock fixtures are assets at the root: `FixtureSource.assets(context)`.

## Build, run, compare
```sh
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools JAVA_HOME=/opt/homebrew/opt/openjdk@21
cd android && ./gradlew :app:compileDebugKotlin            # check
./gradlew :app:installDebug -Ponly=design,components,app,core,gallery   # only these packages, when another one is mid-port
./gradlew :app:installDebug                                # onto the running emulator (never `clean`)
```
- Emulator: AVD `spotless-ui`, serial `emulator-5580`, 1206x2622 @ 480 dpi = **402 x 874 dp, the iOS snapshots' size**. It is kept running; if it is gone: `$ANDROID_HOME/emulator/emulator -avd spotless-ui -port 5580 -no-window -no-audio -no-boot-anim &`.
- Preview with the mock client: `ProvideApp(AppModel(MockCoreClient(FixtureSource.assets(context)))) { … }` inside `SpotlessTheme { }`, with `ArtworkCache.stubbed = true` and `Marquee.atRest = true` for the snapshots' deterministic covers. The debug-only `GalleryActivity` (`app/src/debug`) does exactly that; add a page there for your screen:
  `adb -s emulator-5580 shell am start -S -n app.spotlessmusic.android/app.spotless.gallery.GalleryActivity -e page track-sheet`
- The whole app over the mock core, driven like the iOS snapshot tests: `ShellActivity -e links "encore://… encore://…"` (the test's deep links, in order) plus `-e setup <name>` for what its `setup:` closure does (`gallery/ShellSetups.kt`; add a name there for a new test). Quote the links for the device shell: `adb shell "am start … -e links 'encore://library?filter=Playlists&sort=alphabetical'"`.
- The snapshots' wash colours come from stub covers, except where an earlier test in the same run had cached the real cover's accent (Discovery: navy on iOS, maroon from the stub here). The real app shows the real cover's colour on both.
- Install on one emulator only: `ANDROID_SERIAL=emulator-5580 ./gradlew :app:installDebug` (without it Gradle installs on every running emulator).
- Screenshot: `adb -s emulator-5580 exec-out screencap -p > shot.png`, then `sips -Z 1748 shot.png` gives the snapshots' 804x1748. Hold it next to `ios/Encore/EncoreTests/__Snapshots__/<Suite>/<test>.1.png` (the test's deep link in `EncoreTests/*.swift` says which screen and state) and fix every difference in spacing, size, colour and wording. The status bar and the home indicator are the only parts allowed to differ.
