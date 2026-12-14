package io.github.isatten.doorbellus.history

import android.net.Uri
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.RTSP_HOST
import io.github.isatten.doorbellus.data.RTSP_PASS
import io.github.isatten.doorbellus.data.RTSP_USER
import io.github.isatten.doorbellus.data.RtspPreset
import io.github.isatten.doorbellus.log.Log
import io.github.isatten.doorbellus.net.HttpTimeouts
import io.github.isatten.doorbellus.net.authorization
import io.github.isatten.doorbellus.net.openHttp
import io.github.isatten.doorbellus.net.polled
import io.github.isatten.doorbellus.net.use
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/*
 * The caller's photo for the call history: one still from the doorbell's camera, taken
 * over HTTP when it rings, so it also works with the app closed (the service fetches it).
 */

/**
 * Where [this] doorbell's still image is: the Dahua address, or the user's template with
 * [RTSP_USER], [RTSP_PASS] and [RTSP_HOST]. Null when there is none to fetch.
 */
fun Doorbell.snapshotUrl(): String? = when (rtspPreset) {
    RtspPreset.DAHUA -> host.trim().takeIf {
        it.isNotEmpty()
    }?.let { "http://$it/cgi-bin/snapshot.cgi?channel=1" }
    RtspPreset.CUSTOM -> snapshotTemplate.trim().takeIf { it.isNotEmpty() }
        ?.replace(RTSP_USER, Uri.encode(username))
        ?.replace(RTSP_PASS, Uri.encode(password))
        ?.replace(RTSP_HOST, host.trim())
}

/** A JPEG starts with FF D8. */
internal fun isJpeg(bytes: ByteArray): Boolean =
    bytes.size > 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()

/**
 * Fetches [doorbell]'s still image; null if it has none, or on any failure (timeout, wrong
 * address or password, not a JPEG). Logs the reason, never the address (it may hold the
 * password) nor the credentials.
 */
suspend fun fetchSnapshot(doorbell: Doorbell): ByteArray? = withContext(Dispatchers.IO) {
    val address = doorbell.snapshotUrl() ?: return@withContext null
    try {
        val url = URL(address)
        // Credentials in the address win over the doorbell's (a custom template may hold them).
        val (user, password) = url.userInfo?.split(':', limit = 2)
            ?.let { Uri.decode(it[0]) to Uri.decode(it.getOrElse(1) { "" }) }
            ?: (doorbell.username to doorbell.password)
        val clean = URL(url.protocol, url.host, url.port, url.file)
        var connection = openHttp(clean, TIMEOUTS, followRedirects = true)
        if (connection.responseCode == HttpURLConnection.HTTP_UNAUTHORIZED) {
            val challenge = connection.getHeaderField("WWW-Authenticate").orEmpty()
            connection.disconnect()
            val header = authorization(challenge, user, password, clean.file) ?: run {
                Log.w(TAG, "Snapshot: unsupported authentication")
                return@withContext null
            }
            connection = openHttp(clean, TIMEOUTS, followRedirects = true)
            connection.setRequestProperty("Authorization", header)
        }
        connection.useResponse()
    } catch (e: Exception) {
        Log.w(TAG, "Snapshot failed: ${e.javaClass.simpleName}")
        null
    }
}

private fun HttpURLConnection.useResponse(): ByteArray? = use {
    if (responseCode != HttpURLConnection.HTTP_OK) {
        Log.w(TAG, "Snapshot: HTTP $responseCode")
        null
    } else {
        val out = ByteArrayOutputStream()
        inputStream.use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > MAX_BYTES) error("too large")
            }
        }
        out.toByteArray().takeIf(::isJpeg).also {
            if (it == null) {
                Log.w(TAG, "Snapshot: not a JPEG")
            }
        }
    }
}

/**
 * [doorbell]'s still image, fetched at once and then every [STILL_EVERY_MS] for as long as
 * it is collected: the home screen's card. Null for each fetch that fails.
 */
fun cameraStills(doorbell: Doorbell): Flow<ByteArray?> =
    polled(STILL_EVERY_MS) { fetchSnapshot(doorbell) }

private const val STILL_EVERY_MS = 60_000L
private val TIMEOUTS = HttpTimeouts(connectMs = 4_000, readMs = 6_000)
private const val MAX_BYTES = 3 * 1024 * 1024
