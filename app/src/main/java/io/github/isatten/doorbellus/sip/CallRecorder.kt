package io.github.isatten.doorbellus.sip

import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.log.Log
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.pjsip.pjsua2.AudioMedia
import org.pjsip.pjsua2.AudioMediaRecorder
import org.pjsip.pjsua2.ToneDesc
import org.pjsip.pjsua2.ToneDescVector
import org.pjsip.pjsua2.ToneGenerator
import java.io.File

/** Records the audio of call [callId] into a WAV. Only touched on the pjsip thread. */
internal class CallRecorder(
    private val callId: Long,
    /** The recording in progress, for the app. */
    private val active: MutableStateFlow<ActiveRecording?>,
    /** Gets the WAV once it is complete. */
    private val finished: MutableSharedFlow<CallRecording>,
) {
    /** The recorder and its WAV, while it records. */
    private var recorder: AudioMediaRecorder? = null
    private var wav: File? = null

    /** Silence into the recorder, so the WAV keeps time while no voice reaches it. */
    private var silence: ToneGenerator? = null

    /**
     * Records both voices: the door's (the call's audio) and ours (the microphone,
     * connected by [connect]), which PJSIP's conference bridge mixes into one WAV. One
     * recorder per call, only if there is a [dir] (recording is on); a failure only logs,
     * the call goes on. When PJSIP renews the call's media (network change) the call audio
     * is a new port: connect it to the same recorder (connecting a pair twice only logs
     * "already exists").
     */
    fun start(callAudio: AudioMedia, dir: File?) {
        recorder?.let { rec ->
            try {
                callAudio.startTransmit(rec)
            } catch (e: Exception) {
                Log.e(TAG, "Could not keep recording the door", e)
            }
            return
        }
        if (dir == null) return
        var rec: AudioMediaRecorder? = null
        try {
            dir.mkdirs()
            val file = File(dir, "$callId.wav")
            rec = AudioMediaRecorder().apply { createRecorder(file.path) }
            callAudio.startTransmit(rec)
            recorder = rec
            wav = file
            active.value = ActiveRecording(callId, System.nanoTime())
            Log.i(TAG, "Recording the call")
            keepTime(rec)
        } catch (e: Exception) {
            Log.e(TAG, "Could not start recording", e)
            // Free it here, on the pjsip thread: left to the GC, its finalizer would
            // delete it from a thread PJSIP does not know.
            if (recorder == null) runCatching { rec?.delete() }
        }
    }

    /**
     * Keeps [rec] writing while no voice reaches it: PJSIP's bridge writes nothing to a
     * port no one transmits to, so with the door on hold and our microphone out the WAV
     * would stop growing while the video goes on, and all after it would play too early.
     * A tone generator playing an endless pause is a source that is always there. It has to
     * play one: with nothing to play it gives the bridge no sound at all, not even silence,
     * and the WAV stops all the same. A failure only logs, the call and its recording go on.
     */
    private fun keepTime(rec: AudioMediaRecorder) {
        var tone: ToneGenerator? = null
        try {
            tone = ToneGenerator() // kept first, to delete it below if the rest fails
            tone.createToneGenerator()
            tone.play(ToneDescVector().apply { add(pause()) }, true)
            tone.startTransmit(rec)
            silence = tone
        } catch (e: Exception) {
            Log.e(TAG, "Could not keep the recording in time", e)
            runCatching { tone?.delete() } // here, on the pjsip thread, not by the GC
        }
    }

    /** A tone that never sounds, only its silence after it. */
    private fun pause() = ToneDesc().apply {
        on_msec = 0
        off_msec = PAUSE_MS
    }

    /** Our voice into the recording, if there is one. */
    fun connect(mic: AudioMedia) {
        recorder?.let { mic.startTransmit(it) }
    }

    /** Our voice out of the recording, if there is one. */
    fun disconnect(mic: AudioMedia) {
        recorder?.let { mic.stopTransmit(it) }
    }

    /** Closes the WAV (PJSIP writes its sizes on close) and tells the app it is complete. */
    fun stop() {
        val rec = recorder ?: return
        recorder = null
        active.value = null // the video recording stops now too
        silence?.let { tone -> runCatching { tone.delete() } }
        silence = null
        try {
            rec.delete()
            wav?.let { finished.tryEmit(CallRecording(callId, it)) }
        } catch (e: Exception) {
            Log.e(TAG, "Could not close the recording", e)
        }
        wav = null
    }

    private companion object {
        /** The length of each pause; they follow one another without a gap. */
        const val PAUSE_MS: Short = 1000
    }
}
