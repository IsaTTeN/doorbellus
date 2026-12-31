package io.github.isatten.doorbellus.history

/**
 * Whether [next] is a doorbell call that has just ended unanswered, going from [old] (the
 * same call's record before, or null): the moment to post its missed-call notification, once.
 * Not a call answered on another phone, nor one declined here, nor our own call to the door.
 */
internal fun justMissed(old: CallRecord?, next: CallRecord): Boolean =
    next.result == CallResult.MISSED &&
        next.endedAt != null &&
        !next.outgoing &&
        (old == null || old.id != next.id || old.endedAt == null)

/**
 * The power of two to divide a picture [width] pixels wide by, so it is still at least
 * [target] wide: BitmapFactory's inSampleSize. A big picture in a notification needs no more
 * than the screen's width, and the door station's main stream snapshot can be 1080p or more.
 */
internal fun sampleSize(width: Int, target: Int): Int {
    var sample = 1
    while (width / (sample * 2) >= target) sample *= 2
    return sample
}

/** What the missed-call video (#175) does as a call changes. */
internal enum class RingingVideo { START, KEEP, DROP, NONE }

/**
 * What to do with the missed-call video when call [next] changes, from [old] (the record
 * before, or null), [recording] whether that video records [next] now, [enabled] the setting.
 * It starts when a doorbell call starts ringing here, and stops at the call's first answer or
 * end: kept only if missed (see [justMissed]), else dropped (answered here or on another
 * phone, declined: the phone that answered has the call).
 */
internal fun ringingVideo(
    old: CallRecord?,
    next: CallRecord,
    recording: Boolean,
    enabled: Boolean,
): RingingVideo {
    val ringing = next.answeredAt == null && next.endedAt == null
    return when {
        recording && !ringing -> if (justMissed(old, next)) RingingVideo.KEEP else RingingVideo.DROP
        recording -> RingingVideo.NONE
        enabled && ringing && !next.outgoing && old?.id != next.id -> RingingVideo.START
        else -> RingingVideo.NONE
    }
}
