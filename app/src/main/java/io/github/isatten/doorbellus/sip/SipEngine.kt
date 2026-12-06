package io.github.isatten.doorbellus.sip

import kotlinx.coroutines.flow.StateFlow

/**
 * The app's only view of the SIP/media stack. The UI and services talk to this
 * interface, never to PJSIP directly, so the engine can be swapped (plan B:
 * liblinphone core) without touching the rest of the app.
 */
interface SipEngine {
    val registration: StateFlow<RegistrationState>
    val call: StateFlow<CallState>

    fun start(account: SipAccount)
    fun stop()

    /**
     * Registers again now if we are not registered (the app came back to the foreground).
     * With [networkChanged] the SIP socket is also rebuilt, for a new Wi-Fi, mobile data or VPN.
     */
    fun refresh(networkChanged: Boolean = false)

    /** Accept the call (send 200 OK). Audio flows only from this moment on. */
    fun answer()

    /** Decline while ringing, or end the call once answered. */
    fun hangUp()
    fun sendDtmf(digits: String)

    /** Back to [CallState.Idle] once the UI has shown the [CallState.Ended] state. */
    fun acknowledgeEnded()
}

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
