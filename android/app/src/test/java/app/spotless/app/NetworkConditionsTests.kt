// What a person sees when the phone's network comes, goes and changes: Home's "You're offline"
// notice, the "No internet connection" bar, and whether a song that isn't downloaded is stepped
// over. The app's own network monitor runs against a stand-in for Android's ConnectivityManager
// (Robolectric) that speaks as Android does: on its own thread, nothing at all when there is no
// network, no "lost" when one network takes over from another. The Rust core is the mock core (the
// JVM has none); what the monitor tells it is what the real core would be told.
package app.spotless.app

import android.app.Application
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import app.spotless.core.DownloadNetwork
import app.spotless.core.DownloadSettingsPatch
import app.spotless.core.MockCoreClient
import app.spotless.core.PlayContext
import app.spotless.core.Shelf
import app.spotless.core.SongItem
import app.spotless.core.ffi.EncoreCore
import app.spotless.core.ffi.NetworkMonitor
import app.spotless.core.ffi.NoPointer
import app.spotless.shell.OfflineBanner
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowConnectivityManager
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.random.Random

/// One network as Android describes it.
data class Link(
    val internet: Boolean = true,
    /// Android's own probe (a Google address) got its answer.
    val validated: Boolean = false,
    /// The probe was answered by a sign-in page.
    val signIn: Boolean = false,
    val metered: Boolean = false,
    val transport: Int = NetworkCapabilities.TRANSPORT_WIFI,
) {
    fun capabilities(): NetworkCapabilities = ShadowNetworkCapabilities.newInstance().also { caps ->
        val s = shadowOf(caps)
        s.addTransportType(transport)
        fun put(on: Boolean, cap: Int) { if (on) s.addCapability(cap) else s.removeCapability(cap) }
        put(internet, NetworkCapabilities.NET_CAPABILITY_INTERNET)
        put(validated, NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        put(signIn, NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
        put(!metered, NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        put(transport != NetworkCapabilities.TRANSPORT_VPN, NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
    }
}

/// Android's side: the default network, and what an app asking about it is told, when.
@Implements(ConnectivityManager::class)
class PhoneConnectivity : ShadowConnectivityManager() {
    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "ConnectivityThread").apply { isDaemon = true } }
    private val watchers = CopyOnWriteArrayList<ConnectivityManager.NetworkCallback>()
    private var id = 100
    private var network: Network? = null
    private var link: Link? = null

    private fun tell(f: (ConnectivityManager.NetworkCallback) -> Unit) = thread.submit { watchers.forEach(f) }.get()

    private fun introduce(cb: ConnectivityManager.NetworkCallback) {
        val n = network ?: return // With no network Android says nothing at all.
        cb.onAvailable(n)
        cb.onCapabilitiesChanged(n, link!!.capabilities())
        cb.onLinkPropertiesChanged(n, LinkProperties())
    }

    /// Joined, or took over from the network before it (which is not reported as lost).
    fun join(l: Link) {
        network = ShadowNetwork.newInstance(++id)
        link = l
        tell(::introduce)
    }

    /// Android learned something about the network it is on.
    fun change(l: Link) {
        link = l
        tell { it.onCapabilitiesChanged(network!!, l.capabilities()) }
    }

    fun lose() {
        val gone = network ?: return
        network = null
        link = null
        tell { it.onLost(gone) }
    }

    @Implementation override fun registerDefaultNetworkCallback(cb: ConnectivityManager.NetworkCallback) {
        thread.submit { watchers.add(cb); introduce(cb) }.get()
    }
    @Implementation override fun registerDefaultNetworkCallback(cb: ConnectivityManager.NetworkCallback, handler: Handler) = registerDefaultNetworkCallback(cb)
    @Implementation override fun getActiveNetwork(): Network? = network
    @Implementation override fun getNetworkCapabilities(n: Network?): NetworkCapabilities? = if (n != null && n == network) link?.capabilities() else null
}

/// The core, as far as the network goes: takes the monitor's word and tells the app.
private class CoreOnTheOtherSide(val mock: MockCoreClient) : EncoreCore(NoPointer) {
    val told = CopyOnWriteArrayList<Pair<Boolean, Boolean>>()
    override fun networkChanged(online: Boolean, metered: Boolean) {
        told.add(online to metered)
        mock.withLock { mock.fs.dlNetwork = mock.fs.dlNetwork.copy(online = online, metered = metered) }
        runBlocking { mock.downloadsSetSettings(DownloadSettingsPatch()) }
    }
    /// The real core says online here, then asks the internet itself (`watch_unvalidated`, tested in Rust).
    override fun networkUnvalidated(metered: Boolean) = networkChanged(true, metered)
}

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [35], shadows = [PhoneConnectivity::class])
class NetworkConditionsTests : MainTest() {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val phone: PhoneConnectivity
        get() = org.robolectric.shadow.api.Shadow.extract(context.getSystemService(ConnectivityManager::class.java))

    private val cafe = Link() // Works, but Android's probe is blocked or never answered.
    private val home = Link(validated = true)
    private val hotel = Link(signIn = true)
    private val mobile = Link(validated = true, metered = true, transport = NetworkCapabilities.TRANSPORT_CELLULAR)

    /// The app, opened on this phone. Opening it again is a restart.
    private inner class Opened(val app: AppModel, val core: CoreOnTheOtherSide) {
        private var homeSeen = -1

        val network: DownloadNetwork get() = app.downloads.snapshot.network
        /// The bar above the mini player, if it shows.
        val bar: String? get() = if (app.downloads.offline) OfflineBanner.text(offlineMode = network.offlineMode) else null

        /// Home as it stands: like the screen, it loads again only when the app says so.
        suspend fun homeShelves(): List<Shelf> {
            settle(60)
            if (app.homeSerial != homeSeen) {
                homeSeen = app.homeSerial
                withTimeoutOrNull(1_500) { app.home.load { app.downloads.offline } }
            }
            return app.home.shelves
        }
        suspend fun notice(): String? = homeShelves().firstOrNull { it.layout == Shelf.Layout.notice }?.title

        suspend fun looksOnline(why: String) {
            assertNull("$why: no notice on Home", notice())
            assertTrue("$why: Home has YouTube's shelves", app.home.shelves.any { it.source == "youtube" })
            assertNull("$why: no bar", bar)
        }
        suspend fun looksOffline(why: String, text: String = "No internet connection") {
            assertEquals("$why: Home's notice", "You're offline", notice())
            assertFalse("$why: Home has nothing from YouTube", app.home.shelves.any { it.source == "youtube" })
            assertEquals("$why: the bar", text, bar)
        }
        /// Taps a song that isn't on the phone; the reason it is stepped over, if it is.
        suspend fun tapUndownloaded(from: List<SongItem>? = null): String? {
            val songs = from ?: app.core.getPlaylist("LOCALPLAYLIST:2").items.filter { !app.downloads.isDownloaded(it.videoId) }
            assertFalse("a song that isn't downloaded", songs.isEmpty())
            app.core.playPlaylist(items = songs, start = 0, context = PlayContext(PlayContext.Kind.playlist, "LOCALPLAYLIST:2", "x"), shuffle = false)
            val q = app.core.getQueue()
            return q.skipReasons?.get(songs[0].videoId)
        }
    }

    private suspend fun open(): Opened {
        val mock = MockCoreClient()
        val app = AppModel(core = mock)
        val core = CoreOnTheOtherSide(mock)
        NetworkMonitor(context, core).start()
        app.start()
        settle(60)
        return Opened(app, core)
    }

    @Before fun aPhone() { AppEnvironment.context = null }
    @After fun putAway() { AppEnvironment.context = null }

    // MARK: a network that works but that Android has not validated

    @Test fun testAWorkingNetworkAndroidHasNotValidatedIsOnline() = run {
        phone.join(cafe)
        val o = open()
        o.looksOnline("a café Wi-Fi whose probe is blocked")
        assertTrue(o.network.online)
    }

    @Test fun testASongThatIsNotDownloadedIsAskedForThere() = run {
        phone.join(cafe)
        val o = open()
        assertNull("not stepped over", o.tapUndownloaded())
        val many = (0 until 4_000).map { SongItem(videoId = "long$it", title = "Song $it", artists = "A") }
        assertNull(o.tapUndownloaded(many))
        assertNull("nothing in a very long queue is stepped over either", o.app.core.getQueue().skipReasons)
        assertFalse("and its row isn't greyed", o.app.downloads.unavailableOffline("long3999"))
    }

    @Test fun testASlowProbeNeverFlashesOffline() = run {
        phone.join(cafe)
        val o = open()
        repeat(3) { phone.change(cafe); settle(40); assertNull(o.bar) }
        phone.change(home)
        o.looksOnline("validated at last")
        phone.change(cafe)
        o.looksOnline("validation withdrawn, still carrying")
        assertTrue("the core never heard \"offline\"", o.core.told.isNotEmpty() && o.core.told.all { it.first })
    }

    @Test fun testAVpnAndroidHasNotValidatedIsOnline() = run {
        phone.join(home)
        val o = open()
        phone.join(cafe.copy(transport = NetworkCapabilities.TRANSPORT_VPN))
        o.looksOnline("a VPN came up over Wi-Fi")
        assertNull(o.tapUndownloaded())
    }

    // MARK: no network

    @Test fun testOpenedWithNoNetworkIsOffline() = run {
        phone.lose()
        val o = open()
        o.looksOffline("opened in flight mode")
        assertEquals("stepped over", "offline", o.tapUndownloaded())
    }

    @Test fun testNothingDownloadedAndNoNetworkStillShowsTheNotice() = run {
        val o = open()
        o.app.core.downloadsRemoveAll()
        settle(60)
        o.looksOffline("an empty phone")
        assertTrue(o.app.downloads.done.isEmpty())
    }

    @Test fun testANetworkWithoutInternetIsOffline() = run {
        phone.join(Link(internet = false))
        val o = open()
        o.looksOffline("a camera's or a speaker's own Wi-Fi")
    }

    // MARK: networks that change while the app is open

    @Test fun testTheNoticeGoesWhenAnUnvalidatedNetworkComesBack() = run {
        phone.join(cafe)
        val o = open()
        o.looksOnline("before the lift")
        repeat(3) { ride ->
            phone.lose()
            o.looksOffline("in the lift, ride $ride")
            assertEquals("offline", o.tapUndownloaded())
            phone.join(cafe)
            o.looksOnline("out again, ride $ride")
            assertNull(o.tapUndownloaded())
        }
    }

    @Test fun testOpenedOfflineThenANetworkArrives() = run {
        val o = open()
        o.looksOffline("no network yet")
        phone.join(cafe)
        o.looksOnline("joined with the app open")
    }

    @Test fun testNetworksThatTakeOverFromEachOther() = run {
        phone.join(home)
        val o = open()
        phone.join(mobile.copy(validated = false))
        o.looksOnline("walked out of Wi-Fi onto mobile data")
        assertTrue(o.network.metered)
        phone.join(cafe)
        o.looksOnline("onto the café's Wi-Fi")
        assertFalse(o.network.metered)
        phone.join(hotel)
        o.looksOffline("onto the hotel's")
        phone.lose()
        o.looksOffline("and away")
    }

    @Test fun testAFlappingNetworkEndsWhereItEnds() = run {
        val o = open()
        repeat(60) { phone.join(cafe); phone.lose() }
        o.looksOffline("sixty flaps, ending without")
        repeat(60) { phone.lose(); phone.join(cafe) }
        o.looksOnline("sixty more, ending with")
    }

    @Test fun testClosedInTheMiddleAndOpenedAgain() = run {
        phone.join(cafe)
        open().looksOnline("first time")
        phone.lose()
        open().looksOffline("opened again in the lift")
        phone.join(cafe)
        open().looksOnline("and again outside")
    }

    // MARK: sign-in pages

    @Test fun testASignInPageIsOfflineUntilYouSignIn() = run {
        phone.join(hotel)
        val o = open()
        o.looksOffline("the hotel's page is waiting")
        assertEquals("offline", o.tapUndownloaded())
        phone.change(home)
        o.looksOnline("signed in")
        phone.change(hotel)
        o.looksOffline("the hour ran out")
        phone.change(cafe)
        o.looksOnline("signed in, not validated yet")
    }

    @Test fun testTheSignInPageIsFoundAfterJoining() = run {
        val o = open()
        phone.join(cafe)
        settle(60)
        phone.change(hotel)
        o.looksOffline("Android found the page a moment later")
    }

    // MARK: Offline mode

    @Test fun testOfflineModeWinsOnEveryNetwork() = run {
        phone.join(home)
        val o = open()
        o.app.core.downloadsSetSettings(DownloadSettingsPatch(offlineMode = true))
        for (l in listOf(home, cafe, mobile, hotel)) {
            phone.join(l)
            o.looksOffline("switched on, $l", text = "Offline mode is on")
            assertEquals("offline", o.tapUndownloaded())
        }
        phone.join(cafe)
        o.app.core.downloadsSetSettings(DownloadSettingsPatch(offlineMode = false))
        o.looksOnline("switched off again")
        phone.lose()
        o.looksOffline("and the network still counts")
    }

    // MARK: metered

    @Test fun testMeteredIsReportedAndIsNotOffline() = run {
        phone.join(mobile)
        val o = open()
        for (l in listOf(mobile, mobile.copy(validated = false), cafe.copy(metered = true), home.copy(metered = true))) {
            phone.join(l)
            o.looksOnline("$l")
            assertTrue("$l is metered", o.network.metered)
            assertNull(o.tapUndownloaded())
        }
        phone.change(home)
        o.looksOnline("the hotspot is no longer metered")
        assertFalse(o.network.metered)
    }

    /// The other watcher of the network: streaming quality, and whether video may play.
    @Test fun testStreamQualityFollowsTheSameNetworks() = run {
        AppEnvironment.context = context
        phone.join(cafe)
        val o = open()
        val q = StreamQuality()
        q.attach(o.app)
        settle(60)
        assertTrue(q.online); assertFalse(q.onCellular)
        phone.lose(); settle(60)
        assertFalse("no network, no video", q.online)
        phone.join(mobile.copy(validated = false)); settle(60)
        assertTrue("back, though not validated", q.online); assertTrue(q.onCellular)
        settle(100)
        assertEquals("Automatic is Low on mobile data", "LOW", o.app.core.getSettings()["quality"])
        phone.join(cafe); settle(160)
        assertEquals("and itself on Wi-Fi", "AUTO", o.app.core.getSettings()["quality"])
    }

    // MARK: any journey at all

    /// Generated (fixed seed): whatever the phone goes through, in whatever order, the app is offline
    /// exactly when Offline mode is on, there is no network, it carries no internet, or it wants a
    /// sign-in. Validation and metering never decide it, and metering is passed on as it is.
    @Test fun testAnyJourneyEndsInTheRightState() = run {
        val r = Random(20261222)
        val transports = listOf(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_CELLULAR,
                                NetworkCapabilities.TRANSPORT_VPN, NetworkCapabilities.TRANSPORT_ETHERNET)
        fun link(): Link {
            val signIn = r.nextInt(5) == 0
            // Android never calls a network validated while its sign-in page is up.
            return Link(internet = r.nextInt(8) != 0, validated = !signIn && r.nextBoolean(), signIn = signIn,
                        metered = r.nextBoolean(), transport = transports.random(r))
        }
        repeat(40) { journey ->
            var now: Link? = if (r.nextBoolean()) link() else null
            var mode = false
            val steps = ArrayList<String>()
            now.let { if (it == null) phone.lose() else phone.join(it) }
            steps += "open on $now"
            val o = open()
            repeat(r.nextInt(1, 16)) {
                when (r.nextInt(6)) {
                    0 -> { now = null; phone.lose() }
                    1, 2 -> link().let { now = it; phone.join(it) }
                    3, 4 -> if (now != null) link().let { l -> now = l; phone.change(l) }
                    else -> { mode = !mode; o.app.core.downloadsSetSettings(DownloadSettingsPatch(offlineMode = mode)) }
                }
                steps += "$now, offline mode $mode"
                val n = o.app.core.downloadsSnapshot().network
                val l = now
                val why = "journey $journey: $steps"
                assertEquals(why, mode || l == null || !l.internet || l.signIn, n.offline)
                if (l != null) assertEquals(why, l.metered, n.metered)
            }
            settle(20)
            assertEquals("the app shows what the core knows, journey $journey: $steps",
                         o.app.core.downloadsSnapshot().network.offline, o.app.downloads.offline)
        }
    }
}
