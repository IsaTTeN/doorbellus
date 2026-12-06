package io.github.isatten.doorbellus.background

import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.EndReason
import io.github.isatten.doorbellus.sip.REGISTRATION_EXPIRES_SEC
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundRulesTest {
    @Test fun `ringing shows the call with the caller`() =
        assertEquals(CallAlert.Ring("Door"), callAlert(CallState.Incoming("Door")))

    @Test fun `an answered call is in call`() =
        assertEquals(CallAlert.InCall("Door"), callAlert(CallState.Active("Door")))

    @Test fun `idle and every kind of end are quiet`() {
        assertEquals(CallAlert.Quiet, callAlert(CallState.Idle))
        EndReason.entries.forEach { assertEquals(CallAlert.Quiet, callAlert(CallState.Ended(it))) }
    }

    @Test fun `cpu stays awake only while a call rings or goes on`() {
        assertTrue(CallAlert.Ring("Door").keepsCpuAwake)
        assertTrue(CallAlert.InCall("Door").keepsCpuAwake)
        assertFalse(CallAlert.Quiet.keepsCpuAwake)
    }

    @Test fun `waiting is special use only`() {
        assertEquals(FOREGROUND_SERVICE_TYPE_SPECIAL_USE, serviceTypes(CallAlert.Quiet, micGranted = true))
        assertEquals(FOREGROUND_SERVICE_TYPE_SPECIAL_USE, serviceTypes(CallAlert.Ring("Door"), micGranted = true))
    }

    @Test fun `an answered call adds the microphone`() = assertEquals(
        FOREGROUND_SERVICE_TYPE_SPECIAL_USE or FOREGROUND_SERVICE_TYPE_MICROPHONE,
        serviceTypes(CallAlert.InCall("Door"), micGranted = true),
    )

    @Test fun `no microphone type without the permission`() =
        assertEquals(FOREGROUND_SERVICE_TYPE_SPECIAL_USE, serviceTypes(CallAlert.InCall("Door"), micGranted = false))

    @Test fun `the service runs only with a complete sip account`() {
        assertTrue(shouldRunService(DoorbellConfig(sipServer = "pbx.example", sipUser = "9002")))
        assertFalse(shouldRunService(DoorbellConfig()))
        assertFalse(shouldRunService(DoorbellConfig(sipServer = "pbx.example")))
        assertFalse(shouldRunService(DoorbellConfig(host = "192.0.2.10", username = "viewer")))
    }

    @Test fun `the call screen stays until the end was shown`() {
        assertFalse(callScreenDone(CallState.Incoming("Door")))
        assertFalse(callScreenDone(CallState.Active("Door")))
        assertFalse(callScreenDone(CallState.Ended(EndReason.MISSED)))
        assertTrue(callScreenDone(CallState.Idle))
    }

    @Test fun `registration outlives several missed keep-alives`() =
        assertTrue(REGISTRATION_EXPIRES_SEC * 1000L >= 3 * KEEP_ALIVE_INTERVAL_MS)

    @Test fun `keep-alive is not faster than doze allows`() =
        assertTrue(KEEP_ALIVE_INTERVAL_MS >= 9 * 60 * 1000L)

    @Test fun `nothing to fix when everything is allowed`() =
        assertEquals(emptyList<BackgroundIssue>(), backgroundIssues(true, true, true))

    @Test fun `issues come in the order to fix them`() = assertEquals(
        listOf(BackgroundIssue.NOTIFICATIONS_OFF, BackgroundIssue.FULL_SCREEN_OFF, BackgroundIssue.BATTERY_OPTIMIZED),
        backgroundIssues(notificationsAllowed = false, fullScreenAllowed = false, batteryUnrestricted = false),
    )

    @Test fun `each issue on its own`() {
        assertEquals(listOf(BackgroundIssue.NOTIFICATIONS_OFF), backgroundIssues(false, true, true))
        assertEquals(listOf(BackgroundIssue.FULL_SCREEN_OFF), backgroundIssues(true, false, true))
        assertEquals(listOf(BackgroundIssue.BATTERY_OPTIMIZED), backgroundIssues(true, true, false))
    }
}
