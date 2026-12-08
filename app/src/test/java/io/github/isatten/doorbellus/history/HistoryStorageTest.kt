package io.github.isatten.doorbellus.history

import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.RtspPreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The stored call history and the caller's photo address; org.json and Uri need Robolectric. */
@RunWith(RobolectricTestRunner::class)
class HistoryStorageTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun tearDown() = scope.cancel()

    private val answered = CallRecord(7, 1_000, "f", "Front door", CallResult.ANSWERED, 2_000, 9_000, "7.jpg", "7.m4a")
    private val missed = CallRecord(8, 5_000, "", "Somebody", CallResult.MISSED, null, 6_000, null)

    @Test fun `records are stored and read back as they were`() =
        assertEquals(listOf(answered, missed), decodeRecords(encodeRecords(listOf(answered, missed))))

    @Test fun `unreadable entries are skipped`() =
        assertEquals(listOf(missed.copy(result = CallResult.ONGOING)), decodeRecords("""[{"x":1},{"id":8,"started":5000,"name":"Somebody","ended":6000,"result":"from-the-future"}]""").map { it.copy(doorbellId = "") })

    @Test fun `the history survives a restart, newest first`() = runBlocking {
        val dir = tmp.newFolder()
        CallHistory(dir, scope).apply { put(answered); put(missed) }
        assertEquals(listOf(missed, answered), CallHistory(dir, scope).also { it.prune(0, KEEP_FOREVER) }.records.value)
    }

    @Test fun `a later update keeps the photo that arrived meanwhile`() = runBlocking {
        val h = CallHistory(tmp.newFolder(), scope)
        h.put(answered.copy(photo = null, endedAt = null, result = CallResult.ONGOING))
        h.setPhoto(7, h.savePhoto(7, byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1)))
        h.put(answered.copy(photo = null))
        assertEquals("7.jpg", h.records.value.single().photo)
    }

    @Test fun `a recording is kept with its call and deleted with it`() = runBlocking {
        val h = CallHistory(tmp.newFolder(), scope)
        h.put(missed.copy(id = 7, recording = null))
        h.newRecordingFile(7).writeBytes(byteArrayOf(1, 2))
        h.setRecording(7, "7.m4a")
        h.put(missed.copy(id = 7, recording = null)) // a later state keeps it
        assertEquals("7.m4a", h.records.value.single().recording)
        h.delete(7)
        assertFalse(h.recordingFile("7.m4a").exists())
    }

    @Test fun `a recording for a call no longer in the history is deleted`() = runBlocking {
        val h = CallHistory(tmp.newFolder(), scope)
        h.newRecordingFile(9).writeBytes(byteArrayOf(1))
        h.setRecording(9, "9.m4a")
        assertFalse(h.recordingFile("9.m4a").exists())
    }

    @Test fun `deleting a call deletes its photo`() = runBlocking {
        val h = CallHistory(tmp.newFolder(), scope)
        h.put(answered.copy(photo = h.savePhoto(7, byteArrayOf(1, 2, 3))))
        assertTrue(h.photoFile("7.jpg").exists())
        h.delete(7)
        assertFalse(h.photoFile("7.jpg").exists())
        assertEquals(emptyList<CallRecord>(), h.records.value)
    }

    @Test fun `pruning drops old calls and their photos`() = runBlocking {
        val h = CallHistory(tmp.newFolder(), scope)
        val day = 24 * 60 * 60 * 1000L
        h.put(answered.copy(startedAt = 0, photo = h.savePhoto(7, byteArrayOf(1))))
        h.put(missed.copy(startedAt = 40 * day))
        h.prune(now = 41 * day, days = 7)
        assertEquals(listOf(8L), h.records.value.map { it.id })
        assertFalse(h.photoFile("7.jpg").exists())
    }

    @Test fun `clear empties the history`() = runBlocking {
        val h = CallHistory(tmp.newFolder(), scope)
        h.put(answered); h.put(missed); h.clear()
        assertEquals(emptyList<CallRecord>(), h.records.value)
        assertEquals("[]", File(h.photoFile("x").parentFile!!.parentFile, "calls.json").readText())
    }

    // ---- photo address --------------------------------------------------------

    @Test fun `dahua doorbells have a built-in photo address`() {
        assertEquals("http://192.0.2.10/cgi-bin/snapshot.cgi?channel=1", Doorbell(host = " 192.0.2.10 ").snapshotUrl())
        assertNull(Doorbell(host = " ").snapshotUrl())
    }

    @Test fun `custom doorbells use their template, or have no photo`() {
        val custom = Doorbell(rtspPreset = RtspPreset.CUSTOM, host = "cam.lan", username = "us:er", password = "p@ss")
        assertNull(custom.snapshotUrl())
        assertEquals(
            "http://us%3Aer:p%40ss@cam.lan/snap.jpg",
            custom.copy(snapshotTemplate = " http://{user}:{pass}@{host}/snap.jpg ").snapshotUrl(),
        )
    }
}
