package io.github.isatten.doorbellus

import androidx.lifecycle.SavedStateHandle
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.data.SettingsSaver
import io.github.isatten.doorbellus.ui.SettingsPage
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where the main screen is: back after a turn of the phone or a stopped process. */
class NavigationViewModelTest {
    private val stored = mutableListOf<DoorbellConfig>()
    private val config = DoorbellConfig(doorbells = listOf(Doorbell(id = "a", name = "Front")))

    private fun TestScope.model(saved: SavedStateHandle = SavedStateHandle()) = NavigationViewModel(
        SettingsSaver(this) { stored += it },
        saved,
        savePhoto = { _, _ -> true },
        deletePhoto = {},
        toast = {},
    )

    /** What Android keeps of [saved] when it stops the process. */
    private fun SavedStateHandle.copy() = SavedStateHandle(keys().associateWith { get<Any?>(it) })

    @Test
    fun startsAtHome() = runTest {
        assertEquals(Screen.HOME, model().screen)
    }

    @Test
    fun theScreenAndItsDoorbellComeBack() = runTest {
        val saved = SavedStateHandle()
        model(saved).watch("a")
        val back = model(saved.copy())
        assertEquals(Screen.LIVE, back.screen)
        assertEquals("a", back.liveId)

        val first = model(saved)
        first.openSettings(config)
        first.editDoorbell("a")
        val again = model(saved.copy())
        assertEquals(Screen.DOORBELL, again.screen)
        assertEquals("a", again.doorbellId)
    }

    @Test
    fun theSettingsBeingEditedAreNeverSaved() = runTest {
        val saved = SavedStateHandle()
        val nav = model(saved)
        nav.openSettings(config)
        nav.edit(config.copy(sipEnabled = false), immediate = true)
        assertEquals(setOf("screen", "settingsPage"), saved.keys())
        assertNull(model(saved.copy()).editing)
    }

    @Test
    fun anEditIsStoredOnlyWhenItChangesSomething() = runTest {
        val nav = model()
        nav.openSettings(config)
        nav.edit(config, immediate = true)
        val changed = config.copy(sipEnabled = false)
        nav.edit(changed, immediate = true)
        nav.edit(changed, immediate = true)
        advanceUntilIdle()
        assertEquals(listOf(changed), stored)
        assertEquals(changed, nav.editing)
    }

    @Test
    fun aSettingsPageComesBackAndBackGoesThroughTheIndex() = runTest {
        val saved = SavedStateHandle()
        val first = model(saved)
        first.openSettings(config)
        first.openSettingsPage(SettingsPage.SIP)
        val nav = model(saved.copy())
        assertEquals(Screen.SETTINGS, nav.screen)
        assertEquals(SettingsPage.SIP, nav.settingsPage)

        nav.backInSettings()
        assertEquals(Screen.SETTINGS, nav.screen)
        assertNull(nav.settingsPage)
        nav.backInSettings()
        assertEquals(Screen.HOME, nav.screen)
    }

    @Test
    fun settingsAlwaysOpenOnTheIndex() = runTest {
        val nav = model()
        nav.openSettings(config)
        nav.openSettingsPage(SettingsPage.LOGS)
        nav.show(Screen.HOME)
        nav.openSettings(config)
        assertNull(nav.settingsPage)
    }

    @Test
    fun closingSettingsForgetsTheEdit() = runTest {
        val nav = model()
        nav.openSettings(config)
        nav.backInSettings()
        assertEquals(Screen.HOME, nav.screen)
        assertNull(nav.editing)
    }
}
