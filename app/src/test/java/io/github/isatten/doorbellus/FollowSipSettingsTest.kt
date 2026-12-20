package io.github.isatten.doorbellus

import android.view.Surface
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.sip.CallRecording
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.RegistrationState
import io.github.isatten.doorbellus.sip.SipAccount
import io.github.isatten.doorbellus.sip.SipEngine
import io.github.isatten.doorbellus.sip.VideoSize
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Records what the app asks of the engine; no PJSIP. `null` stands for stop(). */
private class FakeSipEngine : SipEngine {
    val calls = mutableListOf<SipAccount?>()
    override val registration: StateFlow<RegistrationState> =
        MutableStateFlow(RegistrationState.Unregistered)
    override val call: StateFlow<CallState> = MutableStateFlow(CallState.Idle)
    override val videoSize: StateFlow<VideoSize?> = MutableStateFlow(null)
    override fun videoRendered() = Unit
    override fun setVideoSurface(surface: Surface?, onDetached: () -> Unit) = Unit
    override fun start(account: SipAccount) {
        calls += account
    }
    override fun stop() {
        calls += null
    }
    override fun refresh(networkChanged: Boolean) = Unit
    override fun renewRegistration() = Unit
    override var recordingDir: java.io.File? = null
    override val recording: StateFlow<io.github.isatten.doorbellus.sip.ActiveRecording?> =
        MutableStateFlow(null)
    override val recordings: Flow<CallRecording> = emptyFlow()
    override fun answer(callId: Long) = Unit
    override fun hangUp(callId: Long) = Unit
    override fun sendDtmf(callId: Long, digits: String) = Unit
    override fun acknowledgeEnded(callId: Long) = Unit
    override val transfer: StateFlow<io.github.isatten.doorbellus.sip.Transfer?> =
        MutableStateFlow(null)
    override fun startTransfer(callId: Long, name: String, number: String) = Unit
    override fun completeTransfer(callId: Long) = Unit
    override fun cancelTransfer(callId: Long) = Unit
    override val callAudio: StateFlow<io.github.isatten.doorbellus.sip.CallAudio> =
        MutableStateFlow(io.github.isatten.doorbellus.sip.CallAudio())
    override fun setSpeaker(callId: Long, on: Boolean) = Unit
    override fun useTelecomAudio(callId: Long) = Unit
    override fun setSystemOutput(
        callId: Long,
        output: io.github.isatten.doorbellus.sip.AudioOutput?,
        personal: io.github.isatten.doorbellus.sip.AudioOutput?,
    ) = Unit
    override fun setMicrophoneMuted(callId: Long, muted: Boolean) = Unit
    override fun setSystemMuted(callId: Long, muted: Boolean) = Unit
}

class FollowSipSettingsTest {
    private val sip =
        DoorbellConfig(sipServer = "pbx.example", sipUser = "9002", sipPassword = "secret")
    private val account = SipAccount("pbx.example", 5060, "9002", "secret")

    /** Feeds [configs] in order, as successive settings saves, and returns what the engine was told. */
    private fun follow(vararg configs: DoorbellConfig): List<SipAccount?> {
        val engine = FakeSipEngine()
        runTest { followSipSettings(flowOf(*configs), engine) }
        return engine.calls
    }

    @Test fun `complete sip settings start the engine`() = assertEquals(
        listOf(account),
        follow(sip),
    )

    @Test fun `incomplete sip settings stop the engine`() = assertEquals(
        listOf(null),
        follow(
            DoorbellConfig(
                doorbells = listOf(Doorbell(host = "192.0.2.10", username = "admin")),
            ),
        ),
    )

    @Test fun `follows changes of the sip account`() = assertEquals(
        listOf(account, account.copy(port = 5070, portGiven = true), null, account),
        follow(
            sip,
            sip.copy(sipServer = "pbx.example:5070"), // new port
            sip.copy(sipServer = ""), // account removed
            sip, // and back
        ),
    )

    @Test fun `camera, switch and door code changes do not register again`() = assertEquals(
        listOf(account),
        follow(
            sip,
            sip.withDoorbell(
                Doorbell(id = "1", host = "192.0.2.10", username = "admin", password = "x"),
            ),
            sip.withDoorbell(
                Doorbell(id = "1", highQuality = true, listen = true, dtmfCode = "1,2"),
            ),
        ),
    )

    @Test fun `a new sip password registers again with that password`() = assertEquals(
        listOf(account, account.copy(password = "new")),
        follow(sip, sip.copy(sipPassword = "new")),
    )

    @Test fun `a new sip user registers again`() = assertEquals(
        listOf(account, account.copy(username = "9003")),
        follow(sip, sip.copy(sipUser = "9003")),
    )

    @Test fun `spaces around the same account do not register again`() = assertEquals(
        listOf(account),
        follow(sip, sip.copy(sipServer = " pbx.example ", sipUser = " 9002 ")),
    )

    @Test fun `writing the default port registers again, as it turns off the SRV lookup`() = assertEquals(
        listOf(account, account.copy(portGiven = true)),
        follow(sip, sip.copy(sipServer = "pbx.example:5060")),
    )

    @Test fun `still no account does not stop twice`() = assertEquals(
        listOf(null),
        follow(
            DoorbellConfig(),
            DoorbellConfig(doorbells = listOf(Doorbell(host = "192.0.2.10"))),
        ),
    )

    @Test fun `no settings at all does nothing`() = assertEquals(emptyList<SipAccount?>(), follow())
}
