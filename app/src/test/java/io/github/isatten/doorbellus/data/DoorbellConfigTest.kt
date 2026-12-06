package io.github.isatten.doorbellus.data

import io.github.isatten.doorbellus.sip.SipAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure parts of [DoorbellConfig]: no Android classes needed. */
class DoorbellConfigTest {
    private val sip = DoorbellConfig(sipServer = "pbx.example", sipUser = "9002", sipPassword = "secret")

    // ---- defaults ------------------------------------------------------------

    @Test fun `new config is empty`() {
        val c = DoorbellConfig()
        assertEquals("", c.host)
        assertEquals("", c.username)
        assertEquals("", c.password)
        assertFalse(c.highQuality)
        assertFalse(c.listen)
        assertEquals("", c.sipServer)
        assertEquals("", c.sipUser)
        assertEquals("", c.sipPassword)
        assertEquals("", c.dtmfCode)
        assertFalse(c.isCameraComplete)
        assertNull(c.sipAccount())
    }

    // ---- isCameraComplete ----------------------------------------------------

    @Test fun `camera needs host and user`() =
        assertTrue(DoorbellConfig(host = "192.0.2.10", username = "admin").isCameraComplete)

    @Test fun `camera password may be empty`() =
        assertTrue(DoorbellConfig(host = "192.0.2.10", username = "admin", password = "").isCameraComplete)

    @Test fun `camera without host is incomplete`() =
        assertFalse(DoorbellConfig(username = "admin", password = "x").isCameraComplete)

    @Test fun `camera without user is incomplete`() =
        assertFalse(DoorbellConfig(host = "192.0.2.10", password = "x").isCameraComplete)

    @Test fun `blank host counts as missing`() =
        assertFalse(DoorbellConfig(host = "   ", username = "admin").isCameraComplete)

    @Test fun `blank user counts as missing`() =
        assertFalse(DoorbellConfig(host = "192.0.2.10", username = "\t ").isCameraComplete)

    @Test fun `camera does not depend on sip settings`() =
        assertFalse(sip.isCameraComplete)

    // ---- sipAccount ----------------------------------------------------------

    @Test fun `server without port uses 5060`() =
        assertEquals(SipAccount(server = "pbx.example", port = 5060, username = "9002", password = "secret"), sip.sipAccount())

    @Test fun `explicit port is used`() =
        assertEquals(5070, sip.copy(sipServer = "pbx.example:5070").sipAccount()!!.port)

    @Test fun `server is the part before the port`() =
        assertEquals("192.0.2.1", sip.copy(sipServer = "192.0.2.1:5080").sipAccount()!!.server)

    @Test fun `non numeric port falls back to 5060`() {
        val acc = sip.copy(sipServer = "pbx.example:sip").sipAccount()!!
        assertEquals("pbx.example", acc.server)
        assertEquals(5060, acc.port)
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

    @Test fun `blank server means no account`() = assertNull(sip.copy(sipServer = "  ").sipAccount())

    @Test fun `no user means no account`() = assertNull(sip.copy(sipUser = "").sipAccount())

    @Test fun `blank user means no account`() = assertNull(sip.copy(sipUser = " ").sipAccount())

    @Test fun `sip account does not depend on camera settings`() =
        assertEquals(sip.sipAccount(), sip.copy(host = "192.0.2.10", username = "admin", password = "x").sipAccount())
}
