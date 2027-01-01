package io.github.isatten.doorbellus.video

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.log.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Hands each SIP video picture to two places: the screen, when the call screen shows,
 * and the phone's H.264 encoder, while the call is recorded. PJSIP draws into [inputSurface]
 * (fixed [width] x [height]: the door station's 720p); a GL thread of its own copies every
 * frame on. Recording so goes on while the call screen is away.
 *
 * Everything GL happens on that thread; the public calls post to it.
 */
class FrameTee(private val width: Int = 1280, private val height: Int = 720) {
    private val thread = HandlerThread("video-tee").apply { start() }
    private val gl = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())

    private lateinit var egl: Egl
    private lateinit var program: OesProgram
    private lateinit var input: SurfaceTexture
    private var texture = 0
    private val matrix = FloatArray(16)

    /** Where PJSIP draws the SIP video. Lives as long as the app. */
    lateinit var inputSurface: Surface
        private set

    private var display: EGLSurface? = null
    private var displaySurface: Surface? = null

    /** Told once the first picture is on [display]; null once told. */
    private var onFirstFrame: (() -> Unit)? = null
    private var encoder: TeeEncoder? = null

    /**
     * Width over height of the picture drawn into [inputSurface], which stretches it to its
     * own size: recordings show it in that shape, with black bars (see fitInside). 16:9 until
     * told. The screen's view is given that shape itself, so it is drawn whole there.
     */
    @Volatile
    var contentAspect: Float = WIDE_ASPECT

    init {
        val ready = CountDownLatch(1)
        gl.post {
            egl = Egl()
            program = OesProgram()
            texture = program.newTexture()
            input = SurfaceTexture(texture).apply {
                setDefaultBufferSize(width, height)
                setOnFrameAvailableListener({ onFrame() }, gl)
            }
            inputSurface = Surface(input)
            ready.countDown()
        }
        ready.await()
    }

    /**
     * Shows the video on [surface] (the call screen's), or stops showing it (null); then
     * [onDetached] runs, once nothing draws into the old one any more. [onFirstFrame] runs
     * on the main thread once the first picture is drawn on [surface].
     */
    fun setDisplay(surface: Surface?, onFirstFrame: () -> Unit, onDetached: () -> Unit) {
        gl.post {
            display?.let { egl.release(it) }
            display = null
            displaySurface?.release()
            displaySurface = surface
            this.onFirstFrame = onFirstFrame.takeIf { surface != null }
            if (surface != null) {
                display = runCatching { egl.windowSurface(surface) }
                    .onFailure { Log.e(TAG, "Video: cannot draw on the screen", it) }
                    .getOrNull()
            }
            onDetached()
        }
    }

    /**
     * Starts encoding into an H.264 MP4 at [file], with times from [originNanos]
     * (System.nanoTime, the audio's start). Replaces any encoding in progress.
     */
    fun startRecording(file: File, originNanos: Long) {
        gl.post {
            encoder?.finish()
            encoder = runCatching { TeeEncoder(file, width, height, originNanos, egl) }
                .onFailure { Log.e(TAG, "Video: cannot start the encoder", it) }
                .getOrNull()
        }
    }

    /** Stops encoding; [done] gets the video, or null if no picture was recorded. */
    fun stopRecording(done: (RecordedVideo?) -> Unit) {
        gl.post {
            val e = encoder
            encoder = null
            done(e?.finish())
        }
    }

    private fun onFrame() {
        try {
            egl.makeCurrent(egl.idle)
            input.updateTexImage() // always: a buffer left unconsumed stalls PJSIP
            input.getTransformMatrix(matrix)
            val time = input.timestamp
            display?.let { surface ->
                egl.makeCurrent(surface)
                GLES20.glViewport(0, 0, egl.width(surface), egl.height(surface))
                program.draw(texture, matrix)
                if (egl.swap(surface)) {
                    onFirstFrame?.let { main.post(it) }
                    onFirstFrame = null
                }
            }
            encoder?.takeIf { it.wants(time) }?.let { e ->
                egl.makeCurrent(e.eglSurface)
                GLES20.glViewport(0, 0, width, height)
                GLES20.glClearColor(0f, 0f, 0f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                val box = fitInside(width, height, contentAspect)
                GLES20.glViewport(box.x, box.y, box.width, box.height)
                program.draw(texture, matrix)
                e.frame(time)
                egl.swap(e.eglSurface)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Video: frame lost", e)
        }
    }
}

/**
 * A video-only MP4 and when its first picture came, in microseconds from the recording's
 * origin. The MP4 itself starts at 0 (a lone track loses its delay), so merging adds it back.
 */
data class RecordedVideo(val file: File, val startUs: Long)

/** The H.264 encoder fed by a GL surface, writing a video-only MP4 as frames come. */
private class TeeEncoder(
    private val file: File,
    width: Int,
    height: Int,
    private val originNanos: Long,
    private val egl: Egl,
) {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val drain = HandlerThread("video-encoder").apply { start() }
    private val ended = CountDownLatch(1)
    private var track = -1
    private var samples = 0
    private var lastNanos = -1L
    private var firstNanos = -1L
    private val codecInput: Surface
    val eglSurface: EGLSurface

    init {
        val format = MediaFormat.createVideoFormat(
            MediaFormat.MIMETYPE_VIDEO_AVC,
            width,
            height,
        ).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
            )
            setInteger(MediaFormat.KEY_BIT_RATE, VIDEO_BIT_RATE)
            setInteger(MediaFormat.KEY_FRAME_RATE, 25)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }
        codec.setCallback(
            object : MediaCodec.Callback() {
                override fun onInputBufferAvailable(codec: MediaCodec, index: Int) =
                    Unit // surface input

                override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
                    track = muxer.addTrack(format)
                    muxer.start()
                }

                override fun onOutputBufferAvailable(
                    codec: MediaCodec,
                    index: Int,
                    info: MediaCodec.BufferInfo,
                ) {
                    val data = codec.getOutputBuffer(index)
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (data != null && !config && info.size > 0 && track >= 0) {
                        muxer.writeSampleData(track, data, info)
                        samples++
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ended.countDown()
                }

                override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
                    Log.e(TAG, "Video encoder error", e)
                    ended.countDown()
                }
            },
            Handler(drain.looper),
        )
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codecInput = codec.createInputSurface()
        eglSurface = egl.windowSurface(codecInput)
        codec.start()
    }

    /**
     * Whether to encode a frame drawn at [timeNanos]. PJSIP redraws the same picture now and
     * then, a few ms apart: keeping at most one frame every [MIN_FRAME_NANOS] (the door sends
     * 25 a second) leaves out those copies, and the near-equal times they would get.
     */
    fun wants(timeNanos: Long): Boolean =
        lastNanos < 0 || timeNanos - originNanos - lastNanos >= MIN_FRAME_NANOS

    /** The frame about to be swapped in: its time, from the recording's origin. */
    fun frame(timeNanos: Long) {
        // Increasing and from the audio's origin, so both tracks line up in the MP4.
        val t = maxOf(timeNanos - originNanos, lastNanos + 1, 0)
        lastNanos = t
        if (firstNanos < 0) firstNanos = t
        EGLExt.eglPresentationTimeANDROID(egl.display, eglSurface, t)
    }

    /** Ends the MP4; returns it, or null (deleted) when no picture got in. */
    fun finish(): RecordedVideo? {
        try {
            codec.signalEndOfInputStream()
            ended.await(ENCODER_END_WAIT_SEC, TimeUnit.SECONDS)
        } catch (e: Exception) {
            Log.e(TAG, "Video encoder did not end", e)
        }
        runCatching { codec.stop() }
        codec.release()
        egl.release(eglSurface)
        codecInput.release()
        val ok = track >= 0 && samples > 0 && runCatching { muxer.stop() }.isSuccess
        runCatching { muxer.release() }
        drain.quitSafely()
        if (!ok) file.delete()
        return if (ok) RecordedVideo(file, firstNanos.coerceAtLeast(0) / 1000) else null
    }

    private companion object {
        /** About 15 MB a minute at 720p, enough for a door camera. */
        const val VIDEO_BIT_RATE = 2_000_000

        /** At most about 33 frames a second. */
        const val MIN_FRAME_NANOS = 30_000_000L

        /** The longest a recording waits for the encoder to write its last frames. */
        const val ENCODER_END_WAIT_SEC = 3L
    }
}

/** One EGL context able to draw to recordable window surfaces (screen and encoder). */
private class Egl {
    val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val config: EGLConfig
    private val context: EGLContext

    /** A 1x1 surface to be current on when there is nowhere else to draw. */
    val idle: EGLSurface

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize" }
        val attributes = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(
            EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0,
        ) {
            "eglChooseConfig"
        }
        config = configs[0]!!
        context = EGL14.eglCreateContext(
            display,
            config,
            EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
            0,
        )
        idle = EGL14.eglCreatePbufferSurface(
            display,
            config,
            intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE),
            0,
        )
        makeCurrent(idle)
    }

    fun windowSurface(surface: Surface): EGLSurface =
        EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
            .also { check(it != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface" } }

    fun makeCurrent(surface: EGLSurface) {
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent" }
    }

    fun swap(surface: EGLSurface) = EGL14.eglSwapBuffers(display, surface)

    fun release(surface: EGLSurface) {
        makeCurrent(idle)
        EGL14.eglDestroySurface(display, surface)
    }

    fun width(surface: EGLSurface) = query(surface, EGL14.EGL_WIDTH)
    fun height(surface: EGLSurface) = query(surface, EGL14.EGL_HEIGHT)

    private fun query(surface: EGLSurface, what: Int): Int =
        IntArray(1).also { EGL14.eglQuerySurface(display, surface, what, it, 0) }[0]

    private companion object {
        const val EGL_RECORDABLE_ANDROID = 0x3142
    }
}

/** Draws an external (camera-like) texture over the whole surface. */
private class OesProgram {
    private val program: Int
    private val position: Int
    private val texCoord: Int
    private val texMatrix: Int
    private val quad: FloatBuffer = floats(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val uv: FloatBuffer = floats(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)

    init {
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, VERTEX))
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT))
        GLES20.glLinkProgram(program)
        position = GLES20.glGetAttribLocation(program, "aPosition")
        texCoord = GLES20.glGetAttribLocation(program, "aTexCoord")
        texMatrix = GLES20.glGetUniformLocation(program, "uTexMatrix")
    }

    fun newTexture(): Int {
        val id = IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id)
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_MIN_FILTER,
            GLES20.GL_LINEAR,
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_MAG_FILTER,
            GLES20.GL_LINEAR,
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_WRAP_S,
            GLES20.GL_CLAMP_TO_EDGE,
        )
        GLES20.glTexParameteri(
            GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
            GLES20.GL_TEXTURE_WRAP_T,
            GLES20.GL_CLAMP_TO_EDGE,
        )
        return id
    }

    fun draw(texture: Int, matrix: FloatArray) {
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        GLES20.glUniformMatrix4fv(texMatrix, 1, false, matrix, 0)
        GLES20.glEnableVertexAttribArray(position)
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glEnableVertexAttribArray(texCoord)
        GLES20.glVertexAttribPointer(texCoord, 2, GLES20.GL_FLOAT, false, 0, uv)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun shader(type: Int, source: String): Int = GLES20.glCreateShader(type).also {
        GLES20.glShaderSource(it, source)
        GLES20.glCompileShader(it)
    }

    private companion object {
        const val VERTEX = """
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            uniform mat4 uTexMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uTexMatrix * aTexCoord).xy;
            }
        """
        const val FRAGMENT = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES sTexture;
            varying vec2 vTexCoord;
            void main() {
                gl_FragColor = texture2D(sTexture, vTexCoord);
            }
        """

        fun floats(vararg values: Float): FloatBuffer = ByteBuffer.allocateDirect(
            values.size * 4,
        ).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(values)
            position(0)
        }
    }
}
