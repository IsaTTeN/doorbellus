package io.github.isatten.doorbellus.background

import io.github.isatten.doorbellus.sip.AudioOutput
import io.github.isatten.doorbellus.sip.AudioOutput.BLUETOOTH
import io.github.isatten.doorbellus.sip.AudioOutput.EARPIECE
import io.github.isatten.doorbellus.sip.AudioOutput.SPEAKER
import io.github.isatten.doorbellus.sip.SpeakerRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Telecom's routing driven by a fake Telecom: it moves to what is asked unless told to refuse. */
class TelecomRouteTest {
    private data class Endpoint(val id: String, val output: AudioOutput)

    private val speaker = Endpoint("speaker", SPEAKER)
    private val earpiece = Endpoint("earpiece", EARPIECE)
    private val car = Endpoint("car", BLUETOOTH)
    private val buds = Endpoint("buds", BLUETOOTH)

    private class FakeTelecom(var available: List<Endpoint>, var current: Endpoint) {
        var refuse = false
        val asked = mutableListOf<Endpoint>()
        val route = TelecomRoute<Endpoint>({ it.output }, { it.id })
        var request: SpeakerRequest? = null

        /** One emission of the flows, and the request it leads to, carried out unless refused. */
        fun emit(): Endpoint? = route.next(request, available, current)?.also {
            asked += it
            if (!refuse) current = it
        }

        fun press(on: Boolean) {
            request = SpeakerRequest(on, (request?.seq ?: 0) + 1)
            emit()
        }
    }

    @Test fun `a call starts on the loudspeaker without headphones`() {
        val t = FakeTelecom(listOf(earpiece, speaker), earpiece)
        assertEquals(speaker, t.emit())
        assertNull(t.emit())
    }

    @Test fun `a call answered from the car stays in the car`() {
        val t = FakeTelecom(listOf(earpiece, speaker, car), car)
        assertNull(t.emit())
        assertEquals(car, t.current)
    }

    @Test fun `a call starts on a connected headset`() {
        val t = FakeTelecom(listOf(earpiece, speaker, buds), speaker)
        assertEquals(buds, t.emit())
    }

    @Test fun `the system's pick between personal outputs is never undone`() {
        val t = FakeTelecom(listOf(earpiece, speaker, buds), buds)
        t.emit()
        // Earpiece picked in the system's call UI, then the outputs listed change.
        t.current = earpiece
        assertNull(t.emit())
        t.available = listOf(earpiece, speaker, buds, car)
        assertNull(t.emit())
        assertEquals(earpiece, t.current)
    }

    @Test fun `two bluetooth devices are told apart`() {
        val t = FakeTelecom(listOf(earpiece, speaker, car, buds), car)
        t.emit()
        t.current = buds // picked in the system's call UI
        assertNull(t.emit())
        assertEquals(buds, t.current)
        assertEquals(emptyList<Endpoint>(), t.asked)
    }

    @Test fun `our button moves the audio`() {
        val t = FakeTelecom(listOf(earpiece, speaker), speaker)
        t.emit()
        t.press(false)
        assertEquals(earpiece, t.current)
        t.press(true)
        assertEquals(speaker, t.current)
    }

    @Test fun `a refused request is tried again when the outputs change, never in a loop`() {
        val t = FakeTelecom(listOf(earpiece, speaker), speaker)
        t.emit()
        t.refuse = true
        t.press(false)
        assertEquals(listOf(earpiece), t.asked)
        assertNull(t.emit()) // same outputs: not again
        t.refuse = false
        t.available = listOf(earpiece, speaker, buds)
        t.emit()
        assertEquals(buds, t.current)
    }

    @Test fun `a request whose target is not listed yet waits for it`() {
        // A tablet whose headset is still connecting: only the loudspeaker is listed.
        val t = FakeTelecom(listOf(speaker), speaker)
        t.emit()
        t.press(false)
        assertEquals(emptyList<Endpoint>(), t.asked)
        t.available = listOf(speaker, buds)
        t.emit()
        assertEquals(buds, t.current)
    }

    @Test fun `once the system moves elsewhere after a refusal, its choice wins`() {
        val t = FakeTelecom(listOf(earpiece, speaker, buds), buds)
        t.emit()
        t.refuse = true
        t.press(true)
        assertEquals(listOf(speaker), t.asked)
        // The system moved it to the earpiece instead (still off the loudspeaker).
        t.current = earpiece
        t.refuse = false
        assertNull(t.emit())
        t.available = listOf(earpiece, speaker, buds, car)
        assertNull(t.emit())
        assertEquals(earpiece, t.current)
    }
}
