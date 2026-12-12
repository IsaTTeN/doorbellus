package io.github.isatten.doorbellus.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The WAV PJSIP writes for a recorded call (#49), read before encoding it to AAC. */
class WavHeaderTest {
    /** A canonical 44-byte header, optionally with an extra chunk before `data`. */
    private fun wav(
        rate: Int = 16_000,
        channels: Int = 1,
        bits: Int = 16,
        format: Int = 1,
        dataSize: Int = 3200,
        extra: Boolean = false,
    ): ByteArray {
        val b = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(0).put("WAVE".toByteArray())
        b.put(
            "fmt ".toByteArray(),
        ).putInt(16).putShort(format.toShort()).putShort(channels.toShort())
            .putInt(
                rate,
            ).putInt(
                rate * channels * bits / 8,
            ).putShort((channels * bits / 8).toShort()).putShort(bits.toShort())
        // Odd size: padded.
        if (extra) b.put("LIST".toByteArray()).putInt(3).put(byteArrayOf(1, 2, 3, 0))
        b.put("data".toByteArray()).putInt(dataSize)
        return b.array().copyOf(b.position())
    }

    @Test fun `reads pjsip's mono 16 kHz header`() =
        assertEquals(WavInfo(16_000, 1, 44, 3200), parseWav(wav(), fileSize = 44 + 3200))

    @Test fun `skips other chunks, padding included`() = assertEquals(
        WavInfo(8_000, 2, 56, 3200),
        parseWav(
            wav(rate = 8_000, channels = 2, extra = true),
            fileSize = 56 + 3200,
        ),
    )

    @Test fun `a recorder never closed left no data size, so the file length counts`() =
        assertEquals(1000L, parseWav(wav(dataSize = 0), fileSize = 44 + 1000)?.dataSize)

    @Test fun `a data size beyond the file is cut to it`() =
        assertEquals(500L, parseWav(wav(dataSize = 99_999), fileSize = 44 + 500)?.dataSize)

    @Test fun `only 16-bit pcm`() {
        assertNull(parseWav(wav(bits = 8), 100))
        assertNull(parseWav(wav(format = 7), 100)) // mu-law
        assertNull(parseWav("not a wav at all".toByteArray(), 100))
    }
}
