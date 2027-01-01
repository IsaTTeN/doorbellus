package io.github.isatten.doorbellus.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.isatten.doorbellus.history.RECORDINGS_IN_APP
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** [DoorbellSettings] on a real Preferences DataStore kept in a temporary file, as the app builds it. */
class DoorbellSettingsTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private lateinit var file: File
    private lateinit var store: DataStore<Preferences>
    private lateinit var settings: DoorbellSettings

    private val front = Doorbell(
        id = "front",
        name = "Front door",
        sipCaller = "9010",
        host = "192.0.2.10",
        username = "admin",
        password = "p@ss:w/rd#",
        highQuality = true,
        listen = true,
        indoorRtsp = "rtsp://{user}:{pass}@192.0.2.20:554/stream2",
        indoorUser = "hall",
        indoorPassword = "in:door",
        dtmfCode = "1,2,3#",
        doorSensor = "binary_sensor.front_door",
        homePicture = HomePicture.PHOTO,
        pictureShape = PictureShape.STANDARD,
    )
    private val gate = Doorbell(
        id = "gate",
        name = "Street gate",
        host = "192.0.2.11",
        username = "viewer",
        rtspPreset = RtspPreset.CUSTOM,
        rtspMain = "rtsp://{user}:{pass}@{host}/main",
        rtspSub = "rtsp://{user}:{pass}@{host}/sub",
    )
    private val full = DoorbellConfig(
        doorbells = listOf(front),
        sipServer = "pbx.example:5070",
        sipUser = "9002",
        sipPassword = "s3cr3t!",
        videoCallIcon = true,
        viewButton = false,
        videoInfo = false,
        sipLed = false,
        cameraLed = false,
        recordCalls = true,
        recordVideo = true,
        recordMissed = true,
        offlineAlertMinutes = 30,
        recordingFolder =
            "content://com.android.externalstorage.documents/tree/primary%3ADoorBellus",
        recordingDays = 30,
        recordingMaxMb = 2000,
        remoteLogs = true,
        logServer = "logs.lan",
        haServer = "homeassistant.lan:8123",
        haToken = "eyJ0.token",
    )

    @Before fun setUp() {
        file = File(tmp.root, "doorbell.preferences_pb")
        open()
    }

    /** Closes the store before TemporaryFolder deletes its file (matters on Windows). */
    @After fun tearDown() = close()

    private fun close() = runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }

    /** A DataStore on [file], with the app's migration; call [reopen] to read it back as after an app restart. */
    private fun open() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        store = PreferenceDataStoreFactory.create(
            scope = scope,
            migrations = listOf(DoorbellListMigration(defaultName = "Doorbell", newId = { "new" })),
        ) { file }
        settings = DoorbellSettings(store, cipher)
    }

    /** The real encryption with a software key in place of the keystore's, kept across [reopen]. */
    private val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cipher = CachingSecretCipher(AesGcmSecretCipher { key }) // as the app has it

    private fun storedValues() = runBlocking { store.data.first().asMap().mapKeys { it.key.name } }

    private fun reopen() {
        close()
        open()
    }

    private fun load() = runBlocking { settings.config.first() }
    private fun save(c: DoorbellConfig) = runBlocking { settings.save(c) }
    private fun storedKeys() = runBlocking { store.data.first().asMap().keys.map { it.name } }

    @Test fun `a new install has one empty doorbell`() = assertEquals(
        DoorbellConfig(doorbells = listOf(Doorbell(id = "new", name = "Doorbell"))),
        load(),
    )

    @Test fun `switched off sip line is saved and read back`() {
        save(full.copy(sipEnabled = false))
        reopen()
        assertEquals(full.copy(sipEnabled = false), load())
    }

    @Test fun `settings saved before the switch existed keep the line on`() {
        runBlocking { store.edit { it.remove(booleanPreferencesKey("sip_enabled")) } }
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

    @Test fun `a doorbell stored before the indoor camera and door sensor has none`() {
        save(full)
        runBlocking {
            store.edit { prefs ->
                listOf("indoor_rtsp", "indoor_user", "indoor_password", "door_sensor")
                    .forEach { prefs.remove(stringPreferencesKey("doorbell.front.$it")) }
                prefs.remove(stringPreferencesKey("ha_server"))
                prefs.remove(stringPreferencesKey("ha_token"))
            }
        }
        val read = load()
        assertEquals(
            full.copy(
                doorbells = listOf(
                    front.copy(
                        indoorRtsp = "",
                        indoorUser = "",
                        indoorPassword = "",
                        doorSensor = "",
                    ),
                ),
                haServer = "",
                haToken = "",
            ),
            read,
        )
        assertEquals(null, read.doorbells.single().indoorRtspUrl())
    }

    @Test fun `a doorbell stored before the picture shape setting reads it automatically`() {
        save(full)
        runBlocking {
            store.edit { it.remove(stringPreferencesKey("doorbell.front.picture_shape")) }
        }
        assertEquals(PictureShape.AUTO, load().doorbells.single().pictureShape)
    }

    @Test fun `a doorbell stored before the home picture choice shows its camera`() {
        save(full)
        runBlocking {
            store.edit { it.remove(stringPreferencesKey("doorbell.front.home_picture")) }
        }
        assertEquals(HomePicture.CAMERA, load().doorbells.single().homePicture)
    }

    @Test fun `settings stored before the interface switches show the leds and the view button`() {
        save(full)
        runBlocking {
            store.edit {
                it.remove(booleanPreferencesKey("sip_led"))
                it.remove(booleanPreferencesKey("camera_led"))
                it.remove(booleanPreferencesKey("view_button"))
                it.remove(booleanPreferencesKey("video_info"))
            }
        }
        val read = load()
        assertTrue(read.sipLed)
        assertTrue(read.cameraLed)
        assertTrue(read.viewButton)
        assertTrue(read.videoInfo)
    }

    @Test fun `a backup restores every setting into an empty store`() {
        save(full.copy(doorbells = listOf(gate, front), recordingFolder = RECORDINGS_IN_APP))
        val before = load()
        val backup = runBlocking { settings.export() }
        runBlocking { store.edit { it.clear() } }
        runBlocking { settings.import(backup) }
        assertEquals(before, load())
        assertEquals(backup, runBlocking { settings.export() })
    }

    @Test fun `the chosen language is kept, goes into a backup and comes back`() {
        assertEquals(LANGUAGE_PHONE, runBlocking { settings.language.first() })
        save(full)
        runBlocking { settings.saveLanguage("en") }
        save(full.copy(sipUser = "other")) // saving the settings leaves the language alone
        val backup = runBlocking { settings.export() }
        assertEquals("en", backupLanguage(backup))
        runBlocking { settings.saveLanguage("es") }
        runBlocking { settings.import(backup) }
        assertEquals("en", runBlocking { settings.language.first() })
    }

    @Test fun `a backup from before the language was kept has none`() {
        save(full)
        assertEquals(null, backupLanguage(runBlocking { settings.export() }))
    }

    @Test fun `an unknown stored language follows the phone`() {
        runBlocking { store.edit { it[stringPreferencesKey("language")] = "fi" } }
        assertEquals(LANGUAGE_PHONE, runBlocking { settings.language.first() })
    }

    @Test fun `passwords, door codes and the token are stored encrypted and read in clear`() {
        save(full)
        val stored = storedValues()
        for (name in listOf(
            "sip_password",
            "ha_token",
            "doorbell.front.password",
            "doorbell.front.indoor_password",
            "doorbell.front.dtmf_code",
        )) {
            val value = stored[name] as String
            assertTrue(name, value.startsWith(SEALED_PREFIX))
        }
        val clear = listOf(
            full.sipPassword,
            full.haToken,
            front.password,
            front.indoorPassword,
            front.dtmfCode,
        )
        assertFalse(stored.values.any { it in clear })
        assertEquals("admin", stored["doorbell.front.username"]) // the rest stays as it was
        reopen()
        assertEquals(full, load())
    }

    @Test fun `passwords stored in clear by an older version are read, and encrypted at start`() {
        runBlocking { DoorbellSettings(store).save(full) } // as before: no encryption
        assertEquals(full.sipPassword, storedValues()["sip_password"])
        assertEquals(full, load())
        runBlocking { settings.sealStored() }
        assertTrue((storedValues()["sip_password"] as String).startsWith(SEALED_PREFIX))
        assertEquals(full, load())
    }

    @Test fun `an unchanged password keeps its stored value`() {
        save(full)
        val before = storedValues()["sip_password"]
        save(full.copy(sipUser = "other"))
        assertEquals(before, storedValues()["sip_password"])
    }

    @Test fun `a backup has the passwords in clear and they are encrypted again on restore`() {
        save(full)
        val backup = runBlocking { settings.export() }
        assertEquals(full.sipPassword, backup["sip_password"])
        assertEquals(front.dtmfCode, backup["doorbell.front.dtmf_code"])
        runBlocking { store.edit { it.clear() } }
        runBlocking { settings.import(backup) }
        assertTrue((storedValues()["sip_password"] as String).startsWith(SEALED_PREFIX))
        assertEquals(full.copy(recordingFolder = RECORDINGS_IN_APP), load())
    }

    @Test fun `a restored backup replaces what was there`() {
        save(full)
        val backup = runBlocking { settings.export() }
        save(full.copy(doorbells = listOf(gate), sipUser = "other"))
        runBlocking { settings.import(backup) }
        assertEquals(full.copy(recordingFolder = RECORDINGS_IN_APP), load()) // see the next test
        assertFalse(storedKeys().any { it.startsWith("doorbell.gate.") })
    }

    @Test fun `a chosen recordings folder is not restored, recordings stay in the app`() {
        save(full) // with a folder picked on the old phone
        runBlocking { settings.import(settings.export()) }
        assertEquals(RECORDINGS_IN_APP, load().recordingFolder)
    }

    @Test fun `recordings stay in the app until the user chooses, Downloads kept once chosen`() {
        assertEquals(RECORDINGS_IN_APP, load().recordingFolder)
        save(full.copy(recordingFolder = ""))
        assertEquals("", load().recordingFolder)
    }

    @Test fun `warns when the Home Assistant token would go over plain HTTP`() {
        assertTrue(DoorbellConfig(haServer = "192.168.1.30", haToken = "t").isHaTokenInClear)
        assertTrue(DoorbellConfig(haServer = "http://ha.lan:8123", haToken = "t").isHaTokenInClear)
        assertFalse(
            DoorbellConfig(haServer = "https://ha.example.com", haToken = "t").isHaTokenInClear,
        )
        // No token, nothing sent.
        assertFalse(DoorbellConfig(haServer = "192.168.1.30").isHaTokenInClear)
        assertFalse(DoorbellConfig(haServer = "not an address", haToken = "t").isHaTokenInClear)
    }

    @Test fun `several doorbells keep their order`() {
        save(full.copy(doorbells = listOf(gate, front)))
        reopen()
        assertEquals(listOf(gate, front), load().doorbells)
    }

    @Test fun `a removed doorbell leaves nothing behind`() {
        save(full.copy(doorbells = listOf(front, gate)))
        save(full.copy(doorbells = listOf(gate)))
        assertEquals(listOf(gate), load().doorbells)
        assertFalse(storedKeys().any { it.startsWith("doorbell.front.") })
    }

    @Test fun `no doorbells at all stays so, without a new empty one`() {
        save(full.copy(doorbells = emptyList()))
        reopen()
        assertEquals(emptyList<Doorbell>(), load().doorbells)
    }

    @Test fun `a doorbell without an id gets one that stays`() {
        save(full.copy(doorbells = listOf(gate.copy(id = ""))))
        val id = load().doorbell.id
        assertTrue(id.isNotBlank())
        reopen()
        assertEquals(id, load().doorbell.id)
    }

    @Test fun `saving again replaces every field`() {
        save(full)
        val other = DoorbellConfig(doorbells = listOf(gate), sipServer = "pbx", sipUser = "9003")
        save(other)
        assertEquals(other, load())
    }

    @Test fun `cleared fields are saved as empty`() {
        save(full)
        val cleared = DoorbellConfig(doorbells = listOf(Doorbell(id = "front")))
        save(cleared)
        assertEquals(cleared, load())
    }

    @Test fun `addresses, users, names and codes are trimmed on save`() {
        save(
            full.copy(
                doorbells = listOf(
                    front.copy(
                        name = " Front door ",
                        sipCaller = " 9010 ",
                        host = "  192.0.2.10 ",
                        username = " admin\t",
                        dtmfCode = " 1,2,3# ",
                    ),
                    gate.copy(rtspMain = " ${gate.rtspMain} ", rtspSub = "\t${gate.rtspSub}"),
                ),
                sipServer = " pbx.example:5070 ",
                sipUser = " 9002 ",
                logServer = " logs.lan ",
            ),
        )
        assertEquals(full.copy(doorbells = listOf(front, gate)), load())
    }

    @Test fun `a name is cut to the maximum length`() {
        save(full.copy(doorbells = listOf(front.copy(name = "A".repeat(DOORBELL_NAME_MAX + 5)))))
        assertEquals("A".repeat(DOORBELL_NAME_MAX), load().doorbell.name)
    }

    @Test fun `passwords are saved exactly, spaces included`() {
        save(
            full.copy(
                doorbells = listOf(front.copy(password = " cam pass ")),
                sipPassword = "\tsip pass ",
            ),
        )
        val loaded = load()
        assertEquals(" cam pass ", loaded.doorbell.password)
        assertEquals("\tsip pass ", loaded.sipPassword)
    }

    @Test fun `special and non ascii characters survive`() {
        val odd = full.copy(
            doorbells = listOf(front.copy(password = "ñ€\"'\\<>&%;=\n", name = "Puerta ñ")),
            sipPassword = "😀 ü",
        )
        save(odd)
        reopen()
        assertEquals(odd, load())
    }

    @Test fun `switches are saved both ways`() {
        save(full.copy(doorbells = listOf(front.copy(highQuality = true, listen = false))))
        assertEquals(true to false, load().doorbell.let { it.highQuality to it.listen })
        save(full.copy(doorbells = listOf(front.copy(highQuality = false, listen = true))))
        assertEquals(false to true, load().doorbell.let { it.highQuality to it.listen })
    }

    @Test fun `update changes the stored config in one step`() {
        save(full)
        runBlocking {
            settings.update { storable(it.copy(videoCallIcon = false, sipServer = "bad:port"), it) }
        }
        // The invalid server kept the stored one.
        assertEquals(full.copy(videoCallIcon = false), load())
    }

    @Test fun `a running collector sees the new value after a save`() = runBlocking {
        save(full)
        // One collector across the save, as the app's UI and engine wiring use it: it must
        // see the old value first and then the new one.
        val changed = full.withDoorbell(front.copy(dtmfCode = "9"))
        val seenOld = CompletableDeferred<Unit>()
        val seen = async {
            settings.config.onEach { if (it == full) seenOld.complete(Unit) }
                .first { it.doorbell.dtmfCode == "9" }
        }
        withTimeout(5_000) { seenOld.await() }
        settings.save(changed)
        assertEquals(changed, withTimeout(5_000) { seen.await() })
    }

    /** The on-disk key names are a contract with installed apps: renaming one loses the setting. */
    @Test fun `reads the stored key names`() {
        runBlocking {
            store.edit {
                it[stringPreferencesKey("doorbell_ids")] = "a,b"
                it[stringPreferencesKey("doorbell.a.name")] = "n"
                it[stringPreferencesKey("doorbell.a.sip_caller")] = "c"
                it[stringPreferencesKey("doorbell.a.host")] = "h"
                it[stringPreferencesKey("doorbell.a.username")] = "u"
                it[stringPreferencesKey("doorbell.a.password")] = "p"
                it[booleanPreferencesKey("doorbell.a.high_quality")] = true
                it[booleanPreferencesKey("doorbell.a.listen")] = true
                it[stringPreferencesKey("doorbell.a.rtsp_preset")] = "custom"
                it[stringPreferencesKey("doorbell.a.rtsp_main")] = "m"
                it[stringPreferencesKey("doorbell.a.rtsp_sub")] = "s"
                it[stringPreferencesKey("doorbell.a.snapshot")] = "sn"
                it[stringPreferencesKey("doorbell.a.dtmf_code")] = "d"
                it[booleanPreferencesKey("sip_enabled")] = false
                it[stringPreferencesKey("sip_server")] = "s"
                it[stringPreferencesKey("sip_user")] = "su"
                it[stringPreferencesKey("sip_password")] = "sp"
                it[booleanPreferencesKey("video_call_icon")] = true
                it[booleanPreferencesKey("record_calls")] = true
                it[booleanPreferencesKey("record_video")] = true
                it[booleanPreferencesKey("record_missed")] = true
                it[stringPreferencesKey("recording_folder")] = "rf"
                it[intPreferencesKey("recording_days")] = 7
                it[intPreferencesKey("offline_alert_minutes")] = 5
                it[intPreferencesKey("recording_max_mb")] = 500
                it[intPreferencesKey("history_days")] = 30
                it[booleanPreferencesKey("remote_logs")] = true
                it[stringPreferencesKey("log_server")] = "ls"
            }
        }
        assertEquals(
            DoorbellConfig(
                doorbells = listOf(
                    Doorbell(
                        id = "a", name = "n", sipCaller = "c",
                        host = "h", username = "u", password = "p",
                        highQuality = true, listen = true, rtspPreset = RtspPreset.CUSTOM,
                        rtspMain = "m", rtspSub = "s", snapshotTemplate = "sn", dtmfCode = "d",
                    ),
                    Doorbell(id = "b"),
                ),
                sipEnabled = false, sipServer = "s", sipUser = "su", sipPassword = "sp",
                videoCallIcon = true,
                recordCalls = true, recordVideo = true, recordMissed = true,
                recordingFolder = "rf",
                recordingDays = 7, recordingMaxMb = 500,
                offlineAlertMinutes = 5,
                historyDays = 30, remoteLogs = true, logServer = "ls",
            ),
            load(),
        )
    }

    @Test fun `logs are written unless turned off, and are never sent while off`() {
        assertTrue(load().writeLogs)
        runBlocking {
            store.edit {
                it[booleanPreferencesKey("write_logs")] = false
                it[booleanPreferencesKey("remote_logs")] = true
            }
        }
        val config = load()
        assertFalse(config.writeLogs)
        assertFalse(config.remoteLogs)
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
        runBlocking {
            store.edit {
                it.clear()
                it[stringPreferencesKey("doorbell_ids")] = "a"
                it[stringPreferencesKey("doorbell.a.host")] = "door.lan"
                it[stringPreferencesKey("doorbell.a.rtsp_preset")] = "a preset from a newer version"
            }
        }
        assertEquals(
            DoorbellConfig(doorbells = listOf(Doorbell(id = "a", host = "door.lan"))),
            load(),
        )
    }
}
