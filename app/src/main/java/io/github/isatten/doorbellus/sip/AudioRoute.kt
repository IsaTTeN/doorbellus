package io.github.isatten.doorbellus.sip

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi

/**
 * Puts the phone in call mode and, for a call Telecom does not route (it is not available, or
 * not yet), sends the call's audio to the loudspeaker or, with it off (#91), to headphones
 * when connected, else to the earpiece. A call starts on headphones if any are connected
 * ([startOnSpeaker]); a headset connected during the call takes the audio, and once the last
 * one is gone it is back on the loudspeaker ([speakerAfterDevicesChanged]). [onChange] tells
 * the output in use (on Android 12+ as Android confirms it) and where the audio would go
 * with the loudspeaker off, for the call screen's button.
 *
 * A call through Telecom is routed by Telecom alone (TelecomCalls): this then only sets the
 * call mode ([begin] with routing off, or [handOver] once Telecom takes the call).
 */
class AudioRoute(
    context: Context,
    /** Runs routing work on the thread that also calls [begin], [setSpeaker] and [end]. */
    private val run: (() -> Unit) -> Unit,
    private val onChange: (output: AudioOutput?, personal: AudioOutput?) -> Unit = { _, _ -> },
) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    // Only touched on [run]'s thread.
    private var speaker = true

    /** The call outputs connected, by device id. */
    private var devices: Map<Int, AudioOutput> = emptyMap()
    private var routing = false

    private val deviceWatch = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = devicesChanged()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = devicesChanged()
    }

    @get:RequiresApi(Build.VERSION_CODES.S)
    private val deviceInUse by lazy {
        AudioManager.OnCommunicationDeviceChangedListener { run { if (routing) report() } }
    }

    /** The outputs connected now, for the call's first choice. */
    fun outputs(): List<AudioOutput> = connected().values.distinct()

    /** Call mode; routed here unless Telecom routes it ([routing] off). */
    fun begin(routing: Boolean) {
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        if (!routing) return
        devices = connected()
        speaker = startOnSpeaker(devices.values)
        this.routing = true
        Log.i(
            TAG,
            "Call audio on ${if (speaker) "the loudspeaker" else "headphones"} (outputs: ${devices.values})",
        )
        apply()
        am.registerAudioDeviceCallback(deviceWatch, main)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.addOnCommunicationDeviceChangedListener(Runnable::run, deviceInUse)
        }
    }

    /** Telecom took the call after it was answered: it routes from now on, where the audio already is. */
    fun handOver() {
        if (!routing) return
        stopWatching()
        Log.i(TAG, "Telecom routes the call audio from now on")
    }

    /** Our screen's loudspeaker button (calls not routed by Telecom). */
    fun setSpeaker(on: Boolean) {
        speaker = on
        if (routing) apply()
    }

    /**
     * Turns off the system-wide microphone mute, if set: Telecom's mute (a headset button, a
     * watch, the system's call UI) is the phone's own, so unmuting on our screen must lift it
     * to be heard. Telecom sees the change and reports the call unmuted. True if the
     * microphone is no longer muted.
     */
    fun clearSystemMute(): Boolean {
        if (am.isMicrophoneMute) am.isMicrophoneMute = false
        return !am.isMicrophoneMute
    }

    fun end() {
        val routed = routing
        if (routed) stopWatching()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (routed) am.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = false
        }
        am.mode = AudioManager.MODE_NORMAL
    }

    private fun stopWatching() {
        routing = false
        am.unregisterAudioDeviceCallback(deviceWatch)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.removeOnCommunicationDeviceChangedListener(deviceInUse)
        }
    }

    /** Called on the main thread: queued, so it can never run between [end]'s steps. */
    private fun devicesChanged() = run {
        if (!routing) return@run
        val now = connected()
        val next = speakerAfterDevicesChanged(speaker, devices, now)
        devices = now
        if (next != speaker) {
            Log.i(
                TAG,
                "Outputs changed (${now.values}): ${if (next) "loudspeaker" else "headphones"}",
            )
        }
        speaker = next
        apply()
    }

    private fun connected(): Map<Int, AudioOutput> {
        val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.availableCommunicationDevices
        } else {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        }
        return list.mapNotNull { d -> audioOutputOf(d.type)?.let { d.id to it } }.toMap()
    }

    private fun apply() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val available = am.availableCommunicationDevices
            devices =
                available.mapNotNull { d -> audioOutputOf(d.type)?.let { d.id to it } }.toMap()
            val target = chooseOutput(speaker, devices.values)
            val device = available.firstOrNull { audioOutputOf(it.type) == target }
            if (device != null && !am.setCommunicationDevice(device)) {
                Log.w(TAG, "Could not move the call audio to $target")
            }
        } else {
            // Android 11 and older: with the loudspeaker off, wired headphones take the call
            // audio by themselves (Bluetooth would need SCO: not handled yet).
            devices = connected()
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = speaker
        }
        report()
    }

    /** The output in use: Android's communication device on 12+, else what was asked. */
    private fun report() {
        val outputs = devices.values
        val inUse = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.communicationDevice?.let { audioOutputOf(it.type) }
        } else {
            chooseOutput(speaker, outputs)
        }
        val (output, personal) = confirmedAudio(inUse, outputs)
        onChange(output, personal)
    }

    private companion object {
        const val TAG = "DoorBellus"
    }
}
