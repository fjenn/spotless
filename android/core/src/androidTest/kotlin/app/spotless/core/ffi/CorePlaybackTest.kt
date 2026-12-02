package app.spotless.core.ffi

import android.graphics.PixelFormat
import android.media.ImageReader
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/** Every event the core sent, as the UI would get them. */
class Events : EventListener {
    private val seen = ArrayList<Pair<String, String>>()

    override fun onEvent(name: String, json: String) {
        synchronized(seen) { seen.add(name to json) }
    }

    fun named(name: String): List<String> = synchronized(seen) { seen.filter { it.first == name }.map { it.second } }
    fun names(): Set<String> = synchronized(seen) { seen.map { it.first }.toSet() }
}

/**
 * The go/no-go of the Android port. Live and unmocked: the real core (libencore_ffi.so), started
 * as the app starts it ([SpotlessCore.start]: files dir, Keystore secrets, ConnectivityManager),
 * talks to YouTube, and mpv (libmpv.so) plays the result through the device's audio output.
 *
 * `./gradlew connectedDebugAndroidTest` in android/core, with a device or emulator online.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class CorePlaybackTest {
    companion object {
        const val TAG = "CorePlaybackTest"
        lateinit var core: EncoreCore
        val events = Events()

        @BeforeClass
        @JvmStatic
        fun boot() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            core = SpotlessCore.start(context, events)
            core.uiMounted()
            Log.i(TAG, "core up: mpv ${core.debugMpvProperty("mpv-version")}, data in ${SpotlessCore.config(context).dataDir}")
        }
    }

    /** Poll [what] every 250 ms until it holds, at most [seconds]. */
    private suspend fun until(seconds: Int, what: () -> Boolean): Boolean {
        repeat(seconds * 4) {
            if (what()) return true
            delay(250)
        }
        return what()
    }

    private fun positions(): List<Double> = events.named("position").map { JSONObject(it).getDouble("position") }

    @Test
    fun a_searchPlaysThroughMpvAndReportsProgress(): Unit = runBlocking {
        val t0 = System.currentTimeMillis()
        val songs = core.search("Rick Astley Never Gonna Give You Up", false)
        assertTrue("search returned nothing", songs.isNotEmpty())
        val song = songs.first()
        Log.i(TAG, "search: ${songs.size} songs in ${System.currentTimeMillis() - t0} ms; first: ${song.title} — ${song.artists} [${song.videoId}]")
        assertEquals(11, song.videoId.length)

        val t1 = System.currentTimeMillis()
        core.play(song.json)
        assertTrue(
            "playback never started (errors: ${events.named("playback-error")})",
            until(90) { core.position() > 0.5 },
        )
        Log.i(TAG, "first audio after ${System.currentTimeMillis() - t1} ms")

        // The sound really leaves through an Android audio output, at the clock's pace.
        val ao = core.debugMpvProperty("current-ao")
        Log.i(TAG, "audio output: $ao, ${core.debugMpvProperty("audio-params/samplerate")} Hz, codec ${core.debugMpvProperty("audio-codec-name")}")
        assertEquals("audiotrack", ao)

        val before = positions().size
        val p0 = core.position()
        delay(8_000)
        val p1 = core.position()
        Log.i(TAG, "position $p0 -> $p1 over 8 s")
        assertTrue("position advanced ${p1 - p0} s in 8 s", p1 - p0 in 6.5..9.5)

        // The same progress arrived through the Host callback, as the UI gets it.
        val reported = positions().drop(before)
        Log.i(TAG, "position events in those 8 s: $reported")
        assertTrue("only ${reported.size} position events in 8 s", reported.size >= 3)
        assertTrue("position events do not advance: $reported", reported.last() - reported.first() > 2.0)
        assertTrue("no playback-state event: ${events.names()}", events.named("playback-state").any { it.contains("playing") })
        val now = events.named("now-playing").last { it != "null" }
        assertTrue("now-playing is not this song: $now", now.contains(song.videoId))
        assertTrue("playback errors: ${events.named("playback-error")}", events.named("playback-error").isEmpty())

        // Pause holds the position; the transport answers.
        core.togglePause()
        delay(1_000)
        val held = core.position()
        delay(2_000)
        assertTrue("position moved while paused", core.position() - held < 0.3)
        Log.i(TAG, "events seen: ${events.names()}")
    }

    @Test
    fun b_cipherRunsInQuickJs(): Unit = runBlocking {
        // YouTube's own n-transform, from the live player.js, evaluated by the engine.
        val n = "ZdBm7F3bVh1kLq_xA"
        val t0 = System.currentTimeMillis()
        // The first answer can be "not yet": the cipher needs this player.js's entry from the
        // config registries, which a fresh install fetches in the background right after boot.
        var out = core.debugCipherN(n)
        var waited = 0
        while (out == null && waited < 60) {
            delay(2_000)
            waited += 2
            out = core.debugCipherN(n)
        }
        Log.i(TAG, "n transform: $n -> $out in ${System.currentTimeMillis() - t0} ms")
        assertNotNull("the cipher's JS engine produced no n transform", out)
        assertNotEquals(n, out)
        // What player.js answers when its n function threw inside the engine.
        assertTrue("n transform failed inside player.js: $out", !out!!.startsWith("enhanced_except"))
        assertEquals("the transform is not deterministic", out, core.debugCipherN(n))

        // The signature function, the other half of a ciphered (WEB_REMIX) stream URL.
        val s = "AOq0QJ8wRQIhAJ7XkT3mZ1vY5nQ2bL9cD4eF6gH8iJ0kLmNoPqRsTuVwAiB1xY2zA3bC4dE5fG6hI7jK8lM9nO0pQ1rS2tU3vW4x=="
        val sig = core.debugCipherSignature(s)
        Log.i(TAG, "signature: ${s.length} chars -> $sig")
        assertNotNull("the cipher's JS engine produced no signature", sig)
        assertNotEquals(s, sig)
        assertTrue("signature is not a rearrangement of its input: $sig", sig!!.length in 20..s.length + 8)
    }

    @Test
    fun c_musicVideoDrawsIntoASurface(): Unit = runBlocking {
        // mpv's own video output into an android.view.Surface (here an ImageReader's, as a
        // SurfaceView's would be), the picture being one more track of the playing audio file.
        val reader = ImageReader.newInstance(1280, 720, PixelFormat.RGBA_8888, 3)
        core.setSetting("music_videos", "true")
        assertTrue("mpv refused the surface", SpotlessNative.attachSurface(reader.surface))
        SpotlessNative.surfaceSize(1280, 720)
        core.setVideoVisible(true)

        val song = core.search("Rick Astley Never Gonna Give You Up", false).first()
        val video = JSONObject(song.json).put("video_id", "dQw4w9WgXcQ").put("is_video", true).toString()
        core.play(video)
        assertTrue("no video-ready event: ${events.names()}", until(60) { events.named("video-ready").isNotEmpty() })
        val up = until(60) { core.videoStats().let { it.outputUp && it.width > 0 && it.codec.isNotEmpty() } }
        val stats = core.videoStats()
        Log.i(TAG, "video: $stats, vo ${core.debugMpvProperty("current-vo")}, gpu context ${core.debugMpvProperty("current-gpu-context")}")
        assertTrue("no picture: $stats", up)
        assertEquals("gpu", core.debugMpvProperty("current-vo"))

        // Picture and sound share one clock: both keep moving.
        val p0 = core.position()
        delay(5_000)
        assertTrue("playback stalled with the picture on", core.position() - p0 > 3.5)
        val frame = reader.acquireLatestImage()
        assertNotNull("mpv drew no frame into the surface", frame)
        Log.i(TAG, "frame ${frame!!.width}x${frame.height} drawn, ${core.videoStats().framesDropped} dropped")
        frame.close()

        // The surface goes away (the activity left the screen): the sound plays on.
        core.setVideoVisible(false)
        SpotlessNative.detachSurface()
        reader.close()
        val p1 = core.position()
        delay(3_000)
        assertTrue("sound stopped when the surface was detached", core.position() - p1 > 2.0)
        core.togglePause()
    }
}
