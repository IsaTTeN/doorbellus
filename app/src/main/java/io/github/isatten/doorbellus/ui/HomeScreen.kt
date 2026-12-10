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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.TextButton
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.Doorbell
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import io.github.isatten.doorbellus.background.BackgroundIssue
import io.github.isatten.doorbellus.sip.RegistrationState

@Composable
fun HomeScreen(
    registration: RegistrationState,
    sipOff: Boolean,
    issues: List<BackgroundIssue>,
    onFix: (BackgroundIssue) -> Unit,
    /** Their live view opens from here: one button for one doorbell, a card each for several (#17). */
    doorbells: List<Doorbell>,
    onWatch: (doorbellId: String) -> Unit,
    onCalls: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
        val (text, color) = when {
            // Switched off in Settings: say so, not "not configured" (#24).
            sipOff -> stringResource(R.string.reg_off) to MaterialTheme.colorScheme.onSurfaceVariant
            else -> registrationText(registration, doorbells.size)
        }
        Text(text, color = color, style = MaterialTheme.typography.bodyLarge)
        if (!sipOff && registration == RegistrationState.Registered && issues.isEmpty()) {
            Text(
                pluralStringResource(R.plurals.background_ok, doorbells.size.coerceAtLeast(1)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        issues.forEach { IssueCard(it, onFix = { onFix(it) }) }
        if (doorbells.size <= 1) {
            val only = doorbells.firstOrNull()
            Button(
                onClick = { only?.let { onWatch(it.id) } },
                enabled = only?.isCameraComplete == true,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.watch_live))
            }
        } else {
            Text(
                stringResource(R.string.watch_live),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            doorbells.forEach { d -> LiveCard(d) { onWatch(d.id) } }
        }
        OutlinedButton(onClick = onCalls, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.call_history))
        }
        OutlinedButton(onClick = onSettings, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.settings))
        }
    }
}

@Composable
private fun registrationText(registration: RegistrationState, doorbells: Int) = when (registration) {
    RegistrationState.Registered -> pluralStringResource(R.plurals.reg_ok, doorbells.coerceAtLeast(1)) to MaterialTheme.colorScheme.primary
    RegistrationState.Registering -> stringResource(R.string.reg_progress) to MaterialTheme.colorScheme.onSurfaceVariant
    RegistrationState.Unregistered -> stringResource(R.string.reg_none) to MaterialTheme.colorScheme.onSurfaceVariant
    is RegistrationState.Failed -> stringResource(R.string.reg_failed, registration.reason) to MaterialTheme.colorScheme.error
}

/** A doorbell to watch live; disabled, and saying so, while its camera is not set up. */
@Composable
private fun LiveCard(doorbell: Doorbell, onClick: () -> Unit) {
    ElevatedCard(onClick = onClick, enabled = doorbell.isCameraComplete, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_videocam), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                Text(doorbell.name.ifBlank { stringResource(R.string.default_doorbell_name) }, style = MaterialTheme.typography.titleMedium)
                if (!doorbell.isCameraComplete) {
                    Text(
                        stringResource(R.string.camera_not_set),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null)
        }
    }
}

/** Something that stops the doorbell from ringing with the app closed, and its fix. */
@Composable
private fun IssueCard(issue: BackgroundIssue, onFix: () -> Unit) {
    val (text, action) = when (issue) {
        BackgroundIssue.LOCAL_NETWORK_OFF -> R.string.issue_local_network to R.string.fix_local_network
        BackgroundIssue.NOTIFICATIONS_OFF -> R.string.issue_notifications to R.string.fix_notifications
        BackgroundIssue.FULL_SCREEN_OFF -> R.string.issue_full_screen to R.string.fix_full_screen
        BackgroundIssue.BATTERY_OPTIMIZED -> R.string.issue_battery to R.string.fix_battery
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 4.dp)) {
            Text(
                stringResource(text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            TextButton(onClick = onFix, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(action))
            }
        }
    }
}
