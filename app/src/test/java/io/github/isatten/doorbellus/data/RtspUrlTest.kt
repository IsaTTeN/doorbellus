package io.github.isatten.doorbellus.data

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** [Doorbell.rtspUrl] uses android.net.Uri to encode the credentials: runs on Robolectric. */
@RunWith(RobolectricTestRunner::class)
class RtspUrlTest {
    private val camera = Doorbell(host = "192.0.2.10", username = "admin", password = "secret")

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
    // ---- custom template ------------------------------------------------------

    private val custom = camera.copy(
        rtspPreset = RtspPreset.CUSTOM,
        rtspMain = "rtsp://{user}:{pass}@{host}:8554/stream1",
        rtspSub = "rtsp://{user}:{pass}@{host}:8554/stream2",
    )

    @Test fun `the main stream whatever the quality`() {
        assertEquals(
            "rtsp://admin:secret@192.0.2.10:554/cam/realmonitor?channel=1&subtype=0",
            camera.rtspMainUrl(),
        )
        assertEquals("rtsp://admin:secret@192.0.2.10:8554/stream1", custom.rtspMainUrl())
        assertEquals(
            "rtsp://admin:secret@192.0.2.10:8554/stream1",
            custom.copy(highQuality = true).rtspMainUrl(),
        )
    }

    @Test fun `custom template uses its sub stream by default`() =
        assertEquals("rtsp://admin:secret@192.0.2.10:8554/stream2", custom.rtspUrl())

    @Test fun `custom template uses its main stream in high quality`() = assertEquals(
        "rtsp://admin:secret@192.0.2.10:8554/stream1",
        custom.copy(highQuality = true).rtspUrl(),
    )

    @Test fun `custom template without a sub stream always uses the main one`() = assertEquals(
        "rtsp://admin:secret@192.0.2.10:8554/stream1",
        custom.copy(rtspSub = " ").rtspUrl(),
    )

    @Test fun `custom template encodes the credentials and trims the host`() = assertEquals(
        "rtsp://us%3Aer:p%40ss%2F%7Bhost%7D@door.lan:8554/stream2",
        custom.copy(username = "us:er", password = "p@ss/{host}", host = " door.lan ").rtspUrl(),
    )

    @Test fun `custom template may hold everything itself`() = assertEquals(
        "rtsp://viewer:pw@cam.lan/live",
        custom.copy(rtspMain = " rtsp://viewer:pw@cam.lan/live ", rtspSub = "").rtspUrl(),
    )

    @Test fun `custom camera is complete with a main template, no host or user needed`() {
        assertTrue(
            Doorbell(
                rtspPreset = RtspPreset.CUSTOM,
                rtspMain = "rtsp://cam.lan/live",
            ).isCameraComplete,
        )
        assertFalse(
            Doorbell(rtspPreset = RtspPreset.CUSTOM, host = "h", username = "u").isCameraComplete,
        )
    }

    @Test fun `no indoor camera by default`() = assertEquals(null, camera.indoorRtspUrl())

    @Test fun `indoor camera encodes its own credentials`() = assertEquals(
        "rtsp://hall:in%3Ad%40or@192.0.2.20:554/stream2",
        camera.copy(
            indoorRtsp = " rtsp://{user}:{pass}@192.0.2.20:554/stream2 ",
            indoorUser = "hall",
            indoorPassword = "in:d@or",
        ).indoorRtspUrl(),
    )

    @Test fun `indoor camera address may hold everything itself`() = assertEquals(
        "rtsp://viewer:pw@cam.lan/live",
        camera.copy(indoorRtsp = "rtsp://viewer:pw@cam.lan/live").indoorRtspUrl(),
    )

    @Test fun `indoor address without scheme gets rtsp and the credentials`() = assertEquals(
        "rtsp://hall:in%23door@192.0.2.20/cam/realmonitor?channel=1&subtype=1",
        camera.copy(
            indoorRtsp = "192.0.2.20/cam/realmonitor?channel=1&subtype=1",
            indoorUser = " hall ",
            indoorPassword = "in#door",
        ).indoorRtspUrl(),
    )

    @Test fun `indoor full address gets the credentials too`() = assertEquals(
        "rtsp://hall:pw@192.0.2.20:554/stream",
        camera.copy(
            indoorRtsp = "rtsp://192.0.2.20:554/stream",
            indoorUser = "hall",
            indoorPassword = "pw",
        ).indoorRtspUrl(),
    )

    @Test fun `indoor address without user is used as typed`() = assertEquals(
        "rtsp://192.0.2.20/stream",
        camera.copy(indoorRtsp = "192.0.2.20/stream").indoorRtspUrl(),
    )
}
