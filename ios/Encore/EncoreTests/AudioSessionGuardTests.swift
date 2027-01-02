// The shared audio session stays on when mpv closes one of its outputs (crossfade has two).
import AVFoundation
import XCTest
@testable import Encore

final class AudioSessionGuardTests: XCTestCase {
    /// The very call mpv's `ao_audiounit` makes when the faded-out song's output closes.
    func testClosingAnOutputLeavesTheSessionOn() throws {
        AudioSessionGuard.install()
        AudioSessionGuard.install()
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playback)
        try session.setActive(true)
        let before = AudioSessionGuard.blocked
        try session.setActive(false, options: .notifyOthersOnDeactivation)
        XCTAssertEqual(AudioSessionGuard.blocked, before + 1, "the deactivation reached the session")
        // Switching it on still goes through, also by the same method.
        try session.setActive(true, options: [])
        XCTAssertEqual(AudioSessionGuard.blocked, before + 1)
    }
}
