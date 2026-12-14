package io.github.isatten.doorbellus.net

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Asking again and again: at once, then once every period. */
@OptIn(ExperimentalCoroutinesApi::class)
class PollingTest {
    @Test
    fun asksAtOnceThenEveryPeriod() = runTest {
        val askedAt = polled(10_000L) { currentTime }.take(3).toList()
        assertEquals(listOf(0L, 10_000L, 20_000L), askedAt)
    }
}
