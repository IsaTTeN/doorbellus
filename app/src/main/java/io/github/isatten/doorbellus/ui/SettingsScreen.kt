package io.github.isatten.doorbellus.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.data.EXTENSIONS_MAX
import io.github.isatten.doorbellus.data.EXTENSION_NAME_MAX
import io.github.isatten.doorbellus.data.HouseExtension
import io.github.isatten.doorbellus.history.HISTORY_DAYS_CHOICES
import io.github.isatten.doorbellus.history.KEEP_FOREVER
import io.github.isatten.doorbellus.sip.isExtensionNumber

/**
 * Settings, stored as they are edited: [onChange] gets the whole config after every
 * change, with `immediate` for switches and choices and not for text (stored once typing
 * pauses, see SettingsSaver). There is no Save button: Back, or [onBack], just leaves.
 *
 * [config] is what is being edited, held by the caller for this screen and the doorbell
 * screen alike, so neither reads back a value still waiting to be stored.
 */
@Composable
fun SettingsScreen(
    config: DoorbellConfig,
    onChange: (config: DoorbellConfig, immediate: Boolean) -> Unit,
    /** What the recordings take now, those counted towards the limit and the kept calls'; the chosen folder's name (null: none, or unreadable). */
    recordingsBytes: Pair<Long, Long>,
    folderName: String?,
    onPickFolder: () -> Unit,
    onEditDoorbell: (id: String) -> Unit,
    onAddDoorbell: () -> Unit,
    /** Settings backup: a backup or restore in progress, and their buttons. */
    backupWorking: Boolean,
    onBackup: () -> Unit,
    onRestore: () -> Unit,
    onLanguage: (tag: String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, top = 8.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader(stringResource(R.string.settings), onBack)
        Help(stringResource(R.string.settings_autosave))
        DoorbellsSettings(config.doorbells, onEditDoorbell, onAddDoorbell)
        SipSettings(config, onChange)
        TransferSettings(config, onChange)
        HomeAssistantSettings(config, onChange)
        HistorySettings(config, onChange)
        RecordingSettings(config, recordingsBytes, folderName, onPickFolder, onChange)
        InterfaceSettings(config, onChange)
        LanguageChoice(onLanguage)
        BackupSettings(backupWorking, onBackup, onRestore)
        LogSettings(config, onChange)
        About()
    }
}

/** Doorbells: each one's camera, extension and door code on its own screen. */
@Composable
private fun DoorbellsSettings(
    doorbells: List<Doorbell>,
    onEditDoorbell: (id: String) -> Unit,
    onAddDoorbell: () -> Unit,
) {
    Section(stringResource(R.string.section_doorbells))
    doorbells.forEach { doorbell -> DoorbellRow(doorbell) { onEditDoorbell(doorbell.id) } }
    OutlinedButton(onClick = onAddDoorbell, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.add_doorbell))
    }
}

@Composable
private fun SipSettings(
    config: DoorbellConfig,
    onChange: (config: DoorbellConfig, immediate: Boolean) -> Unit,
) {
    Section(stringResource(R.string.section_sip))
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
    Section(stringResource(R.string.section_transfer))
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
    Section(stringResource(R.string.section_home_assistant))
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
    Section(stringResource(R.string.section_history))
    Text(stringResource(R.string.history_days))
    Chips(HISTORY_DAYS_CHOICES, config.historyDays, {
        onChange(config.copy(historyDays = it), true)
    }) { days ->
        if (days == KEEP_FOREVER) {
            stringResource(R.string.history_forever)
        } else {
            pluralStringResource(R.plurals.history_n_days, days, days)
        }
    }
}

/** The interface's switches; the language choice follows, in [LanguageChoice]. */
@Composable
private fun InterfaceSettings(
    config: DoorbellConfig,
    onChange: (config: DoorbellConfig, immediate: Boolean) -> Unit,
) {
    Section(stringResource(R.string.section_interface))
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
    Section(stringResource(R.string.section_logs))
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
    }
}

/** A doorbell in the Settings list: its name and the extension it calls from. */
@Composable
private fun DoorbellRow(doorbell: Doorbell, onClick: () -> Unit) {
    OutlinedCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    doorbell.name.ifBlank {
                        stringResource(R.string.default_doorbell_name)
                    },
                    style = MaterialTheme.typography.titleSmall,
                )
                Help(
                    if (doorbell.sipCaller.isBlank()) {
                        stringResource(R.string.doorbell_caller_any)
                    } else {
                        stringResource(R.string.doorbell_caller_summary, doorbell.sipCaller)
                    },
                )
            }
            Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null)
        }
    }
}
