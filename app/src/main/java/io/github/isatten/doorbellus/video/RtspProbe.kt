package io.github.isatten.doorbellus.video

import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.log.Log
import io.github.isatten.doorbellus.net.authorization
import io.github.isatten.doorbellus.net.digestParams
import io.github.isatten.doorbellus.net.polled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI

/*
 * Is a camera up? The home screen's card LED asks the camera's RTSP server to describe the
 * stream (DESCRIBE), with the camera's user and password, and opens no video. A yes means
 * the camera answers, takes the password and has the stream: about 2 KB, no decoding.
 */

/**
 * True when the RTSP server at [url] (`rtsp://user:pass@host:port/path?query`, credentials
 * optional and percent-encoded) describes the stream; false on any failure. Logs why it
 * failed, never the address: it holds the password.
 */
suspend fun probeRtsp(url: String, timeoutMs: Int = PROBE_TIMEOUT_MS): Boolean =
    withContext(Dispatchers.IO) {
        val why = try {
            describe(url, timeoutMs)
        } catch (e: Exception) {
            e.javaClass.simpleName
        }
        if (why != null) Log.d(TAG, "Camera check failed: $why")
        why == null
    }

/**
 * Whether the camera at [url] answers, asked with [probeRtsp] at once and then every
 * [PROBE_EVERY_MS] for as long as it is collected.
 */
fun rtspAnswers(url: String): Flow<Boolean> = polled(PROBE_EVERY_MS) { probeRtsp(url) }

/**
 * The picture of the stream at [url], as its DESCRIBE's SDP tells it (see formatFromSdp);
 * null when the camera does not answer or does not say. Logs why, never the address.
 */
suspend fun describeFormat(url: String, timeoutMs: Int = PROBE_TIMEOUT_MS): StreamFormat? =
    withContext(Dispatchers.IO) {
        var sdp: String? = null
        val why = try {
            describe(url, timeoutMs) { sdp = it }
        } catch (e: Exception) {
            e.javaClass.simpleName
        }
        if (why != null) Log.d(TAG, "Picture shape check failed: $why")
        sdp?.let(::formatFromSdp)
    }

/**
 * Null when the camera describes the stream; otherwise why not. [onSdp], when given, gets
 * the description (the SDP).
 */
private fun describe(url: String, timeoutMs: Int, onSdp: ((String) -> Unit)? = null): String? {
    val uri = URI(url)
    if (!uri.scheme.equals("rtsp", ignoreCase = true) || uri.host == null) {
        return "not an rtsp address"
    }
    val (user, password) = uri.userInfo?.split(':', limit = 2)?.let {
        it[0] to
            it.getOrElse(1) { "" }
    }
        ?: ("" to "")
    // The address as requested: without the credentials, which go in Authorization.
    val target = buildString {
        append("rtsp://").append(uri.rawAuthority.substringAfterLast('@'))
        append(uri.rawPath.ifEmpty { "/" })
        uri.rawQuery?.let { append('?').append(it) }
    }
    val address = InetSocketAddress(uri.host, if (uri.port > 0) uri.port else RTSP_PORT)
    RtspConnection(address, timeoutMs).use { first ->
        val response = first.send(describeRequest(target, 1, null), onSdp) ?: return "no answer"
        if (response.status == 200) return null
        if (response.status != 401) return "status ${response.status}"
        if (user.isEmpty()) return "status 401, no user"
        // Cameras may offer several schemes (Reolink: Basic and Digest): Digest first.
        val challenges = response.headers("www-authenticate")
        val challenge = challenges.firstOrNull { it.trim().startsWith("digest", ignoreCase = true) }
            ?: challenges.firstOrNull()
            ?: return "status 401 without a challenge"
        val header = authorization(challenge, user, password, target, method = "DESCRIBE")
            ?: return "unsupported authentication"
        // On the same connection, without waiting as long; some cameras close it (or reset it)
        // after a 401: then on a new one.
        val answer = runCatching {
            first.skip(response.contentLength)
            first.waitAtMost(RETRY_TIMEOUT_MS)
            first.send(describeRequest(target, 2, header), onSdp)
        }.getOrNull()
            ?: RtspConnection(address, timeoutMs).use {
                it.send(describeRequest(target, 1, header), onSdp)
            }
            ?: return "no answer after authenticating"
        if (answer.status == 200) return null
        // What the camera asked and answered, by shape only: no realm, nonce nor password.
        val asked = challenges.joinToString(" | ") { shape(it) }
        val again = answer.headers("www-authenticate").joinToString(" | ") { shape(it) }
        return "status ${answer.status} after authenticating; asked: $asked; then: $again"
    }
}

/** A challenge's scheme and parameter names, with the values of the harmless ones (`Digest realm nonce qop=auth`). */
private fun shape(challenge: String): String {
    val scheme = challenge.trim().substringBefore(' ')
    val params = digestParams(challenge.trim().substringAfter(' ', ""))
    return scheme + params.entries.joinToString("") { (k, v) ->
        if (k in setOf("qop", "algorithm", "stale")) " $k=$v" else " $k"
    }
}

/** One TCP connection to a camera's RTSP server. */
private class RtspConnection(address: InetSocketAddress, timeoutMs: Int) : AutoCloseable {
    // Closed if it can't connect: a camera that is off would otherwise leave one open per check.
    private val socket = Socket().also { s ->
        try {
            s.connect(address, timeoutMs)
            s.soTimeout = timeoutMs
        } catch (e: Exception) {
            s.close()
            throw e
        }
    }
    private val input = socket.getInputStream().buffered()

    /**
     * Sends [request] and reads the answer's head; null if the camera closed the connection.
     * A 200's body goes to [onBody], when given.
     */
    fun send(request: String, onBody: ((String) -> Unit)? = null): RtspResponse? {
        socket.getOutputStream().write(request.toByteArray())
        val response = readResponse(input) ?: return null
        if (response.status == 200 && onBody != null) onBody(body(response.contentLength))
        return response
    }

    /** The next [bytes] bytes (at most [MAX_BODY]) as text. */
    private fun body(bytes: Int): String {
        val length = bytes.coerceIn(0, MAX_BODY)
        val data = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(data, read, length - read)
            if (n < 0) break
            read += n
        }
        return String(data, 0, read, Charsets.UTF_8)
    }

    fun skip(bytes: Int) = skip(input, bytes)

    /** Shortens how long a read may wait, down from the connection's timeout. */
    fun waitAtMost(ms: Int) {
        socket.soTimeout = minOf(socket.soTimeout, ms)
    }

    override fun close() = socket.close()
}

internal fun describeRequest(target: String, cseq: Int, authorization: String?): String =
    buildString {
        append("DESCRIBE $target RTSP/1.0\r\n")
        append("CSeq: $cseq\r\n")
        append("Accept: application/sdp\r\n")
        append("User-Agent: DoorBellus\r\n")
        authorization?.let { append("Authorization: $it\r\n") }
        append("\r\n")
    }

/** An answer's status and headers, names in lower case; a header may come more than once. */
internal class RtspResponse(val status: Int, private val all: List<Pair<String, String>>) {
    fun headers(name: String): List<String> = all.filter { it.first == name }.map { it.second }
    fun header(name: String): String? = headers(name).firstOrNull()
    val contentLength: Int get() = header("content-length")?.trim()?.toIntOrNull() ?: 0
}

/** The status and headers (names in lower case) of the next RTSP answer; null if it isn't one. */
internal fun readResponse(input: InputStream): RtspResponse? {
    val lines = generateSequence {
        readLine(input)
    }.takeWhile { it.isNotEmpty() }.take(MAX_HEADERS).toList()
    val status =
        lines.firstOrNull()?.split(' ')?.takeIf { it.size >= 2 && it[0].startsWith("RTSP/") }
            ?.get(1)?.toIntOrNull() ?: return null
    val headers = lines.drop(1).filter { ':' in it }
        .map { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
    return RtspResponse(status, headers)
}

/** One line without its CR LF; null at the end of the stream. */
private fun readLine(input: InputStream): String? {
    val line = StringBuilder()
    while (true) {
        val b = input.read()
        if (b < 0) return if (line.isEmpty()) null else line.toString()
        if (b == '\n'.code) return line.toString().trimEnd('\r')
        if (line.length >= MAX_LINE) error("line too long")
        line.append(b.toChar())
    }
}

private fun skip(input: InputStream, bytes: Int) {
    var left = bytes.coerceAtMost(MAX_BODY)
    while (left > 0) {
        val n = input.skip(left.toLong()).toInt()
        if (n <= 0) {
            if (input.read() < 0) return
            left--
        } else {
            left -= n
        }
    }
}

private const val RTSP_PORT = 554
private const val PROBE_EVERY_MS = 10_000L
private const val PROBE_TIMEOUT_MS = 4_000
private const val RETRY_TIMEOUT_MS = 2_000
private const val MAX_LINE = 8 * 1024
private const val MAX_HEADERS = 64
private const val MAX_BODY = 64 * 1024
