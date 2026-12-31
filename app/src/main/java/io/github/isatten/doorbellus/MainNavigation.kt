package io.github.isatten.doorbellus

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.isatten.doorbellus.background.BackgroundIssue
import io.github.isatten.doorbellus.background.CallNotifications
import io.github.isatten.doorbellus.background.shouldRunService
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.data.SettingsSaver
import io.github.isatten.doorbellus.data.callDoorbell
import io.github.isatten.doorbellus.data.deleteHomePhoto
import io.github.isatten.doorbellus.data.homePhotoFile
import io.github.isatten.doorbellus.data.newDoorbellId
import io.github.isatten.doorbellus.data.saveHomePhoto
import io.github.isatten.doorbellus.data.uniqueDoorbellName
import io.github.isatten.doorbellus.data.withAppLanguage
import io.github.isatten.doorbellus.history.CallHistory
import io.github.isatten.doorbellus.history.CallRecord
import io.github.isatten.doorbellus.history.FOLDER_ACCESS
import io.github.isatten.doorbellus.history.PICKER_START
import io.github.isatten.doorbellus.history.folderName
import io.github.isatten.doorbellus.log.Log
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.ui.CallsScreen
import io.github.isatten.doorbellus.ui.CallsViewModel
import io.github.isatten.doorbellus.ui.DoorbellScreen
import io.github.isatten.doorbellus.ui.HomeScreen
import io.github.isatten.doorbellus.ui.LiveScreen
import io.github.isatten.doorbellus.ui.SettingsPage
import io.github.isatten.doorbellus.ui.SettingsScreen
import io.github.isatten.doorbellus.ui.SettingsViewModel
import io.github.isatten.doorbellus.ui.backupRestore
import io.github.isatten.doorbellus.ui.rememberDoorState
import io.github.isatten.doorbellus.ui.toast

/**
 * The screens of [MainActivity] and how to move between them: home, live view, call history,
 * settings and a doorbell's settings. [context] is the activity: it opens pickers and toasts.
 */
@Composable
internal fun MainNavigation(
    app: DoorBellusApp,
    context: Context,
    issues: List<BackgroundIssue>,
    onFix: (BackgroundIssue) -> Unit,
    onPlay: (CallRecord) -> Unit,
    onShare: (CallRecord) -> Unit,
    /** A call to open in the history, from its notification; null if none. */
    openCall: Long? = null,
    /** [openCall] is on screen. */
    onCallShown: () -> Unit = {},
) {
    val loaded by app.settings.config.collectAsStateWithLifecycle(initialValue = null)
    val registration by app.engine.registration.collectAsStateWithLifecycle()
    val call by app.engine.call.collectAsStateWithLifecycle()
    val nav = viewModel {
        NavigationViewModel(
            app.settingsSaver,
            createSavedStateHandle(),
            savePhoto = { picture, doorbellId -> saveHomePhoto(app, picture, doorbellId) },
            deletePhoto = { doorbellId -> deleteHomePhoto(app, doorbellId) },
            // In the app's language, which the application's own context may not have.
            toast = { withAppLanguage(app).toast(it) },
        )
    }
    val screen = nav.screen

    // A missed-call notification was tapped: the history, where CallsScreen opens that call.
    LaunchedEffect(openCall) {
        if (openCall != null) nav.show(Screen.CALLS)
    }

    // The call screen takes over: close the live view (it holds its own RTSP stream).
    LaunchedEffect(call) {
        if (call != CallState.Idle && nav.screen == Screen.LIVE) {
            nav.show(Screen.HOME)
        }
    }

    val config = loaded ?: return
    when (screen) {
        Screen.LIVE -> LiveRoute(
            config,
            nav.liveId,
            onCall = { app.engine.callDoorbell(it) },
            onClose = { nav.show(Screen.HOME) },
        )

        else -> Scaffold(Modifier.fillMaxSize()) { padding ->
            // After Android stopped the process, Settings comes back on the stored settings.
            val latest = nav.editing ?: config
            val doorbell = latest.doorbells.firstOrNull { it.id == nav.doorbellId }
            if (screen == Screen.DOORBELL && doorbell != null) {
                DoorbellRoute(
                    settingsSaver = app.settingsSaver,
                    context = context,
                    config = latest,
                    doorbell = doorbell,
                    photoVersion = nav.photoVersion,
                    onPhotoPicked = { nav.photoPicked(it, doorbell.id) },
                    onChange = nav::edit,
                    onDelete = { nav.deleteDoorbell(latest, doorbell.id) },
                    onBack = { nav.show(Screen.SETTINGS) },
                )
            } else if (screen == Screen.CALLS) {
                CallsRoute(
                    history = app.history,
                    openCall = openCall,
                    onCallShown = onCallShown,
                    canCall = { config.canCall(config.doorbells.firstOrNull { d -> d.id == it }) },
                    onCall = { id ->
                        config.doorbells.firstOrNull { it.id == id }
                            ?.let { app.engine.callDoorbell(it) }
                    },
                    onPlay = onPlay,
                    onShare = onShare,
                    onBack = { nav.show(Screen.HOME) },
                    modifier = Modifier.padding(padding),
                )
            } else if (screen == Screen.SETTINGS || screen == Screen.DOORBELL) {
                // Also a doorbell deleted while its screen was open: back to the list.
                SettingsRoute(
                    app = app,
                    page = nav.settingsPage,
                    context = context,
                    config = latest,
                    onChange = nav::edit,
                    onRecordingFolderPicked = { uri ->
                        // Read now: an edit may have come in since this screen was drawn.
                        val current = nav.editing ?: config
                        nav.edit(current.copy(recordingFolder = uri.toString()), immediate = true)
                    },
                    onRestored = nav::restored,
                    onOpenPage = nav::openSettingsPage,
                    onEditDoorbell = nav::editDoorbell,
                    onBack = nav::backInSettings,
                )
            } else {
                HomeScreen(
                    registration = registration,
                    sipOff = !config.sipEnabled,
                    issues = if (shouldRunService(config)) issues else emptyList(),
                    onFix = onFix,
                    doorbells = config.doorbells,
                    onWatch = nav::watch,
                    photoVersion = nav.photoVersion,
                    sipLed = config.sipLed,
                    cameraLed = config.cameraLed,
                    onCalls = { nav.show(Screen.CALLS) },
                    onSettings = { nav.openSettings(config) },
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }
}

/** The live view of the doorbell [liveId]; back home if it was deleted meanwhile. */
@Composable
private fun LiveRoute(
    config: DoorbellConfig,
    liveId: String?,
    /** Calls a doorbell (see DoorbellConfig.canCall). */
    onCall: (Doorbell) -> Unit,
    onClose: () -> Unit,
) {
    val watched = config.doorbells.firstOrNull { it.id == liveId }
    // The door sensor is read only while this screen is open.
    val doorState by rememberDoorState(
        server = config.haServer,
        token = config.haToken,
        entity = watched?.doorSensor.orEmpty(),
    )
    if (watched != null) {
        LiveScreen(
            watched,
            doorState,
            config.videoInfo,
            onClose = onClose,
            onCall = if (config.canCall(watched)) ({ onCall(watched) }) else null,
        )
    } else {
        LaunchedEffect(Unit) { onClose() } // deleted meanwhile
    }
}

@Composable
private fun DoorbellRoute(
    settingsSaver: SettingsSaver,
    context: Context,
    config: DoorbellConfig,
    doorbell: Doorbell,
    photoVersion: Int,
    onPhotoPicked: (Uri) -> Unit,
    onChange: (DoorbellConfig, immediate: Boolean) -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler { onBack() }
    DisposableEffect(Unit) { onDispose { settingsSaver.flush() } }
    // The home card's own photo: Android's photo picker, no permission needed.
    val pickPhoto = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) onPhotoPicked(uri)
    }
    val hasPhoto = remember(doorbell.id, photoVersion) {
        homePhotoFile(context, doorbell.id).exists()
    }
    DoorbellScreen(
        config = config,
        doorbell = doorbell,
        onChange = onChange,
        hasHomePhoto = hasPhoto,
        onPickHomePhoto = {
            pickPhoto.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        },
        onDelete = onDelete,
        onBack = onBack,
    )
}

@Composable
private fun CallsRoute(
    history: CallHistory,
    openCall: Long?,
    onCallShown: () -> Unit,
    onPlay: (CallRecord) -> Unit,
    onShare: (CallRecord) -> Unit,
    /** Whether the doorbell with this id can be called back. */
    canCall: (doorbellId: String) -> Boolean,
    /** Calls back the doorbell with this id. */
    onCall: (doorbellId: String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier,
) {
    BackHandler { onBack() }
    val calls = viewModel { CallsViewModel(history) }
    // The history is open: the missed-call notifications have done their job.
    val context = LocalContext.current
    LaunchedEffect(Unit) { CallNotifications(context).cancelMissed() }
    val records by calls.records.collectAsStateWithLifecycle()
    CallsScreen(
        records = records,
        photoFile = calls::photoFile,
        onPlay = onPlay,
        onShare = onShare,
        onDelete = calls::delete,
        onPin = calls::setPinned,
        onClear = calls::clear,
        openFirst = openCall,
        onOpened = onCallShown,
        canCall = { canCall(it.doorbellId) },
        onCall = { onCall(it.doorbellId) },
        onBack = onBack,
        modifier = modifier,
    )
}

/**
 * The settings, with the recordings' folder and the backup. [onRecordingFolderPicked] gets the
 * folder the user chose, once the app may keep using it. [onRestored] must outlive the
 * activity, as the ViewModel that keeps it does.
 */
@Composable
private fun SettingsRoute(
    app: DoorBellusApp,
    page: SettingsPage?,
    context: Context,
    config: DoorbellConfig,
    onChange: (DoorbellConfig, immediate: Boolean) -> Unit,
    onRecordingFolderPicked: (Uri) -> Unit,
    onRestored: (DoorbellConfig) -> Unit,
    onOpenPage: (SettingsPage) -> Unit,
    onEditDoorbell: (doorbellId: String) -> Unit,
    onBack: () -> Unit,
) {
    // Whatever is still waiting is stored on leaving, however that happens.
    DisposableEffect(Unit) { onDispose { app.settingsSaver.flush() } }
    // The recordings' folder: Android's picker, and access kept across restarts.
    val pickFolder = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            context.contentResolver.takePersistableUriPermission(uri, FOLDER_ACCESS)
            onRecordingFolderPicked(uri)
        } catch (e: SecurityException) {
            Log.e(TAG, "No lasting access to the chosen folder", e)
            context.toast(R.string.folder_not_usable)
        }
    }
    val model = viewModel {
        SettingsViewModel(
            app,
            app.settings,
            app.settingsSaver,
            app.history,
            // In the app's language, which the application's own context may not have.
            toast = { withAppLanguage(app).toast(it) },
            onRestored = onRestored,
        )
    }
    val back = {
        model.stopReading()
        onBack()
    }
    BackHandler { back() }
    val recordingsBytes by model.recordingsBytes.collectAsStateWithLifecycle()
    val folder = config.recordingFolder
    val folderName = remember(folder) {
        folder.takeIf { it.isNotBlank() }?.let { folderName(context.contentResolver, it) }
    }
    val pickBackup = backupRestore(model)
    SettingsScreen(
        page = page,
        config = config,
        onChange = onChange,
        recordingsBytes = recordingsBytes,
        folderName = folderName,
        onPickFolder = { pickFolder.launch(PICKER_START) },
        onOpenPage = onOpenPage,
        onEditDoorbell = onEditDoorbell,
        onAddDoorbell = {
            val name = uniqueDoorbellName(
                context.getString(R.string.default_doorbell_name),
                config.doorbells,
            )
            val added = Doorbell(id = newDoorbellId(), name = name)
            onChange(config.withDoorbell(added), true)
            onEditDoorbell(added.id)
        },
        backupWorking = model.working,
        onBackup = model::requestBackup,
        onRestore = pickBackup,
        onLanguage = model::setLanguage,
        onBack = back,
    )
}
