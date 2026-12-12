package io.github.isatten.doorbellus.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** From one doorbell's flat keys to the doorbell list (#17): nobody sets the app up again. */
class DoorbellListMigrationTest {
    @get:Rule val tmp = TemporaryFolder()

    private val migration = DoorbellListMigration(defaultName = "Doorbell", newId = { "one" })

    /** Settings as the app stored them before the doorbell list. */
    private fun before(vararg extra: Preferences.Pair<*>) = mutablePreferencesOf(
        stringPreferencesKey("host") to "192.0.2.10",
        stringPreferencesKey("username") to "admin",
        stringPreferencesKey("password") to " p@ss ",
        booleanPreferencesKey("high_quality") to true,
        booleanPreferencesKey("listen") to true,
        stringPreferencesKey("dtmf_code") to "1,2#",
        booleanPreferencesKey("sip_enabled") to false,
        stringPreferencesKey("sip_server") to "pbx.example",
        stringPreferencesKey("sip_user") to "9002",
        stringPreferencesKey("sip_password") to "s3cr3t",
        stringPreferencesKey("answer_color") to "green",
        booleanPreferencesKey("video_call_icon") to true,
        booleanPreferencesKey("remote_logs") to true,
        stringPreferencesKey("log_server") to "logs.lan",
        *extra,
    ).toPreferences()

    private fun migrate(prefs: Preferences) = runBlocking { migration.migrate(prefs) }

    private val migratedDoorbell = Doorbell(
        id = "one",
        name = "Doorbell",
        host = "192.0.2.10",
        username = "admin",
        password = " p@ss ",
        highQuality = true,
        listen = true,
        rtspPreset = RtspPreset.DAHUA,
        dtmfCode = "1,2#",
    )

    @Test fun `the doorbell becomes doorbell one, the rest stays as it was`() = assertEquals(
        DoorbellConfig(
            doorbells = listOf(migratedDoorbell),
            sipEnabled = false,
            sipServer = "pbx.example",
            sipUser = "9002",
            sipPassword = "s3cr3t",
            videoCallIcon = true,
            remoteLogs = true,
            logServer = "logs.lan",
        ),
        migrate(before()).toConfig(),
    )

    @Test fun `the old doorbell keys are gone`() {
        val keys = migrate(
            before(stringPreferencesKey("doorbell_name") to "Gate"),
        ).asMap().keys.map { it.name }
        listOf(
            "host",
            "username",
            "password",
            "high_quality",
            "listen",
            "dtmf_code",
            "doorbell_name",
        )
            .forEach { assertFalse(it, it in keys) }
        assertTrue("sip_password" in keys)
    }

    @Test fun `the name shown on the call notification is kept`() = assertEquals(
        "Gate",
        migrate(
            before(stringPreferencesKey("doorbell_name") to " Gate "),
        ).toConfig().doorbell.name,
    )

    @Test fun `a long name is cut`() = assertEquals(
        "B".repeat(DOORBELL_NAME_MAX),
        migrate(
            before(stringPreferencesKey("doorbell_name") to "B".repeat(30)),
        ).toConfig().doorbell.name,
    )

    @Test fun `without a name it gets the default one`() {
        assertEquals("Doorbell", migrate(before()).toConfig().doorbell.name)
        assertEquals(
            "Doorbell",
            migrate(before(stringPreferencesKey("doorbell_name") to "  ")).toConfig().doorbell.name,
        )
    }

    @Test fun `a new install gets one empty doorbell`() = assertEquals(
        DoorbellConfig(doorbells = listOf(Doorbell(id = "one", name = "Doorbell"))),
        migrate(mutablePreferencesOf().toPreferences()).toConfig(),
    )

    @Test fun `runs only while there is no doorbell list`() = runBlocking {
        assertTrue(migration.shouldMigrate(before()))
        assertTrue(migration.shouldMigrate(mutablePreferencesOf().toPreferences()))
        assertFalse(migration.shouldMigrate(migrate(before())))
        // Every doorbell removed by the user: not migrated again into a new empty one.
        assertFalse(
            migration.shouldMigrate(
                mutablePreferencesOf(stringPreferencesKey("doorbell_ids") to "").toPreferences(),
            ),
        )
    }

    @Test fun `a settings file from before is read as doorbell one, and stays so`() = runBlocking {
        val file = File(tmp.root, "doorbell.preferences_pb")
        // Written by the app before the update: no migration then.
        var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        PreferenceDataStoreFactory.create(scope = scope) { file }.edit { it += before() }
        scope.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()

        var ids = 0
        repeat(2) {
            // updated app, then restarted
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val store = PreferenceDataStoreFactory.create(
                scope = scope,
                migrations = listOf(DoorbellListMigration("Doorbell") { "id${++ids}" }),
            ) { file }
            assertEquals(
                migratedDoorbell.copy(id = "id1"),
                DoorbellSettings(store).config.first().doorbell,
            )
            scope.coroutineContext[kotlinx.coroutines.Job]!!.cancelAndJoin()
        }
        assertEquals(1, ids) // migrated once
    }
}
