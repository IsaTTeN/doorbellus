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
class AudioRoute(context: Context, private val onPersonalOutput: (AudioOutput) -> Unit = {}) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var speaker = true
    @Volatile private var active = false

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

    private fun devicesChanged() {
        if (active) apply()
    }

    private fun apply() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val devices = am.availableCommunicationDevices
            val outputs = devices.mapNotNull { audioOutputOf(it.type) }
            val target = chooseOutput(speaker, outputs)
            devices.firstOrNull { audioOutputOf(it.type) == target }?.let { am.setCommunicationDevice(it) }
            onPersonalOutput(personalOutput(outputs))
        } else {
            // Android 11 and older: wired headphones take the call audio by themselves; no
            // Bluetooth here (Telecom routes it, when it has the call).
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = speaker
            val wired = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .any { audioOutputOf(it.type) == AudioOutput.WIRED_HEADSET }
            onPersonalOutput(if (wired) AudioOutput.WIRED_HEADSET else AudioOutput.EARPIECE)
        }
    }
}
