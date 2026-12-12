package io.github.isatten.doorbellus.history

import android.net.Uri
import android.util.Log
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.RTSP_HOST
import io.github.isatten.doorbellus.data.RTSP_PASS
import io.github.isatten.doorbellus.data.RTSP_USER
import io.github.isatten.doorbellus.data.RtspPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom

/*
 * The caller's photo for the call history (#25): one still from the doorbell's camera, taken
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
 * The `Authorization` header answering a `WWW-Authenticate` [challenge] (Basic, or Digest
 * with MD5 as door stations use) for a [method] request of [uri] (HTTP: path and query; RTSP:
 * the whole address). Null when the challenge is neither.
 */
internal fun authorization(
    challenge: String,
    user: String,
    password: String,
    uri: String,
    method: String = "GET",
    cnonce: String = newCnonce(),
): String? {
    val scheme = challenge.trim().substringBefore(' ').lowercase()
    if (scheme == "basic") {
        return "Basic " +
            java.util.Base64.getEncoder().encodeToString("$user:$password".toByteArray())
    }
    if (scheme != "digest") return null
    val params = digestParams(challenge.trim().substringAfter(' '))
    val realm = params["realm"] ?: return null
    val nonce = params["nonce"] ?: return null
    val algorithm = params["algorithm"] ?: "MD5"
    if (!algorithm.equals("MD5", ignoreCase = true)) return null
    val qop = params["qop"]?.split(',')?.map { it.trim() }?.firstOrNull { it == "auth" }
    val ha1 = md5("$user:$realm:$password")
    val ha2 = md5("$method:$uri")
    val nc = "00000001"
    val response = if (qop != null) {
        md5("$ha1:$nonce:$nc:$cnonce:$qop:$ha2")
    } else {
        md5("$ha1:$nonce:$ha2")
    }
    return buildString {
        append(
            "Digest username=\"$user\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", response=\"$response\"",
        )
        // Only when asked for: some RTSP servers (Reolink) refuse an answer with fields they didn't ask for.
        if ("algorithm" in params) append(", algorithm=${params["algorithm"]}")
        if (qop != null) append(", qop=$qop, nc=$nc, cnonce=\"$cnonce\"")
        params["opaque"]?.let { append(", opaque=\"$it\"") }
    }
}

/** `realm="a, b", qop="auth", nonce=x` -> map; quoted values may hold commas. */
internal fun digestParams(text: String): Map<String, String> =
    Regex("""(\w+)\s*=\s*(?:"([^"]*)"|([^,\s]*))""").findAll(text)
        .associate { m -> m.groupValues[1].lowercase() to (m.groups[2]?.value ?: m.groupValues[3]) }

private fun md5(text: String): String =
    MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") {
        "%02x".format(it)
    }

private fun newCnonce(): String = ByteArray(8).also {
    SecureRandom().nextBytes(it)
}.joinToString("") { "%02x".format(it) }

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
        var connection = open(clean)
        if (connection.responseCode == HttpURLConnection.HTTP_UNAUTHORIZED) {
            val challenge = connection.getHeaderField("WWW-Authenticate").orEmpty()
            connection.disconnect()
            val header = authorization(challenge, user, password, clean.file) ?: run {
                Log.w(TAG, "Snapshot: unsupported authentication")
                return@withContext null
            }
            connection = open(clean).apply { setRequestProperty("Authorization", header) }
        }
        connection.useResponse()
    } catch (e: Exception) {
        Log.w(TAG, "Snapshot failed: ${e.javaClass.simpleName}")
        null
    }
}

private fun open(url: URL) = (url.openConnection() as HttpURLConnection).apply {
    connectTimeout = 4_000
    readTimeout = 6_000
    instanceFollowRedirects = true
}

private fun HttpURLConnection.useResponse(): ByteArray? = try {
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
} finally {
    disconnect()
}

private const val MAX_BYTES = 3 * 1024 * 1024
private const val TAG = "DoorBellus"
