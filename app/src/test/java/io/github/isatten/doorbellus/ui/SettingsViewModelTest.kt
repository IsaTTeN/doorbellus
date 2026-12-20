package io.github.isatten.doorbellus.ui

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import io.github.isatten.doorbellus.R
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.data.DoorbellSettings
import io.github.isatten.doorbellus.data.SettingsSaver
import io.github.isatten.doorbellus.data.makeBackup
import io.github.isatten.doorbellus.history.CallHistory
import io.github.isatten.doorbellus.history.CallRecord
import io.github.isatten.doorbellus.history.CallResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration

/** The restore of a backup from Settings, on the app's own store; Android 9, without Downloads. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SettingsViewModelTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val restored = mutableListOf<DoorbellConfig>()
    private val said = mutableListOf<Int>()
    private val before = DoorbellConfig(sipServer = "before.example", sipUser = "1")
    private val after = before.copy(sipServer = "after.example")

    private lateinit var settings: DoorbellSettings
    private lateinit var history: CallHistory
    private lateinit var model: SettingsViewModel
    private lateinit var backup: File
    private lateinit var flows: Set<Job>

    @Before fun setUp() {
        settings = DoorbellSettings(
            PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "settings.preferences_pb")
            },
        )
        history = CallHistory(tmp.newFolder(), scope)
        backup = tmp.newFile()
        runBlocking {
            settings.save(before)
            backup.writeBytes(makeBackup(context, settings, PASSWORD.toCharArray()))
            settings.save(after)
        }
        model = SettingsViewModel(
            context,
            settings,
            SettingsSaver(scope, settings::save),
            history,
            toast = { said += it },
            onRestored = { restored += it },
        )
        flows = jobs()
    }

    @After fun tearDown() {
        model.viewModelScope.cancel()
        scope.cancel()
    }

    /** Runs the main thread until everything asked of the ViewModel is done; its flows never are. */
    private fun settle() = waitUntil { (jobs() - flows).isEmpty() }

    private fun waitUntil(done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "Still working" }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
            Thread.sleep(5)
        }
    }

    private fun jobs() = model.viewModelScope.coroutineContext.job.children.toSet()

    private fun stored() = runBlocking { settings.config.first().sipServer }

    @Test fun `a wrong password asks again and changes nothing`() {
        model.opened(Uri.fromFile(backup))
        settle()
        model.typePassword("not this one")
        model.restore()
        settle()
        val dialog = model.dialog as BackupDialog.Restore
        assertEquals(R.string.restore_wrong_password, dialog.error)
        assertEquals("not this one", dialog.password)
        assertEquals("after.example", stored())
        assertTrue(restored.isEmpty())
        assertTrue(said.isEmpty())

        model.typePassword(PASSWORD)
        model.restore()
        settle()
        assertNull(model.dialog)
        assertEquals("before.example", stored())
        assertEquals(listOf("before.example"), restored.map { it.sipServer })
        assertEquals(listOf(R.string.restored), said)
    }

    @Test fun `what is typed during a restore is kept for the next try`() {
        model.opened(Uri.fromFile(backup))
        settle()
        model.typePassword("not this one")
        model.restore()
        model.typePassword(PASSWORD)
        settle()
        assertEquals(PASSWORD, (model.dialog as BackupDialog.Restore).password)
        model.restore()
        settle()
        assertEquals("before.example", stored())
    }

    @Test fun `a file still being read when Settings closes asks for nothing`() {
        model.opened(Uri.fromFile(backup))
        model.stopReading()
        settle()
        assertNull(model.dialog)
        assertTrue(said.isEmpty())
    }

    @Test fun `a backup needs its password twice and long enough`() {
        model.requestBackup()
        model.typePassword(PASSWORD)
        model.typeAgain("another password")
        model.backUp()
        assertFalse(model.working)
        val dialog = model.dialog as BackupDialog.Make
        assertTrue(dialog.tried)
        assertEquals(PasswordProblem.MISMATCH, dialog.problem)
        model.typePassword("short")
        model.typeAgain("short")
        model.backUp()
        assertFalse(model.working)
        assertEquals(PasswordProblem.SHORT, (model.dialog as BackupDialog.Make).problem)
    }

    @Test fun `a backup is made and saved where it is asked`() {
        model.requestBackup()
        model.typePassword(PASSWORD)
        model.typeAgain(PASSWORD)
        model.backUp()
        val making = jobs()
        // While it is being made, neither the dialog nor a second backup gets in the way.
        model.backUp()
        assertEquals(making, jobs())
        model.dismissDialog()
        assertTrue(model.dialog is BackupDialog.Make)
        settle()
        assertNull(model.dialog)
        assertTrue(model.nameToSave!!.endsWith(".doorbellus"))
        model.saveAsked()

        val picked = tmp.newFile()
        model.saveTo(Uri.fromFile(picked))
        settle()
        runBlocking { settings.save(before) }
        model.opened(Uri.fromFile(picked))
        settle()
        model.typePassword(PASSWORD)
        model.restore()
        settle()
        assertEquals("after.example", stored())
        assertEquals(listOf(R.string.backup_saved_there, R.string.restored), said)
    }

    @Test fun `the kept calls' recordings are counted apart`() {
        val call = CallRecord(1, 1_000, doorbellName = "Front", result = CallResult.ANSWERED)
        runBlocking {
            history.put(call.copy(recording = "a.m4a", recordingBytes = 10))
            history.put(
                call.copy(id = 2, recording = "b.m4a", recordingBytes = 5, pinned = true),
            )
        }
        val bytes = scope.async { model.recordingsBytes.first { it.second > 0 } }
        waitUntil { bytes.isCompleted }
        assertEquals(10L to 5L, runBlocking { bytes.await() })
    }

    private companion object {
        const val PASSWORD = "a long password"
    }
}
