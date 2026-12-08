package io.github.isatten.doorbellus.data

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.isatten.doorbellus.sip.SipAccount
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Settings for one doorbell: camera (RTSP) access and the SIP account that rings. */
data class DoorbellConfig(
    // Doorbell camera
    val host: String = "",
    val username: String = "",
    val password: String = "",
    val highQuality: Boolean = false,
    val listen: Boolean = false,
    // SIP account of this phone on the PBX
    val sipServer: String = "",
    val sipUser: String = "",
    val sipPassword: String = "",
    // Door opening
    val dtmfCode: String = "",
    // Call notification: name shown as the caller (blank: the PBX's), button colours
    // (names from ButtonColors, blank: the system's)
    val doorbellName: String = "",
    val answerColor: String = "",
    val declineColor: String = "",
    /** Answer shows a camera (video call) instead of a phone. */
    val videoCallIcon: Boolean = false,
) {
    val isCameraComplete: Boolean get() = host.isNotBlank() && username.isNotBlank()

    fun sipAccount(): SipAccount? {
        if (sipServer.isBlank() || sipUser.isBlank()) return null
        val (server, port) = sipServer.trim().split(":").let { it[0] to (it.getOrNull(1)?.toIntOrNull() ?: 5060) }
        return SipAccount(server = server, port = port, username = sipUser.trim(), password = sipPassword)
    }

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

// TODO(before release): encrypt the passwords with an Android Keystore key.
// Today they sit in the app's private storage (no backup: allowBackup=false).
class DoorbellSettings(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.dataStore)

    private object Keys {
        val host = stringPreferencesKey("host")
        val username = stringPreferencesKey("username")
        val password = stringPreferencesKey("password")
        val highQuality = booleanPreferencesKey("high_quality")
        val listen = booleanPreferencesKey("listen")
        val sipServer = stringPreferencesKey("sip_server")
        val sipUser = stringPreferencesKey("sip_user")
        val sipPassword = stringPreferencesKey("sip_password")
        val dtmfCode = stringPreferencesKey("dtmf_code")
        val doorbellName = stringPreferencesKey("doorbell_name")
        val answerColor = stringPreferencesKey("answer_color")
        val declineColor = stringPreferencesKey("decline_color")
        val videoCallIcon = booleanPreferencesKey("video_call_icon")
    }

    val config: Flow<DoorbellConfig> = store.data.map { it.toConfig() }

    suspend fun save(config: DoorbellConfig) {
        store.edit {
            it[Keys.host] = config.host.trim()
            it[Keys.username] = config.username.trim()
            it[Keys.password] = config.password
            it[Keys.highQuality] = config.highQuality
            it[Keys.listen] = config.listen
            it[Keys.sipServer] = config.sipServer.trim()
            it[Keys.sipUser] = config.sipUser.trim()
            it[Keys.sipPassword] = config.sipPassword
            it[Keys.dtmfCode] = config.dtmfCode.trim()
            it[Keys.doorbellName] = config.doorbellName.trim()
            it[Keys.answerColor] = config.answerColor
            it[Keys.declineColor] = config.declineColor
            it[Keys.videoCallIcon] = config.videoCallIcon
        }
    }

    private fun Preferences.toConfig() = DoorbellConfig(
        host = this[Keys.host].orEmpty(),
        username = this[Keys.username].orEmpty(),
        password = this[Keys.password].orEmpty(),
        highQuality = this[Keys.highQuality] ?: false,
        listen = this[Keys.listen] ?: false,
        sipServer = this[Keys.sipServer].orEmpty(),
        sipUser = this[Keys.sipUser].orEmpty(),
        sipPassword = this[Keys.sipPassword].orEmpty(),
        dtmfCode = this[Keys.dtmfCode].orEmpty(),
        doorbellName = this[Keys.doorbellName].orEmpty(),
        answerColor = this[Keys.answerColor].orEmpty(),
        declineColor = this[Keys.declineColor].orEmpty(),
        videoCallIcon = this[Keys.videoCallIcon] ?: false,
    )
}
