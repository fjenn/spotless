// Device sync screens (docs/SYNC.md): Settings › Devices, the linking sheet (intro, show a code,
// enter a code, scan a QR, linked), the first-run welcome and the one-time Home hint. State and
// DNS-SD (`NsdManager`) live in app/DeviceSyncStore.kt; the words in core/DeviceSync.kt (`DeviceSyncText`).
// iOS draws the QR with CoreImage and reads it with AVFoundation; here ZXing does both, over CameraX.
package app.spotless.screens

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.spotless.app.ConfirmRequest
import app.spotless.app.DeviceSyncStore
import app.spotless.app.LocalAppModel
import app.spotless.components.Icon
import app.spotless.components.PressScale
import app.spotless.core.CodeEntry
import app.spotless.core.DeviceSyncText
import app.spotless.core.PairingError
import app.spotless.core.nowSecs
import app.spotless.design.Button
import app.spotless.design.stroke
import app.spotless.design.Capsule
import app.spotless.design.ForegroundStyle
import app.spotless.design.Haptics
import app.spotless.design.Motion
import app.spotless.design.Oklab
import app.spotless.design.Palette
import app.spotless.design.ProgressView
import app.spotless.design.Radius
import app.spotless.design.RoundedRectangle
import app.spotless.design.SFSymbol
import app.spotless.design.Space
import app.spotless.design.Text
import app.spotless.design.Typo
import app.spotless.design.opacity
import app.spotless.design.textStyle
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.delay
import java.util.concurrent.Executors

/// The 30 s / 1 s clock the iOS screens get from `TimelineView(.periodic(from: .now, by:))`.
@Composable
private fun periodicNow(seconds: Long): Double {
    var now by remember { mutableStateOf(nowSecs()) }
    LaunchedEffect(seconds) { while (true) { delay(seconds * 1000); now = nowSecs() } }
    return now
}

/// iOS `UIApplication.openSettingsURLString`: this app's page in the system Settings.
private fun openAppSettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {}
}

// MARK: Settings › Devices

@Composable
fun DevicesSection() {
    val app = LocalAppModel.current
    val d = app.devices
    val s = d.status
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.gutter).padding(top = Space.s).padding(bottom = Space.l).testTag("settings-devices"),
        verticalArrangement = Arrangement.spacedBy(Space.m), horizontalAlignment = Alignment.Start) {
        Text("Devices", Modifier.semantics { heading() }, font = Typo.font(18, Typo.Weight.bold))
        Column(Modifier.fillMaxWidth().background(Palette.highlight, RoundedRectangle(Radius.xl)).padding(Space.l),
            verticalArrangement = Arrangement.spacedBy(Space.l), horizontalAlignment = Alignment.Start) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.Top) {
                DeviceTile(linked = s.paired, size = 44.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.Start) {
                    Text(DeviceSyncText.title(s), Modifier.testTag("devices-title"), font = Typo.font(16, Typo.Weight.bold), lineLimit = 2)
                    if (s.paired) {
                        val tick = periodicNow(30)
                        val line = DeviceSyncText.statusLine(s, now = d.nowOverride ?: tick)
                        Row(Modifier.testTag("devices-status"), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(7.dp).background(if (line.startsWith("Synced") || s.syncing) Palette.accent else Palette.dim, CircleShape))
                            Text(line, font = Typo.font(14), color = Palette.meta)
                        }
                        DeviceSyncText.pending(s.pending)?.let { p ->
                            Text(p, font = Typo.font(13), color = Palette.subdued)
                        }
                    } else {
                        Text(DeviceSyncText.notLinkedLine, font = Typo.font(14), color = Palette.subdued)
                    }
                }
                // Spacer(minLength: 0): the HStack still puts its spacing before it.
                Spacer(Modifier.width(0.dp))
            }
            if (s.paired && s.lastError != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.Top) {
                    Icon("warning-circle", size = 18.dp, tint = Palette.negative)
                    Text(DeviceSyncText.errorLine, Modifier.weight(1f), font = Typo.font(13), color = Palette.subdued)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                if (s.paired) {
                    DevicePill(title = if (s.syncing) "Syncing…" else "Sync now", modifier = Modifier.testTag("devices-sync-now"), style = DevicePillStyle.light, busy = s.syncing) { d.syncNow() }
                    DevicePill(title = "Unlink", modifier = Modifier.testTag("devices-unlink"), style = DevicePillStyle.outline) {
                        app.confirm = ConfirmRequest(title = DeviceSyncText.unlinkTitle(s.peers), message = DeviceSyncText.unlinkMessage,
                                                     action = "Unlink") { d.unlink() }
                    }
                } else {
                    DevicePill(title = "Link a device", modifier = Modifier.testTag("devices-link"), style = DevicePillStyle.accent) { d.open() }
                }
            }
        }
    }
}

/// The devices glyph on the brand tile; a small accent check once linked.
@Composable
fun DeviceTile(linked: Boolean = false, size: Dp = 44.dp) {
    Box(Modifier.size(size)) {
        Box(Modifier.matchParentSize().background(Brush.linearGradient(Oklab.gradient(listOf(Palette.accentTile, Palette.accentTileDeep))), RoundedRectangle(size * 0.27f)),
            contentAlignment = Alignment.Center) {
            Icon("devices", size = size * 0.55f, tint = Palette.accentText)
        }
        if (linked) {
            Box(Modifier.align(Alignment.BottomEnd).offset(x = size * 0.12f, y = size * 0.12f).size(size * 0.4f).background(Palette.accent, CircleShape),
                contentAlignment = Alignment.Center) {
                Icon("check", size = size * 0.22f, tint = Color.Black)
                // The 2 pt ring is stroked on the disc's edge: 1 pt outside it.
                Box(Modifier.requiredSize(size * 0.4f + 2.dp).border(2.dp, Palette.highlight, CircleShape))
            }
        }
    }
}

/// `DevicePill.Style`.
enum class DevicePillStyle { accent, light, outline }

/// A compact capsule button (Settings card, Home hint).
@Composable
fun DevicePill(title: String, modifier: Modifier = Modifier, style: DevicePillStyle = DevicePillStyle.accent, busy: Boolean = false, action: () -> Unit) {
    val fg = if (style == DevicePillStyle.outline) Palette.text else Color.Black
    Button(action, modifier, style = PressScale(), enabled = !busy) {
        Row(
            Modifier.height(36.dp).then(when (style) {
                DevicePillStyle.accent -> Modifier.background(Palette.accent, Capsule)
                DevicePillStyle.light -> Modifier.background(Palette.text, Capsule)
                DevicePillStyle.outline -> Modifier.stroke(1.dp, Palette.dim, Capsule)
            }).padding(horizontal = Space.l),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (busy) ProgressView(tint = fg, size = 12.dp) // .controlSize(.mini)
            Text(title, font = Typo.font(14, Typo.Weight.bold), color = fg)
        }
    }
}

// MARK: the linking sheet

@Composable
fun LinkDeviceSheet() {
    val app = LocalAppModel.current
    val d = app.devices
    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxSize().testTag("link-device"), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.s).padding(top = Space.m), verticalAlignment = Alignment.CenterVertically) {
                if (d.step != DeviceSyncStore.Step.intro && d.step != DeviceSyncStore.Step.success) {
                    Button({ d.go(DeviceSyncStore.Step.intro) }, Modifier.semantics { contentDescription = "Back" }.testTag("link-back")) {
                        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("caret-left", size = 22.dp) }
                    }
                }
                Spacer(Modifier.weight(1f))
                Button({ d.closed() }, Modifier.semantics { contentDescription = "Close" }.testTag("link-close")) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon("x", size = 20.dp) }
                }
            }
            // `.transition(.opacity)` under the store's `withAnimation(Motion.spring)`.
            Crossfade(d.step, Modifier.weight(1f).fillMaxWidth().navigationBarsPadding(), animationSpec = Motion.spring(), label = "link-step") { step ->
                Box(Modifier.fillMaxSize().padding(horizontal = Space.xl).padding(bottom = Space.l)) {
                    when (step) {
                        DeviceSyncStore.Step.intro -> LinkIntroStep()
                        DeviceSyncStore.Step.showCode -> ShowCodeStep()
                        DeviceSyncStore.Step.enterCode -> EnterCodeStep()
                        DeviceSyncStore.Step.scan -> ScanCodeStep()
                        DeviceSyncStore.Step.success -> LinkedStep()
                    }
                }
            }
        }
    }
}

/// Mac and phone, side by side (the sheet's and the welcome's picture).
@Composable
private fun DevicesHero(size: Dp = 72.dp) {
    Box(Modifier.height(size * 1.9f), contentAlignment = Alignment.Center) {
        Box(Modifier.requiredSize(size * 2.6f).background(Brush.radialGradient(Oklab.gradient(listOf(Palette.accent.opacity(0.28), Color.Transparent))), CircleShape))
        SFSymbol("laptopcomputer.and.iphone", size = size, tint = Palette.accentText)
    }
}

@Composable
private fun LinkIntroStep() {
    val app = LocalAppModel.current
    val d = app.devices
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        DevicesHero()
        OnboardHeader(title = DeviceSyncText.introTitle, modifier = Modifier.padding(top = Space.l), line = DeviceSyncText.introBody, center = true)
        Spacer(Modifier.weight(1f))
        Column(verticalArrangement = Arrangement.spacedBy(Space.m), horizontalAlignment = Alignment.CenterHorizontally) {
            OnboardPrimaryButton(title = "Show code", modifier = Modifier.testTag("link-show-code")) { d.go(DeviceSyncStore.Step.showCode) }
            OnboardSecondaryButton(title = "Enter code", modifier = Modifier.testTag("link-enter-code")) { d.go(DeviceSyncStore.Step.enterCode) }
            OnboardSecondaryButton(title = "Scan QR code", modifier = Modifier.testTag("link-scan")) { d.go(DeviceSyncStore.Step.scan) }
            Row(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.Top) {
                Icon("wifi-high", size = 16.dp, tint = Palette.subdued)
                Text(DeviceSyncText.localNetworkLine, Modifier.weight(1f, fill = false), font = Typo.font(13), color = Palette.subdued)
            }
        }
    }
}

@Composable
private fun ShowCodeStep() {
    val app = LocalAppModel.current
    val d = app.devices
    // On a short phone (640 dp) the step is taller than the sheet: the QR code gives up the difference
    // instead of the Cancel button being squeezed flat.
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val qrSize = (176.dp - (590.dp - maxHeight).coerceAtLeast(0.dp)).coerceAtLeast(96.dp)
    Column(Modifier.fillMaxSize().testTag("link-show"), verticalArrangement = Arrangement.spacedBy(Space.l), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Enter this code on your other device", Modifier.padding(top = Space.s).semantics { heading() }, font = Typo.font(22, Typo.Weight.bold), textAlign = TextAlign.Center)
        val end = d.codeEnd
        val p = d.shown
        val e = d.error
        if (end != null) {
            Spacer(Modifier.weight(1f))
            CodeEndedView(end = end) { d.showCode() }
            Spacer(Modifier.weight(1f))
        } else if (p != null) {
            Text(DeviceSyncText.code(p.code), Modifier.testTag("link-code").semantics { contentDescription = p.code.toList().joinToString(" ") },
                font = Typo.font(52, Typo.Weight.bold).monospacedDigit(), color = Palette.text, tracking = 4f, lineLimit = 1)
            QRTile(payload = p.qr, size = qrSize)
            // iOS: "Or scan this code with your other iPhone's camera."
            Text("Or scan this code with your other phone's camera.", font = Typo.font(13), color = Palette.subdued, textAlign = TextAlign.Center)
            Spacer(Modifier.weight(1f))
            Column(verticalArrangement = Arrangement.spacedBy(Space.s), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    ProgressView(tint = Palette.accentText)
                    Text("Waiting for your other device…", font = Typo.font(15, Typo.Weight.medium))
                }
                val tick = periodicNow(1)
                val left = p.expiresAt - (d.nowOverride ?: tick)
                Text("Code expires in ${DeviceSyncText.countdown(left)}", font = Typo.font(13).monospacedDigit(), color = Palette.subdued)
            }
            LaunchedEffect(p.code) {
                while (true) {
                    if (d.nowOverride == null && nowSecs() >= p.expiresAt) { d.codeExpired(); return@LaunchedEffect }
                    delay(1000)
                }
            }
        } else if (e != null) {
            Spacer(Modifier.weight(1f))
            PairingErrorRow(error = e)
            OnboardPrimaryButton(title = "Show a new code") { d.showCode() }
            Spacer(Modifier.weight(1f))
        } else {
            Spacer(Modifier.weight(1f))
            ProgressView(tint = Palette.text)
            Spacer(Modifier.weight(1f))
        }
        OnboardSecondaryButton(title = "Cancel", modifier = Modifier.testTag("link-cancel")) { d.go(DeviceSyncStore.Step.intro) }
    }
    }
}

@Composable
private fun CodeEndedView(end: DeviceSyncStore.CodeEnd, again: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.l), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(if (end == DeviceSyncStore.CodeEnd.expired) "clock" else "warning-circle", size = 48.dp, tint = Palette.subdued)
        Text(if (end == DeviceSyncStore.CodeEnd.expired) "This code has expired." else "Too many wrong tries. Show a new code to try again.",
            Modifier.testTag("link-code-ended"), font = Typo.font(17, Typo.Weight.medium), textAlign = TextAlign.Center)
        OnboardPrimaryButton(title = "Show a new code", modifier = Modifier.testTag("link-new-code"), action = again)
    }
}

/// A QR code (ZXing, correction level M, as iOS's CoreImage generator), on a white tile so any camera reads it.
@Composable
fun QRTile(payload: String, size: Dp = 176.dp) {
    val matrix = remember(payload) { QRTile.matrix(payload) }
    Box(Modifier.background(Color.White, RoundedRectangle(18.dp)).padding(12.dp).size(size).testTag("link-qr").semantics { contentDescription = "QR code" }) {
        if (matrix != null) {
            Canvas(Modifier.fillMaxSize()) {
                // .interpolation(.none): whole modules, no smoothing.
                val n = matrix.width
                val cell = this.size.width / n
                for (y in 0 until n) for (x in 0 until n) {
                    if (matrix.get(x, y)) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
                }
            }
        }
    }
}

object QRTile {
    /// The code's modules (one cell each, with CoreImage's one-module quiet zone), null when it can't be encoded.
    fun matrix(text: String): BitMatrix? = try {
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                                                                       EncodeHintType.MARGIN to 1, EncodeHintType.CHARACTER_SET to "UTF-8"))
    } catch (_: Exception) { null }
}

/// The code field takes the keyboard when the step appears. Screenshots (the gallery) turn it
/// off: the keyboard would move the picture (iOS: not under XCTest).
@Volatile var linkCodeAutoFocus = true

@Composable
private fun EnterCodeStep() {
    val app = LocalAppModel.current
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    val d = app.devices
    Column(Modifier.fillMaxSize().testTag("link-enter"), verticalArrangement = Arrangement.spacedBy(Space.l), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Enter the code from your other device", Modifier.padding(top = Space.s).semantics { heading() }, font = Typo.font(22, Typo.Weight.bold), textAlign = TextAlign.Center)
        Box(Modifier.padding(top = Space.s)) {
            CodeBoxes(digits = d.digits, failed = d.error != null)
            // The real field: invisible over the boxes, so a tap focuses it and a long press pastes.
            BasicTextField(
                value = d.digits, onValueChange = { d.typed(it) },
                modifier = Modifier.matchParentSize().focusRequester(focus).testTag("link-code-field").semantics { contentDescription = "Code" },
                textStyle = Typo.font(28).textStyle(Color.Transparent), cursorBrush = SolidColor(Color.Transparent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), singleLine = true,
            )
        }
        val e = d.error
        if (e != null) {
            PairingErrorRow(error = e)
        } else {
            // SwiftUI's `PasteButton`: the clipboard's text goes into the boxes.
            Button({
                val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.primaryClip
                val s = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                if (!s.isNullOrEmpty()) d.typed(s)
            }, style = PressScale()) {
                Row(Modifier.height(34.dp).background(Palette.elevatedHighlight, Capsule).padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    PasteGlyph(Palette.text)
                    Text("Paste", font = Typo.font(17), color = Palette.text)
                }
            }
        }
        Spacer(Modifier.weight(1f))
        OnboardPrimaryButton(title = if (d.busy) "Linking…" else "Link", modifier = Modifier.testTag("link-join"), busy = d.busy, enabled = d.digits.length == 6) { d.join() }
    }
    LaunchedEffect(Unit) {
        if (linkCodeAutoFocus) try { focus.requestFocus() } catch (_: Exception) {}
    }
}

/// SF Symbols' `doc.on.clipboard` (the paste button's glyph; Phosphor's set here has no clipboard).
@Composable
private fun PasteGlyph(tint: Color) {
    Canvas(Modifier.size(18.dp)) {
        val u = size.width / 18f
        val line = Stroke(1.5f * u, cap = StrokeCap.Round)
        // the clipboard behind, its clip, and the sheet in front
        val board = Path().apply {
            moveTo(6.5f * u, 15.5f * u); lineTo(4.5f * u, 15.5f * u)
            quadraticTo(3f * u, 15.5f * u, 3f * u, 14f * u); lineTo(3f * u, 5f * u)
            quadraticTo(3f * u, 3.5f * u, 4.5f * u, 3.5f * u); lineTo(5.5f * u, 3.5f * u)
            moveTo(10.5f * u, 3.5f * u); lineTo(11.5f * u, 3.5f * u)
            quadraticTo(13f * u, 3.5f * u, 13f * u, 5f * u); lineTo(13f * u, 5.5f * u)
        }
        drawPath(board, tint, style = line)
        drawRoundRect(tint, Offset(5.75f * u, 2f * u), Size(4.5f * u, 2.6f * u), androidx.compose.ui.geometry.CornerRadius(1f * u))
        drawRoundRect(tint, Offset(8.5f * u, 7.5f * u), Size(6.5f * u, 8.5f * u), androidx.compose.ui.geometry.CornerRadius(1.3f * u), style = line)
    }
}

/// Six boxes, a gap after the third (the code reads "482 913"); the next box to fill is outlined.
@Composable
fun CodeBoxes(digits: String, failed: Boolean = false) {
    val chars = digits.toList()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0 until 6) {
            val active = i == chars.size && !failed
            Box(Modifier.padding(start = if (i == 3) 10.dp else 0.dp).size(width = 46.dp, height = 58.dp)
                .background(Palette.elevatedHighlight, RoundedRectangle(10.dp))
                .stroke(2.dp, if (failed) Palette.negative else if (active) Palette.accent else Color.Transparent, RoundedRectangle(10.dp)),
                contentAlignment = Alignment.Center) {
                Text(if (i < chars.size) chars[i].toString() else "", font = Typo.font(28, Typo.Weight.bold).monospacedDigit())
            }
        }
    }
}

/// A failed link in plain words, with a way to fix it where there is one.
@Composable
private fun PairingErrorRow(error: PairingError) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(Space.m), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().background(Palette.negative.opacity(0.12), RoundedRectangle(Radius.xl)).padding(Space.m).testTag("link-error"),
            horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.Top) {
            Icon("warning-circle", size = 20.dp, tint = Palette.negative)
            Text(error.message, Modifier.weight(1f), font = Typo.font(15), color = Palette.text)
        }
        if (error.kind == PairingError.Kind.localNetwork) {
            DevicePill(title = "Open Settings", modifier = Modifier.testTag("link-open-settings"), style = DevicePillStyle.light) { openAppSettings(context) }
        }
    }
}

/// `AVAuthorizationStatus`, as far as Android tells them apart: not asked yet, allowed, refused.
private enum class CameraAccess { notDetermined, authorized, denied }

@Composable
private fun ScanCodeStep() {
    val app = LocalAppModel.current
    val context = LocalContext.current
    fun granted() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var access by remember { mutableStateOf(if (granted()) CameraAccess.authorized else CameraAccess.notDetermined) }
    var serial by remember { mutableStateOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        access = if (ok) CameraAccess.authorized else CameraAccess.denied
    }

    val d = app.devices
    Column(Modifier.fillMaxSize().testTag("link-scan-step"), verticalArrangement = Arrangement.spacedBy(Space.l), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Scan the QR code on your other device", Modifier.padding(top = Space.s).semantics { heading() }, font = Typo.font(22, Typo.Weight.bold), textAlign = TextAlign.Center)
        Box(Modifier.size(280.dp).background(Palette.elevatedHighlight, RoundedRectangle(24.dp)), contentAlignment = Alignment.Center) {
            when (access) {
                CameraAccess.authorized -> {
                    if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
                        key(serial) {
                            QRScannerView(Modifier.matchParentSize().clip(RoundedRectangle(24.dp))) { code ->
                                CodeEntry.pairLink(code)?.let { qr -> d.digits = CodeEntry.read(qr).digits; d.join(qr = qr) }
                            }
                        }
                        ViewfinderCorners(Modifier.matchParentSize().padding(28.dp))
                    } else {
                        Text("No camera on this device.", font = Typo.font(15), color = Palette.subdued)
                    }
                }
                CameraAccess.notDetermined -> ProgressView(tint = Palette.text)
                CameraAccess.denied -> {
                    Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.m), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon("camera", size = 36.dp, tint = Palette.subdued)
                        Text("Allow camera access in Settings to scan the code.", font = Typo.font(15), color = Palette.subdued, textAlign = TextAlign.Center)
                        DevicePill(title = "Open Settings", style = DevicePillStyle.light) { openAppSettings(context) }
                    }
                }
            }
            if (d.busy) {
                Box(Modifier.matchParentSize().background(Color.Black.opacity(0.6), RoundedRectangle(24.dp)))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                    ProgressView(tint = Palette.text); Text("Linking…", font = Typo.font(15, Typo.Weight.medium))
                }
            }
        }
        val e = d.error
        if (e != null) {
            PairingErrorRow(error = e)
            DevicePill(title = "Scan again", style = DevicePillStyle.outline) { d.error = null; serial += 1 }
        }
        Spacer(Modifier.weight(1f))
        OnboardSecondaryButton(title = "Enter code") { d.go(DeviceSyncStore.Step.enterCode) }
    }
    LaunchedEffect(Unit) {
        if (access == CameraAccess.notDetermined) {
            try { ask.launch(Manifest.permission.CAMERA) } catch (_: Exception) { access = CameraAccess.denied }
        }
    }
}

/// Accent corner brackets over the camera.
@Composable
private fun ViewfinderCorners(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val l = 34.dp.toPx(); val r = 14.dp.toPx()
        val p = Path()
        val corners = listOf(listOf(0f, 0f, 1f, 1f), listOf(size.width, 0f, -1f, 1f), listOf(0f, size.height, 1f, -1f),
                             listOf(size.width, size.height, -1f, -1f))
        for ((x, y, sx, sy) in corners) {
            p.moveTo(x, y + sy * l)
            p.lineTo(x, y + sy * r)
            p.quadraticTo(x, y, x + sx * r, y)
            p.lineTo(x + sx * l, y)
        }
        drawPath(p, Palette.accent, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
    }
}

/// The camera, reading QR codes (CameraX + ZXing). Calls `onCode` once per appearance.
@Composable
fun QRScannerView(modifier: Modifier = Modifier, onCode: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val code by rememberUpdatedState(onCode)
    val executor = remember { Executors.newSingleThreadExecutor() }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            try { provider?.unbindAll() } catch (_: Exception) {}
            executor.shutdown()
        }
    }
    AndroidView(modifier = modifier.background(Color.Black), factory = { ctx ->
        val view = PreviewView(ctx).apply {
            // A TextureView, so the rounded clip and the sheet's own transform apply to it.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER // .resizeAspectFill
        }
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                val reader = MultiFormatReader().apply { setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE), DecodeHintType.TRY_HARDER to true)) }
                var done = false
                analysis.setAnalyzer(executor) { image ->
                    try {
                        if (!done) {
                            val plane = image.planes[0]
                            val w = plane.rowStride; val h = image.height
                            val bytes = ByteArray(plane.buffer.remaining()).also { plane.buffer.get(it) }
                            val source = PlanarYUVLuminanceSource(bytes, w, bytes.size / w, 0, 0, minOf(image.width, w), minOf(h, bytes.size / w), false)
                            val text = try { reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text } catch (_: Exception) { null } finally { reader.reset() }
                            if (text != null && CodeEntry.pairLink(text) != null) {
                                done = true
                                ContextCompat.getMainExecutor(ctx).execute {
                                    Haptics.success()
                                    try { p.unbindAll() } catch (_: Exception) {}
                                    code(text)
                                }
                            }
                        }
                    } finally { image.close() }
                }
                p.unbindAll()
                p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (_: Exception) {}
        }, ContextCompat.getMainExecutor(ctx))
        view
    })
}

@Composable
private fun LinkedStep() {
    val app = LocalAppModel.current
    val d = app.devices
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        Box(Modifier.height(180.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.requiredSize(240.dp).background(Brush.radialGradient(Oklab.gradient(listOf(Palette.accent.opacity(0.3), Color.Transparent))), CircleShape))
            Box(Modifier.size(96.dp).background(Palette.accent, CircleShape), contentAlignment = Alignment.Center) {
                Icon("check", size = 48.dp, tint = Color.Black)
            }
        }
        OnboardHeader(title = "Linked", modifier = Modifier.padding(top = Space.m).testTag("link-success"), line = DeviceSyncText.successBody, center = true)
        val names = DeviceSyncText.names(d.status.peers.map { it.name })
        if (names.isNotEmpty()) {
            Row(Modifier.padding(top = Space.xl).background(Palette.highlight, Capsule).padding(horizontal = Space.l).padding(vertical = Space.s),
                horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
                DeviceTile(linked = true, size = 32.dp)
                Text(names, font = Typo.font(15, Typo.Weight.bold))
            }
        }
        Spacer(Modifier.weight(1f))
        OnboardPrimaryButton(title = "Done", modifier = Modifier.testTag("link-done")) { d.closed() }
    }
}

// MARK: first run and Home

/// The optional screen after the first-run import: link the Mac now, or not.
@Composable
fun DeviceLinkWelcome() {
    val app = LocalAppModel.current
    val d = app.devices
    ForegroundStyle(Palette.text) {
        Column(Modifier.fillMaxSize().background(Palette.base).statusBarsPadding().navigationBarsPadding().padding(horizontal = Space.xl).testTag("link-welcome"),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(1f))
            DevicesHero(size = 84.dp)
            OnboardHeader(title = DeviceSyncText.welcomeTitle, modifier = Modifier.padding(top = Space.l), line = DeviceSyncText.welcomeLine, center = true)
            // Two spacers below, one above: the picture sits a third of the way down.
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.weight(1f))
            Column(Modifier.padding(bottom = Space.s), verticalArrangement = Arrangement.spacedBy(Space.m), horizontalAlignment = Alignment.CenterHorizontally) {
                OnboardPrimaryButton(title = "Link now", modifier = Modifier.testTag("link-welcome-now")) { d.welcomeLink() }
                OnboardTextButton(title = "Not now", modifier = Modifier.testTag("link-welcome-skip")) { d.welcomeOpen = false }
            }
        }
    }
}

/// Home's one-time nudge (three days in, not linked).
@Composable
fun DeviceLinkHint(modifier: Modifier = Modifier) {
    val app = LocalAppModel.current
    val d = app.devices
    Row(modifier.fillMaxWidth().background(Palette.highlight, RoundedRectangle(Radius.xl)).padding(start = Space.m).padding(end = Space.xs).padding(vertical = Space.m)
        .testTag("home-link-hint"),
        horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
        DeviceTile(size = 40.dp)
        Text(DeviceSyncText.hint, Modifier.weight(1f), font = Typo.font(14, Typo.Weight.medium), color = Palette.text)
        Spacer(Modifier.width(0.dp)) // Spacer(minLength: 0), with the HStack's spacing on both sides
        DevicePill(title = "Link", modifier = Modifier.testTag("home-link-hint-link"), style = DevicePillStyle.accent) { d.dismissHint(); d.open() }
        Button({ d.dismissHint() }, Modifier.semantics { contentDescription = "Close" }.testTag("home-link-hint-close")) {
            Box(Modifier.size(width = 28.dp, height = 36.dp), contentAlignment = Alignment.Center) { Icon("x", size = 16.dp, tint = Palette.subdued) }
        }
    }
    LaunchedEffect(Unit) { d.hintAppeared() }
}
