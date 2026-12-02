// Stream ios-p2: Settings › Media quality and Data Saver, wired to the core. The core has one
// streaming setting, `quality` (the desktop's AUTO | LOW | NORMAL | HIGH | VERY_HIGH; it has no idea
// what network it's on). The phone does: Spotify's separate Wi-Fi and Cellular choices (and Data Saver) are kept
// as phone settings, and this resolves them against the live network into the core's `quality`
// whenever either one changes. A change drops the cached stream URLs and the primed next track
// (`quality_changed`), so the next song already plays at the new quality.
// iOS watches `NWPathMonitor`; Android the default network through `ConnectivityManager`.
package app.spotless.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.spotless.core.SettingKey
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

class StreamQuality {
    data class Choice(val id: String, val title: String, val core: String)

    private val scope = mainScope()
    private var app: WeakReference<AppModel>? = null
    private var monitor: ConnectivityManager.NetworkCallback? = null
    var onCellular = false
        private set
    /// The phone has a network at all. Off, video is off (`VideoStore.allowed`) and a
    /// downloaded episode plays its sound alone.
    var online by mutableStateOf(true)
        private set

    fun attach(app: AppModel) {
        this.app = WeakReference(app)
        apply()
        if (monitor != null) return
        val cm = AppEnvironment.context?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val m = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val cell = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) || caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                update(cell = cell, up = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
            }
            override fun onLost(network: Network) { update(cell = null, up = false) }
        }
        // Needs ACCESS_NETWORK_STATE in the manifest; without it the quality follows the settings alone.
        try { cm.registerDefaultNetworkCallback(m); monitor = m } catch (_: Throwable) {}
    }

    private fun update(cell: Boolean?, up: Boolean) {
        scope.launch {
            if (online != up) online = up
            if (cell == null || onCellular == cell) return@launch
            onCellular = cell
            apply()
        }
    }

    /// Push the resolved quality to the core if it differs from what the core has.
    fun apply() {
        val s = app?.get()?.settings ?: return
        val want = coreQuality(cellular = onCellular,
                               wifi = s.string(SettingKey.streamQuality, default = "auto"),
                               cell = s.string(SettingKey.cellularQuality, default = "auto"),
                               dataSaver = s.bool(SettingKey.dataSaver))
        if (s.values["quality"] != want) s.set("quality", want)
    }

    companion object {
        val shared = StreamQuality()

        /// The desktop's five choices (Settings › Audio quality), for Wi-Fi and cellular alike. The
        /// core's `quality` gets the desktop's value for each (`LOW` | `NORMAL` | `HIGH` |
        /// `VERY_HIGH`; the core's `streaming_quality` plays Low and Normal at its low tier).
        val choices: List<Choice> = listOf(
            Choice("auto", "Automatic", "AUTO"),
            Choice("low", "Low", "LOW"),
            Choice("normal", "Normal", "NORMAL"),
            Choice("high", "High", "HIGH"),
            Choice("very_high", "Very high", "VERY_HIGH"),
        )

        /// The stored choice as one of `choices`; anything else is Automatic.
        fun normalized(v: String?): String = if (choices.any { it.id == v }) v!! else "auto"

        /// The core's `quality` for a network and the three settings. Automatic is the desktop's
        /// `AUTO`, except on cellular, where it saves data (`LOW`).
        fun coreQuality(cellular: Boolean, wifi: String, cell: String, dataSaver: Boolean): String {
            if (dataSaver) return "LOW"
            val pick = normalized(if (cellular) cell else wifi)
            if (pick == "auto" && cellular) return "LOW"
            return choices.first { it.id == pick }.core
        }
    }
}
