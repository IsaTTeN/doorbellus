package io.github.isatten.doorbellus.log

import io.github.isatten.doorbellus.sip.CallState

/**
 * The default network as the app sees it. No SSID or BSSID: Android only gives them
 * with the location permission, which the app doesn't ask for.
 */
data class NetworkSnapshot(
    /** Transports of the default network, such as "wifi", "cellular" or "vpn,wifi"; "none" when offline. */
    val transports: String,
    val vpn: Boolean = false,
    /** Android checked that this network reaches the internet. */
    val validated: Boolean = false,
    /** Local addresses of the default network (also the VPN's). */
    val addresses: List<String> = emptyList(),
    val wifiRssi: Int? = null,
    val wifiMhz: Int? = null,
    val wifiLinkMbps: Int? = null,
) {
    /** One-line summary for the log, e.g. "vpn,wifi validated 10.8.0.2 wifi -61 dBm 5 GHz (5180 MHz) 864 Mbps". */
    fun describe(): String = buildString {
        append(transports)
        if (validated) append(" validated")
        if (addresses.isNotEmpty()) append(' ').append(addresses.joinToString(","))
        if (wifiRssi != null) append(" wifi ").append(wifiRssi).append(" dBm")
        if (wifiMhz != null) {
            append(' ').append(bandName(wifiMhz)).append(" (").append(wifiMhz).append(" MHz)")
        }
        if (wifiLinkMbps != null) append(' ').append(wifiLinkMbps).append(" Mbps")
    }

    /** True when the change is worth a log line: anything but small Wi-Fi signal swings. */
    fun differsNotably(other: NetworkSnapshot?, rssiStepDb: Int = 6): Boolean {
        if (other == null) return true
        if (copy(wifiRssi = null, wifiLinkMbps = null) !=
            other.copy(wifiRssi = null, wifiLinkMbps = null)
        ) {
            return true
        }
        val a = wifiRssi
        val b = other.wifiRssi
        return (a == null) != (b == null) ||
            (a != null && b != null && kotlin.math.abs(a - b) >= rssiStepDb)
    }
}

internal fun bandName(mhz: Int): String = when (mhz) {
    in 2400..2500 -> "2.4 GHz"
    in 4900..5900 -> "5 GHz"
    in 5925..7125 -> "6 GHz"
    else -> "? GHz"
}

/** Power and app state that decide whether Android lets the app run and use the network. */
data class DeviceSnapshot(
    val batteryPercent: Int?,
    val charging: Boolean,
    val screenOn: Boolean,
    val dozing: Boolean,
    val powerSave: Boolean,
    val batteryOptimizationExempt: Boolean,
    val standbyBucket: String,
) {
    fun describe(): String =
        "battery ${batteryPercent ?: "?"}%${if (charging) " charging" else ""}, " +
            "screen ${if (screenOn) "on" else "off"}, " +
            "doze ${if (dozing) "on" else "off"}, " +
            "power save ${if (powerSave) "on" else "off"}, " +
            "battery optimization ${if (batteryOptimizationExempt) "exempt" else "applied"}, " +
            "standby bucket $standbyBucket"
}

/**
 * Whether to upload now, checked every 30 s while the phone is awake. Often while
 * someone is looking ([active]: screen on or a call going on), rarely otherwise, and
 * whenever a whole batch is waiting, unless the server just failed (then the normal
 * pace applies, so an unreachable server doesn't keep the radio busy).
 */
internal fun uploadDue(
    msSinceLastUpload: Long,
    active: Boolean,
    fullBatchWaiting: Boolean,
    lastFailed: Boolean,
): Boolean = (fullBatchWaiting && !lastFailed) ||
    msSinceLastUpload >= if (active) ACTIVE_UPLOAD_MS else IDLE_UPLOAD_MS

internal const val ACTIVE_UPLOAD_MS = 30_000L
internal const val IDLE_UPLOAD_MS = 15 * 60_000L

enum class UploadOutcome { SENT, DROP, RETRY }

/**
 * What to do with a batch after the server's answer. Only "this batch is bad"
 * (400 bad request, 413 too large) drops it; anything else (auth, not found, rate
 * limit, server errors, redirects) keeps it to retry later.
 */
internal fun uploadOutcome(httpStatus: Int): UploadOutcome = when (httpStatus) {
    in 200..299 -> UploadOutcome.SENT
    400, 413 -> UploadOutcome.DROP
    else -> UploadOutcome.RETRY
}

/** Names of UsageStatsManager.STANDBY_BUCKET_* values. */
internal fun standbyBucketName(bucket: Int): String = when (bucket) {
    5 -> "exempted"
    10 -> "active"
    20 -> "working_set"
    30 -> "frequent"
    40 -> "rare"
    45 -> "restricted"
    50 -> "never"
    else -> bucket.toString()
}

/**
 * Tag that ties every log line of one doorbell call together ("call" field), so a call
 * can be followed from the first ring to the hang-up. A new tag when a call starts
 * ringing, or we call a doorbell; kept while it rings, goes on and is shown as ended;
 * cleared when idle.
 */
internal fun nextCallTag(
    previousTag: String?,
    previousState: CallState,
    state: CallState,
    nowMs: Long,
): String? = when (state) {
    CallState.Idle -> null
    is CallState.Incoming ->
        if (previousTag == null || previousState !is CallState.Incoming) {
            callTag(nowMs)
        } else {
            previousTag
        }
    // Our call to the doorbell starts its own, as a ringing one does.
    is CallState.Outgoing ->
        if (previousTag == null || previousState !is CallState.Outgoing) {
            callTag(nowMs)
        } else {
            previousTag
        }
    else -> previousTag
}

/** "call-20261208T125501123": the UTC time the call started ringing, to the millisecond. */
internal fun callTag(nowMs: Long): String = "call-" + isoTime(nowMs).replace(Regex("[-:.Z]"), "")
