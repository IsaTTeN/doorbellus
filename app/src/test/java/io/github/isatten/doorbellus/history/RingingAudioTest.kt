package io.github.isatten.doorbellus.history

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class RingingAudioTest {
    // 16 kHz mono, as the tested door station's RTSP sound: 32 bytes a millisecond.
    private fun silence(timeUs: Long, written: Long) = silenceBefore(timeUs, written, 16_000, 1)

    @Test fun `the first piece at the origin needs no silence`() = assertEquals(0L, silence(0, 0))

    @Test fun `the first piece a second after the origin gets a second of silence`() =
        assertEquals(32_000L, silence(1_000_000, 0))

    @Test fun `a piece right after the last one follows it`() =
        assertEquals(0L, silence(1_000_000, 32_000))

    @Test fun `a piece a little late follows the last one`() =
        assertEquals(0L, silence(1_050_000, 32_000))

    @Test fun `a piece a little early follows the last one`() = assertEquals(
        0L,
        silence(950_000, 32_000),
    )

    @Test fun `a pause in the sound stays silent`() = assertEquals(
        16_000L,
        silence(1_500_000, 32_000),
    )

    @Test fun `silence is whole frames`() {
        val stereo = silenceBefore(1_000_031, 0, 44_100, 2)
        assertEquals(0L, stereo % 4)
    }

    @Test fun `a time before the origin needs no silence`() = assertEquals(0L, silence(-5_000, 0))

    @Test fun `the WAV header reads back`() {
        val info = parseWav(wavHeader(16_000, 1, 64_000), WAV_HEADER_BYTES + 64_000L)
        assertEquals(WavInfo(16_000, 1, WAV_HEADER_BYTES.toLong(), 64_000L), info)
    }

    @Test fun `the WAV header of stereo reads back`() {
        val info = parseWav(wavHeader(48_000, 2, 1_000), WAV_HEADER_BYTES + 1_000L)
        assertEquals(WavInfo(48_000, 2, WAV_HEADER_BYTES.toLong(), 1_000L), info)
    }

    @Test fun `big-endian samples turn little-endian`() = assertArrayEquals(
        byteArrayOf(0x34, 0x12, 0x78, 0x56),
        swapBytes16(byteArrayOf(0x12, 0x34, 0x56, 0x78)),
    )

    @Test fun `a lone last byte is left out`() =
        assertArrayEquals(byteArrayOf(2, 1, 0), swapBytes16(byteArrayOf(1, 2, 3)))
}
