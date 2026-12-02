// iOS haptics on Android. The Swift `Haptics` enum (Stores.swift) is three calls; each maps to the
// closest predefined vibration effect, so they feel like UIKit's generators on phones with a
// good actuator and degrade to a short buzz on the rest.
//
//   UIImpactFeedbackGenerator(.light / .soft)  -> EFFECT_TICK
//   UIImpactFeedbackGenerator(.medium / .rigid)-> EFFECT_CLICK
//   UIImpactFeedbackGenerator(.heavy)          -> EFFECT_HEAVY_CLICK
//   UISelectionFeedbackGenerator               -> EFFECT_TICK
//   UINotificationFeedbackGenerator(.error)    -> EFFECT_DOUBLE_CLICK
//   (.success -> EFFECT_CLICK, .warning -> EFFECT_HEAVY_CLICK)
package app.spotless.design

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

object Haptics {
    /** `UIImpactFeedbackGenerator.FeedbackStyle`. */
    enum class Style { light, medium, heavy, soft, rigid }

    @Volatile private var vibrator: Vibrator? = null

    /** Called by `SpotlessTheme`; safe to call again. */
    fun install(context: Context) {
        if (vibrator != null) return
        val app = context.applicationContext
        vibrator = if (Build.VERSION.SDK_INT >= 31) {
            (app.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION") app.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private fun play(effect: Int, fallbackMs: Long) {
        val v = vibrator ?: return
        try {
            if (Build.VERSION.SDK_INT >= 29) v.vibrate(VibrationEffect.createPredefined(effect))
            else v.vibrate(VibrationEffect.createOneShot(fallbackMs, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Throwable) {
        }
    }

    fun impact(style: Style = Style.medium) = when (style) {
        Style.light, Style.soft -> play(2 /* EFFECT_TICK */, 8)
        Style.medium, Style.rigid -> play(0 /* EFFECT_CLICK */, 14)
        Style.heavy -> play(5 /* EFFECT_HEAVY_CLICK */, 22)
    }

    fun selection() = play(2, 6)
    /** Spotify pairs a failure toast ("Can't play this right now") with the error buzz. */
    fun error() = play(1 /* EFFECT_DOUBLE_CLICK */, 30)
    fun success() = play(0, 14)
    fun warning() = play(5, 22)
}
