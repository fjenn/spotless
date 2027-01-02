// The app owns the audio session; mpv must not switch it off.
//
// mpv's iOS output ends with `setActive:NO` on the *shared* session whenever it closes
// (audio/out/ao_audiounit.m, `uninit`). With crossfade on there are two mpv instances, and the one
// fading out closes its output the moment the fade is over: that took the session away from the
// song that had just come in, so the sound stopped as many seconds into it as the crossfade lasts.
// A skip, or a queue edit with the next song already waiting on the second instance, did the same.
//
// The app itself never deactivates the session (see `PlaybackBridge`), so the one call that can is
// mpv's, and it is answered here instead of passed on. iOS still takes the session away for calls,
// Siri and other apps, and from a suspended app; that doesn't come through this method.
import AVFoundation
import ObjectiveC

enum AudioSessionGuard {
    /// Deactivations kept away from the session since launch (tests and diagnostics).
    static var blocked: Int { lock.withLock { count } }

    private static let lock = NSLock()
    nonisolated(unsafe) private static var count = 0

    /// Once per process, before mpv opens its first output. Later calls do nothing.
    static func install() { _ = installed }

    private static let installed: Bool = {
        let sel = NSSelectorFromString("setActive:withOptions:error:")
        guard let method = class_getInstanceMethod(AVAudioSession.self, sel) else { return false }
        typealias SetActive = @convention(c) (AVAudioSession, Selector, Bool, UInt, UnsafeMutableRawPointer?) -> Bool
        let original = unsafeBitCast(method_getImplementation(method), to: SetActive.self)
        // Called on whichever mpv thread is closing its output.
        let replacement: @convention(block) (AVAudioSession, Bool, UInt, UnsafeMutableRawPointer?) -> Bool = {
            session, active, options, error in
            if active { return original(session, sel, active, options, error) }
            lock.withLock { count += 1 }
            return true
        }
        method_setImplementation(method, imp_implementationWithBlock(replacement))
        return true
    }()
}
