package io.github.isatten.doorbellus.video

import io.github.isatten.doorbellus.history.digestParams
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.InputStream
import java.net.ServerSocket
import java.security.MessageDigest
import kotlin.concurrent.thread

/** The home card's camera LED: an RTSP DESCRIBE, answered with Digest as cameras ask. */
@RunWith(RobolectricTestRunner::class) // the probe logs why it failed
class RtspProbeTest {
    @Test fun `a camera that takes the password is up`() = assertTrue(
        probe(
            "rtsp://viewer:p%40ss@127.0.0.1:PORT/cam/realmonitor?channel=1&subtype=1",
            password = "p@ss",
        ),
    )

    @Test fun `a wrong password is down`() = assertFalse(
        probe(
            "rtsp://viewer:wrong@127.0.0.1:PORT/cam/realmonitor?channel=1&subtype=1",
            password = "p@ss",
        ),
    )

    /** Cameras like Reolink offer Digest and Basic, and want Digest: whatever the order. */
    @Test fun `digest is chosen among several schemes`() {
        assertTrue(
            probe(
                "rtsp://viewer:secret@127.0.0.1:PORT/h264Preview_01_sub",
                password = "secret",
                alsoBasic = "after",
            ),
        )
        assertTrue(
            probe(
                "rtsp://viewer:secret@127.0.0.1:PORT/h264Preview_01_sub",
                password = "secret",
                alsoBasic = "before",
            ),
        )
    }

    @Test fun `a camera that closes the connection after asking for the password is asked again on a new one`() =
        assertTrue(
            probe(
                "rtsp://viewer:secret@127.0.0.1:PORT/h264Preview_01_sub",
                password = "secret",
                closeAfter401 = true,
            ),
        )

    @Test fun `no camera listening is down`() = runBlocking {
        val port = ServerSocket(0).use { it.localPort } // free, and closed again
        assertFalse(probeRtsp("rtsp://u:p@127.0.0.1:$port/x", timeoutMs = 1_000))
    }

    @Test fun `not an rtsp address is down`() = runBlocking {
        assertFalse(probeRtsp("http://127.0.0.1/x"))
    }

    @Test fun `an answer is read with all its headers`() {
        val r = readResponse(
            (
                "RTSP/1.0 401 Unauthorized\r\nCSeq: 1\r\nWWW-Authenticate: Basic realm=\"x\"\r\n" +
                    "WWW-Authenticate: Digest realm=\"x\"\r\n\r\n"
                ).byteInputStream(),
        )!!
        assertEquals(401, r.status)
        assertEquals(
            listOf("Basic realm=\"x\"", "Digest realm=\"x\""),
            r.headers("www-authenticate"),
        )
        assertNull(readResponse("HTTP/1.1 200 OK\r\n\r\n".byteInputStream()))
    }

    /**
     * Runs a camera that wants Digest for "viewer" / [password], offering Basic too
     * ([alsoBasic] "before" or "after" Digest), and hanging up after each 401 when [closeAfter401].
     */
    private fun probe(
        address: String,
        password: String,
        alsoBasic: String? = null,
        closeAfter401: Boolean = false,
    ): Boolean {
        val server = ServerSocket(0)
        val camera = thread {
            server.use { s ->
                repeat(3) {
                    val done = s.accept().use { socket ->
                        serve(
                            socket.getInputStream().buffered(),
                            socket.getOutputStream(),
                            password,
                            alsoBasic,
                            closeAfter401,
                        )
                    }
                    if (done) return@thread
                }
            }
        }
        val up = runBlocking {
            probeRtsp(address.replace("PORT", server.localPort.toString()), timeoutMs = 2_000)
        }
        server.close()
        camera.join(2_000)
        return up
    }

    /** One connection; true once it is over for good (described, or refused after a try). */
    private fun serve(
        input: InputStream,
        out: java.io.OutputStream,
        password: String,
        alsoBasic: String?,
        closeAfter401: Boolean,
    ): Boolean {
        while (true) {
            val lines = generateSequence { input.line() }.takeWhile { it.isNotEmpty() }.toList()
            if (lines.isEmpty()) return false
            val (method, target) = lines[0].split(' ')
            val cseq = lines.first { it.startsWith("CSeq:") }.substringAfter(':').trim()
            val auth = lines.firstOrNull {
                it.startsWith("Authorization:")
            }?.substringAfter("Authorization:")?.trim()
            val ok = auth != null && auth.startsWith("Digest ") &&
                digestParams(auth.substringAfter("Digest ")).let { p ->
                    val ha1 = md5("viewer:cam:$password")
                    val ha2 = md5("$method:$target")
                    p["username"] == "viewer" && p["uri"] == target &&
                        p["response"] == md5("$ha1:NONCE:$ha2")
                }
            if (ok) {
                val sdp = "v=0\r\n"
                out.write(
                    (
                        "RTSP/1.0 200 OK\r\nCSeq: $cseq\r\n" +
                            "Content-Length: ${sdp.length}\r\n\r\n$sdp"
                        ).toByteArray(),
                )
                return true
            }
            val basic = "WWW-Authenticate: Basic realm=\"cam\"\r\n"
            val digest = "WWW-Authenticate: Digest realm=\"cam\", nonce=\"NONCE\"\r\n"
            val body = "denied"
            out.write(
                (
                    "RTSP/1.0 401 Unauthorized\r\nCSeq: $cseq\r\n" +
                        when (alsoBasic) {
                            "before" -> basic + digest
                            "after" -> digest + basic
                            else -> digest
                        } +
                        "Content-Length: ${body.length}\r\n\r\n$body"
                    ).toByteArray(),
            )
            if (auth != null) return true // a wrong password: no more tries
            if (closeAfter401) return false
        }
    }

    private fun InputStream.line(): String? {
        val line = StringBuilder()
        while (true) {
            val b = read()
            if (b < 0) return if (line.isEmpty()) null else line.toString()
            if (b == '\n'.code) return line.toString().trimEnd('\r')
            line.append(b.toChar())
        }
    }

    private fun md5(text: String) =
        MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") {
            "%02x".format(it)
        }
}
