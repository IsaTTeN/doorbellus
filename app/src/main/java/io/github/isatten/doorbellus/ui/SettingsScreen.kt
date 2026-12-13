package io.github.isatten.doorbellus.ui

import android.text.format.Formatter
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.history.HISTORY_DAYS_CHOICES
import io.github.isatten.doorbellus.history.KEEP_FOREVER
import io.github.isatten.doorbellus.history.RECORDINGS_IN_APP
import io.github.isatten.doorbellus.history.RECORDING_DAYS_CHOICES
import io.github.isatten.doorbellus.history.RECORDING_SPACE_CHOICES_MB
import io.github.isatten.doorbellus.history.RecordingPlace
import io.github.isatten.doorbellus.history.downloadsAvailable
import io.github.isatten.doorbellus.history.recordingPlace

/**
 * Settings, stored as they are edited (#37): [onChange] gets the whole config after every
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
    /** Settings backup (#63): a backup or restore in progress, and their buttons. */
    backupWorking: Boolean,
    onBackup: () -> Unit,
    onRestore: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = config
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, top = 8.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader(stringResource(R.string.settings), onBack)
        Help(stringResource(R.string.settings_autosave))

        // Doorbells (#17): each one's camera, extension and door code on its own screen.
        Section(stringResource(R.string.section_doorbells))
        c.doorbells.forEach { d -> DoorbellRow(d) { onEditDoorbell(d.id) } }
        OutlinedButton(onClick = onAddDoorbell, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.add_doorbell))
        }

        Section(stringResource(R.string.section_sip))
        SwitchRow(
            stringResource(R.string.sip_enabled),
            c.sipEnabled,
            stringResource(R.string.sip_enabled_help),
        ) {
            onChange(c.copy(sipEnabled = it), true)
        }
        Field(
            stringResource(R.string.sip_server),
            c.sipServer,
            KeyboardType.Uri,
            error = if (c.isSipServerInvalid) stringResource(R.string.sip_server_invalid) else null,
        ) { onChange(c.copy(sipServer = it), false) }
        Help(stringResource(R.string.sip_server_help))
        Field(stringResource(R.string.sip_user), c.sipUser) {
            onChange(c.copy(sipUser = it), false)
        }
        Field(stringResource(R.string.password), c.sipPassword, password = true) {
            onChange(c.copy(sipPassword = it), false)
        }

        // Home Assistant (door sensors): one server for every doorbell, each picks its sensor.
        Section(stringResource(R.string.section_home_assistant))
        Help(stringResource(R.string.home_assistant_help))
        Field(
            stringResource(R.string.ha_server),
            c.haServer,
            KeyboardType.Uri,
            error = if (c.isHaServerInvalid) stringResource(R.string.ha_server_invalid) else null,
        ) { onChange(c.copy(haServer = it), false) }
        Field(stringResource(R.string.ha_token), c.haToken, password = true) {
            onChange(c.copy(haToken = it), false)
        }
        if (c.isHaTokenInClear) Help(stringResource(R.string.ha_token_in_clear))
        // How long the call history keeps calls (#25), and recording them (#49).
        Section(stringResource(R.string.section_history))
        Text(stringResource(R.string.history_days))
        Chips(HISTORY_DAYS_CHOICES, c.historyDays, {
            onChange(c.copy(historyDays = it), true)
        }) { days ->
            if (days == KEEP_FOREVER) {
                stringResource(R.string.history_forever)
            } else {
                pluralStringResource(R.plurals.history_n_days, days, days)
            }
        }
        RecordingSettings(c, recordingsBytes, folderName, onPickFolder, onChange)

        Section(stringResource(R.string.section_interface))
        SwitchRow(
            stringResource(R.string.view_button),
            c.viewButton,
            stringResource(R.string.view_button_help),
        ) {
            onChange(c.copy(viewButton = it), true)
        }
        SwitchRow(
            stringResource(R.string.video_call_icon),
            c.videoCallIcon,
            stringResource(R.string.video_call_icon_help),
        ) {
            onChange(c.copy(videoCallIcon = it), true)
        }
        SwitchRow(
            stringResource(R.string.sip_led),
            c.sipLed,
            stringResource(R.string.sip_led_help),
        ) {
            onChange(c.copy(sipLed = it), true)
        }
        SwitchRow(
            stringResource(R.string.camera_led),
            c.cameraLed,
            stringResource(R.string.camera_led_help),
        ) {
            onChange(c.copy(cameraLed = it), true)
        }
        SwitchRow(
            stringResource(R.string.video_info),
            c.videoInfo,
            stringResource(R.string.video_info_help),
        ) {
            onChange(c.copy(videoInfo = it), true)
        }
        LanguageChoice()

        BackupSettings(backupWorking, onBackup, onRestore)

        Section(stringResource(R.string.section_logs))
        SwitchRow(
            stringResource(R.string.write_logs),
            c.writeLogs,
            stringResource(R.string.write_logs_help),
        ) {
            // No logs, nothing to send.
            onChange(c.copy(writeLogs = it, remoteLogs = c.remoteLogs && it), true)
        }
        SwitchRow(
            stringResource(R.string.remote_logs),
            c.remoteLogs,
            stringResource(R.string.remote_logs_help),
            enabled = c.writeLogs,
        ) {
            onChange(c.copy(remoteLogs = it), true)
        }
        if (c.remoteLogs) {
            Field(
                stringResource(R.string.log_server),
                c.logServer,
                KeyboardType.Uri,
                error = if (c.isLogServerInvalid) {
                    stringResource(R.string.log_server_invalid)
                } else {
                    null
                },
            ) { onChange(c.copy(logServer = it), false) }
        }

        About()
    }
}

/** The installed version, read from the package so it always matches the APK (#58), and the licence. */
@Composable
private fun About() {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val info = remember { context.packageManager.getPackageInfo(context.packageName, 0) }
    Section(stringResource(R.string.section_about))
    Text(stringResource(R.string.about_version, info.versionName.orEmpty(), info.longVersionCode))
    Help(stringResource(R.string.about_license))
    // The links together, without the settings' gap between them.
    Column(Modifier.offset(x = (-12).dp)) {
        TextButton(onClick = {
            uri.openUri(SOURCE_URL)
        }) { Text(stringResource(R.string.about_source)) }
        // Google Play asks for the privacy policy inside the app too, not only on the listing.
        TextButton(onClick = {
            uri.openUri(PRIVACY_URL)
        }) { Text(stringResource(R.string.about_privacy)) }
        TextButton(onClick = { uri.openUri("mailto:$CONTACT_EMAIL") }) {
            Text(stringResource(R.string.about_contact, CONTACT_EMAIL))
        }
    }
}

private const val SOURCE_URL = "https://github.com/IsaTTeN/doorbellus"
private const val PRIVACY_URL = "https://github.com/IsaTTeN/doorbellus/blob/main/PRIVACY.md"
private const val CONTACT_EMAIL = "info@wadomo.com"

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

/** Back arrow and title, at the top of Settings and its sub-screens. */
@Composable
internal fun ScreenHeader(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.offset(x = (-12).dp)) {
        IconButton(onClick = onBack) {
            Icon(
                painterResource(R.drawable.ic_arrow_back),
                contentDescription = stringResource(R.string.back),
            )
        }
        Text(title, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
internal fun Section(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp),
    )
}

@Composable
internal fun Field(
    label: String,
    value: String,
    keyboard: KeyboardType = KeyboardType.Text,
    password: Boolean = false,
    error: String? = null,
    /** Shown under the field when there is no [error], e.g. a character count. */
    supporting: String? = null,
    onChange: (String) -> Unit,
) {
    if (password) {
        SecretField(label, value, keyboard, onChange)
        return
    }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        isError = error != null,
        supportingText = (error ?: supporting)?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * Password-style field with an eye button. Starts hidden every time Settings opens;
 * the eye only changes what is drawn, the keyboard stays in password mode so it
 * learns nothing. Uses the state-based secure field, synced both ways with [value]
 * so the caller can still filter what is typed (DTMF code) and reload settings.
 */
@Composable
private fun SecretField(
    label: String,
    value: String,
    keyboard: KeyboardType,
    onChange: (String) -> Unit,
) {
    var revealed by remember { mutableStateOf(false) }
    val state = rememberTextFieldState(value)
    val latestOnChange by rememberUpdatedState(onChange)
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect { latestOnChange(it) }
    }
    LaunchedEffect(value) {
        if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value)
    }
    OutlinedSecureTextField(
        state = state,
        label = { Text(label) },
        textObfuscationMode = if (revealed) {
            TextObfuscationMode.Visible
        } else {
            TextObfuscationMode.RevealLastTyped
        },
        trailingIcon = {
            IconButton(onClick = { revealed = !revealed }) {
                Icon(
                    painterResource(
                        if (revealed) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
                    ),
                    contentDescription = stringResource(
                        if (revealed) R.string.hide_hidden else R.string.show_hidden,
                    ),
                )
            }
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = if (keyboard == KeyboardType.Text) KeyboardType.Password else keyboard,
            autoCorrectEnabled = false,
        ),
        // The secure field gives its real text to accessibility services even when
        // hidden and "speak passwords" is off (#21). Expose dots instead while hidden,
        // as Android's own password fields do; the field stays marked as a password.
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                if (!revealed) {
                    editableText = AnnotatedString(MASK.repeat(state.text.length))
                }
            },
    )
}

private const val MASK = "\u2022"

/** Short explanation under a section title or a switch. */
@Composable
internal fun Help(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

@Composable
internal fun SwitchRow(
    label: String,
    checked: Boolean,
    help: String? = null,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label)
            if (help != null) Help(help)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

/**
 * Recording answered calls (#49): the voices, or the video with them, where to keep them and
 * for how long. Turning recording on asks first: it may need the other side's consent.
 */
@Composable
private fun RecordingSettings(
    c: DoorbellConfig,
    recordingsBytes: Pair<Long, Long>,
    folderName: String?,
    onPickFolder: () -> Unit,
    onChange: (config: DoorbellConfig, immediate: Boolean) -> Unit,
) {
    var confirm by remember { mutableStateOf<DoorbellConfig?>(null) }
    fun turnOn(next: DoorbellConfig) = if (c.recordsAudio) onChange(next, true) else confirm = next

    // The video records the voices too: the voices' switch then shows on, and greyed.
    SwitchRow(
        stringResource(R.string.record_calls),
        c.recordsAudio,
        stringResource(R.string.record_calls_help),
        enabled = !c.recordVideo,
    ) {
        if (it) turnOn(c.copy(recordCalls = true)) else onChange(c.copy(recordCalls = false), true)
    }
    SwitchRow(
        stringResource(R.string.record_video),
        c.recordVideo,
        stringResource(R.string.record_video_help),
    ) {
        if (it) {
            turnOn(c.copy(recordVideo = true, recordCalls = true))
        } else {
            onChange(c.copy(recordVideo = false), true)
        }
    }
    confirm?.let { next ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(R.string.record_calls)) },
            text = { Text(stringResource(R.string.record_calls_notice)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    onChange(next, true)
                }) { Text(stringResource(R.string.record_calls_turn_on)) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    if (!c.recordsAudio) return

    // Where: the app (the default), Downloads, or a folder from Android's picker.
    Text(stringResource(R.string.recording_folder))
    val place = recordingPlace(c.recordingFolder, downloadsAvailable)
    val places = if (downloadsAvailable) {
        RecordingPlace.entries
    } else {
        listOf(
            RecordingPlace.APP,
            RecordingPlace.FOLDER,
        )
    }
    Chips(places, place, { chosen ->
        when (chosen) {
            RecordingPlace.DOWNLOADS -> onChange(c.copy(recordingFolder = ""), true)
            RecordingPlace.APP -> onChange(c.copy(recordingFolder = RECORDINGS_IN_APP), true)
            RecordingPlace.FOLDER -> onPickFolder()
        }
    }) {
        when (it) {
            RecordingPlace.DOWNLOADS -> stringResource(R.string.recording_place_downloads)
            RecordingPlace.APP -> stringResource(R.string.recording_place_app)
            RecordingPlace.FOLDER -> if (place == RecordingPlace.FOLDER && folderName != null) {
                folderName
            } else {
                stringResource(R.string.recording_place_folder)
            }
        }
    }
    Help(
        when (place) {
            RecordingPlace.DOWNLOADS -> stringResource(R.string.recording_place_downloads_help)
            RecordingPlace.APP -> stringResource(R.string.recording_folder_app)
            RecordingPlace.FOLDER -> if (folderName == null) {
                stringResource(R.string.recording_folder_unavailable)
            } else {
                stringResource(R.string.recording_place_folder_help)
            }
        } + " " + stringResource(R.string.recording_folder_help),
    )

    Text(stringResource(R.string.recording_days))
    Chips(RECORDING_DAYS_CHOICES, c.recordingDays, {
        onChange(c.copy(recordingDays = it), true)
    }) { days ->
        if (days == KEEP_FOREVER) {
            stringResource(R.string.recording_days_never)
        } else {
            pluralStringResource(R.plurals.history_n_days, days, days)
        }
    }
    Help(stringResource(R.string.recording_days_help))

    Text(stringResource(R.string.recording_space))
    Chips(RECORDING_SPACE_CHOICES_MB, c.recordingMaxMb, {
        onChange(c.copy(recordingMaxMb = it), true)
    }) { mb ->
        when {
            mb == 0 -> stringResource(R.string.recording_space_unlimited)
            mb >= 1000 -> "${mb / 1000} GB"
            else -> "$mb MB"
        }
    }
    val context = LocalContext.current
    val (counted, kept) = recordingsBytes
    Help(
        if (kept > 0) {
            stringResource(
                R.string.recording_space_help_kept,
                Formatter.formatShortFileSize(context, counted),
                Formatter.formatShortFileSize(context, kept),
            )
        } else {
            stringResource(
                R.string.recording_space_help,
                Formatter.formatShortFileSize(context, counted),
            )
        },
    )
}

/** One choice among [choices], as a row of chips that scrolls sideways if needed. */
@Composable
internal fun <T> Chips(
    choices: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: @Composable (T) -> String,
) {
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        choices.forEach { choice ->
            FilterChip(selected = choice == selected, onClick = {
                onSelect(choice)
            }, label = { Text(label(choice)) })
        }
    }
}
