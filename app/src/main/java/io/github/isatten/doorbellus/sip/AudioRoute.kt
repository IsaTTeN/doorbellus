package io.github.isatten.doorbellus.sip

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * Puts the phone in call mode and sends the call's audio to the loudspeaker or, with it off
 * (#91), to headphones when connected, else to the earpiece. Headphones plugged in or
 * unplugged during the call move the audio again. [onPersonalOutput] tells where the audio
 * goes with the loudspeaker off, for the call screen's button.
 *
 * Telecom gets the same choice (TelecomCalls), so the system's call UI agrees with ours.
 */
class AudioRoute(
    context: Context,
    /** Runs routing work on the thread that also calls [begin], [setSpeaker] and [end]. */
    private val run: (() -> Unit) -> Unit,
    private val onPersonalOutput: (AudioOutput) -> Unit = {},
) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    // Only touched on [run]'s thread.
    private var speaker = true
    private var active = false

    private val deviceWatch = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = devicesChanged()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = devicesChanged()
    }

    /** Call mode, on the loudspeaker (the default for every call). */
    fun begin() {
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        speaker = true
        active = true
        apply()
        am.registerAudioDeviceCallback(deviceWatch, main)
    }

    fun setSpeaker(on: Boolean) {
        speaker = on
        if (active) apply()
    }

    /**
     * Turns off the system-wide microphone mute, if set (Telecom sets it for a mute from a
     * headset, a watch or the system's call UI): unmuting on our screen must be heard.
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
    private fun devicesChanged() = run { if (active) apply() }

    private fun apply() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val devices = am.availableCommunicationDevices
            val outputs = devices.mapNotNull { audioOutputOf(it.type) }
            val target = chooseOutput(speaker, outputs)
            devices.firstOrNull { audioOutputOf(it.type) == target }?.let { am.setCommunicationDevice(it) }
            onPersonalOutput(personalOutput(outputs))
        } else {
            // Android 11 and older: with the loudspeaker off, wired headphones take the call
            // audio by themselves and Telecom routes to a Bluetooth headset.
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = speaker
            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).mapNotNull { audioOutputOf(it.type) }
            onPersonalOutput(personalOutput(outputs))
        }
    }
}
