package io.github.isatten.doorbellus

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.data.SettingsSaver
import io.github.isatten.doorbellus.ui.SettingsPage
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class Screen { HOME, SETTINGS, DOORBELL, LIVE, CALLS }

/**
 * Where [MainNavigation] is, and the settings being edited. The screen and the doorbell it
 * shows are kept in [saved], so they come back when the activity is recreated (a turn of the
 * phone) and after Android stops the process. The settings being edited are kept only while
 * the process lives: they hold passwords, and the store has them once [settingsSaver] is done.
 *
 * It also keeps the doorbells' own home photos: [savePhoto] copies a picture as a doorbell's
 * photo (false if it cannot), [deletePhoto] forgets a doorbell's, and [toast] shows a string
 * resource.
 */
internal class NavigationViewModel(
    private val settingsSaver: SettingsSaver,
    private val saved: SavedStateHandle,
    private val savePhoto: suspend (picture: Uri, doorbellId: String) -> Boolean,
    private val deletePhoto: (doorbellId: String) -> Unit,
    private val toast: (text: Int) -> Unit,
) : ViewModel() {
    var screen by mutableStateOf(
        saved.get<String>(SCREEN)?.let { name -> Screen.entries.firstOrNull { it.name == name } }
            ?: Screen.HOME,
    )
        private set

    /** The doorbell whose own settings are open. */
    var doorbellId by mutableStateOf(saved.get<String>(DOORBELL_ID))
        private set

    /** The page of Settings that is open; null: its index. */
    var settingsPage by mutableStateOf(
        saved.get<String>(SETTINGS_PAGE)
            ?.let { name -> SettingsPage.entries.firstOrNull { it.name == name } },
    )
        private set

    /** The doorbell watched in the live view. */
    var liveId by mutableStateOf(saved.get<String>(LIVE_ID))
        private set

    /**
     * What Settings and the doorbell screen edit, one copy for both while they are open: the
     * store may not have the last edit yet (SettingsSaver waits for a pause).
     */
    var editing by mutableStateOf<DoorbellConfig?>(null)
        private set

    /** Bumped when a doorbell's own home photo is picked, so its card shows it. */
    var photoVersion by mutableIntStateOf(0)
        private set

    /** One photo is saved or deleted at a time, in the order asked. */
    private val photos = Mutex()

    fun show(to: Screen) {
        screen = to
        saved[SCREEN] = to.name
    }

    fun watch(doorbellId: String) {
        liveId = doorbellId
        saved[LIVE_ID] = doorbellId
        show(Screen.LIVE)
    }

    fun editDoorbell(doorbellId: String) {
        this.doorbellId = doorbellId
        saved[DOORBELL_ID] = doorbellId
        show(Screen.DOORBELL)
    }

    /** Opens Settings on its index, with [config], the stored settings. */
    fun openSettings(config: DoorbellConfig) {
        editing = config
        showSettingsPage(null)
        show(Screen.SETTINGS)
    }

    fun openSettingsPage(page: SettingsPage) = showSettingsPage(page)

    /** Back in Settings: from a page to the index, from the index home. */
    fun backInSettings() {
        if (settingsPage != null) showSettingsPage(null) else closeSettings()
    }

    private fun showSettingsPage(page: SettingsPage?) {
        settingsPage = page
        saved[SETTINGS_PAGE] = page?.name
    }

    private fun closeSettings() {
        show(Screen.HOME)
        editing = null
    }

    /** [immediate]: a switch or a choice; false for text, stored once typing pauses. */
    fun edit(new: DoorbellConfig, immediate: Boolean) {
        if (new == editing) return
        editing = new
        settingsSaver.edit(new, immediate)
    }

    /** A backup was restored: [config] is what the store now holds. */
    fun restored(config: DoorbellConfig) {
        editing = config
        photoVersion++
    }

    /**
     * The user picked [picture] as [doorbellId]'s home photo. Saved here, so leaving the
     * screen or turning the phone meanwhile does not lose it.
     */
    fun photoPicked(picture: Uri, doorbellId: String) {
        viewModelScope.launch {
            if (photos.withLock { savePhoto(picture, doorbellId) }) {
                photoVersion++
            } else {
                toast(R.string.home_photo_failed)
            }
        }
    }

    /** Deletes [doorbellId] from [config], with its photo, also one still being saved. */
    fun deleteDoorbell(config: DoorbellConfig, doorbellId: String) {
        val left = config.doorbells.filter { it.id != doorbellId }
        edit(config.copy(doorbells = left), immediate = true)
        // To the end, also if the app is closed while it waits: no photo stays behind.
        viewModelScope.launch {
            withContext(NonCancellable) { photos.withLock { deletePhoto(doorbellId) } }
        }
        show(Screen.SETTINGS)
    }

    private companion object {
        const val SCREEN = "screen"
        const val DOORBELL_ID = "doorbellId"
        const val SETTINGS_PAGE = "settingsPage"
        const val LIVE_ID = "liveId"
    }
}
