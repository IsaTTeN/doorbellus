package io.github.isatten.doorbellus.ui

import androidx.lifecycle.viewModelScope
import io.github.isatten.doorbellus.FakeSipEngine
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.data.HouseExtension
import io.github.isatten.doorbellus.home.DoorState
import io.github.isatten.doorbellus.sip.CallAudio
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.EndReason
import io.github.isatten.doorbellus.sip.Transfer
import io.github.isatten.doorbellus.sip.TransferFailure
import io.github.isatten.doorbellus.sip.TransferStep
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** What the call screen shows and does, without PJSIP; the time is the test's. */
@OptIn(ExperimentalCoroutinesApi::class)
class CallViewModelTest {
    private val main = StandardTestDispatcher()
    private val engine = FakeSipEngine()
    private val front = Doorbell(
        id = "1",
        name = "Front",
        sipCaller = "8000",
        dtmfCode = "1,2",
        doorSensor = "binary_sensor.front",
    )
    private val back = Doorbell(id = "2", name = "Back", sipCaller = "8001", dtmfCode = "9")
    private val settings = MutableStateFlow(
        DoorbellConfig(doorbells = listOf(front, back), haServer = "ha.example", haToken = "t"),
    )

    /** The sensors being read now, and how often one was started. */
    private var reading = 0
    private var started = 0
    private val reads = MutableStateFlow(DoorState.OPEN)

    /** Until it completes, a sensor no longer needed does not let go, as a stuck HTTP request. */
    private var stuck: CompletableDeferred<Unit>? = null
    private val ringing = CallState.Incoming("Door", 1, "8000")
    private val active = CallState.Active("Door", 1, "8000")

    @Before fun setUp() = Dispatchers.setMain(main)

    @After fun tearDown() = Dispatchers.resetMain()

    /** Runs [test] on a ViewModel and, at first, a screen showing it. */
    private fun onCall(test: suspend TestScope.(CallViewModel, screen: Job) -> Unit) =
        runTest(main) {
            val model = CallViewModel(
                settings,
                engine,
                sensor = { _, _, entity ->
                    flow {
                        if (entity.isEmpty()) {
                            emit(null)
                            return@flow
                        }
                        started++
                        reading++
                        try {
                            emitAll(reads)
                        } finally {
                            withContext(NonCancellable) { stuck?.await() }
                            reading--
                        }
                    }
                },
                elapsedMs = { testScheduler.currentTime },
            )
            val screen = show(model)
            runCurrent()
            test(model, screen)
            model.viewModelScope.cancel()
            screen.cancel()
        }

    private fun TestScope.show(model: CallViewModel) = launch { model.ui.collect {} }

    private fun TestScope.call(state: CallState) {
        engine.call.value = state
        runCurrent()
    }

    private val CallViewModel.phase get() = ui.value?.doorButton

    @Test fun `nothing shows without a call`() = onCall { model, _ ->
        assertNull(model.ui.value)
    }

    @Test fun `the calling doorbell shows, and its sensor once answered`() = onCall { model, _ ->
        call(ringing)
        assertEquals(front, model.ui.value?.doorbell)
        assertNull(model.ui.value?.doorState)
        call(active)
        assertEquals(DoorState.OPEN, model.ui.value?.doorState)
        call(CallState.Ended(EndReason.HUNG_UP, 1))
        assertNull(model.ui.value?.doorState)
        assertEquals(0, reading)
    }

    @Test fun `another call's audio and transfer do not show`() = onCall { model, _ ->
        engine.callAudio.value = CallAudio(callId = 7)
        engine.transfer.value = Transfer(7, "Ana", "102", TransferStep.TALKING)
        call(active)
        assertNull(model.ui.value?.audio)
        assertNull(model.ui.value?.transfer)
        engine.callAudio.value = CallAudio(callId = 1)
        runCurrent()
        assertEquals(1L, model.ui.value?.audio?.callId)
    }

    @Test fun `the door button guards after answering, then sends that doorbell's code`() =
        onCall { model, _ ->
            call(active)
            assertEquals(DoorButtonPhase.ANSWER_GUARD, model.phase)
            model.openDoor(1)
            assertEquals(emptyList<String>(), engine.asked)
            advanceTimeBy(DOOR_ANSWER_GUARD_MS + 1)
            assertEquals(DoorButtonPhase.READY, model.phase)
            model.openDoor(2) // not the call on screen
            assertEquals(emptyList<String>(), engine.asked)
            model.openDoor(1)
            assertEquals(listOf("dtmf 1 1,2"), engine.asked)
        }

    @Test fun `the code is not sent twice, also after a turn of the phone`() = onCall {
            model,
            screen,
        ->
        call(active)
        advanceTimeBy(DOOR_ANSWER_GUARD_MS + 1)
        model.openDoor(1)
        model.openDoor(1) // before the screen knows
        runCurrent()
        assertEquals(DoorButtonPhase.SENT, model.phase)
        screen.cancel()
        runCurrent()
        val turned = show(model)
        runCurrent()
        assertEquals(DoorButtonPhase.SENT, model.phase)
        model.openDoor(1)
        assertEquals(1, engine.asked.size)
        advanceTimeBy(DOOR_SENT_REST_MS + 1)
        assertEquals(DoorButtonPhase.READY, model.phase)
        turned.cancel()
    }

    @Test fun `a new call starts anew`() = onCall { model, _ ->
        call(active)
        advanceTimeBy(DOOR_ANSWER_GUARD_MS + 1)
        model.openDoor(1)
        call(CallState.Active("Door", 2, "8001"))
        assertEquals(DoorButtonPhase.ANSWER_GUARD, model.phase)
        advanceTimeBy(DOOR_ANSWER_GUARD_MS + 1)
        model.openDoor(2)
        assertEquals(listOf("dtmf 1 1,2", "dtmf 2 9"), engine.asked)
    }

    @Test fun `an unknown caller has no door button`() = onCall { model, _ ->
        call(CallState.Active("Someone", 1, "5"))
        advanceTimeBy(DOOR_ANSWER_GUARD_MS + 1)
        assertNull(model.ui.value?.doorbell)
        assertEquals(DoorButtonPhase.NO_CODE, model.phase)
        model.openDoor(1)
        assertEquals(emptyList<String>(), engine.asked)
    }

    @Test fun `the door button guards again when a transfer gives it back`() = onCall { model, _ ->
        call(active)
        advanceTimeBy(DOOR_ANSWER_GUARD_MS + 1)
        val transfer = Transfer(1, "Ana", "102", TransferStep.CALLING)
        engine.transfer.value = transfer
        runCurrent()
        model.openDoor(1)
        advanceTimeBy(10_000)
        engine.transfer.value =
            transfer.copy(step = TransferStep.FAILED, failure = TransferFailure.NO_ANSWER)
        runCurrent()
        assertEquals(DoorButtonPhase.ANSWER_GUARD, model.phase)
        assertEquals(emptyList<String>(), engine.asked)
    }

    @Test fun `the first SIP picture is timed once, from answering`() = onCall { model, _ ->
        call(active)
        advanceTimeBy(700)
        model.videoRendered(1)
        advanceTimeBy(5_000)
        model.videoRendered(1) // the new view after a turn of the phone
        runCurrent()
        assertEquals(700L, model.ui.value?.sipFirstImageMs)
        assertEquals(listOf("rendered 1", "rendered 1"), engine.asked)
    }

    @Test fun `a turn of the phone does not read the sensor anew, leaving stops it`() =
        onCall { model, screen ->
            call(active)
            screen.cancel()
            advanceTimeBy(1_000)
            assertEquals(1, reading)
            val turned = show(model)
            runCurrent()
            reads.value = DoorState.CLOSED
            runCurrent()
            assertEquals(DoorState.CLOSED, model.ui.value?.doorState)
            assertEquals(1, started)
            turned.cancel()
            advanceTimeBy(6_000)
            assertEquals(0, reading)
            val back = show(model)
            runCurrent()
            assertEquals(2, started)
            back.cancel()
        }

    @Test fun `a door's reading never shows on another call`() = onCall { model, _ ->
        call(active)
        assertEquals(DoorState.OPEN, model.ui.value?.doorState)
        val request = CompletableDeferred<Unit>().also { stuck = it }
        call(CallState.Active("Door", 2, "8001")) // this one has no sensor
        assertEquals(back, model.ui.value?.doorbell)
        assertNull(model.ui.value?.doorState)
        request.complete(Unit)
        runCurrent()
        assertNull(model.ui.value?.doorState)
    }

    @Test fun `nor on the next call of the same doorbell`() = onCall { model, _ ->
        call(active)
        val request = CompletableDeferred<Unit>().also { stuck = it }
        call(CallState.Ended(EndReason.HUNG_UP, 1))
        call(CallState.Active("Door", 2, "8000"))
        assertNull(model.ui.value?.doorState)
        reads.value = DoorState.CLOSED
        request.complete(Unit)
        runCurrent()
        assertEquals(DoorState.CLOSED, model.ui.value?.doorState)
    }

    @Test fun `a call that replaced another with the screen hidden starts anew`() =
        onCall { model, screen ->
            call(active)
            advanceTimeBy(DOOR_ANSWER_GUARD_MS + 1)
            screen.cancel()
            runCurrent()
            call(CallState.Active("Door", 2, "8001"))
            val returned = show(model)
            runCurrent()
            assertEquals(DoorButtonPhase.ANSWER_GUARD, model.phase)
            model.openDoor(1)
            assertEquals(emptyList<String>(), engine.asked)
            model.videoRendered(1) // the earlier call's view
            runCurrent()
            assertNull(model.ui.value?.sipFirstImageMs)
            returned.cancel()
        }

    @Test fun `the end shows for a moment, then the engine is idle`() = onCall { model, screen ->
        val ended = CallState.Ended(EndReason.MISSED, 1)
        call(ended)
        screen.cancel() // also with the screen elsewhere
        advanceTimeBy(1_900)
        assertEquals(ended, engine.call.value)
        advanceTimeBy(200)
        assertEquals(listOf("acknowledge 1"), engine.asked)
        assertEquals(CallState.Idle, engine.call.value)
    }

    /** Doorbells that can be called back: a SIP line, and Call the doorbell on by default. */
    private fun callable() {
        settings.value = settings.value.copy(sipServer = "pbx.example", sipUser = "9002")
    }

    private suspend fun CallViewModel.isDone() = done.first()

    @Test fun `a missed call offers Call again, and the screen stays past the engine's idle`() =
        onCall { model, _ ->
            callable()
            call(ringing)
            call(CallState.Ended(EndReason.MISSED, 1))
            assertEquals(true, model.ui.value?.callAgain)
            assertEquals(front, model.ui.value?.doorbell)
            advanceTimeBy(2_100) // the engine is idle again
            assertEquals(CallState.Idle, engine.call.value)
            assertEquals(CallState.Ended(EndReason.MISSED, 1), model.ui.value?.call)
            assertFalse(model.isDone())
            model.callAgain()
            model.callAgain() // a second tap places no second call
            assertEquals(listOf("acknowledge 1", "call 8000"), engine.asked)
        }

    @Test fun `the call placed again takes the screen`() = onCall { model, _ ->
        callable()
        call(ringing)
        call(CallState.Ended(EndReason.HUNG_UP, 1))
        advanceTimeBy(2_100)
        model.callAgain()
        call(CallState.Outgoing("Front", 2, "8000"))
        assertEquals(CallState.Outgoing("Front", 2, "8000"), model.ui.value?.call)
        call(CallState.Ended(EndReason.BUSY, 2))
        assertEquals(true, model.ui.value?.callAgain) // and again, if it was busy
    }

    @Test fun `Close, or a while with nothing done, closes the screen`() = onCall { model, _ ->
        callable()
        call(ringing)
        call(CallState.Ended(EndReason.MISSED, 1))
        advanceTimeBy(2_100)
        model.close()
        runCurrent()
        assertNull(model.ui.value)
        assertTrue(model.isDone())

        call(CallState.Incoming("Door", 2, "8000"))
        call(CallState.Ended(EndReason.MISSED, 2))
        advanceTimeBy(14_900)
        assertFalse(model.isDone())
        advanceTimeBy(200)
        assertNull(model.ui.value)
        assertTrue(model.isDone())
    }

    @Test fun `a call ended here offers nothing, and closes as before`() = onCall { model, _ ->
        callable()
        call(active)
        model.hangUp(1)
        call(CallState.Ended(EndReason.HUNG_UP, 1))
        assertEquals(false, model.ui.value?.callAgain)
        advanceTimeBy(2_100)
        assertNull(model.ui.value)
        assertTrue(model.isDone())
    }

    @Test fun `no Call again with it turned off, or without a SIP line`() = onCall { model, _ ->
        call(ringing)
        call(CallState.Ended(EndReason.MISSED, 1))
        assertEquals(false, model.ui.value?.callAgain) // no SIP line in these settings
        callable()
        settings.value = settings.value.copy(callDoorbellEnabled = false)
        call(CallState.Incoming("Door", 2, "8000"))
        call(CallState.Ended(EndReason.MISSED, 2))
        assertEquals(false, model.ui.value?.callAgain)
    }

    @Test fun `which ends offer Call again`() {
        val offered = EndReason.entries.filter { offersCallAgain(it, endedHere = false) }
        assertEquals(
            listOf(
                EndReason.HUNG_UP,
                EndReason.MISSED,
                EndReason.BUSY,
                EndReason.NO_ANSWER,
                EndReason.UNREACHABLE,
            ),
            offered,
        )
        assertTrue(EndReason.entries.none { offersCallAgain(it, endedHere = true) })
    }

    @Test fun `an answer from the notification waits for the screen, once`() = onCall { model, _ ->
        call(ringing)
        model.answerOnceVisible(1)
        runCurrent()
        assertEquals(emptyList<String>(), engine.asked)
        model.onVisible()
        model.onVisible()
        assertEquals(listOf("answer 1"), engine.asked)
    }

    @Test fun `each action reaches the engine with its call`() = onCall { model, _ ->
        model.answer(1)
        model.setSpeaker(1, false)
        model.mute(1, true)
        model.transfer(1, HouseExtension(name = "Ana", number = "102"))
        model.completeTransfer(1)
        model.cancelTransfer(1)
        model.hangUp(1)
        assertEquals(
            listOf(
                "answer 1",
                "speaker 1 false",
                "mute 1 true",
                "transfer 1 Ana 102",
                "complete 1",
                "cancel 1",
                "hang up 1",
            ),
            engine.asked,
        )
    }
}
