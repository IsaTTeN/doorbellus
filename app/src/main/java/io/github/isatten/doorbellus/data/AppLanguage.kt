package io.github.isatten.doorbellus.data

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/*
 * The app's language. A language chosen in Settings is Android's per-app language
 * (Android 13+, also in the system's app settings) and is kept in our settings too, so a
 * backup carries it. Following the phone, the app takes the phone's first language if it
 * has it and English otherwise, even if Spanish comes further down the phone's list
 * (Android alone would walk the list).
 */

/** The languages the app has, by tag. English is the one in `values/`. */
val APP_LANGUAGES = listOf("es", "en")

/** Setting value for following the phone's language. */
const val LANGUAGE_PHONE = ""

/** The app's language when it follows the phone, whose first language is [phoneFirst]. */
fun phoneLanguage(phoneFirst: String?): String = phoneFirst?.takeIf { it in APP_LANGUAGES } ?: "en"

/** A stored language setting the app can use: one of [APP_LANGUAGES], else the phone's. */
fun languageSetting(stored: String?): String =
    stored?.takeIf { it in APP_LANGUAGES } ?: LANGUAGE_PHONE

/** The language chosen in Settings or in Android's app settings, or [LANGUAGE_PHONE]. */
fun chosenLanguage(context: Context): String {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return LANGUAGE_PHONE
    val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
    return languageSetting(if (locales.isEmpty) null else locales[0].language)
}

/** Makes [tag] the app's language (Android 13+); Android then recreates the screens. */
fun chooseLanguage(context: Context, tag: String) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || chosenLanguage(context) == tag) {
        return
    }
    context.getSystemService(LocaleManager::class.java).applicationLocales =
        if (tag == LANGUAGE_PHONE) {
            LocaleList.getEmptyLocaleList()
        } else {
            LocaleList.forLanguageTags(tag)
        }
}

/**
 * [base] in the app's language when it follows the phone (see [phoneLanguage]), for the
 * screens' and the service's attachBaseContext. A chosen language is left to Android.
 */
fun withAppLanguage(base: Context): Context {
    if (chosenLanguage(base) != LANGUAGE_PHONE) return base
    val phone: Locale? = Resources.getSystem().configuration.locales[0]
    val language = phoneLanguage(phone?.language)
    // Keep the phone's region when it is the same language (es-ES stays es-ES).
    val locale = if (phone?.language == language) phone else Locale.forLanguageTag(language)
    val current = base.resources.configuration.locales
    if (current.size() == 1 && current[0] == locale) return base
    val config = Configuration(base.resources.configuration).apply {
        setLocales(LocaleList(locale))
    }
    return base.createConfigurationContext(config)
}
