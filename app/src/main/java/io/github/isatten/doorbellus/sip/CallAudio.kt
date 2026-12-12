package io.github.isatten.doorbellus.sip

import android.media.AudioDeviceInfo
import androidx.core.telecom.CallEndpointCompat

/** Where the call's audio is heard (#91). */
enum class AudioOutput { SPEAKER, EARPIECE, WIRED_HEADSET, BLUETOOTH }

/**
 * The answered call's audio controls (#91). Every call starts from the defaults: on the
 * loudspeaker (you are looking at the video) and with the microphone on.
 */
data class CallAudio(
    /** The answered call these controls belong to; 0 before the first one. */
    val callId: Long = 0,
    val speaker: Boolean = true,
    /** Muted on our screen: our voice is not sent to the door station (nor recorded); its audio and video go on. */
    val muted: Boolean = false,
    /** Muted by the system (a headset button, a watch, the system's call UI, through Telecom). */
    val systemMuted: Boolean = false,
    /** Where the audio goes with the loudspeaker off: headphones if connected, else the earpiece. */
    val personal: AudioOutput = AudioOutput.EARPIECE,
)

/** Our voice is kept out, by our own mute or the system's: what the mute button shows. */
val CallAudio.microphoneOff: Boolean get() = muted || systemMuted

/** With the loudspeaker off: headphones first (wired, then Bluetooth), then the earpiece. */
private val PERSONAL_ORDER = listOf(AudioOutput.WIRED_HEADSET, AudioOutput.BLUETOOTH, AudioOutput.EARPIECE)

/**
 * The output to use among the [available] ones. The loudspeaker if asked for, otherwise the
 * best personal one (headphones, else the earpiece); if the wanted kind is missing (a tablet has no earpiece), whatever there
 * is. Null when nothing is available.
 */
fun chooseOutput(speaker: Boolean, available: Collection<AudioOutput>): AudioOutput? {
    val order = if (speaker) listOf(AudioOutput.SPEAKER) + PERSONAL_ORDER else PERSONAL_ORDER + AudioOutput.SPEAKER
    return order.firstOrNull { it in available }
}

/** What the loudspeaker button switches to when turned off, for its icon and label. */
fun personalOutput(available: Collection<AudioOutput>): AudioOutput =
    PERSONAL_ORDER.firstOrNull { it in available } ?: AudioOutput.EARPIECE

/** An Android audio device ([AudioDeviceInfo] type) as a call output; null if it is not one. */
fun audioOutputOf(deviceType: Int): AudioOutput? = when (deviceType) {
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> AudioOutput.SPEAKER
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> AudioOutput.EARPIECE
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_USB_HEADSET,
    -> AudioOutput.WIRED_HEADSET
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_HEARING_AID,
    -> AudioOutput.BLUETOOTH
    else -> null
}

/** A Telecom call endpoint ([CallEndpointCompat] type) as a call output; null if it is not one. */
fun endpointOutputOf(endpointType: Int): AudioOutput? = when (endpointType) {
    CallEndpointCompat.TYPE_SPEAKER -> AudioOutput.SPEAKER
    CallEndpointCompat.TYPE_EARPIECE -> AudioOutput.EARPIECE
    CallEndpointCompat.TYPE_WIRED_HEADSET -> AudioOutput.WIRED_HEADSET
    CallEndpointCompat.TYPE_BLUETOOTH -> AudioOutput.BLUETOOTH
    else -> null
}
