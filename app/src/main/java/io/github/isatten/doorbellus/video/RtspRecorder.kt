package io.github.isatten.doorbellus.video

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.history.MissedCallVideo
import io.github.isatten.doorbellus.history.PcmPiece
import io.github.isatten.doorbellus.history.WAV_HEADER_BYTES
import io.github.isatten.doorbellus.history.mergeTracks
import io.github.isatten.doorbellus.history.silenceBefore
import io.github.isatten.doorbellus.history.swapBytes16
import io.github.isatten.doorbellus.history.wavHeader
import io.github.isatten.doorbellus.history.wavToM4a
import io.github.isatten.doorbellus.log.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.TreeMap

/**
 * Records a doorbell's camera over RTSP, picture and sound, with no screen: the video of a
 * missed call (#175), made by the background service while the call rings, so also with the
 * phone in a pocket. Kept only if the call is missed ([stop]).
 *
 * A player of its own, muted, plays the camera into a [FrameTee] of its own, whose encoder
 * makes the same 1280x720 H.264 as a call's recording, in the picture's real shape (see
 * pictureAspect): our door station's squeezed 352x288 sub stream comes out 16:9, a 4:3
 * camera with black bars at the sides. Its sound is caught as the player hands it to the audio
 * output, with the time it plays at, and laid on the picture's clock: the player keeps both
 * in step, so the recording keeps them so.
 *
 * One recording at a time; its player lives on a thread of its own.
 */
@OptIn(UnstableApi::class)
internal class RtspRecorder(private val context: Context, private val dir: File) : MissedCallVideo {
    private val thread = HandlerThread("rtsp-recorder").apply { start() }
    private val handler = Handler(thread.looper)

    /** Made on first use, then kept: it holds a GL context and its thread. */
    private val tee by lazy { FrameTee() }

    /** The recording in progress; only on [handler]. */
    private var session: Session? = null

    /** Asks the camera its picture's shape while a recording starts. */
    private val shapes = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var shapeCheck: Job? = null

    override fun start(callId: Long, doorbell: Doorbell) {
        val url = doorbell.rtspUrl()
        val known = doorbell.aspect(StreamFormats.known.value)
        shapeCheck?.cancel()
        shapeCheck = shapes.launch {
            val aspect = StreamFormats.aspectOf(doorbell)
            handler.post { if (session?.callId == callId) tee.contentAspect = aspect }
        }
        handler.post {
            // Its shape as known now, else 16:9 until its main stream answers (at once,
            // usually: asked when the app started).
            tee.contentAspect = known
            session?.let {
                Log.w(TAG, "Missed call video: call ${it.callId} still recording, dropped")
                it.release()
                tee.stopRecording { video -> video?.file?.delete() }
            }
            session = runCatching { Session(callId, url) }
                .onFailure { Log.e(TAG, "Missed call video: could not start", it) }
                .getOrNull()
        }
    }

    /** See [MissedCallVideo.stop]; the video is in [dir]. */
    override suspend fun stop(callId: Long, keep: Boolean): File? {
        val s = onRecorderThread {
            session?.takeIf { it.callId == callId }?.also {
                session = null
                it.release()
            }
        } ?: return null
        val done = CompletableDeferred<RecordedVideo?>()
        tee.stopRecording { done.complete(it) }
        val video = withTimeoutOrNull(VIDEO_WAIT_MS) { done.await() }
        if (!keep || video == null) {
            video?.file?.delete()
            if (keep) Log.w(TAG, "Missed call video: no picture came")
            return null
        }
        return withContext(Dispatchers.IO) {
            try {
                s.finish(video)
            } finally {
                video.file.delete()
            }
        }
    }

    /** Runs [block] on the recorder's thread, where [session] and the player live. */
    private suspend fun <T> onRecorderThread(block: () -> T): T {
        val result = CompletableDeferred<T>()
        handler.post { runCatching(block).fold(result::complete, result::completeExceptionally) }
        return result.await()
    }

    private inner class Session(val callId: Long, url: String) {
        /** The recording's time origin (System.nanoTime), the picture's and the sound's. */
        private val origin = System.nanoTime()
        private val sound = SoundCatcher()

        /**
         * For each picture shown, the media time it had (µs) and how much later the player
         * showed it on the System.nanoTime clock (ns): how a sound's media time maps to when
         * it played. Several, in case the player paused (rebuffering) halfway.
         */
        private val shown = TreeMap<Long, Long>()
        private var firstShown = false
        private val player: ExoPlayer
        private val quiet = url in noSound

        init {
            dir.mkdirs()
            tee.startRecording(File(dir, "$callId.rtsp.video.mp4"), origin)
            val renderers = object : DefaultRenderersFactory(context) {
                override fun buildAudioSink(
                    context: Context,
                    enableFloatOutput: Boolean,
                    enableAudioOutputPlaybackParams: Boolean,
                ): AudioSink? = super.buildAudioSink(
                    context,
                    false, // 16-bit, as caught
                    enableAudioOutputPlaybackParams,
                )?.let { CatchingSink(it, sound) }
            }
            player = ExoPlayer.Builder(context, renderers).setLooper(thread.looper).build()
            player.volume = 0f // recorded, never heard: the phone is ringing
            player.setVideoFrameMetadataListener { presentationUs, releaseNs, _, _ ->
                synchronized(shown) { shown[presentationUs] = releaseNs - presentationUs * 1000 }
                if (!firstShown) {
                    firstShown = true
                    handler.post { Log.i(TAG, "Missed call video: recording") }
                    handler.postDelayed({ checkSound(url) }, this, SOUND_WAIT_MS)
                }
            }
            player.setVideoSurface(tee.inputSurface)
            player.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    Log.w(TAG, "Missed call video: camera error ${error.errorCodeName}")
                }
            })
            if (quiet) {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .build()
            }
            player.setMediaSource(
                RtspMediaSource.Factory()
                    .setForceUseRtpTcp(true)
                    .createMediaSource(MediaItem.fromUri(url)),
            )
            player.playWhenReady = true
            player.prepare()
            handler.postDelayed({ if (session === this) release() }, this, MAX_RECORDING_MS)
        }

        /**
         * The player keeps the picture in step with the sound: a camera whose sound never
         * comes would leave the picture on its first image. Then on without the sound, as
         * the call screen does (see RtspVideo).
         */
        private fun checkSound(url: String) {
            if (session !== this || quiet || sound.caught) return
            val soundChosen = player.currentTracks.groups.any {
                it.type == C.TRACK_TYPE_AUDIO && it.isSelected
            }
            if (!soundChosen) return
            Log.w(TAG, "Missed call video: the camera's sound never came, recording without it")
            noSound += url
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .build()
        }

        fun release() {
            handler.removeCallbacksAndMessages(this)
            runCatching { player.release() }
        }

        /** The MP4 of [video] with the sound, if any came, at [dir]; on an IO thread. */
        fun finish(video: RecordedVideo): File {
            val out = File(dir, "$callId.rtsp.mp4")
            val wav = File(dir, "$callId.rtsp.wav")
            val m4a = File(dir, "$callId.rtsp.m4a")
            try {
                val withSound = writeWav(wav) && runCatching { wavToM4a(wav, m4a) }
                    .onFailure { Log.e(TAG, "Missed call video: sound not encoded", it) }
                    .isSuccess
                if (withSound) {
                    mergeTracks(listOf(video.file to video.startUs, m4a to 0L), out)
                } else {
                    video.file.copyTo(out, overwrite = true)
                }
                Log.i(
                    TAG,
                    "Missed call video: ${out.length() / 1024} KB, " +
                        if (withSound) "with sound" else "without sound",
                )
                return out
            } finally {
                wav.delete()
                m4a.delete()
            }
        }

        /** The sound caught, each piece where it played from the origin; false if none. */
        private fun writeWav(wav: File): Boolean {
            val pieces = sound.pieces()
            val format = sound.format ?: return false
            val offsets = synchronized(shown) { TreeMap(shown) }
            if (pieces.isEmpty() || offsets.isEmpty()) return false
            Log.i(
                TAG,
                "Missed call video: sound from ${pieces.first().timeUs / 1000} ms, " +
                    "picture from ${offsets.firstKey() / 1000} ms (media time)",
            )
            // A piece said to play outside the recording has a time on another base: left out,
            // so it cannot fill the WAV with hours of silence.
            val lastUs = (System.nanoTime() - origin) / 1000 + SOUND_SLACK_US
            var skipped = 0
            var written = 0L
            RandomAccessFile(wav, "rw").use { out ->
                out.setLength(0)
                out.write(ByteArray(WAV_HEADER_BYTES))
                val zeros = ByteArray(SILENCE_CHUNK)
                for (piece in pieces) {
                    val offsetNs = (offsets.floorEntry(piece.timeUs) ?: offsets.firstEntry()).value
                    val playsUs = (piece.timeUs * 1000 + offsetNs - origin) / 1000
                    if (playsUs !in -SOUND_SLACK_US..lastUs) {
                        skipped++
                        continue
                    }
                    var gap = silenceBefore(playsUs, written, format.rate, format.channels)
                    written += gap
                    while (gap > 0) {
                        val n = minOf(gap, zeros.size.toLong()).toInt()
                        out.write(zeros, 0, n)
                        gap -= n
                    }
                    out.write(piece.data)
                    written += piece.data.size
                }
                out.seek(0)
                out.write(wavHeader(format.rate, format.channels, written))
            }
            if (skipped >
                0
            ) {
                Log.w(
                    TAG,
                    "Missed call video: $skipped of ${pieces.size} sound pieces out of time",
                )
            }
            return skipped < pieces.size
        }
    }

    private companion object {
        /** The longest [stop] waits for the encoder to finish. */
        const val VIDEO_WAIT_MS = 10_000L

        /** How long the picture may wait for the camera's sound before going on without it. */
        const val SOUND_WAIT_MS = 3_000L

        /** A doorbell rings far shorter: past this, a call that never ended stops recording. */
        const val MAX_RECORDING_MS = 5 * 60_000L

        /** How far outside the recording a piece of sound may be said to play. */
        const val SOUND_SLACK_US = 1_000_000L

        /** Silence is written this many bytes at a time. */
        const val SILENCE_CHUNK = 64 * 1024
    }
}

/** The sound's format, as caught. */
private class PcmFormat(val rate: Int, val channels: Int, val bigEndian: Boolean)

/** Keeps every piece of sound the player plays, in order. */
@OptIn(UnstableApi::class)
private class SoundCatcher {
    private val list = ArrayList<PcmPiece>()
    private var bytes = 0L

    @Volatile var format: PcmFormat? = null

    @Volatile var caught = false
        private set

    fun configure(encoding: Int, rate: Int, channels: Int) {
        format = when (encoding) {
            C.ENCODING_PCM_16BIT -> PcmFormat(rate, channels, bigEndian = false)
            C.ENCODING_PCM_16BIT_BIG_ENDIAN -> PcmFormat(rate, channels, bigEndian = true)
            else -> null.also { Log.w(TAG, "Missed call video: sound in PCM $encoding, not kept") }
        }
    }

    fun add(timeUs: Long, buffer: ByteBuffer) {
        val f = format ?: return
        if (bytes > MAX_SOUND_BYTES) return
        val data = ByteArray(buffer.remaining()).also { buffer.duplicate().get(it) }
        synchronized(list) {
            list += PcmPiece(timeUs, if (f.bigEndian) swapBytes16(data) else data)
        }
        bytes += data.size
        caught = true
    }

    fun pieces(): List<PcmPiece> = synchronized(list) { list.toList() }

    private companion object {
        /** About 5 minutes of 48 kHz stereo: past it, a ringing that never ended. */
        const val MAX_SOUND_BYTES = 60_000_000L
    }
}

/** The player's audio output, with each new piece of sound also handed to [sound]. */
@OptIn(UnstableApi::class)
private class CatchingSink(sink: AudioSink, private val sound: SoundCatcher) :
    ForwardingAudioSink(sink) {
    /** The last piece's time: the player hands a piece again until it is all taken. */
    private var last = Long.MIN_VALUE

    /**
     * What the player adds to the times it hands here (10^12 µs): the pictures' media times,
     * given to the frame listener, come without it.
     */
    private var streamOffsetUs = 0L

    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        streamOffsetUs = outputStreamOffsetUs
        super.setOutputStreamOffsetUs(outputStreamOffsetUs)
    }

    override fun configure(config: AudioSink.AudioSinkConfig) {
        val format = config.format
        sound.configure(format.pcmEncoding, format.sampleRate, format.channelCount)
        super.configure(config)
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int,
    ): Boolean {
        if (presentationTimeUs != last) {
            last = presentationTimeUs
            sound.add(presentationTimeUs - streamOffsetUs, buffer)
        }
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    override fun flush() {
        last = Long.MIN_VALUE
        super.flush()
    }
}
