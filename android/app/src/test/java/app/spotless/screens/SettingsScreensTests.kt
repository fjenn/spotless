// The pure functions of the settings screens: the profile line (LibrarySettingsTests.swift's
// `profileSubtitle` assertions), the byte counts Storage prints, the sign-in web view's cookie
// reading and user agent, and the QR code the linking sheet shows.
package app.spotless.screens

import app.spotless.app.AppModel
import app.spotless.app.MainTest
import app.spotless.core.MockCoreClient
import app.spotless.core.YouTubeCookies
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpCookie

class SettingsScreensTests : MainTest() {
    @Test fun profileSubtitleFollowsTheAccount() = run {
        val app = AppModel(core = MockCoreClient())
        assertEquals("Local profile", profileSubtitle(app))
        val done = app.account.complete(with = listOf(HttpCookie("SAPISID", "s").apply { domain = ".youtube.com" }, HttpCookie("SID", "t").apply { domain = ".youtube.com" }))
        assertTrue(done)
        assertEquals("@testlistener", profileSubtitle(app))
        app.account.signOut()
        assertEquals("Local profile", profileSubtitle(app))
    }

    @Test fun byteCountsReadLikeByteCountFormatter() {
        assertEquals("Zero KB", byteCount(0.0))
        assertEquals("512 bytes", byteCount(512.0))
        assertEquals("184 MB", byteCount(184_000_000.0))
        assertEquals("1.5 MB", byteCount(1_500_000.0))
        assertEquals("32 GB", byteCount(32_000_000_000.0))
        assertEquals("1.25 GB", byteCount(1_250_000_000.0))
        assertEquals("12 KB", byteCount(12_400.0))
    }

    @Test fun cookieManagerHeaderBecomesYouTubeCookies() {
        val cookies = WebSession.parse("SID=a; SAPISID=first; __Secure-3PSIDTS=x=y; SAPISID=second; broken")
        assertEquals(listOf("SID", "SAPISID", "__Secure-3PSIDTS"), cookies.map { it.name })
        assertEquals("x=y", cookies[2].value)
        val header = YouTubeCookies.header(cookies)
        assertEquals("first", YouTubeCookies.sapisid(header))
        assertTrue(WebSession.parse(null).isEmpty())
        assertTrue(WebSession.parse("").isEmpty())
    }

    @Test fun userAgentLosesTheWebViewTokens() {
        val ua = WebSession.chromeUserAgent("Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/UQ1A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.135 Mobile Safari/537.36")
        assertFalse(ua.contains("wv"))
        assertFalse(ua.contains("Version/"))
        assertTrue(ua.contains("Chrome/131.0.6778.135 Mobile Safari/537.36"))
    }

    @Test fun qrCodeIsDrawnForAPairLink() {
        val m = QRTile.matrix("spotless://pair?v=1&code=482913&addr=192.168.1.20:47811")
        assertNotNull(m)
        assertEquals(m!!.width, m.height)
        // The finder pattern's corner, inside the one-module quiet zone.
        assertFalse(m.get(0, 0))
        assertTrue(m.get(1, 1))
    }
}
