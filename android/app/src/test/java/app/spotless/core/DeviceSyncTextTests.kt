// Device sync: the wording and logic (pure) and the `sync-changed` event. (Swift: the
// DeviceSyncTextTests class of DeviceSyncTests.swift; the store's flow is in app/DeviceSyncTests.)
package app.spotless.core

import kotlinx.serialization.Serializable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSyncTextTests {
    @Test fun testErrorsInPlainWords() {
        assertEquals("That code didn't match. 2 tries left.", PairingError.from("wrong_code:2").message)
        assertEquals("That code didn't match. 1 try left.", PairingError.from("wrong_code:1").message)
        assertEquals(PairingError.Kind.lastTry, PairingError.from("wrong_code:0").kind)
        assertEquals("That code didn't match, and that was the last try. Show a new code on your other device.",
                     PairingError.from("wrong_code:0").message)
        assertEquals("That code didn't match.", PairingError.from("wrong_code").message)
        assertEquals("This code has expired. Show a new code on your other device.", PairingError.from("not_pairing").message)
        assertEquals("Enter all 6 digits.", PairingError.from("bad_code").message)
        for (raw in listOf("no_host", "connect timeout", "timeout", "closed", "Connection refused (os error 61)", "Host is down (os error 64)",
                           "Network is unreachable (os error 51)", "Operation timed out (os error 60)")) {
            assertEquals(raw, PairingError.unreachable, PairingError.from(raw))
            assertEquals("Your devices can't see each other. Make sure both are on the same Wi-Fi.", PairingError.from(raw).message)
        }
        assertEquals(PairingError.localNetwork, PairingError.from("No route to host (os error 65)"))
        assertEquals("Spotless can't reach your Wi-Fi network. Turn on Wi-Fi and join the same network as your other device.",
                     PairingError.localNetwork.message)
        assertEquals("Couldn't link your devices. Try again.", PairingError.from("bad_key").message)
    }

    @Test fun testRelativeTime() {
        assertEquals("just now", DeviceSyncText.ago(0.0))
        assertEquals("just now", DeviceSyncText.ago(59.0))
        assertEquals("1 min ago", DeviceSyncText.ago(60.0))
        assertEquals("2 min ago", DeviceSyncText.ago(150.0))
        assertEquals("1 h ago", DeviceSyncText.ago(3600.0))
        assertEquals("23 h ago", DeviceSyncText.ago(86399.0))
        assertEquals("1 day ago", DeviceSyncText.ago(86400.0))
        assertEquals("3 days ago", DeviceSyncText.ago(3 * 86400 + 5.0))
        assertEquals("a clock a little ahead", "just now", DeviceSyncText.ago(-20.0))
    }

    @Test fun testCountdownAndCode() {
        assertEquals("5:00", DeviceSyncText.countdown(300.0))
        assertEquals("4:59", DeviceSyncText.countdown(299.0))
        assertEquals("rounds up: never shows 0:00 while time is left", "4:59", DeviceSyncText.countdown(298.4))
        assertEquals("0:09", DeviceSyncText.countdown(9.0))
        assertEquals("0:00", DeviceSyncText.countdown(-3.0))
        assertEquals("482 913", DeviceSyncText.code("482913"))
        assertEquals("48", DeviceSyncText.code("48"))
    }

    @Test fun testStatusLines() {
        var s = SyncStatus.unlinked
        assertEquals("Not linked", DeviceSyncText.title(s))
        s = s.copy(paired = true, peers = listOf(SyncPeer(id = "a", name = "MacBook Pro", platform = "mac", lastSeen = 0.0, lan = true)))
        assertEquals("Linked with MacBook Pro", DeviceSyncText.title(s))
        assertEquals("never synced yet", "Waiting for connection", DeviceSyncText.statusLine(s, now = 1000.0))
        s = s.copy(lastSync = 880.0)
        assertEquals("Synced 2 min ago", DeviceSyncText.statusLine(s, now = 1000.0))
        s = s.copy(syncing = true)
        assertEquals("Syncing…", DeviceSyncText.statusLine(s, now = 1000.0))
        s = s.copy(syncing = false, lastError = "relay: timeout")
        assertEquals("Waiting for connection", DeviceSyncText.statusLine(s, now = 1000.0))
        assertNull(DeviceSyncText.pending(0))
        assertEquals("1 change waiting to sync", DeviceSyncText.pending(1))
        assertEquals("12 changes waiting to sync", DeviceSyncText.pending(12))
        assertEquals("A", DeviceSyncText.names(listOf("A")))
        assertEquals("A and B", DeviceSyncText.names(listOf("A", "B")))
        assertEquals("A, B and 2 more", DeviceSyncText.names(listOf("A", "B", "C", "D")))
        assertEquals("Unlink MacBook Pro?", DeviceSyncText.unlinkTitle(s.peers))
        assertEquals("Unlink this device?", DeviceSyncText.unlinkTitle(emptyList()))
        assertEquals("Link your Mac", DeviceSyncText.menuTitle(paired = false))
        assertEquals("Linked devices", DeviceSyncText.menuTitle(paired = true))
    }

    @Test fun testCodeEntry() {
        assertEquals("48", CodeEntry.read("48").digits)
        assertEquals("a pasted code with its space", "482913", CodeEntry.read("482 913").digits)
        assertEquals("at most six", "482913", CodeEntry.read("4829135").digits)
        assertEquals("48", CodeEntry.read("a4b8").digits)
        assertNull(CodeEntry.read("482913").qr)
        val link = "Link: spotless://pair?v=1&code=123456&addr=10.0.0.2%3A47615&dev=x&name=Mac thanks"
        val r = CodeEntry.read(link)
        assertEquals("spotless://pair?v=1&code=123456&addr=10.0.0.2%3A47615&dev=x&name=Mac", r.qr)
        assertEquals("123456", r.digits)
        assertEquals("spotless://pair?v=1&code=111111", CodeEntry.pairLink("encore://pair?v=1&code=111111"))
        assertNull(CodeEntry.pairLink("spotless://track/abc"))
    }

    @Serializable private data class P(val status: SyncStatus, val entities: List<String>)

    @Test fun testSyncChangedEvent() {
        val s = SyncStatus.unlinked.copy(paired = true, pending = 4)
        val json = CoreJson.encodeToString(P.serializer(), P(status = s, entities = listOf("liked_songs")))
        val got = CoreEvent.decode("sync-changed", json)
        assertTrue("not decoded", got is CoreEvent.SyncChanged)
        assertEquals(s, (got as CoreEvent.SyncChanged).status)
        // The core's own JSON (docs/SYNC.md §7), nulls and all.
        val core = """{"status":{"paired":false,"deviceId":"d","deviceName":"iPhone","platform":"ios","pairId":null,"peers":[],"pending":0,"lastSync":null,"lastError":null,"relay":{"enabled":true,"ok":null},"lanPort":null,"pairing":{"code":"123456","qr":"spotless://pair?v=1","expiresAt":1700000300},"syncing":false,"active":true},"entities":[]}"""
        val c = CoreEvent.decode("sync-changed", core)
        assertTrue("core JSON", c is CoreEvent.SyncChanged)
        assertEquals("123456", (c as CoreEvent.SyncChanged).status.pairing?.code)
    }
}
