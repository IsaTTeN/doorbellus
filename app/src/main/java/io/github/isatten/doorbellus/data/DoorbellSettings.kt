package io.github.isatten.doorbellus.data

import android.content.Context
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.isatten.doorbellus.log.ingestUrl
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
    // SIP account of this phone on the PBX. sipEnabled off keeps it saved but not
    // registered (e.g. the debug and the release build on the same phone, #24).
    val sipEnabled: Boolean = true,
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
    // Debug logs sent to the user's own log server (docs/REMOTE-LOGS.md)
    val remoteLogs: Boolean = false,
    val logServer: String = "",
) {
    val isCameraComplete: Boolean get() = host.isNotBlank() && username.isNotBlank()

    /** True when the SIP server field has text that is not a valid address (shown in Settings). */
    val isSipServerInvalid: Boolean get() = sipServer.isNotBlank() && parseSipServer(sipServer) == null

    /** True when the log server field has text that is not a valid address (shown in Settings). */
    val isLogServerInvalid: Boolean get() = logServer.isNotBlank() && ingestUrl(logServer) == null

    /** The account to register with; null when the line is switched off or incomplete. */
    fun sipAccount(): SipAccount? {
        if (!sipEnabled || sipUser.isBlank()) return null
        val (server, port) = parseSipServer(sipServer) ?: return null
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

/**
 * Parses the SIP server field: `host`, `host:port`, `[IPv6]`, `[IPv6]:port` or a bare
 * IPv6 address (no port). Spaces around the parts are ignored; an empty port means
 * 5060. Returns null for an empty host, spaces inside the host, a port that is not a
 * number in 1..65535, or a malformed bracket. IPv6 hosts keep their brackets, as SIP
 * URIs need them (`sip:7003@[2001:db8::1]`).
 */
internal fun parseSipServer(input: String): Pair<String, Int>? {
    val text = input.trim()
    if (text.isEmpty()) return null
    val host: String
    val portText: String?
    when {
        text.startsWith("[") -> {
            val end = text.indexOf(']')
            if (end < 0) return null
            host = "[" + text.substring(1, end).trim() + "]"
            if (host == "[]") return null
            val rest = text.substring(end + 1).trim()
            portText = when {
                rest.isEmpty() -> null
                rest.startsWith(":") -> rest.substring(1)
                else -> return null
            }
        }
        text.count { it == ':' } > 1 -> { // bare IPv6, no port possible
            host = "[$text]"
            portText = null
        }
        else -> {
            val colon = text.indexOf(':')
            host = (if (colon < 0) text else text.substring(0, colon)).trim()
            portText = if (colon < 0) null else text.substring(colon + 1)
        }
    }
    if (host.isEmpty() || host.any { it.isWhitespace() }) return null
    val trimmedPort = portText?.trim()
    val port = if (trimmedPort.isNullOrEmpty()) 5060 else trimmedPort.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
    return host to port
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
        val sipEnabled = booleanPreferencesKey("sip_enabled")
        val sipServer = stringPreferencesKey("sip_server")
        val sipUser = stringPreferencesKey("sip_user")
        val sipPassword = stringPreferencesKey("sip_password")
        val dtmfCode = stringPreferencesKey("dtmf_code")
        val doorbellName = stringPreferencesKey("doorbell_name")
        val answerColor = stringPreferencesKey("answer_color")
        val declineColor = stringPreferencesKey("decline_color")
        val videoCallIcon = booleanPreferencesKey("video_call_icon")
        val remoteLogs = booleanPreferencesKey("remote_logs")
        val logServer = stringPreferencesKey("log_server")
    }

    val config: Flow<DoorbellConfig> = store.data.map { it.toConfig() }

    suspend fun save(config: DoorbellConfig) {
        store.edit { it.write(config) }
    }

    /** Replaces the stored config with [transform] of it, in one step (see [storable]). */
    suspend fun update(transform: (DoorbellConfig) -> DoorbellConfig) {
        store.edit { it.write(transform(it.toConfig())) }
    }

    private fun MutablePreferences.write(config: DoorbellConfig) {
        this[Keys.host] = config.host.trim()
        this[Keys.username] = config.username.trim()
        this[Keys.password] = config.password
        this[Keys.highQuality] = config.highQuality
        this[Keys.listen] = config.listen
        this[Keys.sipEnabled] = config.sipEnabled
        this[Keys.sipServer] = config.sipServer.trim()
        this[Keys.sipUser] = config.sipUser.trim()
        this[Keys.sipPassword] = config.sipPassword
        this[Keys.dtmfCode] = config.dtmfCode.trim()
        this[Keys.doorbellName] = config.doorbellName.trim()
        this[Keys.answerColor] = config.answerColor
        this[Keys.declineColor] = config.declineColor
        this[Keys.videoCallIcon] = config.videoCallIcon
        this[Keys.remoteLogs] = config.remoteLogs
        this[Keys.logServer] = config.logServer.trim()
    }

    private fun Preferences.toConfig() = DoorbellConfig(
        host = this[Keys.host].orEmpty(),
        username = this[Keys.username].orEmpty(),
        password = this[Keys.password].orEmpty(),
        highQuality = this[Keys.highQuality] ?: false,
        listen = this[Keys.listen] ?: false,
        sipEnabled = this[Keys.sipEnabled] ?: true, // on for installs from before #24
        sipServer = this[Keys.sipServer].orEmpty(),
        sipUser = this[Keys.sipUser].orEmpty(),
        sipPassword = this[Keys.sipPassword].orEmpty(),
        dtmfCode = this[Keys.dtmfCode].orEmpty(),
        doorbellName = this[Keys.doorbellName].orEmpty(),
        answerColor = this[Keys.answerColor].orEmpty(),
        declineColor = this[Keys.declineColor].orEmpty(),
        videoCallIcon = this[Keys.videoCallIcon] ?: false,
        remoteLogs = this[Keys.remoteLogs] ?: false,
        logServer = this[Keys.logServer].orEmpty(),
    )
}
