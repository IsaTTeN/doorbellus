package io.github.isatten.doorbellus.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

/**
 * The file pickers and the password dialogs of [model]'s backup and restore, for as long as
 * Settings is shown. Returns what opens the picker of a backup to restore.
 */
@Composable
internal fun backupRestore(model: SettingsViewModel): () -> Unit {
    val saveAs = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BACKUP_MIME),
        model::saveTo,
    )
    val open = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
        model::opened,
    )
    LaunchedEffect(model.nameToSave) {
        model.nameToSave?.let {
            model.saveAsked()
            saveAs.launch(it)
        }
    }
    when (val dialog = model.dialog) {
        is BackupDialog.Make -> BackupPasswordDialog(
            dialog,
            model.working,
            onPassword = model::typePassword,
            onAgain = model::typeAgain,
            onConfirm = model::backUp,
            onDismiss = model::dismissDialog,
        )
        is BackupDialog.Restore -> RestorePasswordDialog(
            dialog,
            model.working,
            onPassword = model::typePassword,
            onConfirm = model::restore,
            onDismiss = model::dismissDialog,
        )
        null -> Unit
    }
    return {
        model.stopReading()
        open.launch(arrayOf("*/*"))
    }
}
