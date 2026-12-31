package io.github.isatten.doorbellus.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a missed-call notification is posted, and how big its picture is decoded. */
class MissedCallTest {
    private val ringing = CallRecord(7, startedAt = 100, doorbellName = "Front door")
    private val missed = ringing.copy(result = CallResult.MISSED, endedAt = 30_100)

    @Test fun `a call that stops ringing unanswered`() = assertTrue(justMissed(ringing, missed))

    @Test fun `only once, not on a later update of the same call`() =
        assertFalse(justMissed(missed, missed.copy(photo = "7.jpg")))

    @Test fun `a missed call seen for the first time`() = assertTrue(justMissed(null, missed))

    @Test fun `a missed call after another call`() = assertTrue(
        justMissed(missed.copy(id = 6), missed),
    )

    @Test fun `not while it rings`() = assertFalse(justMissed(null, ringing))

    @Test fun `not one answered on another phone`() = assertFalse(
        justMissed(ringing, missed.copy(result = CallResult.ANSWERED_ELSEWHERE)),
    )

    @Test fun `not one declined here`() =
        assertFalse(justMissed(ringing, missed.copy(result = CallResult.DECLINED)))

    @Test fun `not one answered here`() = assertFalse(
        justMissed(ringing, missed.copy(result = CallResult.ANSWERED, answeredAt = 900)),
    )

    @Test fun `not our own call to the door`() = assertFalse(
        justMissed(ringing.copy(outgoing = true), missed.copy(outgoing = true)),
    )

    @Test fun `a picture already small enough is decoded whole`() {
        assertEquals(1, sampleSize(1280, 1080))
        assertEquals(1, sampleSize(640, 1080))
    }

    @Test fun `a big picture is divided while still at least the target wide`() {
        assertEquals(2, sampleSize(2560, 1080))
        assertEquals(2, sampleSize(3840, 1080))
        assertEquals(4, sampleSize(4320, 1080))
    }
}

/** When the missed-call video starts, and whether it is kept. */
class RingingVideoTest {
    private val ringing = CallRecord(7, startedAt = 100, doorbellName = "Front door")
    private val missed = ringing.copy(result = CallResult.MISSED, endedAt = 30_100)

    private fun video(
        old: CallRecord?,
        next: CallRecord,
        recording: Boolean,
        enabled: Boolean = true,
    ) = ringingVideo(old, next, recording, enabled)

    @Test fun `starts when a call starts ringing`() =
        assertEquals(RingingVideo.START, video(null, ringing, recording = false))

    @Test fun `starts when a call rings after another one`() = assertEquals(
        RingingVideo.START,
        video(missed.copy(id = 6), ringing, recording = false),
    )

    @Test fun `not when the setting is off`() =
        assertEquals(RingingVideo.NONE, video(null, ringing, recording = false, enabled = false))

    @Test fun `not for our own call to the door`() = assertEquals(
        RingingVideo.NONE,
        video(null, ringing.copy(outgoing = true), recording = false),
    )

    @Test fun `not again on a later update of the ringing call`() = assertEquals(
        RingingVideo.NONE,
        video(ringing, ringing.copy(photo = "7.jpg"), recording = true),
    )

    @Test fun `kept when the call is missed`() =
        assertEquals(RingingVideo.KEEP, video(ringing, missed, recording = true))

    @Test fun `dropped when answered here`() = assertEquals(
        RingingVideo.DROP,
        video(
            ringing,
            ringing.copy(result = CallResult.ANSWERED, answeredAt = 5_000),
            recording = true,
        ),
    )

    @Test fun `dropped when answered on another phone`() = assertEquals(
        RingingVideo.DROP,
        video(
            ringing,
            ringing.copy(result = CallResult.ANSWERED_ELSEWHERE, endedAt = 9_000),
            recording = true,
        ),
    )

    @Test fun `dropped when declined`() = assertEquals(
        RingingVideo.DROP,
        video(
            ringing,
            ringing.copy(result = CallResult.DECLINED, endedAt = 3_000),
            recording = true,
        ),
    )

    @Test fun `nothing when nothing records it`() =
        assertEquals(RingingVideo.NONE, video(ringing, missed, recording = false))
}
