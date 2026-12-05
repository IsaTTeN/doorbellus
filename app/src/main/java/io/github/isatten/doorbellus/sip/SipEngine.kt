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

    /** Accept the call (stop early media, send 200 OK). */
    fun answer()
    fun hangUp()
    fun sendDtmf(digits: String)

    /**
     * Where to draw the remote video. Called with a surface as soon as the call
     * screen exists, before answering, so early media can be shown.
     */
    fun setRemoteVideoSurface(surface: android.view.Surface?)
}

data class SipAccount(
    val server: String,
    val port: Int = 5060,
    val username: String,
    val password: String,
    val transport: Transport = Transport.UDP,
)

enum class Transport { UDP, TCP, TLS }

sealed interface RegistrationState {
    data object Unregistered : RegistrationState
    data object Registering : RegistrationState
    data object Registered : RegistrationState
    data class Failed(val reason: String) : RegistrationState
}

sealed interface CallState {
    data object Idle : CallState
    /** Ringing; [hasEarlyVideo] becomes true once the doorbell's video arrives. */
    data class Incoming(val from: String, val hasEarlyVideo: Boolean) : CallState
    data class Active(val from: String) : CallState
    data class Ended(val reason: String) : CallState
}
