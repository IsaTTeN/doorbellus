package io.github.isatten.doorbellus.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64

class StreamFormatTest {
    @Test fun `a baseline 720p stream`() = assertEquals(
        StreamFormat(1280, 720),
        parseSps(sps(profile = 66, widthMbs = 80, heightUnits = 45)),
    )

    @Test fun `a high profile 1080p stream, cropped from 1088`() = assertEquals(
        StreamFormat(1920, 1080),
        parseSps(sps(profile = 100, widthMbs = 120, heightUnits = 68, cropBottom = 4)),
    )

    @Test fun `an interlaced D1 stream counts both fields`() = assertEquals(
        StreamFormat(704, 576),
        parseSps(sps(profile = 77, widthMbs = 44, heightUnits = 18, frameMbsOnly = false)),
    )

    @Test fun `the pixel shape from the table`() = assertEquals(
        StreamFormat(704, 576, 12, 11),
        parseSps(sps(profile = 66, widthMbs = 44, heightUnits = 36, sarIdc = 2)),
    )

    @Test fun `an extended pixel shape`() = assertEquals(
        StreamFormat(704, 576, 16, 11),
        parseSps(sps(profile = 66, widthMbs = 44, heightUnits = 36, sarIdc = 255, sar = 16 to 11)),
    )

    @Test fun `emulation prevention bytes are taken out`() {
        // An id of 63 writes 00 00 02 after the level, escaped as 00 00 03 02.
        val nal = sps(profile = 66, spsId = 63, widthMbs = 80, heightUnits = 45)
        assertEquals(3, nal[4].toInt())
        assertEquals(StreamFormat(1280, 720), parseSps(nal))
    }

    @Test fun `not an SPS`() = assertNull(parseSps(byteArrayOf(0x68, 0x00)))

    @Test fun `cut short`() =
        assertNull(parseSps(sps(profile = 66, widthMbs = 80, heightUnits = 45).copyOf(5)))

    @Test fun `from a DESCRIBE answer`() {
        val b64 = Base64.getEncoder()
        val sdp = """
            v=0
            m=audio 0 RTP/AVP 8
            m=video 0 RTP/AVP 96
            a=rtpmap:96 H264/90000
            a=fmtp:96 packetization-mode=1;profile-level-id=42001F;sprop-parameter-sets=${
            b64.encodeToString(sps(profile = 66, widthMbs = 40, heightUnits = 30))
        },${b64.encodeToString(byteArrayOf(0x68, 0xCE.toByte(), 0x3C, 0x80.toByte()))}
            a=control:trackID=0
        """.trimIndent().replace("\n", "\r\n")
        assertEquals(StreamFormat(640, 480), formatFromSdp(sdp))
    }

    @Test fun `a DESCRIBE answer without parameter sets`() = assertNull(
        formatFromSdp("v=0\r\nm=video 0 RTP/AVP 96\r\na=fmtp:96 packetization-mode=1\r\n"),
    )

    /** An SPS NAL unit with these values, escaped as in a stream. */
    private fun sps(
        profile: Int,
        widthMbs: Int,
        heightUnits: Int,
        spsId: Int = 0,
        frameMbsOnly: Boolean = true,
        cropBottom: Int = 0,
        sarIdc: Int? = null,
        sar: Pair<Int, Int> = 0 to 0,
    ): ByteArray {
        val w = BitWriter()
        w.bits(0x67, 8)
        w.bits(profile, 8)
        w.bits(0, 16) // constraint flags, level
        w.ue(spsId)
        if (profile == 100) {
            w.ue(1) // 4:2:0
            w.ue(0)
            w.ue(0)
            w.bit(false)
            w.bit(false) // no scaling matrix
        }
        w.ue(0) // log2_max_frame_num_minus4
        w.ue(0) // pic_order_cnt_type
        w.ue(0) // log2_max_pic_order_cnt_lsb_minus4
        w.ue(1) // max_num_ref_frames
        w.bit(false)
        w.ue(widthMbs - 1)
        w.ue(heightUnits - 1)
        w.bit(frameMbsOnly)
        if (!frameMbsOnly) w.bit(false)
        w.bit(true) // direct_8x8_inference_flag
        w.bit(cropBottom > 0)
        if (cropBottom > 0) {
            w.ue(0)
            w.ue(0)
            w.ue(0)
            w.ue(cropBottom)
        }
        w.bit(sarIdc != null) // vui
        if (sarIdc != null) {
            w.bit(true)
            w.bits(sarIdc, 8)
            if (sarIdc == 255) {
                w.bits(sar.first, 16)
                w.bits(sar.second, 16)
            }
            w.bits(0, 8) // the rest of the VUI: not read
        }
        w.bit(true) // rbsp_stop_one_bit
        return escape(w.bytes())
    }

    private fun escape(rbsp: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var zeros = 0
        for (b in rbsp) {
            val v = b.toInt() and 0xFF
            if (zeros >= 2 && v <= 3) {
                out.write(3)
                zeros = 0
            }
            out.write(v)
            zeros = if (v == 0) zeros + 1 else 0
        }
        return out.toByteArray()
    }

    private class BitWriter {
        private val out = ByteArrayOutputStream()
        private var current = 0
        private var count = 0

        fun bit(on: Boolean) {
            current = (current shl 1) or (if (on) 1 else 0)
            if (++count == 8) {
                out.write(current)
                current = 0
                count = 0
            }
        }

        fun bits(value: Int, n: Int) {
            for (i in n - 1 downTo 0) bit((value shr i) and 1 == 1)
        }

        fun ue(value: Int) {
            val v = value + 1
            val length = 32 - Integer.numberOfLeadingZeros(v)
            repeat(length - 1) { bit(false) }
            bits(v, length)
        }

        fun bytes(): ByteArray {
            while (count != 0) bit(false)
            return out.toByteArray()
        }
    }
}
