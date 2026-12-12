package io.github.isatten.doorbellus.sip

import android.media.AudioDeviceInfo
import androidx.core.telecom.CallEndpointCompat
import io.github.isatten.doorbellus.sip.AudioOutput.BLUETOOTH
import io.github.isatten.doorbellus.sip.AudioOutput.EARPIECE
import io.github.isatten.doorbellus.sip.AudioOutput.SPEAKER
import io.github.isatten.doorbellus.sip.AudioOutput.WIRED_HEADSET
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallAudioTest {
    private val phone = listOf(EARPIECE, SPEAKER)

    @Test fun `each call starts on the loudspeaker with the microphone on`() {
        val audio = CallAudio(callId = 7)
        assertTrue(audio.speaker)
        assertFalse(audio.muted)
        assertFalse(audio.microphoneOff)
        assertFalse(audio.microphonePending)
    }

    @Test fun `the microphone should be off when muted here or by the system`() {
        assertFalse(CallAudio().wantsMicrophoneOff)
        assertTrue(CallAudio(muted = true).wantsMicrophoneOff)
        assertTrue(CallAudio(systemMuted = true).wantsMicrophoneOff)
        // The system's unmute leaves our own mute in place.
        assertTrue(CallAudio(muted = true, systemMuted = true).copy(systemMuted = false).wantsMicrophoneOff)
    }

    @Test fun `unmuting here after a system mute turns the microphone on at once`() {
        val systemMuted = CallAudio(callId = 7, systemMuted = true).microphoneApplied(ok = true)
        assertTrue(systemMuted.microphoneOff)
        // Our own mute flag is already off: the button must still let our voice through.
        val unmuted = systemMuted.mutedHere(false)
        assertFalse(unmuted.systemMuted)
        assertFalse(unmuted.wantsMicrophoneOff)
        assertTrue(unmuted.microphonePending)
        assertFalse(unmuted.microphoneApplied(ok = true).microphoneOff)
    }

    @Test fun `muting here keeps a system mute`() {
        val audio = CallAudio(systemMuted = true).mutedHere(true)
        assertTrue(audio.muted)
        assertTrue(audio.systemMuted)
    }

    @Test fun `the button shows the microphone off only once applied`() {
        val asked = CallAudio(callId = 7).mutedHere(true)
        assertFalse(asked.microphoneOff) // still sending: never "muted" yet
        assertTrue(asked.microphoneApplied(ok = true).microphoneOff)
    }

    @Test fun `a failed level keeps the request for the next try`() {
        // A system mute whose level could not be set: not lost, still pending.
        val failed = CallAudio(callId = 7).copy(systemMuted = true).microphoneApplied(ok = false)
        assertTrue(failed.systemMuted)
        assertFalse(failed.microphoneOff)
        assertTrue(failed.microphonePending)
        // Retried when the call's audio (re)starts.
        val retried = failed.microphoneApplied(ok = true)
        assertTrue(retried.microphoneOff)
        assertFalse(retried.microphonePending)
    }

    @Test fun `a call starts on the loudspeaker only without headphones`() {
        assertTrue(startOnSpeaker(phone))
        assertTrue(startOnSpeaker(listOf(SPEAKER)))
        assertFalse(startOnSpeaker(phone + BLUETOOTH)) // a headset, a car, a watch
        assertFalse(startOnSpeaker(phone + WIRED_HEADSET))
    }

    @Test fun `headphones connected mid-call take the audio`() {
        assertFalse(speakerAfterDevicesChanged(speaker = true, phone, phone + WIRED_HEADSET))
        assertFalse(speakerAfterDevicesChanged(speaker = true, phone + BLUETOOTH, phone + BLUETOOTH + WIRED_HEADSET))
    }

    @Test fun `the loudspeaker comes back once the last headphones are gone`() {
        assertTrue(speakerAfterDevicesChanged(speaker = false, phone + BLUETOOTH, phone))
        // One of two still there: as it was.
        assertFalse(speakerAfterDevicesChanged(speaker = false, phone + BLUETOOTH + WIRED_HEADSET, phone + BLUETOOTH))
    }

    @Test fun `other output changes keep the choice`() {
        assertFalse(speakerAfterDevicesChanged(speaker = false, phone, phone))
        assertTrue(speakerAfterDevicesChanged(speaker = true, phone + BLUETOOTH, phone + BLUETOOTH))
        // Back on the loudspeaker by hand with headphones on: they are not new, it stays.
        assertTrue(speakerAfterDevicesChanged(speaker = true, phone + BLUETOOTH, listOf(SPEAKER, BLUETOOTH)))
    }

    @Test fun `an output picked by the system is kept while it is there`() {
        // The earpiece picked in the system's call UI with a Bluetooth headset connected.
        assertEquals(EARPIECE, chooseOutput(speaker = false, pinned = EARPIECE, phone + BLUETOOTH))
        assertEquals(BLUETOOTH, chooseOutput(speaker = false, pinned = null, phone + BLUETOOTH))
        // Gone, or no longer agreeing with the loudspeaker button: the usual choice.
        assertEquals(EARPIECE, chooseOutput(speaker = false, pinned = BLUETOOTH, phone))
        assertEquals(SPEAKER, chooseOutput(speaker = true, pinned = EARPIECE, phone))
    }

    @Test fun `our button changing asks telecom for the output`() {
        assertEquals(RouteStep.Request(EARPIECE), followRoute(false, speakerChanged = true, currentChanged = false, phone, SPEAKER))
        assertEquals(RouteStep.Request(BLUETOOTH), followRoute(false, speakerChanged = true, currentChanged = false, phone + BLUETOOTH, SPEAKER))
        assertEquals(RouteStep.Request(SPEAKER), followRoute(true, speakerChanged = true, currentChanged = true, phone, EARPIECE))
    }

    @Test fun `the system moving the audio moves our button`() {
        // Picked in the system's call UI, or Telecom moved it to headphones just connected.
        assertEquals(RouteStep.Follow(EARPIECE), followRoute(true, speakerChanged = false, currentChanged = true, phone, EARPIECE))
        assertEquals(RouteStep.Follow(SPEAKER), followRoute(false, speakerChanged = false, currentChanged = true, phone + BLUETOOTH, SPEAKER))
    }

    @Test fun `agreeing or waiting for telecom does nothing`() {
        // Both off the loudspeaker: which personal output is the system's choice.
        assertEquals(RouteStep.None, followRoute(false, speakerChanged = false, currentChanged = true, phone + BLUETOOTH, EARPIECE))
        assertEquals(RouteStep.None, followRoute(true, speakerChanged = true, currentChanged = true, phone, SPEAKER))
        // Only the outputs listed changed: Telecom may still be moving to our last request.
        assertEquals(RouteStep.None, followRoute(true, speakerChanged = false, currentChanged = false, phone + BLUETOOTH, EARPIECE))
        assertEquals(RouteStep.None, followRoute(true, speakerChanged = true, currentChanged = true, phone, null))
    }

    @Test fun `each call starts unmuted by the system too`() = assertFalse(CallAudio(callId = 7).systemMuted)

    @Test fun `loudspeaker on uses the loudspeaker even with headphones`() =
        assertEquals(SPEAKER, chooseOutput(speaker = true, phone + WIRED_HEADSET + BLUETOOTH))

    @Test fun `loudspeaker off uses the earpiece`() =
        assertEquals(EARPIECE, chooseOutput(speaker = false, phone))

    @Test fun `loudspeaker off prefers headphones to the earpiece`() {
        assertEquals(BLUETOOTH, chooseOutput(speaker = false, phone + BLUETOOTH))
        assertEquals(WIRED_HEADSET, chooseOutput(speaker = false, phone + BLUETOOTH + WIRED_HEADSET))
    }

    @Test fun `without an earpiece the loudspeaker is used anyway`() =
        assertEquals(SPEAKER, chooseOutput(speaker = false, listOf(SPEAKER)))

    @Test fun `without a loudspeaker the earpiece is used anyway`() =
        assertEquals(EARPIECE, chooseOutput(speaker = true, listOf(EARPIECE)))

    @Test fun `nothing available chooses nothing`() =
        assertNull(chooseOutput(speaker = true, emptyList()))

    @Test fun `the loudspeaker button names headphones when connected, else the earpiece`() {
        assertEquals(EARPIECE, personalOutput(phone))
        assertEquals(BLUETOOTH, personalOutput(phone + BLUETOOTH))
        assertEquals(WIRED_HEADSET, personalOutput(phone + WIRED_HEADSET + BLUETOOTH))
        assertNull(personalOutput(listOf(SPEAKER))) // a tablet: nowhere else, the button is off
    }

    @Test fun `android audio devices map to call outputs`() {
        assertEquals(SPEAKER, audioOutputOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
        assertEquals(EARPIECE, audioOutputOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE))
        assertEquals(WIRED_HEADSET, audioOutputOf(AudioDeviceInfo.TYPE_WIRED_HEADSET))
        assertEquals(WIRED_HEADSET, audioOutputOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES))
        assertEquals(WIRED_HEADSET, audioOutputOf(AudioDeviceInfo.TYPE_USB_HEADSET))
        assertEquals(BLUETOOTH, audioOutputOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO))
        assertEquals(BLUETOOTH, audioOutputOf(AudioDeviceInfo.TYPE_BLE_HEADSET))
        assertNull(audioOutputOf(AudioDeviceInfo.TYPE_HDMI))
        assertNull(audioOutputOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)) // media only, not for calls
    }

    @Test fun `telecom endpoints map to call outputs`() {
        assertEquals(SPEAKER, endpointOutputOf(CallEndpointCompat.TYPE_SPEAKER))
        assertEquals(EARPIECE, endpointOutputOf(CallEndpointCompat.TYPE_EARPIECE))
        assertEquals(WIRED_HEADSET, endpointOutputOf(CallEndpointCompat.TYPE_WIRED_HEADSET))
        assertEquals(BLUETOOTH, endpointOutputOf(CallEndpointCompat.TYPE_BLUETOOTH))
        assertNull(endpointOutputOf(CallEndpointCompat.TYPE_STREAMING))
        assertNull(endpointOutputOf(CallEndpointCompat.TYPE_UNKNOWN))
    }
}
