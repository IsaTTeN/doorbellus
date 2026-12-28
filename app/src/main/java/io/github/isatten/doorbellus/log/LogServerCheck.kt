package io.github.isatten.doorbellus.log

import android.content.Context
import android.os.Build
import android.os.Process
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.net.HttpTimeouts
import io.github.isatten.doorbellus.net.openHttp
import io.github.isatten.doorbellus.net.use
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.URL

/** The answer to Settings' "Test connection" for the log server. */
sealed interface LogServerCheck {
    /** The test line is on the server. */
    data object Connected : LogServerCheck

    /** The address cannot be turned into a server URL. */
    data object Invalid : LogServerCheck

    /** Nothing answered at [server] (host:port), or the connection broke. */
    data class Unreachable(val server: String) : LogServerCheck

    /** Something answered, but did not take the line. */
    data class HttpError(val status: Int) : LogServerCheck
}

/** What an HTTP [status] from the ingest endpoint means for the test. */
internal fun checkOutcome(status: Int): LogServerCheck =
    if (status in 200..299) LogServerCheck.Connected else LogServerCheck.HttpError(status)

/** The test line: in English like the rest of the log, with the usual fields. */
internal fun testLine(context: LogContext, nowMs: Long, pid: Int, tid: Int): String = toJsonLine(
    LogRecord(nowMs, pid, tid, 'I', TAG, "DoorBellus: connection test"),
    context,
)

/**
 * Sends one test line to [server], whether remote logs are on or not, and says what
 * happened. Runs on the IO dispatcher.
 */
suspend fun checkLogServer(context: Context, server: String): LogServerCheck =
    withContext(Dispatchers.IO) {
        val url = ingestUrl(server) ?: return@withContext LogServerCheck.Invalid
        val target = URL(url)
        val hostPort = if (target.port == -1) target.host else "${target.host}:${target.port}"
        val line = testLine(
            LogContext(
                app = context.packageName,
                device = "${Build.MANUFACTURER} ${Build.MODEL}",
                version = runCatching {
                    context.packageManager.getPackageInfo(context.packageName, 0).versionName
                }.getOrNull() ?: "?",
            ),
            System.currentTimeMillis(),
            Process.myPid(),
            Process.myTid(),
        )
        val body = (line + "\n").toByteArray()
        try {
            val status = openHttp(target, TEST_TIMEOUTS).use { conn ->
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/stream+json")
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
                conn.responseCode
            }
            Log.i(TAG, "Log server test: HTTP $status")
            checkOutcome(status)
        } catch (e: IOException) {
            Log.w(TAG, "Log server test: not reachable (${e.javaClass.simpleName})")
            LogServerCheck.Unreachable(hostPort)
        }
    }

private val TEST_TIMEOUTS = HttpTimeouts(connectMs = 5_000, readMs = 10_000)
