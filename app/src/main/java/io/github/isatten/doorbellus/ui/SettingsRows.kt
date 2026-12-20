package io.github.isatten.doorbellus.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.editableText
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.isatten.doorbellus.R

/*
 * The rows every settings screen is built from: its header, section titles, fields,
 * switches and chips.
 */

/**
 * A settings screen: its title and the Back arrow stay at the top while [content] scrolls,
 * which also stays clear of the keyboard. [padded]: false for rows that take the whole width.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScaffold(
    title: String,
    onBack: () -> Unit,
    padded: Boolean = true,
    scroll: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { insets ->
        val sides = if (padded) 16.dp else 0.dp
        Column(
            Modifier
                .fillMaxSize()
                .padding(insets)
                .consumeWindowInsets(insets)
                .imePadding()
                .verticalScroll(scroll)
                .padding(start = sides, top = 8.dp, end = sides, bottom = 24.dp),
            verticalArrangement = if (padded) Arrangement.spacedBy(12.dp) else Arrangement.Top,
            content = content,
        )
    }
}

/** Back arrow and title, at the top of the call history. */
@Composable
internal fun ScreenHeader(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.offset(x = (-12).dp)) {
        BackButton(onBack)
        Text(title, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(
            painterResource(R.drawable.ic_arrow_back),
            contentDescription = stringResource(R.string.back),
        )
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
    /** In a [password] field, the characters that can be typed. */
    accepts: (Char) -> Boolean = { true },
    onChange: (String) -> Unit,
) {
    if (password) {
        SecretField(label, value, keyboard, accepts, onChange)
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
 * so the caller can still reload settings.
 */
@Composable
private fun SecretField(
    label: String,
    value: String,
    keyboard: KeyboardType,
    accepts: (Char) -> Boolean,
    onChange: (String) -> Unit,
) {
    var revealed by remember { mutableStateOf(false) }
    // Not rememberTextFieldState: Android would keep the password with the screen's state.
    val state = remember { TextFieldState(value) }
    // What was typed and has not come back as [value] yet: with fast typing it comes back
    // late, and putting it in the field then would undo the letters typed since.
    val typed = remember { mutableListOf<String>() }
    val latestOnChange by rememberUpdatedState(onChange)
    LaunchedEffect(state) {
        snapshotFlow { state.text.toString() }.collect {
            typed += it
            latestOnChange(it)
        }
    }
    LaunchedEffect(value) {
        val echo = typed.indexOf(value)
        if (echo >= 0) {
            repeat(echo + 1) { typed.removeAt(0) }
        } else {
            typed.clear()
            if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value)
        }
    }
    OutlinedSecureTextField(
        state = state,
        label = { Text(label) },
        inputTransformation = {
            val accepted = asCharSequence().filter(accepts)
            if (accepted.length != length) replace(0, length, accepted)
        },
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
        // hidden and "speak passwords" is off. Expose dots instead while hidden,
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

/** A switch and what it does; the whole row turns it on and off. */
@Composable
internal fun SwitchRow(
    label: String,
    checked: Boolean,
    help: String? = null,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(checked, enabled, Role.Switch, onValueChange = onChange)
            .alpha(if (enabled) 1f else 0.5f)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label)
            if (help != null) Help(help)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** One choice among [choices]: the row shows the one made, and opens a dialog to change it. */
@Composable
internal fun <T> ChoiceRow(
    title: String,
    choices: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    help: String? = null,
    label: @Composable (T) -> String,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) { open = true }
            .heightIn(min = 48.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(title)
        Text(
            label(selected),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        if (help != null) Help(help)
    }
    if (!open) return
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                choices.forEach { choice ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectable(choice == selected, role = Role.RadioButton) {
                                open = false
                                onSelect(choice)
                            }
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        RadioButton(selected = choice == selected, onClick = null)
                        Text(label(choice), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) }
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
