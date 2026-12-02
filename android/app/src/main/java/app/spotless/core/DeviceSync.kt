// Device sync (docs/SYNC.md): the core's status and pairing shapes and the pure wording/logic the
// screens use (DeviceSyncText, PairingError, CodeEntry). The words match the Mac's
// (`ui/src/lib/devices.ts`) with Mac and phone swapped. (The real core's calls are in
// RealCoreClient.kt, the mock's answers in the mock's files.)
package app.spotless.core

import kotlinx.serialization.Serializable
import java.net.URLDecoder
import kotlin.math.ceil
import kotlin.math.max

// MARK: models (docs/SYNC.md §7)

@Serializable
data class SyncPeer(
    val id: String,
    val name: String,
    val platform: String,
    /// Seconds since 1970.
    val lastSeen: Double,
    val lan: Boolean,
)

@Serializable
data class SyncPairing(
    val code: String,
    /// The `spotless://pair?…` payload to draw as a QR.
    val qr: String,
    /// Seconds since 1970.
    val expiresAt: Double,
)

/// `sync_start_pairing`.
@Serializable
data class SyncPairingStart(val code: String, val qr: String, val expiresAt: Double, val port: Int, val addrs: List<String>) {
    val pairing: SyncPairing get() = SyncPairing(code = code, qr = qr, expiresAt = expiresAt)
}

@Serializable
data class SyncRelay(val enabled: Boolean, val ok: Boolean? = null)

@Serializable
data class SyncStatus(
    val paired: Boolean,
    val deviceId: String,
    val deviceName: String,
    val platform: String,
    val pairId: String? = null,
    val peers: List<SyncPeer>,
    /// This device's changes not yet delivered to any peer.
    val pending: Int,
    /// Seconds since 1970.
    val lastSync: Double? = null,
    val lastError: String? = null,
    val relay: SyncRelay,
    val lanPort: Int? = null,
    val pairing: SyncPairing? = null,
    val syncing: Boolean,
    val active: Boolean,
) {
    companion object {
        val unlinked = SyncStatus(paired = false, deviceId = "", deviceName = "Android", platform = "android", pairId = null, peers = emptyList(),
                                  pending = 0, lastSync = null, lastError = null, relay = SyncRelay(enabled = true, ok = null),
                                  lanPort = null, pairing = null, syncing = false, active = true)
    }
}

// MARK: wording and logic (pure; DeviceSyncTests)

object DeviceSyncText {
    /// The kind of device you'd link from here.
    const val other = "Mac"

    fun menuTitle(paired: Boolean): String = if (paired) "Linked devices" else "Link your $other"

    const val notLinked = "Not linked"
    const val notLinkedLine = "Link your $other to keep your library, playlists, history, podcasts and settings in sync."
    const val errorLine = "Can't reach your other device or the sync service right now. Changes will go through when it's back."
    const val unlinkMessage = "Your devices stop syncing. Everything stays on both devices."
    const val introTitle = "Link your $other"
    const val introBody = "Open Spotless on your $other and go to Settings › Devices › Link a device. Then show a code on one device and enter it on the other."
    // iOS: "Spotless will ask to find devices on your local network. Allow it so your devices can link."
    // Android asks nothing: devices are found over the Wi-Fi the phone is on.
    const val localNetworkLine = "Spotless finds your devices over Wi-Fi. Keep both on the same Wi-Fi so they can link."
    const val successBody = "Everything now stays in sync between your devices: library, playlists, history, podcasts and settings. Downloads stay on each device."
    const val welcomeTitle = "Using Spotless on your $other too?"
    const val welcomeLine = "Link them to keep everything in sync."
    const val hint = "Have Spotless on your $other? Link it to keep everything in sync."

    /// "A", "A and B", "A, B and 2 more".
    fun names(names: List<String>): String = when (names.size) {
        0 -> ""
        1 -> names[0]
        2 -> "${names[0]} and ${names[1]}"
        else -> "${names[0]}, ${names[1]} and ${names.size - 2} more"
    }

    fun title(s: SyncStatus): String {
        if (!s.paired) return notLinked
        val n = names(s.peers.map { it.name })
        return if (n.isEmpty()) "Linked" else "Linked with $n"
    }

    /// "Syncing…", "Synced 2 min ago", "Waiting for connection".
    fun statusLine(s: SyncStatus, now: Double): String {
        if (s.syncing) return "Syncing…"
        if (s.lastError != null) return "Waiting for connection"
        s.lastSync?.let { return "Synced " + ago(now - it) }
        return "Waiting for connection"
    }

    fun ago(secs: Double): String {
        val s = max(0, secs.toInt())
        if (s < 60) return "just now"
        if (s < 3600) return "${s / 60} min ago"
        if (s < 86400) return "${s / 3600} h ago"
        val d = s / 86400
        return if (d == 1) "1 day ago" else "$d days ago"
    }

    fun pending(n: Int): String? = if (n <= 0) null else if (n == 1) "1 change waiting to sync" else "${n.formatted()} changes waiting to sync"

    /// "4:59".
    fun countdown(secondsLeft: Double): String {
        val s = max(0, ceil(secondsLeft).toInt())
        return "${s / 60}:" + String.format(java.util.Locale.US, "%02d", s % 60)
    }

    /// "482 913".
    fun code(code: String): String {
        if (code.length != 6) return code
        return "${code.take(3)} ${code.takeLast(3)}"
    }

    fun unlinkTitle(peers: List<SyncPeer>): String {
        val n = names(peers.map { it.name })
        return if (n.isEmpty()) "Unlink this device?" else "Unlink $n?"
    }
}

/// A failed link, in plain words.
data class PairingError(val kind: Kind, val message: String) {
    enum class Kind { wrongCode, lastTry, expired, badCode, unreachable, localNetwork, other }

    companion object {
        val localNetwork = PairingError(Kind.localNetwork, "Spotless can't reach your Wi-Fi network. Turn on Wi-Fi and join the same network as your other device.") // iOS points at its Local Network switch; Android has none
        val unreachable = PairingError(Kind.unreachable, "Your devices can't see each other. Make sure both are on the same Wi-Fi.")

        /// The core's error (`wrong_code:2`, `not_pairing`, `no_host`, an io error) as a sentence.
        fun from(raw: String): PairingError {
            val r = raw.trim()
            val l = r.lowercase()
            if (l.startsWith("wrong_code:")) {
                val n = l.removePrefix("wrong_code:").toIntOrNull()
                if (n != null) {
                    if (n <= 0) {
                        return PairingError(Kind.lastTry, "That code didn't match, and that was the last try. Show a new code on your other device.")
                    }
                    return PairingError(Kind.wrongCode, "That code didn't match. $n ${if (n == 1) "try" else "tries"} left.")
                }
            }
            if (l == "wrong_code" || l == "pake") return PairingError(Kind.wrongCode, "That code didn't match.")
            if (l == "not_pairing") return PairingError(Kind.expired, "This code has expired. Show a new code on your other device.")
            if (l == "bad_code") return PairingError(Kind.badCode, "Enter all 6 digits.")
            if (l.contains("os error 65") || l.contains("no route to host")) return localNetwork
            val unreachableWords = listOf("no_host", "timeout", "timed out", "closed", "refused", "unreachable", "os error 60", "os error 61",
                                          "os error 64", "network is down", "host is down")
            if (unreachableWords.any { l.contains(it) }) return unreachable
            return PairingError(Kind.other, "Couldn't link your devices. Try again.")
        }
    }
}

/// What was typed or pasted into the code boxes.
object CodeEntry {
    data class Read(val digits: String, val qr: String?)

    /// Digits (at most 6), or a whole `spotless://pair` link (its code as the digits).
    fun read(raw: String): Read {
        val qr = pairLink(raw)
        if (qr != null) {
            val code = qr.substringAfter('?', "").split('&')
                .firstOrNull { it.substringBefore('=') == "code" }
                ?.substringAfter('=', "")
                ?.let { try { URLDecoder.decode(it, "UTF-8") } catch (_: Exception) { it } } ?: ""
            return Read(code.filter { it.isDigit() }.take(6), qr)
        }
        return Read(raw.filter { it in '0'..'9' }.take(6), null)
    }

    /// The first `spotless://pair?…` (or `encore://pair?…`) link in `text`, as `spotless://`.
    fun pairLink(text: String): String? {
        for (scheme in listOf("spotless://pair?", "encore://pair?")) {
            val i = text.indexOf(scheme, ignoreCase = true)
            if (i < 0) continue
            val tail = text.substring(i + scheme.length).takeWhile { !it.isWhitespace() }
            return "spotless://pair?$tail"
        }
        return null
    }
}
