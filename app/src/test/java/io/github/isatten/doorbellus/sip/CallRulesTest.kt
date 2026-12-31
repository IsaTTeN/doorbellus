package io.github.isatten.doorbellus.sip

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayNameTest {
    @Test fun `quoted display name wins`() =
        assertEquals("Doorbell", displayName("\"Doorbell\" <sip:9001@192.0.2.1>"))

    @Test fun `leading spaces before the quoted name are allowed`() =
        assertEquals("Front door", displayName("   \"Front door\" <sip:9001@pbx>"))

    @Test fun `user part when there is no display name`() =
        assertEquals("9001", displayName("<sip:9001@192.0.2.1>"))

    @Test fun `user part of a bare uri`() = assertEquals(
        "9001",
        displayName("sip:9001@pbx.example"),
    )

    @Test fun `user part keeps uri parameters before the at sign`() =
        assertEquals("9001;user=phone", displayName("sip:9001;user=phone@pbx"))

    @Test fun `user part of a uri without host stops at the bracket`() =
        assertEquals("9001", displayName("<sip:9001>"))

    @Test fun `empty quotes fall back to the user part`() =
        assertEquals("9001", displayName("\"\" <sip:9001@pbx>"))

    @Test fun `unquoted display name is ignored and the user part is used`() =
        assertEquals("9001", displayName("Doorbell <sip:9001@pbx>"))

    @Test fun `quoted name not at the start is ignored`() =
        assertEquals("9001", displayName("<sip:9001@pbx> \"Doorbell\""))

    @Test fun `unknown scheme is returned as is`() =
        assertEquals("tel:+358401234567", displayName("tel:+358401234567"))

    @Test fun `sips uri is returned as is`() =
        assertEquals("<sips:9001@pbx>", displayName("<sips:9001@pbx>"))

    @Test fun `empty uri stays empty`() = assertEquals("", displayName(""))

    @Test fun `unicode display name`() =
        assertEquals("Portería Ñandú", displayName("\"Portería Ñandú\" <sip:9001@pbx>"))
}

class DtmfGroupsTest {
    @Test fun `code without commas is one group`() = assertEquals(
        listOf("1234#"),
        dtmfGroups("1234#"),
    )

    @Test fun `each comma separates a group`() = assertEquals(
        listOf("1", "2", "3"),
        dtmfGroups("1,2,3"),
    )

    @Test fun `groups keep several digits`() = assertEquals(
        listOf("12", "34*"),
        dtmfGroups("12,34*"),
    )

    @Test fun `spaces around groups are trimmed`() = assertEquals(
        listOf("1", "2"),
        dtmfGroups(" 1 , 2 "),
    )

    @Test fun `spaces inside a group are kept`() = assertEquals(listOf("1 2"), dtmfGroups("1 2"))

    @Test fun `empty groups are dropped`() = assertEquals(listOf("1", "2"), dtmfGroups(",1,,,2,"))

    @Test fun `blank groups are dropped`() = assertEquals(listOf("1", "2"), dtmfGroups("1, ,2"))

    @Test fun `empty code sends nothing`() = assertEquals(emptyList<String>(), dtmfGroups(""))

    @Test fun `only commas sends nothing`() = assertEquals(emptyList<String>(), dtmfGroups(",,,"))

    @Test fun `only spaces sends nothing`() = assertEquals(emptyList<String>(), dtmfGroups("   "))

    @Test fun `pause between groups is half a second`() = assertEquals(500L, DTMF_PAUSE_MS)
}

class PendingDtmfTest {
    private val first = Any()
    private val second = Any()
    private val active = CallState.Active("Doorbell")

    @Test fun `sent to the same call while answered`() =
        assertTrue(shouldSendPendingDtmf(first, first, active))

    @Test fun `dropped when the call ended and there is no call`() =
        assertFalse(shouldSendPendingDtmf(first, null, CallState.Ended(EndReason.HUNG_UP)))

    @Test fun `dropped when another call was answered during the pause`() =
        assertFalse(shouldSendPendingDtmf(first, second, active))

    @Test fun `dropped when another call is ringing during the pause`() =
        assertFalse(shouldSendPendingDtmf(first, second, CallState.Incoming("Doorbell")))

    @Test fun `dropped when the same call is no longer answered`() =
        assertFalse(shouldSendPendingDtmf(first, first, CallState.Ended(EndReason.HUNG_UP)))

    @Test fun `equal but different calls are not the same call`() {
        val a = CallState.Active("x")
        val b = CallState.Active("x") // equals(a), but another object
        assertFalse(shouldSendPendingDtmf<Any>(a, b, active))
    }
}

class EndReasonTest {
    @Test fun `ringing call that ends is missed`() = assertEquals(
        EndReason.MISSED,
        endReason(wasRinging = true, lastReason = "Request Terminated"),
    )

    @Test fun `ringing call answered on another phone`() = assertEquals(
        EndReason.ANSWERED_ELSEWHERE,
        endReason(wasRinging = true, lastReason = "Call completed elsewhere"),
    )

    @Test fun `elsewhere is matched case-insensitively`() = assertEquals(
        EndReason.ANSWERED_ELSEWHERE,
        endReason(wasRinging = true, lastReason = "CALL COMPLETED ELSEWHERE"),
    )

    @Test fun `elsewhere is matched anywhere in the reason`() = assertEquals(
        EndReason.ANSWERED_ELSEWHERE,
        endReason(wasRinging = true, lastReason = "answered-elsewhere"),
    )

    @Test fun `ringing call with empty reason is missed`() =
        assertEquals(EndReason.MISSED, endReason(wasRinging = true, lastReason = ""))

    @Test fun `answered call that ends is hung up`() = assertEquals(
        EndReason.HUNG_UP,
        endReason(wasRinging = false, lastReason = "Normal call clearing"),
    )

    @Test fun `answered call is hung up even if the reason says elsewhere`() = assertEquals(
        EndReason.HUNG_UP,
        endReason(wasRinging = false, lastReason = "Call completed elsewhere"),
    )

    @Test fun `ringing call whose CANCEL says elsewhere is answered elsewhere`() = assertEquals(
        EndReason.ANSWERED_ELSEWHERE,
        endReason(wasRinging = true, lastReason = "Request Terminated", cancelledElsewhere = true),
    )

    @Test fun `declining wins over a CANCEL that says elsewhere`() = assertEquals(
        EndReason.DECLINED,
        endReason(
            wasRinging = true,
            lastReason = "Request Terminated",
            declined = true,
            cancelledElsewhere = true,
        ),
    )
}

class AnsweredElsewhereTest {
    private fun cancel(vararg reasons: String) = (
        listOf(
            "CANCEL sip:7003@192.0.2.10:5060;ob SIP/2.0",
            "From: \"Doorbell\" <sip:7010@192.0.2.1>;tag=abc",
            "To: <sip:7003@192.0.2.10;ob>",
            "CSeq: 1 CANCEL",
        ) + reasons + listOf("Content-Length:  0", "", "")
        ).joinToString("\r\n")

    @Test fun `Asterisk's CANCEL when another phone answers`() = assertTrue(
        answeredElsewhere(
            cancel(
                "Reason: SIP;cause=200;text=\"Call completed elsewhere\"",
                "Reason: Q.850;cause=26",
            ),
        ),
    )

    @Test fun `Asterisk's CANCEL when the caller hangs up`() =
        assertFalse(answeredElsewhere(cancel("Reason: Q.850;cause=127")))

    @Test fun `a CANCEL with no reason`() = assertFalse(answeredElsewhere(cancel()))

    @Test fun `SIP cause 200 without text, spaced and lowercase`() =
        assertTrue(answeredElsewhere(cancel("reason: sip ; cause = 200")))

    @Test fun `several reasons in one header`() =
        assertTrue(answeredElsewhere(cancel("Reason: Q.850;cause=26, SIP;cause=200")))

    @Test fun `another SIP cause is not elsewhere`() = assertFalse(
        answeredElsewhere(cancel("Reason: SIP;cause=487;text=\"Request Terminated\"")),
    )

    @Test fun `Q850 cause 200 is not SIP cause 200`() =
        assertFalse(answeredElsewhere(cancel("Reason: Q.850;cause=200")))

    @Test fun `elsewhere in the text is enough`() =
        assertTrue(answeredElsewhere(cancel("Reason: X-PBX;text=\"answered elsewhere\"")))

    @Test fun `elsewhere outside a Reason header does not count`() =
        assertFalse(answeredElsewhere(cancel("Subject: answered elsewhere")))
}

class OutgoingEndReasonTest {
    @Test fun `answered call to the doorbell that ends is hung up`() =
        assertEquals(EndReason.HUNG_UP, outgoingEndReason(answered = true, code = 200))

    @Test fun `answered wins over a later error code`() =
        assertEquals(EndReason.HUNG_UP, outgoingEndReason(answered = true, code = 486))

    @Test fun `cancelled here before it answered`() = assertEquals(
        EndReason.CANCELLED,
        outgoingEndReason(answered = false, code = 487, cancelled = true),
    )

    @Test fun `our own timeout is no answer`() = assertEquals(
        EndReason.NO_ANSWER,
        outgoingEndReason(answered = false, code = 487, timedOut = true),
    )

    @Test fun `busy codes`() = listOf(486, 600, 603).forEach {
        assertEquals("$it", EndReason.BUSY, outgoingEndReason(answered = false, code = it))
    }

    @Test fun `unanswered codes`() = listOf(408, 480, 487).forEach {
        assertEquals("$it", EndReason.NO_ANSWER, outgoingEndReason(answered = false, code = it))
    }

    @Test fun `anything else is unreachable`() = listOf(0, 403, 404, 488, 500, 503).forEach {
        assertEquals("$it", EndReason.UNREACHABLE, outgoingEndReason(answered = false, code = it))
    }
}

class RegistrationStateTest {
    @Test fun `active registration is registered`() = assertEquals(
        RegistrationState.Registered,
        registrationState(regIsActive = true, code = 200, reason = "OK"),
    )

    @Test fun `active wins over any code`() = assertEquals(
        RegistrationState.Registered,
        registrationState(regIsActive = true, code = 408, reason = "Timeout"),
    )

    @Test fun `2xx while not active is a clean unregister`() = assertEquals(
        RegistrationState.Unregistered,
        registrationState(regIsActive = false, code = 200, reason = "OK"),
    )

    @Test fun `any 2xx counts as unregistered`() = assertEquals(
        RegistrationState.Unregistered,
        registrationState(regIsActive = false, code = 299, reason = ""),
    )

    @Test fun `wrong password is a failure with code and reason`() = assertEquals(
        RegistrationState.Failed("401 Unauthorized"),
        registrationState(regIsActive = false, code = 401, reason = "Unauthorized"),
    )

    @Test fun `timeout is a failure`() = assertEquals(
        RegistrationState.Failed("408 Request Timeout"),
        registrationState(regIsActive = false, code = 408, reason = "Request Timeout"),
    )

    @Test fun `1xx is a failure, not a registration`() = assertEquals(
        RegistrationState.Failed("100 Trying"),
        registrationState(regIsActive = false, code = 100, reason = "Trying"),
    )

    @Test fun `300 is just past the 2xx range`() = assertEquals(
        RegistrationState.Failed("300 Multiple"),
        registrationState(regIsActive = false, code = 300, reason = "Multiple"),
    )

    @Test fun `code zero (no answer at all) is a failure`() = assertEquals(
        RegistrationState.Failed("0 "),
        registrationState(regIsActive = false, code = 0, reason = ""),
    )
}

class NeedsReRegisterTest {
    @Test fun `registered does not register again`() =
        assertFalse(needsReRegister(RegistrationState.Registered))

    @Test fun `registering does not register again (PJSIP busy)`() =
        assertFalse(needsReRegister(RegistrationState.Registering))

    @Test fun `unregistered registers again`() =
        assertTrue(needsReRegister(RegistrationState.Unregistered))

    @Test fun `failed registers again`() =
        assertTrue(needsReRegister(RegistrationState.Failed("408 Request Timeout")))
}

class VideoWindowGoneTest {
    @Test fun `no window attached is never gone`() = assertFalse(videoWindowGone(null, null))

    @Test fun `no window attached while the call has one`() = assertFalse(videoWindowGone(null, 0))

    @Test fun `same window is still ours`() = assertFalse(videoWindowGone(0, 0))

    @Test fun `media torn down leaves no incoming window`() = assertTrue(videoWindowGone(0, null))

    @Test fun `new stream got another window`() = assertTrue(videoWindowGone(0, 2))
}

class FirstVideoSizeTest {
    @Test fun `known size is used`() = assertEquals(VideoSize(1280, 720), firstVideoSize(1280, 720))

    @Test fun `portrait size is kept`() = assertEquals(
        VideoSize(720, 1280),
        firstVideoSize(720, 1280),
    )

    @Test fun `unknown size falls back to 16 by 9`() =
        assertEquals(VideoSize(16, 9), firstVideoSize(0, 0))

    @Test fun `zero width falls back`() = assertEquals(VideoSize(16, 9), firstVideoSize(0, 720))

    @Test fun `zero height falls back`() = assertEquals(VideoSize(16, 9), firstVideoSize(1280, 0))

    @Test fun `negative size falls back`() = assertEquals(VideoSize(16, 9), firstVideoSize(-1, -1))

    @Test fun `one by one is a valid size`() = assertEquals(VideoSize(1, 1), firstVideoSize(1, 1))
}

class AcknowledgeEndedTest {
    @Test fun `ended goes back to idle`() {
        for (reason in EndReason.entries) {
            val call = MutableStateFlow<CallState>(CallState.Ended(reason))
            call.acknowledgeEnded(0)
            assertEquals(CallState.Idle, call.value)
        }
    }

    @Test fun `idle stays idle`() {
        val call = MutableStateFlow<CallState>(CallState.Idle)
        call.acknowledgeEnded(0)
        assertEquals(CallState.Idle, call.value)
    }

    @Test fun `a ringing call is not dropped`() {
        val call = MutableStateFlow<CallState>(CallState.Incoming("Doorbell"))
        call.acknowledgeEnded(0)
        assertEquals(CallState.Incoming("Doorbell"), call.value)
    }

    @Test fun `an answered call is not dropped`() {
        val call = MutableStateFlow<CallState>(CallState.Active("Doorbell"))
        call.acknowledgeEnded(0)
        assertEquals(CallState.Active("Doorbell"), call.value)
    }

    @Test fun `a call that arrives while acknowledging is not dropped`() {
        val real = MutableStateFlow<CallState>(CallState.Ended(EndReason.MISSED))
        // The engine thread replaces Ended with a new Incoming call right after we read it.
        val racing = object : MutableStateFlow<CallState> by real {
            override var value: CallState
                get() = real.value.also { real.value = CallState.Incoming("Doorbell") }
                set(v) {
                    real.value = v
                }
        }
        racing.acknowledgeEnded(0)
        assertEquals(CallState.Incoming("Doorbell"), real.value)
    }

    @Test fun `only the end of that call is cleared`() {
        val call = MutableStateFlow<CallState>(CallState.Ended(EndReason.MISSED, 2))
        call.acknowledgeEnded(1) // the screen of call 1 finished showing it, call 2 ended since
        assertEquals(CallState.Ended(EndReason.MISSED, 2), call.value)
        call.acknowledgeEnded(2)
        assertEquals(CallState.Idle, call.value)
    }

    @Test fun `acknowledging twice is harmless`() {
        val call = MutableStateFlow<CallState>(CallState.Ended(EndReason.MISSED))
        call.acknowledgeEnded(0)
        call.acknowledgeEnded(0)
        assertEquals(CallState.Idle, call.value)
    }

    @Test fun `the caller's sip user tells doorbells apart`() {
        assertEquals("9001", sipUser("\"Doorbell\" <sip:9001@192.0.2.1>"))
        assertEquals("9001", sipUser("<sip:9001@pbx:5060;transport=udp>"))
        assertEquals("gate", sipUser("sips:gate@pbx.example"))
        assertEquals("", sipUser("\"No user\" <sip:pbx.example>"))
        assertEquals("", sipUser("garbage"))
    }

    @Test fun `a call declined while it rang is declined, not missed`() {
        assertEquals(
            EndReason.DECLINED,
            endReason(wasRinging = true, lastReason = "Decline", declined = true),
        )
        assertEquals(
            EndReason.HUNG_UP,
            endReason(wasRinging = false, lastReason = "Normal call clearing", declined = true),
        )
    }
}
