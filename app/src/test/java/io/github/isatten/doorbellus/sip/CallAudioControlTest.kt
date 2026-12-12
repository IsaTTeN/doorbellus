package io.github.isatten.doorbellus.sip

import io.github.isatten.doorbellus.sip.AudioOutput.BLUETOOTH
import io.github.isatten.doorbellus.sip.AudioOutput.EARPIECE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The answered call's microphone and output state, driven as the engine does, with fake PJSIP and Android. */
class CallAudioControlTest {
    /** PJSIP's microphone level: the last one set, and whether setting it works. */
    private class FakeGain : MicrophoneGain {
        var works = true
        var level: Float = 1f
        var calls = 0
        override fun set(off: Boolean): Boolean {
            calls++
            if (works) level = if (off) 0f else 1f
            return works
        }
    }

    /** Android's phone-wide microphone mute (Telecom's). */
    private class FakePlatform : PlatformMute {
        var muted = false
        var stuck = false
        override fun clear(): Boolean {
            if (!stuck) muted = false
            return !muted
        }
    }

    private val gain = FakeGain()
    private val platform = FakePlatform()
    private val control = CallAudioControl(gain, platform)
    private val audio get() = control.state.value

    @Test fun `a call starts with the microphone on and connected`() {
        assertTrue(control.answer(1, telecom = false))
        assertEquals(1f, gain.level)
        assertTrue(audio.microphoneConnected)
        assertFalse(audio.microphoneOff)
    }

    @Test fun `unmuting here after a system mute lets our voice through at once`() {
        control.answer(1, telecom = true)
        control.systemMute(1, true)
        platform.muted = true
        assertEquals(0f, gain.level)
        assertTrue(audio.microphoneOff)
        // Our own mute flag is already off: pressing the button must still unmute.
        control.mute(1, false)
        assertFalse(platform.muted)
        assertEquals(1f, gain.level)
        assertFalse(audio.systemMuted)
        assertFalse(audio.microphoneOff)
    }

    @Test fun `an Android mute that cannot be lifted keeps the button off, and a new press retries`() {
        control.answer(1, telecom = true)
        control.systemMute(1, true)
        platform.muted = true
        platform.stuck = true
        control.mute(1, false)
        assertTrue(audio.systemMuted)
        assertTrue(audio.microphoneOff) // never "on" while the visitor hears nothing
        assertEquals(0f, gain.level)
        platform.stuck = false
        control.mute(1, false)
        assertFalse(audio.microphoneOff)
        assertEquals(1f, gain.level)
    }

    @Test fun `the system's unmute leaves our own mute in place`() {
        control.answer(1, telecom = true)
        control.systemMute(1, false)
        control.mute(1, true)
        control.systemMute(1, true)
        control.systemMute(1, false)
        assertTrue(audio.microphoneOff)
        assertEquals(0f, gain.level)
    }

    @Test fun `a mute that cannot be applied keeps the microphone out of the call`() {
        control.answer(1, telecom = false)
        gain.works = false
        control.mute(1, true)
        assertEquals(1f, gain.level) // PJSIP still at full level...
        assertFalse(audio.microphoneConnected) // ...so out of the call and the recording
        assertTrue(audio.microphoneOff)
        assertTrue(audio.microphonePending)
        // The engine's retry, once PJSIP takes it.
        gain.works = true
        control.retry(1)
        assertEquals(0f, gain.level)
        assertFalse(audio.microphonePending)
        assertTrue(audio.microphoneOff)
    }

    @Test fun `a system mute is kept when its level fails, and applied on retry`() {
        control.answer(1, telecom = true)
        control.systemMute(1, false)
        gain.works = false
        control.systemMute(1, true)
        // Telecom will not say it again (distinctUntilChanged): the request must stay.
        assertTrue(audio.systemMuted)
        assertFalse(audio.microphoneConnected)
        gain.works = true
        control.retry(1)
        assertEquals(0f, gain.level)
        assertTrue(audio.microphoneConnected) // muted at level 0: safe to connect again
        assertTrue(audio.microphoneOff)
    }

    @Test fun `a mute made while ringing is applied on answer`() {
        control.systemMute(1, true)
        control.answer(1, telecom = true)
        assertTrue(audio.systemMuted)
        assertEquals(0f, gain.level)
        assertTrue(audio.microphoneOff)
    }

    @Test fun `answering twice keeps the mute made before answering`() {
        control.systemMute(1, true)
        assertTrue(control.answer(1, telecom = true))
        // The app and a watch answered at once: the second must not reset the first.
        assertFalse(control.answer(1, telecom = true))
        assertTrue(audio.systemMuted)
        assertEquals(0f, gain.level)
    }

    @Test fun `with Telecom the microphone waits for its mute`() {
        control.answer(1, telecom = true)
        assertFalse(audio.microphoneConnected)
        control.systemMute(1, false)
        assertTrue(audio.microphoneConnected)
    }

    @Test fun `if Telecom never tells its mute the microphone goes on without it`() {
        control.answer(1, telecom = true)
        control.systemMuteUnknown(1)
        assertTrue(audio.microphoneConnected)
    }

    @Test fun `late work for an old call leaves the next one alone`() {
        control.answer(1, telecom = false)
        control.answer(2, telecom = false)
        gain.calls = 0
        control.mute(1, true)
        control.retry(1)
        control.requestSpeaker(1, false)
        control.routed(1, EARPIECE, EARPIECE)
        control.systemMuteUnknown(1)
        assertEquals(0, gain.calls)
        assertEquals(2L, audio.callId)
        assertFalse(audio.muted)
        assertNull(audio.speakerRequest)
        assertTrue(audio.speaker)
        // A system mute for the old call is not the new call's.
        control.systemMute(1, true)
        assertFalse(audio.systemMuted)
    }

    @Test fun `the button shows the output confirmed, not the one asked`() {
        control.answer(1, telecom = true)
        control.requestSpeaker(1, false)
        assertTrue(audio.speaker)
        assertEquals(SpeakerRequest(on = false, seq = 1), audio.speakerRequest)
        control.routed(1, BLUETOOTH, BLUETOOTH)
        assertFalse(audio.speaker)
        assertEquals(BLUETOOTH, audio.personal)
        control.requestSpeaker(1, true)
        assertEquals(2, audio.speakerRequest?.seq)
    }
}
