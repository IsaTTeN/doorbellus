package io.github.isatten.doorbellus.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** HTTP authentication for the caller's photo: door stations ask for Digest (#25). */
class SnapshotAuthTest {
    /** The worked example of RFC 2617, section 3.5. */
    @Test fun `digest answer matches the RFC example`() {
        val challenge = """Digest realm="testrealm@host.com", qop="auth,auth-int", """ +
            """nonce="dcd98b7102dd2f0e8b11d0f600bfb0c093", """ +
            """opaque="5ccc069c403ebaf9f0171e9517f40e41""""
        val header = authorization(
            challenge,
            "Mufasa",
            "Circle Of Life",
            "/dir/index.html",
            cnonce = "0a4f113b",
        )!!
        assertTrue(header, header.contains("""response="6629fae49393a05397450978507c4ef1""""))
        assertTrue(header.contains("qop=auth, nc=00000001, cnonce=\"0a4f113b\""))
        assertTrue(header.contains("""opaque="5ccc069c403ebaf9f0171e9517f40e41""""))
    }

    /** Reolink refuses an answer with fields it didn't ask for (#81). */
    @Test fun `the algorithm is named only when the challenge names it`() {
        val plain = authorization(
            "Digest realm=\"cam\", nonce=\"n\"",
            "u",
            "p",
            "rtsp://cam/x",
            method = "DESCRIBE",
        )!!
        assertFalse(plain, plain.contains("algorithm"))
        val named = authorization(
            "Digest realm=\"cam\", nonce=\"n\", algorithm=MD5",
            "u",
            "p",
            "/x",
        )!!
        assertTrue(named, named.contains("algorithm=MD5"))
    }

    @Test fun `basic is answered too`() = assertEquals(
        "Basic QWxhZGRpbjpvcGVuIHNlc2FtZQ==",
        authorization("Basic realm=\"cam\"", "Aladdin", "open sesame", "/"),
    )

    @Test fun `unknown schemes and algorithms are not answered`() {
        assertNull(authorization("Bearer realm=x", "u", "p", "/"))
        assertNull(
            authorization("Digest realm=\"r\", nonce=\"n\", algorithm=SHA-256", "u", "p", "/"),
        )
        assertNull(authorization("Digest realm=\"r\"", "u", "p", "/")) // no nonce
    }

    @Test fun `quoted values may hold commas`() =
        assertEquals("a, b", digestParams("""realm="a, b", nonce=x""")["realm"])

    @Test fun `only a jpeg is kept`() {
        assertTrue(isJpeg(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
        assertFalse(isJpeg("<html>".toByteArray()))
    }
}
