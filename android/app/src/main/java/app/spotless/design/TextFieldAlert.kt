// Not a Swift file: `.alert(title, isPresented:) { TextField(…); Button…; Button… }`, the iOS
// alert with a text field in it (see android/PORTING.md). Same panel as `Alert` in Dialogs.kt.
package app.spotless.design

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * An alert with one text field: `text` / `onTextChange` are the field's binding, `prompt` its
 * placeholder, `fieldTag` its `accessibilityIdentifier`. The keyboard comes up with it and the
 * panel stays clear of it. `onDismiss` runs before the tapped button's action.
 */
@Composable
fun Alert(
    title: String, isPresented: Boolean, onDismiss: () -> Unit,
    text: String, onTextChange: (String) -> Unit, prompt: String = "", fieldTag: String = "alert-field",
    message: String? = null, buttons: List<DialogButton>,
) {
    val dismiss by rememberUpdatedState(onDismiss)
    var mounted by remember { mutableStateOf(false) }
    if (isPresented) mounted = true
    if (!mounted) return
    Overlay {
        val a = remember { Animatable(0f) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(isPresented) {
            if (isPresented) a.animateTo(1f, swiftSpring(0.3, 0.9)) else { a.animateTo(0f, easeOut(0.18)); mounted = false }
        }
        val shown = a.value
        fun close(after: () -> Unit) { scope.launch { a.animateTo(0f, easeOut(0.18)); after() } }
        val backdrop = LocalOverlayBackdrop.current
        val focus = remember { FocusRequester() }
        BackHandler(enabled = isPresented) { close { dismiss(); buttons.firstOrNull { it.role == ButtonRole.cancel }?.action?.invoke() } }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.3f * shown)).pointerInput(Unit) { detectTapGestures { } }.imePadding(),
            contentAlignment = Alignment.Center) {
            Column(
                Modifier.width(300.dp)
                    .graphicsLayer { alpha = shown; scaleX = 1.12f - 0.12f * shown; scaleY = 1.12f - 0.12f * shown }
                    .clip(ContinuousRoundedRectangle(34.dp)).material(backdrop, Material.thin).background(Color(0xFF1E1E1E).copy(alpha = 0.55f))
                    .padding(start = 22.dp, end = 22.dp, top = 24.dp, bottom = 16.dp),
            ) {
                if (title.isNotEmpty()) Text(title, font = Typo.font(17, Typo.Weight.semibold), color = Color.White)
                if (!message.isNullOrEmpty()) {
                    Text(message, Modifier.padding(top = 6.dp), font = Typo.font(15), color = Color.White.copy(alpha = 0.78f))
                }
                Box(Modifier.padding(top = 16.dp).fillMaxWidth().height(44.dp).clip(Capsule).background(Color.White.copy(alpha = 0.08f)).padding(horizontal = 16.dp),
                    contentAlignment = Alignment.CenterStart) {
                    TextField(text, onTextChange, Modifier.fillMaxWidth().testTag(fieldTag), prompt = prompt, font = Typo.font(17), color = Color.White, focus = focus)
                }
                if (isPresented) FocusOnAppear(focus)
                Spacer(Modifier.height(20.dp))
                val ordered = buttons.sortedBy { if (it.role == ButtonRole.cancel) 0 else 1 }
                val pill: @Composable (DialogButton, Modifier) -> Unit = { b, m ->
                    Button({ close { dismiss(); b.action() } }, m.height(48.dp).clip(Capsule).background(Color.White.copy(alpha = 0.12f)), style = PlainButtonStyle) {
                        Text(b.title, font = Typo.font(17, if (b.role == ButtonRole.cancel) Typo.Weight.regular else Typo.Weight.semibold),
                            color = if (b.role == ButtonRole.destructive) Color(0xFFFF453A) else Color.White, lineLimit = 1)
                    }
                }
                if (ordered.size == 2) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { ordered.forEach { pill(it, Modifier.weight(1f)) } }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { ordered.reversed().forEach { pill(it, Modifier.fillMaxWidth()) } }
                }
            }
        }
    }
}
