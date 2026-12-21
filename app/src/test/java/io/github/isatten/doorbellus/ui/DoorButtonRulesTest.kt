package io.github.isatten.doorbellus.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** When "Open door" may send the door code. */
class DoorButtonRulesTest {
    private fun phase(
        hasCode: Boolean = true,
        sinceAnswer: Long = 10_000,
        sinceSent: Long? = null,
    ) = doorButtonPhase(hasCode, sinceAnswer, sinceSent)

    @Test fun `ready some time after answering`() = assertEquals(DoorButtonPhase.READY, phase())

    @Test fun `no door code means disabled`() =
        assertEquals(DoorButtonPhase.NO_CODE, phase(hasCode = false))

    @Test fun `no door code wins over everything`() = assertEquals(
        DoorButtonPhase.NO_CODE,
        phase(hasCode = false, sinceAnswer = 0, sinceSent = 0),
    )

    @Test fun `touches are ignored right after answering`() {
        assertEquals(DoorButtonPhase.ANSWER_GUARD, phase(sinceAnswer = 0))
        assertEquals(DoorButtonPhase.ANSWER_GUARD, phase(sinceAnswer = DOOR_ANSWER_GUARD_MS - 1))
    }

    @Test fun `ready once the answer guard is over`() =
        assertEquals(DoorButtonPhase.READY, phase(sinceAnswer = DOOR_ANSWER_GUARD_MS))

    @Test fun `rests after sending the code`() {
        assertEquals(DoorButtonPhase.SENT, phase(sinceSent = 0))
        assertEquals(DoorButtonPhase.SENT, phase(sinceSent = DOOR_SENT_REST_MS - 1))
    }

    @Test fun `ready again after resting`() =
        assertEquals(DoorButtonPhase.READY, phase(sinceSent = DOOR_SENT_REST_MS))

    @Test fun `the hold is long enough to be deliberate`() = assertTrue(DOOR_HOLD_MS >= 1_500)

    @Test fun `the answer guard covers a double tap`() = assertTrue(DOOR_ANSWER_GUARD_MS >= 500)

    @Test fun `guarding and resting say when they end`() {
        assertEquals(400L, doorButtonWaitMs(DoorButtonPhase.ANSWER_GUARD, 600, null))
        assertEquals(3_000L, doorButtonWaitMs(DoorButtonPhase.SENT, 600, 1_000))
    }

    @Test fun `ready or without a code, nothing changes by itself`() {
        assertEquals(null, doorButtonWaitMs(DoorButtonPhase.READY, 5_000, null))
        assertEquals(null, doorButtonWaitMs(DoorButtonPhase.NO_CODE, 0, null))
    }
}
