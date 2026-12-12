package io.github.isatten.doorbellus.net

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/*
 * Answers to the authentication challenges of door stations and cameras, shared by HTTP (the
 * caller's photo) and RTSP (the camera check).
 */

/**
 * The `Authorization` header answering a `WWW-Authenticate` [challenge] (Basic, or Digest
 * with MD5 as door stations use) for a [method] request of [uri] (HTTP: path and query; RTSP:
 * the whole address). Null when the challenge is neither, or a Digest one without a realm or
 * nonce, or with another algorithm than MD5.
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
        return "Basic " + Base64.getEncoder().encodeToString("$user:$password".toByteArray())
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
