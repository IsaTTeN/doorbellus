package io.github.isatten.doorbellus.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.home.haBaseUrl
import io.github.isatten.doorbellus.log.ingestUrl
import io.github.isatten.doorbellus.sip.SipAccount
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The app's settings: the doorbells, the phone line they ring on (one SIP account, whatever
 * the number of doorbells), and how calls and logs behave.
 */
data class DoorbellConfig(
    /** In the user's order; at least one once the store has been read (DoorbellListMigration). */
    val doorbells: List<Doorbell> = emptyList(),
    // SIP account of this phone on the PBX. sipEnabled off keeps it saved but not
    // registered (e.g. the debug and the release build on the same phone, #24).
    val sipEnabled: Boolean = true,
    val sipServer: String = "",
    val sipUser: String = "",
    val sipPassword: String = "",
    /** Answer shows a camera (video call) instead of a phone. */
    val videoCallIcon: Boolean = false,
    // Debug logs sent to the user's own log server (docs/REMOTE-LOGS.md)
    val remoteLogs: Boolean = false,
    val logServer: String = "",
    // Home Assistant, for the door sensors (Doorbell.doorSensor)
    val haServer: String = "",
    val haToken: String = "",
) {
    /** The doorbell calling from [caller], its SIP user; see [forCaller]. */
    fun doorbellFor(caller: String): Doorbell? = doorbells.forCaller(caller)

    /** With [changed] in place of the doorbell with its id, or added if there is none. */
    fun withDoorbell(changed: Doorbell): DoorbellConfig = copy(
        doorbells = if (doorbells.any { it.id == changed.id }) {
            doorbells.map { if (it.id == changed.id) changed else it }
        } else {
            doorbells + changed
        },
    )

    /** True when the SIP server field has text that is not a valid address (shown in Settings). */
    val isSipServerInvalid: Boolean get() = sipServer.isNotBlank() && parseSipServer(sipServer) == null

    /** True when the log server field has text that is not a valid address (shown in Settings). */
    val isLogServerInvalid: Boolean get() = logServer.isNotBlank() && ingestUrl(logServer) == null

    /** True when the Home Assistant field has text that is not a valid address (shown in Settings). */
    val isHaServerInvalid: Boolean get() = haServer.isNotBlank() && haBaseUrl(haServer) == null

    /** The account to register with; null when the line is switched off or incomplete. */
    fun sipAccount(): SipAccount? {
        if (!sipEnabled || sipUser.isBlank()) return null
        val (server, port) = parseSipServer(sipServer) ?: return null
        return SipAccount(server = server, port = port, username = sipUser.trim(), password = sipPassword)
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

private val Context.dataStore by preferencesDataStore(
    name = "doorbell",
    produceMigrations = { context ->
        listOf(DoorbellListMigration(defaultName = context.getString(R.string.default_doorbell_name)))
    },
)

/**
 * The stored key names. They are a contract with installed apps: renaming one loses the
 * setting. Each doorbell's are under `doorbell.<id>.`, in [doorbellKey].
 */
internal object Keys {
    val doorbellIds = stringPreferencesKey("doorbell_ids") // comma separated, in order
    val sipEnabled = booleanPreferencesKey("sip_enabled")
    val sipServer = stringPreferencesKey("sip_server")
    val sipUser = stringPreferencesKey("sip_user")
    val sipPassword = stringPreferencesKey("sip_password")
    // Button colours of the call notification, removed (#43): Android ignores them.
    val oldAnswerColor = stringPreferencesKey("answer_color")
    val oldDeclineColor = stringPreferencesKey("decline_color")
    val videoCallIcon = booleanPreferencesKey("video_call_icon")
    val remoteLogs = booleanPreferencesKey("remote_logs")
    val logServer = stringPreferencesKey("log_server")
    val haServer = stringPreferencesKey("ha_server")
    val haToken = stringPreferencesKey("ha_token")

    const val DOORBELL_PREFIX = "doorbell."
    fun doorbellKey(id: String, field: String) = stringPreferencesKey("$DOORBELL_PREFIX$id.$field")
    fun doorbellFlag(id: String, field: String) = booleanPreferencesKey("$DOORBELL_PREFIX$id.$field")
}

// TODO(before release): encrypt the passwords with an Android Keystore key.
// Today they sit in the app's private storage (no backup: allowBackup=false).
class DoorbellSettings(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.dataStore)

    val config: Flow<DoorbellConfig> = store.data.map { it.toConfig() }

    suspend fun save(config: DoorbellConfig) {
        store.edit { it.write(config) }
    }

    /** Replaces the stored config with [transform] of it, in one step (see [storable]). */
    suspend fun update(transform: (DoorbellConfig) -> DoorbellConfig) {
        store.edit { it.write(transform(it.toConfig())) }
    }
}

internal fun MutablePreferences.write(config: DoorbellConfig) {
    writeDoorbells(config.doorbells)
    this[Keys.sipEnabled] = config.sipEnabled
    this[Keys.sipServer] = config.sipServer.trim()
    this[Keys.sipUser] = config.sipUser.trim()
    this[Keys.sipPassword] = config.sipPassword
    remove(Keys.oldAnswerColor)
    remove(Keys.oldDeclineColor)
    this[Keys.videoCallIcon] = config.videoCallIcon
    this[Keys.remoteLogs] = config.remoteLogs
    this[Keys.logServer] = config.logServer.trim()
    this[Keys.haServer] = config.haServer.trim()
    this[Keys.haToken] = config.haToken.trim()
}

/** Stores [doorbells] in this order, and forgets the keys of any doorbell no longer there. */
internal fun MutablePreferences.writeDoorbells(doorbells: List<Doorbell>) {
    val list = doorbells.map { if (it.id.isBlank()) it.copy(id = newDoorbellId()) else it }
    val ids = list.map { it.id }.toSet()
    asMap().keys
        .filter { it.name.startsWith(Keys.DOORBELL_PREFIX) && it.name.split('.').getOrNull(1) !in ids }
        .forEach { remove(it) }
    this[Keys.doorbellIds] = list.joinToString(",") { it.id }
    list.forEach { d ->
        fun text(field: String, value: String) { this[Keys.doorbellKey(d.id, field)] = value }
        text("name", d.name.trim().take(DOORBELL_NAME_MAX))
        text("sip_caller", d.sipCaller.trim())
        text("host", d.host.trim())
        text("username", d.username.trim())
        text("password", d.password)
        this[Keys.doorbellFlag(d.id, "high_quality")] = d.highQuality
        this[Keys.doorbellFlag(d.id, "listen")] = d.listen
        text("rtsp_preset", d.rtspPreset.key)
        text("rtsp_main", d.rtspMain.trim())
        text("rtsp_sub", d.rtspSub.trim())
        text("indoor_rtsp", d.indoorRtsp.trim())
        text("indoor_user", d.indoorUser.trim())
        text("indoor_password", d.indoorPassword)
        text("dtmf_code", d.dtmfCode.trim())
        text("door_sensor", d.doorSensor.trim())
    }
}

internal fun Preferences.toConfig() = DoorbellConfig(
    doorbells = this[Keys.doorbellIds].orEmpty().split(',').filter { it.isNotBlank() }.map(::doorbell),
    sipEnabled = this[Keys.sipEnabled] ?: true, // on for installs from before #24
    sipServer = this[Keys.sipServer].orEmpty(),
    sipUser = this[Keys.sipUser].orEmpty(),
    sipPassword = this[Keys.sipPassword].orEmpty(),
    videoCallIcon = this[Keys.videoCallIcon] ?: false,
    remoteLogs = this[Keys.remoteLogs] ?: false,
    logServer = this[Keys.logServer].orEmpty(),
    haServer = this[Keys.haServer].orEmpty(),
    haToken = this[Keys.haToken].orEmpty(),
)

private fun Preferences.doorbell(id: String): Doorbell {
    fun text(field: String) = this[Keys.doorbellKey(id, field)].orEmpty()
    fun flag(field: String) = this[Keys.doorbellFlag(id, field)] ?: false
    return Doorbell(
        id = id,
        name = text("name"),
        sipCaller = text("sip_caller"),
        host = text("host"),
        username = text("username"),
        password = text("password"),
        highQuality = flag("high_quality"),
        listen = flag("listen"),
        rtspPreset = RtspPreset.fromKey(this[Keys.doorbellKey(id, "rtsp_preset")]),
        rtspMain = text("rtsp_main"),
        rtspSub = text("rtsp_sub"),
        indoorRtsp = text("indoor_rtsp"),
        indoorUser = text("indoor_user"),
        indoorPassword = text("indoor_password"),
        dtmfCode = text("dtmf_code"),
        doorSensor = text("door_sensor"),
    )
}
