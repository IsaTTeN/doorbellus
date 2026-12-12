package io.github.isatten.doorbellus

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.isatten.doorbellus.background.BackgroundIssue
import io.github.isatten.doorbellus.background.CallNotifications
import io.github.isatten.doorbellus.background.CallService
import io.github.isatten.doorbellus.background.backgroundIssues
import io.github.isatten.doorbellus.background.shouldRunService
import io.github.isatten.doorbellus.data.BackupException
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.data.backupFileName
import io.github.isatten.doorbellus.data.chooseLanguage
import io.github.isatten.doorbellus.data.deleteHomePhoto
import io.github.isatten.doorbellus.data.homePhotoFile
import io.github.isatten.doorbellus.data.makeBackup
import io.github.isatten.doorbellus.data.newDoorbellId
import io.github.isatten.doorbellus.data.readBackupFile
import io.github.isatten.doorbellus.data.restoreBackup
import io.github.isatten.doorbellus.data.saveHomePhoto
import io.github.isatten.doorbellus.data.uniqueDoorbellName
import io.github.isatten.doorbellus.data.withAppLanguage
import io.github.isatten.doorbellus.history.CallRecord
import io.github.isatten.doorbellus.history.FOLDER_ACCESS
import io.github.isatten.doorbellus.history.PICKER_START
import io.github.isatten.doorbellus.history.documentExists
import io.github.isatten.doorbellus.history.downloadsAvailable
import io.github.isatten.doorbellus.history.folderName
import io.github.isatten.doorbellus.history.isDocument
import io.github.isatten.doorbellus.history.recordingMime
import io.github.isatten.doorbellus.history.saveToDownloads
import io.github.isatten.doorbellus.home.rememberDoorState
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.ui.BackupPasswordDialog
import io.github.isatten.doorbellus.ui.CallsScreen
import io.github.isatten.doorbellus.ui.DoorbellScreen
import io.github.isatten.doorbellus.ui.HomeScreen
import io.github.isatten.doorbellus.ui.LiveScreen
import io.github.isatten.doorbellus.ui.RestorePasswordDialog
import io.github.isatten.doorbellus.ui.SettingsScreen
import io.github.isatten.doorbellus.ui.theme.DoorBellusTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class Screen { Home, Settings, Doorbell, Live, Calls }

/**
 * Home, settings and live view. Never shown over the lock screen (settings hold passwords):
 * calls have their own screen, CallActivity.
 */
class MainActivity : ComponentActivity() {
    private val app get() = application as DoorBellusApp
    private var issues by mutableStateOf(emptyList<BackgroundIssue>())

    /** Local network access last time we looked; null before the first look. */
    private var localNetworkGranted: Boolean? = null

    /** The "Allow" button of the local network card: ask again, or settings once Android won't. */
    private val localNetwork =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted && !shouldShowRequestPermissionRationale(LOCAL_NETWORK)) {
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", packageName, null),
                    ),
                )
            }
            updateIssues()
        }

    override fun onStart() {
        super.onStart()
        // Android may cut the app's network while it is in the background.
        app.engine.refresh()
    }

    override fun onStop() {
        app.settingsSaver.flush() // e.g. Home pressed in the middle of typing in Settings
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        updateIssues() // the user may come back from the system settings
    }

    override fun attachBaseContext(newBase: Context) =
        super.attachBaseContext(withAppLanguage(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Wait for the doorbell in the background whenever there is a SIP account. Starting
        // a foreground service is allowed now, while this screen is visible.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.settings.config.map(::shouldRunService).distinctUntilChanged().collect {
                    CallService.startIfConfigured(this@MainActivity, it)
                }
            }
        }
        // A call while the app is open: show its screen.
        lifecycleScope.launch {
            // STARTED, not RESUMED: the service rings from the app (no heads-up) whenever it
            // is visible, also under a dialog or in split screen.
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.engine.call.collect {
                    if (it is CallState.Incoming || it is CallState.Active) {
                        startActivity(CallActivity.intent(this@MainActivity))
                    }
                }
            }
        }

        setContent {
            DoorBellusTheme {
                val config by app.settings.config.collectAsStateWithLifecycle(initialValue = null)
                val registration by app.engine.registration.collectAsStateWithLifecycle()
                val call by app.engine.call.collectAsStateWithLifecycle()
                var screen by remember { mutableStateOf(Screen.Home) }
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

                val permissions = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions(),
                ) { updateIssues() }
                LaunchedEffect(Unit) { permissions.launch(runtimePermissions()) }

                // The call screen takes over: close the live view (it holds its own RTSP stream).
                LaunchedEffect(call) {
                    if (call != CallState.Idle && screen == Screen.Live) {
                        screen = Screen.Home
                    }
                }

                val cfg = config ?: return@DoorBellusTheme
                when (screen) {
                    Screen.Live -> {
                        val watched = cfg.doorbells.firstOrNull { it.id == liveId }
                        // The door sensor is read only while this screen is open.
                        val doorState by rememberDoorState(
                            server = cfg.haServer,
                            token = cfg.haToken,
                            entity = watched?.doorSensor.orEmpty(),
                            active = watched != null,
                        )
                        if (watched != null) {
                            LiveScreen(watched, doorState, cfg.videoInfo, onClose = {
                                screen = Screen.Home
                            })
                        } else {
                            LaunchedEffect(Unit) { screen = Screen.Home } // deleted meanwhile
                        }
                    }

                    else -> Scaffold(Modifier.fillMaxSize()) { padding ->
                        val e = editing ?: cfg
                        val doorbell = e.doorbells.firstOrNull { it.id == doorbellId }
                        if (screen == Screen.Doorbell && doorbell != null) {
                            BackHandler { screen = Screen.Settings }
                            DisposableEffect(Unit) { onDispose { app.settingsSaver.flush() } }
                            val scope = rememberCoroutineScope()
                            // The home card's own photo: Android's photo picker, no permission needed.
                            val pickPhoto = rememberLauncherForActivityResult(
                                ActivityResultContracts.PickVisualMedia(),
                            ) { uri ->
                                if (uri == null) return@rememberLauncherForActivityResult
                                scope.launch {
                                    if (saveHomePhoto(this@MainActivity, uri, doorbell.id)) {
                                        photoVersion++
                                    } else {
                                        Toast.makeText(
                                            this@MainActivity,
                                            R.string.home_photo_failed,
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    }
                                }
                            }
                            val hasPhoto = remember(doorbell.id, photoVersion) {
                                homePhotoFile(this@MainActivity, doorbell.id).exists()
                            }
                            DoorbellScreen(
                                config = e,
                                doorbell = doorbell,
                                onChange = ::edit,
                                hasHomePhoto = hasPhoto,
                                onPickHomePhoto = {
                                    pickPhoto.launch(
                                        PickVisualMediaRequest(
                                            ActivityResultContracts.PickVisualMedia.ImageOnly,
                                        ),
                                    )
                                },
                                onDelete = {
                                    edit(
                                        e.copy(
                                            doorbells = e.doorbells.filter { it.id != doorbell.id },
                                        ),
                                        immediate = true,
                                    )
                                    deleteHomePhoto(this@MainActivity, doorbell.id)
                                    screen = Screen.Settings
                                },
                                onBack = { screen = Screen.Settings },
                                modifier = Modifier.padding(padding),
                            )
                        } else if (screen == Screen.Calls) {
                            BackHandler { screen = Screen.Home }
                            val records by app.history.records.collectAsStateWithLifecycle()
                            val scope = rememberCoroutineScope()
                            CallsScreen(
                                records = records,
                                photoFile = app.history::photoFile,
                                onPlay = ::play,
                                onShare = ::share,
                                onDelete = { id -> scope.launch { app.history.delete(id) } },
                                onPin = { id, pinned ->
                                    scope.launch { app.history.setPinned(id, pinned) }
                                },
                                onClear = { scope.launch { app.history.clear() } },
                                onBack = { screen = Screen.Home },
                                modifier = Modifier.padding(padding),
                            )
                        } else if (screen == Screen.Settings || screen == Screen.Doorbell) {
                            fun leave() {
                                screen = Screen.Home
                                editing = null
                            }
                            BackHandler { leave() }
                            // Whatever is still waiting is stored on leaving, however that happens.
                            DisposableEffect(Unit) { onDispose { app.settingsSaver.flush() } }
                            // The recordings' folder (#49): Android's picker, and access kept across restarts.
                            val pickFolder = rememberLauncherForActivityResult(
                                ActivityResultContracts.OpenDocumentTree(),
                            ) { uri ->
                                if (uri == null) return@rememberLauncherForActivityResult
                                try {
                                    contentResolver.takePersistableUriPermission(uri, FOLDER_ACCESS)
                                    editing?.let {
                                        edit(
                                            it.copy(recordingFolder = uri.toString()),
                                            immediate = true,
                                        )
                                    }
                                } catch (ex: SecurityException) {
                                    Log.e(
                                        "DoorBellus",
                                        "No lasting access to the chosen folder",
                                        ex,
                                    )
                                    Toast.makeText(
                                        this,
                                        R.string.folder_not_usable,
                                        Toast.LENGTH_LONG,
                                    ).show()
                                }
                            }
                            val records by app.history.records.collectAsStateWithLifecycle()
                            val folder = e.recordingFolder
                            val folderName = remember(folder) {
                                folder.takeIf {
                                    it.isNotBlank()
                                }?.let { folderName(contentResolver, it) }
                            }
                            // Settings backup (#63): the password, then the file (and back for a restore).
                            val scope = rememberCoroutineScope()
                            var backupAsking by remember { mutableStateOf(false) }
                            var backupWorking by remember { mutableStateOf(false) }
                            var pendingBackup by remember { mutableStateOf<ByteArray?>(null) }
                            var restoreFile by remember { mutableStateOf<ByteArray?>(null) }
                            var restoreError by remember { mutableStateOf<String?>(null) }
                            // Android 9 can't write to Downloads directly: the user picks where.
                            val saveBackupAs = rememberLauncherForActivityResult(
                                ActivityResultContracts.CreateDocument(BACKUP_MIME),
                            ) { uri ->
                                val bytes = pendingBackup
                                pendingBackup = null
                                if (uri == null || bytes == null) {
                                    return@rememberLauncherForActivityResult
                                }
                                scope.launch {
                                    val saved = withContext(Dispatchers.IO) {
                                        runCatching {
                                            contentResolver.openOutputStream(uri, "w")!!.use {
                                                it.write(bytes)
                                            }
                                        }.isSuccess
                                    }
                                    toast(
                                        if (saved) {
                                            R.string.backup_saved_there
                                        } else {
                                            R.string.backup_failed
                                        },
                                    )
                                }
                            }
                            val openBackup = rememberLauncherForActivityResult(
                                ActivityResultContracts.OpenDocument(),
                            ) { uri ->
                                if (uri == null) return@rememberLauncherForActivityResult
                                scope.launch {
                                    restoreError = null
                                    restoreFile = withContext(Dispatchers.IO) {
                                        runCatching {
                                            contentResolver.openInputStream(
                                                uri,
                                            )!!.use(::readBackupFile)
                                        }.getOrNull()
                                    }
                                    if (restoreFile == null) toast(R.string.restore_unreadable)
                                }
                            }
                            if (backupAsking) {
                                BackupPasswordDialog(
                                    working = backupWorking,
                                    onConfirm = { password ->
                                        backupWorking = true
                                        scope.launch {
                                            app.settingsSaver.settle() // the last edits go in too
                                            val made = runCatching {
                                                makeBackup(
                                                    this@MainActivity,
                                                    app.settings,
                                                    password.toCharArray(),
                                                )
                                            }
                                            val bytes = made.getOrNull()
                                            val name = backupFileName(
                                                SimpleDateFormat(
                                                    "yyyy-MM-dd_HH-mm",
                                                    Locale.US,
                                                ).format(Date()),
                                            )
                                            when {
                                                bytes == null -> {
                                                    Log.e(
                                                        "DoorBellus",
                                                        "Backup failed",
                                                        made.exceptionOrNull(),
                                                    )
                                                    toast(R.string.backup_failed)
                                                }
                                                downloadsAvailable -> {
                                                    val saved = withContext(Dispatchers.IO) {
                                                        runCatching {
                                                            saveToDownloads(
                                                                contentResolver,
                                                                name,
                                                                BACKUP_MIME,
                                                            ) {
                                                                it.write(bytes)
                                                            }
                                                        }
                                                    }
                                                    saved.exceptionOrNull()?.let {
                                                        Log.e("DoorBellus", "Backup not saved", it)
                                                    }
                                                    toast(
                                                        if (saved.isSuccess) {
                                                            R.string.backup_saved
                                                        } else {
                                                            R.string.backup_failed
                                                        },
                                                    )
                                                }
                                                else -> {
                                                    pendingBackup = bytes
                                                    saveBackupAs.launch(name)
                                                }
                                            }
                                            backupWorking = false
                                            backupAsking = false
                                        }
                                    },
                                    onDismiss = { backupAsking = false },
                                )
                            }
                            if (restoreFile != null) {
                                RestorePasswordDialog(
                                    working = backupWorking,
                                    error = restoreError,
                                    onConfirm = { password ->
                                        val file = restoreFile ?: return@RestorePasswordDialog
                                        backupWorking = true
                                        scope.launch {
                                            // The backup replaces everything.
                                            app.settingsSaver.discard()
                                            try {
                                                val language = restoreBackup(
                                                    this@MainActivity,
                                                    app.settings,
                                                    file,
                                                    password.toCharArray(),
                                                )
                                                editing = app.settings.config.first()
                                                photoVersion++
                                                restoreFile = null
                                                toast(R.string.restored)
                                                // Last: a new language recreates this screen.
                                                language?.let {
                                                    chooseLanguage(this@MainActivity, it)
                                                }
                                            } catch (ex: BackupException) {
                                                restoreError = getString(
                                                    when (ex.reason) {
                                                        BackupException.Reason.WRONG_PASSWORD ->
                                                            R.string.restore_wrong_password
                                                        BackupException.Reason.TOO_NEW ->
                                                            R.string.restore_too_new
                                                        BackupException.Reason.NOT_A_BACKUP ->
                                                            R.string.restore_not_a_backup
                                                    },
                                                )
                                            } catch (ex: Exception) {
                                                Log.e("DoorBellus", "Restore failed", ex)
                                                restoreError =
                                                    getString(R.string.restore_not_a_backup)
                                            }
                                            backupWorking = false
                                        }
                                    },
                                    onDismiss = { restoreFile = null },
                                )
                            }
                            SettingsScreen(
                                config = e,
                                onChange = ::edit,
                                // Recordings from before their size was kept: their file's, if in the app.
                                // Kept calls' apart: they don't count towards the limit (#83).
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
                                onEditDoorbell = {
                                    doorbellId = it
                                    screen = Screen.Doorbell
                                },
                                onAddDoorbell = {
                                    val name = uniqueDoorbellName(
                                        getString(R.string.default_doorbell_name),
                                        e.doorbells,
                                    )
                                    val added = Doorbell(id = newDoorbellId(), name = name)
                                    edit(e.withDoorbell(added), immediate = true)
                                    doorbellId = added.id
                                    screen = Screen.Doorbell
                                },
                                backupWorking = backupWorking,
                                onBackup = { backupAsking = true },
                                onRestore = { openBackup.launch(arrayOf("*/*")) },
                                onBack = { leave() },
                                modifier = Modifier.padding(padding),
                            )
                        } else {
                            HomeScreen(
                                registration = registration,
                                sipOff = !cfg.sipEnabled,
                                issues = if (shouldRunService(cfg)) issues else emptyList(),
                                onFix = ::fix,
                                doorbells = cfg.doorbells,
                                onWatch = {
                                    liveId = it
                                    screen = Screen.Live
                                },
                                photoVersion = photoVersion,
                                sipLed = cfg.sipLed,
                                cameraLed = cfg.cameraLed,
                                onCalls = { screen = Screen.Calls },
                                onSettings = {
                                    editing = cfg
                                    screen = Screen.Settings
                                },
                                modifier = Modifier.padding(padding),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    /**
     * Opens a call's recording in the system's player (#49): from the chosen folder, or from
     * the app's own storage through its FileProvider.
     */
    private fun play(record: CallRecord) {
        val uri = recordingUri(record) ?: return
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, recordingMime(record.recordingVideo))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.no_player, Toast.LENGTH_LONG).show()
        }
    }

    /** Sends a call's recording with the app the user picks (Signal, mail...). */
    private fun share(record: CallRecord) {
        val uri = recordingUri(record) ?: return
        val send = Intent(Intent.ACTION_SEND)
            .setType(recordingMime(record.recordingVideo))
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, getString(R.string.share_recording)))
    }

    /**
     * Where another app can read a call's recording: in the chosen folder, or in the app's own
     * storage through its FileProvider. Null, with a message, if it was deleted from its folder.
     */
    private fun recordingUri(record: CallRecord): Uri? {
        val name = record.recording ?: return null
        if (!isDocument(name)) {
            return FileProvider.getUriForFile(
                this,
                "$packageName.files",
                app.history.recordingFile(name),
            )
        }
        if (documentExists(contentResolver, name)) return Uri.parse(name)
        Toast.makeText(this, R.string.recording_missing, Toast.LENGTH_LONG).show()
        return null
    }

    private fun runtimePermissions(): Array<String> = buildList {
        if (Build.VERSION.SDK_INT >= ANDROID_17) add(LOCAL_NETWORK)
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }.toTypedArray()

    /**
     * Rechecks what blocks background calls. When local network access has just been granted
     * (dialog or system settings), registers again at once: until now every packet was refused.
     */
    private fun updateIssues() {
        val granted = Build.VERSION.SDK_INT < ANDROID_17 ||
            ContextCompat.checkSelfPermission(this, LOCAL_NETWORK) ==
            PackageManager.PERMISSION_GRANTED
        if (localNetworkGranted == false && granted) app.engine.refresh(networkChanged = true)
        localNetworkGranted = granted
        issues = currentIssues(granted)
    }

    private fun currentIssues(localNetworkAllowed: Boolean): List<BackgroundIssue> =
        backgroundIssues(
            localNetworkAllowed = localNetworkAllowed,
            notificationsAllowed = NotificationManagerCompat.from(this).areNotificationsEnabled() &&
                !CallNotifications(this).callsChannelBlocked(),
            fullScreenAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
                getSystemService(NotificationManager::class.java).canUseFullScreenIntent(),
            batteryUnrestricted = getSystemService(
                PowerManager::class.java,
            ).isIgnoringBatteryOptimizations(packageName),
        )

    /** Opens the system screen that fixes [issue]. */
    private fun fix(issue: BackgroundIssue) {
        val packageUri = Uri.fromParts("package", packageName, null)
        val intent = when (issue) {
            BackgroundIssue.LOCAL_NETWORK_OFF -> {
                localNetwork.launch(LOCAL_NETWORK)
                return
            }

            BackgroundIssue.NOTIFICATIONS_OFF -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)

            BackgroundIssue.FULL_SCREEN_OFF -> if (Build.VERSION.SDK_INT >=
                Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            ) {
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri)
            } else {
                // Never needed below 14.
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
            }

            // Allowed on Google Play for apps that keep their own connection for calls
            // because push (FCM) cannot reach them, as here (Asterisk on the home network).
            BackgroundIssue.BATTERY_OPTIMIZED -> Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                packageUri,
            )
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Log.w("DoorBellus", "No settings screen for $issue", e)
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
        }
    }

    private companion object {
        const val ANDROID_17 = 37

        /** Android 17+, runtime ("nearby devices"): without it the home network is blocked. */
        const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
    }
}

/** A backup file has no standard type: any file, named `.doorbellus`. */
private const val BACKUP_MIME = "application/octet-stream"
