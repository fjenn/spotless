## Spotless 1.0.12

Mac, iPhone, Android, Windows and Linux:

- Importing from Spotify starts right away again. Since 1.0.11, where YouTube asks "confirm you're not a bot", Spotless could put the import off for an hour each time it was opened, before you had played anything.

Mac, Windows and Linux:

- The "Playback isn't working right now. A Spotless update may fix it" banner no longer shows when YouTube only wants you to sign in, which an update can't change. The song you play says so instead.

## Spotless 1.0.11

Mac, iPhone, Android, Windows and Linux:

- Songs from albums that never played ("HTTP 403" for every one of them, while videos and an artist's own uploads did) play again. YouTube cuts these files short for some listeners: Spotless now asks for them in a way that isn't cut short, else takes the same song's stream, and as a last resort plays another upload of the same song, the artist's own first. The song keeps its title, cover and place in your queue.
- Downloads: one song YouTube won't hand over no longer keeps a whole playlist on "Downloading". The others go first, a song that can't be had is left out so the playlist finishes without it, and it is tried again later.
- Search: after a handful of searches YouTube could stop answering for a while, and Spotless kept asking, which made it last longer. It now asks far less, and picks up by itself as soon as YouTube answers again.

## Spotless 1.0.10

Mac, iPhone, Android, Windows and Linux:

- Many songs that wouldn't play without a VPN now do. YouTube can refuse a home connection's newer (IPv6) address while the older one (IPv4) works fine: Spotless now changes over by itself, for songs, downloads and search (#19). Songs that stopped or were skipped because YouTube handed out a broken link are asked for again, and there is one more way to get a song when YouTube refuses the first.
- Search: when YouTube doesn't answer, an open search tries again after a minute at most (it could be five), and searching again always starts at once.

iPhone and Android:

- Downloaded songs keep their cover on a connection that doesn't answer, and right after opening the app (#8).

Mac, Windows and Linux:

- A long playlist with Enhance on no longer goes blank further down.
- An album or playlist about as tall as the window no longer shakes while its scroll bar comes and goes, and a very long title fits a small window (#6).
- Windows: closing the YouTube sign-in window no longer takes Spotless with it.

## Spotless 1.0.9

Mac, iPhone, Android, Windows and Linux:

- Device sync asks the server far less often. Opening the app still syncs at once, likes and playlists still go out right away, and devices on the same Wi-Fi are as quick as before. While you use two devices on different networks at the same time, a change can take up to a minute to show up on the other one the first time, then seconds.
- What you're listening to is sent to your other devices once a minute, and right away when you pause, instead of every few seconds.

## Spotless 1.0.8

- Search on iPhone and Android: changing your search with a filter on (Songs, Artists, ...) could keep showing the previous search's results. It now always shows the new search.
- Search everywhere: old results go away as soon as you search for something else, with loading rows until the new ones are there. Searches you typed over are dropped, so they no longer hold up the next one, and when YouTube can't be reached Spotless keeps trying and shows the results by itself once it can.
- Android: with animations turned off (a battery saver, "Remove animations"), the app stopped reacting to taps once a song had been played. Fixed.
- iPhone and Android: downloaded songs keep their cover without a network, in the app, on the lock screen and in the notification (#8).
- Mac, Windows and Linux: playlists you made yourself can be downloaded, from their page and their menu. Thanks to akritagrawal-stack (#15).
- When YouTube asks for a sign-in before it plays a song, often on a VPN, Spotless now says so, with a Sign in button on Mac, Windows and Linux. Signed in, it also tries one more way to play the song. Thanks to akritagrawal-stack (#17).
- Mac, Windows and Linux: the title of an album or playlist could flicker between two sizes at the top of the page (#6).

## Spotless 1.0.7

- Shuffle: picking a song in a shuffled Your Mix keeps the rest shuffled. Fixed on Mac, Windows, Linux, iPhone and Android. On Android, Settings now has the "Keep shuffle on across queues" switch too. Thanks to Blueturboguy07 (#9).
- Search: when YouTube can't be reached on a working network, Spotless now says so. It used to say "You're offline". Thanks to Blueturboguy07 (#10).
- Android: Spotless no longer goes offline on a Wi-Fi that works but that Android has not approved, for example where Google is blocked. On a Wi-Fi with no internet behind it, it says so after about 20 seconds and comes back by itself. Thanks to akritagrawal-stack (#11).

## Spotless 1.0.6

- Shuffle now plays the whole playlist or album. Before, with Shuffle on, the songs above the one you picked never came up; on Mac, Windows and Linux, double-clicking a song could also ignore Shuffle. Fixed on Mac, Windows, Linux, iPhone and Android. Thanks to JosEtt1512 for the report (#7).

## Spotless 1.0.5

- Every platform in one release: Mac, Windows, Linux, Android and now iPhone. Spotless for iPhone is the full app; it is not on the App Store, so install `Spotless.ipa` with AltStore, SideStore or Sideloadly (see the README). Add the AltStore source to get updates.
- Android matches the iPhone app more closely: a playlist's Play button keeps the sort you picked even before the page has loaded, the sort sheet's check mark sits where it should, scrubber times no longer jitter, Made for you covers have rounded shadows, and screen readers get the same actions on tracks, search results and library rows.

## Spotless 1.0.4-rc.14

- New: Spotless for Android (Android 8 and later). Same app as on iPhone. Download `Spotless-android.apk`, open it and allow the install; it updates itself from then on. First Android release.
- Downloads: when YouTube limits how much you can download, Spotless now says so and carries on by itself after a pause. It used to show "No internet connection available" and get stuck part-way through a playlist.
- Queue: when you start a playlist or album in the middle, "Show earlier songs" above Now playing lists the songs before the one you picked, and a click plays one.

## Spotless 1.0.4-rc.13 (test build)

- Queue: when you start a playlist or album in the middle, "Show earlier songs" above Now playing lists the songs before the one you picked, and a click plays one.

## Spotless 1.0.4-rc.12

- Windows and Linux downloads are now on the latest release (Windows installer not code-signed yet).
- Fedora 45 and other newer Linux distributions: the .rpm starts again (OpenSSL is built into the app).

## Spotless 1.0.4-rc.11 (test build)

- Windows and Linux: the tray menu's "now playing" row follows every song and podcast (it could read "Nothing playing" while something played).

## Spotless 1.0.4-rc.10 (test build)

- Behind a corporate or system HTTP proxy, songs play again: the app's own local stream links no longer go through the proxy (every track used to fail).
- When a song can't be played, the message stays on screen longer (12 seconds), so it isn't missed.
- Windows: no more log noise from a harmless browser warning every few seconds.

## Spotless 1.0.4-rc.9 (test build)

- Offline, or where YouTube is blocked, playback no longer goes through a crash path in its last-resort fallback: Spotless sees YouTube can't be reached and says so.
- Browse all: tile names never split mid-word ("Podcasts", "Audiobooks"); a tile that is too narrow shrinks its title instead.
- Local files can be added to Liked Songs from the player bar and the Now Playing panel, like any other song.
- Browse › Podcasts › Search podcasts opens search for shows with the cursor in the search box.
- Linux: the .deb and .rpm now pull in libEGL, which the app needs to start; the AppImage needs it from the system (every desktop has it; minimal and server installs: `sudo apt install libegl1`). Without desktop-file-utils, the AppImage no longer logs an error on every launch.

## Spotless 1.0.4-rc.8 (test build)

- Windows and Linux: the app says "this PC" / "this computer" and "Show in File Explorer" where it used to say "this Mac" and "Show in Finder".
- Video podcasts on Windows and Linux: if the picture's stream stalls, the sound keeps playing (audio only, with a note).

## Spotless 1.0.4-rc.7 (test build)

- Windows: Settings › Check for updates no longer reports an error while the newest release has no Windows or Linux build; it says you're up to date.
- Linux AppImage: spotless:// links open the app (the AppImage registers itself at launch).
- Clicking between steps on the volume slider no longer fails silently.
- Every feature checked end to end on Windows and Linux by an automated suite (e2e/).

## Spotless 1.0.4-rc.6 (test build)

- New: Spotless for Windows (64-bit, Windows 10 and 11). Same app as on Mac. Not code-signed yet: on first launch Windows may say "Windows protected your PC"; choose More info › Run anyway.
- New: Spotless for Linux (AppImage, .deb, .rpm).

- Video podcasts on Mac: no more stalls, sharper picture, tighter lip sync.
- Podcast and music speeds are separate; podcasts go up to 3x.
- Drag the window by its top bar; back button in full-screen video.
- YouTube Music sign-in signs Spotless in directly.
- Podcast episodes from search play and open correctly.
- Check for updates in Settings and the Spotless menu.
- Link your Mac and iPhone: Settings › Devices, or "Link your iPhone" in the profile menu.
