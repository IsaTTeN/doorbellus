package io.github.isatten.doorbellus.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.data.EXTENSIONS_MAX
import io.github.isatten.doorbellus.data.EXTENSION_NAME_MAX
import io.github.isatten.doorbellus.data.HouseExtension
import io.github.isatten.doorbellus.data.OFFLINE_ALERT_CHOICES
import io.github.isatten.doorbellus.history.HISTORY_DAYS_CHOICES
import io.github.isatten.doorbellus.history.KEEP_FOREVER
import io.github.isatten.doorbellus.log.LogServerCheck
import io.github.isatten.doorbellus.log.checkLogServer
import io.github.isatten.doorbellus.sip.isExtensionNumber
import kotlinx.coroutines.launch

/** A page of Settings, opened from its index. The names are kept: see NavigationViewModel. */
internal enum class SettingsPage(
    @param:StringRes val title: Int,
    @param:DrawableRes val icon: Int,
) {
    HOME_ASSISTANT(R.string.section_home_assistant, R.drawable.ic_home),
    SIP(R.string.section_sip, R.drawable.ic_call),
    TRANSFER(R.string.section_transfer, R.drawable.ic_phone_forwarded),
    CALL_DOORBELL(R.string.section_call_doorbell, R.drawable.ic_call_doorbell),
    HISTORY(R.string.section_history_recording, R.drawable.ic_history),
    INTERFACE(R.string.section_interface, R.drawable.ic_tune),
    BACKUP(R.string.section_backup, R.drawable.ic_save),
    LOGS(R.string.section_logs, R.drawable.ic_bug_report),
    ABOUT(R.string.section_about, R.drawable.ic_info),
}

/**
 * Settings: an index ([SettingsIndex]) or the [page] open from it. Stored as they are edited:
 * [onChange] gets the whole config after every change, with `immediate` for switches and
 * choices and not for text (stored once typing pauses, see SettingsSaver). There is no Save
 * button: Back, or [onBack], just leaves the page or, from the index, Settings.
 *
 * [config] is what is being edited, held by the caller for this screen and the doorbell
 * screen alike, so neither reads back a value still waiting to be stored.
 */
@Composable
internal fun SettingsScreen(
    page: SettingsPage?,
    config: DoorbellConfig,
    onChange: (config: DoorbellConfig, immediate: Boolean) -> Unit,
    /** What the recordings take now, those counted towards the limit and the kept calls'; the chosen folder's name (null: none, or unreadable). */
    recordingsBytes: Pair<Long, Long>,
    folderName: String?,
    onPickFolder: () -> Unit,
    onOpenPage: (SettingsPage) -> Unit,
    onEditDoorbell: (id: String) -> Unit,
    onAddDoorbell: () -> Unit,
    /** Settings backup: a backup or restore in progress, and their buttons. */
    backupWorking: Boolean,
    onBackup: () -> Unit,
    onRestore: () -> Unit,
    onLanguage: (tag: String) -> Unit,
    onBack: () -> Unit,
) {
    val indexScroll = rememberScrollState() // here, so Back from a page finds it as it was
    if (page == null) {
        SettingsIndex(config, indexScroll, onOpenPage, onEditDoorbell, onAddDoorbell, onBack)
        return
    }
    SettingsScaffold(stringResource(page.title), onBack) {
        when (page) {
            SettingsPage.HOME_ASSISTANT -> HomeAssistantSettings(config, onChange)
            SettingsPage.SIP -> SipSettings(config, onChange)
            SettingsPage.TRANSFER -> TransferSettings(config, onChange)
            SettingsPage.CALL_DOORBELL -> CallDoorbellSettings(config, onChange)
            SettingsPage.HISTORY -> {
                HistorySettings(config, onChange)
                Section(stringResource(R.string.section_recording))
                RecordingSettings(config, recordingsBytes, folderName, onPickFolder, onChange)
            }
            SettingsPage.INTERFACE -> {
                InterfaceSettings(config, onChange)
                LanguageChoice(onLanguage)
            }
            SettingsPage.BACKUP -> BackupSettings(backupWorking, onBackup, onRestore)
            SettingsPage.LOGS -> LogSettings(config, onChange)
            SettingsPage.ABOUT -> About()
        }
    }
}

@Composable
private fun SipSettings(
    config: DoorbellConfig,
    onChange: (config: DoorbellConfig, immediate: Boolean) -> Unit,
) {
    SwitchRow(
        stringResource(R.string.sip_enabled),
        config.sipEnabled,
        stringResource(R.string.sip_enabled_help),
    ) {
        onChange(config.copy(sipEnabled = it), true)
    }
    Field(
        stringResource(R.string.sip_server),
        config.sipServer,
        KeyboardType.Uri,
        error = if (config.isSipServerInvalid) {
            stringResource(
                R.string.sip_server_invalid,
            )
        } else {
            null
        },
    ) { onChange(config.copy(sipServer = it), false) }
    Help(stringResource(R.string.sip_server_help))
    Field(stringResource(R.string.sip_user), config.sipUser) {
        onChange(config.copy(sipUser = it), false)
    }
    Field(stringResource(R.string.password), config.sipPassword, password = true) {
        onChange(config.copy(sipPassword = it), false)
    }
    ChoiceRow(
        stringResource(R.string.offline_alert),
        OFFLINE_ALERT_CHOICES,
        config.offlineAlertMinutes,
        onSelect = { onChange(config.copy(offlineAlertMinutes = it), true) },
        help = stringResource(R.string.offline_alert_help),
    ) { minutes ->
        if (minutes == 0) {
            stringResource(R.string.offline_alert_never)
        } else {
            pluralStringResource(R.plurals.offline_alert_minutes, minutes, minutes)
        }
    }
}

/** Calling a doorbell from its live view (#143): on by default, with what it needs. */
@Composable
private fun CallDoorbellSettings(
    config: DoorbellConfig,
    onChange: (config: DoorbellConfig, immediate: Boolean) -> Unit,
) {
    SwitchRow(
        stringResource(R.string.call_doorbell_enabled),
        config.callDoorbellEnabled,
        stringResource(R.string.call_doorbell_enabled_help),
    ) {
        onChange(config.copy(callDoorbellEnabled = it), true)
    }
}

/**
 * The house extensions a call can be transferred to (#119): a name and an extension each,
 * typed in place. The call screen offers only the complete ones ([DoorbellConfig.transferTargets]).
 */
@Composable
private fun TransferSettings(
    config: DoorbellConfig,
    onChange: (config: DoorbellConfig, immediate: Boolean) -> Unit,
) {
    SwitchRow(
        stringResource(R.string.transfer_enabled),
        config.transferEnabled,
        stringResource(R.string.transfer_enabled_help),
    ) {
        onChange(config.copy(transferEnabled = it), true)
    }
    // Off, the extensions stay stored but out of the way.
    if (!config.transferEnabled) return
    Help(stringResource(R.string.transfer_help))
    val extensions = config.houseExtensions
    fun changed(list: List<HouseExtension>, immediate: Boolean) =
        onChange(config.copy(houseExtensions = list), immediate)
    extensions.forEachIndexed { i, extension ->
        ExtensionRow(
            extension = extension,
            isThisPhone = extension.number.isNotBlank() &&
                extension.number.trim().equals(config.sipUser.trim(), ignoreCase = true),
            onChange = { edited ->
                changed(extensions.mapIndexed { j, e -> if (j == i) edited else e }, false)
            },
            onRemove = { changed(extensions.filterIndexed { j, _ -> j != i }, true) },
        )
    }
    if (extensions.size < EXTENSIONS_MAX) {
        OutlinedButton(
            onClick = { changed(extensions + HouseExtension(), true) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.add_extension)) }
    }
}

/** One house extension: its name and number, and a button to remove it. */
@Composable
private fun ExtensionRow(
    extension: HouseExtension,
    isThisPhone: Boolean,
    onChange: (HouseExtension) -> Unit,
    onRemove: () -> Unit,
) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(start = 12.dp, top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Field(
                    stringResource(R.string.extension_name),
                    extension.name,
                    supporting = "${extension.name.length}/$EXTENSION_NAME_MAX",
                ) { onChange(extension.copy(name = it.take(EXTENSION_NAME_MAX))) }
                val number = extension.number
                Field(
                    stringResource(R.string.extension_number),
                    number,
                    KeyboardType.Phone,
                    error = if (number.isNotBlank() && !isExtensionNumber(number)) {
                        stringResource(R.string.extension_number_invalid)
                    } else {
                        null
                    },
                    supporting = when {
                        isThisPhone -> stringResource(R.string.extension_is_this_phone)
                        !extension.isComplete -> stringResource(R.string.extension_incomplete)
                        else -> null
                    },
                ) { onChange(extension.copy(number = it)) }
            }
            IconButton(onClick = onRemove) {
                Icon(
                    painterResource(R.drawable.ic_delete),
                    contentDescription = stringResource(
                        R.string.remove_extension,
                        extension.name.ifBlank { extension.number },
                    ),
                )
            }
        }
    }
}

/** Home Assistant (door sensors): one server for every doorbell, each picks its sensor. */
@Composable
private fun HomeAssistantSettings(
    config: DoorbellConfig,
    onChange: (config: DoorbellConfig, immediate: Boolean) -> Unit,
) {
    Help(stringResource(R.string.home_assistant_help))
    Field(
        stringResource(R.string.ha_server),
        config.haServer,
        KeyboardType.Uri,
        error = if (config.isHaServerInvalid) stringResource(R.string.ha_server_invalid) else null,
    ) { onChange(config.copy(haServer = it), false) }
    Field(stringResource(R.string.ha_token), config.haToken, password = true) {
        onChange(config.copy(haToken = it), false)
    }
    if (config.isHaTokenInClear) Help(stringResource(R.string.ha_token_in_clear))
}

/** How long the call history keeps calls; recording them follows, in [RecordingSettings]. */
@Composable
private fun HistorySettings(
    config: DoorbellConfig,
    onChange: (config: DoorbellConfig, immediate: Boolean) -> Unit,
) {
    ChoiceRow(
        stringResource(R.string.history_days),
        HISTORY_DAYS_CHOICES,
        config.historyDays,
        onSelect = { onChange(config.copy(historyDays = it), true) },
    ) { historyDays(it) }
}

/** How long calls are kept, to show. */
@Composable
internal fun historyDays(days: Int): String = if (days == KEEP_FOREVER) {
    stringResource(R.string.history_forever)
} else {
    pluralStringResource(R.plurals.history_n_days, days, days)
}

/** The interface's switches; the language choice follows, in [LanguageChoice]. */
@Composable
private fun InterfaceSettings(
    config: DoorbellConfig,
    onChange: (config: DoorbellConfig, immediate: Boolean) -> Unit,
) {
    SwitchRow(
        stringResource(R.string.view_button),
        config.viewButton,
        stringResource(R.string.view_button_help),
    ) {
        onChange(config.copy(viewButton = it), true)
    }
    SwitchRow(
        stringResource(R.string.video_call_icon),
        config.videoCallIcon,
        stringResource(R.string.video_call_icon_help),
    ) {
        onChange(config.copy(videoCallIcon = it), true)
    }
    SwitchRow(
        stringResource(R.string.sip_led),
        config.sipLed,
        stringResource(R.string.sip_led_help),
    ) {
        onChange(config.copy(sipLed = it), true)
    }
    SwitchRow(
        stringResource(R.string.camera_led),
        config.cameraLed,
        stringResource(R.string.camera_led_help),
    ) {
        onChange(config.copy(cameraLed = it), true)
    }
    SwitchRow(
        stringResource(R.string.video_info),
        config.videoInfo,
        stringResource(R.string.video_info_help),
    ) {
        onChange(config.copy(videoInfo = it), true)
    }
}

/** Writing logs, and sending them to the user's server: only while they are written. */
@Composable
private fun LogSettings(
    config: DoorbellConfig,
    onChange: (config: DoorbellConfig, immediate: Boolean) -> Unit,
) {
    SwitchRow(
        stringResource(R.string.write_logs),
        config.writeLogs,
        stringResource(R.string.write_logs_help),
    ) {
        // No logs, nothing to send.
        onChange(config.copy(writeLogs = it, remoteLogs = config.remoteLogs && it), true)
    }
    SwitchRow(
        stringResource(R.string.remote_logs),
        config.remoteLogs,
        stringResource(R.string.remote_logs_help),
        enabled = config.writeLogs,
    ) {
        onChange(config.copy(remoteLogs = it), true)
    }
    if (config.remoteLogs) {
        Field(
            stringResource(R.string.log_server),
            config.logServer,
            KeyboardType.Uri,
            error = if (config.isLogServerInvalid) {
                stringResource(R.string.log_server_invalid)
            } else {
                null
            },
        ) { onChange(config.copy(logServer = it), false) }
        LogServerTest(config.logServer, enabled = !config.isLogServerInvalid)
    }
}

/** "Test connection": sends one line to [server] and shows what happened. */
@Composable
private fun LogServerTest(server: String, enabled: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // A new address forgets the last answer.
    var result by remember(server) { mutableStateOf<LogServerCheck?>(null) }
    var testing by remember(server) { mutableStateOf(false) }
    OutlinedButton(
        onClick = {
            testing = true
            result = null
            scope.launch {
                result = checkLogServer(context, server)
                testing = false
            }
        },
        enabled = enabled && !testing && server.isNotBlank(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(if (testing) R.string.log_server_testing else R.string.log_server_test))
    }
    result?.let { check ->
        Text(
            when (check) {
                LogServerCheck.Connected -> stringResource(R.string.log_server_connected)
                LogServerCheck.Invalid -> stringResource(R.string.log_server_invalid)
                is LogServerCheck.Unreachable ->
                    stringResource(R.string.log_server_unreachable, check.server)
                is LogServerCheck.HttpError ->
                    stringResource(R.string.log_server_http_error, check.status)
            },
            color = if (check == LogServerCheck.Connected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.error
            },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
