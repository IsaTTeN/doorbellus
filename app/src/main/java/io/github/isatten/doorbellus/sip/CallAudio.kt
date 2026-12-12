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
    /** On the loudspeaker: as asked on our screen, or as the system moved it (its call UI, a headset plugged in). */
    val speaker: Boolean = true,
    /** Muted on our screen: our voice is not sent to the door station (nor recorded); its audio and video go on. */
    val muted: Boolean = false,
    /** Muted by the system (a headset button, a watch, the system's call UI, through Telecom). */
    val systemMuted: Boolean = false,
    /**
     * Our voice is really kept out (PJSIP's microphone level is applied): what the mute
     * button shows. It follows [muted] and [systemMuted] once applied, never before, so the
     * button never says "muted" while our voice is still sent.
     */
    val microphoneOff: Boolean = false,
    /**
     * Where the audio goes with the loudspeaker off: headphones if connected, else the
     * earpiece. Null when there is nowhere else (a tablet without an earpiece): the
     * loudspeaker button cannot be turned off.
     */
    val personal: AudioOutput? = AudioOutput.EARPIECE,
)

/** Our voice should be kept out, by our own mute or the system's. */
val CallAudio.wantsMicrophoneOff: Boolean get() = muted || systemMuted

/** The microphone level asked for is not applied yet: it is tried again when the call's audio (re)starts. */
val CallAudio.microphonePending: Boolean get() = microphoneOff != wantsMicrophoneOff

/**
 * Our screen's mute button. Unmuting here also lifts a mute made by the system: the button
 * shows the microphone off either way, and pressing it must let our voice through at once,
 * without waiting for the system to say it unmuted too (it may never say so).
 */
fun CallAudio.mutedHere(on: Boolean): CallAudio =
    if (on) copy(muted = true) else copy(muted = false, systemMuted = false)

/** The microphone level was set (or failed to be): only a success changes what the button shows. */
fun CallAudio.microphoneApplied(ok: Boolean): CallAudio =
    if (ok) copy(microphoneOff = wantsMicrophoneOff) else this

/** Headphones of any kind: wired, USB or Bluetooth (a headset, a car, a watch, a hearing aid). */
private val HEADSETS = setOf(AudioOutput.WIRED_HEADSET, AudioOutput.BLUETOOTH)

/** With the loudspeaker off: headphones first (wired, then Bluetooth), then the earpiece. */
private val PERSONAL_ORDER = listOf(AudioOutput.WIRED_HEADSET, AudioOutput.BLUETOOTH, AudioOutput.EARPIECE)

/**
 * A call starts on the loudspeaker unless headphones are connected: someone answering from a
 * car, a Bluetooth headset or a watch expects to hear it there, not on the phone's speaker.
 */
fun startOnSpeaker(available: Collection<AudioOutput>): Boolean = available.none { it in HEADSETS }

/**
 * The loudspeaker after the connected outputs changed from [before] to [after] mid-call:
 * headphones connected take the audio (as with any phone call), and once the last ones are
 * gone it is back on the loudspeaker. Anything else (the earpiece or the loudspeaker coming
 * and going, a second headset) leaves [speaker] as it was.
 */
fun speakerAfterDevicesChanged(speaker: Boolean, before: Collection<AudioOutput>, after: Collection<AudioOutput>): Boolean {
    val had = before.filterTo(HashSet()) { it in HEADSETS }
    val has = after.filterTo(HashSet()) { it in HEADSETS }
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
    val order = if (speaker) listOf(AudioOutput.SPEAKER) + PERSONAL_ORDER else PERSONAL_ORDER + AudioOutput.SPEAKER
    return order.firstOrNull { it in available }
}

/**
 * The output to use: [pinned] (one picked in the system's call UI) while it is still there,
 * else the best one for [speaker].
 */
fun chooseOutput(speaker: Boolean, pinned: AudioOutput?, available: Collection<AudioOutput>): AudioOutput? =
    pinned?.takeIf { it in available && (it == AudioOutput.SPEAKER) == speaker } ?: chooseOutput(speaker, available)

/** What the loudspeaker button switches to when turned off, for its icon and label; null if there is nothing but the loudspeaker. */
fun personalOutput(available: Collection<AudioOutput>): AudioOutput? = PERSONAL_ORDER.firstOrNull { it in available }

/** What to do with Telecom's endpoint, so our loudspeaker button and the system agree (#91). */
sealed interface RouteStep {
    /** They agree already. */
    data object None : RouteStep
    /** Ask Telecom for [output]: our button changed (or the call just started). */
    data class Request(val output: AudioOutput) : RouteStep
    /** The system moved the audio to [output] (its call UI, a headset, a car): our button follows. */
    data class Follow(val output: AudioOutput) : RouteStep
}

/**
 * Who wins when our button ([speaker]) and Telecom's endpoint ([current]) disagree: our
 * button if it is what just changed ([speakerChanged], also true for the call's first
 * check), else the system if its endpoint just moved ([currentChanged]). Neither (only the
 * list of outputs changed): wait, Telecom may not have moved to our last request yet. Both on
 * the loudspeaker, or both off it, is agreement: which personal output is used is the
 * system's choice.
 */
fun followRoute(
    speaker: Boolean,
    speakerChanged: Boolean,
    currentChanged: Boolean,
    available: Collection<AudioOutput>,
    current: AudioOutput?,
): RouteStep {
    if (current == null || (current == AudioOutput.SPEAKER) == speaker) return RouteStep.None
    if (!speakerChanged) return if (currentChanged) RouteStep.Follow(current) else RouteStep.None
    val target = chooseOutput(speaker, available) ?: return RouteStep.None
    return if (target == current) RouteStep.None else RouteStep.Request(target)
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
