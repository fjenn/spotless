// Port of the desktop `ui/src/lib/eq-curve.ts`: the RBJ Audio EQ Cookbook biquads FFmpeg's
// lowshelf/equalizer/highshelf use (and `crates/player/src/dsp.rs`), so the curve on screen is the
// curve the player applies. Presets are `dsp::PRESETS` (fitted to Apple Music's EQ curves).
package app.spotless.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object EQ {
    enum class Kind { lowshelf, peaking, highshelf; val rawValue: String get() = name }
    data class Band(val kind: Kind, val freq: Double, val q: Double)
    data class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double)

    /// Spotify's six bands (`dsp::EQ_BANDS`).
    val bands: List<Band> = listOf(
        Band(Kind.lowshelf, 60.0, 0.7), Band(Kind.peaking, 150.0, 1.0), Band(Kind.peaking, 400.0, 1.0),
        Band(Kind.peaking, 1000.0, 1.0), Band(Kind.peaking, 2400.0, 1.0), Band(Kind.highshelf, 15000.0, 0.7),
    )
    const val maxDb = 12.0
    const val rate = 48000.0
    const val fMin = 20.0
    const val fMax = 20000.0

    /// `dsp::PRESETS`, same order and values.
    val presets: List<Pair<String, List<Double>>> = listOf(
        "Flat" to listOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
        "Acoustic" to listOf(5.8, 3.5, 0.8, 0.7, 5.0, 3.5),
        "Bass Booster" to listOf(6.0, 3.6, 1.2, -0.2, 0.0, 0.0),
        "Bass Reducer" to listOf(-6.0, -3.6, -1.2, 0.2, 0.0, 0.0),
        "Classical" to listOf(5.1, 3.7, -0.3, -2.5, 2.2, 5.8),
        "Dance" to listOf(5.1, 4.7, -0.8, 2.7, 6.0, 0.5),
        "Deep" to listOf(5.5, 1.4, 1.4, 3.1, -1.3, -7.2),
        "Electronic" to listOf(4.9, 1.8, -2.5, 1.7, 1.5, 7.5),
        "Hip-Hop" to listOf(5.6, 2.7, 0.3, -1.4, 1.4, 4.5),
        "Jazz" to listOf(4.3, 2.4, -0.1, -2.3, 1.7, 5.8),
        "Latin" to listOf(4.9, 0.4, -0.8, -1.7, -0.3, 6.9),
        "Loudness" to listOf(6.6, 0.6, -1.8, 0.8, -2.9, 2.3),
        "Lounge" to listOf(-3.1, -0.7, 3.3, 2.4, -1.2, 1.7),
        "Piano" to listOf(3.2, 0.3, 3.2, 0.0, 5.2, 5.3),
        "Pop" to listOf(-1.7, -0.1, 3.1, 3.6, 0.4, -2.3),
        "R&B" to listOf(4.2, 6.6, -2.5, -2.1, 4.0, 5.7),
        "Rock" to listOf(5.5, 3.2, -0.1, -1.8, 2.5, 7.0),
        "Small Speakers" to listOf(6.0, 3.6, 1.1, 0.5, -2.8, -6.6),
        "Spoken Word" to listOf(-3.2, -0.1, 1.9, 3.4, 5.3, 0.4),
        "Treble Booster" to listOf(0.0, 0.0, -0.1, 0.2, 4.2, 8.6),
        "Treble Reducer" to listOf(0.0, 0.0, 0.1, -0.2, -4.2, -8.6),
        "Vocal Booster" to listOf(-2.2, -3.1, 3.6, 2.9, 2.2, -2.1),
    )

    fun biquad(kind: Kind, freq: Double, q: Double, gainDb: Double, rate: Double = EQ.rate): Biquad {
        val A = 10.0.pow(gainDb / 40)
        val w0 = 2 * PI * freq / rate
        val c = cos(w0)
        val alpha = sin(w0) / (2 * q)
        val b0: Double; val b1: Double; val b2: Double; val a0: Double; val a1: Double; val a2: Double
        if (kind == Kind.peaking) {
            b0 = 1 + alpha * A; b1 = -2 * c; b2 = 1 - alpha * A
            a0 = 1 + alpha / A; a1 = -2 * c; a2 = 1 - alpha / A
        } else {
            val k = 2 * sqrt(A) * alpha
            val s = if (kind == Kind.lowshelf) 1.0 else -1.0
            b0 = A * (A + 1 - s * (A - 1) * c + k)
            b1 = s * 2 * A * (A - 1 - s * (A + 1) * c)
            b2 = A * (A + 1 - s * (A - 1) * c - k)
            a0 = A + 1 + s * (A - 1) * c + k
            a1 = -s * 2 * (A - 1 + s * (A + 1) * c)
            a2 = A + 1 + s * (A - 1) * c - k
        }
        return Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    /// |H(e^jw)| in dB.
    fun magnitudeDb(c: Biquad, freq: Double, rate: Double = EQ.rate): Double {
        val w = 2 * PI * freq / rate
        val c1 = cos(w); val s1 = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
        val nr = c.b0 + c.b1 * c1 + c.b2 * c2
        val ni = -(c.b1 * s1 + c.b2 * s2)
        val dr = 1 + c.a1 * c1 + c.a2 * c2
        val di = -(c.a1 * s1 + c.a2 * s2)
        return 10 * log10((nr * nr + ni * ni) / (dr * dr + di * di))
    }

    /// Summed response of all bands at `freq` (cascaded biquads: dB adds).
    fun responseDb(gains: List<Double>, freq: Double, bands: List<Band> = EQ.bands): Double {
        var sum = 0.0
        for ((i, b) in bands.withIndex()) {
            val g = if (i < gains.size) gains[i] else 0.0
            if (g != 0.0) sum += magnitudeDb(biquad(b.kind, b.freq, b.q, g), freq)
        }
        return sum
    }

    fun logFrequencies(n: Int = 200): List<Double> {
        val lo = ln(fMin); val hi = ln(fMax)
        return (0 until n).map { exp(lo + (hi - lo) * it.toDouble() / (n - 1).toDouble()) }
    }

    fun freqToX(f: Double): Double = (ln(f) - ln(fMin)) / (ln(fMax) - ln(fMin))
    fun xToFreq(x: Double): Double = exp(ln(fMin) + x * (ln(fMax) - ln(fMin)))

    /// The player's automatic pre-gain (`dsp::auto_preamp`), for display.
    fun autoPreamp(gains: List<Double>): Double {
        val peak = logFrequencies(241).maxOfOrNull { responseDb(gains, it) } ?: 0.0
        val p = -max(0.0, peak)
        return (max(p, -maxDb) * 100).rounded() / 100 + 0.0
    }

    /// Clamp to ±12 and round to 0.1 dB, like the player.
    fun clamp(g: Double): Double {
        if (!g.isFinite()) return 0.0
        return (max(-maxDb, min(maxDb, g)) * 10).rounded() / 10 + 0.0
    }

    /// The preset these gains are (within 0.05 dB), if any.
    fun presetName(gains: List<Double>): String? =
        presets.firstOrNull { p -> p.second.zip(gains).all { (a, b) -> abs(a - b) < 0.05 } }?.first

    /// "60Hz", "1KHz", "2.4KHz": Spotify's axis labels.
    fun freqLabel(f: Double): String {
        if (f >= 1000) {
            val k = (f / 100).rounded() / 10
            return if (k == k.rounded()) "${k.toInt()}KHz" else "${k}KHz"
        }
        return "${f.toInt()}Hz"
    }
}
