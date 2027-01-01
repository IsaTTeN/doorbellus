package io.github.isatten.doorbellus

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import io.github.isatten.doorbellus.background.AppInFront
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.data.DoorbellSettings
import io.github.isatten.doorbellus.data.SettingsSaver
import io.github.isatten.doorbellus.data.chosenLanguage
import io.github.isatten.doorbellus.data.storable
import io.github.isatten.doorbellus.history.CallHistory
import io.github.isatten.doorbellus.history.CallVideoRecorder
import io.github.isatten.doorbellus.history.deleteFromFolder
import io.github.isatten.doorbellus.log.Log
import io.github.isatten.doorbellus.log.RemoteLogs
import io.github.isatten.doorbellus.log.RemoteLogsConfig
import io.github.isatten.doorbellus.log.logLastExit
import io.github.isatten.doorbellus.sip.PjsipEngine
import io.github.isatten.doorbellus.sip.SipEngine
import io.github.isatten.doorbellus.sip.caller
import io.github.isatten.doorbellus.video.FrameTee
import io.github.isatten.doorbellus.video.RtspRecorder
import io.github.isatten.doorbellus.video.StreamFormats
import io.github.isatten.doorbellus.video.sipAspect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

/**
 * Owns the app-wide pieces: settings and the SIP engine, which (re)registers
 * whenever the SIP settings change.
 *
 * The engine lives as long as the app process; the foreground service
 * (background.CallService) keeps that process alive with the app closed.
 */
class DoorBellusApp : Application() {
    lateinit var settings: DoorbellSettings
        private set

    /** Stores Settings as it is edited; on the main thread, outliving the screen. */
    lateinit var settingsSaver: SettingsSaver
        private set
    lateinit var engine: SipEngine
        private set

    /** Shows the SIP video and feeds the video recording. */
    lateinit var videoTee: FrameTee
        private set
    lateinit var videoRecorder: CallVideoRecorder
        private set

    /** Records the camera over RTSP while a call rings, for missed calls (#175). */
    internal lateinit var missedRecorder: RtspRecorder
        private set

    /** The call history, written by the background service. */
    lateinit var history: CallHistory
        private set
    private lateinit var remoteLogs: RemoteLogs

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        Log.start(this)
        logLastExit(this)
        registerActivityLifecycleCallbacks(AppInFront)
        settings = DoorbellSettings(this)
        // Passwords stored in clear by versions before 0.10 get encrypted now.
        scope.launch {
            runCatching {
                settings.sealStored()
            }.onFailure { Log.e(TAG, "Could not encrypt the stored passwords", it) }
        }
        settingsSaver = SettingsSaver(MainScope()) { edited ->
            settings.update { stored -> storable(edited, stored) }
        }
        history = CallHistory(File(filesDir, "history"), scope) {
            deleteFromFolder(contentResolver, it)
        }
        // Recordings: the engine writes each answered call's WAV here while it lasts;
        // the service turns it into an M4A in the history. A WAV left here is from a call the
        // app never saw end (killed): useless, gone at start.
        val recordingDir = File(cacheDir, "recording")
        recordingDir.listFiles()?.forEach { it.delete() }
        // The language may have been changed in Android's app settings: keep our copy, which
        // backups carry, in step (Android 13+; older versions only follow the phone).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            scope.launch {
                val chosen = chosenLanguage(this@DoorBellusApp)
                if (settings.language.first() != chosen) settings.saveLanguage(chosen)
            }
        }
        // Old calls and recordings go at start and whenever their limits change; the service
        // prunes after calls.
        scope.launch {
            settings.config
                .map { it.historyDays }
                .distinctUntilChanged()
                .collect { history.prune(System.currentTimeMillis(), it) }
        }
        scope.launch {
            settings.config
                .map { it.recordingDays to it.recordingMaxBytes }
                .distinctUntilChanged()
                .collect { (days, bytes) ->
                    history.pruneRecordings(System.currentTimeMillis(), days, bytes)
                }
        }
        scope.launch {
            settings.config
                .map { it.writeLogs }
                .distinctUntilChanged()
                .collect { Log.follow(this@DoorBellusApp, it) }
        }
        remoteLogs = RemoteLogs(this)
        scope.launch {
            settings.config
                .map { it.remoteLogsConfig() }
                .distinctUntilChanged()
                .collect(remoteLogs::apply)
        }
        engine = PjsipEngine(this)
        // PJSIP always draws the SIP video into the tee, which shows it on the call screen
        // and records it while the call is recorded, also with the call screen away.
        videoTee = FrameTee()
        engine.setVideoSurface(videoTee.inputSurface)
        videoRecorder = CallVideoRecorder(videoTee, recordingDir)
        scope.launch { videoRecorder.follow(engine.recording) }
        // The recording shows the SIP video in its doorbell's shape (#179).
        scope.launch {
            combine(
                settings.config,
                engine.call,
                engine.decodedVideoSize,
                StreamFormats.known,
            ) { config, call, size, known ->
                val doorbell = config.doorbellFor(call.caller)
                val aspect = sipAspect(doorbell, known, size?.width ?: 0, size?.height ?: 0)
                Triple(aspect, doorbell?.pictureShape, size)
            }
                .distinctUntilChanged()
                .collect { (aspect, shape, size) ->
                    Log.i(
                        TAG,
                        "SIP picture shape %.2f (setting %s, video %s)".format(
                            java.util.Locale.ROOT,
                            aspect,
                            shape?.key ?: "no doorbell",
                            size?.let { "${it.width}x${it.height}" } ?: "none",
                        ),
                    )
                    videoTee.contentAspect = aspect
                }
        }
        // Each doorbell's picture shape, asked of its camera once, so it is known when it rings.
        scope.launch(Dispatchers.IO) {
            settings.config
                .map { config -> config.doorbells }
                .distinctUntilChanged()
                .collect { doorbells -> doorbells.forEach { StreamFormats.aspectOf(it) } }
        }
        missedRecorder = RtspRecorder(this, recordingDir)
        scope.launch {
            settings.config.collect {
                videoRecorder.withVideo = it.recordVideo
                engine.recordingDir = if (it.recordsAudio) recordingDir else null
            }
        }
        scope.launch { followSipSettings(settings.config, engine) }
        scope.launch { engine.call.collect(remoteLogs::onCallState) }
        watchNetwork()
    }

    /**
     * Wi-Fi, mobile data or VPN changes leave the SIP socket on a dead route: rebuild it.
     * With no network at all, the engine shows it is not registered (see networkLost).
     */
    private fun watchNetwork() {
        val cm = getSystemService(ConnectivityManager::class.java)
        var first = true
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (first) first = false else engine.refresh(networkChanged = true)
            }

            override fun onLost(network: Network) {
                first = false // the next network, even the first one seen, registers again
                // Switching Wi-Fi to mobile data brings the new one soon after, which
                // registers again: until then the doorbell could not ring here anyway.
                engine.networkLost()
            }
        })
    }
}

/** Remote logs settings, with every secret the logs must never show. */
internal fun DoorbellConfig.remoteLogsConfig() = RemoteLogsConfig(
    enabled = writeLogs && remoteLogs,
    server = logServer,
    secrets = (
        listOf(sipPassword, haToken) +
            doorbells.flatMap {
                listOf(it.password, it.indoorPassword, it.dtmfCode, it.dtmfCode.replace(",", ""))
            }
        )
        .filter { it.isNotBlank() },
)

/**
 * Registers with the SIP account of the settings, again only when that account changes
 * (not on every settings save), and unregisters when it is removed or incomplete.
 */
internal suspend fun followSipSettings(config: Flow<DoorbellConfig>, engine: SipEngine) {
    config.map { it.sipAccount() }.distinctUntilChanged().collect { account ->
        if (account == null) engine.stop() else engine.start(account)
    }
}
