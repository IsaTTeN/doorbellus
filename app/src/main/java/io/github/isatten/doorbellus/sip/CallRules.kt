package io.github.isatten.doorbellus.sip

import kotlinx.coroutines.flow.MutableStateFlow

/*
 * Pure decisions of the SIP engine, kept apart from PJSIP so they can be unit tested
 * on the JVM. PjsipEngine calls these; none of them touches native code.
 */

/** Pause between the comma-separated groups of the door code. */
internal const val DTMF_PAUSE_MS = 500L

/**
 * How long the PBX keeps our registration. The background service renews it every
 * 10 minutes (KEEP_ALIVE_INTERVAL_MS), also in Doze: three missed renewals before it expires.
 */
internal const val REGISTRATION_EXPIRES_SEC = 30 * 60

/** `"Doorbell" <sip:9001@host>` -> `9001`: who calls, to find the doorbell; blank if none. */
internal fun sipUser(uri: String): String =
    Regex("sips?:([^@>;:]+)@").find(uri)?.groupValues?.get(1)?.trim().orEmpty()

/** `"Doorbell" <sip:9001@host>` -> `Doorbell`; falls back to the user part. */
internal fun displayName(uri: String): String =
    Regex("^\\s*\"([^\"]+)\"").find(uri)?.groupValues?.get(1)
        ?: Regex("sip:([^@>]+)").find(uri)?.groupValues?.get(1)
        ?: uri

/**
 * Splits the door code at its commas (each comma is a pause): `"1, 2,,3"` -> `[1, 2, 3]`.
 * Group `i` is sent `i * DTMF_PAUSE_MS` after the first one.
 */
internal fun dtmfGroups(digits: String): List<String> =
    digits.split(',').map { it.trim() }.filter { it.isNotEmpty() }

/**
 * Whether a door code group, sent after a pause, may still go out: only to the call
 * where the code was started, while it is answered. If that call ended and another one
 * came in during the pause, the pending digits are dropped.
 */
internal fun <T : Any> shouldSendPendingDtmf(startedOn: T, current: T?, state: CallState): Boolean =
    current === startedOn && state is CallState.Active

/**
 * Whether a CANCEL, the whole SIP message, says the call was answered on another phone:
 * a Reason header (RFC 3326) with SIP cause 200, as Asterisk sends
 * (`Reason: SIP;cause=200;text="Call completed elsewhere"`), or with "elsewhere" in it.
 * A plain hang-up of the caller (`Reason: Q.850;cause=127`, or none) is not.
 */
internal fun answeredElsewhere(cancel: String): Boolean = cancel.lineSequence()
    .map { it.trim() }
    .filter { it.startsWith("Reason:", ignoreCase = true) }
    .flatMap { it.substringAfter(':').split(',').asSequence() }
    .any { value ->
        val params = value.split(';').map { it.replace(" ", "") }
        val sip = params.first().equals("SIP", ignoreCase = true)
        val cause200 = params.any { it.equals("cause=200", ignoreCase = true) }
        (sip && cause200) || value.contains("elsewhere", ignoreCase = true)
    }

/**
 * Why a call ended. A call that never got past ringing was missed, unless the user
 * declined it here ([declined]) or the PBX says it was answered elsewhere (another phone
 * of the ring group): in the CANCEL it sent ([cancelledElsewhere], see [answeredElsewhere])
 * or in the call's last reason.
 */
internal fun endReason(
    wasRinging: Boolean,
    lastReason: String,
    declined: Boolean = false,
    cancelledElsewhere: Boolean = false,
): EndReason {
    val elsewhere = cancelledElsewhere || lastReason.contains("elsewhere", ignoreCase = true)
    return when {
        wasRinging && declined -> EndReason.DECLINED
        wasRinging && elsewhere -> EndReason.ANSWERED_ELSEWHERE
        wasRinging -> EndReason.MISSED
        else -> EndReason.HUNG_UP
    }
}

/** How long our call to a doorbell may go unanswered: a door station answers at once. */
internal const val OUTGOING_TIMEOUT_MS = 30_000L

/**
 * Why our call to a doorbell ended. Once answered it was simply hung up; before that, the
 * user cancelled it ([cancelled]), it went unanswered for [OUTGOING_TIMEOUT_MS] ([timedOut]),
 * or the PBX or the door station refused it with SIP status [code].
 */
internal fun outgoingEndReason(
    answered: Boolean,
    code: Int,
    cancelled: Boolean = false,
    timedOut: Boolean = false,
): EndReason = when {
    answered -> EndReason.HUNG_UP
    cancelled -> EndReason.CANCELLED
    timedOut -> EndReason.NO_ANSWER
    // Busy Here, Busy Everywhere, Decline (a door station may refuse a second call so).
    code == 486 || code == 600 || code == 603 -> EndReason.BUSY
    // Request Timeout, Temporarily Unavailable (rang, nobody took it), Request Terminated.
    code == 408 || code == 480 || code == 487 -> EndReason.NO_ANSWER
    else -> EndReason.UNREACHABLE
}

/** Registration state after a REGISTER answer (PJSIP onRegState). */
internal fun registrationState(regIsActive: Boolean, code: Int, reason: String): RegistrationState =
    when {
        regIsActive -> RegistrationState.Registered
        code / 100 == 2 -> RegistrationState.Unregistered // unregistered OK
        else -> RegistrationState.Failed("$code $reason")
    }

/**
 * Whether a refresh without a network change should register again: only when not
 * registered and no REGISTER is already in flight (PJSIP_EBUSY otherwise).
 */
internal fun needsReRegister(state: RegistrationState): Boolean =
    state !is RegistrationState.Registered && state !is RegistrationState.Registering

/**
 * The video window we draw into ([attached]) no longer belongs to the call: PJSIP renewed
 * the call's media (a re-INVITE with REINIT_MEDIA after a network change) and the
 * call's incoming window is now [incoming], or none yet. That window was destroyed and must
 * never be touched again. A window id may be reused by the new stream, so the caller must
 * also check when the media is torn down, before the new window exists.
 */
internal fun videoWindowGone(attached: Int?, incoming: Int?): Boolean =
    attached != null && attached != incoming

/** Size of the first SIP picture; 16:9 when the renderer does not know it yet. */
internal fun firstVideoSize(width: Int, height: Int): VideoSize =
    if (width > 0 && height > 0) VideoSize(width, height) else VideoSize(16, 9)

/**
 * [CallState.Ended] of call [callId] -> [CallState.Idle], once it was shown. Any other
 * state is left alone, also a new call that arrived (or ended) in between (compare-and-set).
 */
internal fun MutableStateFlow<CallState>.acknowledgeEnded(callId: Long) {
    val ended = value
    if (ended is CallState.Ended && ended.id == callId) compareAndSet(ended, CallState.Idle)
}

/** The registration's failure reason while Android has no network at all (networkLost). */
internal const val NO_NETWORK = "No network"
