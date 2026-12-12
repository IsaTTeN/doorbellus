package io.github.isatten.doorbellus.sip

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Puts the phone in call mode and sends the call's audio to the loudspeaker or, with it off
 * (#91), to headphones when connected, else to the earpiece. A call starts on headphones if
 * any are connected ([startOnSpeaker]); headphones connected during the call take the audio,
 * and once they are gone it is back on the loudspeaker ([speakerAfterDevicesChanged]).
 * [onChange] tells the loudspeaker state and where the audio goes with it off, for the call
 * screen's button: the route really in use, not just the one asked for.
 *
 * Telecom gets the same choice (TelecomCalls), and an output picked in the system's call UI
 * comes back here through [useOutput], so the system's call UI and ours agree.
 */
class AudioRoute(
    context: Context,
    /** Runs routing work on the thread that also calls [begin], [setSpeaker] and [end]. */
    private val run: (() -> Unit) -> Unit,
    private val onChange: (speaker: Boolean, personal: AudioOutput?) -> Unit = { _, _ -> },
) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    // Only touched on [run]'s thread.
    private var speaker = true
    /** An output picked in the system's call UI, kept while it is there and agrees with [speaker]. */
    private var pinned: AudioOutput? = null
    private var outputs: List<AudioOutput> = emptyList()
    private var active = false

    private val deviceWatch = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = devicesChanged()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = devicesChanged()
    }

    /** Call mode, on the loudspeaker unless headphones are connected. */
    fun begin() {
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        outputs = outputs()
        speaker = startOnSpeaker(outputs)
        pinned = null
        active = true
        Log.i(TAG, "Call audio on ${if (speaker) "the loudspeaker" else "headphones"} (outputs: $outputs)")
        apply()
        am.registerAudioDeviceCallback(deviceWatch, main)
    }

    /** Our screen's loudspeaker button. */
    fun setSpeaker(on: Boolean) {
        speaker = on
        pinned = null
        if (active) apply()
    }

    /** The system moved the call's audio to [output] (its call UI, a watch, a car): keep it there. */
    fun useOutput(output: AudioOutput) {
        speaker = output == AudioOutput.SPEAKER
        pinned = output
        if (active) apply()
    }

    /**
     * Turns off the system-wide microphone mute, if set. Only for a mute Telecom set during
     * our call (a headset button, a watch, the system's call UI): Telecom mutes the phone's
     * microphone itself, so unmuting on our screen must lift it to be heard. Telecom sees the
     * change and reports the call unmuted.
     */
    fun clearSystemMute() {
        if (am.isMicrophoneMute) am.isMicrophoneMute = false
    }

    fun end() {
        active = false
        am.unregisterAudioDeviceCallback(deviceWatch)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = false
        }
        am.mode = AudioManager.MODE_NORMAL
    }

    /** Called on the main thread: queued, so it can never run between [end]'s steps. */
    private fun devicesChanged() = run {
        if (!active) return@run
        val now = outputs()
        val next = speakerAfterDevicesChanged(speaker, outputs, now)
        outputs = now
        if (next != speaker) {
            Log.i(TAG, "Outputs changed ($now): ${if (next) "loudspeaker" else "headphones"}")
            speaker = next
            pinned = null
        }
        apply()
    }

    private fun outputs(): List<AudioOutput> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.availableCommunicationDevices.mapNotNull { audioOutputOf(it.type) }
        } else {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).mapNotNull { audioOutputOf(it.type) }
        }.distinct()

    private fun apply() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val devices = am.availableCommunicationDevices
            outputs = devices.mapNotNull { audioOutputOf(it.type) }.distinct()
            val target = chooseOutput(speaker, pinned, outputs)
            val device = devices.firstOrNull { audioOutputOf(it.type) == target }
            if (device != null && !am.setCommunicationDevice(device)) {
                // Refused: show where the audio really is, not where we asked it to go.
                val actual = am.communicationDevice?.let { audioOutputOf(it.type) }
                Log.w(TAG, "Could not move the call audio to $target, it stays on $actual")
                if (actual != null) speaker = actual == AudioOutput.SPEAKER
                pinned = null
            }
        } else {
            // Android 11 and older: with the loudspeaker off, wired headphones take the call
            // audio by themselves and Telecom routes to a Bluetooth headset.
            outputs = outputs()
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = speaker
        }
        // Nothing but the loudspeaker (a tablet without an earpiece): it stays on.
        val personal = personalOutput(outputs)
        if (personal == null && AudioOutput.SPEAKER in outputs) speaker = true
        onChange(speaker, personal)
    }

    private companion object {
        const val TAG = "DoorBellus"
    }
}
