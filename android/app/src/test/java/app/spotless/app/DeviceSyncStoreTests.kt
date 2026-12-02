// Device sync: the store's linking flow on the mock core. Port of DeviceSyncStoreTests in
// ios/Encore/EncoreTests/DeviceSyncTests.swift (the pure wording tests are in core/DeviceSyncTextTests).
package app.spotless.app

import app.spotless.core.DeviceSyncText
import app.spotless.core.MemoryUserDefaults
import app.spotless.core.MockCoreClient
import app.spotless.core.MockSyncState
import app.spotless.core.PairingError
import app.spotless.core.nowSecs
import org.junit.Assert.*
import org.junit.Test

class DeviceSyncStoreTests : MainTest() {
    private lateinit var mock: MockCoreClient
    private lateinit var app: AppModel

    private fun test(block: suspend () -> Unit) = run {
        mock = MockCoreClient()
        app = AppModel(core = mock)
        app.devices.discoveryTries = 0
        app.devices.refresh()
        block()
    }

    @Test fun testJoinWithACodeLinks() = test {
        val d = app.devices
        d.open(DeviceSyncStore.Step.enterCode)
        d.typed("4829")
        assertEquals("4829", d.digits)
        d.typed("482913") // the sixth digit joins by itself
        settle(300)
        assertEquals(DeviceSyncStore.Step.success, d.step)
        assertTrue(d.paired)
        assertEquals("Linked with MacBook Pro", DeviceSyncText.title(d.status))
    }

    @Test fun testWrongCodeSaysTriesLeft() = test {
        val d = app.devices
        d.open(DeviceSyncStore.Step.enterCode)
        d.typed("000000")
        settle(300)
        assertEquals(DeviceSyncStore.Step.enterCode, d.step)
        assertEquals("That code didn't match. 2 tries left.", d.error?.message)
        assertEquals("cleared for the next try", "", d.digits)
        d.typed("1")
        assertNull("typing again clears the error", d.error)
    }

    @Test fun testUnreachableKeepsTheCode() = test {
        val d = app.devices
        mock.withLock { mock.sync.joinError = "no_host" }
        d.open(DeviceSyncStore.Step.enterCode)
        d.typed("482913")
        settle(300)
        assertEquals(PairingError.unreachable, d.error)
        assertEquals("482913", d.digits)
    }

    @Test fun testShowCodeThenTheOtherDeviceJoins() = test {
        val d = app.devices
        d.open(DeviceSyncStore.Step.showCode)
        settle(300)
        assertEquals(MockSyncState.code, d.shown?.code)
        mock.mockSyncJoinedByPeer()
        settle()
        assertEquals(DeviceSyncStore.Step.success, d.step)
    }

    @Test fun testShowCodeLastWrongTryEndsIt() = test {
        val d = app.devices
        d.open(DeviceSyncStore.Step.showCode)
        settle(300)
        mock.mockSyncCodeWithdrawn()
        settle()
        assertEquals(DeviceSyncStore.Step.showCode, d.step)
        assertEquals(DeviceSyncStore.CodeEnd.tooManyTries, d.codeEnd)
    }

    @Test fun testCancelWithdrawsTheCode() = test {
        val d = app.devices
        d.open(DeviceSyncStore.Step.showCode)
        settle(300)
        d.go(DeviceSyncStore.Step.intro)
        settle()
        assertNull(mock.withLock { mock.sync.status.pairing })
    }

    @Test fun testUnlinkAndSyncNow() = test {
        mock.mockSyncLink(pending = 3, error = "relay: timeout")
        app.devices.refresh()
        assertEquals("3 changes waiting to sync", DeviceSyncText.pending(app.devices.status.pending))
        app.devices.syncNow()
        settle()
        assertNull(app.devices.status.lastError)
        app.devices.unlink()
        settle()
        assertFalse(app.devices.paired)
    }

    @Test fun testHintOnlyAfterThreeDaysAndOnce() = test {
        val prefs = MemoryUserDefaults()
        assertFalse("first day", DeviceSyncStore(mock, prefs).showsHint)
        prefs.set(nowSecs() - 3 * 86400 - 60, "sync_first_use")
        val d = DeviceSyncStore(mock, prefs)
        assertTrue(d.showsHint)
        d.hintAppeared()
        assertTrue("stays for this session", d.showsHint)
        assertFalse("never again after a relaunch", DeviceSyncStore(mock, prefs).showsHint)
        d.dismissHint()
        assertFalse(d.showsHint)
    }

    @Test fun testWelcomeFollowsTheFirstRunImportOnce() = test {
        val prefs = MemoryUserDefaults()
        val d = DeviceSyncStore(mock, prefs)
        d.importClosed()
        settle(600)
        assertFalse("only after the first-run offer", d.welcomeOpen)
        d.welcomePending = true
        d.importClosed()
        settle(600)
        assertTrue(d.welcomeOpen)
        d.welcomeOpen = false
        d.welcomePending = true
        d.importClosed()
        settle(600)
        assertFalse("once", d.welcomeOpen)
    }
}
