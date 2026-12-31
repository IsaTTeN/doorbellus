package io.github.isatten.doorbellus.ui

import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.DoorbellConfig

/**
 * The first screen of Settings, as Android's own: the doorbells and every page, in groups,
 * each with what it is set to. Nothing is changed here.
 */
@Composable
internal fun SettingsIndex(
    config: DoorbellConfig,
    scroll: ScrollState,
    onOpenPage: (SettingsPage) -> Unit,
    onEditDoorbell: (id: String) -> Unit,
    onAddDoorbell: () -> Unit,
    onBack: () -> Unit,
) {
    @Composable
    fun Page(page: SettingsPage, summary: String? = null, isError: Boolean = false) =
        IndexRow(page.icon, stringResource(page.title), summary, isError) { onOpenPage(page) }

    SettingsScaffold(stringResource(R.string.settings), onBack, padded = false, scroll) {
        Group(stringResource(R.string.section_doorbells))
        config.doorbells.forEach { doorbell ->
            IndexRow(
                R.drawable.ic_doorbell,
                doorbell.name.ifBlank { stringResource(R.string.default_doorbell_name) },
                if (doorbell.sipCaller.isBlank()) {
                    stringResource(R.string.doorbell_caller_any)
                } else {
                    stringResource(R.string.doorbell_caller_summary, doorbell.sipCaller)
                },
            ) { onEditDoorbell(doorbell.id) }
        }
        IndexRow(
            R.drawable.ic_add,
            stringResource(R.string.add_doorbell),
            onClick = onAddDoorbell,
        )
        Page(
            SettingsPage.HOME_ASSISTANT,
            config.haServer.ifBlank { stringResource(R.string.summary_not_set_up) },
            isError = config.isHaServerInvalid,
        )

        Group(stringResource(R.string.section_calls))
        Page(SettingsPage.SIP, sipSummary(config), isError = config.isSipServerInvalid)
        Page(SettingsPage.TRANSFER, onOff(config.transferEnabled))
        Page(SettingsPage.CALL_DOORBELL, onOff(config.callDoorbellEnabled))
        Page(
            SettingsPage.HISTORY,
            historyDays(config.historyDays) + " · " + stringResource(
                when {
                    config.recordVideo -> R.string.summary_video
                    config.recordsAudio -> R.string.summary_audio
                    config.recordMissed -> R.string.summary_missed
                    else -> R.string.summary_not_recorded
                },
            ),
        )

        Group(stringResource(R.string.section_app))
        Page(
            SettingsPage.INTERFACE,
            stringResource(
                // Android's per-app language, see LanguageChoice.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    R.string.summary_interface_language
                } else {
                    R.string.summary_interface
                },
            ),
        )
        Page(SettingsPage.BACKUP, stringResource(R.string.summary_backup))
        Page(
            SettingsPage.LOGS,
            if (config.remoteLogs && config.isLogServerInvalid) {
                config.logServer
            } else if (config.remoteLogs) {
                stringResource(R.string.summary_logs_sent)
            } else {
                onOff(config.writeLogs)
            },
            isError = config.remoteLogs && config.isLogServerInvalid,
        )
        Page(SettingsPage.ABOUT)
    }
}

@Composable
private fun sipSummary(config: DoorbellConfig): String = when {
    config.isSipServerInvalid -> config.sipServer
    !config.sipEnabled -> stringResource(R.string.summary_off)
    config.sipServer.isBlank() || config.sipUser.isBlank() ->
        stringResource(R.string.summary_not_set_up)
    else -> stringResource(R.string.summary_sip, config.sipUser, config.sipServer)
}

@Composable
private fun onOff(on: Boolean): String =
    stringResource(if (on) R.string.summary_on else R.string.summary_off)

@Composable
private fun Group(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 4.dp)
            .semantics { heading() },
    )
}

/** A row that opens a screen; [isError]: its [summary] is a value that can't be used. */
@Composable
private fun IndexRow(
    @DrawableRes icon: Int,
    title: String,
    summary: String? = null,
    isError: Boolean = false,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = summary?.let {
            {
                if (isError) {
                    Text(
                        stringResource(R.string.summary_invalid, it),
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    Text(it)
                }
            }
        },
        leadingContent = { Icon(painterResource(icon), contentDescription = null) },
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    )
}
