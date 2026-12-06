package io.github.isatten.doorbellus.data

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** [DoorbellConfig.rtspUrl] uses android.net.Uri to encode the credentials: runs on Robolectric. */
@RunWith(RobolectricTestRunner::class)
class RtspUrlTest {
    private val camera = DoorbellConfig(host = "192.0.2.10", username = "admin", password = "secret")

    @Test fun `sub stream by default`() = assertEquals(
        "rtsp://admin:secret@192.0.2.10:554/cam/realmonitor?channel=1&subtype=1",
        camera.rtspUrl(),
    )

    @Test fun `high quality uses the 720p main stream`() = assertEquals(
        "rtsp://admin:secret@192.0.2.10:554/cam/realmonitor?channel=1&subtype=0",
        camera.copy(highQuality = true).rtspUrl(),
    )

    @Test fun `host is trimmed`() = assertEquals(
        "rtsp://admin:secret@192.0.2.10:554/cam/realmonitor?channel=1&subtype=1",
        camera.copy(host = "  192.0.2.10 ").rtspUrl(),
    )

    @Test fun `host name works as well as an ip`() = assertEquals(
        "rtsp://admin:secret@door.lan:554/cam/realmonitor?channel=1&subtype=1",
        camera.copy(host = "door.lan").rtspUrl(),
    )

    @Test fun `empty password keeps the colon`() = assertEquals(
        "rtsp://admin:@192.0.2.10:554/cam/realmonitor?channel=1&subtype=1",
        camera.copy(password = "").rtspUrl(),
    )

    @Test fun `listen does not change the url`() =
        assertEquals(camera.rtspUrl(), camera.copy(listen = true).rtspUrl())

    @Test fun `characters that break a url are encoded in the password`() = assertEquals(
        "rtsp://admin:p%40ss%3Aw%2Frd%23%3F%26%25@192.0.2.10:554/cam/realmonitor?channel=1&subtype=1",
        camera.copy(password = "p@ss:w/rd#?&%").rtspUrl(),
    )

    @Test fun `characters that break a url are encoded in the user`() = assertEquals(
        "rtsp://us%3Aer%40home:secret@192.0.2.10:554/cam/realmonitor?channel=1&subtype=1",
        camera.copy(username = "us:er@home").rtspUrl(),
    )

    @Test fun `spaces are encoded, not trimmed, in the credentials`() = assertEquals(
        "rtsp://%20admin%20:my%20pass%20@192.0.2.10:554/cam/realmonitor?channel=1&subtype=1",
        camera.copy(username = " admin ", password = "my pass ").rtspUrl(),
    )

    @Test fun `non ascii is utf-8 encoded`() = assertEquals(
        "rtsp://admin:contrase%C3%B1a@192.0.2.10:554/cam/realmonitor?channel=1&subtype=1",
        camera.copy(password = "contraseña").rtspUrl(),
    )

    @Test fun `unreserved punctuation is left as is`() = assertEquals(
        "rtsp://admin:a-b_c.d~e!f*g'h(i)@192.0.2.10:554/cam/realmonitor?channel=1&subtype=1",
        camera.copy(password = "a-b_c.d~e!f*g'h(i)").rtspUrl(),
    )

    @Test fun `parsed url gives back the original credentials`() {
        val user = "us:er@home"
        val pass = "p@ss:w/rd#? ñ%"
        val uri = Uri.parse(camera.copy(username = user, password = pass).rtspUrl())
        assertEquals("192.0.2.10", uri.host)
        assertEquals(554, uri.port)
        val (u, p) = uri.encodedUserInfo!!.split(":", limit = 2).map { Uri.decode(it) }
        assertEquals(user, u)
        assertEquals(pass, p)
    }
}
