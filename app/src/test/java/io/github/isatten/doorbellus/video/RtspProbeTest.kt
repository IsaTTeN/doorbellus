package io.github.isatten.doorbellus.video

import io.github.isatten.doorbellus.history.digestParams
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.security.MessageDigest
import kotlin.concurrent.thread

/** The home card's camera LED: an RTSP DESCRIBE, answered with Digest as cameras ask. */
class RtspProbeTest {
    @Test fun `a camera that takes the password is up`() =
        assertTrue(probe("rtsp://viewer:p%40ss@127.0.0.1:PORT/cam/realmonitor?channel=1&subtype=1", password = "p@ss"))

    @Test fun `a wrong password is down`() =
        assertFalse(probe("rtsp://viewer:wrong@127.0.0.1:PORT/cam/realmonitor?channel=1&subtype=1", password = "p@ss"))

    @Test fun `no camera listening is down`() = runBlocking {
        val port = ServerSocket(0).use { it.localPort } // free, and closed again
        assertFalse(probeRtsp("rtsp://u:p@127.0.0.1:$port/x", timeoutMs = 1_000))
    }

    @Test fun `not an rtsp address is down`() = runBlocking {
        assertFalse(probeRtsp("http://127.0.0.1/x"))
    }

    @Test fun `an answer is read with its headers`() {
        val r = readResponse("RTSP/1.0 401 Unauthorized\r\nCSeq: 1\r\nWWW-Authenticate: Digest realm=\"x\"\r\n\r\n".byteInputStream())!!
        assertEquals(401, r.status)
        assertEquals("Digest realm=\"x\"", r.headers["www-authenticate"])
        assertNull(readResponse("HTTP/1.1 200 OK\r\n\r\n".byteInputStream()))
    }

    /** Runs a camera for one connection that wants Digest for "viewer" / [password]. */
    private fun probe(address: String, password: String): Boolean {
        val server = ServerSocket(0)
        val camera = thread {
            server.use { s ->
                s.accept().use { socket ->
                    val input = socket.getInputStream().buffered()
                    val out = socket.getOutputStream()
                    while (true) {
                        val lines = generateSequence { input.bufferedReaderLine() }.takeWhile { it.isNotEmpty() }.toList()
                        if (lines.isEmpty()) break
                        val (method, target) = lines[0].split(' ')
                        val cseq = lines.first { it.startsWith("CSeq:") }.substringAfter(':').trim()
                        val auth = lines.firstOrNull { it.startsWith("Authorization:") }?.substringAfter("Digest ")
                        val ok = auth != null && digestParams(auth).let { p ->
                            val ha1 = md5("viewer:cam:$password")
                            val ha2 = md5("$method:$target")
                            p["username"] == "viewer" && p["uri"] == target && p["response"] == md5("$ha1:NONCE:$ha2")
                        }
                        if (ok) {
                            val sdp = "v=0\r\n"
                            out.write("RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nContent-Length: ${sdp.length}\r\n\r\n$sdp".toByteArray())
                        } else {
                            val body = "denied"
                            out.write(
                                ("RTSP/1.0 401 Unauthorized\r\nCSeq: $cseq\r\nWWW-Authenticate: Digest realm=\"cam\", nonce=\"NONCE\"\r\n" +
                                    "Content-Length: ${body.length}\r\n\r\n$body").toByteArray(),
                            )
                            if (auth != null) break
                        }
                    }
                }
            }
        }
        val up = runBlocking { probeRtsp(address.replace("PORT", server.localPort.toString()), timeoutMs = 2_000) }
        camera.join(2_000)
        return up
    }

    private fun java.io.InputStream.bufferedReaderLine(): String? {
        val line = StringBuilder()
        while (true) {
            val b = read()
            if (b < 0) return if (line.isEmpty()) null else line.toString()
            if (b == '\n'.code) return line.toString().trimEnd('\r')
            line.append(b.toChar())
        }
    }

    private fun md5(text: String) = MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
