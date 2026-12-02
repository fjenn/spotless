package app.spotless.core.ffi

import android.view.Surface

/**
 * The part of the core that needs real JNI (crates/ffi/src/android.rs); everything else goes
 * through the UniFFI bindings in encore_ffi.kt.
 *
 * Loading this object loads libencore_ffi.so with [System.loadLibrary], which runs its
 * `JNI_OnLoad`: that hands the JavaVM to FFmpeg, which mpv's `audiotrack` output and the
 * MediaCodec decoders need. It must happen before the first [EncoreCore] is built
 * ([SpotlessCore.start] does it).
 */
object SpotlessNative {
    init {
        System.loadLibrary("encore_ffi")
    }

    /** Make sure the library is loaded (idempotent). */
    fun ensureLoaded() = Unit

    /**
     * Draw the music video into [surface] with mpv's own output. Call from
     * `SurfaceHolder.Callback.surfaceCreated` (after the core started); then
     * `EncoreCore.setVideoVisible(true)` while the picture is on screen. False when mpv refused.
     */
    @JvmStatic
    external fun attachSurface(surface: Surface): Boolean

    /**
     * Stop drawing and let go of the surface. Call from `surfaceDestroyed`, synchronously: it
     * returns once mpv no longer touches the surface. The sound plays on.
     */
    @JvmStatic
    external fun detachSurface()

    /** The surface's size in pixels, from `surfaceChanged`. */
    @JvmStatic
    external fun surfaceSize(width: Int, height: Int)
}
