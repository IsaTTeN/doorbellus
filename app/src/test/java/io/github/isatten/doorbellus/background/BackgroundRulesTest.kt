package io.github.isatten.doorbellus.background

import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
import android.telecom.DisconnectCause
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.EndReason
import io.github.isatten.doorbellus.sip.REGISTRATION_EXPIRES_SEC
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundRulesTest {
    @Test fun `ringing shows the call with the caller and its id`() =
        assertEquals(CallAlert.Ring("Door", 7), callAlert(CallState.Incoming("Door", 7)))

    @Test fun `an answered call is in call`() =
        assertEquals(CallAlert.InCall("Door", 7), callAlert(CallState.Active("Door", 7)))

    @Test fun `our call to the doorbell is in call, calling until it answers`() {
        assertEquals(
            CallAlert.InCall("Door", 7, calling = true),
            callAlert(CallState.Outgoing("Door", 7)),
        )
        assertEquals(CallAlert.InCall("Door", 7), callAlert(CallState.Active("Door", 7)))
    }

    @Test fun `our call to the doorbell shows the doorbell's own name`() = assertEquals(
        CallAlert.InCall("Gate", 7, calling = true),
        callAlert(
            CallState.Outgoing("9010", 7, "9010"),
            listOf(Doorbell(id = "g", name = "Gate", sipCaller = "9010")),
        ),
    )

    @Test fun `telecom hears a refused call to the doorbell as remote, a cancelled one as local`() {
        listOf(EndReason.BUSY, EndReason.NO_ANSWER, EndReason.UNREACHABLE).forEach {
            assertEquals(DisconnectCause.REMOTE, telecomDisconnectCause(CallState.Ended(it)))
        }
        assertEquals(
            DisconnectCause.LOCAL,
            telecomDisconnectCause(CallState.Ended(EndReason.CANCELLED)),
        )
    }

    @Test fun `two calls in a row from the same door are two alerts`() = assertNotEquals(
        callAlert(CallState.Incoming("Door", 1)),
        callAlert(CallState.Incoming("Door", 2)),
    )

    @Test fun `idle and every kind of end are quiet`() {
        assertEquals(CallAlert.Quiet, callAlert(CallState.Idle))
        EndReason.entries.forEach { assertEquals(CallAlert.Quiet, callAlert(CallState.Ended(it))) }
    }

    @Test fun `a ringing call rings through the notification while the app is not in front`() =
        assertEquals(Ringing.NOTIFICATION, ringing(CallAlert.Ring("Door", 7), appInFront = false))

    @Test fun `with the call screen in front, the notification rings under it without heads-up`() =
        assertEquals(Ringing.SCREEN, ringing(CallAlert.Ring("Door", 7), appInFront = true))

    @Test fun `over the lock screen the notification keeps ringing under the call screen`() =
        assertEquals(
            Ringing.NOTIFICATION,
            ringing(CallAlert.Ring("Door", 7), appInFront = true, locked = true),
        )

    @Test fun `a call screen left for another app rings with its heads-up again`() = assertEquals(
        Ringing.NOTIFICATION,
        ringing(CallAlert.Ring("Door", 7), appInFront = false, locked = false),
    )

    @Test fun `nothing rings without a ringing call`() {
        listOf(true, false).forEach { inFront ->
            assertEquals(Ringing.NONE, ringing(CallAlert.Quiet, inFront))
            assertEquals(Ringing.NONE, ringing(CallAlert.InCall("Door", 7), inFront))
        }
    }

    @Test fun `the call shows the calling doorbell's name, the PBX's otherwise`() {
        val front = Doorbell(id = "f", name = " Front door ", sipCaller = "9010")
        val gate = Doorbell(id = "g", name = "Gate", sipCaller = "9011")
        assertEquals(
            CallAlert.Ring("Front door", 7),
            callAlert(CallState.Incoming("Door", 7, "9010"), listOf(front, gate)),
        )
        assertEquals(
            CallAlert.InCall("Gate", 7),
            callAlert(CallState.Active("Door", 7, "9011"), listOf(front, gate)),
        )
        assertEquals(
            CallAlert.Ring("Door", 7),
            callAlert(CallState.Incoming("Door", 7, "9099"), listOf(front, gate)),
        )
        assertEquals(
            CallAlert.Ring("Door", 7),
            callAlert(CallState.Incoming("Door", 7, "9010"), listOf(front.copy(name = " "))),
        )
        assertEquals(CallAlert.Ring("Door", 7), callAlert(CallState.Incoming("Door", 7, "9010")))
    }

    @Test fun `answer shows a camera only when asked`() {
        assertFalse(callLook(DoorbellConfig()).video)
        assertTrue(callLook(DoorbellConfig(videoCallIcon = true)).video)
    }

    @Test fun `the view button shows unless switched off`() {
        assertTrue(callLook(DoorbellConfig()).view)
        assertFalse(callLook(DoorbellConfig(viewButton = false)).view)
    }

    @Test fun `waiting is special use only`() = assertEquals(
        FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        serviceTypes(CallAlert.Quiet, micGranted = true),
    )

    @Test fun `ringing adds phone call but never the microphone`() = assertEquals(
        FOREGROUND_SERVICE_TYPE_SPECIAL_USE or FOREGROUND_SERVICE_TYPE_PHONE_CALL,
        serviceTypes(CallAlert.Ring("Door", 7), micGranted = true),
    )

    @Test fun `an answered call adds phone call and the microphone`() = assertEquals(
        FOREGROUND_SERVICE_TYPE_SPECIAL_USE or FOREGROUND_SERVICE_TYPE_PHONE_CALL or
            FOREGROUND_SERVICE_TYPE_MICROPHONE,
        serviceTypes(CallAlert.InCall("Door", 7), micGranted = true),
    )

    @Test fun `no microphone type without the permission`() = assertEquals(
        FOREGROUND_SERVICE_TYPE_SPECIAL_USE or FOREGROUND_SERVICE_TYPE_PHONE_CALL,
        serviceTypes(CallAlert.InCall("Door", 7), micGranted = false),
    )

    @Test fun `telecom hears missed calls as missed`() = assertEquals(
        DisconnectCause.MISSED,
        telecomDisconnectCause(CallState.Ended(EndReason.MISSED)),
    )

    @Test fun `telecom hears a call answered elsewhere as ended remotely`() = assertEquals(
        DisconnectCause.REMOTE,
        telecomDisconnectCause(CallState.Ended(EndReason.ANSWERED_ELSEWHERE)),
    )

    @Test fun `telecom hears a hung up call as local`() = assertEquals(
        DisconnectCause.LOCAL,
        telecomDisconnectCause(CallState.Ended(EndReason.HUNG_UP)),
    )

    @Test fun `telecom hears an already cleared call as local`() =
        assertEquals(DisconnectCause.LOCAL, telecomDisconnectCause(CallState.Idle))

    @Test fun `telecom only gets the causes it accepts`() {
        val accepted = setOf(
            DisconnectCause.LOCAL,
            DisconnectCause.REMOTE,
            DisconnectCause.MISSED,
            DisconnectCause.REJECTED,
        )
        EndReason.entries.forEach {
            assertTrue(telecomDisconnectCause(CallState.Ended(it)) in accepted)
        }
    }

    @Test fun `the service runs only with a complete sip account`() {
        assertTrue(shouldRunService(DoorbellConfig(sipServer = "pbx.example", sipUser = "9002")))
        assertFalse(shouldRunService(DoorbellConfig()))
        assertFalse(shouldRunService(DoorbellConfig(sipServer = "pbx.example")))
        assertFalse(
            shouldRunService(
                DoorbellConfig(
                    doorbells = listOf(Doorbell(host = "192.0.2.10", username = "viewer")),
                ),
            ),
        )
    }

    @Test fun `the call screen stays until the end was shown`() {
        assertFalse(callScreenDone(CallState.Incoming("Door")))
        assertFalse(callScreenDone(CallState.Active("Door")))
        assertFalse(callScreenDone(CallState.Ended(EndReason.MISSED)))
        assertTrue(callScreenDone(CallState.Idle))
    }

    @Test fun `the service stays off while the sip line is switched off`() = assertFalse(
        shouldRunService(
            DoorbellConfig(sipEnabled = false, sipServer = "pbx.example", sipUser = "9002"),
        ),
    )

    @Test fun `registration outlives several missed keep-alives`() =
        assertTrue(REGISTRATION_EXPIRES_SEC * 1000L >= 3 * KEEP_ALIVE_INTERVAL_MS)

    @Test fun `keep-alive is not faster than doze allows`() =
        assertTrue(KEEP_ALIVE_INTERVAL_MS >= 9 * 60 * 1000L)

    @Test fun `nothing to fix when everything is allowed`() =
        assertEquals(emptyList<BackgroundIssue>(), backgroundIssues(true, true, true, true))

    @Test fun `issues come in the order to fix them`() = assertEquals(
        listOf(
            BackgroundIssue.LOCAL_NETWORK_OFF,
            BackgroundIssue.NOTIFICATIONS_OFF,
            BackgroundIssue.FULL_SCREEN_OFF,
            BackgroundIssue.BATTERY_OPTIMIZED,
        ),
        backgroundIssues(
            localNetworkAllowed = false,
            notificationsAllowed = false,
            fullScreenAllowed = false,
            batteryUnrestricted = false,
        ),
    )

    @Test fun `each issue on its own`() {
        assertEquals(
            listOf(BackgroundIssue.LOCAL_NETWORK_OFF),
            backgroundIssues(false, true, true, true),
        )
        assertEquals(
            listOf(BackgroundIssue.NOTIFICATIONS_OFF),
            backgroundIssues(true, false, true, true),
        )
        assertEquals(
            listOf(BackgroundIssue.FULL_SCREEN_OFF),
            backgroundIssues(true, true, false, true),
        )
        assertEquals(
            listOf(BackgroundIssue.BATTERY_OPTIMIZED),
            backgroundIssues(true, true, true, false),
        )
    }

    @Test
    fun warnsThatItStoppedOnlyWhenItShouldListenAndDoesNot() {
        assertTrue(warnStopped(serviceRunning = false, shouldRun = true))
        assertFalse(warnStopped(serviceRunning = true, shouldRun = true)) // a late alarm
        assertFalse(warnStopped(serviceRunning = false, shouldRun = false)) // no SIP account
        assertFalse(warnStopped(serviceRunning = true, shouldRun = false))
    }
}
