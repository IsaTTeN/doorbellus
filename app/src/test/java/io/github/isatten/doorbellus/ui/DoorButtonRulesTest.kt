package io.github.isatten.doorbellus.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** When "Open door" may send the door code (#32). */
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
}
