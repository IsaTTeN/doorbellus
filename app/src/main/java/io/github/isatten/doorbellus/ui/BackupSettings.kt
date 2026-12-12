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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.BACKUP_PASSWORD_MIN

/*
 * Settings backup (#63): a section in Settings, and the password dialogs to make a backup and
 * to restore one. The work itself is the caller's (MainActivity), as is choosing the file.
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

/** Asks for the new backup's password, twice; [onConfirm] gets it once both match and are long enough. */
@Composable
internal fun BackupPasswordDialog(
    working: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var tried by remember { mutableStateOf(false) }
    val problem = when {
        password.length < BACKUP_PASSWORD_MIN -> stringResource(
            R.string.backup_password_short,
            BACKUP_PASSWORD_MIN,
        )
        password != again -> stringResource(R.string.backup_password_mismatch)
        else -> null
    }
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text(stringResource(R.string.backup_make)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.backup_password_help))
                Field(stringResource(R.string.backup_password), password, password = true) {
                    password = it
                }
                Field(stringResource(R.string.backup_password_again), again, password = true) {
                    again = it
                }
                if (tried && problem != null) Text(problem, color = MaterialTheme.colorScheme.error)
                if (working) Text(stringResource(R.string.backup_working))
            }
        },
        confirmButton = {
            TextButton(enabled = !working, onClick = {
                tried = true
                if (problem == null) onConfirm(password)
            }) { Text(stringResource(R.string.backup_save)) }
        },
        dismissButton = {
            TextButton(enabled = !working, onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

/** Asks for a chosen backup's password, warning that it replaces every setting; [error] after a failed try. */
@Composable
internal fun RestorePasswordDialog(
    working: Boolean,
    error: String?,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text(stringResource(R.string.backup_restore)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.restore_warning))
                Field(stringResource(R.string.backup_password), password, password = true) {
                    password = it
                }
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                if (working) Text(stringResource(R.string.restore_working))
            }
        },
        confirmButton = {
            TextButton(enabled = !working && password.isNotEmpty(), onClick = {
                onConfirm(password)
            }) {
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
