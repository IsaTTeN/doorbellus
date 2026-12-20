package io.github.isatten.doorbellus.ui

import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.data.BACKUP_PASSWORD_MIN
import io.github.isatten.doorbellus.data.BackupException
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.data.DoorbellSettings
import io.github.isatten.doorbellus.data.SettingsSaver
import io.github.isatten.doorbellus.data.backupFileName
import io.github.isatten.doorbellus.data.chooseLanguage
import io.github.isatten.doorbellus.data.makeBackup
import io.github.isatten.doorbellus.data.readBackupFile
import io.github.isatten.doorbellus.data.restoreBackup
import io.github.isatten.doorbellus.history.CallHistory
import io.github.isatten.doorbellus.history.CallRecord
import io.github.isatten.doorbellus.history.downloadsAvailable
import io.github.isatten.doorbellus.history.isDocument
import io.github.isatten.doorbellus.history.saveToDownloads
import io.github.isatten.doorbellus.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What Settings does besides editing: the backup, its restore and the app's language. Their
 * work runs in the ViewModel's scope and their dialogs' state lives here, so a turn of the
 * phone neither stops them nor loses what was typed. Nothing is kept for when Android stops
 * the process: the dialogs hold passwords.
 *
 * [context] is the application's. [toast] shows a string resource. [onRestored] gets the restored settings, before the screen
 * says so and before a restored language recreates it.
 */
internal class SettingsViewModel(
    private val context: Context,
    private val settings: DoorbellSettings,
    private val settingsSaver: SettingsSaver,
    private val history: CallHistory,
    private val toast: (text: Int) -> Unit,
    private val onRestored: (DoorbellConfig) -> Unit,
) : ViewModel() {
    /** The open dialog of the backup or the restore; null: none. */
    var dialog by mutableStateOf<BackupDialog?>(null)
        private set

    /** A backup or restore is being made, after its password was given. */
    var working by mutableStateOf(false)
        private set

    /** A backup waiting for the user to pick where to save it (Android 9): its file name. */
    var nameToSave by mutableStateOf<String?>(null)
        private set

    private var pendingBackup: ByteArray? = null
    private var reading: Job? = null

    /** What the recordings take: those counted towards the limit, and the kept calls'. */
    val recordingsBytes: StateFlow<Pair<Long, Long>> = history.records
        .map { records ->
            val (kept, counted) = records.partition { it.pinned }
            counted.sumOf(::recordingBytes) to kept.sumOf(::recordingBytes)
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), 0L to 0L)

    /** A recording from before its size was kept: its file's, if in the app. */
    private fun recordingBytes(call: CallRecord): Long = call.recordingBytes
        ?: call.recording?.takeUnless(::isDocument)?.let { history.recordingFile(it).length() }
        ?: 0L

    /** Asks for the backup's password, then [backUp] makes it. */
    fun requestBackup() {
        if (!working) dialog = BackupDialog.Make()
    }

    /** The password typed in the open [dialog]; also while [working], for the next try. */
    fun typePassword(text: String) {
        dialog = when (val open = dialog) {
            is BackupDialog.Make -> open.copy(password = text)
            is BackupDialog.Restore -> open.copy(password = text)
            null -> null
        }
    }

    /** The new backup's password, typed again. */
    fun typeAgain(text: String) {
        (dialog as? BackupDialog.Make)?.let { dialog = it.copy(again = text) }
    }

    fun dismissDialog() {
        if (!working) dialog = null
    }

    /** Makes the backup, or has the dialog say what is wrong with the password. */
    fun backUp() {
        val asked = dialog as? BackupDialog.Make ?: return
        if (working) return
        if (asked.problem != null) {
            dialog = asked.copy(tried = true)
            return
        }
        working = true
        viewModelScope.launch {
            settingsSaver.settle() // the last edits go in too
            val made =
                runCatching { makeBackup(context, settings, asked.password.toCharArray()) }
            val bytes = made.getOrNull()
            val name =
                backupFileName(SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date()))
            when {
                bytes == null -> {
                    Log.e(TAG, "Backup failed", made.exceptionOrNull())
                    toast(R.string.backup_failed)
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
                    toast(if (saved.isSuccess) R.string.backup_saved else R.string.backup_failed)
                }
                else -> {
                    pendingBackup = bytes
                    nameToSave = name
                }
            }
            working = false
            dialog = null
        }
    }

    /** The picker for [nameToSave] is open: not to be opened again. */
    fun saveAsked() {
        nameToSave = null
    }

    /** Android 9 can't write to Downloads directly: the user picked where. */
    fun saveTo(uri: Uri?) {
        val bytes = pendingBackup
        pendingBackup = null
        if (uri == null) return
        if (bytes == null) { // Android stopped the process while the picker was open
            toast(R.string.backup_failed)
            return
        }
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri, "w")!!.use { it.write(bytes) }
                }.isSuccess
            }
            toast(if (saved) R.string.backup_saved_there else R.string.backup_failed)
        }
    }

    /**
     * Forgets a backup file still being read (a slow one, from the cloud): another is being
     * picked, or Settings left. Its password must not be asked for then.
     */
    fun stopReading() {
        reading?.cancel()
        reading = null
    }

    /** The backup file to restore was picked: asks for its password, then [restore]. */
    fun opened(uri: Uri?) {
        if (uri == null) return
        stopReading()
        reading = viewModelScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)!!.use(::readBackupFile)
                }.getOrNull()
            }
            when {
                file == null -> toast(R.string.restore_unreadable)
                dialog == null -> dialog = BackupDialog.Restore(file)
            }
        }
    }

    fun restore() {
        val asked = dialog as? BackupDialog.Restore ?: return
        if (working) return
        working = true
        viewModelScope.launch {
            try {
                // Once it opens, the backup replaces everything: a waiting edit too.
                val language = restoreBackup(
                    context,
                    settings,
                    asked.file,
                    asked.password.toCharArray(),
                    onOpened = settingsSaver::discard,
                )
                // Restored: the rest happens even if the app closes meanwhile, the
                // backup's language included.
                withContext(NonCancellable) {
                    onRestored(settings.config.first())
                    dialog = null
                    toast(R.string.restored)
                    // Last: a new language can recreate this screen.
                    language?.let { chooseLanguage(context, it) }
                }
            } catch (e: BackupException) {
                restoreFailed(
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
                restoreFailed(R.string.restore_not_a_backup)
            }
            working = false
        }
    }

    /** Says why, and keeps what was typed meanwhile. */
    private fun restoreFailed(@StringRes why: Int) {
        (dialog as? BackupDialog.Restore)?.let { dialog = it.copy(error = why) }
    }

    fun setLanguage(tag: String) {
        viewModelScope.launch {
            settings.saveLanguage(tag) // stored first: the new language recreates the screens
            chooseLanguage(context, tag)
        }
    }
}

/** A dialog of the settings backup, with what is typed in it: never saved nor logged. */
internal sealed interface BackupDialog {
    /** Asks for a new backup's password, twice. */
    class Make(
        val password: String = "",
        val again: String = "",
        /** Save was pressed: now it says what is wrong with the password. */
        val tried: Boolean = false,
    ) : BackupDialog {
        /** Why [password] can't be used; null: it can. */
        val problem: PasswordProblem?
            get() = when {
                password.length < BACKUP_PASSWORD_MIN -> PasswordProblem.SHORT
                password != again -> PasswordProblem.MISMATCH
                else -> null
            }

        fun copy(
            password: String = this.password,
            again: String = this.again,
            tried: Boolean = this.tried,
        ) = Make(password, again, tried)
    }

    /** Asks for the password of the backup [file], already read. */
    class Restore(
        val file: ByteArray,
        val password: String = "",
        /** Why the last try failed. */
        @param:StringRes val error: Int? = null,
    ) : BackupDialog {
        fun copy(password: String = this.password, error: Int? = this.error) =
            Restore(file, password, error)
    }
}

internal enum class PasswordProblem { SHORT, MISMATCH }

/** A backup file has no standard type: any file, named `.doorbellus`. */
internal const val BACKUP_MIME = "application/octet-stream"
