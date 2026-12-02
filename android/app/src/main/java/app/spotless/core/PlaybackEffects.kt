// Tempo, pitch and reverb for music (`set_playback_params {speed, semitones, reverb}`), the Mac's
// TempoPitchDialog. The presets and rooms mirror the desktop's `ui/src/lib/effect-presets.ts`
// (a UI table there too); the core applies whatever it is sent.
package app.spotless.core

import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlin.math.abs

/// `player::Reverb`, camelCase on the wire.
@Serializable
data class Reverb(
    @Required val enabled: Boolean = false,
    /// 1...6: small / medium / large room, medium / large hall, plate.
    @Required val preset: Int = 3,
    @Required val dry: Int = 100,
    @Required val wet: Int = 25,
    @Required val decay: Double = 1.1,
    @Required val preDelay: Int = 0,
    @Required val damping: Int = 8000,
    @Required val reflections: Int = 100,
) {
    /// Reverb on, in `room` at its natural length: picking a room undoes a decay fine-tune.
    fun inRoom(room: Int): Reverb = copy(enabled = true, preset = room, decay = roomDecays[room - 1])

    companion object {
        /// The rooms in `player::REVERB_PRESETS` order, and each one's natural length.
        val rooms = listOf("Small room", "Medium room", "Large room", "Medium hall", "Large hall", "Plate")
        val roomDecays: List<Double> = listOf(0.4, 0.7, 1.1, 1.8, 3.2, 1.8)
    }
}

/// The `playback-params` event; older payloads carry only the speed.
@Serializable
data class PlaybackEffects(
    @Required val speed: Double = 1.0,
    val semitones: Int = 0,
    val reverb: Reverb = Reverb(),
) {
    val isOriginal: Boolean get() = sameSound(original)

    /// What you hear: a switched-off reverb's settings make no difference to it.
    fun sameSound(o: PlaybackEffects): Boolean {
        if (!(abs(speed - o.speed) < 0.001 && semitones == o.semitones && reverb.enabled == o.reverb.enabled)) return false
        return !reverb.enabled || reverb == o.reverb
    }

    data class Preset(val id: String, val title: String, val hint: String, val icon: String, val effects: PlaybackEffects)

    companion object {
        val original = PlaybackEffects()

        /// One-tap sounds. Slowed and nightcore shift pitch with speed the way a record does.
        val presets: List<Preset> = run {
            val slowed = Reverb().inRoom(4).copy(wet = 40)
            val nightcore = Reverb().inRoom(6).copy(wet = 15, decay = 1.2, preDelay = 20)
            listOf(
                Preset("original", "Original", "The song as it was released", "music-note", original),
                Preset("slowed", "Slowed + reverb", "Slower and deeper, in a big room", "moon",
                       PlaybackEffects(speed = 0.85, semitones = -3, reverb = slowed)),
                Preset("nightcore", "Nightcore", "Faster and higher, with a touch of reverb", "sparkle",
                       PlaybackEffects(speed = 1.2, semitones = 3, reverb = nightcore)),
                Preset("practice", "Practice", "Slower, in the same key", "timer",
                       PlaybackEffects(speed = 0.75)),
                Preset("hall", "Concert hall", "As if it were playing live", "users-three",
                       PlaybackEffects(reverb = Reverb().inRoom(5))),
            )
        }
    }
}
