package io.github.isatten.doorbellus.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAssistantTest {
    @Test fun `bare host gets http and the default port`() =
        assertEquals("http://192.168.1.30:8123", haBaseUrl("192.168.1.30"))

    @Test fun `host with port keeps it`() =
        assertEquals("http://homeassistant.local:8124", haBaseUrl(" homeassistant.local:8124 "))

    @Test fun `full address keeps its scheme and port`() =
        assertEquals("https://ha.example.com", haBaseUrl("https://ha.example.com/"))

    @Test fun `full http address with port`() =
        assertEquals("http://192.168.1.30:8123", haBaseUrl("http://192.168.1.30:8123"))

    @Test fun `bad addresses are refused`() {
        listOf(
            "",
            "   ",
            "ftp://ha.lan",
            "ha lan",
            "http://",
            "http://ha.lan/api",
            "http://user:pass@ha.lan",
            "ha.lan:99999",
            "ha.lan:port",
        ).forEach { assertNull(it, haBaseUrl(it)) }
    }

    @Test fun `entity ids`() {
        assertTrue(isEntityId("binary_sensor.front_door"))
        assertTrue(isEntityId(" binary_sensor.puerta_1 "))
        assertFalse(isEntityId("front_door"))
        assertFalse(isEntityId("binary_sensor.Front_Door"))
        assertFalse(isEntityId("binary_sensor.front door"))
        assertFalse(isEntityId("binary_sensor.front/../x"))
    }

    @Test fun `state url`() = assertEquals(
        "http://ha.lan:8123/api/states/binary_sensor.front_door",
        haStateUrl("ha.lan", " binary_sensor.front_door "),
    )

    @Test fun `no state url without a valid server or entity`() {
        assertNull(haStateUrl("", "binary_sensor.front_door"))
        assertNull(haStateUrl("ha.lan", ""))
        assertNull(haStateUrl("ha.lan", "not an entity"))
    }

    private fun reply(state: String) =
        """{"entity_id":"binary_sensor.front_door","state":"$state","attributes":{"device_class":"door","friendly_name":"Front door"},"last_changed":"2026-12-08T18:00:00+00:00"}"""

    @Test fun `on is open, off is closed`() {
        assertEquals(DoorState.OPEN, parseDoorState(reply("on")))
        assertEquals(DoorState.CLOSED, parseDoorState(reply("off")))
    }

    @Test fun `open and closed states, as covers report them`() {
        assertEquals(DoorState.OPEN, parseDoorState(reply("open")))
        assertEquals(DoorState.CLOSED, parseDoorState(reply("closed")))
    }

    @Test fun `anything else is unknown`() {
        assertEquals(DoorState.UNKNOWN, parseDoorState(reply("unavailable")))
        assertEquals(DoorState.UNKNOWN, parseDoorState(reply("unknown")))
        assertEquals(DoorState.UNKNOWN, parseDoorState("""{"message":"Entity not found."}"""))
        assertEquals(DoorState.UNKNOWN, parseDoorState("not json"))
    }

    @Test fun `spaces around the colon are accepted`() =
        assertEquals(DoorState.OPEN, parseDoorState("""{ "state" : "on" }"""))
}
