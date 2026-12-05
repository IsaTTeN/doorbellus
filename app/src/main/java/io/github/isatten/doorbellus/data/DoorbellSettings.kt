package io.github.isatten.doorbellus.data

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Doorbell connection settings (one doorbell for now). */
data class DoorbellConfig(
    val host: String = "",
    val username: String = "",
    val password: String = "",
    val highQuality: Boolean = false,
    val listen: Boolean = false,
) {
    val isComplete: Boolean get() = host.isNotBlank() && username.isNotBlank()

    /**
     * Dahua RTSP URL. Sub stream (subtype=1) starts faster and is what the ringing
     * screen uses; main stream (subtype=0) is 720p.
     */
    fun rtspUrl(): String {
        val auth = "${Uri.encode(username)}:${Uri.encode(password)}@"
        val subtype = if (highQuality) 0 else 1
        return "rtsp://$auth${host.trim()}:554/cam/realmonitor?channel=1&subtype=$subtype"
    }
}

private val Context.dataStore by preferencesDataStore(name = "doorbell")

// TODO(before release): encrypt the password with an Android Keystore key.
// Today it sits in the app's private storage (no backup: allowBackup=false).
class DoorbellSettings(private val context: Context) {
    private object Keys {
        val host = stringPreferencesKey("host")
        val username = stringPreferencesKey("username")
        val password = stringPreferencesKey("password")
        val highQuality = booleanPreferencesKey("high_quality")
        val listen = booleanPreferencesKey("listen")
    }

    val config: Flow<DoorbellConfig> = context.dataStore.data.map { it.toConfig() }

    suspend fun save(config: DoorbellConfig) {
        context.dataStore.edit {
            it[Keys.host] = config.host.trim()
            it[Keys.username] = config.username.trim()
            it[Keys.password] = config.password
            it[Keys.highQuality] = config.highQuality
            it[Keys.listen] = config.listen
        }
    }

    private fun Preferences.toConfig() = DoorbellConfig(
        host = this[Keys.host].orEmpty(),
        username = this[Keys.username].orEmpty(),
        password = this[Keys.password].orEmpty(),
        highQuality = this[Keys.highQuality] ?: false,
        listen = this[Keys.listen] ?: false,
    )
}
