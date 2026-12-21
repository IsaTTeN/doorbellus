package io.github.isatten.doorbellus

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.data.SettingsSaver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A doorbell's own home photo: saved and deleted by the ViewModel, not by the screen. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class HomePhotoSavingTest {
    private val picture = Uri.parse("content://picture")
    private val config = DoorbellConfig(
        doorbells = listOf(Doorbell(id = "a", name = "Front"), Doorbell(id = "b", name = "Back")),
    )
    private val stored = mutableListOf<DoorbellConfig>()
    private val done = mutableListOf<String>()
    private val toasts = mutableListOf<Int>()

    /** What saving gives, once it ends. */
    private val saving = CompletableDeferred<Boolean>()
    private var nav: NavigationViewModel? = null

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun tearDown() {
        nav?.viewModelScope?.cancel()
        Dispatchers.resetMain()
    }

    private fun TestScope.model() = NavigationViewModel(
        SettingsSaver(this) { stored += it },
        SavedStateHandle(),
        savePhoto = { _, doorbellId -> saving.await().also { done += "save $doorbellId" } },
        deletePhoto = { done += "delete $it" },
        toast = { toasts += it },
    ).also {
        nav = it
        it.openSettings(config)
        it.editDoorbell("a")
    }

    @Test
    fun aPhotoIsShownOnceSavedAlsoAfterLeavingTheScreen() = runTest {
        val nav = model()
        nav.photoPicked(picture, "a")
        nav.show(Screen.HOME)
        assertEquals(0, nav.photoVersion)
        saving.complete(true)
        assertEquals(1, nav.photoVersion)
        assertEquals(emptyList<Int>(), toasts)
    }

    @Test
    fun aPhotoThatCannotBeSavedSaysSo() = runTest {
        val nav = model()
        nav.photoPicked(picture, "a")
        saving.complete(false)
        assertEquals(0, nav.photoVersion)
        assertEquals(listOf(R.string.home_photo_failed), toasts)
    }

    @Test
    fun deletingADoorbellAlsoDeletesAPhotoStillBeingSaved() = runTest {
        val nav = model()
        nav.photoPicked(picture, "a")
        nav.deleteDoorbell(config, "a")
        assertEquals(Screen.SETTINGS, nav.screen)
        advanceUntilIdle()
        assertEquals(listOf("b"), stored.single().doorbells.map { it.id })
        saving.complete(true)
        assertEquals(listOf("save a", "delete a"), done)
    }

    @Test
    fun theDeletedDoorbellsPhotoGoesAlsoWhenTheAppIsClosedMeanwhile() = runTest {
        val nav = model()
        nav.photoPicked(picture, "a")
        nav.deleteDoorbell(config, "a")
        nav.viewModelScope.cancel()
        assertEquals(listOf("delete a"), done)
    }
}
