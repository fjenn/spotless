// EQ math parity with the desktop `ui/src/lib/eq-curve.ts` (reference values computed by running
// that file with node).
package app.spotless.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EqCurveTests {
    @Test fun testResponseMatchesDesktop() {
        val rock = listOf(5.5, 3.2, -0.1, -1.8, 2.5, 7.0)
        assertEquals(3.341028255582845, EQ.responseDb(rock, freq = 60.0), 1e-9)
        assertEquals(-1.2404339258862822, EQ.responseDb(rock, freq = 1000.0), 1e-9)
        assertEquals(3.5253194994573342, EQ.responseDb(rock, freq = 15000.0), 1e-9)
        assertEquals(6.0, EQ.responseDb(listOf(0.0, 0.0, 6.0, 0.0, 0.0, 0.0), freq = 400.0), 1e-9)
    }

    @Test fun testAutoPreampMatchesDesktop() {
        assertEquals(-6.79, EQ.autoPreamp(listOf(5.5, 3.2, -0.1, -1.8, 2.5, 7.0)), 1e-9)
        assertEquals(0.0, EQ.autoPreamp(listOf(-6.0, -3.6, -1.2, 0.2, 0.0, 0.0)), 0.0)
    }

    @Test fun testPresetRoundTripAndClamp() {
        for ((name, gains) in EQ.presets) assertEquals(name, EQ.presetName(gains))
        assertNull(EQ.presetName(listOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0)))
        assertEquals(12.0, EQ.clamp(13.0), 0.0)
        assertEquals(-3.1, EQ.clamp(-3.14), 0.0)
        assertEquals("2.4KHz", EQ.freqLabel(2400.0))
        assertEquals("1KHz", EQ.freqLabel(1000.0))
        assertEquals("60Hz", EQ.freqLabel(60.0))
    }
}
