// SwiftUI's `.alert`, `.confirmationDialog` and `Menu` for Compose, drawn the way iOS 26 draws them
// in dark mode (glass panels, pill buttons, SF-sized type in Figtree), never as Material dialogs.
// They live in the `OverlayHost`, above sheets.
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** `ButtonRole`. */
enum class ButtonRole { cancel, destructive }

/** A `Button("Title", role:) { action }` inside an alert or confirmation dialog. */
data class DialogButton(val title: String, val role: ButtonRole? = null, val action: () -> Unit = {})

private val systemRed = Color(0xFFFF453A)
private val panelTint = Color(0xFF1E1E1E).copy(alpha = 0.55f)

@Composable
private fun Presented(isPresented: Boolean, content: @Composable (shown: Float, close: (after: () -> Unit) -> Unit) -> Unit) {
    var mounted by remember { mutableStateOf(false) }
    if (isPresented) mounted = true
    if (!mounted) return
    Overlay {
        val a = remember { Animatable(0f) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(isPresented) {
            if (isPresented) a.animateTo(1f, swiftSpring(0.3, 0.9)) else { a.animateTo(0f, easeOut(0.18)); mounted = false }
        }
        content(a.value) { after -> scope.launch { a.animateTo(0f, easeOut(0.18)); after() } }
    }
}

/**
 * `.alert(title, isPresented:) { buttons } message: { Text(m) }`. `onDismiss` is the binding's
 * setter (`isPresented = false` / `app.confirm = nil`); it runs before the tapped button's action.
 */
@Composable
fun Alert(title: String, isPresented: Boolean, onDismiss: () -> Unit, message: String? = null, buttons: List<DialogButton>) {
    val dismiss by rememberUpdatedState(onDismiss)
    Presented(isPresented) { shown, close ->
        val backdrop = LocalOverlayBackdrop.current
        BackHandler(enabled = isPresented) { close { dismiss(); buttons.firstOrNull { it.role == ButtonRole.cancel }?.action?.invoke() } }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.3f * shown)).pointerInput(Unit) { detectTapGestures { } },
            contentAlignment = Alignment.Center) {
            Column(
                Modifier.width(300.dp)
                    .graphicsLayer { alpha = shown; scaleX = 1.12f - 0.12f * shown; scaleY = 1.12f - 0.12f * shown }
                    .clip(ContinuousRoundedRectangle(34.dp)).material(backdrop, Material.thin).background(panelTint)
                    .padding(start = 22.dp, end = 22.dp, top = 24.dp, bottom = 16.dp),
            ) {
                if (title.isNotEmpty()) Text(title, font = Typo.font(17, Typo.Weight.semibold), color = Color.White)
                if (!message.isNullOrEmpty()) {
                    Text(message, Modifier.padding(top = 6.dp), font = Typo.font(15), color = Color.White.copy(alpha = 0.78f))
                }
                Spacer(Modifier.height(20.dp))
                // Two buttons sit side by side (cancel first); more stack.
                val ordered = buttons.sortedBy { if (it.role == ButtonRole.cancel) 0 else 1 }
                val pill: @Composable (DialogButton, Modifier) -> Unit = { b, m ->
                    Button({ close { dismiss(); b.action() } }, m.height(48.dp).clip(Capsule).background(Color.White.copy(alpha = 0.12f)), style = PlainButtonStyle) {
                        Text(b.title, font = Typo.font(17, if (b.role == ButtonRole.cancel) Typo.Weight.regular else Typo.Weight.semibold),
                            color = if (b.role == ButtonRole.destructive) systemRed else Color.White, lineLimit = 1)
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

/**
 * `.confirmationDialog(title, isPresented:, titleVisibility: .visible) { buttons }`: the iOS action
 * sheet, a floating panel at the bottom. A tap outside (or back) cancels.
 */
@Composable
fun ConfirmationDialog(title: String, isPresented: Boolean, onDismiss: () -> Unit, titleVisible: Boolean = false, message: String? = null, buttons: List<DialogButton>) {
    val dismiss by rememberUpdatedState(onDismiss)
    Presented(isPresented) { shown, close ->
        val backdrop = LocalOverlayBackdrop.current
        val cancel = { close { dismiss(); buttons.firstOrNull { it.role == ButtonRole.cancel }?.action?.invoke() } }
        BackHandler(enabled = isPresented) { cancel() }
        var h by remember { mutableStateOf(0) }
        val nav = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.3f * shown)).pointerInput(Unit) { detectTapGestures { cancel() } },
            contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp + nav).fillMaxWidth().onSizeChanged { h = it.height }
                    .offset { IntOffset(0, ((1f - shown) * (h + 60.dp.toPx())).roundToInt()) }
                    .clip(ContinuousRoundedRectangle(34.dp)).material(backdrop, Material.thin).background(panelTint)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (titleVisible && title.isNotEmpty() || !message.isNullOrEmpty()) {
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (titleVisible && title.isNotEmpty()) Text(title, font = Typo.font(13, Typo.Weight.semibold), color = Color(0xFF98989F), textAlign = TextAlign.Center)
                        if (!message.isNullOrEmpty()) Text(message, font = Typo.font(13), color = Color(0xFF98989F), textAlign = TextAlign.Center)
                    }
                    Divider(Modifier.padding(horizontal = 16.dp))
                }
                for (b in buttons.sortedBy { if (it.role == ButtonRole.cancel) 1 else 0 }) {
                    Button({ close { dismiss(); b.action() } }, Modifier.fillMaxWidth().height(54.dp), style = PlainButtonStyle) {
                        Text(b.title, font = Typo.font(17, if (b.role == ButtonRole.cancel) Typo.Weight.semibold else Typo.Weight.regular),
                            color = if (b.role == ButtonRole.destructive) systemRed else Color.White, lineLimit = 1)
                    }
                }
            }
        }
    }
}

// MARK: Menu

/** The rows of a `Menu { … }`. */
class MenuScope internal constructor() {
    internal sealed interface Item
    internal class Action(val title: String, val icon: String?, val systemImage: String?, val role: ButtonRole?, val checked: Boolean, val disabled: Boolean, val action: () -> Unit) : Item
    internal class Sub(val title: String, val icon: String?, val systemImage: String?, val items: List<Item>) : Item
    internal data object Separator : Item
    internal class Header(val title: String) : Item
    internal val items = ArrayList<Item>()

    /** `Button { } label: { Label(title, systemImage:) }`. `icon` is a Phosphor name (`Icon(name:)`), `systemImage` an SF Symbol name. */
    fun Button(title: String, icon: String? = null, systemImage: String? = null, role: ButtonRole? = null, checked: Boolean = false, disabled: Boolean = false, action: () -> Unit) {
        items.add(Action(title, icon, systemImage, role, checked, disabled, action))
    }
    /** A nested `Menu(title) { … }`. */
    fun Menu(title: String, icon: String? = null, systemImage: String? = null, content: MenuScope.() -> Unit) {
        items.add(Sub(title, icon, systemImage, MenuScope().apply(content).items))
    }
    /** `Divider()` / the gap between `Section`s. */
    fun Divider() { items.add(Separator) }
    /** `Section("Title") { … }`. */
    fun Section(title: String? = null, content: MenuScope.() -> Unit) {
        if (items.isNotEmpty()) items.add(Separator)
        if (title != null) items.add(Header(title))
        content()
    }
}

/**
 * SwiftUI's `Menu { items } label: { label }`: a tap on the label opens the iOS pull-down menu
 * next to it (glass panel, growing out of the label), with nested menus opening in place.
 */
@Composable
fun Menu(modifier: Modifier = Modifier, content: MenuScope.() -> Unit, label: @Composable () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Offset.Zero) }
    var anchorSize by remember { mutableStateOf(IntSize.Zero) }
    Box(modifier.onGloballyPositioned { anchor = it.positionInRoot(); anchorSize = it.size }
        .onTapGesture { Haptics.selection(); open = true }) { label() }
    Presented(open) { shown, close ->
        val host = LocalOverlayHost.current!!
        val backdrop = LocalOverlayBackdrop.current
        val density = LocalDensity.current
        var stack by remember { mutableStateOf(listOf<MenuScope.Sub>()) }
        val rootItems = MenuScope().apply(content).items
        val items = stack.lastOrNull()?.items ?: rootItems
        var size by remember { mutableStateOf(IntSize.Zero) }
        BackHandler(enabled = open) { if (stack.isNotEmpty()) stack = stack.dropLast(1) else close { open = false } }
        Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { close { open = false } } }) {
            val margin = with(density) { 12.dp.toPx() }
            val gap = with(density) { 8.dp.toPx() }
            val below = anchor.y + anchorSize.height + gap + size.height <= host.size.height - margin
            val x = (if (anchor.x + anchorSize.width / 2 > host.size.width / 2) anchor.x + anchorSize.width - size.width else anchor.x)
                .coerceIn(margin, (host.size.width - size.width - margin).coerceAtLeast(margin))
            val y = if (below) anchor.y + anchorSize.height + gap else (anchor.y - gap - size.height).coerceAtLeast(margin)
            val originX = if (size.width > 0) ((anchor.x + anchorSize.width / 2 - x) / size.width).coerceIn(0f, 1f) else 0.5f
            Column(
                Modifier.offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                    .onSizeChanged { size = it }
                    .graphicsLayer {
                        alpha = shown.coerceIn(0f, 1f); val s = 0.4f + 0.6f * shown; scaleX = s; scaleY = s
                        transformOrigin = TransformOrigin(originX, if (below) 0f else 1f)
                    }
                    .widthIn(min = 220.dp, max = 280.dp).width(250.dp)
                    .heightIn(max = with(density) { (host.size.height * 0.7f).toDp() })
                    .clip(ContinuousRoundedRectangle(24.dp)).material(backdrop, Material.thin).background(panelTint)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
            ) {
                stack.lastOrNull()?.let { sub ->
                    MenuRow(sub.title, "caret-left", null, Color.White, bold = true) { stack = stack.dropLast(1) }
                    Divider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                }
                for (item in items) when (item) {
                    is MenuScope.Separator -> Divider(Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                    is MenuScope.Header -> Text(item.title, Modifier.padding(horizontal = 18.dp, vertical = 6.dp), font = Typo.font(13, Typo.Weight.semibold), color = Color(0xFF98989F))
                    is MenuScope.Sub -> MenuRow(item.title, item.icon, item.systemImage, Color.White, trailing = "caret-right") { stack = stack + item }
                    is MenuScope.Action -> MenuRow(item.title, if (item.checked) "check" else item.icon, if (item.checked) null else item.systemImage,
                        if (item.role == ButtonRole.destructive) systemRed else Color.White, disabled = item.disabled) {
                        Haptics.selection()
                        close { open = false; item.action() }
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuRow(title: String, icon: String?, systemImage: String?, color: Color, bold: Boolean = false, trailing: String? = null, disabled: Boolean = false, action: () -> Unit) {
    val tint = if (disabled) color.copy(alpha = 0.35f) else color
    Button(action, Modifier.fillMaxWidth().heightIn(min = 44.dp), style = MenuRowStyle, enabled = !disabled) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            // iOS 26 puts the glyph on the leading side, in a fixed column.
            Box(Modifier.width(30.dp), contentAlignment = Alignment.CenterStart) {
                if (icon != null) PhosphorGlyph("ph-$icon", 20.dp, tint = tint)
                else if (systemImage != null) SFSymbol(systemImage, size = 16.dp, tint = tint)
            }
            Text(title, Modifier.weight(1f), font = Typo.font(17, if (bold) Typo.Weight.semibold else Typo.Weight.regular), color = tint, lineLimit = 2)
            if (trailing != null) PhosphorGlyph("ph-$trailing", 16.dp, tint = Color(0xFF98989F))
        }
    }
}

private object MenuRowStyle : ButtonStyle {
    @Composable override fun body(isPressed: Boolean): Modifier = Modifier.background(if (isPressed) Color.White.copy(alpha = 0.12f) else Color.Transparent)
}
