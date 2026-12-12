package io.github.isatten.doorbellus.background

import android.content.Context
import android.net.Uri
import android.telecom.DisconnectCause
import android.util.Log
import androidx.core.telecom.CallAttributesCompat
import androidx.core.telecom.CallControlResult
import androidx.core.telecom.CallControlScope
import androidx.core.telecom.CallsManager
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.SipEngine
import io.github.isatten.doorbellus.sip.callId
import io.github.isatten.doorbellus.sip.caller
import io.github.isatten.doorbellus.sip.AudioOutput
import io.github.isatten.doorbellus.sip.RouteStep
import io.github.isatten.doorbellus.sip.endpointOutputOf
import io.github.isatten.doorbellus.sip.followRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch

/**
 * Tells Android about each doorbell call (Telecom, self-managed, through core-telecom), as
 * Linphone does with its ConnectionService. Android then knows a call is going on: a phone
 * call arriving at the same time, Bluetooth headsets and watches (answer / hang up) and the
 * phoneCall foreground service type all work with it.
 *
 * The engine stays the only source of truth: this mirrors its call state into Telecom, and
 * turns Telecom's requests (answer, hang up) into engine calls. Our own notification and call
 * screen are unchanged. If Telecom is not available, calls simply work without it.
 */
internal class TelecomCalls(
    context: Context,
    private val engine: SipEngine,
    /** The name shown for a call, from its PBX name and SIP user (the calling doorbell's, #17). */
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
            is CallState.Active -> live.from
            else -> return
        }
        val attributes = CallAttributesCompat(
            displayName = displayName(from, live.caller),
            address = Uri.fromParts("sip", from, null),
            direction = CallAttributesCompat.DIRECTION_INCOMING,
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
                // A mute from the system (a headset button, a watch, the system's call UI) is
                // passed on as the system's, apart from our own mute. From the start, so one
                // made while ringing or right on answering is kept before our voice is sent.
                val mute = launch { isMuted.distinctUntilChanged().collect { engine.setSystemMuted(id, it) } }
                launch {
                    var last: CallState = live
                    var audio: Job? = null
                    engine.call
                        .transformWhile { emit(it); it.callId == id && it.isLive }
                        .collect {
                            last = it
                            if (it is CallState.Active && it.id == id && !answeredBySystem) {
                                answeredBySystem = true // tell Telecom only once
                                log("answer", answer(CallAttributesCompat.CALL_TYPE_VIDEO_CALL))
                            }
                            // Once Telecom has it answered: endpoint requests before that may be refused.
                            if (it is CallState.Active && it.id == id && audio == null) audio = followAudio(id)
                        }
                    audio?.cancel()
                    mute.cancel()
                    // How it ended, if we saw its end (a newer call may have replaced it).
                    val cause = if (last.callId == id) telecomDisconnectCause(last) else DisconnectCause.LOCAL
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
     * The call screen's loudspeaker button (#91), told to Telecom too, so the system's call
     * UI, watches and cars show the same output; and the other way round: an output picked in
     * the system's call UI, or headphones Telecom moved the audio to, move our button instead
     * of being reverted ([followRoute]). Our button wins only when it is what changed (or on
     * the call's first check, when Telecom may still be on its own default); a request that
     * fails waits for the next change, so this never loops.
     */
    private fun CallControlScope.followAudio(id: Long): Job = launch {
        var lastSpeaker: Boolean? = null
        var lastCurrent: AudioOutput? = null
        combine(
            engine.callAudio.filter { it.callId == id }.map { it.speaker }.distinctUntilChanged(),
            availableEndpoints,
            currentCallEndpoint,
        ) { speaker, endpoints, current -> Triple(speaker, endpoints, current) }
            .collect { (speaker, endpoints, current) ->
                val output = endpointOutputOf(current.type)
                val speakerChanged = speaker != lastSpeaker
                val currentChanged = output != lastCurrent
                lastSpeaker = speaker
                lastCurrent = output
                val outputs = endpoints.mapNotNull { endpointOutputOf(it.type) }
                when (val step = followRoute(speaker, speakerChanged, currentChanged, outputs, output)) {
                    RouteStep.None -> Unit
                    is RouteStep.Follow -> engine.setSystemOutput(id, step.output)
                    is RouteStep.Request -> endpoints.firstOrNull { endpointOutputOf(it.type) == step.output }
                        ?.let { log("endpoint change to ${it.name}", requestEndpointChange(it)) }
                }
            }
    }

    private fun log(what: String, result: CallControlResult) {
        if (result is CallControlResult.Error) Log.w(TAG, "Telecom: $what failed (${result.errorCode})")
    }

    private companion object {
        const val TAG = "DoorBellus"
    }
}

/** Ringing or answered. */
private val CallState.isLive: Boolean get() = this is CallState.Incoming || this is CallState.Active
