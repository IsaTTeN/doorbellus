package io.github.isatten.doorbellus.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.history.RECORDINGS_IN_APP
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(
    name = "doorbell",
    produceMigrations = { context ->
        listOf(
            DoorbellListMigration(defaultName = context.getString(R.string.default_doorbell_name)),
        )
    },
)

/**
 * The stored settings. Passwords, door codes and the token are kept encrypted with
 * [cipher] (see StoredSecrets.kt); everything this class hands out has them in clear.
 */
class DoorbellSettings(
    private val store: DataStore<Preferences>,
    private val cipher: SecretCipher = NoSecretCipher,
) {
    constructor(
        context: Context,
    ) : this(context.dataStore, CachingSecretCipher(AesGcmSecretCipher(::keystoreSecretKey)))

    val config: Flow<DoorbellConfig> = store.data.map { it.revealed(cipher).toConfig() }

    /** The app's language as last chosen, [LANGUAGE_PHONE] to follow the phone (see AppLanguage.kt). */
    val language: Flow<String> = store.data.map { languageSetting(it[Keys.language]) }

    suspend fun saveLanguage(tag: String) {
        store.edit { it[Keys.language] = languageSetting(tag) }
    }

    suspend fun save(config: DoorbellConfig) {
        store.edit {
            it.write(config)
            it.seal(cipher)
        }
    }

    /** Replaces the stored config with [transform] of it, in one step (see [storable]). */
    suspend fun update(transform: (DoorbellConfig) -> DoorbellConfig) {
        store.edit {
            it.write(transform(it.revealed(cipher).toConfig()))
            it.seal(cipher)
        }
    }

    /** Encrypts the secrets an older version stored in clear; at start. */
    suspend fun sealStored() {
        store.edit { it.seal(cipher) }
    }

    /**
     * Every stored setting by its key name, secrets in clear, for a backup: the
     * backup has its own password, and this phone's key can't decrypt anything elsewhere.
     */
    suspend fun export(): Map<String, Any> = store.data.first().revealed(cipher).asMap().mapKeys {
        it.key.name
    }

    /** Replaces every stored setting with a backup's [settings] (see [restorable]). */
    suspend fun import(settings: Map<String, Any>) {
        store.edit { prefs ->
            prefs.clear()
            restorable(settings).forEach { (name, value) -> prefs.putAny(name, value) }
            prefs.seal(cipher)
        }
    }
}

/**
 * A backup's settings as they can be stored on this phone: a recordings folder chosen with
 * the folder picker can't be reached any more (Android's access to it stays with the phone
 * and the install that got it), so recordings stay in the app until one is chosen again.
 */
internal fun restorable(settings: Map<String, Any>): Map<String, Any> =
    settings.mapValues { (name, value) ->
        if (name == Keys.recordingFolder.name && value is String && value.startsWith("content:")) {
            RECORDINGS_IN_APP
        } else {
            value
        }
    }

@Suppress("UNCHECKED_CAST")
private fun MutablePreferences.putAny(name: String, value: Any) {
    when (value) {
        is String -> this[stringPreferencesKey(name)] = value
        is Boolean -> this[booleanPreferencesKey(name)] = value
        is Int -> this[intPreferencesKey(name)] = value
        is Long -> this[longPreferencesKey(name)] = value
        is Float -> this[floatPreferencesKey(name)] = value
        is Double -> this[doublePreferencesKey(name)] = value
        is Set<*> -> this[stringSetPreferencesKey(name)] = value as Set<String>
    }
}
