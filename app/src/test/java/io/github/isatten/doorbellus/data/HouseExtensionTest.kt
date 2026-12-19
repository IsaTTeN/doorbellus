package io.github.isatten.doorbellus.data

import androidx.datastore.preferences.core.mutablePreferencesOf
import io.github.isatten.doorbellus.sip.isExtensionNumber
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The house extensions a call can be transferred to: what is stored, and what is offered. */
class HouseExtensionTest {
    private val mom = HouseExtension("Mom", "7001")
    private val kitchen = HouseExtension("Kitchen", "7002")

    // ---- numbers --------------------------------------------------------------

    @Test fun `extension numbers are a SIP user's characters`() {
        listOf("7001", "kitchen", "door.2", "ext_7-1", " 7001 ").forEach {
            assertTrue(it, isExtensionNumber(it))
        }
    }

    @Test fun `never a phone number abroad, an address, or free text`() {
        listOf("", " ", "+34600000000", "7001@pbx", "70 01", "sip:7001", "7001;x", "1".repeat(33))
            .forEach { assertFalse(it, isExtensionNumber(it)) }
    }

    @Test fun `complete needs a name and a valid number`() {
        assertTrue(mom.isComplete)
        assertFalse(mom.copy(name = " ").isComplete)
        assertFalse(mom.copy(number = "").isComplete)
        assertFalse(mom.copy(number = "+7001").isComplete)
    }

    // ---- storing ----------------------------------------------------------------

    @Test fun `stored and read back in order`() {
        val list = listOf(kitchen, mom)
        assertEquals(list, decodeExtensions(encodeExtensions(list)))
    }

    @Test fun `nothing stored, no extensions`() = assertEquals(
        emptyList<HouseExtension>(),
        decodeExtensions(""),
    )

    @Test fun `incomplete ones are kept, empty ones dropped`() = assertEquals(
        listOf(HouseExtension("Mom", ""), HouseExtension("", "7002")),
        decodeExtensions(
            encodeExtensions(
                listOf(
                    HouseExtension("Mom", ""),
                    HouseExtension(" ", " "),
                    HouseExtension("", "7002"),
                ),
            ),
        ),
    )

    @Test fun `tabs and line breaks never split an extension`() = assertEquals(
        listOf(HouseExtension("Mom and Dad", "7001")),
        decodeExtensions(encodeExtensions(listOf(HouseExtension("Mom\tand\nDad", "7001\n")))),
    )

    @Test fun `long names are cut`() = assertEquals(
        EXTENSION_NAME_MAX,
        decodeExtensions(encodeExtensions(listOf(mom.copy(name = "x".repeat(50)))))[0].name.length,
    )

    @Test fun `the settings store keeps them`() {
        val config = DoorbellConfig(transferEnabled = true, houseExtensions = listOf(mom, kitchen))
        val prefs = mutablePreferencesOf().apply { write(config) }
        assertEquals(config.houseExtensions, prefs.toConfig().houseExtensions)
    }

    // ---- what Transfer offers ----------------------------------------------------

    @Test fun `only complete extensions are offered, trimmed`() = assertEquals(
        listOf(mom),
        DoorbellConfig(
            transferEnabled = true,
            houseExtensions = listOf(HouseExtension(" Mom ", " 7001 "), HouseExtension("", "7003")),
        ).transferTargets,
    )

    @Test fun `this phone's own extension is never offered`() = assertEquals(
        listOf(kitchen),
        DoorbellConfig(
            transferEnabled = true,
            sipUser = "7001",
            houseExtensions = listOf(mom, kitchen),
        ).transferTargets,
    )

    @Test fun `each number is offered once`() = assertEquals(
        listOf(mom),
        DoorbellConfig(
            transferEnabled = true,
            houseExtensions = listOf(mom, mom.copy(name = "Again")),
        ).transferTargets,
    )

    @Test fun `switched off, nothing is offered and the extensions are kept`() {
        val off = DoorbellConfig(houseExtensions = listOf(mom))
        assertTrue(off.transferTargets.isEmpty())
        assertEquals(listOf(mom), off.copy(transferEnabled = true).transferTargets)
    }

    @Test fun `the switch is stored, off unless turned on`() {
        assertFalse(mutablePreferencesOf().toConfig().transferEnabled)
        val prefs = mutablePreferencesOf().apply { write(DoorbellConfig(transferEnabled = true)) }
        assertTrue(prefs.toConfig().transferEnabled)
    }

    @Test fun `no extensions, nothing to offer`() = assertTrue(
        DoorbellConfig().transferTargets.isEmpty(),
    )
}
