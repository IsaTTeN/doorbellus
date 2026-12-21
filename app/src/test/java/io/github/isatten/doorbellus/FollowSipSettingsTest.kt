package io.github.isatten.doorbellus

import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.sip.SipAccount
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class FollowSipSettingsTest {
    private val sip =
        DoorbellConfig(sipServer = "pbx.example", sipUser = "9002", sipPassword = "secret")
    private val account = SipAccount("pbx.example", 5060, "9002", "secret")

    /** Feeds [configs] in order, as successive settings saves, and returns what the engine was told. */
    private fun follow(vararg configs: DoorbellConfig): List<SipAccount?> {
        val engine = FakeSipEngine()
        runTest { followSipSettings(flowOf(*configs), engine) }
        return engine.accounts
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
