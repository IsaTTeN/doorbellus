package io.github.isatten.doorbellus.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.data.BackupException
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.data.DoorbellSettings
import io.github.isatten.doorbellus.data.SettingsSaver
import io.github.isatten.doorbellus.data.backupFileName
import io.github.isatten.doorbellus.data.chooseLanguage
import io.github.isatten.doorbellus.data.makeBackup
import io.github.isatten.doorbellus.data.readBackupFile
import io.github.isatten.doorbellus.data.restoreBackup
import io.github.isatten.doorbellus.history.downloadsAvailable
import io.github.isatten.doorbellus.history.saveToDownloads
import io.github.isatten.doorbellus.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The settings backup, while the Settings screen is open: the password, then the file (and
 * back for a restore). Get it with [rememberBackupRestore] and show [BackupRestoreDialogs].
 */
internal class BackupRestore(
    private val context: Context,
    private val settings: DoorbellSettings,
    private val settingsSaver: SettingsSaver,
    private val scope: CoroutineScope,
    private val onRestored: State<(DoorbellConfig) -> Unit>,
) {
    /** A backup or restore is being made, after its password was given. */
    var working by mutableStateOf(false)
        private set

    /** The backup's password is being asked for. */
    var asking by mutableStateOf(false)
        private set

    /** The restore's password is being asked for. */
    val restoring: Boolean get() = restoreFile != null

    /** Why the last restore failed, to show with its password. */
    var restoreError by mutableStateOf<String?>(null)
        private set

    private var restoreFile by mutableStateOf<ByteArray?>(null)
    private var pendingBackup by mutableStateOf<ByteArray?>(null)

    // Registered by [rememberBackupRestore], which needs this object to answer them.
    internal lateinit var saveAs: ActivityResultLauncher<String>
    internal lateinit var open: ActivityResultLauncher<Array<String>>

    /** Asks for the backup's password, then makes it. */
    fun requestBackup() {
        asking = true
    }

    /** Asks for the backup file, then its password. */
    fun pickRestoreFile() = open.launch(arrayOf("*/*"))

    fun dismissBackup() {
        asking = false
    }

    fun dismissRestore() {
        restoreFile = null
    }

    fun backUp(password: String) {
        working = true
        scope.launch {
            settingsSaver.settle() // the last edits go in too
            val made = runCatching { makeBackup(context, settings, password.toCharArray()) }
            val bytes = made.getOrNull()
            val name =
                backupFileName(SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date()))
            when {
                bytes == null -> {
                    Log.e(TAG, "Backup failed", made.exceptionOrNull())
                    context.toast(R.string.backup_failed)
                }
                downloadsAvailable -> {
                    val saved = withContext(Dispatchers.IO) {
                        runCatching {
                            saveToDownloads(context.contentResolver, name, BACKUP_MIME) {
                                it.write(bytes)
                            }
                        }
                    }
                    saved.exceptionOrNull()?.let { Log.e(TAG, "Backup not saved", it) }
                    context.toast(
                        if (saved.isSuccess) R.string.backup_saved else R.string.backup_failed,
                    )
                }
                else -> {
                    pendingBackup = bytes
                    saveAs.launch(name)
                }
            }
            working = false
            asking = false
        }
    }

    /** Android 9 can't write to Downloads directly: the user picked where. */
    fun saveTo(uri: Uri?) {
        val bytes = pendingBackup
        pendingBackup = null
        if (uri == null || bytes == null) return
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri, "w")!!.use { it.write(bytes) }
                }.isSuccess
            }
            context.toast(if (saved) R.string.backup_saved_there else R.string.backup_failed)
        }
    }

    fun opened(uri: Uri?) {
        if (uri == null) return
        scope.launch {
            restoreError = null
            restoreFile = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)!!.use(::readBackupFile)
                }.getOrNull()
            }
            if (restoreFile == null) context.toast(R.string.restore_unreadable)
        }
    }

    fun restore(password: String) {
        val file = restoreFile ?: return
        working = true
        scope.launch {
            try {
                // Once it opens, the backup replaces everything: a waiting edit too.
                val language = restoreBackup(
                    context,
                    settings,
                    file,
                    password.toCharArray(),
                    onOpened = settingsSaver::discard,
                )
                // Restored: the rest happens even if the screen closes meanwhile, the
                // backup's language included.
                withContext(NonCancellable) {
                    val restored = settings.config.first()
                    onRestored.value(restored)
                    restoreFile = null
                    context.toast(R.string.restored)
                    // Last: a new language can recreate this screen.
                    language?.let { chooseLanguage(context, it) }
                }
            } catch (e: BackupException) {
                restoreError = context.getString(
                    when (e.reason) {
                        BackupException.Reason.WRONG_PASSWORD -> R.string.restore_wrong_password
                        BackupException.Reason.TOO_NEW -> R.string.restore_too_new
                        BackupException.Reason.NOT_A_BACKUP -> R.string.restore_not_a_backup
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Restore failed", e)
                restoreError = context.getString(R.string.restore_not_a_backup)
            }
            working = false
        }
    }
}

/**
 * The backup and restore of the settings, for as long as the calling screen is shown.
 * [onRestored] gets the restored settings, before the screen says so and before a restored
 * language recreates it.
 */
@Composable
internal fun rememberBackupRestore(
    context: Context,
    settings: DoorbellSettings,
    settingsSaver: SettingsSaver,
    onRestored: (DoorbellConfig) -> Unit,
): BackupRestore {
    val scope = rememberCoroutineScope()
    val restored = rememberUpdatedState(onRestored)
    val state = remember { BackupRestore(context, settings, settingsSaver, scope, restored) }
    state.saveAs = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BACKUP_MIME),
        state::saveTo,
    )
    state.open = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
        state::opened,
    )
    return state
}

/** The password dialogs of [state]'s backup and restore, when they are asked for. */
@Composable
internal fun BackupRestoreDialogs(state: BackupRestore) {
    if (state.asking) {
        BackupPasswordDialog(
            working = state.working,
            onConfirm = state::backUp,
            onDismiss = state::dismissBackup,
        )
    }
    if (state.restoring) {
        RestorePasswordDialog(
            working = state.working,
            error = state.restoreError,
            onConfirm = state::restore,
            onDismiss = state::dismissRestore,
        )
    }
}

/** A backup file has no standard type: any file, named `.doorbellus`. */
private const val BACKUP_MIME = "application/octet-stream"
