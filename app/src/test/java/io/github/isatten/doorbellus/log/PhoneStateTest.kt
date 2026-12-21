package io.github.isatten.doorbellus.log

import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.remoteLogsConfig
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.EndReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkSnapshotTest {
    private val wifi = NetworkSnapshot(
        "wifi",
        validated = true,
        addresses = listOf("192.168.1.50"),
        wifiRssi = -60,
        wifiMhz = 5180,
        wifiLinkMbps = 864,
    )

    @Test fun `describes the network in one line`() = assertEquals(
        "wifi validated 192.168.1.50 wifi -60 dBm 5 GHz (5180 MHz) 864 Mbps",
        wifi.describe(),
    )

    @Test fun `offline`() = assertEquals("none", NetworkSnapshot("none").describe())

    @Test fun `small signal swings are not worth a line`() {
        assertFalse(wifi.copy(wifiRssi = -64, wifiLinkMbps = 720).differsNotably(wifi))
        assertTrue(wifi.copy(wifiRssi = -66).differsNotably(wifi))
    }

    @Test fun `a change of network, address or VPN always is`() {
        assertTrue(wifi.copy(transports = "vpn,wifi", vpn = true).differsNotably(wifi))
        assertTrue(wifi.copy(addresses = listOf("192.168.1.51")).differsNotably(wifi))
        assertTrue(wifi.copy(validated = false).differsNotably(wifi))
        assertTrue(wifi.differsNotably(null))
    }

    @Test fun `bands`() {
        assertEquals("2.4 GHz", bandName(2437))
        assertEquals("5 GHz", bandName(5500))
        assertEquals("6 GHz", bandName(5975))
    }
}

class DeviceSnapshotTest {
    @Test fun `describes power state`() = assertEquals(
        "battery 80% charging, screen off, doze on, power save off, battery optimization exempt, standby bucket active",
        DeviceSnapshot(80, true, false, true, false, true, standbyBucketName(10)).describe(),
    )
}

class CallTagTest {
    private val ringing = CallState.Incoming("Door", 1)

    @Test fun `a new tag when a call starts ringing`() {
        val tag = nextCallTag(null, CallState.Idle, ringing, 1796734556123)
        assertEquals("call-20261208T125556123", tag)
    }

    @Test fun `kept while the call rings, goes on and ends`() {
        val tag = "call-1"
        assertEquals(tag, nextCallTag(tag, ringing, ringing, 5))
        assertEquals(tag, nextCallTag(tag, ringing, CallState.Active("Door", 1), 5))
        assertEquals(
            tag,
            nextCallTag(tag, CallState.Active("Door", 1), CallState.Ended(EndReason.HUNG_UP, 1), 5),
        )
        assertNull(nextCallTag(tag, CallState.Ended(EndReason.HUNG_UP, 1), CallState.Idle, 5))
    }

    @Test fun `a call ringing right after another one ended gets its own tag`() {
        val next = nextCallTag(
            "call-1",
            CallState.Ended(EndReason.MISSED, 1),
            CallState.Incoming("Door", 2),
            1796734556123,
        )
        assertNotEquals("call-1", next)
    }

    @Test fun `our call to the doorbell gets its own tag, kept once it answers`() {
        val calling = CallState.Outgoing("Door", 2)
        val tag = nextCallTag(null, CallState.Idle, calling, 1796734556123)
        assertEquals("call-20261208T125556123", tag)
        assertEquals(tag, nextCallTag(tag, calling, calling, 5))
        assertEquals(tag, nextCallTag(tag, calling, CallState.Active("Door", 2), 5))
    }
}

class UploadPaceTest {
    @Test fun `often while the screen is on or in a call`() {
        assertFalse(uploadDue(29_000, active = true, fullBatchWaiting = false, lastFailed = false))
        assertTrue(uploadDue(30_000, active = true, fullBatchWaiting = false, lastFailed = false))
    }

    @Test fun `rarely while nobody looks`() {
        assertFalse(
            uploadDue(10 * 60_000, active = false, fullBatchWaiting = false, lastFailed = false),
        )
        assertTrue(
            uploadDue(15 * 60_000, active = false, fullBatchWaiting = false, lastFailed = false),
        )
    }

    @Test fun `a whole batch goes at once, but not to a server that just failed`() {
        assertTrue(uploadDue(1_000, active = false, fullBatchWaiting = true, lastFailed = false))
        assertFalse(uploadDue(1_000, active = false, fullBatchWaiting = true, lastFailed = true))
    }
}

class UploadOutcomeTest {
    @Test fun `only a bad batch is dropped`() {
        assertEquals(UploadOutcome.SENT, uploadOutcome(204))
        assertEquals(UploadOutcome.DROP, uploadOutcome(400))
        assertEquals(UploadOutcome.DROP, uploadOutcome(413))
        for (s in listOf(
            301,
            401,
            403,
            404,
            429,
            500,
            503,
        )) {
            assertEquals("HTTP $s", UploadOutcome.RETRY, uploadOutcome(s))
        }
    }
}

class RemoteLogsConfigTest {
    @Test fun `passes every secret the logs must hide`() {
        val c = DoorbellConfig(
            doorbells = listOf(
                Doorbell(password = "cam", indoorPassword = "hall", dtmfCode = "1,2,3"),
            ),
            sipPassword = "sip",
            remoteLogs = true,
            logServer = "h",
            haToken = "token",
        )
        val r = c.remoteLogsConfig()
        assertTrue(r.enabled)
        assertEquals("h", r.server)
        assertEquals(listOf("sip", "token", "cam", "hall", "1,2,3", "123"), r.secrets)
    }

    @Test fun `sends nothing while the app writes no logs`() {
        val c = DoorbellConfig(writeLogs = false, remoteLogs = true, logServer = "h")
        assertFalse(c.remoteLogsConfig().enabled)
    }
}
