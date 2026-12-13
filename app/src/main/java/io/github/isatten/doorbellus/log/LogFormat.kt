package io.github.isatten.doorbellus.log

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One log entry of this app's process, as logcat shows it. [message] may span lines. */
data class LogRecord(
    val timeMs: Long,
    val pid: Int,
    val tid: Int,
    val level: Char,
    val tag: String,
    val message: String,
    /** Microseconds within [timeMs] (logcat `-v usec`): tells apart entries of the same millisecond. */
    val micros: Int = 0,
)

private val LOGCAT_LINE =
    Regex("""^\s*(\d+)\.(\d{1,9})\s+(\d+)\s+(\d+)\s+([VDIWEFA])\s+(.*?)\s*: ?(.*)$""")

/**
 * Parses one line of `logcat -v epoch -v usec`:
 * `1796734556.123456  1234  1240 I DoorBellus: Registered for 300 s` (also with
 * milliseconds only).
 * Returns null for anything else (such as `--------- beginning of main`).
 */
internal fun parseLogcatLine(line: String): LogRecord? {
    val m = LOGCAT_LINE.matchEntire(line) ?: return null
    val (epochSec, frac, pid, tid, level, tag, message) = m.destructured
    val fracUs = frac.padEnd(6, '0').take(6).toLong()
    return LogRecord(
        epochSec.toLong() * 1000 + fracUs / 1000,
        pid.toInt(),
        tid.toInt(),
        level[0],
        tag,
        message,
        (
            fracUs %
                1000
            ).toInt(),
    )
}

/**
 * Joins the lines of a multi-line entry back into one record. Logcat prints a message
 * with line breaks (a whole SIP message from PJSIP, a stack trace) as one line per
 * line, each with the same header; we want it as one record on the server.
 */
internal class LineMerger {
    private var pending: LogRecord? = null

    /** Adds a parsed line; returns the record it completes, if any. */
    fun add(line: LogRecord): LogRecord? {
        val p = pending
        if (p != null && p.timeMs == line.timeMs && p.micros == line.micros && p.tid == line.tid &&
            p.level == line.level &&
            p.tag == line.tag
        ) {
            pending = p.copy(message = p.message + "\n" + line.message)
            return null
        }
        pending = line
        return p
    }

    /** The record still waiting for more lines, if any (call when the input goes quiet). */
    fun flush(): LogRecord? = pending.also { pending = null }
}

/**
 * Removes secrets from a log message before it is stored or sent: SIP authorization
 * headers, credentials in URLs (also `sip:user:pass@`), SDP ICE passwords and SRTP
 * keys, password parameters, DTMF digits and DTMF bodies (the door code) and any of
 * the user's own [secrets] (passwords, door code) wherever they show up.
 * tools/asterisk-logs has the same rules for the PBX side: keep them in step.
 */
class Redactor(secrets: Collection<String> = emptyList()) {
    // Short values would blank out ordinary numbers; the rules below cover those.
    private val secrets = secrets.filter { it.length >= MIN_SECRET_LENGTH }
        .distinct().sortedByDescending { it.length }

    fun redact(text: String): String {
        var out = text
        for (s in secrets) out = out.replace(s, REDACTED)
        for ((pattern, replacement) in RULES) out = pattern.replace(out, replacement)
        return out
    }

    companion object {
        const val REDACTED = "<redacted>"
        private const val MIN_SECRET_LENGTH = 4
        private val RULES = listOf(
            // SIP: "Authorization: Digest username=..., response=..." (and Proxy-),
            // with any folded continuation lines.
            Regex("""(?im)^([ \t]*(?:Proxy-)?Authorization[ \t]*:)[^\n]*(?:\n[ \t][^\n]*)*""") to
                "$1 $REDACTED",
            // rtsp://user:pass@host, http://user:pass@host
            Regex("""(?i)\b([a-z][a-z0-9+.-]*://)[^/@\s:]+:[^/@\s]*@""") to "$1$REDACTED@",
            // sip:user:pass@host
            Regex("""(?i)\b(sips?:)[^@\s:;>]+:[^@\s;>]*@""") to "$1$REDACTED@",
            // SDP: ICE password and SRTP keys
            Regex("""(?im)^(a=ice-pwd:).*$""") to "$1$REDACTED",
            Regex("""(?i)(inline:)[^\s|]+""") to "$1$REDACTED",
            // SIP INFO with a DTMF body (application/dtmf, application/dtmf-relay): drop the body
            Regex("""(?is)(Content-Type:[ \t]*application/dtmf[^\n]*\n.*?\n\r?\n).*""") to
                "$1$REDACTED",
            // password=..., pwd=... in query strings and key=value logs
            Regex("""(?i)\b(pass(?:word)?|passwd|pwd)=[^&\s;,]+""") to "$1=$REDACTED",
            // "Call 0 dialing DTMF 1,2,3", "DTMF end passthrough '5'"
            // (the digits are a word of their own a little after "DTMF")
            Regex("""((?i:dtmf)\D{0,40}?[\s'"])[0-9*#A-Da-d][0-9*#A-Da-d,]*(?=['"]|\s|$)""") to
                "$1$REDACTED",
            // "digits=1234", "digit: 5"
            Regex("""(?i)\b(digits?[ \t]*[=:][ \t]*)[0-9*#A-D,]+""") to "$1$REDACTED",
            // SIP INFO DTMF body: "Signal=5"
            Regex("""(?im)^(\s*Signal\s*=).*$""") to "$1$REDACTED",
        )
    }
}

/** What is known about the phone when a record is written, sent as fields with it. */
data class LogContext(
    val app: String,
    val device: String,
    val version: String,
    val call: String? = null,
    val network: NetworkSnapshot? = null,
)

private val ISO_MS: DateTimeFormatter = DateTimeFormatter.ofPattern(
    "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
).withZone(ZoneOffset.UTC)

internal fun isoTime(ms: Long): String = ISO_MS.format(Instant.ofEpochMilli(ms))

/** One JSON line for VictoriaLogs' `/insert/jsonline`: `_time`, `_msg` and plain fields. */
internal fun toJsonLine(r: LogRecord, context: LogContext): String {
    val fields = linkedMapOf<String, Any?>(
        "_time" to isoTime(r.timeMs).dropLast(1) + "%03dZ".format(Locale.ROOT, r.micros),
        "_msg" to r.message,
        "level" to levelName(r.level),
        "tag" to r.tag,
        "pid" to r.pid,
        "tid" to r.tid,
        "app" to context.app,
        "device" to context.device,
        "version" to context.version,
        "call" to context.call,
        "sip_call_id" to sipCallId(r.message),
    )
    context.network?.let { n ->
        fields["net"] = n.transports
        fields["vpn"] = n.vpn
        fields["validated"] = n.validated
        fields["wifi_rssi"] = n.wifiRssi
        fields["wifi_mhz"] = n.wifiMhz
        fields["wifi_mbps"] = n.wifiLinkMbps
    }
    return fields.entries.filter { it.value != null }.joinToString(",", "{", "}") { (k, v) ->
        jsonString(k) + ":" + when (v) {
            is Number, is Boolean -> v.toString()
            else -> jsonString(v.toString())
        }
    }
}

private val CALL_ID_HEADER = Regex("""(?im)^\s*(?:Call-ID|i)\s*:\s*(\S+)""")

/**
 * The SIP Call-ID of a SIP message in the log, if the record is one. Asterisk's log
 * shows the same Call-ID, so both sides of a call can be searched together.
 */
internal fun sipCallId(message: String): String? = CALL_ID_HEADER.find(message)?.groupValues?.get(1)

private fun levelName(c: Char) = when (c) {
    'V' -> "verbose"
    'D' -> "debug"
    'I' -> "info"
    'W' -> "warn"
    'E' -> "error"
    'F', 'A' -> "fatal"
    else -> c.toString()
}

internal fun jsonString(s: String): String = buildString(s.length + 2) {
    append('"')
    for (ch in s) {
        when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch < ' ') append("\\u%04x".format(ch.code)) else append(ch)
        }
    }
    append('"')
}

/**
 * Turns what the user typed in Settings into the ingestion URL. Accepts `host`,
 * `host:port`, a full `http(s)://` URL, and even the web UI address pasted from the
 * browser (`http://host:9428/select/vmui/`). No scheme means http; no port means 9428.
 * Returns null when there is no usable host.
 */
internal fun ingestUrl(input: String): String? {
    var text = input.trim().trimEnd('/')
    if (text.isEmpty()) return null
    val scheme = Regex(
        """^(https?)://""",
        RegexOption.IGNORE_CASE,
    ).find(text)?.groupValues?.get(1)?.lowercase()
    if (scheme != null) text = text.substring(scheme.length + 3)
    val slash = text.indexOf('/')
    var path = if (slash < 0) "" else text.substring(slash)
    var authority = if (slash < 0) text else text.substring(0, slash)
    for (marker in listOf("/select/", "/insert/")) {
        val i = path.indexOf(marker)
        if (i >= 0) path = path.substring(0, i)
    }
    path = path.trimEnd('/')
    if (authority.isEmpty() || authority.any { it.isWhitespace() } || '@' in authority) return null
    val portStart = if (authority.startsWith("[")) {
        authority.indexOf("]:").let {
            if (it < 0) {
                -1
            } else {
                it + 1
            }
        }
    } else {
        authority.indexOf(':')
    }
    if (portStart >= 0) {
        val host = authority.substring(0, portStart)
        val port = authority.substring(portStart + 1).toIntOrNull()
        if (host.isEmpty() || port == null || port !in 1..65535) return null
    } else if (scheme == null) {
        authority += ":9428"
    }
    return "${scheme ?: "http"}://$authority$path/insert/jsonline?_stream_fields=app,device"
}
