// stream: instant. A main-thread watchdog for the e2e runs (`-e2e YES`) and Debug: a background
// thread pings the main looper every 20 ms and records every ping that took over 50 ms to answer,
// a stall in which taps and swipes queue up or get dropped. The probe reports the count and the
// worst one; each stall is logged (`HANG <ms>`, also in <cache>/Encore/audio.log) to line it up
// with a profiler trace and the playback trace.
package app.spotless.app

import android.os.Handler
import android.os.Looper
import app.spotless.core.CoreLogger
import java.util.concurrent.Semaphore

class HangWatch private constructor() {
    private val lock = Any()
    private val stalls = ArrayList<Double>()
    private var started = false
    private val log = CoreLogger("spotless.hang")

    data class Summary(val count: Int, val worstMs: Int)

    /// Stalls over 50 ms since launch: (count, worst ms).
    val summary: Summary
        get() = synchronized(lock) { Summary(stalls.size, (stalls.maxOrNull() ?: 0.0).toInt()) }

    fun start() {
        synchronized(lock) {
            if (started) return
            started = true
        }
        // No main looper in JVM unit tests: nothing to watch.
        val main = try { Looper.getMainLooper() } catch (_: Throwable) { null } ?: return
        val handler = Handler(main)
        val t = Thread { loop(handler) }
        t.isDaemon = true
        t.priority = Thread.MAX_PRIORITY
        t.name = "hang-watch"
        t.start()
    }

    private fun loop(main: Handler) {
        while (true) {
            val sent = System.nanoTime()
            val answered = Semaphore(0)
            main.post { answered.release() }
            answered.acquireUninterruptibly()
            val ms = (System.nanoTime() - sent) / 1e6
            if (ms > 50) {
                synchronized(lock) { stalls.add(ms) }
                log.error("HANG ${ms.toInt()} ms")
                AppHooks.audioTrace?.invoke("HANG ${ms.toInt()} ms") // next to the playback trace, on device
            }
            try { Thread.sleep(20) } catch (_: InterruptedException) { return }
        }
    }

    companion object {
        val shared = HangWatch()
    }
}
