// Speed & pitch for music (the desktop's TempoPitchDialog): pick a ready-made sound, or set tempo,
// pitch and reverb yourself. Every change applies when the finger lifts; nothing waits for Done.
// Episodes keep their own speed sheet (Podcasts.kt `SpeedSheet`).
package app.spotless.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.spotless.app.LocalAppModel
import app.spotless.components.Icon
import app.spotless.components.PressScale
import app.spotless.core.PlaybackEffects
import app.spotless.core.Reverb
import app.spotless.design.Button
import app.spotless.design.stroke
import app.spotless.design.Capsule
import app.spotless.design.Divider
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.LocalDismiss
import app.spotless.design.Palette
import app.spotless.design.PlainButtonStyle
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.ScrollView
import app.spotless.design.Slider
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Toggle
import app.spotless.design.Typo
import app.spotless.design.opacity
import java.util.Locale
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

@Composable
fun EffectsSheet() {
    val app = LocalAppModel.current
    val dismiss = LocalDismiss.current
    /// A slider mid-drag; committed on release.
    var speedDraft by remember { mutableStateOf<Double?>(null) }
    var pitchDraft by remember { mutableStateOf<Double?>(null) }
    var wetDraft by remember { mutableStateOf<Double?>(null) }

    val e: PlaybackEffects = app.effects

    @Composable
    fun label(t: String, modifier: Modifier = Modifier) {
        Text(t, modifier.semantics { heading() }, font = Typo.font(16, Typo.Weight.bold))
    }

    @Composable
    fun valueRow(title: String, value: String, changed: Boolean, reset: (() -> Unit)? = null) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
            Text(title, font = Typo.font(15, Typo.Weight.bold))
            Spacer(Modifier.weight(1f))
            if (reset != null) {
                Button(reset, Modifier.alpha(if (changed) 1f else 0f), enabled = changed) {
                    Text("Reset", font = Typo.font(13, Typo.Weight.bold), color = Palette.accentText)
                }
            }
            Box(Modifier.background(Palette.tintedHighlight, RoundedRectangle(Radius.m)).padding(vertical = 3.dp).widthIn(min = 64.dp), contentAlignment = Alignment.Center) {
                Text(value, font = Typo.font(14, Typo.Weight.bold).monospacedDigit())
            }
        }
    }

    /// The slider's ends in words, and "Normal" marked where it sits.
    @Composable
    fun scale(low: String, high: String, normalAt: Double) {
        FontStyle(Typo.font(11), Palette.subdued) {
            Box(Modifier.fillMaxWidth().height(22.dp).clearAndSetSemantics { }) {
                Text(low, Modifier.align(Alignment.TopStart).offset(y = 4.dp))
                Text(high, Modifier.align(Alignment.TopEnd).offset(y = 4.dp))
                // `.fixedSize().position(x: g.size.width * normalAt, y: 10)`
                Column(
                    Modifier.matchParentSize().layout { m, c ->
                        val p = m.measure(Constraints())
                        layout(c.maxWidth, c.maxHeight) {
                            p.place((c.maxWidth * normalAt - p.width / 2.0).roundToInt(), (10.dp.toPx() - p.height / 2f).roundToInt())
                        }
                    },
                    verticalArrangement = Arrangement.spacedBy(1.dp), horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.size(width = 1.dp, height = 4.dp).background(Palette.subdued.opacity(0.5)))
                    Text("Normal")
                }
            }
        }
    }

    /// A room's tail as bars over 3.6 s, so a hall reads longer than a room at a glance.
    @Composable
    fun tail(decay: Double, on: Boolean) {
        Row(Modifier.height(14.dp).clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(1.5.dp), verticalAlignment = Alignment.Bottom) {
            for (i in 0 until 7) {
                val h = max(2.0, 14 * max(0.0, 1 - i * 0.5 / (decay * 1.25)).pow(1.6))
                Box(Modifier.size(width = 2.dp, height = h.dp).background(if (on) Palette.accent else Palette.subdued.opacity(0.4), Capsule))
            }
        }
    }

    // MARK: presets

    @Composable
    fun presets() {
        Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
            for (pair in PlaybackEffects.presets.chunked(2)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    for (p in pair) {
                        val on = e.sameSound(p.effects)
                        val shape = RoundedRectangle(Radius.l)
                        Button({ Haptics.selection(); app.setEffects(p.effects) },
                            Modifier.weight(1f).testTag("effects-preset-${p.id}").semantics { selected = on },
                            style = PressScale(scale = 0.98f)) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 72.dp)
                                    .background(if (on) Palette.accent.opacity(0.12) else Palette.tinted, shape)
                                    .stroke(1.5.dp, if (on) Palette.accent else Color.Transparent, shape)
                                    .padding(Space.m),
                                horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.Top,
                            ) {
                                Icon(p.icon, fill = on, size = 20.dp, tint = if (on) Palette.accent else Palette.subdued)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(p.title, font = Typo.font(14, Typo.Weight.bold), lineLimit = 1)
                                    Text(p.hint, font = Typo.font(12), color = Palette.subdued, lineLimit = 2, textAlign = TextAlign.Start)
                                }
                                // Spacer(minLength: 0): the HStack still puts its spacing before it.
                                Spacer(Modifier.width(0.dp))
                            }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }

    // MARK: sliders

    @Composable
    fun tempo() {
        val v = speedDraft ?: e.speed
        Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            valueRow("Tempo", if (v == 1.0) "Normal" else String.format(Locale.US, "%.2f×", v), changed = e.speed != 1.0, reset = {
                app.setEffects(e.copy(speed = 1.0))
            })
            Slider(value = v, onValueChange = { speedDraft = (it * 20).rounded() / 20 }, range = 0.5..2.0, step = 0.05, tint = Palette.accent,
                modifier = Modifier.testTag("effects-tempo").semantics { contentDescription = "Tempo" }) { editing ->
                val d = speedDraft
                if (!editing && d != null) { speedDraft = null; app.setEffects(e.copy(speed = d)) }
            }
            scale("Slower", "Faster", normalAt = (1 - 0.5) / 1.5)
            if (v != 1.0 && app.player.duration > 0) {
                Text("This song lasts ${EffectsSheet.clock(app.player.duration / v)}", font = Typo.font(12), color = Palette.subdued)
            }
        }
    }

    @Composable
    fun pitch() {
        val v = (pitchDraft ?: e.semitones.toDouble()).toInt()
        Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            valueRow("Pitch", if (v == 0) "Normal" else EffectsSheet.signed(v), changed = e.semitones != 0, reset = {
                app.setEffects(e.copy(semitones = 0))
            })
            Slider(value = v.toDouble(), onValueChange = { pitchDraft = it.rounded() }, range = -12.0..12.0, step = 1.0, tint = Palette.accent,
                modifier = Modifier.testTag("effects-pitch").semantics {
                    contentDescription = "Pitch"
                    stateDescription = if (v == 0) "Normal" else "${EffectsSheet.signed(v)} semitones"
                }) { editing ->
                val d = pitchDraft
                if (!editing && d != null) { pitchDraft = null; app.setEffects(e.copy(semitones = d.toInt())) }
            }
            scale("Lower", "Higher", normalAt = 0.5)
        }
    }

    @Composable
    fun reverb() {
        Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            Toggle(isOn = e.reverb.enabled, onChange = { on -> app.setEffects(e.copy(reverb = e.reverb.copy(enabled = on))) },
                modifier = Modifier.testTag("effects-reverb"), tint = Palette.accent) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Reverb", font = Typo.font(15, Typo.Weight.bold))
                    Text("Make it sound like it's playing in a room.", font = Typo.font(12), color = Palette.subdued)
                }
            }
            if (e.reverb.enabled) {
                Text("Room", font = Typo.font(12, Typo.Weight.bold), color = Palette.subdued)
                Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    for ((rowIndex, row) in Reverb.rooms.chunked(3).withIndex()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                            for ((j, name) in row.withIndex()) {
                                val i = rowIndex * 3 + j
                                val on = e.reverb.preset == i + 1
                                val shape = RoundedRectangle(Radius.m)
                                Button({ Haptics.selection(); app.setEffects(e.copy(reverb = e.reverb.inRoom(i + 1))) },
                                    Modifier.weight(1f).testTag("effects-room-${i + 1}").semantics { selected = on }, style = PlainButtonStyle) {
                                    ForegroundStyle(if (on) Palette.text else Palette.subdued) {
                                        Row(
                                            Modifier.fillMaxWidth().background(if (on) Palette.accent.opacity(0.12) else Palette.tinted, shape)
                                                .stroke(1.5.dp, if (on) Palette.accent else Color.Transparent, shape)
                                                .height(36.dp).padding(horizontal = Space.s),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            tail(Reverb.roomDecays[i], on = on)
                                            Text(name, Modifier.weight(1f), font = Typo.font(12, Typo.Weight.medium), lineLimit = 1, minimumScaleFactor = 0.8f)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                val wet = wetDraft ?: e.reverb.wet.toDouble()
                valueRow("Amount", "${wet.toInt()}%", changed = false)
                Slider(value = wet, onValueChange = { wetDraft = it.rounded() }, range = 0.0..100.0, step = 1.0, tint = Palette.accent,
                    modifier = Modifier.semantics { contentDescription = "Reverb amount" }) { editing ->
                    val d = wetDraft
                    if (!editing && d != null) { wetDraft = null; app.setEffects(e.copy(reverb = e.reverb.copy(wet = d.toInt()))) }
                }
            }
        }
    }

    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("effects-sheet")) {
            Column(Modifier.padding(horizontal = Space.gutter).padding(top = Space.xl).padding(bottom = Space.m), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text("Speed & pitch", Modifier.semantics { heading() }, font = Typo.font(18, Typo.Weight.bold))
                Text("Applies to every song you play, until you change it back or restart the app.", font = Typo.font(13), color = Palette.subdued)
            }
            ScrollView(Modifier.weight(1f)) {
                Column(Modifier.padding(horizontal = Space.gutter).padding(bottom = Space.l), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    label("Presets")
                    presets()
                    label("Adjust", Modifier.padding(top = Space.l))
                    Column(Modifier.background(Palette.tinted, RoundedRectangle(Radius.l))) {
                        tempo()
                        Divider()
                        pitch()
                        Divider()
                        reverb()
                    }
                }
            }
            Row(Modifier.padding(horizontal = Space.gutter).padding(vertical = Space.m), verticalAlignment = Alignment.CenterVertically) {
                val original = e == PlaybackEffects.original
                Button({ Haptics.selection(); app.setEffects(PlaybackEffects.original) },
                    Modifier.testTag("effects-reset").alpha(if (original) 0.4f else 1f), style = PlainButtonStyle, enabled = !original) {
                    Box(Modifier.stroke(1.dp, Palette.dim, Capsule).height(36.dp).padding(horizontal = Space.l), contentAlignment = Alignment.Center) {
                        Text("Reset all", font = Typo.button)
                    }
                }
                Spacer(Modifier.weight(1f))
                Button({ dismiss() }, Modifier.testTag("effects-done"), style = PlainButtonStyle) {
                    Box(Modifier.background(Color.White, Capsule).height(36.dp).padding(horizontal = Space.xl), contentAlignment = Alignment.Center) {
                        Text("Done", font = Typo.button, color = Color.Black)
                    }
                }
            }
        }
    }
}

object EffectsSheet {
    fun signed(n: Int): String = if (n > 0) "+$n" else if (n < 0) "−${-n}" else "0"

    fun clock(secs: Double): String {
        val s = secs.rounded().toInt()
        val h = s / 3600; val m = (s % 3600) / 60; val ss = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, ss) else String.format(Locale.US, "%d:%02d", m, ss)
    }
}
