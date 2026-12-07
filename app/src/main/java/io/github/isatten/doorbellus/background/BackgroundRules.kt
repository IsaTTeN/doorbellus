package io.github.isatten.doorbellus.background

import android.content.pm.ServiceInfo
import android.telecom.DisconnectCause
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.REGISTRATION_EXPIRES_SEC

/*
 * Pure decisions of the background service, kept apart from Android so they can be unit
 * tested on the JVM. CallService, CallActivity and the receivers call these.
 *
 * Skeleton: the bodies marked STUB(step 1) return fixed values that keep the app as it is
 * on main (the service never starts). Step 1 writes them and enables BackgroundRulesTest.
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

/** STUB(step 1): Incoming -> Ring, Active -> InCall, anything else -> Quiet. */
internal fun callAlert(state: CallState): CallAlert = CallAlert.Quiet

/**
 * Foreground service types: `specialUse` while waiting (Android 15+ does not let
 * `phoneCall` or `microphone` start at boot), plus `phoneCall` while a call rings or goes
 * on, plus `microphone` once answered if the permission is granted.
 *
 * STUB(step 1): always `specialUse`.
 */
internal fun serviceTypes(alert: CallAlert, micGranted: Boolean): Int =
    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE

/**
 * Why the call left Telecom (only LOCAL, REMOTE, MISSED and REJECTED are accepted).
 *
 * STUB(step 1): MISSED -> MISSED, ANSWERED_ELSEWHERE -> REMOTE, the rest -> LOCAL.
 */
internal fun telecomDisconnectCause(state: CallState): Int = DisconnectCause.LOCAL

/**
 * The service runs only while there is a SIP account to keep registered.
 *
 * STUB(step 1): `config.sipAccount() != null`. Until then the service never starts.
 */
internal fun shouldRunService(config: DoorbellConfig): Boolean = false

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
 *
 * STUB(step 1): one issue per `false`, in the enum's order.
 */
internal fun backgroundIssues(
    localNetworkAllowed: Boolean,
    notificationsAllowed: Boolean,
    fullScreenAllowed: Boolean,
    batteryUnrestricted: Boolean,
): List<BackgroundIssue> = emptyList()
