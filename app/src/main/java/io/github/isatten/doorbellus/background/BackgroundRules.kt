package io.github.isatten.doorbellus.background

import android.content.pm.ServiceInfo
import android.telecom.DisconnectCause
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.data.forCaller
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.EndReason
import io.github.isatten.doorbellus.sip.REGISTRATION_EXPIRES_SEC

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

    /**
     * Answered, or we call the doorbell ([calling]: not answered yet): ongoing call
     * notification, microphone allowed in background.
     */
    data class InCall(val from: String, val callId: Long, val calling: Boolean = false) : CallAlert
}

/** Who a call shows as calling: its doorbell's name, or the PBX's caller name. */
internal fun callerName(from: String, caller: String, doorbells: List<Doorbell>): String =
    doorbells.forCaller(caller)?.name?.trim()?.ifEmpty { null } ?: from

/** [doorbells]: to show the calling doorbell's name instead of the PBX's. */
internal fun callAlert(state: CallState, doorbells: List<Doorbell> = emptyList()): CallAlert =
    when (state) {
        is CallState.Incoming -> CallAlert.Ring(
            callerName(state.from, state.caller, doorbells),
            state.id,
        )
        is CallState.Outgoing -> CallAlert.InCall(
            callerName(state.to, state.caller, doorbells),
            state.id,
            calling = true,
        )
        is CallState.Active -> CallAlert.InCall(
            callerName(state.from, state.caller, doorbells),
            state.id,
        )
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
     * The call screen in front, unlocked: the app was open when the call came, or the user
     * tapped View. The ringing notification moves to a channel without heads-up, which
     * would only cover the call screen, and keeps ringing under it. The system plays the
     * ringtone, so the volume buttons silence it: while a Telecom call rings, Android
     * keeps those buttons to itself and silences notification sounds, never the app's own.
     */
    SCREEN,
}

/**
 * The call rings the same however its screen was opened: always through the
 * notification, until the user answers, declines, or silences it with a volume button; the
 * door's sound plays along with it if "listen" is on.
 *
 * @param locked over the lock screen the notification shows no heads-up: it keeps ringing
 *   as it is under the call screen.
 */
internal fun ringing(alert: CallAlert, appInFront: Boolean, locked: Boolean = false): Ringing =
    when {
        alert !is CallAlert.Ring -> Ringing.NONE
        !appInFront || locked -> Ringing.NOTIFICATION
        else -> Ringing.SCREEN
    }

/** How the call notification looks, from the settings. */
internal data class CallLook(
    /** Answer shows a camera (video call) instead of a phone. */
    val video: Boolean = false,
    /** A View button besides Answer and Decline; without it, tapping the notification still opens the call screen. */
    val view: Boolean = true,
)

internal fun callLook(config: DoorbellConfig) = CallLook(
    video = config.videoCallIcon,
    view = config.viewButton,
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
    if (alert is CallAlert.InCall && micGranted) {
        types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
    }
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
        EndReason.HUNG_UP, EndReason.TRANSFERRED, EndReason.CANCELLED -> DisconnectCause.LOCAL
        EndReason.DECLINED -> DisconnectCause.REJECTED
        // Our call to the doorbell, refused or unanswered on its side.
        EndReason.BUSY, EndReason.NO_ANSWER, EndReason.UNREACHABLE -> DisconnectCause.REMOTE
    }
    else -> DisconnectCause.LOCAL
}

/** The service runs only while there is a SIP account to keep registered. */
internal fun shouldRunService(config: DoorbellConfig): Boolean = config.sipAccount() != null

/**
 * Whether a keep-alive alarm that finds no service should warn that the app stopped listening:
 * the process was killed (not force-stopped, which cancels the alarm) while it should listen.
 */
internal fun warnStopped(serviceRunning: Boolean, shouldRun: Boolean): Boolean =
    !serviceRunning && shouldRun

/** The call screen closes once the engine is idle again (the end was already shown). */
internal fun callScreenDone(state: CallState): Boolean = state == CallState.Idle

/**
 * Period of the keep-alive alarm that renews the registration. In Doze, Android runs
 * while-idle alarms at most about every 9 minutes, and PJSIP's own refresh timer does not
 * run while the CPU sleeps: the alarm renews well within [REGISTRATION_EXPIRES_SEC].
 */
internal const val KEEP_ALIVE_INTERVAL_MS = 10 * 60 * 1000L

/** What still stops the doorbell from ringing with the app closed, in the order to fix it. */
enum class BackgroundIssue {
    LOCAL_NETWORK_OFF,
    NOTIFICATIONS_OFF,
    FULL_SCREEN_OFF,
    BATTERY_OPTIMIZED,
}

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

/**
 * Whether the app has been without the SIP server long enough to warn: [minutes] (the
 * setting, 0: never) since [offlineSince], both on the elapsedRealtime clock, which goes on
 * while the phone sleeps (a coroutine's delay does not).
 */
internal fun offlineAlertDue(offlineSince: Long, now: Long, minutes: Int): Boolean =
    minutes > 0 && now - offlineSince >= minutes * 60_000L
