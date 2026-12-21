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

    private val answered =
        CallRecord(7, 1_000, "f", "Front door", CallResult.ANSWERED, 2_000, 9_000, "7.jpg", "7.m4a")
    private val missed = CallRecord(8, 5_000, "", "Somebody", CallResult.MISSED, null, 6_000, null)

    @Test fun `records are stored and read back as they were`() = assertEquals(
        listOf(answered, missed),
        decodeRecords(encodeRecords(listOf(answered, missed))),
    )

    @Test fun `unreadable entries are skipped`() = assertEquals(
        listOf(missed.copy(result = CallResult.ONGOING)),
        decodeRecords(
            """[{"x":1},{"id":8,"started":5000,"name":"Somebody","ended":6000,"result":"from-the-future"}]""",
        ).map { it.copy(doorbellId = "") },
    )

    @Test fun `the history survives a restart, newest first`() = runBlocking {
        val dir = tmp.newFolder()
        CallHistory(dir, scope).apply {
            put(answered)
            put(missed)
        }
        assertEquals(
            listOf(missed, answered),
            CallHistory(dir, scope).also { it.prune(0, KEEP_FOREVER) }.records.value,
        )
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
        h.setRecording(7, "7.m4a", bytes = 2, video = false)
        h.put(missed.copy(id = 7, recording = null)) // a later state keeps it
        assertEquals("7.m4a", h.records.value.single().recording)
        h.delete(7)
        assertFalse(h.recordingFile("7.m4a").exists())
    }

    @Test fun `a recording for a call no longer in the history is deleted`() = runBlocking {
        val h = CallHistory(tmp.newFolder(), scope)
        h.newRecordingFile(9).writeBytes(byteArrayOf(1))
        h.setRecording(9, "9.m4a", bytes = 1, video = false)
        assertFalse(h.recordingFile("9.m4a").exists())
    }

    @Test fun `a recording's size and kind are stored`() {
        val r = answered.copy(recording = "7.mp4", recordingBytes = 1234, recordingVideo = true)
        assertEquals(listOf(r), decodeRecords(encodeRecords(listOf(r))))
    }

    @Test fun `the extension a call was transferred to is stored`() {
        val r = answered.copy(transferredTo = "Mom")
        assertEquals(listOf(r), decodeRecords(encodeRecords(listOf(r))))
    }

    @Test fun `a call we placed to the doorbell is stored as ours`() {
        val r = answered.copy(outgoing = true)
        assertEquals(listOf(r), decodeRecords(encodeRecords(listOf(r))))
        assertEquals(false, decodeRecords(encodeRecords(listOf(answered))).single().outgoing)
    }

    @Test fun `an mp4 recorded before its kind was stored has the video`() {
        val text = """[{"id":7,"started":1,"recording":"7.mp4"},""" +
            """{"id":8,"started":2,"recording":"8.m4a"}]"""
        assertEquals(listOf(true, false), decodeRecords(text).map { it.recordingVideo })
    }

    @Test fun `a recording in the user's folder is deleted through its document`() = runBlocking {
        val deleted = mutableListOf<String>()
        val h = CallHistory(tmp.newFolder(), scope) { deleted += it }
        val uri = "content://docs/tree/x/document/x%2F2027-01-15_18-42-07_Gate.mp4"
        h.put(missed.copy(id = 7))
        h.setRecording(7, uri, bytes = 10, video = true)
        h.delete(7)
        assertEquals(listOf(uri), deleted)
    }

    @Test fun `pruning recordings keeps the calls`() = runBlocking {
        val h = CallHistory(tmp.newFolder(), scope)
        h.put(missed.copy(id = 1, startedAt = 1_000))
        h.put(missed.copy(id = 2, startedAt = 2_000))
        h.newRecordingFile(1).writeBytes(ByteArray(600))
        h.setRecording(1, "1.m4a", bytes = 600, video = false)
        h.newRecordingFile(2).writeBytes(ByteArray(600))
        h.setRecording(2, "2.m4a", bytes = 600, video = false)
        h.pruneRecordings(now = 3_000, days = KEEP_FOREVER, maxBytes = 1_000)
        assertEquals(
            listOf(2L to "2.m4a", 1L to null),
            h.records.value.map { it.id to it.recording },
        )
        assertFalse(h.recordingFile("1.m4a").exists())
        assertTrue(h.recordingFile("2.m4a").exists())
    }

    @Test fun `an old recording without a stored size counts its file`() = runBlocking {
        val h = CallHistory(tmp.newFolder(), scope)
        h.put(missed.copy(id = 1, startedAt = 1_000, recording = "1.m4a"))
        h.put(missed.copy(id = 2, startedAt = 2_000, recording = "2.m4a"))
        h.newRecordingFile(1).writeBytes(ByteArray(800))
        h.newRecordingFile(2).writeBytes(ByteArray(800))
        h.pruneRecordings(now = 3_000, days = KEEP_FOREVER, maxBytes = 1_000)
        assertNull(h.records.value.single { it.id == 1L }.recording)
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
        h.put(answered)
        h.put(missed)
        h.clear()
        assertEquals(emptyList<CallRecord>(), h.records.value)
        assertEquals("[]", File(h.photoFile("x").parentFile!!.parentFile, "calls.json").readText())
    }

    @Test fun `delete all leaves the kept calls with their photo and recording`() = runBlocking {
        val h = CallHistory(tmp.newFolder(), scope)
        h.put(answered.copy(photo = h.savePhoto(7, byteArrayOf(1))))
        h.newRecordingFile(7).writeBytes(byteArrayOf(1))
        h.put(missed.copy(photo = h.savePhoto(8, byteArrayOf(2)), recording = "8.m4a"))
        h.newRecordingFile(8).writeBytes(byteArrayOf(2))
        h.setPinned(7, true)
        h.clear()
        assertEquals(listOf(7L), h.records.value.map { it.id })
        assertTrue(h.photoFile("7.jpg").exists())
        assertTrue(h.recordingFile("7.m4a").exists())
        assertFalse(h.photoFile("8.jpg").exists())
        assertFalse(h.recordingFile("8.m4a").exists()) // the others' recordings do go
    }

    /** The recording is set apart from the call's states: a later state mustn't lose its size or video. */
    @Test fun `a later update keeps the recording's size and kind`() = runBlocking {
        val h = CallHistory(tmp.newFolder(), scope)
        h.put(answered.copy(recording = null))
        h.setRecording(7, "7.mp4", 4_096, video = true)
        h.put(answered.copy(recording = null, endedAt = 10_000))
        val r = h.records.value.single()
        assertEquals("7.mp4", r.recording)
        assertEquals(4_096L, r.recordingBytes)
        assertTrue(r.recordingVideo)
    }

    @Test fun `a kept call survives pruning and a restart, and can be let go`() = runBlocking {
        val dir = tmp.newFolder()
        val day = 24 * 60 * 60 * 1000L
        CallHistory(dir, scope).apply {
            put(answered.copy(startedAt = 0))
            setPinned(7, true)
        }
        val h = CallHistory(dir, scope)
        h.prune(now = 41 * day, days = 7)
        assertEquals(listOf(true), h.records.value.map { it.pinned })
        h.setPinned(7, false)
        h.prune(now = 41 * day, days = 7)
        assertEquals(emptyList<CallRecord>(), h.records.value)
    }

    /** Kept while it still rang: the call's next states mustn't undo it. */
    @Test fun `a call kept while it rings stays kept when it ends`() = runBlocking {
        val h = CallHistory(tmp.newFolder(), scope)
        h.put(answered.copy(endedAt = null))
        h.setPinned(7, true)
        h.put(answered) // the service's record of the ended call, without the pin
        assertTrue(h.records.value.single().pinned)
    }

    @Test fun `a kept call is stored as kept`() = assertEquals(
        listOf(answered.copy(pinned = true)),
        decodeRecords(encodeRecords(listOf(answered.copy(pinned = true)))),
    )

    // ---- photo address --------------------------------------------------------

    @Test fun `dahua doorbells have a built-in photo address`() {
        assertEquals(
            "http://192.0.2.10/cgi-bin/snapshot.cgi?channel=1",
            Doorbell(host = " 192.0.2.10 ").snapshotUrl(),
        )
        assertNull(Doorbell(host = " ").snapshotUrl())
    }

    @Test fun `custom doorbells use their template, or have no photo`() {
        val custom = Doorbell(
            rtspPreset = RtspPreset.CUSTOM,
            host = "cam.lan",
            username = "us:er",
            password = "p@ss",
        )
        assertNull(custom.snapshotUrl())
        assertEquals(
            "http://us%3Aer:p%40ss@cam.lan/snap.jpg",
            custom.copy(snapshotTemplate = " http://{user}:{pass}@{host}/snap.jpg ").snapshotUrl(),
        )
    }

    @Test fun `a jpeg is recognised by its first bytes`() {
        assertTrue(isJpeg(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
        assertFalse(isJpeg("<html>".toByteArray()))
    }
}
