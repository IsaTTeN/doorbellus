package io.github.isatten.doorbellus.background

import android.content.pm.ServiceInfo
import android.telecom.DisconnectCause
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.sip.REGISTRATION_EXPIRES_SEC
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.EndReason

/*
 * Pure decisions of the background service, kept apart from Android so they can be unit
 * tested on the JVM. CallService, CallActivity and the receivers call these.
 */

/** What the phone shows and holds for a call state. */
internal sealed interface CallAlert {
    /** Nothing going on: no call notification. */
    data object Quiet : CallAlert

    /** Ringing: call notification with the ringtone (full screen when locked). */
    data class Ring(val from: String, val callId: Long) : CallAlert

    /** Answered: ongoing call notification, microphone allowed in background. */
    data class InCall(val from: String, val callId: Long) : CallAlert
}

internal fun callAlert(state: CallState): CallAlert = when (state) {
    is CallState.Incoming -> CallAlert.Ring(state.from, state.id)
    is CallState.Active -> CallAlert.InCall(state.from, state.id)
    is CallState.Ended, CallState.Idle -> CallAlert.Quiet
}

/** How a ringing call shows. */
internal enum class Ringing {
    /** No call is ringing. */
    NONE,

    /**
     * The incoming call notification, with the ringtone: heads-up when unlocked, full
     * screen when locked.
     */
    NOTIFICATION,

    /**
     * The call screen alone, with the app's own ringtone: one of the app's screens is in
     * front (the app opens the call screen) and a heads-up would only cover it. The ringing
     * call stays in the shade as the service's own silent notification.
     */
    APP,

    /**
     * The call screen, opened with View on the notification (#39): the notification keeps
     * ringing under it without a heads-up, so the ringtone neither stops nor restarts, and
     * the volume buttons silence it as over the lock screen.
     */
    VIEWED,
}

/**
 * The call screen rings the same however it was opened (#39): the user stops the ringtone
 * by answering, declining, or with a volume button; the door's sound plays along with it if
 * "listen" is on.
 *
 * @param viewed the user opened the call screen for this call from its notification (View),
 *   to see who is at the door. Handing the ringtone over to the app would restart it.
 * @param locked over the lock screen the notification shows no heads-up: it keeps ringing
 *   under the call screen, for the same reason.
 */
internal fun ringing(alert: CallAlert, appInFront: Boolean, viewed: Boolean = false, locked: Boolean = false): Ringing = when {
    alert !is CallAlert.Ring -> Ringing.NONE
    !appInFront || locked -> Ringing.NOTIFICATION
    viewed -> Ringing.VIEWED
    else -> Ringing.APP
}

/** Button colours offered for the call notification, by stored name (ARGB). */
internal val ButtonColors: Map<String, Int> = linkedMapOf(
    "green" to 0xFF2E7D32.toInt(),
    "blue" to 0xFF1565C0.toInt(),
    "red" to 0xFFC62828.toInt(),
    "orange" to 0xFFEF6C00.toInt(),
    "purple" to 0xFF6A1B9A.toInt(),
    "grey" to 0xFF546E7A.toInt(),
)

/** How the call notification looks, from the settings: null means the default. */
internal data class CallLook(
    val name: String? = null,
    val answerColor: Int? = null,
    val declineColor: Int? = null,
    val video: Boolean = false,
) {
    /** The caller shown: the doorbell's name from the settings, or the PBX's. */
    fun caller(from: String): String = name ?: from
}

internal fun callLook(config: DoorbellConfig) = CallLook(
    name = config.doorbellName.trim().ifEmpty { null },
    answerColor = ButtonColors[config.answerColor],
    declineColor = ButtonColors[config.declineColor],
    video = config.videoCallIcon,
)

/**
 * Foreground service types. Waiting is `specialUse`: Android 15+ does not let `phoneCall`
 * or `microphone` services start at boot. While a call rings or goes on, `phoneCall` is
 * added (the call is registered with Telecom); once answered also `microphone`, so the
 * other side still hears us if the call screen goes to the background, only when the
 * microphone permission is granted, or Android refuses the start.
 */
internal fun serviceTypes(alert: CallAlert, micGranted: Boolean): Int {
    var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
    if (alert !is CallAlert.Quiet) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
    if (alert is CallAlert.InCall && micGranted) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
    return types
}

/**
 * Why the call left Telecom (only LOCAL, REMOTE, MISSED and REJECTED are accepted). The
 * engine does not tell who hung up an answered call, nor a decline from a miss.
 */
internal fun telecomDisconnectCause(state: CallState): Int = when (state) {
    is CallState.Ended -> when (state.reason) {
        EndReason.MISSED -> DisconnectCause.MISSED
        EndReason.ANSWERED_ELSEWHERE -> DisconnectCause.REMOTE
        EndReason.HUNG_UP -> DisconnectCause.LOCAL
    }
    else -> DisconnectCause.LOCAL
}

/** The service runs only while there is a SIP account to keep registered. */
internal fun shouldRunService(config: DoorbellConfig): Boolean = config.sipAccount() != null

/** The call screen closes once the engine is idle again (the end was already shown). */
internal fun callScreenDone(state: CallState): Boolean = state == CallState.Idle

/**
 * Period of the keep-alive alarm that renews the registration. In Doze, Android runs
 * while-idle alarms at most about every 9 minutes, and PJSIP's own refresh timer does not
 * run while the CPU sleeps: the alarm renews well within [REGISTRATION_EXPIRES_SEC].
 */
internal const val KEEP_ALIVE_INTERVAL_MS = 10 * 60 * 1000L

/** What still stops the doorbell from ringing with the app closed, in the order to fix it. */
enum class BackgroundIssue { LOCAL_NETWORK_OFF, NOTIFICATIONS_OFF, FULL_SCREEN_OFF, BATTERY_OPTIMIZED }

/**
 * @param localNetworkAllowed Android 17+ blocks the home network (the PBX, the door station)
 *   to apps targeting it until the user allows "nearby devices / local network".
 * @param notificationsAllowed for the app and for the doorbell calls channel.
 */
internal fun backgroundIssues(
    localNetworkAllowed: Boolean,
    notificationsAllowed: Boolean,
    fullScreenAllowed: Boolean,
    batteryUnrestricted: Boolean,
): List<BackgroundIssue> = buildList {
    if (!localNetworkAllowed) add(BackgroundIssue.LOCAL_NETWORK_OFF)
    if (!notificationsAllowed) add(BackgroundIssue.NOTIFICATIONS_OFF)
    if (!fullScreenAllowed) add(BackgroundIssue.FULL_SCREEN_OFF)
    if (!batteryUnrestricted) add(BackgroundIssue.BATTERY_OPTIMIZED)
}
