package io.github.isatten.doorbellus.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.DoorbellConfig

@Composable
fun SettingsScreen(
    initial: DoorbellConfig,
    onSave: (DoorbellConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    var c by remember(initial) { mutableStateOf(initial) }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Section(stringResource(R.string.section_camera))
        Help(stringResource(R.string.camera_help))
        Field(stringResource(R.string.doorbell_address), c.host, KeyboardType.Uri) { c = c.copy(host = it) }
        Field(stringResource(R.string.doorbell_user), c.username) { c = c.copy(username = it) }
        Field(stringResource(R.string.doorbell_password), c.password, password = true) { c = c.copy(password = it) }
        SwitchRow(stringResource(R.string.high_quality), c.highQuality) { c = c.copy(highQuality = it) }
        SwitchRow(stringResource(R.string.listen), c.listen, stringResource(R.string.listen_help)) { c = c.copy(listen = it) }

        Section(stringResource(R.string.section_sip))
        Field(stringResource(R.string.sip_server), c.sipServer, KeyboardType.Uri) { c = c.copy(sipServer = it) }
        Field(stringResource(R.string.sip_user), c.sipUser) { c = c.copy(sipUser = it) }
        Field(stringResource(R.string.password), c.sipPassword, password = true) { c = c.copy(sipPassword = it) }

        Section(stringResource(R.string.section_door))
        Field(stringResource(R.string.dtmf_code), c.dtmfCode, KeyboardType.Phone, password = true) {
            c = c.copy(dtmfCode = it.filter { ch -> ch.isDigit() || ch == '*' || ch == '#' || ch == ',' })
        }

        Button(onClick = { onSave(c) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.save))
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
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password && keyboard == KeyboardType.Text) KeyboardType.Password else keyboard),
        modifier = Modifier.fillMaxWidth(),
    )
}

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
