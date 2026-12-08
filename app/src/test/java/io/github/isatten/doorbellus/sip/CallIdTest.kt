package io.github.isatten.doorbellus.sip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallIdTest {
    @Test fun `every call state but idle names its call`() {
        assertEquals(3L, CallState.Incoming("Door", 3).callId)
        assertEquals(3L, CallState.Active("Door", 3).callId)
        assertEquals(3L, CallState.Ended(EndReason.MISSED, 3).callId)
        assertNull(CallState.Idle.callId)
    }

    @Test fun `the same door ringing twice is two different states`() =
        assertNotEquals(CallState.Incoming("Door", 1), CallState.Incoming("Door", 2))

    @Test fun `the same end of two calls is two different states`() =
        assertNotEquals(CallState.Ended(EndReason.MISSED, 1), CallState.Ended(EndReason.MISSED, 2))
}
