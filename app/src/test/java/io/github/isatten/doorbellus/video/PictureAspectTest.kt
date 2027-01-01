package io.github.isatten.doorbellus.video

import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.PictureShape
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The doorbell's main stream address uses android.net.Uri: runs on Robolectric. */
@RunWith(RobolectricTestRunner::class)
class PictureAspectTest {
    private fun auto(format: StreamFormat?) = pictureAspect(PictureShape.AUTO, format)

    @Test fun `the setting wins over the stream`() {
        assertEquals(STANDARD_ASPECT, pictureAspect(PictureShape.STANDARD, StreamFormat(1280, 720)))
        assertEquals(WIDE_ASPECT, pictureAspect(PictureShape.WIDE, StreamFormat(640, 480)))
    }

    @Test fun `clear sizes tell`() {
        assertEquals(WIDE_ASPECT, auto(StreamFormat(1280, 720)))
        assertEquals(WIDE_ASPECT, auto(StreamFormat(1920, 1080)))
        assertEquals(STANDARD_ASPECT, auto(StreamFormat(640, 480)))
    }

    @Test fun `squeezed sizes stay 16 to 9`() {
        assertEquals(WIDE_ASPECT, auto(StreamFormat(704, 576))) // D1
        assertEquals(WIDE_ASPECT, auto(StreamFormat(352, 288))) // CIF
        assertEquals(WIDE_ASPECT, auto(StreamFormat(800, 480))) // WVGA
    }

    @Test fun `nothing known is 16 to 9`() = assertEquals(WIDE_ASPECT, auto(null))

    @Test fun `the pixel shape tells`() {
        assertEquals(704f * 16 / (576f * 11), auto(StreamFormat(704, 576, 16, 11)), 0.001f)
        assertEquals(4f / 3f, auto(StreamFormat(704, 576, 12, 11)), 0.01f)
    }

    @Test fun `a square pixel says nothing`() =
        assertEquals(WIDE_ASPECT, auto(StreamFormat(704, 576, 1, 1)))

    @Test fun `a narrower picture gets bars at the sides`() =
        assertEquals(Viewport(160, 0, 960, 720), fitInside(1280, 720, STANDARD_ASPECT))

    @Test fun `a 16 to 9 picture fills the canvas`() =
        assertEquals(Viewport(0, 0, 1280, 720), fitInside(1280, 720, WIDE_ASPECT))

    @Test fun `a wider picture gets bars above and below`() =
        assertEquals(Viewport(0, 88, 1280, 544), fitInside(1280, 720, 2.35f))

    private val doorbell = Doorbell(host = "192.0.2.10", username = "admin")
    private val mainUrl = "rtsp://admin:@192.0.2.10:554/cam/realmonitor?channel=1&subtype=0"

    @Test fun `SIP video of a clear size keeps it`() =
        assertEquals(STANDARD_ASPECT, sipAspect(doorbell, emptyMap(), 640, 480))

    @Test fun `SIP video of an unclear size takes the camera's shape`() {
        val known = mapOf(mainUrl to StreamFormat(640, 480))
        assertEquals(STANDARD_ASPECT, sipAspect(doorbell, known, 352, 288))
        assertEquals(WIDE_ASPECT, sipAspect(doorbell, emptyMap(), 352, 288))
    }

    @Test fun `SIP video follows the setting`() = assertEquals(
        WIDE_ASPECT,
        sipAspect(doorbell.copy(pictureShape = PictureShape.WIDE), emptyMap(), 640, 480),
    )

    @Test fun `SIP video with no doorbell`() =
        assertEquals(WIDE_ASPECT, sipAspect(null, emptyMap(), 0, 0))
}
