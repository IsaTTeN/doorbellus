package io.github.isatten.doorbellus.history

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/*
 * A call's recording (#49): PJSIP writes both voices to a WAV, which is then encoded to AAC
 * in an M4A (about a tenth of the size) with the phone's own encoder, and kept with the call
 * in the history.
 */

/** Where a WAV's 16-bit PCM samples are, and their format. */
internal data class WavInfo(
    val sampleRate: Int,
    val channels: Int,
    val dataOffset: Long,
    val dataSize: Long,
)

/**
 * Reads a WAV header: walks the RIFF chunks for `fmt ` and `data`. Only 16-bit PCM, as PJSIP
 * writes. [fileSize] corrects a data size left unset by a recorder that was never closed.
 * Null when it is not such a WAV.
 */
internal fun parseWav(header: ByteArray, fileSize: Long): WavInfo? {
    val b = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
    if (header.size < 12 || String(header, 0, 4) != "RIFF" || String(header, 8, 4) != "WAVE") {
        return null
    }
    var pos = 12
    var rate = 0
    var channels = 0
    var bits = 0
    var format = 0
    while (pos + 8 <= header.size) {
        val id = String(header, pos, 4)
        val size = b.getInt(pos + 4).toLong() and 0xFFFFFFFFL
        val body = pos + 8
        when (id) {
            "fmt " -> {
                if (body + 16 > header.size) return null
                format = b.getShort(body).toInt()
                channels = b.getShort(body + 2).toInt()
                rate = b.getInt(body + 4)
                bits = b.getShort(body + 14).toInt()
            }
            "data" -> {
                if (format != 1 || bits != 16 || channels !in 1..2 || rate <= 0) return null
                val available = fileSize - body
                val dataSize = if (size == 0L || size > available) available else size
                return WavInfo(rate, channels, body.toLong(), dataSize.coerceAtLeast(0))
            }
        }
        pos = body + size.toInt() + (size.toInt() and 1) // chunks are word aligned
    }
    return null
}

/**
 * Encodes [wav] to AAC-LC in an M4A at [out]. Throws if it cannot; [out] is then left
 * incomplete and the caller deletes it.
 */
fun wavToM4a(wav: File, out: File) {
    RandomAccessFile(wav, "r").use { input ->
        val header = ByteArray(minOf(4096L, input.length()).toInt())
        input.readFully(header)
        val info = parseWav(header, input.length()) ?: error("Not a 16-bit PCM WAV")
        input.seek(info.dataOffset)

        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            info.sampleRate,
            info.channels,
        ).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 48_000 * info.channels)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val bytesPerFrame = 2 * info.channels
            var remaining = info.dataSize
            var framesIn = 0L
            var inputDone = false
            var track = -1
            val outInfo = MediaCodec.BufferInfo()
            val chunk = ByteArray(CHUNK)
            while (true) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (i >= 0) {
                        val buffer = codec.getInputBuffer(i)!!
                        val want =
                            minOf(remaining, minOf(buffer.capacity(), CHUNK).toLong()).toInt() /
                                bytesPerFrame *
                                bytesPerFrame
                        val n = if (want > 0) input.read(chunk, 0, want).coerceAtLeast(0) else 0
                        val pts = framesIn * 1_000_000L / info.sampleRate
                        if (n <= 0) {
                            codec.queueInputBuffer(
                                i,
                                0,
                                0,
                                pts,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            buffer.clear()
                            buffer.put(chunk, 0, n)
                            codec.queueInputBuffer(i, 0, n, pts, 0)
                            remaining -= n
                            framesIn += n / bytesPerFrame
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(outInfo, TIMEOUT_US)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                    }
                    o >= 0 -> {
                        val data = codec.getOutputBuffer(o)!!
                        val config = outInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (!config && outInfo.size > 0 && track >= 0) {
                            muxer.writeSampleData(track, data, outInfo)
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (outInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }
            codec.release()
            runCatching { muxer.stop() }
            muxer.release()
        }
    }
}

private const val CHUNK = 16 * 1024
private const val TIMEOUT_US = 10_000L
