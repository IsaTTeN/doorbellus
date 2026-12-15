package io.github.isatten.doorbellus.sip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure rules of a transfer: what is dialled, and what the PBX's answers mean. */
class TransferTest {
    private val pbx = SipAccount(server = "pbx.example", username = "7003", password = "x")

    // ---- the address dialled ------------------------------------------------------

    @Test fun `an extension on the PBX`() = assertEquals(
        "sip:7001@pbx.example",
        transferUri("7001", pbx),
    )

    @Test fun `the port typed in the server field is kept`() = assertEquals(
        "sip:7001@pbx.example:5070",
        transferUri("7001", pbx.copy(port = 5070, portGiven = true)),
    )

    @Test fun `spaces around the number are dropped`() =
        assertEquals("sip:7001@pbx.example", transferUri(" 7001 ", pbx))

    @Test fun `never anything but an extension`() {
        listOf("", "+34600000000", "7001@evil.example", "7001;transport=tcp", "70 01", "sip:7001")
            .forEach { assertNull(it, transferUri(it, pbx)) }
    }

    @Test fun `no line, nothing to dial`() {
        assertNull(transferUri("7001", null))
        assertNull(transferUri("7001", pbx.copy(server = "")))
    }

    // ---- how it ends ------------------------------------------------------------------

    @Test fun `unanswered and hung up are told apart`() {
        assertEquals(TransferFailure.NO_ANSWER, consultationFailure(answered = false))
        assertEquals(TransferFailure.HUNG_UP, consultationFailure(answered = true))
    }

    @Test fun `the PBX joined the calls`() {
        assertEquals(true, transferResult(200, finalNotify = true))
        assertEquals(true, transferResult(200, finalNotify = false))
    }

    @Test fun `still going on`() {
        assertNull(transferResult(100, finalNotify = false))
        assertNull(transferResult(180, finalNotify = false))
    }

    @Test fun `refused, or over without success`() {
        assertEquals(false, transferResult(503, finalNotify = true))
        assertEquals(false, transferResult(603, finalNotify = false))
        assertEquals(false, transferResult(100, finalNotify = true))
    }

    @Test fun `a failed transfer no longer holds the door`() {
        assertTrue(Transfer(1, "Mom", "7001", TransferStep.TALKING).inProgress)
        assertFalse(
            Transfer(1, "Mom", "7001", TransferStep.FAILED, TransferFailure.NO_ANSWER).inProgress,
        )
    }
}
