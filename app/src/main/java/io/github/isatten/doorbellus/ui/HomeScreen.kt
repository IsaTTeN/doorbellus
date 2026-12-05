package io.github.isatten.doorbellus.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.sip.RegistrationState

@Composable
fun HomeScreen(
    registration: RegistrationState,
    canWatch: Boolean,
    onWatch: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
        val (text, color) = when (registration) {
            RegistrationState.Registered -> stringResource(R.string.reg_ok) to MaterialTheme.colorScheme.primary
            RegistrationState.Registering -> stringResource(R.string.reg_progress) to MaterialTheme.colorScheme.onSurfaceVariant
            RegistrationState.Unregistered -> stringResource(R.string.reg_none) to MaterialTheme.colorScheme.onSurfaceVariant
            is RegistrationState.Failed -> stringResource(R.string.reg_failed, registration.reason) to MaterialTheme.colorScheme.error
        }
        Text(text, color = color, style = MaterialTheme.typography.bodyLarge)
        Text(
            stringResource(R.string.keep_open_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onWatch, enabled = canWatch, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.watch_live))
        }
        OutlinedButton(onClick = onSettings, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.settings))
        }
    }
}
