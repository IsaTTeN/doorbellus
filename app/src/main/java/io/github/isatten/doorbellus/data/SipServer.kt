package io.github.isatten.doorbellus.data

/**
 * Parses the SIP server field: `host`, `host:port`, `[IPv6]`, `[IPv6]:port` or a bare
 * IPv6 address (no port). Spaces around the parts are ignored; the port is null when
 * none is given (or it is empty). Returns null for an empty host, spaces inside the host, a port that is not a
 * number in 1..65535, or a malformed bracket. IPv6 hosts keep their brackets, as SIP
 * URIs need them (`sip:7003@[2001:db8::1]`).
 */
internal fun parseSipServer(input: String): Pair<String, Int?>? {
    val text = input.trim()
    if (text.isEmpty()) return null
    val host: String
    val portText: String?
    when {
        text.startsWith("[") -> {
            val end = text.indexOf(']')
            if (end < 0) return null
            host = "[" + text.substring(1, end).trim() + "]"
            if (host == "[]") return null
            val rest = text.substring(end + 1).trim()
            portText = when {
                rest.isEmpty() -> null
                rest.startsWith(":") -> rest.substring(1)
                else -> return null
            }
        }
        text.count { it == ':' } > 1 -> { // bare IPv6, no port possible
            host = "[$text]"
            portText = null
        }
        else -> {
            val colon = text.indexOf(':')
            host = (if (colon < 0) text else text.substring(0, colon)).trim()
            portText = if (colon < 0) null else text.substring(colon + 1)
        }
    }
    if (host.isEmpty() || host.any { it.isWhitespace() }) return null
    val trimmedPort = portText?.trim()
    val port = if (trimmedPort.isNullOrEmpty()) {
        null
    } else {
        trimmedPort.toIntOrNull()?.takeIf {
            it in
                1..65535
        }
            ?: return null
    }
    return host to port
}
