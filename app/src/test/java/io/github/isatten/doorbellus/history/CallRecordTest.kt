package io.github.isatten.doorbellus.history

import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.EndReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** How a call becomes a history record (#25). */
class CallRecordTest {
    private val front = Doorbell(id = "f", name = "Front door", sipCaller = "9010")
    private val doorbells = listOf(front)

    private fun run(vararg steps: Pair<CallState, Long>): CallRecord? =
        steps.fold<Pair<CallState, Long>, CallRecord?>(null) { r, (s, t) -> followCall(r, s, t, doorbells) ?: r }

    @Test fun `a call answered here`() = assertEquals(
        CallRecord(7, startedAt = 100, doorbellId = "f", doorbellName = "Front door",
            result = CallResult.ANSWERED, answeredAt = 900, endedAt = 5_000),
        run(
            CallState.Incoming("Door", 7, "9010") to 100,
            CallState.Active("Door", 7, "9010") to 900,
            CallState.Ended(EndReason.HUNG_UP, 7) to 5_000,
        ),
    )

    @Test fun `a call nobody answered is missed`() =
        assertEquals(CallResult.MISSED, run(CallState.Incoming("Door", 7, "9010") to 1, CallState.Ended(EndReason.MISSED, 7) to 9)?.result)

    @Test fun `declined and answered elsewhere are told apart`() {
        assertEquals(CallResult.DECLINED, run(CallState.Incoming("D", 7, "9010") to 1, CallState.Ended(EndReason.DECLINED, 7) to 2)?.result)
        assertEquals(CallResult.ANSWERED_ELSEWHERE, run(CallState.Incoming("D", 7, "9010") to 1, CallState.Ended(EndReason.ANSWERED_ELSEWHERE, 7) to 2)?.result)
    }

    @Test fun `an unknown caller keeps the PBX's name and no doorbell`() {
        val r = run(CallState.Incoming("Somebody", 7, "9099") to 1)
        assertEquals("" to "Somebody", r?.doorbellId to r?.doorbellName)
        assertEquals(CallResult.ONGOING, r?.result)
    }

    @Test fun `repeated states change nothing`() {
        val ringing = run(CallState.Incoming("D", 7, "9010") to 1)
        assertEquals(ringing, followCall(ringing, CallState.Incoming("D", 7, "9010"), 50, doorbells))
        val ended = run(CallState.Incoming("D", 7, "9010") to 1, CallState.Ended(EndReason.MISSED, 7) to 9)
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
        assertEquals(listOf(today, recent, old), kept(listOf(old, today, recent), now, KEEP_FOREVER))
    }

    @Test fun `durations read as minutes and seconds`() {
        assertEquals("0:00", formatDuration(400))
        assertEquals("1:05", formatDuration(65_900))
        assertEquals("12:00", formatDuration(720_000))
    }
}
