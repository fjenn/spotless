// The pure rules behind the shell (ports of PlayerChromeRuleTests, ParityGaps2Tests #9 and
// ParityPortTests' lyrics timing label).
package app.spotless.shell

import app.spotless.core.Lyrics
import org.junit.Assert.assertEquals
import org.junit.Test

class ShellRuleTests {
    /// #8: commit past 30 % of the width or on a flick; otherwise spring back; never past an end.
    @Test fun testArtSwipeCommitRule() {
        val w = 342f
        fun d(x: Float, predicted: Float? = null, v: Float = 0f, prev: Boolean = true, next: Boolean = true): Int =
            NPArtwork.decide(translation = x, predicted = predicted ?: x, velocity = v, width = w, hasPrevious = prev, hasNext = next)
        assertEquals("past 30 % to the left: next", 1, d(-110f))
        assertEquals("past 30 % to the right: previous track", -1, d(110f))
        assertEquals("short of 30 %: spring back", 0, d(-90f))
        assertEquals(0, d(90f))
        assertEquals("a fast flick commits early", 1, d(-40f, v = -900f))
        assertEquals(-1, d(40f, v = 900f))
        assertEquals("a throw heading well past commits", 1, d(-40f, predicted = -300f))
        assertEquals("a twitch isn't a flick", 0, d(-5f, v = -900f))
        assertEquals("end of the queue: rubber-band back", 0, d(-200f, next = false))
        assertEquals("start of the queue: rubber-band back", 0, d(200f, prev = false))
        assertEquals("flicking back the other way cancels", 0, d(-60f, v = 900f))
    }

    /// spotless-publik #8: with animations off, the closed player lay invisible over the app and took
    /// every touch. Closed, it is always a full screen down.
    @Test fun testClosedPlayerIsOutOfTheWay() {
        for (still in listOf(false, true)) for (drag in listOf(0f, 300f)) {
            assertEquals("reduceMotion=$still", 2000, coverOffset(open = false, away = 1f, drag = drag, height = 2000f, reduceMotion = still))
        }
        assertEquals(0, coverOffset(open = true, away = 0f, drag = 0f, height = 2000f, reduceMotion = false))
        assertEquals(1000, coverOffset(open = false, away = 0.5f, drag = 0f, height = 2000f, reduceMotion = false))
        assertEquals("fades in place", 0, coverOffset(open = false, away = 0.5f, drag = 0f, height = 2000f, reduceMotion = true))
        assertEquals("follows the finger", 300, coverOffset(open = true, away = 0f, drag = 300f, height = 2000f, reduceMotion = true))
        assertEquals("not above the top", 0, coverOffset(open = true, away = 0f, drag = -50f, height = 2000f, reduceMotion = true))
    }

    @Test fun testOfflineBarText() {
        assertEquals("No internet connection", OfflineBanner.text(offlineMode = false))
        assertEquals("Offline mode is on", OfflineBanner.text(offlineMode = true))
    }

    /// 9. The desktop's attribution line.
    @Test fun testLyricsAttribution() {
        val l = Lyrics(source = "Source: LRCLIB", provider = "lrclib", synced = true, instrumental = false, lines = emptyList())
        assertEquals("Lyrics provided by LRCLIB", lyricsAttribution(l))
        val bare = Lyrics(source = "", provider = "youtube", synced = false, instrumental = false, lines = emptyList())
        assertEquals("Lyrics provided by youtube", lyricsAttribution(bare))
    }

    @Test fun testLyricsTimingLabel() {
        assertEquals("+0.5 s", LyricsMenu.secs(500))
        assertEquals("-1.5 s", LyricsMenu.secs(-1500))
    }

    @Test fun testTimecode() {
        assertEquals("0:00", timecode(0.0))
        assertEquals("4:59", timecode(299.9))
        assertEquals("1:02:05", timecode(3725.0))
    }
}
