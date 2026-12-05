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
    onWatch: (DoorbellConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    var host by remember(initial) { mutableStateOf(initial.host) }
    var user by remember(initial) { mutableStateOf(initial.username) }
    var pass by remember(initial) { mutableStateOf(initial.password) }
    var high by remember(initial) { mutableStateOf(initial.highQuality) }
    var listen by remember(initial) { mutableStateOf(initial.listen) }
    val config = DoorbellConfig(host, user, pass, high, listen)

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.doorbell), style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(
            value = host, onValueChange = { host = it },
            label = { Text(stringResource(R.string.doorbell_address)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = user, onValueChange = { user = it },
            label = { Text(stringResource(R.string.username)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = pass, onValueChange = { pass = it },
            label = { Text(stringResource(R.string.password)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        SwitchRow(stringResource(R.string.high_quality), high) { high = it }
        SwitchRow(stringResource(R.string.listen), listen) { listen = it }
        Button(
            onClick = { onWatch(config) },
            enabled = config.isComplete,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.watch_live)) }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
