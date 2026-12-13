package io.github.isatten.doorbellus.history

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import io.github.isatten.doorbellus.sip.ActiveRecording
import io.github.isatten.doorbellus.video.FrameTee
import io.github.isatten.doorbellus.video.RecordedVideo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

/**
 * Records the SIP video of the call being recorded (#49): starts the [tee]'s encoder when the
 * engine starts recording a call's audio, from the same time origin, and stops it when the
 * call ends. The video-only MP4 lands in [dir], next to the call's WAV.
 */
class CallVideoRecorder(private val tee: FrameTee, private val dir: File) {
    /** Whether the video is recorded with the voices (a setting); read when a recording starts. */
    @Volatile var withVideo = false

    private val results = ConcurrentHashMap<Long, CompletableDeferred<RecordedVideo?>>()

    /** Follows the engine's recording state; runs until cancelled. */
    suspend fun follow(recording: StateFlow<ActiveRecording?>) {
        var current: ActiveRecording? = null // the call whose video is being recorded
        recording.collect { active ->
            val old = current
            if (old != null && active?.callId != old.callId) {
                val result = results[old.callId]
                tee.stopRecording { result?.complete(it) }
                current = null
            }
            if (active != null && active.callId != old?.callId && withVideo) {
                results[active.callId] = CompletableDeferred()
                dir.mkdirs()
                tee.startRecording(File(dir, "${active.callId}.video.mp4"), active.startNanos)
                current = active
            }
        }
    }

    /** Call [callId]'s video, once its encoder has finished; null if it has none. */
    suspend fun video(callId: Long): RecordedVideo? {
        // Left in [results] until it is done: the call's end reaches [follow], which completes
        // it, and the caller of this, in either order.
        val result = results[callId] ?: return null
        return try {
            withTimeoutOrNull(VIDEO_WAIT_MS) { result.await() }
        } finally {
            results.remove(callId)
        }
    }

    private companion object {
        /** The longest the history waits for a call's video to be finished. */
        const val VIDEO_WAIT_MS = 10_000L
    }
}

/**
 * Copies every track of [inputs] (already encoded: the call's H.264 video and AAC audio) into
 * one MP4 at [out], without re-encoding. Each input's times are shifted by its offset (µs):
 * the video's first picture comes some seconds after the audio's start, and must stay there
 * for lips and voice to match. See [mergedTime] for how every track still starts at 0.
 */
fun mergeTracks(inputs: List<Pair<File, Long>>, out: File) {
    val extractors = inputs.map { (file, _) -> MediaExtractor().apply { setDataSource(file.path) } }
    val offsets = extractors.zip(inputs.map { it.second }).toMap()
    val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    try {
        val tracks = extractors.flatMap { extractor ->
            (0 until extractor.trackCount).map { i ->
                Triple(extractor, i, muxer.addTrack(extractor.getTrackFormat(i)))
            }
        }
        muxer.start()
        val buffer = ByteBuffer.allocate(2 * 1024 * 1024)
        val info = MediaCodec.BufferInfo()
        for ((extractor, track, target) in tracks) {
            extractor.unselectAllTracks()
            extractor.selectTrack(track)
            extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            var first = true
            while (true) {
                info.size = extractor.readSampleData(buffer, 0)
                if (info.size < 0) break
                info.offset = 0
                info.presentationTimeUs =
                    mergedTime(extractor.sampleTime, offsets[extractor] ?: 0L, first)
                first = false
                info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else {
                    0
                }
                muxer.writeSampleData(target, buffer, info)
                extractor.advance()
            }
        }
        muxer.stop()
    } finally {
        runCatching { muxer.release() }
        extractors.forEach { it.release() }
    }
}

/**
 * A sample's time in the merged MP4: its own time shifted by its track's [offset], except the
 * track's [first] sample, which starts at 0 and shows until the next one (the first picture
 * stays still while the audio before it plays). A track starting later than 0 would need an
 * edit list, which the phone's player follows but apps that re-encode a shared video (Signal)
 * drop, putting the video seconds ahead of the voices.
 */
internal fun mergedTime(sampleTime: Long, offset: Long, first: Boolean): Long =
    if (first) 0L else (sampleTime + offset).coerceAtLeast(1L)

private fun MediaExtractor.unselectAllTracks() {
    for (i in 0 until trackCount) runCatching { unselectTrack(i) }
}
