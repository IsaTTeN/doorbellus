package io.github.isatten.doorbellus.ui

import android.app.LocaleManager
import android.os.Build
import android.os.LocaleList
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.isatten.doorbellus.R

/*
 * The app's language, apart from the phone's: Android's per-app language (Android 13+),
 * the same one as in the system's app settings. Android keeps it, not our settings, so it
 * isn't in backups. Older Android versions follow the phone's language only.
 */

/** The languages the app has, by tag; "" follows the phone. Names in their own language. */
private val LANGUAGES = listOf("" to null, "es" to "Español", "en" to "English")

@Composable
internal fun LanguageChoice() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val locales = remember { context.getSystemService(LocaleManager::class.java) }
    var chosen by remember {
        val tag = locales.applicationLocales.get(0)?.language.orEmpty()
        mutableStateOf(LANGUAGES.firstOrNull { it.first == tag }?.first ?: "")
    }
    Text(stringResource(R.string.language))
    // Android recreates the screens in the new language.
    Chips(LANGUAGES.map { it.first }, chosen, { tag ->
        chosen = tag
        locales.applicationLocales = if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
    }) { tag -> LANGUAGES.first { it.first == tag }.second ?: stringResource(R.string.language_system) }
    Help(stringResource(R.string.language_help))
}
