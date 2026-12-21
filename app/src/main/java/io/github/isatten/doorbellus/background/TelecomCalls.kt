package io.github.isatten.doorbellus.background

import android.content.Context
import android.net.Uri
import android.telecom.DisconnectCause
import androidx.core.telecom.CallAttributesCompat
import androidx.core.telecom.CallControlResult
import androidx.core.telecom.CallControlScope
import androidx.core.telecom.CallEndpointCompat
import androidx.core.telecom.CallsManager
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.log.Log
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.SipEngine
import io.github.isatten.doorbellus.sip.callId
import io.github.isatten.doorbellus.sip.caller
import io.github.isatten.doorbellus.sip.confirmedAudio
import io.github.isatten.doorbellus.sip.endpointOutputOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch

/**
 * Tells Android about each doorbell call (Telecom, self-managed, through core-telecom), as
 * Linphone does with its ConnectionService. Android then knows a call is going on: a phone
 * call arriving at the same time, Bluetooth headsets and watches (answer / hang up) and the
 * phoneCall foreground service type all work with it.
 *
 * The engine stays the only source of truth: this mirrors its call state into Telecom, and
 * turns Telecom's requests (answer, hang up) into engine calls. The app keeps its own
 * notification and call screen. If Telecom is not available, calls simply work without it.
 */
internal class TelecomCalls(
    context: Context,
    private val engine: SipEngine,
    /** The name shown for a call: the doorbell its SIP user matches, or else its PBX name. */
    private val displayName: suspend (from: String, caller: String) -> String = { from, _ -> from },
) {
    private val manager = CallsManager(context)

    /** Runs until cancelled (the service stops). */
    suspend fun run() {
        try {
            manager.registerAppWithTelecom(CallsManager.CAPABILITY_SUPPORTS_VIDEO_CALLING)
        } catch (e: Exception) {
            Log.w(TAG, "Telecom not available: calls work without it", e)
            return
        }
        // One Telecom call per doorbell call, bound to its id, one at a time (as the engine).
        // A live call is picked up even if already answered: one that arrived while Telecom
        // was still closing the previous one.
        engine.call
            .filter { it.isLive }
            .distinctUntilChangedBy { it.callId }
            .collect { mirror(it) }
    }

    /** Adds the live call to Telecom and follows it until it ends. Returns when it is over. */
    private suspend fun mirror(live: CallState) {
        val id = live.callId ?: return
        val from = when (live) {
            is CallState.Incoming -> live.from
            is CallState.Outgoing -> live.to
            is CallState.Active -> live.from
            else -> return
        }
        // Our call to the doorbell: Telecom shows it dialling until the door station answers.
        val outgoing = live is CallState.Outgoing
        val attributes = CallAttributesCompat(
            displayName = displayName(from, live.caller),
            address = Uri.fromParts("sip", from, null),
            direction = if (outgoing) {
                CallAttributesCompat.DIRECTION_OUTGOING
            } else {
                CallAttributesCompat.DIRECTION_INCOMING
            },
            callType = CallAttributesCompat.CALL_TYPE_VIDEO_CALL,
            callCapabilities = 0, // no hold: a door station call cannot wait
        )
        var answeredBySystem = false
        try {
            manager.addCall(
                attributes,
                onAnswer = {
                    Log.i(TAG, "Telecom: answer (headset, watch, car...)")
                    answeredBySystem = true
                    engine.answer(id)
                },
                onDisconnect = {
                    Log.i(TAG, "Telecom: disconnect (${it.reason})")
                    engine.hangUp(id)
                },
                onSetActive = {},
                // Another call took over (e.g. the user answered a phone call): end ours.
                onSetInactive = {
                    Log.i(TAG, "Telecom: set inactive, hanging up the doorbell")
                    engine.hangUp(id)
                },
            ) {
                Log.i(TAG, "Telecom: call added ($from)")
                // Telecom alone routes this call's audio, and its mute is awaited before our
                // microphone is connected.
                engine.useTelecomAudio(id)
                // A mute from the system (a headset button, a watch, the system's call UI) is
                // passed on as the system's, apart from our own mute. From the start, so one
                // made while ringing or right on answering is kept before our voice is sent.
                val mute = launch {
                    isMuted.distinctUntilChanged().collect {
                        Log.i(TAG, "Telecom: ${if (it) "muted" else "not muted"}")
                        engine.setSystemMuted(id, it)
                    }
                }
                launch {
                    var last: CallState = live
                    var audio: Job? = null
                    engine.call
                        .transformWhile {
                            emit(it)
                            it.callId == id && it.isLive
                        }
                        .collect {
                            last = it
                            if (it is CallState.Active && it.id == id && !answeredBySystem) {
                                answeredBySystem = true // tell Telecom only once
                                if (outgoing) {
                                    log("set active", setActive()) // the door station answered
                                } else {
                                    log("answer", answer(CallAttributesCompat.CALL_TYPE_VIDEO_CALL))
                                }
                            }
                            // Once Telecom has it answered: endpoint requests before that may be refused.
                            if (it is CallState.Active && it.id == id && audio == null) {
                                audio = followAudio(id)
                            }
                        }
                    audio?.cancel()
                    mute.cancel()
                    // How it ended, if we saw its end (a newer call may have replaced it).
                    val cause = if (last.callId == id) {
                        telecomDisconnectCause(last)
                    } else {
                        DisconnectCause.LOCAL
                    }
                    log("disconnect", disconnect(DisconnectCause(cause)))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Telecom: could not add the call, ringing without it", e)
        }
    }

    /**
     * The call's audio output, routed by Telecom alone: the endpoint it confirms is what
     * our loudspeaker button shows (also one picked in the system's call UI, or headphones it
     * moved to), and a press of the button is carried out by asking Telecom ([TelecomRoute]).
     */
    private fun CallControlScope.followAudio(id: Long): Job = launch {
        val route =
            TelecomRoute<CallEndpointCompat>({ endpointOutputOf(it.type) }, { it.identifier })
        combine(
            engine.callAudio.filter { it.callId == id }
                .map { it.speakerRequest }.distinctUntilChanged(),
            availableEndpoints,
            currentCallEndpoint,
        ) { request, endpoints, current -> Triple(request, endpoints, current) }
            .collect { (request, endpoints, current) ->
                val (output, personal) = confirmedAudio(
                    endpointOutputOf(current.type),
                    endpoints.mapNotNull { endpointOutputOf(it.type) },
                )
                engine.setSystemOutput(id, output, personal)
                route.next(request, endpoints, current)
                    ?.let { log("endpoint change to ${it.name}", requestEndpointChange(it)) }
            }
    }

    private fun log(what: String, result: CallControlResult) {
        if (result is CallControlResult.Error) {
            Log.w(TAG, "Telecom: $what failed (${result.errorCode})")
        }
    }
}

/** Ringing, calling the doorbell, or answered. */
private val CallState.isLive: Boolean
    get() = this is CallState.Incoming || this is CallState.Outgoing || this is CallState.Active
