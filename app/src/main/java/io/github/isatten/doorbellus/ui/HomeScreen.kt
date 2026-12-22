package io.github.isatten.doorbellus.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.background.BackgroundIssue
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.sip.RegistrationState

@Composable
fun HomeScreen(
    registration: RegistrationState,
    sipOff: Boolean,
    issues: List<BackgroundIssue>,
    onFix: (BackgroundIssue) -> Unit,
    /** Their live view opens from here: one button for one doorbell, a card each for several. */
    doorbells: List<Doorbell>,
    onWatch: (doorbellId: String) -> Unit,
    /** Changes when a doorbell's own photo is picked, so its card shows the new one. */
    photoVersion: Int,
    /** Whether to show the SIP connection LED, and each card's camera LED (Settings). */
    sipLed: Boolean,
    cameraLed: Boolean,
    onCalls: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val status = @Composable {
        Status(registration, sipOff, issues, onFix, doorbells.size, sipLed)
    }
    val buttons = @Composable {
        OutlinedButton(onClick = onCalls, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.call_history))
        }
        OutlinedButton(onClick = onSettings, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.settings))
        }
    }
    val cards = @Composable { LiveCards(doorbells, photoVersion, cameraLed, onWatch) }
    // Centred, and scrolling when it does not fit (large text, several warnings): nothing is
    // ever out of reach. On a wide screen (the phone in landscape) the doorbells' cards go
    // beside the rest, as large as the height allows.
    BoxWithConstraints(modifier.fillMaxSize()) {
        val height = maxHeight
        if (maxWidth > maxHeight && maxWidth >= WIDE_MIN) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CentredScroll(height, Modifier.weight(1f)) {
                    status()
                    buttons()
                }
                if (doorbells.isNotEmpty()) {
                    Box(
                        Modifier.weight(1.4f).padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) { cards() }
                }
            }
        } else {
            CentredScroll(height, Modifier.padding(horizontal = 24.dp)) {
                status()
                cards()
                buttons()
            }
        }
    }
}

/** Below [WIDE_MIN] the screen keeps one column, also in landscape. */
private val WIDE_MIN = 560.dp

/**
 * [content] in a column at least [height] tall, centred in it, that scrolls when it is taller.
 * 24 dp above and below, inside the scroll.
 */
@Composable
private fun CentredScroll(
    height: Dp,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .verticalScroll(rememberScrollState())
            .heightIn(min = height)
            .padding(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

/** The logo, whether the doorbells will ring, and what stops them from ringing. */
@Composable
private fun Status(
    registration: RegistrationState,
    sipOff: Boolean,
    issues: List<BackgroundIssue>,
    onFix: (BackgroundIssue) -> Unit,
    doorbells: Int,
    sipLed: Boolean,
) {
    // The logo as the title; its name changes colour with the theme (values-night).
    Image(painterResource(R.drawable.logo_doorbellus), stringResource(R.string.app_name))
    val (text, color) = when {
        // Switched off in Settings: say so, not "not configured".
        sipOff -> stringResource(R.string.reg_off) to MaterialTheme.colorScheme.onSurfaceVariant
        else -> registrationText(registration, doorbells)
    }
    // The LED on the left and as much room on the right: the text is centred under the title.
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (sipLed) {
            StatusLed(connected = !sipOff && registration == RegistrationState.Registered)
        }
        Text(
            text,
            color = color,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f, fill = false).padding(horizontal = 8.dp),
        )
        if (sipLed) Spacer(Modifier.size(18.dp))
    }
    if (!sipOff && registration == RegistrationState.Registered && issues.isEmpty()) {
        Text(
            pluralStringResource(R.plurals.background_ok, doorbells.coerceAtLeast(1)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
    issues.forEach { IssueCard(it, onFix = { onFix(it) }) }
}

@Composable
private fun registrationText(registration: RegistrationState, doorbells: Int) =
    when (registration) {
        RegistrationState.Registered -> pluralStringResource(
            R.plurals.reg_ok,
            doorbells.coerceAtLeast(1),
        ) to
            MaterialTheme.colorScheme.primary
        RegistrationState.Registering -> stringResource(R.string.reg_progress) to
            MaterialTheme.colorScheme.onSurfaceVariant
        RegistrationState.Unregistered -> stringResource(R.string.reg_none) to
            MaterialTheme.colorScheme.onSurfaceVariant
        is RegistrationState.Failed -> stringResource(R.string.reg_failed, registration.reason) to
            MaterialTheme.colorScheme.error
    }

/** Something that stops the doorbell from ringing with the app closed, and its fix. */
@Composable
private fun IssueCard(issue: BackgroundIssue, onFix: () -> Unit) {
    val (text, action) = when (issue) {
        BackgroundIssue.LOCAL_NETWORK_OFF ->
            R.string.issue_local_network to
                R.string.fix_local_network
        BackgroundIssue.NOTIFICATIONS_OFF ->
            R.string.issue_notifications to
                R.string.fix_notifications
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
