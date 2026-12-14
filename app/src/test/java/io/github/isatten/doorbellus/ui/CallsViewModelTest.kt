package io.github.isatten.doorbellus.ui

import androidx.lifecycle.viewModelScope
import io.github.isatten.doorbellus.history.CallHistory
import io.github.isatten.doorbellus.history.CallRecord
import io.github.isatten.doorbellus.history.CallResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the call history screen does to the calls; the history's org.json needs Robolectric. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class CallsViewModelTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val older = CallRecord(1, 1_000, doorbellName = "Front", result = CallResult.MISSED)
    private val newer = CallRecord(2, 2_000, doorbellName = "Front", result = CallResult.MISSED)

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    private fun model() = CallsViewModel(
        CallHistory(tmp.newFolder(), scope).apply {
            runBlocking {
                put(older)
                put(newer)
            }
        },
    )

    /** Waits until every change asked of the ViewModel is done, then checks the calls. */
    private fun CallsViewModel.waitFor(expected: List<CallRecord>) = runBlocking {
        withTimeout(5_000) { viewModelScope.coroutineContext.job.children.forEach { it.join() } }
        assertEquals(expected, records.value)
    }

    @Test fun `a call is deleted`() {
        val calls = model()
        calls.delete(1)
        calls.waitFor(listOf(newer))
    }

    @Test fun `clearing keeps the kept calls`() {
        val calls = model()
        calls.setPinned(1, true)
        calls.waitFor(listOf(newer, older.copy(pinned = true)))
        calls.clear()
        calls.waitFor(listOf(older.copy(pinned = true)))
    }
}
