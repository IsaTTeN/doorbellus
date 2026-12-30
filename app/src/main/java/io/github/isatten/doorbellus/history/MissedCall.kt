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
