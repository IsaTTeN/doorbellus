package io.github.isatten.doorbellus.history

import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.EndReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** How a call becomes a history record. */
class CallRecordTest {
    private val front = Doorbell(id = "f", name = "Front door", sipCaller = "9010")
    private val doorbells = listOf(front)

    private fun run(vararg steps: Pair<CallState, Long>): CallRecord? =
        steps.fold<Pair<CallState, Long>, CallRecord?>(null) { r, (s, t) ->
            followCall(r, s, t, doorbells)
                ?: r
        }

    @Test fun `a call answered here`() = assertEquals(
        CallRecord(
            7,
            startedAt = 100,
            doorbellId = "f",
            doorbellName = "Front door",
            result = CallResult.ANSWERED,
            answeredAt = 900,
            endedAt = 5_000,
        ),
        run(
            CallState.Incoming("Door", 7, "9010") to 100,
            CallState.Active("Door", 7, "9010") to 900,
            CallState.Ended(EndReason.HUNG_UP, 7) to 5_000,
        ),
    )

    @Test fun `a transferred call is answered, with the extension's name`() = assertEquals(
        CallRecord(
            7,
            startedAt = 100,
            doorbellId = "f",
            doorbellName = "Front door",
            result = CallResult.ANSWERED,
            answeredAt = 900,
            endedAt = 5_000,
            transferredTo = "Mom",
        ),
        run(
            CallState.Incoming("Door", 7, "9010") to 100,
            CallState.Active("Door", 7, "9010") to 900,
            CallState.Ended(EndReason.TRANSFERRED, 7, "Mom") to 5_000,
        ),
    )

    @Test fun `our call to the doorbell that it answered`() = assertEquals(
        CallRecord(
            7,
            startedAt = 100,
            doorbellId = "f",
            doorbellName = "Front door",
            result = CallResult.ANSWERED,
            answeredAt = 900,
            endedAt = 5_000,
            outgoing = true,
        ),
        run(
            CallState.Outgoing("Front door", 7, "9010") to 100,
            CallState.Active("Door", 7, "9010") to 900,
            CallState.Ended(EndReason.HUNG_UP, 7) to 5_000,
        ),
    )

    @Test fun `our call to the doorbell that never got through is not connected`() {
        listOf(EndReason.CANCELLED, EndReason.BUSY, EndReason.NO_ANSWER, EndReason.UNREACHABLE)
            .forEach {
                val record = run(
                    CallState.Outgoing("Front door", 7, "9010") to 1,
                    CallState.Ended(it, 7) to 9,
                )
                assertEquals("$it", CallResult.NOT_CONNECTED, record?.result)
                assertEquals("$it", null, record?.talkMs)
            }
    }

    @Test fun `a call that just ended was not transferred`() = assertNull(
        run(
            CallState.Incoming("Door", 7, "9010") to 100,
            CallState.Active("Door", 7, "9010") to 900,
            CallState.Ended(EndReason.HUNG_UP, 7, "Mom") to 5_000,
        )?.transferredTo,
    )

    @Test fun `a call nobody answered is missed`() = assertEquals(
        CallResult.MISSED,
        run(
            CallState.Incoming("Door", 7, "9010") to 1,
            CallState.Ended(EndReason.MISSED, 7) to 9,
        )?.result,
    )

    @Test fun `declined and answered elsewhere are told apart`() {
        assertEquals(
            CallResult.DECLINED,
            run(
                CallState.Incoming("D", 7, "9010") to 1,
                CallState.Ended(EndReason.DECLINED, 7) to 2,
            )?.result,
        )
        assertEquals(
            CallResult.ANSWERED_ELSEWHERE,
            run(
                CallState.Incoming("D", 7, "9010") to 1,
                CallState.Ended(EndReason.ANSWERED_ELSEWHERE, 7) to 2,
            )?.result,
        )
    }

    @Test fun `an unknown caller keeps the PBX's name and no doorbell`() {
        val r = run(CallState.Incoming("Somebody", 7, "9099") to 1)
        assertEquals("" to "Somebody", r?.doorbellId to r?.doorbellName)
        assertEquals(CallResult.ONGOING, r?.result)
    }

    @Test fun `repeated states change nothing`() {
        val ringing = run(CallState.Incoming("D", 7, "9010") to 1)
        assertEquals(
            ringing,
            followCall(ringing, CallState.Incoming("D", 7, "9010"), 50, doorbells),
        )
        val ended = run(
            CallState.Incoming("D", 7, "9010") to 1,
            CallState.Ended(EndReason.MISSED, 7) to 9,
        )
        assertEquals(ended, followCall(ended, CallState.Ended(EndReason.MISSED, 7), 99, doorbells))
    }

    @Test fun `another call's states do not touch this record`() {
        val r = run(CallState.Incoming("D", 7, "9010") to 1)
        assertNull(followCall(r, CallState.Active("D", 8, "9010"), 5, doorbells))
        assertNull(followCall(r, CallState.Ended(EndReason.MISSED, 8), 5, doorbells))
        assertNull(followCall(r, CallState.Idle, 5, doorbells))
        assertEquals(8L, followCall(r, CallState.Incoming("D", 8, "9010"), 5, doorbells)?.id)
    }

    @Test fun `talk and total times`() {
        val r = CallRecord(1, startedAt = 1_000, answeredAt = 4_000, endedAt = 65_000)
        assertEquals(61_000L, r.talkMs)
        assertEquals(64_000L, r.totalMs)
        assertNull(CallRecord(1, startedAt = 1_000, endedAt = 9_000).talkMs)
    }

    @Test fun `old calls go, newest first`() {
        val day = 24 * 60 * 60 * 1000L
        val now = 100 * day
        val old = CallRecord(1, startedAt = now - 31 * day)
        val recent = CallRecord(2, startedAt = now - 29 * day)
        val today = CallRecord(3, startedAt = now - 1)
        assertEquals(listOf(today, recent), kept(listOf(old, today, recent), now, 30))
        assertEquals(
            listOf(today, recent, old),
            kept(listOf(old, today, recent), now, KEEP_FOREVER),
        )
    }

    @Test fun `a kept call stays however old`() {
        val now = 100 * day
        val oldKept = CallRecord(1, startedAt = 0, pinned = true)
        val old = CallRecord(2, startedAt = 1)
        assertEquals(listOf(oldKept), kept(listOf(old, oldKept), now, 7))
    }

    @Test fun `durations read as minutes and seconds`() {
        assertEquals("0:00", formatDuration(400))
        assertEquals("1:05", formatDuration(65_900))
        assertEquals("12:00", formatDuration(720_000))
    }

    private val day = 24 * 60 * 60 * 1000L
    private fun rec(id: Long, startedAt: Long, bytes: Long? = 100, recording: String? = "$id.m4a") =
        CallRecord(id, startedAt, recording = recording, recordingBytes = bytes)

    @Test fun `no limits drop no recording`() = assertEquals(
        emptySet<Long>(),
        recordingsToDrop(
            listOf(rec(1, 0), rec(2, day)),
            now = 100 * day,
            days = KEEP_FOREVER,
            maxBytes = 0,
        ),
    )

    @Test fun `recordings older than the kept days go`() = assertEquals(
        setOf(1L),
        recordingsToDrop(
            listOf(rec(1, 0), rec(2, 90 * day)),
            now = 100 * day,
            days = 30,
            maxBytes = 0,
        ),
    )

    @Test fun `over the space limit the oldest go first`() {
        val records = listOf(rec(1, 1), rec(2, 2), rec(3, 3), rec(4, 4))
        assertEquals(
            setOf(1L, 2L),
            recordingsToDrop(records, now = 5, days = KEEP_FOREVER, maxBytes = 250),
        )
    }

    @Test fun `the newest recording stays even alone over the limit`() = assertEquals(
        setOf(1L),
        recordingsToDrop(
            listOf(rec(1, 1, 50), rec(2, 2, 900)),
            now = 3,
            days = KEEP_FOREVER,
            maxBytes = 100,
        ),
    )

    @Test fun `a kept call's recording never goes, however old`() = assertEquals(
        emptySet<Long>(),
        recordingsToDrop(
            listOf(
                rec(1, 0).copy(pinned = true),
                rec(
                    2,
                    90 * day,
                ),
            ),
            now = 100 * day,
            days = 30,
            maxBytes = 0,
        ),
    )

    /** Else a few kept videos could fill the space and push every other recording out. */
    @Test fun `kept recordings don't count towards the space limit`() {
        val records = listOf(rec(1, 1, 900).copy(pinned = true), rec(2, 2), rec(3, 3))
        assertEquals(
            emptySet<Long>(),
            recordingsToDrop(records, now = 4, days = KEEP_FOREVER, maxBytes = 250),
        )
        assertEquals(
            setOf(2L),
            recordingsToDrop(records + rec(4, 4), now = 5, days = KEEP_FOREVER, maxBytes = 250),
        )
    }

    @Test fun `calls without a recording are not counted`() = assertEquals(
        emptySet<Long>(),
        recordingsToDrop(
            listOf(rec(1, 1, null, null), rec(2, 2)),
            now = 3,
            days = 1,
            maxBytes = 100,
        ),
    )

    @Test fun `a recording's file name has its time and doorbell`() {
        val utc = java.time.ZoneOffset.UTC
        // 2027-01-15 18:42:07 UTC
        assertEquals(
            "2027-01-15_18-42-07_Street-gate.mp4",
            recordingFileName(1_800_038_527_000, "Street gate", "mp4", utc),
        )
        assertEquals(
            "2027-01-15_18-42-07_Puerta-ñ-2.m4a",
            recordingFileName(1_800_038_527_000, " Puerta / ñ: 2 ", "m4a", utc),
        )
        assertEquals(
            "2027-01-15_18-42-07.m4a",
            recordingFileName(1_800_038_527_000, "  ", "m4a", utc),
        )
    }
}
