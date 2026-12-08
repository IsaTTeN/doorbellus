package io.github.isatten.doorbellus.background

import android.content.pm.ServiceInfo
import android.telecom.DisconnectCause
import io.github.isatten.doorbellus.data.DoorbellConfig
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

    /** Answered: ongoing call notification, microphone allowed in background. */
    data class InCall(val from: String, val callId: Long) : CallAlert
}

internal fun callAlert(state: CallState): CallAlert = when (state) {
    is CallState.Incoming -> CallAlert.Ring(state.from, state.id)
    is CallState.Active -> CallAlert.InCall(state.from, state.id)
    is CallState.Ended, CallState.Idle -> CallAlert.Quiet
}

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

/**
 * Master switch of background calls. It stays off until the last step lands, so `main` is
 * either as before or has the whole service, never half of it (a fixed notification that
 * never rings, or a registration that expires in Doze).
 *
 * SWITCH(step 5): turn on in the last PR, once the service is complete.
 */
internal const val BACKGROUND_CALLS_ENABLED = false

/**
 * The service runs only while background calls are on and there is a SIP account to keep
 * registered.
 */
internal fun shouldRunService(config: DoorbellConfig, enabled: Boolean = BACKGROUND_CALLS_ENABLED): Boolean =
    enabled && config.sipAccount() != null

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
