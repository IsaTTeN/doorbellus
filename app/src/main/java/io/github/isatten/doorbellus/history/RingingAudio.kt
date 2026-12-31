package io.github.isatten.doorbellus.history

import java.nio.ByteBuffer
import java.nio.ByteOrder

/*
 * The camera's sound in a missed call's video (#175): pieces of 16-bit PCM caught from the
 * RTSP player, each with when it plays, laid out on the recording's timeline as a WAV, which
 * then goes to AAC like a call's recording.
 */

/** A piece of the camera's sound, 16-bit PCM little-endian, playing [timeUs] after the origin. */
internal class PcmPiece(val timeUs: Long, val data: ByteArray)

/**
 * How many bytes of silence go before a piece playing [timeUs] after the origin, when
 * [writtenBytes] are already laid out: the gap up to it, frame aligned, if longer than
 * [toleranceUs]; else none, the piece just following the last one. So a pause in the camera's
 * sound (or its start after the origin) stays silent, and a piece a few ms early or late
 * does not cut the sound with clicks.
 */
internal fun silenceBefore(
    timeUs: Long,
    writtenBytes: Long,
    sampleRate: Int,
    channels: Int,
    toleranceUs: Long = SOUND_TOLERANCE_US,
): Long {
    val frame = 2L * channels
    val at = timeUs.coerceAtLeast(0) * sampleRate / 1_000_000 * frame
    val gap = at - writtenBytes
    return if (gap * 1_000_000 > toleranceUs * sampleRate * frame) gap else 0L
}

/** A 44-byte WAV header for [dataBytes] of 16-bit PCM. */
internal fun wavHeader(sampleRate: Int, channels: Int, dataBytes: Long): ByteArray {
    val frame = 2 * channels
    return ByteBuffer.allocate(WAV_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray())
        putInt((36 + dataBytes).toInt())
        put("WAVE".toByteArray())
        put("fmt ".toByteArray())
        putInt(16)
        putShort(1) // PCM
        putShort(channels.toShort())
        putInt(sampleRate)
        putInt(sampleRate * frame)
        putShort(frame.toShort())
        putShort(16)
        put("data".toByteArray())
        putInt(dataBytes.toInt())
    }.array()
}

/** [bytes] of 16-bit PCM with each sample's two bytes swapped: big-endian to little, or back. */
internal fun swapBytes16(bytes: ByteArray): ByteArray = ByteArray(bytes.size).also { out ->
    var i = 0
    while (i + 1 < bytes.size) {
        out[i] = bytes[i + 1]
        out[i + 1] = bytes[i]
        i += 2
    }
}

internal const val WAV_HEADER_BYTES = 44

/** A gap in the camera's sound shorter than this is not filled with silence. */
internal const val SOUND_TOLERANCE_US = 60_000L
