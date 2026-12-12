package io.github.isatten.doorbellus.net

import java.net.HttpURLConnection
import java.net.URL

/*
 * How the app makes its HTTP requests (the caller's photo, the Home Assistant door sensor and
 * the remote logs): the same way to open a connection and to close it, with the waiting times
 * each request needs.
 */

/** Connect and read timeouts, in milliseconds. */
internal class HttpTimeouts(val connectMs: Int, val readMs: Int)

/**
 * A connection to [url], not yet sent: it waits as [timeouts] say and follows redirects only
 * if [followRedirects]. Disconnect it with [use].
 */
internal fun openHttp(
    url: URL,
    timeouts: HttpTimeouts,
    followRedirects: Boolean = false,
): HttpURLConnection = (url.openConnection() as HttpURLConnection).apply {
    connectTimeout = timeouts.connectMs
    readTimeout = timeouts.readMs
    instanceFollowRedirects = followRedirects
}

/** Runs [block] with this connection, then disconnects it, whatever happens. */
internal inline fun <T> HttpURLConnection.use(block: (HttpURLConnection) -> T): T = try {
    block(this)
} finally {
    disconnect()
}
