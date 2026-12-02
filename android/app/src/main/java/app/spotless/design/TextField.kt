// Not a Swift file: SwiftUI's `TextField` and `@FocusState` for Compose (see android/PORTING.md).
// No Material: a bare `BasicTextField` in the inherited font and colour, the prompt drawn while it
// is empty, the app's accent as the caret, the Return key's label, and focus as a value the view
// can read and set (`focused.value = false` puts the keyboard away, as on iOS).
package app.spotless.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign

/** `@FocusState private var focused: Bool`: read `value`, or set it to move the keyboard. */
@Stable
class FocusState {
    var value by mutableStateOf(false)
    internal val requester = FocusRequester()
}

@Composable
fun rememberFocusState(): FocusState = remember { FocusState() }

/** `.submitLabel(…)`. */
enum class SubmitLabel(internal val ime: ImeAction) {
    `return`(ImeAction.Default), done(ImeAction.Done), search(ImeAction.Search), go(ImeAction.Go), next(ImeAction.Next), send(ImeAction.Send)
}

/** iOS's placeholder grey (`.placeholderText` in dark mode). */
val PlaceholderText = Color(0xFFEBEBF5).copy(alpha = 0.3f)

/**
 * SwiftUI's `TextField("Prompt", text: $text)`. `prompt: Text(p).foregroundStyle(c)` → `prompt` +
 * `promptColor`; `.font` → `font`; `.foregroundStyle` → `color`; `.multilineTextAlignment` →
 * `textAlign`; `.tint(c)` → `tint` (the caret; the app's accent unless set); `.focused($f)` →
 * `focused` (a [FocusState]) or `focus` (a bare `FocusRequester`); `.submitLabel(.done).onSubmit { }`
 * → `submitLabel` + `onSubmit` (a one-line field then gives up the keyboard, as on iOS);
 * `.autocorrectionDisabled()` / `.textInputAutocapitalization(.never)` / `.keyboardType(.URL)` →
 * `autocorrectionDisabled` / `autocapitalization` / `keyboardType`; `axis: .vertical` +
 * `.lineLimit(1...4)` → `lineLimit = 1..4` (it grows; Return adds a line). As on iOS the caret
 * starts at the end of text set from outside.
 */
@Composable
fun TextField(
    text: String,
    onTextChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    prompt: String = "",
    promptColor: Color = PlaceholderText,
    font: Typo.Font = LocalFont.current,
    color: Color = LocalContentColor.current,
    tint: Color = Palette.accent,
    textAlign: TextAlign = TextAlign.Start,
    focused: FocusState? = null,
    focus: FocusRequester? = null,
    submitLabel: SubmitLabel = SubmitLabel.`return`,
    onSubmit: () -> Unit = {},
    autocorrectionDisabled: Boolean = false,
    autocapitalization: KeyboardCapitalization = KeyboardCapitalization.Sentences,
    keyboardType: KeyboardType = KeyboardType.Text,
    lineLimit: IntRange? = null,
) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val requester = focused?.requester ?: focus ?: remember { FocusRequester() }
    var hasFocus by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    if (value.text != text) value = TextFieldValue(text, TextRange(text.length))

    val want = focused?.value
    LaunchedEffect(want) {
        if (want == true && !hasFocus) {
            try { requester.requestFocus() } catch (_: IllegalStateException) {}
            keyboard?.show()
        } else if (want == false && hasFocus) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }

    val single = lineLimit == null || lineLimit.last <= 1
    BasicTextField(
        value = value,
        onValueChange = { v ->
            // A one-line SwiftUI field submits on Return and never takes a line break.
            val next = if (single && '\n' in v.text) v.copy(text = v.text.replace("\n", "")) else v
            val changed = next.text != value.text
            value = next
            if (changed) onTextChange(next.text)
        },
        modifier = modifier.focusRequester(requester).onFocusChanged {
            hasFocus = it.isFocused
            if (focused != null && focused.value != it.isFocused) focused.value = it.isFocused
        },
        textStyle = font.textStyle(color).copy(textAlign = textAlign),
        singleLine = single,
        minLines = if (single) 1 else lineLimit!!.first,
        maxLines = if (single) 1 else lineLimit!!.last,
        cursorBrush = SolidColor(tint),
        keyboardOptions = KeyboardOptions(
            capitalization = autocapitalization, autoCorrectEnabled = !autocorrectionDisabled,
            keyboardType = keyboardType, imeAction = if (single) submitLabel.ime else ImeAction.Default,
        ),
        keyboardActions = KeyboardActions(onAny = {
            onSubmit()
            if (single) { focusManager.clearFocus(); keyboard?.hide() }
        }),
        decorationBox = { inner ->
            Box(contentAlignment = when (textAlign) { TextAlign.Center -> Alignment.Center; TextAlign.End -> Alignment.CenterEnd; else -> Alignment.CenterStart }) {
                if (value.text.isEmpty() && prompt.isNotEmpty()) Text(prompt, font = font, color = promptColor, lineLimit = 1, textAlign = textAlign)
                inner()
            }
        },
    )
}

/** `.onAppear { focused = true }`: focus the field once it is on screen. */
@Composable
fun FocusOnAppear(focus: FocusRequester) {
    LaunchedEffect(focus) { runCatching { focus.requestFocus() } }
}
