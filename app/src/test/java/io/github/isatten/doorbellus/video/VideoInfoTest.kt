package io.github.isatten.doorbellus.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The video details line names formats as people know them. */
class VideoInfoTest {
    @Test fun `known formats get their usual names`() {
        assertEquals("H.264", codecName("video/avc"))
        assertEquals("H.265", codecName("video/hevc"))
    }

    @Test fun `others show their own name, unknown none`() {
        assertEquals("MJPEG", codecName("video/mjpeg"))
        assertNull(codecName(null))
    }
}
