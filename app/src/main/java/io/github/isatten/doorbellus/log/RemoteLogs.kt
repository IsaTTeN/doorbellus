package io.github.isatten.doorbellus.log

import android.content.Context
import android.os.Build
import android.os.Process
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.net.HttpTimeouts
import io.github.isatten.doorbellus.net.openHttp
import io.github.isatten.doorbellus.net.use
import io.github.isatten.doorbellus.sip.CallState
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream

/** What Settings say about remote logs. */
data class RemoteLogsConfig(
    val enabled: Boolean,
    val server: String,
    /** The user's passwords and door code: blanked out wherever they show up. */
    val secrets: List<String>,
)

/**
 * Sends this app's logs to the user's own log server (VictoriaLogs, see
 * docs/REMOTE-LOGS.md), so problems can be looked at later without a USB cable.
 *
 * Reads the app's own logcat (`logcat --pid`): every `Log.*` line of the app, PJSIP,
 * ExoPlayer and the system's codecs, with no change to the code that logs. Each line
 * is redacted ([Redactor]), tagged with the network and the current call, and stored
 * in a [LogBuffer] in the app's files, and uploaded when [uploadDue] says so.
 * Off by default; nothing is read or kept while off.
 *
 * Battery: no wake locks and no alarms. Uploads happen only while the phone is awake
 * anyway: often with the screen on or during a call, rarely otherwise, right after a
 * call ends and after network changes. Batches are gzip-compressed to keep the radio
 * on for as little as possible.
 */
class RemoteLogs(private val context: Context) {
    private val buffer = LogBuffer(File(context.filesDir, "remote-logs"))
    private val monitor = PhoneMonitor(context) { scheduleUpload(NETWORK_SETTLE_SEC) }
    private val executor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "remote-logs").apply { isDaemon = true }
    }
    private val baseContext = LogContext(
        app = context.packageName,
        device = "${Build.MANUFACTURER} ${Build.MODEL}",
        version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()
            ?: "?",
    )

    @Volatile private var config = RemoteLogsConfig(false, "", emptyList())

    @Volatile private var redactor = Redactor()

    @Volatile private var callTag: String? = null

    @Volatile private var lastCallState: CallState = CallState.Idle

    // Reader state.
    @Volatile private var logcat: java.lang.Process? = null

    @Volatile private var reader: Thread? = null
    private val merger = LineMerger()

    @Volatile private var lastLineTimeMs = 0L
    private var tasks = emptyList<ScheduledFuture<*>>()

    @Volatile private var uploadFailing = false
    private var lastUploadMs = 0L // on the executor only

    private var applied = false // the settings as read at startup have been applied

    @Synchronized
    fun apply(new: RemoteLogsConfig) {
        val wasOn = config.enabled
        config = new
        redactor = Redactor(new.secrets)
        // Turned on by the user now: only what is logged from now on. At startup, with logs
        // already on, the whole process's logs (its start included) were consented to.
        if (new.enabled && !wasOn && applied) lastLineTimeMs = System.currentTimeMillis()
        applied = true
        when {
            new.enabled && !wasOn -> start()
            !new.enabled && wasOn -> stop()
            new.enabled -> scheduleUpload(SETTINGS_UPLOAD_DELAY_SEC)
        }
    }

    /** Follows the call state, for the "call" field. */
    @Synchronized
    fun onCallState(state: CallState) {
        val tag = nextCallTag(callTag, lastCallState, state, System.currentTimeMillis())
        val ended = state is CallState.Ended && lastCallState !is CallState.Ended
        lastCallState = state
        // Send the call's logs while they are fresh (the phone is awake now anyway).
        if (ended && config.enabled) scheduleUpload(CALL_END_UPLOAD_DELAY_SEC)
        if (tag != callTag) {
            callTag = tag
            if (tag != null) Log.i(TAG, "Call log tag: $tag")
        }
    }

    private fun start() {
        Log.i(TAG, "Remote logs on")
        monitor.start()
        startReader()
        tasks = listOf(
            executor.scheduleWithFixedDelay({
                safely { uploadIfDue() }
            }, CHECK_EVERY_SEC, CHECK_EVERY_SEC, TimeUnit.SECONDS),
            executor.scheduleWithFixedDelay({
                safely { monitor.logSnapshot() }
            }, 0, SNAPSHOT_EVERY_SEC, TimeUnit.SECONDS),
        )
    }

    private fun stop() {
        Log.i(TAG, "Remote logs off: deleting the logs not sent yet")
        tasks.forEach { it.cancel(false) }
        tasks = emptyList()
        monitor.stop()
        // The reader first: it then takes logcat's end as the stop, not a failure.
        reader = null
        logcat?.destroy()
        logcat = null
        executor.execute { buffer.clear() }
    }

    private fun startReader() {
        val thread = Thread({ readLoop() }, "remote-logs-logcat").apply { isDaemon = true }
        reader = thread
        thread.start()
    }

    /** Reads `logcat` until logs are turned off; restarts it if it ever exits. */
    private fun readLoop() {
        val me = Thread.currentThread()
        while (reader === me) {
            val cmd = mutableListOf(
                "logcat",
                "-v",
                "epoch",
                "-v",
                "usec",
                "-b",
                "main,system,crash",
                "--pid=${Process.myPid()}",
            )
            val since = lastLineTimeMs
            if (since > 0) {
                cmd +=
                    listOf("-T", String.format(Locale.ROOT, "%d.%03d", since / 1000, since % 1000))
            }
            try {
                val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
                logcat = p
                if (reader !== me) { // turned off while starting
                    p.destroy()
                    break
                }
                p.inputStream.bufferedReader().use { input ->
                    while (reader === me) {
                        val line = input.readLine() ?: break
                        val parsed = parseLogcatLine(line)
                        // -T includes the last line we already have.
                        if (parsed != null && parsed.timeMs >= since) {
                            lastLineTimeMs = parsed.timeMs
                            val done = synchronized(merger) { merger.add(parsed) }
                            if (done != null) store(done)
                        }
                        // Nothing more waiting: the entry being joined is complete.
                        // (No timer needed, so nothing wakes up while the app is quiet.)
                        if (!input.ready()) flushMerger()
                    }
                }
            } catch (e: IOException) {
                // Turning the logs off closes logcat under the read: that is not a failure.
                if (reader === me) Log.w(TAG, "Reading logcat failed", e)
            }
            if (reader === me) Thread.sleep(LOGCAT_RESTART_MS)
        }
    }

    private fun flushMerger() {
        val done = synchronized(merger) { merger.flush() } ?: return
        store(done)
    }

    private fun store(r: LogRecord) {
        if (!config.enabled) return
        val clean = r.copy(message = redactor.redact(r.message.take(MAX_MESSAGE_CHARS)))
        val lineContext = baseContext.copy(call = callTag, network = monitor.network)
        buffer.append(toJsonLine(clean, lineContext))
    }

    private fun scheduleUpload(delaySec: Long) {
        executor.schedule({ safely { upload() } }, delaySec, TimeUnit.SECONDS)
    }

    private fun uploadIfDue() {
        val now = System.currentTimeMillis()
        val active = monitor.screenOn || lastCallState !is CallState.Idle
        if (uploadDue(
                now - lastUploadMs,
                active,
                buffer.closedSegments().isNotEmpty(),
                uploadFailing,
            )
        ) {
            upload()
        }
    }

    /** Runs on [executor] only. */
    private fun upload() {
        lastUploadMs = System.currentTimeMillis()
        if (!config.enabled) return
        val url = ingestUrl(config.server) ?: return
        flushMerger()
        val dropped = buffer.takeDropped()
        if (dropped > 0) Log.w(TAG, "Remote logs: buffer full, dropped $dropped bytes of old logs")
        buffer.rotate()
        for (segment in buffer.closedSegments()) {
            if (!config.enabled) return // turned off meanwhile: send nothing more
            val status = try {
                post(url, segment) ?: continue
            } catch (e: IOException) {
                if (!uploadFailing) {
                    Log.w(
                        TAG,
                        "Remote logs: server not reachable (${e.javaClass.simpleName}: ${e.message}); keeping logs on the phone",
                    )
                }
                uploadFailing = true
                return
            }
            when (uploadOutcome(status)) {
                UploadOutcome.SENT -> {
                    buffer.delete(segment)
                    if (uploadFailing) Log.i(TAG, "Remote logs: server reachable again")
                    uploadFailing = false
                }
                UploadOutcome.DROP -> {
                    // The server will never take this batch: don't retry it forever.
                    Log.w(TAG, "Remote logs: server refused a batch (HTTP $status), dropping it")
                    buffer.delete(segment)
                }
                UploadOutcome.RETRY -> {
                    if (!uploadFailing) {
                        Log.w(
                            TAG,
                            "Remote logs: server answered HTTP $status; keeping logs on the phone",
                        )
                    }
                    uploadFailing = true
                    return
                }
            }
        }
    }

    /** Sends one batch; null when there was nothing to send (the batch is then deleted). */
    private fun post(url: String, segment: File): Int? {
        val raw = try {
            segment.readBytes()
        } catch (e: FileNotFoundException) {
            return null // dropped meanwhile because the buffer was full
        }
        // The app may have died in the middle of a line: send only whole lines.
        val whole = raw.copyOf(raw.lastIndexOf('\n'.code.toByte()) + 1)
        if (whole.isEmpty()) {
            buffer.delete(segment)
            return null
        }
        val body = ByteArrayOutputStream().also { bytes ->
            GZIPOutputStream(bytes).use { it.write(whole) }
        }.toByteArray()
        return openHttp(URL(url), UPLOAD_TIMEOUTS).use { conn ->
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/stream+json")
            conn.setRequestProperty("Content-Encoding", "gzip")
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }
            conn.responseCode
        }
    }

    private inline fun safely(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Log.w(TAG, "Remote logs: unexpected error", e)
        }
    }

    private companion object {
        const val CHECK_EVERY_SEC = 30L
        const val SNAPSHOT_EVERY_SEC = 5 * 60L
        const val NETWORK_SETTLE_SEC = 3L
        const val CALL_END_UPLOAD_DELAY_SEC = 2L
        const val MAX_MESSAGE_CHARS = 32_000

        /** Settings applied while sending stays on: an upload goes after this. */
        const val SETTINGS_UPLOAD_DELAY_SEC = 1L

        /** How long reading logcat waits to start again after it stopped. */
        const val LOGCAT_RESTART_MS = 5_000L
        val UPLOAD_TIMEOUTS = HttpTimeouts(connectMs = 10_000, readMs = 20_000)
    }
}
