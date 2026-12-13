package io.github.isatten.doorbellus.home

import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Reading the door sensor over and over: a failed read is unknown, and never ends it. */
@RunWith(RobolectricTestRunner::class)
class DoorStatesTest {
    @Test
    fun readsEverySecondAndKeepsGoingAfterAFailure() = runTest {
        val replies =
            ArrayDeque(
                listOf<() -> DoorState>({
                    DoorState.OPEN
                }, { error("HTTP 401") }, { DoorState.CLOSED }),
            )
        val states = pollDoorState { replies.removeFirst()() }.take(3).toList()
        assertEquals(listOf(DoorState.OPEN, DoorState.UNKNOWN, DoorState.CLOSED), states)
        assertEquals(2_000L, currentTime)
    }
}
