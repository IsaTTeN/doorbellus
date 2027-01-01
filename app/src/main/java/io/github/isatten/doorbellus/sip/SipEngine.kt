package io.github.isatten.doorbellus.sip

import android.view.Surface
import kotlinx.coroutines.flow.StateFlow

/**
 * The app's only view of the SIP/media stack. The UI and services talk to this
 * interface, never to PJSIP directly, so the engine can be swapped (plan B:
 * liblinphone core) without touching the rest of the app.
 */
interface SipEngine {
    val registration: StateFlow<RegistrationState>
    val call: StateFlow<CallState>

    /**
     * Size of the SIP video once its first picture is on screen; null while there is
     * none. The UI keeps showing RTSP until this turns non-null (hand-over).
     */
    val videoSize: StateFlow<VideoSize?>

    /**
     * Size of the SIP video as decoded, also with no call screen (the recording's shape);
     * null while there is none.
     */
    val decodedVideoSize: StateFlow<VideoSize?> get() = videoSize

    /** The SIP video view of answered call [callId] drew its first picture (ignored if not current). */
    fun videoRendered(callId: Long)

    /**
     * Where to draw the SIP video. Pass null when the view goes away; [onDetached] runs
     * once the engine no longer draws into the old surface, so it can be released.
     */
    fun setVideoSurface(surface: Surface?, onDetached: () -> Unit = {})

    fun start(account: SipAccount)
    fun stop()

    /**
     * Registers again now if we are not registered (the app came back to the foreground).
     * With [networkChanged] the SIP socket is also rebuilt, for a new Wi-Fi, mobile data or VPN.
     */
    fun refresh(networkChanged: Boolean = false)

    /**
     * Sends a REGISTER now even if we are registered. The background service calls it from
     * a keep-alive alarm: PJSIP's own refresh timer does not run while the phone sleeps.
     */
    fun renewRegistration()

    /**
     * Android has no network at all. PJSIP keeps its registration until it expires, and so
     * would show registered with nothing to reach: show it failed instead, until a network
     * comes back and [refresh] (with networkChanged) registers again.
     */
    fun networkLost()

    /**
     * Accept call [callId] (send 200 OK). Audio and SIP video flow only from this moment on.
     * Ignored if that call is no longer the current one: an Answer tapped on a stale
     * notification must never pick up the next caller.
     */
    fun answer(callId: Long)

    /**
     * Calls the doorbell at extension [number] (shown as [name]), with audio and video: the
     * door station answers by itself, and from then on it is a normal call. Ignored while
     * another call goes on, or if [number] is not an extension ([isExtensionNumber]): never
     * free text.
     */
    fun callDoorbell(number: String, name: String)

    /**
     * Decline call [callId] while ringing, cancel it while calling, or end it once answered
     * (ignored if not current).
     */
    fun hangUp(callId: Long)

    /** Sends the door code in call [callId]; groups still pending are dropped if it ends. */
    fun sendDtmf(callId: Long, digits: String)

    /**
     * The answered call's loudspeaker and microphone, back to the defaults (loudspeaker
     * on, microphone on) each time a call is answered.
     */
    val callAudio: StateFlow<CallAudio>

    /** Loudspeaker on, or off (headphones or earpiece) in answered call [callId] (ignored if not current). */
    fun setSpeaker(callId: Long, on: Boolean)

    /**
     * Call [callId] is known to Telecom, which then routes its audio alone (the loudspeaker
     * button asks it through [callAudio]'s request) and owns the system's mute.
     */
    fun useTelecomAudio(callId: Long)

    /**
     * Telecom confirmed answered call [callId]'s [output] (also one picked in the system's
     * call UI, a watch, a car), and where it would go with the loudspeaker off ([personal],
     * null if nowhere): what the loudspeaker button shows.
     */
    fun setSystemOutput(callId: Long, output: AudioOutput?, personal: AudioOutput?)

    /**
     * Stops (or resumes) sending our voice in answered call [callId]; the door station's audio
     * and video go on, and the recording keeps its audio without ours. Ignored if not current.
     */
    fun setMicrophoneMuted(callId: Long, muted: Boolean)

    /**
     * The system muted (or unmuted) the microphone in answered call [callId]: a headset button,
     * a watch, the system's call UI (Telecom). Kept apart from our own mute: either one keeps
     * our voice out, and the system's unmute never undoes a mute made on our screen. May come
     * while [callId] is still ringing: it then applies once answered.
     */
    fun setSystemMuted(callId: Long, muted: Boolean)

    /**
     * The transfer of the answered call going on, or the last one that failed while it is
     * shown; null otherwise (see Transfer.kt).
     */
    val transfer: StateFlow<Transfer?>

    /**
     * Puts answered call [callId] on hold and calls extension [number] (shown as [name]), audio
     * only. Ignored if that call is not the current answered one, a transfer is already going
     * on, or [number] is not an extension ([isExtensionNumber]): never free text.
     */
    fun startTransfer(callId: Long, name: String, number: String)

    /** The extension answered: passes the door call to it and leaves both calls. */
    fun completeTransfer(callId: Long)

    /** Hangs up on the extension and takes the door call off hold. */
    fun cancelTransfer(callId: Long)

    /** Back to [CallState.Idle] once the [CallState.Ended] of call [callId] was shown. */
    fun acknowledgeEnded(callId: Long)

    /**
     * Where answered calls are recorded, both voices mixed into `<call id>.wav`; null
     * records nothing. Read when a call's audio starts: a change applies to the next call.
     */
    var recordingDir: java.io.File?

    /** A call's recording, complete once the call has ended. */
    val recordings: kotlinx.coroutines.flow.Flow<CallRecording>

    /**
     * The call being recorded, from its audio's start to the call's end; null otherwise.
     * The video recording follows it, from the same time origin.
     */
    val recording: StateFlow<ActiveRecording?>
}

/** Call [callId] is being recorded; its audio started at [startNanos] (System.nanoTime). */
data class ActiveRecording(val callId: Long, val startNanos: Long)

/** The WAV of call [callId], both voices mixed, closed and complete. */
data class CallRecording(val callId: Long, val wav: java.io.File)

data class VideoSize(val width: Int, val height: Int)

/**
 * The SIP line to register. [portGiven] is false when the server field has no port: then a
 * server given by name may point elsewhere through DNS SRV, as public SIP providers do.
 */
data class SipAccount(
    val server: String,
    val port: Int = DEFAULT_PORT,
    val username: String,
    val password: String,
    val portGiven: Boolean = false,
) {
    companion object {
        const val DEFAULT_PORT = 5060
    }
}

sealed interface RegistrationState {
    data object Unregistered : RegistrationState
    data object Registering : RegistrationState
    data object Registered : RegistrationState
    data class Failed(val reason: String) : RegistrationState
}

enum class EndReason {
    HUNG_UP,
    MISSED,
    ANSWERED_ELSEWHERE,

    /** Declined here while it rang (the history tells it from a missed call). */
    DECLINED,

    /** Passed to another extension of the house ([CallState.Ended.transferredTo]). */
    TRANSFERRED,

    /** Our call to the doorbell, cancelled here before it answered. */
    CANCELLED,

    /** Our call to the doorbell: it is in another call. */
    BUSY,

    /** Our call to the doorbell: it did not answer in time. */
    NO_ANSWER,

    /** Our call to the doorbell: the PBX could not put it through (unknown, offline, not allowed). */
    UNREACHABLE,
}

/**
 * One doorbell call at a time. [id] tells calls apart (also two in a row from the same
 * door station), so the screen, notifications and Telecom act on the right one.
 */
sealed interface CallState {
    data object Idle : CallState

    /** [from]: the caller's name for display; [caller]: its SIP user (extension), to tell doorbells apart. */
    data class Incoming(val from: String, val id: Long = 0, val caller: String = "") : CallState

    /** We call the doorbell [to] (its name for display) at extension [caller]; not answered yet. */
    data class Outgoing(val to: String, val id: Long = 0, val caller: String = "") : CallState
    data class Active(val from: String, val id: Long = 0, val caller: String = "") : CallState

    /** [transferredTo]: the extension's name when [reason] is [EndReason.TRANSFERRED]. */
    data class Ended(val reason: EndReason, val id: Long = 0, val transferredTo: String = "") :
        CallState
}

/** The caller's SIP user (extension) while the call rings or goes on; blank otherwise. */
val CallState.caller: String
    get() = when (this) {
        is CallState.Incoming -> caller
        is CallState.Outgoing -> caller
        is CallState.Active -> caller
        else -> ""
    }

/** The call this state belongs to; null when idle. */
val CallState.callId: Long?
    get() = when (this) {
        is CallState.Incoming -> id
        is CallState.Outgoing -> id
        is CallState.Active -> id
        is CallState.Ended -> id
        CallState.Idle -> null
    }
