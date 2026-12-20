package io.github.isatten.doorbellus.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.BACKUP_PASSWORD_MIN

/*
 * Settings backup: a section in Settings, and the password dialogs to make a backup and
 * to restore one. The work itself is SettingsViewModel's; choosing the file, BackupRestore.kt's.
 */

/** The Backup section: what it does, and its two buttons; disabled while one is [working]. */
@Composable
internal fun BackupSettings(working: Boolean, onBackup: () -> Unit, onRestore: () -> Unit) {
    Section(stringResource(R.string.section_backup))
    Help(stringResource(R.string.backup_help))
    OutlinedButton(onClick = onBackup, enabled = !working, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.backup_make))
    }
    OutlinedButton(onClick = onRestore, enabled = !working, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.backup_restore))
    }
}

/**
 * Asks for the new backup's password, twice. Both are kept in [dialog], which also says
 * what is wrong with them once [onConfirm] was tried.
 */
@Composable
internal fun BackupPasswordDialog(
    dialog: BackupDialog.Make,
    working: Boolean,
    onPassword: (String) -> Unit,
    onAgain: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val problem = when (dialog.problem) {
        PasswordProblem.SHORT -> stringResource(
            R.string.backup_password_short,
            BACKUP_PASSWORD_MIN,
        )
        PasswordProblem.MISMATCH -> stringResource(R.string.backup_password_mismatch)
        null -> null
    }
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text(stringResource(R.string.backup_make)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.backup_password_help))
                Field(
                    stringResource(R.string.backup_password),
                    dialog.password,
                    password = true,
                    onChange = onPassword,
                )
                Field(
                    stringResource(R.string.backup_password_again),
                    dialog.again,
                    password = true,
                    onChange = onAgain,
                )
                if (dialog.tried &&
                    problem != null
                ) {
                    Text(problem, color = MaterialTheme.colorScheme.error)
                }
                if (working) Text(stringResource(R.string.backup_working))
            }
        },
        confirmButton = {
            TextButton(enabled = !working, onClick = onConfirm) {
                Text(stringResource(R.string.backup_save))
            }
        },
        dismissButton = {
            TextButton(enabled = !working, onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

/** Asks for a chosen backup's password, warning that it replaces every setting. */
@Composable
internal fun RestorePasswordDialog(
    dialog: BackupDialog.Restore,
    working: Boolean,
    onPassword: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text(stringResource(R.string.backup_restore)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.restore_warning))
                Field(
                    stringResource(R.string.backup_password),
                    dialog.password,
                    password = true,
                    onChange = onPassword,
                )
                dialog.error?.let {
                    Text(stringResource(it), color = MaterialTheme.colorScheme.error)
                }
                if (working) Text(stringResource(R.string.restore_working))
            }
        },
        confirmButton = {
            TextButton(enabled = !working && dialog.password.isNotEmpty(), onClick = onConfirm) {
                Text(stringResource(R.string.restore))
            }
        },
        dismissButton = {
            TextButton(enabled = !working, onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
