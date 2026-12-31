package io.github.isatten.doorbellus.data

import io.github.isatten.doorbellus.history.DEFAULT_HISTORY_DAYS
import io.github.isatten.doorbellus.history.KEEP_FOREVER
import io.github.isatten.doorbellus.history.RECORDINGS_IN_APP
import io.github.isatten.doorbellus.home.haBaseUrl
import io.github.isatten.doorbellus.log.ingestUrl
import io.github.isatten.doorbellus.sip.SipAccount
import io.github.isatten.doorbellus.sip.SipEngine
import io.github.isatten.doorbellus.sip.isExtensionNumber

/**
 * The app's settings: the doorbells, the phone line they ring on (one SIP account, whatever
 * the number of doorbells), and how calls and logs behave.
 */
data class DoorbellConfig(
    /** In the user's order; at least one once the store has been read (DoorbellListMigration). */
    val doorbells: List<Doorbell> = emptyList(),
    // SIP account of this phone on the PBX. sipEnabled off keeps it saved but not
    // registered (e.g. the debug and the release build on the same phone).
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
    /** Record answered calls, both voices. Off unless the user turns it on (privacy). */
    val recordCalls: Boolean = false,
    /** Record the doorbell's video too; records the voices as well, see [recordsAudio]. */
    val recordVideo: Boolean = false,
    /**
     * Record the camera over RTSP while a call rings, kept only when it is missed (#175).
     * Off unless the user turns it on (privacy).
     */
    val recordMissed: Boolean = false,
    /**
     * Where recordings go: empty for Downloads, "app", or a folder's SAF tree URI (see
     * recordingPlace). In the app unless the user chooses: they show visitors (privacy).
     */
    val recordingFolder: String = RECORDINGS_IN_APP,
    /** Days a recording is kept; KEEP_FOREVER (0): as long as its call stays in the history. */
    val recordingDays: Int = KEEP_FOREVER,
    /** Space the recordings may take, in MB, the oldest going first; 0: no limit. */
    val recordingMaxMb: Int = 0,
    /** Days the call history keeps a call; KEEP_FOREVER (0): always. */
    val historyDays: Int = DEFAULT_HISTORY_DAYS,
    /** Whether the app writes debug logs at all; off, none can be sent either. */
    val writeLogs: Boolean = true,
    // Debug logs sent to the user's own log server (docs/REMOTE-LOGS.md)
    val remoteLogs: Boolean = false,
    val logServer: String = "",
    // Home Assistant, for the door sensors (Doorbell.doorSensor)
    val haServer: String = "",
    val haToken: String = "",
    /** The call screen offers Transfer. Off unless the user turns it on (#119). */
    val transferEnabled: Boolean = false,
    /** The house extensions a call can be transferred to, in the user's order (#119). */
    val houseExtensions: List<HouseExtension> = emptyList(),
    /** The live view offers Call, to call the doorbell (#143). On unless the user turns it off. */
    val callDoorbellEnabled: Boolean = true,
    /** Minutes without the SIP server before a notification says so; 0: never. */
    val offlineAlertMinutes: Int = DEFAULT_OFFLINE_ALERT_MINUTES,
) {
    /** Whether answered calls are recorded: recording the video records the voices too. */
    val recordsAudio: Boolean get() = recordCalls || recordVideo

    /** Whether anything is recorded: answered calls or missed ones. */
    val recordsAnything: Boolean get() = recordsAudio || recordMissed

    /** [recordingMaxMb] in bytes; 0: no limit. */
    val recordingMaxBytes: Long get() = recordingMaxMb * 1_000_000L

    /** The doorbell calling from [caller], its SIP user; see [forCaller]. */
    fun doorbellFor(caller: String): Doorbell? = doorbells.forCaller(caller)

    /**
     * Whether this phone may call [doorbell] (#143): Call the doorbell is on, the doorbell has
     * its own extension, and there is a SIP line to call from.
     */
    fun canCall(doorbell: Doorbell?): Boolean = doorbell != null && callDoorbellEnabled &&
        isExtensionNumber(doorbell.sipCaller) && sipAccount() != null

    /** With [changed] in place of the doorbell with its id, or added if there is none. */
    fun withDoorbell(changed: Doorbell): DoorbellConfig = copy(
        doorbells = if (doorbells.any { it.id == changed.id }) {
            doorbells.map { if (it.id == changed.id) changed else it }
        } else {
            doorbells + changed
        },
    )

    /**
     * The extensions a call can be transferred to: complete ones, each number once, and never
     * this phone's own. Empty, as with [transferEnabled] off: no Transfer button.
     */
    val transferTargets: List<HouseExtension> get() = if (!transferEnabled) {
        emptyList()
    } else {
        houseExtensions
            .filter { it.isComplete && !it.number.trim().equals(sipUser.trim(), ignoreCase = true) }
            .map { it.copy(name = it.name.trim(), number = it.number.trim()) }
            .distinctBy { it.number.lowercase() }
    }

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
            port = port ?: SipAccount.DEFAULT_PORT,
            portGiven = port != null,
            username = sipUser.trim(),
            password = sipPassword,
        )
    }
}

/** Calls [doorbell] at its extension, shown by its name, or by the extension if it has none. */
fun SipEngine.callDoorbell(doorbell: Doorbell) {
    val number = doorbell.sipCaller.trim()
    callDoorbell(number, doorbell.name.trim().ifEmpty { number })
}

/** Minutes without the SIP server before the app warns, unless the user changes it. */
const val DEFAULT_OFFLINE_ALERT_MINUTES = 15

/** What the user can choose for [DoorbellConfig.offlineAlertMinutes]; 0: never. */
val OFFLINE_ALERT_CHOICES = listOf(0, 5, DEFAULT_OFFLINE_ALERT_MINUTES, 30, 60)
