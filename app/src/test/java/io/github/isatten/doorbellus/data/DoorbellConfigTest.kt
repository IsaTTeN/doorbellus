package io.github.isatten.doorbellus.data

import io.github.isatten.doorbellus.sip.SipAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure parts of [DoorbellConfig]: no Android classes needed. */
class DoorbellConfigTest {
    private val sip =
        DoorbellConfig(sipServer = "pbx.example", sipUser = "9002", sipPassword = "secret")

    // ---- SIP line switch ----------------------------------------------

    @Test fun `switched off line means no account`() =
        assertNull(sip.copy(sipEnabled = false).sipAccount())

    @Test fun `switching the line back on gives the same account`() = assertEquals(
        sip.sipAccount(),
        sip.copy(sipEnabled = false).copy(sipEnabled = true).sipAccount(),
    )

    @Test fun `switched off line keeps its settings`() {
        val off = sip.copy(sipEnabled = false)
        assertEquals(sip.sipServer, off.sipServer)
        assertEquals(sip.sipUser, off.sipUser)
        assertEquals(sip.sipPassword, off.sipPassword)
    }

    // ---- defaults ------------------------------------------------------------

    @Test fun `new config is empty`() {
        val c = DoorbellConfig()
        assertEquals(emptyList<Doorbell>(), c.doorbells)
        assertEquals(Doorbell(), c.doorbell)
        assertTrue(c.sipEnabled)
        assertEquals("", c.sipServer)
        assertEquals("", c.sipUser)
        assertEquals("", c.sipPassword)
        assertFalse(c.doorbell.isCameraComplete)
        assertNull(c.sipAccount())
    }

    // ---- isCameraComplete ----------------------------------------------------

    @Test fun `camera needs host and user`() =
        assertTrue(Doorbell(host = "192.0.2.10", username = "admin").isCameraComplete)

    @Test fun `camera password may be empty`() = assertTrue(
        Doorbell(host = "192.0.2.10", username = "admin", password = "").isCameraComplete,
    )

    @Test fun `camera without host is incomplete`() =
        assertFalse(Doorbell(username = "admin", password = "x").isCameraComplete)

    @Test fun `camera without user is incomplete`() =
        assertFalse(Doorbell(host = "192.0.2.10", password = "x").isCameraComplete)

    @Test fun `blank host counts as missing`() =
        assertFalse(Doorbell(host = "   ", username = "admin").isCameraComplete)

    @Test fun `blank user counts as missing`() =
        assertFalse(Doorbell(host = "192.0.2.10", username = "\t ").isCameraComplete)

    @Test fun `camera does not depend on sip settings`() = assertFalse(
        sip.doorbell.isCameraComplete,
    )

    // ---- sipAccount ----------------------------------------------------------

    @Test fun `server without port uses 5060`() = assertEquals(
        SipAccount(server = "pbx.example", port = 5060, username = "9002", password = "secret"),
        sip.sipAccount(),
    )

    @Test fun `explicit port is used`() =
        assertEquals(5070, sip.copy(sipServer = "pbx.example:5070").sipAccount()!!.port)

    @Test fun `an explicit port is marked as given, so no SRV lookup`() {
        assertTrue(sip.copy(sipServer = "pbx.example:5060").sipAccount()!!.portGiven)
        assertFalse(sip.sipAccount()!!.portGiven)
    }

    @Test fun `server is the part before the port`() =
        assertEquals("192.0.2.1", sip.copy(sipServer = "192.0.2.1:5080").sipAccount()!!.server)

    @Test fun `non numeric port means no account`() =
        assertNull(sip.copy(sipServer = "pbx.example:sip").sipAccount())

    @Test fun `port without host means no account`() =
        assertNull(sip.copy(sipServer = ":5070").sipAccount())

    @Test fun `port 0 means no account`() = assertNull(
        sip.copy(sipServer = "pbx.example:0").sipAccount(),
    )

    @Test fun `port above 65535 means no account`() =
        assertNull(sip.copy(sipServer = "pbx.example:65536").sipAccount())

    @Test fun `negative port means no account`() =
        assertNull(sip.copy(sipServer = "pbx.example:-5").sipAccount())

    @Test fun `lowest and highest ports are valid`() {
        assertEquals(1, sip.copy(sipServer = "pbx.example:1").sipAccount()!!.port)
        assertEquals(65535, sip.copy(sipServer = "pbx.example:65535").sipAccount()!!.port)
    }

    @Test fun `spaces around host and port are ignored`() {
        val acc = sip.copy(sipServer = " pbx.example : 5070 ").sipAccount()!!
        assertEquals("pbx.example", acc.server)
        assertEquals(5070, acc.port)
    }

    @Test fun `space inside the host means no account`() =
        assertNull(sip.copy(sipServer = "pbx example").sipAccount())

    @Test fun `ipv6 in brackets with port`() {
        val acc = sip.copy(sipServer = "[2001:db8::1]:5070").sipAccount()!!
        assertEquals("[2001:db8::1]", acc.server)
        assertEquals(5070, acc.port)
    }

    @Test fun `ipv6 in brackets without port uses 5060`() {
        val acc = sip.copy(sipServer = "[2001:db8::1]").sipAccount()!!
        assertEquals("[2001:db8::1]", acc.server)
        assertEquals(5060, acc.port)
    }

    @Test fun `bare ipv6 gets brackets and port 5060`() {
        val acc = sip.copy(sipServer = "2001:db8::1").sipAccount()!!
        assertEquals("[2001:db8::1]", acc.server)
        assertEquals(5060, acc.port)
    }

    @Test fun `unclosed bracket means no account`() =
        assertNull(sip.copy(sipServer = "[2001:db8::1:5070").sipAccount())

    @Test fun `empty brackets mean no account`() =
        assertNull(sip.copy(sipServer = "[]:5070").sipAccount())

    @Test fun `text after the bracket that is not a port means no account`() =
        assertNull(sip.copy(sipServer = "[2001:db8::1]5070").sipAccount())

    @Test fun `invalid server is flagged for the settings screen`() {
        assertTrue(sip.copy(sipServer = ":5070").isSipServerInvalid)
        assertFalse(sip.copy(sipServer = "pbx.example:5070").isSipServerInvalid)
        // Empty is "not configured", not an error.
        assertFalse(sip.copy(sipServer = "").isSipServerInvalid)
    }

    @Test fun `empty port falls back to 5060`() {
        val acc = sip.copy(sipServer = "pbx.example:").sipAccount()!!
        assertEquals("pbx.example", acc.server)
        assertEquals(5060, acc.port)
    }

    @Test fun `server is trimmed`() {
        val acc = sip.copy(sipServer = "  pbx.example:5070  ").sipAccount()!!
        assertEquals("pbx.example", acc.server)
        assertEquals(5070, acc.port)
    }

    @Test fun `user is trimmed`() =
        assertEquals("9002", sip.copy(sipUser = " 9002 ").sipAccount()!!.username)

    @Test fun `password is kept exactly, spaces included`() =
        assertEquals(" p@ss :w0rd ", sip.copy(sipPassword = " p@ss :w0rd ").sipAccount()!!.password)

    @Test fun `password may be empty`() =
        assertEquals("", sip.copy(sipPassword = "").sipAccount()!!.password)

    @Test fun `no server means no account`() = assertNull(sip.copy(sipServer = "").sipAccount())

    @Test fun `blank server means no account`() = assertNull(
        sip.copy(sipServer = "  ").sipAccount(),
    )

    @Test fun `no user means no account`() = assertNull(sip.copy(sipUser = "").sipAccount())

    @Test fun `blank user means no account`() = assertNull(sip.copy(sipUser = " ").sipAccount())

    @Test fun `sip account does not depend on camera settings`() = assertEquals(
        sip.sipAccount(),
        sip.withDoorbell(
            Doorbell(host = "192.0.2.10", username = "admin", password = "x"),
        ).sipAccount(),
    )
}
