package io.github.isatten.doorbellus.data

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.isatten.doorbellus.history.DEFAULT_HISTORY_DAYS
import io.github.isatten.doorbellus.history.KEEP_FOREVER
import io.github.isatten.doorbellus.history.RECORDINGS_IN_APP

/*
 * How the settings are stored: the key names, and a [DoorbellConfig] to and from
 * DataStore's preferences.
 */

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

    // Button colours of the call notification, removed: Android ignores them.
    val oldAnswerColor = stringPreferencesKey("answer_color")
    val oldDeclineColor = stringPreferencesKey("decline_color")
    val videoCallIcon = booleanPreferencesKey("video_call_icon")
    val viewButton = booleanPreferencesKey("view_button")
    val videoInfo = booleanPreferencesKey("video_info")
    val sipLed = booleanPreferencesKey("sip_led")
    val cameraLed = booleanPreferencesKey("camera_led")
    val recordCalls = booleanPreferencesKey("record_calls")
    val recordVideo = booleanPreferencesKey("record_video")
    val recordMissed = booleanPreferencesKey("record_missed")
    val recordingFolder = stringPreferencesKey("recording_folder")
    val recordingDays = intPreferencesKey("recording_days")
    val offlineAlertMinutes = intPreferencesKey("offline_alert_minutes")
    val recordingMaxMb = intPreferencesKey("recording_max_mb")
    val historyDays = intPreferencesKey("history_days")
    val writeLogs = booleanPreferencesKey("write_logs")
    val remoteLogs = booleanPreferencesKey("remote_logs")
    val logServer = stringPreferencesKey("log_server")
    val haServer = stringPreferencesKey("ha_server")
    val haToken = stringPreferencesKey("ha_token")
    val transferEnabled = booleanPreferencesKey("transfer_enabled")
    val houseExtensions = stringPreferencesKey("house_extensions") // see encodeExtensions
    val callDoorbellEnabled = booleanPreferencesKey("call_doorbell_enabled")

    // The app's language, as chosen (see AppLanguage.kt): Android applies it, this copy
    // goes into backups.
    val language = stringPreferencesKey("language")

    const val DOORBELL_PREFIX = "doorbell."
    fun doorbellKey(id: String, field: String) = stringPreferencesKey("$DOORBELL_PREFIX$id.$field")
    fun doorbellFlag(id: String, field: String) =
        booleanPreferencesKey("$DOORBELL_PREFIX$id.$field")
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
    this[Keys.recordMissed] = config.recordMissed
    this[Keys.recordingFolder] = config.recordingFolder
    this[Keys.recordingDays] = config.recordingDays
    this[Keys.offlineAlertMinutes] = config.offlineAlertMinutes
    this[Keys.recordingMaxMb] = config.recordingMaxMb
    this[Keys.historyDays] = config.historyDays
    this[Keys.writeLogs] = config.writeLogs
    this[Keys.remoteLogs] = config.remoteLogs
    this[Keys.logServer] = config.logServer.trim()
    this[Keys.haServer] = config.haServer.trim()
    this[Keys.haToken] = config.haToken.trim()
    this[Keys.transferEnabled] = config.transferEnabled
    this[Keys.houseExtensions] = encodeExtensions(config.houseExtensions)
    this[Keys.callDoorbellEnabled] = config.callDoorbellEnabled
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
        text("picture_shape", d.pictureShape.key)
    }
}

internal fun Preferences.toConfig() = DoorbellConfig(
    doorbells = this[Keys.doorbellIds].orEmpty().split(',').filter {
        it.isNotBlank()
    }.map(::doorbell),
    // On for installs from before this setting.
    sipEnabled = this[Keys.sipEnabled] ?: true,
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
    recordMissed = this[Keys.recordMissed] ?: false,
    // Never set: in the app. Installs from before this default keep "" (Downloads) as saved.
    recordingFolder = this[Keys.recordingFolder] ?: RECORDINGS_IN_APP,
    recordingDays = this[Keys.recordingDays] ?: KEEP_FOREVER,
    offlineAlertMinutes = this[Keys.offlineAlertMinutes] ?: DEFAULT_OFFLINE_ALERT_MINUTES,
    recordingMaxMb = this[Keys.recordingMaxMb] ?: 0,
    historyDays = this[Keys.historyDays] ?: DEFAULT_HISTORY_DAYS,
    writeLogs = this[Keys.writeLogs] ?: true,
    // Nothing to send without logs, whatever a backup stored.
    remoteLogs = (this[Keys.remoteLogs] ?: false) && (this[Keys.writeLogs] ?: true),
    logServer = this[Keys.logServer].orEmpty(),
    haServer = this[Keys.haServer].orEmpty(),
    haToken = this[Keys.haToken].orEmpty(),
    transferEnabled = this[Keys.transferEnabled] ?: false,
    houseExtensions = decodeExtensions(this[Keys.houseExtensions].orEmpty()),
    callDoorbellEnabled = this[Keys.callDoorbellEnabled] ?: true,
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
        pictureShape = PictureShape.fromKey(this[Keys.doorbellKey(id, "picture_shape")]),
    )
}
