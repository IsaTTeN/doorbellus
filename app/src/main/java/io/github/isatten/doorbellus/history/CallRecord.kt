package io.github.isatten.doorbellus.history

import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.forCaller
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.EndReason

/*
 * The call history (#25): one record per doorbell call, built from the engine's call states
 * by pure functions, so it is unit tested on the JVM. CallHistory stores the records.
 */

/** How a call in the history ended. */
enum class CallResult(
    /** Stored name: never rename one, the stored history keeps it. */
    val key: String,
) {
    /** Still ringing or going on (or the app stopped before it ended). */
    ONGOING("ongoing"),
    ANSWERED("answered"),
    ANSWERED_ELSEWHERE("answered_elsewhere"),
    MISSED("missed"),
    DECLINED("declined"),
    ;

    companion object {
        fun fromKey(key: String?): CallResult = entries.firstOrNull { it.key == key } ?: ONGOING
    }
}

/**
 * One doorbell call.
 *
 * @param id the engine's call id: never reused, also across restarts.
 * @param doorbellId the calling doorbell's id; blank for an unknown caller.
 * @param doorbellName its name at the time (kept if the doorbell is renamed or deleted),
 *   or the PBX's caller name for an unknown caller.
 * @param answeredAt when it was answered here; null if it never was.
 * @param photo the caller's photo, a file name in the history's folder; null if none.
 * @param recording the call's audio recording (#49), an M4A in the history's folder; null if none.
 */
data class CallRecord(
    val id: Long,
    val startedAt: Long,
    val doorbellId: String = "",
    val doorbellName: String = "",
    val result: CallResult = CallResult.ONGOING,
    val answeredAt: Long? = null,
    val endedAt: Long? = null,
    val photo: String? = null,
    val recording: String? = null,
) {
    /** How long it was answered; null if it was not answered here or has not ended. */
    val talkMs: Long? get() = if (answeredAt != null && endedAt != null) endedAt - answeredAt else null

    /** How long it rang, or rang and then went on; null while it has not ended. */
    val totalMs: Long? get() = endedAt?.let { it - startedAt }
}

/**
 * The record of [state]'s call after this state, from [record] (null before the first
 * state of the call). Null when [state] belongs to no call or to another call than [record].
 */
internal fun followCall(record: CallRecord?, state: CallState, now: Long, doorbells: List<Doorbell>): CallRecord? =
    when (state) {
        is CallState.Incoming -> record?.takeIf { it.id == state.id } ?: run {
            val doorbell = doorbells.forCaller(state.caller)
            CallRecord(
                id = state.id,
                startedAt = now,
                doorbellId = doorbell?.id.orEmpty(),
                doorbellName = doorbell?.name?.trim()?.ifEmpty { null } ?: state.from,
            )
        }
        is CallState.Active -> when {
            record == null || record.id != state.id -> null // not seen ringing: not ours to start
            record.answeredAt != null -> record
            else -> record.copy(answeredAt = now)
        }
        is CallState.Ended -> when {
            record == null || record.id != state.id -> null
            record.endedAt != null -> record
            else -> record.copy(endedAt = now, result = callResult(state.reason, answered = record.answeredAt != null))
        }
        CallState.Idle -> null
    }

internal fun callResult(reason: EndReason, answered: Boolean): CallResult = when {
    answered -> CallResult.ANSWERED
    reason == EndReason.ANSWERED_ELSEWHERE -> CallResult.ANSWERED_ELSEWHERE
    reason == EndReason.DECLINED -> CallResult.DECLINED
    else -> CallResult.MISSED
}

/** How long the history keeps a call, in days; [KEEP_FOREVER] never deletes. */
const val DEFAULT_HISTORY_DAYS = 90
const val KEEP_FOREVER = 0
val HISTORY_DAYS_CHOICES = listOf(7, 30, 90, KEEP_FOREVER)

/** The records still kept [now] with [days] of history, newest first. */
internal fun kept(records: List<CallRecord>, now: Long, days: Int): List<CallRecord> {
    val sorted = records.sortedByDescending { it.startedAt }
    if (days <= KEEP_FOREVER) return sorted
    val oldest = now - days * DAY_MS
    return sorted.filter { it.startedAt >= oldest }
}

private const val DAY_MS = 24 * 60 * 60 * 1000L

/** A call's length as m:ss, e.g. 1:05. */
fun formatDuration(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60)
}
