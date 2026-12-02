// Not a Swift file: SwiftUI's `Toggle` as iOS 26 draws it (measured on the Settings snapshots): the
// switch is a 63 x 28 pt capsule with a 37 x 24 pt knob. Not a Material control. `Slider` is in Slider.kt.
package app.spotless.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** The switch alone (`Toggle` with `.labelsHidden()`). `.tint(c)` → `tint`; `.disabled(b)` → `enabled = !b`. */
@Composable
fun Switch(isOn: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, tint: Color = Color(hex = "#30d158"), enabled: Boolean = true) {
    val x by animateFloatAsState(if (isOn) 1f else 0f, swiftSpring(0.3, 0.8), label = "switch")
    // Off, the track is not a colour of its own: UIKit lightens whatever is behind it (+53 per channel,
    // measured on #121212 pages and on the lighter sheet cards alike). On, it is the tint.
    val on by animateFloatAsState(if (isOn) 1f else 0f, easeInOut(0.2), label = "switchTrack")
    Box(
        modifier.alpha(if (enabled) 1f else 0.5f).size(width = 63.dp, height = 28.dp).clip(Capsule)
            .drawBehind {
                if (on < 1f) drawRect(Color(red = 53, green = 53, blue = 56).copy(alpha = 1f - on), blendMode = BlendMode.Plus)
                if (on > 0f) drawRect(tint.copy(alpha = tint.alpha * on))
            }
            .toggleable(isOn, remember { MutableInteractionSource() }, indication = null, enabled = enabled, role = Role.Switch) {
                Haptics.impact(Haptics.Style.light)
                onChange(it)
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.offset(x = 2.dp + 22.dp * x).size(width = 37.dp, height = 24.dp).shadow(2.dp, Capsule).background(Color.White, Capsule))
    }
}

/**
 * `Toggle(isOn:) { label }`: the label on the left, taking the room; the switch on the right,
 * centred on it.
 */
@Composable
fun Toggle(isOn: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, tint: Color = Color(hex = "#30d158"), enabled: Boolean = true,
           label: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).alpha(if (enabled) 1f else 0.5f)) { label() }
        // UISwitch draws 2 pt past its trailing layout edge.
        Switch(isOn, onChange, Modifier.offset(x = 2.dp), tint, enabled)
    }
}
