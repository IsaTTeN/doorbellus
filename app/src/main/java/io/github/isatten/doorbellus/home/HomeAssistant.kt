package io.github.isatten.doorbellus.home

import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.log.Log
import io.github.isatten.doorbellus.net.HttpTimeouts
import io.github.isatten.doorbellus.net.openHttp
import io.github.isatten.doorbellus.net.use
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** Whether a door is open, as its Home Assistant sensor says. */
enum class DoorState { OPEN, CLOSED, UNKNOWN }

/** Home Assistant's own port, used when the address has neither a scheme nor a port. */
private const val HA_PORT = 8123

/** How often the sensor is read while a call is answered. */
private const val POLL_MS = 1_000L

private val TIMEOUTS = HttpTimeouts(connectMs = 3_000, readMs = 3_000)

/**
 * The Home Assistant base URL from the Settings field: `host`, `host:port`, or a full
 * `http(s)://host[:port]` address (a trailing slash is dropped). Without a scheme it is
 * plain HTTP on port 8123, as Home Assistant is set up by default on a home network.
 * Null for an empty or malformed address, or one with a path, query or credentials.
 */
fun haBaseUrl(input: String): String? {
    val hasScheme = input.contains("://")
    val text = input.trim().trimEnd('/')
    if (text.isEmpty() || text.any { it.isWhitespace() }) return null
    val uri =
        runCatching { URI(if (hasScheme) text else "http://$text") }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") return null
    val host = uri.host ?: return null
    if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
    if (!uri.rawPath.isNullOrEmpty()) return null
    val port = when {
        uri.port != -1 -> uri.port
        hasScheme -> -1
        else -> HA_PORT
    }
    if (port != -1 && port !in 1..65535) return null
    return "$scheme://$host" + if (port == -1) "" else ":$port"
}

private val ENTITY_ID = Regex("""^[a-z0-9_]+\.[a-z0-9_]+$""")

/** True for a well-formed Home Assistant entity id, such as `binary_sensor.front_door`. */
fun isEntityId(text: String): Boolean = ENTITY_ID.matches(text.trim())

/** The REST address of [entity]'s state; null when the server or the entity is not valid. */
fun haStateUrl(server: String, entity: String): String? {
    val base = haBaseUrl(server) ?: return null
    if (!isEntityId(entity)) return null
    return "$base/api/states/${entity.trim()}"
}

private val STATE = Regex(""""state"\s*:\s*"([^"]*)"""")

/**
 * The door state in a `/api/states/<entity>` reply: `on` is open and `off` is closed, as
 * for a door binary sensor (also `open`/`closed`, as some covers and locks report). Any
 * other state, such as `unavailable`, is unknown.
 */
fun parseDoorState(json: String): DoorState =
    when (STATE.find(json)?.groupValues?.get(1)?.lowercase()) {
        "on", "open" -> DoorState.OPEN
        "off", "closed" -> DoorState.CLOSED
        else -> DoorState.UNKNOWN
    }

/** One read of the sensor at [url]. Never logs the token. */
private suspend fun readDoorState(url: String, token: String): DoorState =
    withContext(Dispatchers.IO) {
        openHttp(URL(url), TIMEOUTS).use { conn ->
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) error("HTTP $code")
            parseDoorState(conn.inputStream.bufferedReader().use { it.readText() })
        }
    }

/**
 * The door state of the sensor at [url], read every second for as long as it is collected.
 * While Home Assistant cannot be reached the state is [DoorState.UNKNOWN]; each new error
 * and each change of state is logged once.
 */
fun doorStates(url: String, token: String): Flow<DoorState> =
    pollDoorState { readDoorState(url, token) }

/**
 * The state of the door whose sensor is [entity] on [server], as [doorStates]; unknown until
 * first read. Null when there is nothing to show: no sensor, or Home Assistant not set up.
 */
fun doorSensor(server: String, token: String, entity: String): Flow<DoorState?> {
    val url = if (token.isNotBlank()) haStateUrl(server, entity) else null
    if (url == null) return flowOf(null)
    return doorStates(url, token.trim()).onStart { emit(DoorState.UNKNOWN) }
}

/** [doorStates], reading the sensor with [read]. */
internal fun pollDoorState(read: suspend () -> DoorState): Flow<DoorState> = flow {
    var last = DoorState.UNKNOWN
    var lastError: String? = null
    while (true) {
        val state = runCatching { read() }
            .onFailure {
                if (it is CancellationException) throw it // the screen closed: not an error
                val message = "${it.javaClass.simpleName}: ${it.message}"
                if (message != lastError) Log.w(TAG, "Door sensor not readable ($message)")
                lastError = message
            }
            .onSuccess { lastError = null }
            .getOrDefault(DoorState.UNKNOWN)
        if (state != last) Log.i(TAG, "Door sensor: $state")
        last = state
        emit(state)
        delay(POLL_MS)
    }
}
