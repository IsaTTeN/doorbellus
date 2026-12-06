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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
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
        Field(stringResource(R.string.doorbell_address), c.host, KeyboardType.Uri) { c = c.copy(host = it) }
        Field(stringResource(R.string.username), c.username) { c = c.copy(username = it) }
        Field(stringResource(R.string.password), c.password, password = true) { c = c.copy(password = it) }
        SwitchRow(stringResource(R.string.high_quality), c.highQuality) { c = c.copy(highQuality = it) }
        SwitchRow(stringResource(R.string.listen), c.listen) { c = c.copy(listen = it) }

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
    // Hidden fields start hidden every time the screen opens; the eye only changes
    // what is drawn, the keyboard stays in password mode so it learns nothing.
    var revealed by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (password && !revealed) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (password) {
            {
                IconButton(onClick = { revealed = !revealed }) {
                    Icon(
                        painterResource(if (revealed) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                        contentDescription = stringResource(if (revealed) R.string.hide_hidden else R.string.show_hidden),
                    )
                }
            }
        } else null,
        keyboardOptions = KeyboardOptions(keyboardType = if (password && keyboard == KeyboardType.Text) KeyboardType.Password else keyboard),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
