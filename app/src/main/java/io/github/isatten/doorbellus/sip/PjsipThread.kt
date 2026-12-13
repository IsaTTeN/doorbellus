package io.github.isatten.doorbellus.sip

import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.log.Log
import org.pjsip.pjsua2.Endpoint
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * The one thread ("pjsip") that every PJSIP call runs on, and the callbacks PJSIP makes while
 * it handles its events (media events may come from another thread). It runs the jobs posted
 * to it, then lets [endpoint] handle its network events (threadCnt = 0), over and over.
 */
internal class PjsipThread(private val endpoint: () -> Endpoint?) {
    private val jobs = LinkedBlockingQueue<() -> Unit>()
    private val delayer = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "pjsip-delay").apply { isDaemon = true }
    }
    private var thread: Thread? = null

    fun post(job: () -> Unit) {
        ensureThread()
        jobs.add(job)
    }

    /** Posts [job] after [delayMs]. */
    fun postDelayed(delayMs: Long, job: () -> Unit) {
        delayer.schedule({ post(job) }, delayMs, TimeUnit.MILLISECONDS)
    }

    @Synchronized
    private fun ensureThread() {
        if (thread != null) return
        thread = Thread({ loop() }, "pjsip").apply {
            isDaemon = true
            start()
        }
    }

    private fun loop() {
        while (true) {
            while (true) {
                val job = jobs.poll() ?: break
                try {
                    job()
                } catch (e: Exception) {
                    Log.e(TAG, "PJSIP operation failed", e)
                }
            }
            endpoint()?.libHandleEvents(EVENT_WAIT_MS) ?: Thread.sleep(EVENT_WAIT_MS)
        }
    }

    private companion object {
        /**
         * The longest the thread waits for network events before it runs its own jobs
         * again; also its pause while there is no endpoint.
         */
        const val EVENT_WAIT_MS = 20L
    }
}
