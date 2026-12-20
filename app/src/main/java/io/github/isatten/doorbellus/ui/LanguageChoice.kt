package io.github.isatten.doorbellus.ui

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.LANGUAGE_PHONE
import io.github.isatten.doorbellus.data.chosenLanguage

/*
 * The app's language, apart from the phone's (see AppLanguage.kt): Android's per-app
 * language (Android 13+), kept in our settings too for backups. Older Android versions
 * follow the phone's language only.
 */

/** The languages to choose from, by tag; names in their own language. */
private val LANGUAGES = listOf(LANGUAGE_PHONE to null, "es" to "Español", "en" to "English")

@Composable
internal fun LanguageChoice(onChange: (tag: String) -> Unit) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    var chosen by remember { mutableStateOf(chosenLanguage(context)) }
    ChoiceRow(
        stringResource(R.string.language),
        LANGUAGES.map { it.first },
        chosen,
        onSelect = { tag ->
            chosen = tag
            onChange(tag)
        },
        help = stringResource(R.string.language_help),
    ) { tag ->
        LANGUAGES.first { it.first == tag }.second
            ?: stringResource(R.string.language_system)
    }
}
