package io.github.isatten.doorbellus.video

import io.github.isatten.doorbellus.history.authorization
import kotlinx.coroutines.Dispatchers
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
 * optional and percent-encoded) describes the stream; false on any failure. Never logs:
 * the address holds the password.
 */
suspend fun probeRtsp(url: String, timeoutMs: Int = PROBE_TIMEOUT_MS): Boolean = withContext(Dispatchers.IO) {
    runCatching { describe(url, timeoutMs) }.getOrDefault(false)
}

private fun describe(url: String, timeoutMs: Int): Boolean {
    val uri = URI(url)
    if (!uri.scheme.equals("rtsp", ignoreCase = true) || uri.host == null) return false
    val (user, password) = uri.userInfo?.split(':', limit = 2)?.let { it[0] to it.getOrElse(1) { "" } } ?: ("" to "")
    // The address as requested: without the credentials, which go in Authorization.
    val target = buildString {
        append("rtsp://").append(uri.rawAuthority.substringAfterLast('@'))
        append(uri.rawPath.ifEmpty { "/" })
        uri.rawQuery?.let { append('?').append(it) }
    }
    Socket().use { socket ->
        socket.connect(InetSocketAddress(uri.host, if (uri.port > 0) uri.port else RTSP_PORT), timeoutMs)
        socket.soTimeout = timeoutMs
        val output = socket.getOutputStream()
        val input = socket.getInputStream().buffered()
        output.write(describeRequest(target, 1, null).toByteArray())
        var response = readResponse(input) ?: return false
        if (response.status == 401 && user.isNotEmpty()) {
            val challenge = response.headers["www-authenticate"] ?: return false
            val header = authorization(challenge, user, password, target, method = "DESCRIBE") ?: return false
            // The body of the 401, if any, is read first so the next answer starts clean.
            skip(input, response.contentLength)
            output.write(describeRequest(target, 2, header).toByteArray())
            response = readResponse(input) ?: return false
        }
        return response.status == 200
    }
}

internal fun describeRequest(target: String, cseq: Int, authorization: String?): String = buildString {
    append("DESCRIBE $target RTSP/1.0\r\n")
    append("CSeq: $cseq\r\n")
    append("Accept: application/sdp\r\n")
    append("User-Agent: DoorBellus\r\n")
    authorization?.let { append("Authorization: $it\r\n") }
    append("\r\n")
}

internal class RtspResponse(val status: Int, val headers: Map<String, String>) {
    val contentLength: Int get() = headers["content-length"]?.trim()?.toIntOrNull() ?: 0
}

/** The status and headers (names in lower case) of the next RTSP answer; null if it isn't one. */
internal fun readResponse(input: InputStream): RtspResponse? {
    val lines = generateSequence { readLine(input) }.takeWhile { it.isNotEmpty() }.take(MAX_HEADERS).toList()
    val status = lines.firstOrNull()?.split(' ')?.takeIf { it.size >= 2 && it[0].startsWith("RTSP/") }
        ?.get(1)?.toIntOrNull() ?: return null
    val headers = lines.drop(1).filter { ':' in it }
        .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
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
private const val PROBE_TIMEOUT_MS = 4_000
private const val MAX_LINE = 8 * 1024
private const val MAX_HEADERS = 64
private const val MAX_BODY = 64 * 1024
