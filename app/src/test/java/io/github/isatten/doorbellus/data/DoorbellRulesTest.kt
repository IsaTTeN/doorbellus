package io.github.isatten.doorbellus.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which doorbell calls, and the rules for doorbell names (#17). */
class DoorbellRulesTest {
    private val front = Doorbell(id = "f", name = "Front door", sipCaller = "9010")
    private val gate = Doorbell(id = "g", name = "Gate", sipCaller = " 9011 ")
    private val any = Doorbell(id = "a", name = "Any")

    // ---- forCaller -----------------------------------------------------------

    @Test fun `the doorbell with the caller's extension`() {
        assertEquals(front, listOf(front, gate).forCaller("9010"))
        assertEquals(gate, listOf(front, gate).forCaller(" 9011"))
    }

    @Test fun `extensions are compared without case`() {
        val named = gate.copy(sipCaller = "Gate-1")
        assertEquals(named, listOf(front, named).forCaller("gate-1"))
    }

    @Test fun `an unknown caller has no doorbell, so no preview and no door code`() =
        assertNull(listOf(front, gate).forCaller("9099"))

    @Test fun `a single doorbell without an extension takes every call`() {
        assertEquals(any, listOf(any).forCaller("9099"))
        assertEquals(any, listOf(any).forCaller(""))
    }

    @Test fun `the one doorbell without an extension takes the calls no other one has`() {
        assertEquals(front, listOf(front, any).forCaller("9010"))
        assertEquals(any, listOf(front, any).forCaller("9099"))
    }

    @Test fun `two doorbells without an extension take no unknown call`() =
        assertNull(listOf(any, any.copy(id = "b", name = "Other")).forCaller("9099"))

    @Test fun `no doorbells, no doorbell`() = assertNull(emptyList<Doorbell>().forCaller("9010"))

    // ---- names ---------------------------------------------------------------

    @Test fun `a name is needed`() {
        assertEquals(NameProblem.EMPTY, nameProblem(front.copy(name = " "), listOf(front)))
        assertNull(nameProblem(front, listOf(front, gate)))
    }

    @Test fun `two doorbells cannot share a name, case ignored`() = assertEquals(
        NameProblem.TAKEN,
        nameProblem(gate.copy(name = "front DOOR "), listOf(front, gate)),
    )

    @Test fun `a new doorbell gets the first free name`() {
        assertEquals("Doorbell", uniqueDoorbellName("Doorbell", listOf(front)))
        val taken = listOf(front.copy(name = "Doorbell"), gate.copy(name = "doorbell 2"))
        assertEquals("Doorbell 3", uniqueDoorbellName("Doorbell", taken))
    }

    @Test fun `a numbered name still fits`() {
        val long = "D".repeat(DOORBELL_NAME_MAX)
        val name = uniqueDoorbellName(long, listOf(front.copy(name = long)))
        assertEquals(DOORBELL_NAME_MAX, name.length)
        assertEquals("D".repeat(DOORBELL_NAME_MAX - 2) + " 2", name)
    }

    @Test fun `a blank or taken name keeps the stored one`() {
        val stored = DoorbellConfig(doorbells = listOf(front, gate))
        val blank = stored.withDoorbell(front.copy(name = "", host = "door.lan"))
        assertEquals(front.copy(host = "door.lan"), storable(blank, stored).doorbells[0])
        val taken = stored.withDoorbell(gate.copy(name = "Front door"))
        assertEquals(gate, storable(taken, stored).doorbells[1])
        val renamed = stored.withDoorbell(gate.copy(name = "Back door"))
        assertEquals("Back door", storable(renamed, stored).doorbells[1].name)
    }
}
