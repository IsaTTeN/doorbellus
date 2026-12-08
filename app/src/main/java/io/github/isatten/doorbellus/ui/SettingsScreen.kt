package io.github.isatten.doorbellus.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.ui.graphics.Color
import io.github.isatten.doorbellus.background.ButtonColors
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.DOORBELL_NAME_MAX
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.DoorbellConfig

/**
 * Settings, stored as they are edited (#37): [onChange] gets the whole config after every
 * change, with `immediate` for switches and choices and not for text (stored once typing
 * pauses, see SettingsSaver). There is no Save button: Back, or [onBack], just leaves.
 */
@Composable
fun SettingsScreen(
    initial: DoorbellConfig,
    onChange: (config: DoorbellConfig, immediate: Boolean) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // The stored config is read once: while editing, what is shown leads (the store trims
    // spaces and skips invalid addresses, which must not jump back into a field being typed).
    var c by remember { mutableStateOf(initial) }
    /** Text: stored once typing pauses. */
    fun type(new: DoorbellConfig) {
        if (new == c) return
        c = new
        onChange(new, false)
    }
    /** Switches and choices: stored at once. */
    fun pick(new: DoorbellConfig) {
        if (new == c) return
        c = new
        onChange(new, true)
    }
    // The doorbell's fields edit the first doorbell for now; a list comes next (#17).
    val d = c.doorbell
    fun typeDoorbell(new: Doorbell) = type(c.withDoorbell(new))
    fun pickDoorbell(new: Doorbell) = pick(c.withDoorbell(new))

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, top = 8.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.offset(x = (-12).dp)) {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
            }
            Text(stringResource(R.string.settings), style = MaterialTheme.typography.titleLarge)
        }
        Help(stringResource(R.string.settings_autosave))

        Section(stringResource(R.string.section_camera))
        Help(stringResource(R.string.camera_help))
        Field(stringResource(R.string.doorbell_address), d.host, KeyboardType.Uri) { typeDoorbell(d.copy(host = it)) }
        Field(stringResource(R.string.doorbell_user), d.username) { typeDoorbell(d.copy(username = it)) }
        Field(stringResource(R.string.doorbell_password), d.password, password = true) { typeDoorbell(d.copy(password = it)) }
        SwitchRow(stringResource(R.string.high_quality), d.highQuality) { pickDoorbell(d.copy(highQuality = it)) }
        SwitchRow(stringResource(R.string.listen), d.listen, stringResource(R.string.listen_help)) { pickDoorbell(d.copy(listen = it)) }

        Section(stringResource(R.string.section_sip))
        SwitchRow(stringResource(R.string.sip_enabled), c.sipEnabled, stringResource(R.string.sip_enabled_help)) {
            pick(c.copy(sipEnabled = it))
        }
        Field(
            stringResource(R.string.sip_server), c.sipServer, KeyboardType.Uri,
            error = if (c.isSipServerInvalid) stringResource(R.string.sip_server_invalid) else null,
        ) { type(c.copy(sipServer = it)) }
        Field(stringResource(R.string.sip_user), c.sipUser) { type(c.copy(sipUser = it)) }
        Field(stringResource(R.string.password), c.sipPassword, password = true) { type(c.copy(sipPassword = it)) }

        Section(stringResource(R.string.section_call_notification))
        Field(stringResource(R.string.doorbell_name), d.name) { typeDoorbell(d.copy(name = it.take(DOORBELL_NAME_MAX))) }
        Help(stringResource(R.string.doorbell_name_help))
        SwitchRow(stringResource(R.string.video_call_icon), c.videoCallIcon, stringResource(R.string.video_call_icon_help)) {
            pick(c.copy(videoCallIcon = it))
        }
        ColorChoice(stringResource(R.string.answer_color), c.answerColor) { pick(c.copy(answerColor = it)) }
        ColorChoice(stringResource(R.string.decline_color), c.declineColor) { pick(c.copy(declineColor = it)) }

        Section(stringResource(R.string.section_door))
        Field(stringResource(R.string.dtmf_code), d.dtmfCode, KeyboardType.Phone, password = true) {
            typeDoorbell(d.copy(dtmfCode = it.filter { ch -> ch.isDigit() || ch == '*' || ch == '#' || ch == ',' }))
        }

        Section(stringResource(R.string.section_logs))
        SwitchRow(stringResource(R.string.remote_logs), c.remoteLogs, stringResource(R.string.remote_logs_help)) {
            pick(c.copy(remoteLogs = it))
        }
        if (c.remoteLogs) {
            Field(
                stringResource(R.string.log_server), c.logServer, KeyboardType.Uri,
                error = if (c.isLogServerInvalid) stringResource(R.string.log_server_invalid) else null,
            ) { type(c.copy(logServer = it)) }
        }
    }
}

/** A button colour of the call notification: the system's, or one of [ButtonColors]. */
@Composable
private fun ColorChoice(label: String, selected: String, onSelect: (String) -> Unit) {
    val names = mapOf(
        "" to R.string.color_default,
        "green" to R.string.color_green,
        "blue" to R.string.color_blue,
        "red" to R.string.color_red,
        "orange" to R.string.color_orange,
        "purple" to R.string.color_purple,
        "grey" to R.string.color_grey,
    )
    Column(Modifier.fillMaxWidth()) {
        Text(label)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            names.forEach { (key, name) ->
                FilterChip(
                    selected = selected == key,
                    onClick = { onSelect(key) },
                    label = { Text(stringResource(name)) },
                    leadingIcon = ButtonColors[key]?.let { argb ->
                        { Box(Modifier.size(16.dp).background(Color(argb), CircleShape)) }
                    },
                )
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp),
    )
}

@Composable
private fun Field(
    label: String,
    value: String,
    keyboard: KeyboardType = KeyboardType.Text,
    password: Boolean = false,
    error: String? = null,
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
        supportingText = error?.let { { Text(it) } },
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
        textObfuscationMode = if (revealed) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        trailingIcon = {
            IconButton(onClick = { revealed = !revealed }) {
                Icon(
                    painterResource(if (revealed) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                    contentDescription = stringResource(if (revealed) R.string.hide_hidden else R.string.show_hidden),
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
            .semantics { if (!revealed) editableText = AnnotatedString(MASK.repeat(state.text.length)) },
    )
}

private const val MASK = "\u2022"

/** Short explanation under a section title or a switch. */
@Composable
private fun Help(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, help: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label)
            if (help != null) Help(help)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
