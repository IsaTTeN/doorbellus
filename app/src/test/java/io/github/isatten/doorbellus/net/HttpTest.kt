package io.github.isatten.doorbellus.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

/** Opening a connection sends nothing, so these need no server. */
class HttpTest {
    private val url = URL("http://192.0.2.1/x")

    @Test fun `a connection waits as long as asked`() {
        val conn = openHttp(url, HttpTimeouts(connectMs = 1_234, readMs = 5_678))
        assertEquals(1_234, conn.connectTimeout)
        assertEquals(5_678, conn.readTimeout)
    }

    @Test fun `redirects are followed only when asked`() {
        val timeouts = HttpTimeouts(connectMs = 1, readMs = 1)
        assertFalse(openHttp(url, timeouts).instanceFollowRedirects)
        assertTrue(openHttp(url, timeouts, followRedirects = true).instanceFollowRedirects)
    }

    @Test fun `use gives back what the block returns, and disconnects`() {
        val conn = FakeConnection(url)
        assertEquals("done", conn.use { "done" })
        assertTrue(conn.disconnected)
    }

    @Test fun `use disconnects when the block fails too`() {
        val conn = FakeConnection(url)
        assertThrows(IllegalStateException::class.java) { conn.use { error("no answer") } }
        assertTrue(conn.disconnected)
    }

    private class FakeConnection(url: URL) : HttpURLConnection(url) {
        var disconnected = false
        override fun connect() = Unit
        override fun usingProxy() = false
        override fun disconnect() {
            disconnected = true
        }
    }
}
