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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.isatten.doorbellus.background.BackgroundIssue
import io.github.isatten.doorbellus.background.shouldRunService
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.data.SettingsSaver
import io.github.isatten.doorbellus.data.deleteHomePhoto
import io.github.isatten.doorbellus.data.homePhotoFile
import io.github.isatten.doorbellus.data.newDoorbellId
import io.github.isatten.doorbellus.data.saveHomePhoto
import io.github.isatten.doorbellus.data.uniqueDoorbellName
import io.github.isatten.doorbellus.history.CallHistory
import io.github.isatten.doorbellus.history.CallRecord
import io.github.isatten.doorbellus.history.FOLDER_ACCESS
import io.github.isatten.doorbellus.history.PICKER_START
import io.github.isatten.doorbellus.history.folderName
import io.github.isatten.doorbellus.history.isDocument
import io.github.isatten.doorbellus.home.rememberDoorState
import io.github.isatten.doorbellus.log.Log
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.ui.BackupRestoreDialogs
import io.github.isatten.doorbellus.ui.CallsScreen
import io.github.isatten.doorbellus.ui.DoorbellScreen
import io.github.isatten.doorbellus.ui.HomeScreen
import io.github.isatten.doorbellus.ui.LiveScreen
import io.github.isatten.doorbellus.ui.SettingsScreen
import io.github.isatten.doorbellus.ui.rememberBackupRestore
import io.github.isatten.doorbellus.ui.toast
import kotlinx.coroutines.launch

private enum class Screen { HOME, SETTINGS, DOORBELL, LIVE, CALLS }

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
) {
    val loaded by app.settings.config.collectAsStateWithLifecycle(initialValue = null)
    val registration by app.engine.registration.collectAsStateWithLifecycle()
    val call by app.engine.call.collectAsStateWithLifecycle()
    var screen by remember { mutableStateOf(Screen.HOME) }
    // What Settings and the doorbell screen edit, one copy for both while they are
    // open: the store may not have the last edit yet (SettingsSaver waits for a pause).
    var editing by remember { mutableStateOf<DoorbellConfig?>(null) }
    var doorbellId by remember { mutableStateOf<String?>(null) }
    var liveId by remember { mutableStateOf<String?>(null) }
    // Bumped when a doorbell's own home photo is picked, so its card shows it.
    var photoVersion by remember { mutableIntStateOf(0) }
    fun edit(new: DoorbellConfig, immediate: Boolean) {
        if (new == editing) return
        editing = new
        app.settingsSaver.edit(new, immediate)
    }

    // The call screen takes over: close the live view (it holds its own RTSP stream).
    LaunchedEffect(call) {
        if (call != CallState.Idle && screen == Screen.LIVE) {
            screen = Screen.HOME
        }
    }

    val config = loaded ?: return
    when (screen) {
        Screen.LIVE -> LiveRoute(config, liveId, onClose = { screen = Screen.HOME })

        else -> Scaffold(Modifier.fillMaxSize()) { padding ->
            val latest = editing ?: config
            val doorbell = latest.doorbells.firstOrNull { it.id == doorbellId }
            if (screen == Screen.DOORBELL && doorbell != null) {
                DoorbellRoute(
                    settingsSaver = app.settingsSaver,
                    context = context,
                    config = latest,
                    doorbell = doorbell,
                    photoVersion = photoVersion,
                    onPhotoChanged = { photoVersion++ },
                    onChange = ::edit,
                    onBack = { screen = Screen.SETTINGS },
                    modifier = Modifier.padding(padding),
                )
            } else if (screen == Screen.CALLS) {
                CallsRoute(
                    history = app.history,
                    onPlay = onPlay,
                    onShare = onShare,
                    onBack = { screen = Screen.HOME },
                    modifier = Modifier.padding(padding),
                )
            } else if (screen == Screen.SETTINGS || screen == Screen.DOORBELL) {
                // Also a doorbell deleted while its screen was open: back to the list.
                SettingsRoute(
                    app = app,
                    context = context,
                    config = latest,
                    onChange = ::edit,
                    onRecordingFolderPicked = { uri ->
                        editing?.let {
                            edit(it.copy(recordingFolder = uri.toString()), immediate = true)
                        }
                    },
                    onRestored = {
                        editing = it
                        photoVersion++
                    },
                    onEditDoorbell = {
                        doorbellId = it
                        screen = Screen.DOORBELL
                    },
                    onBack = {
                        screen = Screen.HOME
                        editing = null
                    },
                    modifier = Modifier.padding(padding),
                )
            } else {
                HomeScreen(
                    registration = registration,
                    sipOff = !config.sipEnabled,
                    issues = if (shouldRunService(config)) issues else emptyList(),
                    onFix = onFix,
                    doorbells = config.doorbells,
                    onWatch = {
                        liveId = it
                        screen = Screen.LIVE
                    },
                    photoVersion = photoVersion,
                    sipLed = config.sipLed,
                    cameraLed = config.cameraLed,
                    onCalls = { screen = Screen.CALLS },
                    onSettings = {
                        editing = config
                        screen = Screen.SETTINGS
                    },
                    modifier = Modifier.padding(padding),
                )
            }
        }
    }
}

/** The live view of the doorbell [liveId]; back home if it was deleted meanwhile. */
@Composable
private fun LiveRoute(config: DoorbellConfig, liveId: String?, onClose: () -> Unit) {
    val watched = config.doorbells.firstOrNull { it.id == liveId }
    // The door sensor is read only while this screen is open.
    val doorState by rememberDoorState(
        server = config.haServer,
        token = config.haToken,
        entity = watched?.doorSensor.orEmpty(),
        active = watched != null,
    )
    if (watched != null) {
        LiveScreen(watched, doorState, config.videoInfo, onClose = onClose)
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
    onPhotoChanged: () -> Unit,
    onChange: (DoorbellConfig, immediate: Boolean) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier,
) {
    BackHandler { onBack() }
    DisposableEffect(Unit) { onDispose { settingsSaver.flush() } }
    val scope = rememberCoroutineScope()
    // The home card's own photo: Android's photo picker, no permission needed.
    val pickPhoto = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            if (saveHomePhoto(context, uri, doorbell.id)) {
                onPhotoChanged()
            } else {
                context.toast(R.string.home_photo_failed)
            }
        }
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
        onDelete = {
            onChange(
                config.copy(doorbells = config.doorbells.filter { it.id != doorbell.id }),
                true,
            )
            deleteHomePhoto(context, doorbell.id)
            onBack()
        },
        onBack = onBack,
        modifier = modifier,
    )
}

@Composable
private fun CallsRoute(
    history: CallHistory,
    onPlay: (CallRecord) -> Unit,
    onShare: (CallRecord) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier,
) {
    BackHandler { onBack() }
    val records by history.records.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    CallsScreen(
        records = records,
        photoFile = history::photoFile,
        onPlay = onPlay,
        onShare = onShare,
        onDelete = { id -> scope.launch { history.delete(id) } },
        onPin = { id, pinned -> scope.launch { history.setPinned(id, pinned) } },
        onClear = { scope.launch { history.clear() } },
        onBack = onBack,
        modifier = modifier,
    )
}

/**
 * The settings, with the recordings' folder and the backup. [onRecordingFolderPicked] gets the
 * folder the user chose, once the app may keep using it.
 */
@Composable
private fun SettingsRoute(
    app: DoorBellusApp,
    context: Context,
    config: DoorbellConfig,
    onChange: (DoorbellConfig, immediate: Boolean) -> Unit,
    onRecordingFolderPicked: (Uri) -> Unit,
    onRestored: (DoorbellConfig) -> Unit,
    onEditDoorbell: (doorbellId: String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier,
) {
    BackHandler { onBack() }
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
    val records by app.history.records.collectAsStateWithLifecycle()
    val folder = config.recordingFolder
    val folderName = remember(folder) {
        folder.takeIf { it.isNotBlank() }?.let { folderName(context.contentResolver, it) }
    }
    val backup = rememberBackupRestore(context, app.settings, app.settingsSaver, onRestored)
    BackupRestoreDialogs(backup)
    SettingsScreen(
        config = config,
        onChange = onChange,
        // Recordings from before their size was kept: their file's, if in the app.
        // Kept calls' apart: they don't count towards the limit.
        recordingsBytes = remember(records) {
            records.partition { !it.pinned }.let { (counted, kept) ->
                fun List<CallRecord>.bytes() = sumOf { r ->
                    r.recordingBytes
                        ?: r.recording?.takeUnless(::isDocument)?.let {
                            app.history.recordingFile(it).length()
                        }
                        ?: 0L
                }
                counted.bytes() to kept.bytes()
            }
        },
        folderName = folderName,
        onPickFolder = { pickFolder.launch(PICKER_START) },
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
        backupWorking = backup.working,
        onBackup = backup::requestBackup,
        onRestore = backup::pickRestoreFile,
        onBack = onBack,
        modifier = modifier,
    )
}
