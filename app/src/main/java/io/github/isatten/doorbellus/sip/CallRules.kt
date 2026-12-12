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

/** `"Doorbell" <sip:9001@host>` -> `9001`: who calls, to find the doorbell (#17); blank if none. */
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
 * came in during the pause, the pending digits are dropped (#13).
 */
internal fun <T : Any> shouldSendPendingDtmf(startedOn: T, current: T?, state: CallState): Boolean =
    current === startedOn && state is CallState.Active

/**
 * Why a call ended. A call that never got past ringing was missed, unless the user
 * declined it here ([declined]) or the PBX says it was answered elsewhere (another phone
 * of the ring group).
 */
internal fun endReason(
    wasRinging: Boolean,
    lastReason: String,
    declined: Boolean = false,
): EndReason {
    val elsewhere = lastReason.contains("elsewhere", ignoreCase = true)
    return when {
        wasRinging && declined -> EndReason.DECLINED
        wasRinging && elsewhere -> EndReason.ANSWERED_ELSEWHERE
        wasRinging -> EndReason.MISSED
        else -> EndReason.HUNG_UP
    }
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
 * the call's media (a re-INVITE with REINIT_MEDIA after a network change, #90) and the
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
