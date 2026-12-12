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
        assertFalse(audio.systemMuted)
        assertFalse(audio.microphoneOff)
        assertTrue(audio.microphoneConnected)
    }

    @Test fun `the microphone should be off when muted here or by the system`() {
        assertFalse(CallAudio().wantsMicrophoneOff)
        assertTrue(CallAudio(muted = true).wantsMicrophoneOff)
        assertTrue(CallAudio(systemMuted = true).wantsMicrophoneOff)
    }

    @Test fun `a call starts on the loudspeaker only without headphones`() {
        assertTrue(startOnSpeaker(phone))
        assertTrue(startOnSpeaker(listOf(SPEAKER)))
        assertFalse(startOnSpeaker(phone + BLUETOOTH)) // a headset, a car, a watch
        assertFalse(startOnSpeaker(phone + WIRED_HEADSET))
    }

    private val handset = mapOf(1 to EARPIECE, 2 to SPEAKER)

    @Test fun `a headset connected mid-call takes the audio, a second bluetooth one too`() {
        assertFalse(speakerAfterDevicesChanged(true, handset, handset + (3 to WIRED_HEADSET)))
        assertFalse(
            speakerAfterDevicesChanged(
                true,
                handset + (3 to BLUETOOTH),
                handset + (3 to BLUETOOTH) + (4 to BLUETOOTH),
            ),
        )
    }

    @Test fun `the loudspeaker comes back once the last headset is gone`() {
        assertTrue(speakerAfterDevicesChanged(false, handset + (3 to BLUETOOTH), handset))
        assertFalse(
            speakerAfterDevicesChanged(
                false,
                handset + (3 to BLUETOOTH) + (4 to WIRED_HEADSET),
                handset + (3 to BLUETOOTH),
            ),
        )
    }

    @Test fun `other output changes keep the choice`() {
        assertFalse(speakerAfterDevicesChanged(false, handset, handset))
        // Back on the loudspeaker by hand with a headset on: it is not new, it stays.
        assertTrue(
            speakerAfterDevicesChanged(
                true,
                handset + (3 to BLUETOOTH),
                handset + (3 to BLUETOOTH),
            ),
        )
    }

    @Test fun `the button names the output in use, not the preferred one`() {
        // The earpiece picked in the system's call UI with a Bluetooth headset around.
        assertEquals(EARPIECE to EARPIECE, confirmedAudio(EARPIECE, phone + BLUETOOTH))
        // On the loudspeaker: where turning it off would go.
        assertEquals(SPEAKER to BLUETOOTH, confirmedAudio(SPEAKER, phone + BLUETOOTH))
        // A tablet: nowhere else, the button is off.
        assertEquals(SPEAKER to null, confirmedAudio(SPEAKER, listOf(SPEAKER)))
    }

    @Test fun `loudspeaker on uses the loudspeaker even with headphones`() =
        assertEquals(SPEAKER, chooseOutput(speaker = true, phone + WIRED_HEADSET + BLUETOOTH))

    @Test fun `loudspeaker off uses the earpiece`() =
        assertEquals(EARPIECE, chooseOutput(speaker = false, phone))

    @Test fun `loudspeaker off prefers headphones to the earpiece`() {
        assertEquals(BLUETOOTH, chooseOutput(speaker = false, phone + BLUETOOTH))
        assertEquals(
            WIRED_HEADSET,
            chooseOutput(speaker = false, phone + BLUETOOTH + WIRED_HEADSET),
        )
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
        assertNull(personalOutput(listOf(SPEAKER))) // a tablet: nowhere else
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
