package io.github.isatten.doorbellus.log

import android.app.ApplicationExitInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class LastExitTest {
    @Test
    fun namesTheReasonsThatTellWhoClosedTheApp() {
        assertEquals("user_stopped", exitReasonName(ApplicationExitInfo.REASON_USER_STOPPED))
        assertEquals("user_requested", exitReasonName(ApplicationExitInfo.REASON_USER_REQUESTED))
        assertEquals("low_memory", exitReasonName(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertEquals("crash", exitReasonName(ApplicationExitInfo.REASON_CRASH))
    }

    @Test
    fun keepsTheNumberOfAReasonItDoesNotKnow() {
        assertEquals("unknown (99)", exitReasonName(99))
    }
}
