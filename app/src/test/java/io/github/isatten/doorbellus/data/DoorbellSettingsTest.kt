package io.github.isatten.doorbellus.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** [DoorbellSettings] on a real Preferences DataStore kept in a temporary file. */
class DoorbellSettingsTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private lateinit var file: File
    private lateinit var store: DataStore<Preferences>
    private lateinit var settings: DoorbellSettings

    private val full = DoorbellConfig(
        host = "192.0.2.10",
        username = "admin",
        password = "p@ss:w/rd#",
        highQuality = true,
        listen = true,
        sipServer = "pbx.example:5070",
        sipUser = "9002",
        sipPassword = "s3cr3t!",
        dtmfCode = "1,2,3#",
    )

    @Before fun setUp() {
        file = File(tmp.root, "doorbell.preferences_pb")
        open()
    }

    /** Closes the store before TemporaryFolder deletes its file (matters on Windows). */
    @After fun tearDown() = close()

    private fun close() = runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }

    /** A DataStore on [file]; call [reopen] to read it back as after an app restart. */
    private fun open() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        store = PreferenceDataStoreFactory.create(scope = scope) { file }
        settings = DoorbellSettings(store)
    }

    private fun reopen() {
        close()
        open()
    }

    private fun load() = runBlocking { settings.config.first() }
    private fun save(c: DoorbellConfig) = runBlocking { settings.save(c) }

    @Test fun `nothing saved gives the empty config`() = assertEquals(DoorbellConfig(), load())

    @Test fun `switched off sip line is saved and read back`() {
        save(full.copy(sipEnabled = false))
        reopen()
        assertEquals(full.copy(sipEnabled = false), load())
    }

    @Test fun `settings saved before the switch existed keep the line on`() {
        runBlocking { store.edit { it[stringPreferencesKey("sip_user")] = "9002" } }
        assertTrue(load().sipEnabled)
    }

    @Test fun `saved config is read back`() {
        save(full)
        assertEquals(full, load())
    }

    @Test fun `saved config survives a restart`() {
        save(full)
        reopen()
        assertEquals(full, load())
    }

    @Test fun `update changes the stored config in one step`() {
        save(full)
        runBlocking { settings.update { storable(it.copy(listen = false, sipServer = "bad:port"), it) } }
        assertEquals(full.copy(listen = false), load()) // the invalid server kept the stored one
    }

    @Test fun `saving again replaces every field`() {
        save(full)
        val other = DoorbellConfig(host = "door.lan", username = "user", sipServer = "pbx", sipUser = "9003")
        save(other)
        assertEquals(other, load())
    }

    @Test fun `cleared fields are saved as empty`() {
        save(full)
        save(DoorbellConfig())
        assertEquals(DoorbellConfig(), load())
    }

    @Test fun `host, users, server and code are trimmed on save`() {
        save(
            full.copy(
                host = "  192.0.2.10 ",
                username = " admin\t",
                sipServer = " pbx.example:5070 ",
                sipUser = " 9002 ",
                dtmfCode = " 1,2,3# ",
            ),
        )
        assertEquals(full, load())
    }

    @Test fun `passwords are saved exactly, spaces included`() {
        save(full.copy(password = " cam pass ", sipPassword = "\tsip pass "))
        val loaded = load()
        assertEquals(" cam pass ", loaded.password)
        assertEquals("\tsip pass ", loaded.sipPassword)
    }

    @Test fun `special and non ascii characters survive`() {
        val odd = full.copy(password = "ñ€\"'\\<>&%;=\n", sipPassword = "😀 ü")
        save(odd)
        reopen()
        assertEquals(odd, load())
    }

    @Test fun `switches are saved both ways`() {
        save(full.copy(highQuality = true, listen = false))
        assertEquals(true to false, load().let { it.highQuality to it.listen })
        save(full.copy(highQuality = false, listen = true))
        assertEquals(false to true, load().let { it.highQuality to it.listen })
    }

    @Test fun `a running collector sees the new value after a save`() = runBlocking {
        save(full)
        // One collector across the save, as the app's UI and engine wiring use it: it must
        // see the old value first and then the new one.
        val seenOld = CompletableDeferred<Unit>()
        val seen = async {
            settings.config.onEach { if (it == full) seenOld.complete(Unit) }
                .first { it.dtmfCode == "9" }
        }
        withTimeout(5_000) { seenOld.await() }
        settings.save(full.copy(dtmfCode = "9"))
        assertEquals(full.copy(dtmfCode = "9"), withTimeout(5_000) { seen.await() })
    }

    /** The on-disk key names are a contract with installed apps: renaming one loses the setting. */
    @Test fun `reads the stored key names`() {
        runBlocking {
            store.edit {
                it[stringPreferencesKey("host")] = "h"
                it[stringPreferencesKey("username")] = "u"
                it[stringPreferencesKey("password")] = "p"
                it[booleanPreferencesKey("high_quality")] = true
                it[booleanPreferencesKey("listen")] = true
                it[stringPreferencesKey("sip_server")] = "s"
                it[stringPreferencesKey("sip_user")] = "su"
                it[stringPreferencesKey("sip_password")] = "sp"
                it[stringPreferencesKey("dtmf_code")] = "d"
            }
        }
        assertEquals(DoorbellConfig("h", "u", "p", true, true, true, "s", "su", "sp", "d"), load())
    }

    @Test fun `the removed button colour settings are forgotten on save`() {
        runBlocking {
            store.edit {
                it[stringPreferencesKey("answer_color")] = "green"
                it[stringPreferencesKey("decline_color")] = "red"
            }
        }
        save(full)
        val keys = runBlocking { store.data.first().asMap().keys.map { it.name } }
        assertTrue("answer_color" !in keys && "decline_color" !in keys)
    }

    @Test fun `missing keys fall back to defaults`() {
        runBlocking { store.edit { it[stringPreferencesKey("host")] = "door.lan" } }
        assertEquals(DoorbellConfig(host = "door.lan"), load())
    }
}
