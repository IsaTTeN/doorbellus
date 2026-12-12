package io.github.isatten.doorbellus.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Settings stored as they are edited, with no Save button (#37). */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsSaverTest {
    private val stored = mutableListOf<DoorbellConfig>()
    private val a = DoorbellConfig(sipUser = "9002")
    private val b = DoorbellConfig(sipUser = "9002", videoCallIcon = true)
    private val c = DoorbellConfig(sipUser = "9003", videoCallIcon = true)

    private fun TestScope.saver() = SettingsSaver(this) { stored += it }

    @Test fun `a switch is stored at once`() = runTest {
        saver().edit(b, immediate = true)
        runCurrent()
        assertEquals(listOf(b), stored)
    }

    @Test fun `text is stored once typing pauses`() = runTest {
        saver().edit(a, immediate = false)
        advanceTimeBy(SETTINGS_TYPING_PAUSE_MS - 1)
        assertEquals(emptyList<DoorbellConfig>(), stored)
        advanceTimeBy(2)
        assertEquals(listOf(a), stored)
    }

    @Test fun `typing on stores only the last text`() = runTest {
        val saver = saver()
        saver.edit(a, immediate = false)
        advanceTimeBy(SETTINGS_TYPING_PAUSE_MS / 2)
        saver.edit(c, immediate = false)
        advanceTimeBy(SETTINGS_TYPING_PAUSE_MS / 2 + 1)
        assertEquals(emptyList<DoorbellConfig>(), stored) // the pause starts again with each key
        advanceTimeBy(SETTINGS_TYPING_PAUSE_MS)
        assertEquals(listOf(c), stored)
    }

    @Test fun `a switch right after typing stores both at once`() = runTest {
        val saver = saver()
        saver.edit(a, immediate = false)
        saver.edit(b, immediate = true) // b holds the text typed in a too
        runCurrent()
        advanceTimeBy(SETTINGS_TYPING_PAUSE_MS * 2)
        assertEquals(listOf(b), stored)
    }

    @Test fun `leaving stores what was still waiting`() = runTest {
        val saver = saver()
        saver.edit(a, immediate = false)
        saver.flush()
        runCurrent()
        assertEquals(listOf(a), stored)
        advanceTimeBy(SETTINGS_TYPING_PAUSE_MS * 2)
        assertEquals(listOf(a), stored) // not stored twice
    }

    @Test fun `leaving with nothing waiting stores nothing`() = runTest {
        val saver = saver()
        saver.flush()
        saver.edit(b, immediate = true)
        runCurrent()
        saver.flush()
        runCurrent()
        assertEquals(listOf(b), stored)
    }

    @Test fun `an invalid sip server keeps the stored one`() {
        val old = DoorbellConfig(sipServer = "pbx.example:5070")
        assertEquals(
            "pbx.example:5070",
            storable(old.copy(sipServer = "pbx.example:99999"), old).sipServer,
        )
        assertEquals(
            "pbx.example:5070",
            storable(old.copy(sipServer = "pbx example"), old).sipServer,
        )
    }

    @Test fun `a valid or cleared sip server is stored`() {
        val old = DoorbellConfig(sipServer = "pbx.example:5070")
        assertEquals("pbx2.example", storable(old.copy(sipServer = "pbx2.example"), old).sipServer)
        assertEquals("", storable(old.copy(sipServer = ""), old).sipServer)
    }

    @Test fun `an invalid log server keeps the stored one`() {
        val old = DoorbellConfig(logServer = "logs.lan:9428")
        assertEquals("logs.lan:9428", storable(old.copy(logServer = "logs lan"), old).logServer)
        assertEquals("", storable(old.copy(logServer = ""), old).logServer)
    }

    @Test fun `every other field is stored as edited`() {
        val edited = DoorbellConfig(
            doorbells = listOf(
                Doorbell(
                    id = "1",
                    host = "door.lan",
                    password = " p ",
                    listen = true,
                    dtmfCode = "1#",
                ),
            ),
            sipPassword = " s ",
            remoteLogs = true,
        )
        assertEquals(edited, storable(edited, DoorbellConfig()))
    }
}
