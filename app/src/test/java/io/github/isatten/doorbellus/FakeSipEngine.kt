package io.github.isatten.doorbellus

import android.view.Surface
import io.github.isatten.doorbellus.sip.ActiveRecording
import io.github.isatten.doorbellus.sip.AudioOutput
import io.github.isatten.doorbellus.sip.CallAudio
import io.github.isatten.doorbellus.sip.CallRecording
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.RegistrationState
import io.github.isatten.doorbellus.sip.SipAccount
import io.github.isatten.doorbellus.sip.SipEngine
import io.github.isatten.doorbellus.sip.Transfer
import io.github.isatten.doorbellus.sip.VideoSize
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import java.io.File

/** Records what the app asks of the engine; no PJSIP. The test sets the states. */
internal class FakeSipEngine : SipEngine {
    /** The accounts registered, in order; `null` stands for stop(). */
    val accounts = mutableListOf<SipAccount?>()

    /** What was asked of the calls, in order, such as `answer 1`. */
    val asked = mutableListOf<String>()

    override val registration = MutableStateFlow<RegistrationState>(RegistrationState.Unregistered)
    override val call = MutableStateFlow<CallState>(CallState.Idle)
    override val videoSize = MutableStateFlow<VideoSize?>(null)
    override val transfer = MutableStateFlow<Transfer?>(null)
    override val callAudio = MutableStateFlow(CallAudio())
    override val recording = MutableStateFlow<ActiveRecording?>(null)
    override val recordings: Flow<CallRecording> = emptyFlow()
    override var recordingDir: File? = null

    override fun start(account: SipAccount) {
        accounts += account
    }

    override fun stop() {
        accounts += null
    }

    override fun refresh(networkChanged: Boolean) = Unit
    override fun renewRegistration() = Unit
    override fun networkLost() = Unit
    override fun setVideoSurface(surface: Surface?, onDetached: () -> Unit) = Unit
    override fun useTelecomAudio(callId: Long) = Unit
    override fun setSystemOutput(callId: Long, output: AudioOutput?, personal: AudioOutput?) = Unit
    override fun setSystemMuted(callId: Long, muted: Boolean) = Unit

    override fun videoRendered(callId: Long) = ask("rendered $callId")
    override fun answer(callId: Long) = ask("answer $callId")
    override fun callDoorbell(number: String, name: String) = ask("call $number")
    override fun hangUp(callId: Long) = ask("hang up $callId")
    override fun sendDtmf(callId: Long, digits: String) = ask("dtmf $callId $digits")
    override fun setSpeaker(callId: Long, on: Boolean) = ask("speaker $callId $on")
    override fun setMicrophoneMuted(callId: Long, muted: Boolean) = ask("mute $callId $muted")
    override fun startTransfer(callId: Long, name: String, number: String) =
        ask("transfer $callId $name $number")

    override fun completeTransfer(callId: Long) = ask("complete $callId")
    override fun cancelTransfer(callId: Long) = ask("cancel $callId")

    override fun acknowledgeEnded(callId: Long) {
        ask("acknowledge $callId")
        if ((call.value as? CallState.Ended)?.id == callId) call.value = CallState.Idle
    }

    private fun ask(what: String) {
        asked += what
    }
}
