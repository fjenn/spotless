// The pure view logic of the media screens: the stats calendar (ParityGapsTests.swift), show notes
// (PodcastSnapshotTests.swift `testShowNotesLinks`) and the small formatters.
package app.spotless.screens

import androidx.compose.ui.text.LinkAnnotation
import app.spotless.core.CorePair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.Date
import java.util.GregorianCalendar
import java.util.TimeZone

class MediaScreensTests {
    // MARK: stats calendar (ui/src/lib/stats.ts)

    private val cal: Calendar get() = GregorianCalendar(TimeZone.getTimeZone("Europe/Berlin")).apply { clear() }
    private fun date(y: Int, m: Int, d: Int, h: Int = 12): Date = cal.apply { set(y, m - 1, d, h, 0) }.time

    @Test fun testRangeStartCountsToday() {
        val now = date(2026, 3, 10)
        assertEquals(date(2026, 3, 4, 0).time / 1000, StatsMath.rangeStart(StatsRange.week, now = now, calendar = cal))
        assertEquals(date(2026, 2, 9, 0).time / 1000, StatsMath.rangeStart(StatsRange.month, now = now, calendar = cal))
        assertEquals(date(2025, 4, 1, 0).time / 1000, StatsMath.rangeStart(StatsRange.year, now = now, calendar = cal))
        assertEquals(0L, StatsMath.rangeStart(StatsRange.all, now = now, calendar = cal))
    }

    @Test fun testBarsFillGapsAndGoMonthlyForAYear() {
        val now = date(2026, 1, 2)
        val week = StatsMath.bars(listOf(CorePair("2025-12-28", 60), CorePair("2026-01-02", 120)), StatsRange.week, now = now, calendar = cal)
        assertEquals(listOf("2025-12-27", "2025-12-28", "2025-12-29", "2025-12-30", "2025-12-31", "2026-01-01", "2026-01-02"), week.map { it.key })
        assertEquals(listOf(0, 60, 0, 0, 0, 0, 120), week.map { it.secs })
        val year = StatsMath.bars(listOf(CorePair("2025-12-28", 60), CorePair("2025-12-30", 40)), StatsRange.year, now = now, calendar = cal)
        assertEquals(12, year.size)
        assertEquals("2025-02", year.first().key)
        assertEquals(100, year.first { it.key == "2025-12" }.secs)
        // All time: days while the history is short, months once it's past ~3 months.
        assertEquals("2025-12-30", StatsMath.bars(listOf(CorePair("2025-12-30", 5)), StatsRange.all, now = now, calendar = cal).first().key)
        assertEquals("2025-06", StatsMath.bars(listOf(CorePair("2025-06-30", 5)), StatsRange.all, now = now, calendar = cal).first().key)
    }

    @Test fun testListenedChangeBusiestHeatDayparts() {
        assertTrue(StatsMath.listened(0).contains("0"))
        assertFalse(StatsMath.listened(4 * 3600 + 12 * 60).isEmpty())
        assertNull(StatsMath.change(100, null))
        assertNull(StatsMath.change(100, 0))
        assertEquals(50, StatsMath.change(150, 100))
        assertEquals(-50, StatsMath.change(50, 100))
        val hours = MutableList(168) { 0 }
        assertNull(StatsMath.busiest(hours))
        hours[5 * 24 + 22] = 2500 // Friday 10 pm
        hours[1 * 24 + 8] = 1000  // Monday 8 am
        hours[2 * 24 + 8] = 1000  // Tuesday 8 am
        hours[3 * 24 + 8] = 1000  // Wednesday 8 am: 8 am wins by hour, Friday by day
        val b = StatsMath.busiest(hours)
        assertEquals(5, b?.day)
        assertEquals(8, b?.hour)
        assertEquals(0, StatsMath.heat(0, 100))
        assertEquals(1, StatsMath.heat(1, 100))
        assertEquals(4, StatsMath.heat(100, 100))
        val parts = StatsMath.dayparts(hours)
        assertEquals(2500, parts[StatsMath.Daypart.night])
        assertEquals(3000, parts[StatsMath.Daypart.morning])
        assertEquals(StatsMath.Daypart.night, StatsMath.Daypart.of(hour = 2))
        assertEquals(StatsMath.Daypart.evening, StatsMath.Daypart.of(hour = 17))
    }

    // Not in the Swift tests (Swift Charts picks the axis there): the marks the iOS snapshot shows.
    @Test fun testChartAxisMatchesTheSnapshot() {
        assertEquals(listOf(0.0, 25.0, 50.0, 75.0), ChartAxis.yTicks(70.0))
        assertEquals(listOf(0.0), ChartAxis.yTicks(0.0))
        val us = GregorianCalendar(TimeZone.getTimeZone("Europe/Berlin")).apply { firstDayOfWeek = Calendar.SUNDAY }
        val bars = StatsMath.bars(emptyList(), StatsRange.month, now = date(2026, 11, 16), calendar = cal)
        assertEquals(listOf("2026-10-18", "2026-10-25", "2026-11-01", "2026-11-08", "2026-11-15"),
            ChartAxis.xTicks(bars, monthly = false, desiredCount = 5, calendar = us).map { bars[it].key })
        val year = StatsMath.bars(emptyList(), StatsRange.year, now = date(2026, 11, 16), calendar = cal)
        assertEquals(6, ChartAxis.xTicks(year, monthly = true, desiredCount = 6, calendar = us).size)
    }

    // MARK: show notes

    /// Show notes: timestamps become seek links, other links stay links.
    @Test fun testShowNotesLinks() {
        val a = showNotes("""Intro <a href="#t=90" data-seek="90">1:30</a> and <a href="https://x.com/a">site</a><br>Line &amp; more""")
        val links = a.getLinkAnnotations(0, a.length).map { (it.item as LinkAnnotation.Url).url }
        assertEquals(listOf("encore-seek://90", "https://x.com/a"), links)
        assertEquals("Intro 1:30 and site\nLine & more", a.text)
        assertEquals("Intro 1:30 and site Line & more", plainText("""<p>Intro <a href="#t=90">1:30</a> and site<br/>Line &amp;   more</p>"""))
    }

    @Test fun testLabels() {
        assertEquals(listOf("0.5x", "0.8x", "1x", "1.2x", "1.5x", "1.8x", "2x", "2.5x", "3x"), SpeedSheet.rates.map(::speedLabel))
        assertEquals("+3", EffectsSheet.signed(3))
        assertEquals("−3", EffectsSheet.signed(-3))
        assertEquals("0", EffectsSheet.signed(0))
        assertEquals("5:15", EffectsSheet.clock(315.2))
        assertEquals("1:02:05", EffectsSheet.clock(3725.0))
    }

    /// A search YouTube doesn't answer is asked again after 5, 10, 20, 40 s, then every minute.
    @Test fun testSearchIsAskedAgainEveryMinuteAtMost() {
        assertEquals(listOf(5L, 10L, 20L, 40L, 60L, 60L, 60L), generateSequence(SearchWait.first) { SearchWait.next(it) }.take(7).map { it / 1000 }.toList())
    }
}
