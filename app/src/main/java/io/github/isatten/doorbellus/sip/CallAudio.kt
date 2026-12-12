package io.github.isatten.doorbellus.sip

import android.media.AudioDeviceInfo
import androidx.core.telecom.CallEndpointCompat

/** Where the call's audio is heard (#91). */
enum class AudioOutput { SPEAKER, EARPIECE, WIRED_HEADSET, BLUETOOTH }

/**
 * The answered call's audio controls (#91). Every call starts with the microphone on, and on
 * the loudspeaker (you are looking at the video) unless headphones, a Bluetooth headset, a
 * car or a watch are connected: then on those ([startOnSpeaker]).
 */
data class CallAudio(
    /** The answered call these controls belong to; 0 before the first one. */
    val callId: Long = 0,
    /**
     * Where the audio really is, as confirmed by the system (Telecom's endpoint, or Android's
     * communication device): what the loudspeaker button shows. Null if unknown or another
     * kind (a streaming endpoint).
     */
    val output: AudioOutput? = AudioOutput.SPEAKER,
    /**
     * Where the audio would go with the loudspeaker off, for the button's label while it is
     * on. Null when there is nowhere else (a tablet without an earpiece): the button is off.
     */
    val personal: AudioOutput? = AudioOutput.EARPIECE,
    /** Muted on our screen: our voice is not sent to the door station (nor recorded); its audio and video go on. */
    val muted: Boolean = false,
    /** Muted by the system (a headset button, a watch, the system's call UI, through Telecom). */
    val systemMuted: Boolean = false,
    /**
     * The system's mute is known: always without Telecom; with it, once Telecom told it (or
     * after a short wait). Until then our microphone stays out of the call.
     */
    val systemMuteKnown: Boolean = true,
    /** The microphone level last set in PJSIP: muted (0) or not (1). */
    val gainOff: Boolean = false,
    /** A loudspeaker change asked on our screen that Telecom has not made yet (calls through Telecom). */
    val speakerRequest: SpeakerRequest? = null,
)

/** Our screen's loudspeaker button pressed: [on] or off, the [seq]th press of the call. */
data class SpeakerRequest(val on: Boolean, val seq: Int)

/** On the loudspeaker, as confirmed. */
val CallAudio.speaker: Boolean get() = output == AudioOutput.SPEAKER

/** Our voice should be kept out, by our own mute or the system's. */
val CallAudio.wantsMicrophoneOff: Boolean get() = muted || systemMuted

/**
 * The microphone may be connected to the call and the recording: the system's mute is known,
 * and a mute asked for is applied in PJSIP. If muting failed, the microphone stays out.
 */
val CallAudio.microphoneConnected: Boolean get() = systemMuteKnown &&
    (!wantsMicrophoneOff || gainOff)

/** Our voice is really kept out (not connected, or at level 0): what the mute button shows. */
val CallAudio.microphoneOff: Boolean get() = !microphoneConnected || gainOff

/** The level asked for is not set in PJSIP yet: to be tried again while the call lasts. */
val CallAudio.microphonePending: Boolean get() = gainOff != wantsMicrophoneOff

/** Headphones of any kind: wired, USB or Bluetooth (a headset, a car, a watch, a hearing aid). */
private val HEADSETS = setOf(AudioOutput.WIRED_HEADSET, AudioOutput.BLUETOOTH)

/** With the loudspeaker off: headphones first (wired, then Bluetooth), then the earpiece. */
private val PERSONAL_ORDER =
    listOf(AudioOutput.WIRED_HEADSET, AudioOutput.BLUETOOTH, AudioOutput.EARPIECE)

/**
 * A call starts on the loudspeaker unless headphones are connected: someone answering from a
 * car, a Bluetooth headset or a watch expects to hear it there, not on the phone's speaker.
 */
fun startOnSpeaker(available: Collection<AudioOutput>): Boolean = available.none { it in HEADSETS }

/**
 * The loudspeaker after the connected outputs (by device id) changed from [before] to
 * [after] mid-call: a headset connected takes the audio (as with any phone call, also a
 * second Bluetooth one), and once the last one is gone it is back on the loudspeaker.
 * Anything else leaves [speaker] as it was.
 */
fun <K> speakerAfterDevicesChanged(
    speaker: Boolean,
    before: Map<K, AudioOutput>,
    after: Map<K, AudioOutput>,
): Boolean {
    val had = before.filterValues { it in HEADSETS }.keys
    val has = after.filterValues { it in HEADSETS }.keys
    return when {
        (has - had).isNotEmpty() -> false
        had.isNotEmpty() && has.isEmpty() -> true
        else -> speaker
    }
}

/**
 * The output to use among the [available] ones. The loudspeaker if asked for, otherwise the
 * best personal one (headphones, else the earpiece); if the wanted kind is missing (a tablet has no earpiece), whatever there
 * is. Null when nothing is available.
 */
fun chooseOutput(speaker: Boolean, available: Collection<AudioOutput>): AudioOutput? {
    val order = if (speaker) {
        listOf(AudioOutput.SPEAKER) + PERSONAL_ORDER
    } else {
        PERSONAL_ORDER + AudioOutput.SPEAKER
    }
    return order.firstOrNull { it in available }
}

/** What the loudspeaker button switches to when turned off; null if there is nothing but the loudspeaker. */
fun personalOutput(available: Collection<AudioOutput>): AudioOutput? =
    PERSONAL_ORDER.firstOrNull { it in available }

/**
 * The button's state from the confirmed [current] output and the [available] ones: off the
 * loudspeaker it names the output in use (the earpiece picked by the system even with a
 * Bluetooth headset around), on it the one it would switch to.
 */
fun confirmedAudio(
    current: AudioOutput?,
    available: Collection<AudioOutput>,
): Pair<AudioOutput?, AudioOutput?> {
    val personal = if (current != null && current != AudioOutput.SPEAKER) {
        current
    } else {
        personalOutput(available)
    }
    return current to personal
}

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
