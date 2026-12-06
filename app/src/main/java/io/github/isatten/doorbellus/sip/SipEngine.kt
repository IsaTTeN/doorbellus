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

    /** The SIP video view drew its first picture. */
    fun videoRendered()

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

    /** Accept the call (send 200 OK). Audio and SIP video flow only from this moment on. */
    fun answer()

    /** Decline while ringing, or end the call once answered. */
    fun hangUp()
    fun sendDtmf(digits: String)

    /** Back to [CallState.Idle] once the UI has shown the [CallState.Ended] state. */
    fun acknowledgeEnded()
}

data class VideoSize(val width: Int, val height: Int)

data class SipAccount(
    val server: String,
    val port: Int = 5060,
    val username: String,
    val password: String,
)

sealed interface RegistrationState {
    data object Unregistered : RegistrationState
    data object Registering : RegistrationState
    data object Registered : RegistrationState
    data class Failed(val reason: String) : RegistrationState
}

enum class EndReason { HUNG_UP, MISSED, ANSWERED_ELSEWHERE }

sealed interface CallState {
    data object Idle : CallState
    data class Incoming(val from: String) : CallState
    data class Active(val from: String) : CallState
    data class Ended(val reason: EndReason) : CallState
}
