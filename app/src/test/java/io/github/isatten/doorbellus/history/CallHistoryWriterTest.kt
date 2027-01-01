package io.github.isatten.doorbellus.history

import io.github.isatten.doorbellus.FakeSipEngine
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.data.RtspPreset
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.EndReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import org.robolectric.RuntimeEnvironment
import java.io.File

/** What the history gets from the calls' states; the history's org.json needs Robolectric. */
@RunWith(RobolectricTestRunner::class)
class CallHistoryWriterTest {
    @get:Rule val tmp = TemporaryFolder()

    // Each state reaches the writer as the test sets it.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val engine = FakeSipEngine()
    private val gate = Doorbell(
        id = "gate",
        name = "Gate",
        sipCaller = "8000",
        rtspPreset = RtspPreset.CUSTOM,
        rtspMain = "rtsp://camera/main",
    )
    private val config =
        MutableStateFlow(DoorbellConfig(doorbells = listOf(gate), recordMissed = true))
    private val history by lazy { CallHistory(tmp.newFolder(), scope) }
    private val video = FakeMissedCallVideo()
    private val missed = Channel<CallRecord>(Channel.UNLIMITED)

    /** The writer's own coroutines, which run until it is cancelled. */
    private var standing = 0

    @After fun tearDown() = runBlocking { scope.coroutineContext.job.cancelAndJoin() }

    private fun startWriter() {
        writer().start()
        standing = jobs(scope.coroutineContext.job)
    }

    private fun writer() = CallHistoryWriter(
        scope = scope,
        engine = engine,
        config = config,
        history = history,
        resolver = RuntimeEnvironment.getApplication().contentResolver,
        videoOf = { null },
        missedVideo = video,
        onMissed = { record, photo ->
            photo?.join()
            missed.send(record)
        },
    )

    private fun jobs(job: Job): Int = job.children.sumOf { 1 + jobs(it) }

    /** Waits until all that the calls started (videos, notifications) is done. */
    private fun settle() = runBlocking {
        withTimeout(5_000) { while (jobs(scope.coroutineContext.job) > standing) delay(5) }
    }

    private fun ring(id: Long) {
        engine.call.value = CallState.Incoming("Door", id, "8000")
        record(id) { true } // written: a recording is only kept for a call in the history
    }

    private fun end(id: Long, reason: EndReason) {
        engine.call.value = CallState.Ended(reason, id)
    }

    /** Call [id]'s record, once it is as [ready] says. */
    private fun record(id: Long, ready: (CallRecord) -> Boolean): CallRecord = runBlocking {
        withTimeout(5_000) {
            history.records.first { list -> list.any { it.id == id && ready(it) } }
                .first { it.id == id }
        }
    }

    private fun nextMissed(): Long = runBlocking { withTimeout(5_000) { missed.receive().id } }

    private fun nextStop(): String = runBlocking { withTimeout(5_000) { video.stops.receive() } }

    @Test fun `a missed call is written with its video, and told`() {
        startWriter()
        ring(1)
        end(1, EndReason.MISSED)

        val record = record(1) { it.recording != null && it.endedAt != null }
        assertEquals(CallResult.MISSED, record.result)
        assertEquals("gate", record.doorbellId)
        assertEquals("Gate", record.doorbellName)
        assertTrue(record.recordingVideo)
        assertEquals(BYTES, history.recordingFile("1.mp4").readText())
        assertEquals(listOf("1 rtsp://camera/main"), video.starts)
        assertEquals("1 keep", nextStop())
        assertEquals(1L, nextMissed())
    }

    @Test fun `an answered call drops the missed-call video, and is not told as missed`() {
        startWriter()
        ring(1)
        engine.call.value = CallState.Active("Door", 1, "8000")
        assertEquals("1 drop", nextStop())
        end(1, EndReason.HUNG_UP)
        settle()

        val answered = record(1) { it.endedAt != null }
        assertEquals(CallResult.ANSWERED, answered.result)
        assertNull(answered.recording)
        assertTrue("not a missed call", missed.tryReceive().isFailure)
    }

    @Test fun `with the setting off a missed call has no video`() {
        config.value = config.value.copy(recordMissed = false)
        startWriter()
        ring(1)
        end(1, EndReason.MISSED)

        assertEquals(1L, nextMissed())
        assertNull(record(1) { it.endedAt != null }.recording)
        assertTrue(video.starts.isEmpty())
    }

    @Test fun `our own call to the doorbell is never told as missed`() {
        startWriter()
        engine.call.value = CallState.Outgoing("Gate", 1, "8000")
        end(1, EndReason.NO_ANSWER)
        settle()

        val ours = record(1) { it.endedAt != null }
        assertTrue(ours.outgoing)
        assertEquals(CallResult.NOT_CONNECTED, ours.result)
        assertTrue(video.starts.isEmpty())
        assertTrue("not a missed call", missed.tryReceive().isFailure)
    }

    @Test fun `the stored video does not stay behind`() {
        startWriter()
        ring(1)
        end(1, EndReason.MISSED)
        settle()

        assertTrue(record(1) { it.recording != null }.recordingVideo)
        assertFalse(video.made!!.exists())
    }

    private inner class FakeMissedCallVideo : MissedCallVideo {
        val starts = mutableListOf<String>()
        val stops = Channel<String>(Channel.UNLIMITED)

        @Volatile var made: File? = null

        override fun start(callId: Long, doorbell: Doorbell) {
            starts += "$callId ${doorbell.rtspUrl()}"
        }

        override suspend fun stop(callId: Long, keep: Boolean): File? {
            stops.send("$callId ${if (keep) "keep" else "drop"}")
            if (!keep) return null
            return tmp.newFile("$callId.mp4").apply { writeText(BYTES) }.also { made = it }
        }
    }

    private companion object {
        const val BYTES = "video"
    }
}
