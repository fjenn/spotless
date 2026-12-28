import MediaPlayer
import Network
import XCTest
@testable import Encore

/// Stream nowplaying-device: what the lock screen, Notification Center and Dynamic Island get.
final class NowPlayingInfoTests: XCTestCase {
    private func song(runs: [String]? = ["Kanye West", "PARTYNEXTDOOR"], explicit: Bool? = true,
                      live: Bool? = nil, album: String? = "The Life of Pablo") -> NowPlaying {
        NowPlaying(videoId: "abc", title: "Ultralight Beam", artists: "Kanye West & PARTYNEXTDOOR",
                   thumbnail: "https://lh3.googleusercontent.com/x=w120-h120-l90-rj", duration: "5:20", album: album,
                   artistRuns: runs?.map { ArtistRun(text: $0, id: "UC\($0)") }, explicit: explicit, live: live)
    }

    /// Issue #8: a downloaded song played without a network had no cover on the lock screen.
    @MainActor func testADownloadedSongKeepsItsCoverWithoutANetwork() async throws {
        let stubbed = ArtworkCache.stubbed
        ArtworkCache.stubbed = false
        defer { ArtworkCache.stubbed = stubbed; SavedArt.set([:]) }
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("covers-\(UUID().uuidString)")
        let file = dir.appendingPathComponent("art/song-1.jpg")
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        let img = UIGraphicsImageRenderer(size: CGSize(width: 64, height: 64)).image { UIColor.red.setFill(); $0.fill(CGRect(x: 0, y: 0, width: 64, height: 64)) }
        try XCTUnwrap(img.jpegData(compressionQuality: 0.9)).write(to: file)
        defer { try? FileManager.default.removeItem(at: dir) }
        // Port 1 answers nobody: the same as no network. Saved under the size the song came with.
        let thumb = "http://127.0.0.1:1/cover=w120-h120-l90-rj"
        let url = try XCTUnwrap(NowPlayingInfo.artURL(thumb))
        XCTAssertNotEqual(url, thumb)
        let none = await NowPlayingArtwork().load(url)
        XCTAssertNil(none)
        SavedArt.set([thumb: file.path])
        let art = await NowPlayingArtwork().load(url)
        XCTAssertNotNil(art)

        // It plays under another picture than the one saved: found by its song.
        SavedArt.set([:], dir: dir.path, done: ["song-1"])
        let other = "http://127.0.0.1:1/video-frame=w120-h120-l90-rj"
        XCTAssertNil(SavedArt.path(other))
        SavedArt.know(other, "song-1")
        SavedArt.know(other, "song-2") // the same cover on a song that isn't downloaded
        XCTAssertEqual(SavedArt.path(other), file.path)
        let byId = await NowPlayingArtwork().load(try XCTUnwrap(NowPlayingInfo.artURL(other)))
        XCTAssertNotNil(byId)
        // Connected, but nothing answers: the saved cover comes after a few seconds, not after a minute.
        let silent = try NWListener(using: .tcp)
        silent.newConnectionHandler = { $0.start(queue: .global()) }
        silent.start(queue: .global())
        defer { silent.cancel() }
        for _ in 0..<50 where silent.port == nil || silent.port == .any { try await Task.sleep(for: .milliseconds(20)) }
        let stuck = "http://127.0.0.1:\(try XCTUnwrap(silent.port?.rawValue))/c=w120-h120-l90-rj"
        let start = Date()
        async let late = NowPlayingArtwork().load(try XCTUnwrap(NowPlayingInfo.artURL(stuck)))
        try await Task.sleep(for: .milliseconds(500))
        SavedArt.know(stuck, "song-1") // known only after it was asked for
        let lateArt = try await late
        XCTAssertNotNil(lateArt)
        XCTAssertLessThan(Date().timeIntervalSince(start), SavedArt.networkSecs + 3)
        SavedArt.know("https://x/none=w60", "song-3")
        XCTAssertNil(SavedArt.path("https://x/none=w60"), "not downloaded")
        XCTAssertEqual(SavedArt.key("https://i.ytimg.com/vi/abc_-1/hq720.jpg?sqp=x"), SavedArt.key("https://i.ytimg.com/vi_webp/abc_-1/maxresdefault.webp"))
        XCTAssertNotEqual(SavedArt.key("https://lh3.googleusercontent.com/a=w60-h60"), SavedArt.key("https://lh3.googleusercontent.com/b=w60-h60"))
    }

    func testArtistsAreListedLikeSpotify() {
        XCTAssertEqual(NowPlayingInfo.artistLine(song()), "Kanye West, PARTYNEXTDOOR")
        // Whitespace and a repeated name (YouTube sometimes links the same channel twice).
        XCTAssertEqual(NowPlayingInfo.artistLine(song(runs: [" Future ", "Metro Boomin", "future"])), "Future, Metro Boomin")
        // No runs: the byline as YouTube wrote it (a duo stays one name).
        XCTAssertEqual(NowPlayingInfo.artistLine(song(runs: nil)), "Kanye West & PARTYNEXTDOOR")
        XCTAssertEqual(NowPlayingInfo.artistLine(song(runs: [])), "Kanye West & PARTYNEXTDOOR")
    }

    func testDictionaryCarriesTitleArtistsExplicitAndTimes() {
        let s = NowPlayingState(now: song(), paused: false, position: 42, duration: 320)
        let art = NowPlayingArtwork.artwork(UIImage(systemName: "music.note")!)
        let i = NowPlayingInfo.dictionary(s, artwork: art)
        XCTAssertEqual(i[MPMediaItemPropertyTitle] as? String, "Ultralight Beam")
        XCTAssertEqual(i[MPMediaItemPropertyArtist] as? String, "Kanye West, PARTYNEXTDOOR")
        XCTAssertEqual(i[MPMediaItemPropertyAlbumTitle] as? String, "The Life of Pablo")
        XCTAssertEqual(i[MPMediaItemPropertyIsExplicit] as? Bool, true)
        XCTAssertEqual(i[MPMediaItemPropertyPlaybackDuration] as? Double, 320)
        XCTAssertEqual(i[MPNowPlayingInfoPropertyElapsedPlaybackTime] as? Double, 42)
        XCTAssertEqual(i[MPNowPlayingInfoPropertyPlaybackRate] as? Double, 1)
        XCTAssertEqual(i[MPNowPlayingInfoPropertyDefaultPlaybackRate] as? Double, 1)
        XCTAssertEqual(i[MPNowPlayingInfoPropertyExternalContentIdentifier] as? String, "abc")
        XCTAssertEqual(i[MPNowPlayingInfoPropertyMediaType] as? UInt, MPNowPlayingInfoMediaType.audio.rawValue)
        XCTAssertTrue(i[MPMediaItemPropertyArtwork] as AnyObject === art)
        XCTAssertNil(i[MPNowPlayingInfoPropertyIsLiveStream])
    }

    func testPausedIsRateZeroAndCleanSongHasNoBadge() {
        let s = NowPlayingState(now: song(explicit: nil, album: " "), paused: true, position: 10, duration: 320, speed: 1.5)
        let i = NowPlayingInfo.dictionary(s, artwork: nil)
        XCTAssertEqual(i[MPNowPlayingInfoPropertyPlaybackRate] as? Double, 0)
        XCTAssertEqual(i[MPMediaItemPropertyIsExplicit] as? Bool, false)
        XCTAssertNil(i[MPMediaItemPropertyAlbumTitle])
        XCTAssertNil(i[MPMediaItemPropertyArtwork])
        // Playing at a podcast speed: the system extrapolates at that rate.
        let p = NowPlayingInfo.dictionary(NowPlayingState(now: song(), paused: false, position: 10, duration: 320, speed: 1.5), artwork: nil)
        XCTAssertEqual(p[MPNowPlayingInfoPropertyPlaybackRate] as? Double, 1.5)
    }

    func testElapsedIsClampedAndUnknownLengthIsLeftOut() {
        let over = NowPlayingInfo.dictionary(NowPlayingState(now: song(), paused: false, position: 400, duration: 320), artwork: nil)
        XCTAssertEqual(over[MPNowPlayingInfoPropertyElapsedPlaybackTime] as? Double, 320)
        let neg = NowPlayingInfo.dictionary(NowPlayingState(now: song(), paused: false, position: -3, duration: 0), artwork: nil)
        XCTAssertEqual(neg[MPNowPlayingInfoPropertyElapsedPlaybackTime] as? Double, 0)
        XCTAssertNil(neg[MPMediaItemPropertyPlaybackDuration])
    }

    func testLiveBroadcastHasNoScrubber() {
        let i = NowPlayingInfo.dictionary(NowPlayingState(now: song(live: true), paused: false, position: 99, duration: 320), artwork: nil)
        XCTAssertEqual(i[MPNowPlayingInfoPropertyIsLiveStream] as? Bool, true)
        XCTAssertNil(i[MPMediaItemPropertyPlaybackDuration])
        XCTAssertEqual(i[MPNowPlayingInfoPropertyElapsedPlaybackTime] as? Double, 0)
    }

    func testClockAndArtURL() {
        XCTAssertEqual(NowPlayingInfo.parseClock("5:20"), 320)
        XCTAssertEqual(NowPlayingInfo.parseClock("1:02:03"), 3723)
        XCTAssertEqual(NowPlayingInfo.parseClock(nil), 0)
        XCTAssertEqual(NowPlayingInfo.artURL("https://lh3.googleusercontent.com/x=w120-h120-l90-rj"),
                       "https://lh3.googleusercontent.com/x=w720-h720-l90-rj")
        XCTAssertEqual(NowPlayingInfo.artURL("https://i.ytimg.com/vi/abc/hqdefault.jpg"), "https://i.ytimg.com/vi/abc/hqdefault.jpg")
        XCTAssertNil(NowPlayingInfo.artURL(""))
        XCTAssertNil(NowPlayingInfo.artURL(nil))
    }

    func testArtworkIsSquare() {
        func image(_ w: Int, _ h: Int) -> UIImage {
            let f = UIGraphicsImageRendererFormat(); f.scale = 1
            return UIGraphicsImageRenderer(size: CGSize(width: w, height: h), format: f).image { c in
                UIColor.red.setFill(); c.fill(CGRect(x: 0, y: 0, width: w, height: h))
            }
        }
        let wide = NowPlayingArtwork.squared(image(1280, 720)).cgImage!
        XCTAssertEqual([wide.width, wide.height], [720, 720])
        // 4:3 hqdefault: the 16:9 picture inside the letterbox bars.
        let hq = NowPlayingArtwork.squared(image(480, 360)).cgImage!
        XCTAssertEqual([hq.width, hq.height], [270, 270])
        let square = NowPlayingArtwork.squared(image(544, 544)).cgImage!
        XCTAssertEqual([square.width, square.height], [544, 544])
    }

    func testCoreEventDecodesTheNewFields() throws {
        let json = """
        {"videoId":"abc","title":"T","artists":"A & B","artistRuns":[{"text":"A","id":"UCa"},{"text":"B"}],
         "explicit":true,"isEpisode":false,"live":false,"duration":"3:00","streamClient":"current"}
        """.data(using: .utf8)!
        guard case .nowPlaying(let n) = CoreEvent.decode(name: "now-playing", json: json) else { return XCTFail("not decoded") }
        XCTAssertEqual(n.explicit, true)
        XCTAssertEqual(NowPlayingInfo.artistLine(n), "A, B")
        // An older payload without them still decodes.
        let old = #"{"videoId":"abc","title":"T","artists":"A"}"#.data(using: .utf8)!
        guard case .nowPlaying(let o) = CoreEvent.decode(name: "now-playing", json: old) else { return XCTFail("old not decoded") }
        XCTAssertNil(o.explicit)
    }
}
