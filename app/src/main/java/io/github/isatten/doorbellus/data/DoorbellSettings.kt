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
import io.github.isatten.doorbellus.history.DEFAULT_HISTORY_DAYS
import io.github.isatten.doorbellus.history.KEEP_FOREVER
import io.github.isatten.doorbellus.history.RECORDINGS_IN_APP
import io.github.isatten.doorbellus.home.haBaseUrl
import io.github.isatten.doorbellus.log.ingestUrl
import io.github.isatten.doorbellus.sip.SipAccount
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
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
    /** A View button on the ringing notification, besides Answer and Decline. */
    val viewButton: Boolean = true,
    /** A small line under the video: RTSP or SIP, format, size, time to the first image. */
    val videoInfo: Boolean = true,
    /** The home screen's SIP connection LED. */
    val sipLed: Boolean = true,
    /** Each home card's camera LED; off, the cameras aren't probed either. */
    val cameraLed: Boolean = true,
    /** Record answered calls, both voices (#49). Off unless the user turns it on (privacy). */
    val recordCalls: Boolean = false,
    /** Record the doorbell's video too (#49); records the voices as well, see [recordsAudio]. */
    val recordVideo: Boolean = false,
    /**
     * Where recordings go: empty for Downloads, "app", or a folder's SAF tree URI (see
     * recordingPlace). In the app unless the user chooses: they show visitors (privacy).
     */
    val recordingFolder: String = RECORDINGS_IN_APP,
    /** Days a recording is kept; KEEP_FOREVER (0): as long as its call stays in the history. */
    val recordingDays: Int = KEEP_FOREVER,
    /** Space the recordings may take, in MB, the oldest going first; 0: no limit. */
    val recordingMaxMb: Int = 0,
    /** Days the call history keeps a call (#25); KEEP_FOREVER (0): always. */
    val historyDays: Int = DEFAULT_HISTORY_DAYS,
    /** Whether the app writes debug logs at all; off, none can be sent either. */
    val writeLogs: Boolean = true,
    // Debug logs sent to the user's own log server (docs/REMOTE-LOGS.md)
    val remoteLogs: Boolean = false,
    val logServer: String = "",
    // Home Assistant, for the door sensors (Doorbell.doorSensor)
    val haServer: String = "",
    val haToken: String = "",
) {
    /** Whether answered calls are recorded: recording the video records the voices too. */
    val recordsAudio: Boolean get() = recordCalls || recordVideo

    /** [recordingMaxMb] in bytes; 0: no limit. */
    val recordingMaxBytes: Long get() = recordingMaxMb * 1_000_000L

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
    val isSipServerInvalid: Boolean get() = sipServer.isNotBlank() &&
        parseSipServer(sipServer) == null

    /** True when the log server field has text that is not a valid address (shown in Settings). */
    val isLogServerInvalid: Boolean get() = logServer.isNotBlank() && ingestUrl(logServer) == null

    /** True when the Home Assistant field has text that is not a valid address (shown in Settings). */
    val isHaServerInvalid: Boolean get() = haServer.isNotBlank() && haBaseUrl(haServer) == null

    /** True when the Home Assistant token would travel unencrypted (plain HTTP); Settings warns. */
    val isHaTokenInClear: Boolean get() = haToken.isNotBlank() &&
        haBaseUrl(haServer)?.startsWith("http://") == true

    /** The account to register with; null when the line is switched off or incomplete. */
    fun sipAccount(): SipAccount? {
        if (!sipEnabled || sipUser.isBlank()) return null
        val (server, port) = parseSipServer(sipServer) ?: return null
        return SipAccount(
            server = server,
            port = port,
            username = sipUser.trim(),
            password = sipPassword,
        )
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
    val port = if (trimmedPort.isNullOrEmpty()) {
        5060
    } else {
        trimmedPort.toIntOrNull()?.takeIf {
            it in
                1..65535
        }
            ?: return null
    }
    return host to port
}

private val Context.dataStore by preferencesDataStore(
    name = "doorbell",
    produceMigrations = { context ->
        listOf(
            DoorbellListMigration(defaultName = context.getString(R.string.default_doorbell_name)),
        )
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
    val viewButton = booleanPreferencesKey("view_button")
    val videoInfo = booleanPreferencesKey("video_info")
    val sipLed = booleanPreferencesKey("sip_led")
    val cameraLed = booleanPreferencesKey("camera_led")
    val recordCalls = booleanPreferencesKey("record_calls")
    val recordVideo = booleanPreferencesKey("record_video")
    val recordingFolder = stringPreferencesKey("recording_folder")
    val recordingDays = intPreferencesKey("recording_days")
    val recordingMaxMb = intPreferencesKey("recording_max_mb")
    val historyDays = intPreferencesKey("history_days")
    val writeLogs = booleanPreferencesKey("write_logs")
    val remoteLogs = booleanPreferencesKey("remote_logs")
    val logServer = stringPreferencesKey("log_server")
    val haServer = stringPreferencesKey("ha_server")
    val haToken = stringPreferencesKey("ha_token")

    // The app's language, as chosen (see AppLanguage.kt): Android applies it, this copy
    // goes into backups.
    val language = stringPreferencesKey("language")

    const val DOORBELL_PREFIX = "doorbell."
    fun doorbellKey(id: String, field: String) = stringPreferencesKey("$DOORBELL_PREFIX$id.$field")
    fun doorbellFlag(id: String, field: String) =
        booleanPreferencesKey("$DOORBELL_PREFIX$id.$field")
}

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
     * Every stored setting by its key name, secrets in clear, for a backup (#63): the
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

internal fun MutablePreferences.write(config: DoorbellConfig) {
    writeDoorbells(config.doorbells)
    this[Keys.sipEnabled] = config.sipEnabled
    this[Keys.sipServer] = config.sipServer.trim()
    this[Keys.sipUser] = config.sipUser.trim()
    this[Keys.sipPassword] = config.sipPassword
    remove(Keys.oldAnswerColor)
    remove(Keys.oldDeclineColor)
    this[Keys.videoCallIcon] = config.videoCallIcon
    this[Keys.viewButton] = config.viewButton
    this[Keys.videoInfo] = config.videoInfo
    this[Keys.sipLed] = config.sipLed
    this[Keys.cameraLed] = config.cameraLed
    this[Keys.recordCalls] = config.recordCalls
    this[Keys.recordVideo] = config.recordVideo
    this[Keys.recordingFolder] = config.recordingFolder
    this[Keys.recordingDays] = config.recordingDays
    this[Keys.recordingMaxMb] = config.recordingMaxMb
    this[Keys.historyDays] = config.historyDays
    this[Keys.writeLogs] = config.writeLogs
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
        .filter {
            it.name.startsWith(Keys.DOORBELL_PREFIX) &&
                it.name.split('.').getOrNull(1) !in ids
        }
        .forEach { remove(it) }
    this[Keys.doorbellIds] = list.joinToString(",") { it.id }
    list.forEach { d ->
        fun text(field: String, value: String) {
            this[Keys.doorbellKey(d.id, field)] = value
        }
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
        text("snapshot", d.snapshotTemplate.trim())
        text("dtmf_code", d.dtmfCode.trim())
        text("door_sensor", d.doorSensor.trim())
        text("home_picture", d.homePicture.key)
    }
}

internal fun Preferences.toConfig() = DoorbellConfig(
    doorbells = this[Keys.doorbellIds].orEmpty().split(',').filter {
        it.isNotBlank()
    }.map(::doorbell),
    sipEnabled = this[Keys.sipEnabled] ?: true, // on for installs from before #24
    sipServer = this[Keys.sipServer].orEmpty(),
    sipUser = this[Keys.sipUser].orEmpty(),
    sipPassword = this[Keys.sipPassword].orEmpty(),
    videoCallIcon = this[Keys.videoCallIcon] ?: false,
    viewButton = this[Keys.viewButton] ?: true,
    videoInfo = this[Keys.videoInfo] ?: true,
    sipLed = this[Keys.sipLed] ?: true,
    cameraLed = this[Keys.cameraLed] ?: true,
    recordCalls = this[Keys.recordCalls] ?: false,
    recordVideo = this[Keys.recordVideo] ?: false,
    // Never set: in the app. Installs from before this default keep "" (Downloads) as saved.
    recordingFolder = this[Keys.recordingFolder] ?: RECORDINGS_IN_APP,
    recordingDays = this[Keys.recordingDays] ?: KEEP_FOREVER,
    recordingMaxMb = this[Keys.recordingMaxMb] ?: 0,
    historyDays = this[Keys.historyDays] ?: DEFAULT_HISTORY_DAYS,
    writeLogs = this[Keys.writeLogs] ?: true,
    // Nothing to send without logs, whatever a backup stored.
    remoteLogs = (this[Keys.remoteLogs] ?: false) && (this[Keys.writeLogs] ?: true),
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
        snapshotTemplate = text("snapshot"),
        dtmfCode = text("dtmf_code"),
        doorSensor = text("door_sensor"),
        homePicture = HomePicture.fromKey(this[Keys.doorbellKey(id, "home_picture")]),
    )
}
