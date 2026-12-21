package io.github.isatten.doorbellus.data

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The doorbells' own home photos: the files, changed one at a time and in order. */
@RunWith(RobolectricTestRunner::class)
class HomePhotoTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    private fun photo(id: String) = homePhotoFile(context, id)

    private fun store(id: String, content: String) {
        photo(id).parentFile?.mkdirs()
        photo(id).writeText(content)
    }

    /** Starts saving a photo as [id]'s, which ends once [go] completes. */
    private fun CoroutineScope.slowSave(id: String, go: CompletableDeferred<Unit>): Job =
        now { homePhotoWork { go.await().also { store(id, "picked") } } }

    /** Asked right away, so the order of the calls is the order they were asked in. */
    private fun CoroutineScope.now(work: suspend () -> Unit): Job =
        launch(start = CoroutineStart.UNDISPATCHED) { work() }

    /** What was asked last has not touched the photo: it would have by now, without waiting. */
    private suspend fun assertItWaits() {
        delay(200)
        assertEquals("before", photo("a").readText())
    }

    @Test
    fun aRestoredPhotoIsNotReplacedByOneStillBeingSaved() = runBlocking {
        store("a", "before")
        val go = CompletableDeferred<Unit>()
        val save = slowSave("a", go)
        val restore = now { replaceHomePhotos(context, mapOf("a" to "restored".toByteArray())) }
        assertItWaits()
        go.complete(Unit)
        withTimeout(5_000) { listOf(save, restore).forEach { it.join() } }
        assertEquals("restored", photo("a").readText())
    }

    @Test
    fun aDeletedPhotoDoesNotComeBackFromOneStillBeingSaved() = runBlocking {
        store("a", "before")
        val go = CompletableDeferred<Unit>()
        val save = slowSave("a", go)
        val delete = now { deleteHomePhoto(context, "a") }
        assertItWaits()
        go.complete(Unit)
        withTimeout(5_000) { listOf(save, delete).forEach { it.join() } }
        assertFalse(photo("a").exists())
    }

    @Test
    fun aRestoreLeavesOnlyTheBackupsPhotos() = runBlocking {
        store("old", "old")
        replaceHomePhotos(context, mapOf("a" to "A".toByteArray(), "../b" to "B".toByteArray()))
        assertEquals(listOf("a.jpg"), photo("a").parentFile?.list()?.toList())
        assertEquals("A", photo("a").readText())
    }

    @Test
    fun aBackupTakesThePhotosThereAre() = runBlocking {
        store("a", "A")
        val read = readHomePhotos(context, listOf("a", "b"))
        assertEquals(setOf("a"), read.keys)
        assertTrue("A".toByteArray().contentEquals(read["a"]))
    }
}
