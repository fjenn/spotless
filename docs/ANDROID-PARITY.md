# Android parity with the iPhone app

Audit of 2026-12-03: every Swift file in `ios/Encore/Encore` against its Kotlin twin in
`android/app/src/main/java/app/spotless` (top to bottom: models, core calls, stores, views,
strings, numbers, behaviour), plus the git log of `ios/` since the Android port (2026-11-27).

iPhone changes after the port, all already on Android before this audit:
- `8b14d21f` queue "Show N earlier songs" (Android `14a708bd`)
- `4d86b226` download rate-limit notice: `DownloadNetwork.throttleNotice` + toast (Android `14a708bd`,
  same two strings, same field names the core sends: `throttled`, `signIn`)
- `aefa04e8` video never blocks the sound: `StreamQuality.online`, picture dropped (in the port)

No model, core call, setting, route, sheet, menu item or user-visible string is missing.
`CoreClient+Polish.swift` and `RealCoreClient+Sync.swift` have no twin by name: their content
lives in `CoreClient.kt`, `RealCoreClient.kt`, `Stores.kt` and `MockCoreClient+Extensions.kt`.

## Gaps

| Where | Gap | Fix | Status |
|---|---|---|---|
| screens/EntityViews.kt | Play tapped before a playlist page loaded played the page order, iPhone plays the chosen sort | play `orderedOf(items)`, the same rule as `ordered` | fixed |
| components/ActionSheet.kt | Sort sheet check sat at the row's end; iPhone puts it just past the middle (`Text · Spacer · check · Spacer`) | two weighted spacers, 8 dp minimum each | fixed |
| components/ActionSheet.kt | plain and Create rows lacked the trailing `Spacer()` minimum (long text wrapped later) | `Spacer(width 8)` after the text | fixed |
| shell/NowPlaying.kt | scrubber times not `.monospacedDigit()` (digits jittered) | `Typo.time.monospacedDigit()`, also the chapter title | fixed |
| shell/NowPlaying.kt | Next in queue card rows lacked the `Spacer()` minimum | added | fixed |
| components/Downloads.kt | retry row lacked the `Spacer()` minimum | added | fixed |
| screens/RadioView.kt | ··· sheet rows lacked the `Spacer()` minimum | added | fixed |
| screens/MadeForYou.kt | hero's fanned covers cast square shadows; iPhone's follow the corners | shadow shape `RoundedRectangle(Radius.s)` | fixed |
| components/Components.kt | track rows lacked the accessibility actions Add to queue / More options / Like | `customActions` | fixed |
| screens/SearchView.kt | song results lacked Add to queue / Like accessibility actions | `customActions` | fixed |
| screens/LibraryHome.kt | rows lacked the Pin/Unpin accessibility action and button role | `customActions`, `Role.Button` | fixed |
| screens/LibraryHome.kt | header shadow line appears at once; iPhone fades it in over 0.15 s | | left: cosmetic |
| screens/RecoverPlaylists.kt | restored row leaves without the quick animation | | left: cosmetic |
| screens/Devices.kt | some link-sheet gaps have a minimum height on iPhone | | left: only shows on very short screens, the code step already handles them |
| screens/SearchView.kt | video result row not one merged screen-reader element | | left: accessibility only |
| shell/NowPlaying.kt, MiniPlayer.kt | `.symbolEffect` bounce/replace on the like icon | | left: no effect on iPhone either (Phosphor images are not SF Symbols) |
| shell, components | accessibility hints ("Opens Now Playing…") | | OS limitation: Android has no hint property; labels and actions are there |
| components/Downloads.kt | download arrow in `.heavy`/`.black` weight | | left: needs heavier icon assets; regular/bold Phosphor used |
| components/Share.kt | "Link copied" toast after the system Copy | | OS limitation: Android's share sheet doesn't report its Copy; "Copy Spotless link" toasts |
| app/DeviceSyncStore.kt | Bonjour `local.` domain, Local Network permission denial | | OS limitation: iOS-only permission; Android uses NSD |
| playback/* | MPNowPlayingInfoCenter, AVPictureInPicture, AirPlay picker | MediaSession + notification, Android PiP, output switcher | platform equivalents in place |

## Checks (emulator `spotless-ui`, Android 16, debug build over the real core)

- `scripts/verify-android-playback.sh`: plays, background 30 s, media keys, media session, task
  swiped away, notification pause: ALL PASS.
- Search tab → tap a song: plays with sound; Now Playing scrubber drag seeks (0:00 → 3:01).
- Like → Liked Songs → Download: downloaded; wifi + data off: plays the file (core log:
  "playing the downloaded file (no stream resolve)"), clock advances.
- Crossfade slider (6 s, stored by the core), Equalizer on + Bass Booster (curve, pre-gain -6 dB).
- Mock shell vs the iPhone snapshots (Home, Library sort sheet, Settings, Playback, Now Playing):
  same layout, wording and spacing.
