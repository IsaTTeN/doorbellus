package io.github.isatten.doorbellus.history

import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.forCaller
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.EndReason

/*
 * The call history: one record per doorbell call, built from the engine's call states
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

    /** Our call to the doorbell never got through: cancelled, busy, unanswered, unreachable. */
    NOT_CONNECTED("not_connected"),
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
 * @param recording the call's recording: a file name in the history's folder (an MP4
 *   with video, or an audio-only M4A), or the `content:` URI of a file in the folder the
 *   user chose; null if none.
 * @param recordingBytes the recording's size; null if unknown (recorded before it was kept).
 * @param recordingVideo whether the recording has the video, or only the voices.
 * @param transferredTo the name of the house extension it was transferred to; null if none.
 * @param outgoing we called the doorbell, rather than it calling us.
 * @param pinned kept by the user: no cleanup deletes it (days, space, Delete all);
 *   only the user, one by one.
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
    val recordingBytes: Long? = null,
    val recordingVideo: Boolean = false,
    val pinned: Boolean = false,
    /** The house extension's name it was passed to; null if it was not transferred. */
    val transferredTo: String? = null,
    /** We called the doorbell ([CallState.Outgoing]); else it called us. */
    val outgoing: Boolean = false,
) {
    /** How long it was answered; null if it was not answered here or has not ended. */
    val talkMs: Long?
        get() = if (answeredAt != null && endedAt != null) endedAt - answeredAt else null

    /** How long it rang, or rang and then went on; null while it has not ended. */
    val totalMs: Long? get() = endedAt?.let { it - startedAt }
}

/**
 * The record of [state]'s call after this state, from [record] (null before the first
 * state of the call). Null when [state] belongs to no call or to another call than [record].
 */
internal fun followCall(
    record: CallRecord?,
    state: CallState,
    now: Long,
    doorbells: List<Doorbell>,
): CallRecord? = when (state) {
    is CallState.Incoming -> record?.takeIf { it.id == state.id } ?: run {
        val doorbell = doorbells.forCaller(state.caller)
        CallRecord(
            id = state.id,
            startedAt = now,
            doorbellId = doorbell?.id.orEmpty(),
            doorbellName = doorbell?.name?.trim()?.ifEmpty { null } ?: state.from,
        )
    }
    is CallState.Outgoing -> record?.takeIf { it.id == state.id } ?: run {
        val doorbell = doorbells.forCaller(state.caller)
        CallRecord(
            id = state.id,
            startedAt = now,
            doorbellId = doorbell?.id.orEmpty(),
            doorbellName = doorbell?.name?.trim()?.ifEmpty { null } ?: state.to,
            outgoing = true,
        )
    }
    is CallState.Active -> when {
        // Not seen ringing or calling: not ours to start.
        record == null || record.id != state.id -> null
        record.answeredAt != null -> record
        else -> record.copy(answeredAt = now)
    }
    is CallState.Ended -> when {
        record == null || record.id != state.id -> null
        record.endedAt != null -> record
        else -> record.copy(
            endedAt = now,
            result = callResult(
                state.reason,
                answered = record.answeredAt != null,
                outgoing = record.outgoing,
            ),
            transferredTo = state.transferredTo.takeIf {
                state.reason == EndReason.TRANSFERRED && it.isNotBlank()
            },
        )
    }
    CallState.Idle -> null
}

internal fun callResult(
    reason: EndReason,
    answered: Boolean,
    outgoing: Boolean = false,
): CallResult = when {
    answered -> CallResult.ANSWERED
    outgoing -> CallResult.NOT_CONNECTED
    reason == EndReason.ANSWERED_ELSEWHERE -> CallResult.ANSWERED_ELSEWHERE
    reason == EndReason.DECLINED -> CallResult.DECLINED
    else -> CallResult.MISSED
}

/** How long the history keeps a call, in days; [KEEP_FOREVER] never deletes. */
const val DEFAULT_HISTORY_DAYS = 90
const val KEEP_FOREVER = 0
val HISTORY_DAYS_CHOICES = listOf(7, 30, 90, KEEP_FOREVER)

/** The records still kept [now] with [days] of history, newest first; pinned ones always. */
internal fun kept(records: List<CallRecord>, now: Long, days: Int): List<CallRecord> {
    val sorted = records.sortedByDescending { it.startedAt }
    if (days <= KEEP_FOREVER) return sorted
    val oldest = now - days * DAY_MS
    return sorted.filter { it.pinned || it.startedAt >= oldest }
}

private const val DAY_MS = 24 * 60 * 60 * 1000L

/** The most of a doorbell's name a recording's file name keeps. */
private const val NAME_IN_FILE_CHARS = 40

/** How long recordings are kept, in days; [KEEP_FOREVER]: as long as their call. */
val RECORDING_DAYS_CHOICES = listOf(7, 30, 90, KEEP_FOREVER)

/** Space the recordings may take, in MB; 0: no limit. */
val RECORDING_SPACE_CHOICES_MB = listOf(500, 1000, 2000, 5000, 0)

/**
 * The calls whose recording goes [now]: those older than [days] ([KEEP_FOREVER]: none), then
 * the oldest ones until the rest take at most [maxBytes] (0 or less: no limit). The newest
 * recording not kept always stays, even alone over the limit. [size] gives a recording's size.
 * Pinned calls' recordings never go, nor count towards [maxBytes]: else a few kept videos
 * could fill the space and push every other recording out.
 */
internal fun recordingsToDrop(
    records: List<CallRecord>,
    now: Long,
    days: Int,
    maxBytes: Long,
    size: (CallRecord) -> Long = { it.recordingBytes ?: 0L },
): Set<Long> {
    val recorded = records.filter { it.recording != null && !it.pinned }
        .sortedByDescending { it.startedAt }
    val drop = mutableSetOf<Long>()
    if (days > KEEP_FOREVER) {
        val oldest = now - days * DAY_MS
        recorded.filter { it.startedAt < oldest }.mapTo(drop) { it.id }
    }
    if (maxBytes > 0) {
        var total = 0L
        recorded.filter { it.id !in drop }.forEachIndexed { i, r ->
            total += size(r)
            if (i > 0 && total > maxBytes) drop += r.id
        }
    }
    return drop
}

/**
 * The name of a recording in the user's folder: its call's local date and time and the
 * doorbell's name, e.g. `2027-01-15_18-42-07_Street-gate.mp4`. The name keeps letters and
 * digits of any language; anything else becomes a dash.
 */
fun recordingFileName(
    startedAt: Long,
    doorbellName: String,
    extension: String,
    zone: java.time.ZoneId,
): String {
    val time = java.time.format.DateTimeFormatter.ofPattern(
        "yyyy-MM-dd_HH-mm-ss",
        java.util.Locale.ROOT,
    )
        .format(java.time.Instant.ofEpochMilli(startedAt).atZone(zone))
    val name = doorbellName.replace(
        Regex("[^\\p{L}\\p{N}]+"),
        "-",
    ).trim('-').take(NAME_IN_FILE_CHARS).trimEnd('-')
    return listOf(time, name).filter { it.isNotEmpty() }.joinToString("_") + ".$extension"
}

/** A call's length as m:ss, e.g. 1:05. */
fun formatDuration(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60)
}
