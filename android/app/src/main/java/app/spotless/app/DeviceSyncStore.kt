// Device sync on the phone (docs/SYNC.md): the status for Settings › Devices and the side menu,
// the linking flow (show a code, enter one, scan one), DNS-SD to find a device showing a code
// and to be found while showing one (iOS: Bonjour through `NWBrowser` / `NetService`; Android:
// `NsdManager`), the foreground hook, the first-run welcome and the one-time Home hint. The
// screens are Screens/Devices.
package app.spotless.app

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.spotless.core.CodeEntry
import app.spotless.core.CoreClient
import app.spotless.core.PairingError
import app.spotless.core.SyncPairing
import app.spotless.core.SyncStatus
import app.spotless.core.UserDefaults
import app.spotless.core.nowSecs
import app.spotless.design.Haptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

class DeviceSyncStore(val core: CoreClient, private val prefs: UserDefaults?) {
    enum class Step { intro, showCode, enterCode, scan, success }
    /// How a code shown here ended without a link.
    enum class CodeEnd { expired, tooManyTries }

    private val scope = mainScope()
    var status: SyncStatus by mutableStateOf(SyncStatus.unlinked)

    // the linking sheet
    var sheetOpen by mutableStateOf(false)
    var step: Step by mutableStateOf(Step.intro)
    /// The code shown here (`sync_start_pairing`).
    var shown: SyncPairing? by mutableStateOf(null)
    var codeEnd: CodeEnd? by mutableStateOf(null)
    var digits by mutableStateOf("")
    var busy by mutableStateOf(false)
    var error: PairingError? by mutableStateOf(null)
    /// Tests and screenshots: a fixed clock for the countdown.
    var nowOverride: Double? by mutableStateOf(null)
    /// 200 ms waits for discovery to find a device showing a code before joining (tests: 0).
    var discoveryTries = 20

    // first run and Home
    var welcomeOpen by mutableStateOf(false)
    /// The first-run import was offered: the welcome follows it once it closes.
    var welcomePending = false
    var hintDismissed by mutableStateOf(false)
    var hintShownNow by mutableStateOf(false)
    /// Screenshots: show the hint whatever the dates.
    var forceHint by mutableStateOf(false)

    private val firstUse: Double
    private val hintShownBefore: Boolean
    private var peersAtStart = 0
    private var pairedAtStart = false
    private var sawCode = false
    private val bonjour = SyncBonjour(scope)
    private val advertiser = SyncAdvertiser()

    private object K { const val firstUse = "sync_first_use"; const val hintShown = "sync_hint_shown"; const val welcomeShown = "sync_welcome_shown" }

    init {
        val now = nowSecs()
        val t = (prefs?.objectForKey(K.firstUse) as? Number)?.toDouble()
        if (t != null) firstUse = t else {
            firstUse = now
            prefs?.set(now, K.firstUse)
        }
        hintShownBefore = prefs?.bool(K.hintShown) ?: false
    }

    val now: Double get() = nowOverride ?: nowSecs()
    val paired: Boolean get() = status.paired

    suspend fun refresh() {
        tryOrNull { core.syncStatus() }?.let { apply(it) }
    }

    /// The app came to the front or went behind: sync speeds up or slows down.
    fun setActive(active: Boolean) {
        scope.launch { tryOrNull { core.syncSetActive(active) }?.let { apply(it) } }
    }

    /// Every status from the core (`sync-changed` and command answers).
    fun apply(s: SyncStatus) {
        status = s
        val shown = shown
        if (!(step == Step.showCode && shown != null && codeEnd == null)) return
        if (s.pairing?.code == shown.code) { sawCode = true; return }
        if (!(sawCode && s.pairing == null)) return
        if (s.peers.size > peersAtStart || (s.paired && !pairedAtStart)) {
            linked()
        } else {
            codeEnd = if (now < shown.expiresAt - 1) CodeEnd.tooManyTries else CodeEnd.expired
            advertiser.stop()
        }
    }

    // MARK: Settings › Devices

    fun syncNow() {
        scope.launch { tryOrNull { core.syncNow() }?.let { apply(it) } }
    }

    fun unlink() {
        scope.launch { tryOrNull { core.syncUnpair() }?.let { apply(it) } }
    }

    // MARK: the linking sheet

    fun open(step: Step = Step.intro) {
        reset()
        this.step = step
        sheetOpen = true
        if (step == Step.showCode) showCode()
        if (step == Step.enterCode || step == Step.scan) bonjour.start()
    }

    /// `spotless://pair?…` (the system camera or a pasted link): join with it straight away.
    fun openJoin(qr: String) {
        open(Step.enterCode)
        val r = CodeEntry.read(qr)
        digits = r.digits
        join(qr = r.qr ?: qr)
    }

    fun go(s: Step) {
        error = null
        if (step == Step.showCode && s != Step.showCode) cancelCode()
        step = s // the sheet animates the step (Motion.spring)
        when (s) {
            Step.showCode -> showCode()
            Step.enterCode, Step.scan -> bonjour.start()
            else -> {}
        }
    }

    /// The sheet went away (Done, Cancel or a swipe).
    fun closed() {
        if (step == Step.showCode && codeEnd == null) cancelCode()
        bonjour.stop()
        advertiser.stop()
        sheetOpen = false
    }

    private fun reset() {
        step = Step.intro; shown = null; codeEnd = null; digits = ""; busy = false; error = null; sawCode = false
    }

    fun showCode() {
        shown = null; codeEnd = null; error = null; sawCode = false
        peersAtStart = status.peers.size
        pairedAtStart = status.paired
        busy = true
        scope.launch {
            try {
                val p = core.syncStartPairing()
                if (step != Step.showCode) { tryOrNull { core.syncCancelPairing() }; return@launch }
                shown = p.pairing
                advertiser.start(dev = status.deviceId.ifEmpty { UUID.randomUUID().toString() }, port = p.port)
                // The status that carries this code (events may have raced the answer).
                tryOrNull { core.syncStatus() }?.let { apply(it) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                error = PairingError.from(FriendlyError.raw(e))
            } finally {
                busy = false
            }
        }
    }

    /// The code shown here ran out (the countdown reached zero).
    fun codeExpired() {
        if (!(step == Step.showCode && codeEnd == null)) return
        codeEnd = CodeEnd.expired
        advertiser.stop()
    }

    private fun cancelCode() {
        advertiser.stop()
        shown = null
        scope.launch { tryOrNull { core.syncCancelPairing() }?.let { status = it } }
    }

    /// Typed or pasted into the boxes: a whole link joins with it; six digits join.
    fun typed(raw: String) {
        val r = CodeEntry.read(raw)
        if (error != null && r.digits != digits) error = null
        digits = r.digits
        val qr = r.qr
        if (qr != null) join(qr = qr) else if (digits.length == 6) join()
    }

    /// Join the device showing `digits` (or the one in `qr`). Each try costs the code one of its
    /// three, so devices that can't be reached are skipped, never retried with the same code.
    fun join(qr: String? = null) {
        if (busy) return
        if (qr == null && digits.length != 6) { error = PairingError.from("bad_code"); return }
        busy = true; error = null
        bonjour.start()
        scope.launch {
            try {
                var hosts: List<SyncBonjour.Host> = emptyList()
                if (qr == null) {
                    // A device showing a code advertises it: give discovery a moment to find it.
                    for (n in 0 until discoveryTries) {
                        if (!(bonjour.hosts.isEmpty() && !bonjour.denied)) break
                        delay(200)
                    }
                    hosts = bonjour.hosts.filter { it.dev != status.deviceId }
                }
                var last: PairingError? = null
                val tries: List<SyncBonjour.Host?> = if (hosts.isEmpty()) listOf(null) else hosts
                for (host in tries) {
                    try {
                        val s = core.syncJoin(code = if (qr == null) digits else null, qr = qr, host = host?.host, port = host?.port)
                        apply(s)
                        linked()
                        return@launch
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (err: Throwable) {
                        val e = PairingError.from(FriendlyError.raw(err))
                        last = e
                        if (e.kind != PairingError.Kind.unreachable) break
                    }
                }
                if (last != null && (last.kind == PairingError.Kind.unreachable || last.kind == PairingError.Kind.other) && bonjour.denied) {
                    last = PairingError.localNetwork
                }
                error = last
                val k = last?.kind
                if (k != PairingError.Kind.unreachable && k != PairingError.Kind.localNetwork && k != PairingError.Kind.other) digits = ""
                Haptics.error()
            } finally {
                busy = false
            }
        }
    }

    private fun linked() {
        advertiser.stop()
        bonjour.stop()
        busy = false
        error = null
        step = Step.success // the sheet animates the step (Motion.spring)
        Haptics.success()
        scope.launch { refresh() }
    }

    // MARK: first run and Home

    /// The first-run import closed: offer linking once, if this phone isn't linked.
    fun importClosed() {
        if (!welcomePending) return
        welcomePending = false
        if (paired || prefs?.bool(K.welcomeShown) == true) return
        prefs?.set(true, K.welcomeShown)
        scope.launch {
            delay(450)
            welcomeOpen = true
        }
    }

    fun welcomeLink() {
        welcomeOpen = false
        scope.launch {
            delay(450)
            open()
        }
    }

    /// Home's one-time hint: three days after first use, not linked, shown once (it stays for the
    /// session it first appeared in, until closed).
    val showsHint: Boolean
        get() {
            if (paired || hintDismissed) return false
            if (forceHint || hintShownNow) return true
            return !hintShownBefore && prefs != null && now - firstUse >= 3 * 86400
        }

    fun hintAppeared() {
        if (hintShownNow || prefs == null || forceHint) return
        hintShownNow = true
        prefs.set(true, K.hintShown)
    }

    fun dismissHint() { hintDismissed = true } // Home animates it out (Motion.quick)
}

// MARK: DNS-SD (iOS: Bonjour)

/// Finds devices showing a code (`_spotless-sync._tcp` with TXT `pairing=1`) and resolves each to
/// an address and port for `sync_join`. Android's `NsdManager`; without an app context (JVM unit
/// tests) it finds nothing.
class SyncBonjour(private val scope: CoroutineScope) {
    data class Host(val host: String, val port: Int, val dev: String? = null)

    var hosts: List<Host> = emptyList()
        private set
    /// iOS: Local Network access refused in Settings. Android asks no such permission for DNS-SD
    /// on a network the phone has already joined, so this stays false.
    var denied = false
        private set
    private var listener: NsdManager.DiscoveryListener? = null
    private val pending = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    private fun nsd(): NsdManager? = AppEnvironment.context?.getSystemService(Context.NSD_SERVICE) as? NsdManager

    fun start() {
        if (listener != null) return
        val nsd = nsd() ?: return
        val l = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
            override fun onDiscoveryStarted(serviceType: String?) {}
            override fun onDiscoveryStopped(serviceType: String?) {}
            override fun onServiceFound(info: NsdServiceInfo) { scope.launch { enqueue(info) } }
            override fun onServiceLost(info: NsdServiceInfo) {}
        }
        try {
            nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l)
            listener = l
        } catch (_: Throwable) {}
    }

    fun stop() {
        val l = listener
        listener = null
        if (l != null) try { nsd()?.stopServiceDiscovery(l) } catch (_: Throwable) {}
        pending.clear()
        hosts = emptyList()
    }

    private fun enqueue(info: NsdServiceInfo) {
        if (listener == null) return
        pending.addLast(info)
        next()
    }

    /// One resolve at a time (older Androids refuse a second while one is running). The TXT record
    /// (`pairing`, `dev`) arrives with the resolved service.
    @Suppress("DEPRECATION")
    private fun next() {
        if (resolving) return
        val info = pending.removeFirstOrNull() ?: return
        val nsd = nsd() ?: return
        resolving = true
        try {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) { scope.launch { resolving = false; next() } }
                override fun onServiceResolved(r: NsdServiceInfo) {
                    val txt = r.attributes
                    val pairing = txt["pairing"]?.let { String(it, Charsets.UTF_8) }
                    val dev = txt["dev"]?.let { String(it, Charsets.UTF_8) }
                    val host = r.host?.hostAddress?.substringBefore('%')
                    val port = r.port
                    scope.launch {
                        resolving = false
                        if (pairing == "1" && host != null && listener != null) found(Host(host = host, port = port, dev = dev))
                        next()
                    }
                }
            })
        } catch (_: Throwable) {
            resolving = false
        }
    }

    private fun found(h: Host) {
        if (!hosts.contains(h)) hosts = hosts + h
    }

    companion object {
        const val type = "_spotless-sync._tcp"
    }
}

/// While this phone shows a code, it says so on the network, so a Mac typing the code finds it
/// (the core's mDNS looks for `pairing=1`). `NsdManager.registerService`, as iOS uses `NetService`.
class SyncAdvertiser {
    private var listener: NsdManager.RegistrationListener? = null

    private fun nsd(): NsdManager? = AppEnvironment.context?.getSystemService(Context.NSD_SERVICE) as? NsdManager

    fun start(dev: String, port: Int) {
        stop()
        val nsd = nsd() ?: return
        val info = NsdServiceInfo().apply {
            serviceName = dev
            serviceType = SyncBonjour.type
            setPort(port)
            setAttribute("dev", dev)
            setAttribute("v", "1")
            setAttribute("pairing", "1")
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {}
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo?) {}
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo?) {}
        }
        try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
            listener = l
        } catch (_: Throwable) {}
    }

    fun stop() {
        val l = listener ?: return
        listener = null
        try { nsd()?.unregisterService(l) } catch (_: Throwable) {}
    }
}
