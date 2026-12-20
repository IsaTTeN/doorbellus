package io.github.isatten.doorbellus.ui

/*
 * When the "Open door" button may send the door code. A tap by mistake must never
 * open the front door, so the button has to be held, it ignores touches right after
 * answering (it sits where "Answer" was), and it rests for a while after sending.
 */

/** How long the button has to be held, while the ring around it fills up. */
internal const val DOOR_HOLD_MS = 1_500L

/** Touches ignored after answering: a double tap on "Answer" lands on this button. */
internal const val DOOR_ANSWER_GUARD_MS = 1_000L

/** After sending, "Door opened" shows and the button rests, so the code isn't sent twice. */
internal const val DOOR_SENT_REST_MS = 4_000L

/** How long "Hold to open the door" stays after releasing too early. */
internal const val DOOR_HINT_MS = 3_000L

internal enum class DoorButtonPhase {
    /** No door code in Settings: the button is disabled. */
    NO_CODE,

    /** Just answered: touches are ignored. */
    ANSWER_GUARD,

    /** Holding it for [DOOR_HOLD_MS] sends the code. */
    READY,

    /** The code was just sent: "Door opened" shows, touches are ignored. */
    SENT,
}

/**
 * @param sinceAnswerMs time since the call was answered.
 * @param sinceSentMs time since the code was last sent in this call; null if never.
 */
internal fun doorButtonPhase(
    hasCode: Boolean,
    sinceAnswerMs: Long,
    sinceSentMs: Long?,
): DoorButtonPhase = when {
    !hasCode -> DoorButtonPhase.NO_CODE
    sinceSentMs != null && sinceSentMs < DOOR_SENT_REST_MS -> DoorButtonPhase.SENT
    sinceAnswerMs < DOOR_ANSWER_GUARD_MS -> DoorButtonPhase.ANSWER_GUARD
    else -> DoorButtonPhase.READY
}

/**
 * How long until [phase] changes by itself, from the same times as [doorButtonPhase]; null
 * when only the user changes it.
 */
internal fun doorButtonWaitMs(
    phase: DoorButtonPhase,
    sinceAnswerMs: Long?,
    sinceSentMs: Long?,
): Long? = when (phase) {
    DoorButtonPhase.ANSWER_GUARD -> sinceAnswerMs?.let { DOOR_ANSWER_GUARD_MS - it }
    DoorButtonPhase.SENT -> sinceSentMs?.let { DOOR_SENT_REST_MS - it }
    DoorButtonPhase.NO_CODE, DoorButtonPhase.READY -> null
}
