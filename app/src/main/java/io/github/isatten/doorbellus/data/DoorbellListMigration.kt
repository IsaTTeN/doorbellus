package io.github.isatten.doorbellus.data

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey

/**
 * From one doorbell to a list (#17). Before, the doorbell's settings were flat keys next to
 * the phone line's; they become doorbell #1, so nobody has to set the app up again. A new
 * install gets an empty doorbell #1, as the app showed before.
 *
 * Runs once, before the store is first read: while there is no doorbell list.
 *
 * @param defaultName the doorbell's name when it had none, in the user's language.
 */
internal class DoorbellListMigration(
    private val defaultName: String,
    private val newId: () -> String = ::newDoorbellId,
) : DataMigration<Preferences> {

    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        Keys.doorbellIds !in currentData

    override suspend fun migrate(currentData: Preferences): Preferences {
        val prefs = currentData.toMutablePreferences()
        fun text(key: String) = prefs[stringPreferencesKey(key)].orEmpty()
        fun flag(key: String) = prefs[booleanPreferencesKey(key)] ?: false
        val doorbell = Doorbell(
            id = newId(),
            // The name #38 showed on the call notification, if the user set one.
            name = text(OLD_NAME).trim().take(DOORBELL_NAME_MAX).ifEmpty { defaultName },
            host = text(OLD_HOST),
            username = text(OLD_USERNAME),
            password = text(OLD_PASSWORD),
            highQuality = flag(OLD_HIGH_QUALITY),
            listen = flag(OLD_LISTEN),
            rtspPreset = RtspPreset.DAHUA, // the only address the app built before
            dtmfCode = text(OLD_DTMF_CODE),
        )
        prefs.writeDoorbells(listOf(doorbell))
        // Gone once moved: passwords and the door code must not stay in two places.
        OLD_TEXT_KEYS.forEach { prefs.remove(stringPreferencesKey(it)) }
        OLD_FLAG_KEYS.forEach { prefs.remove(booleanPreferencesKey(it)) }
        return prefs.toPreferences()
    }

    override suspend fun cleanUp() = Unit

    private companion object {
        const val OLD_HOST = "host"
        const val OLD_USERNAME = "username"
        const val OLD_PASSWORD = "password"
        const val OLD_HIGH_QUALITY = "high_quality"
        const val OLD_LISTEN = "listen"
        const val OLD_DTMF_CODE = "dtmf_code"
        const val OLD_NAME = "doorbell_name"
        val OLD_TEXT_KEYS = listOf(OLD_HOST, OLD_USERNAME, OLD_PASSWORD, OLD_DTMF_CODE, OLD_NAME)
        val OLD_FLAG_KEYS = listOf(OLD_HIGH_QUALITY, OLD_LISTEN)
    }
}
