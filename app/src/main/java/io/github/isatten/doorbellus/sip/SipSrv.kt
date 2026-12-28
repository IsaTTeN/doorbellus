package io.github.isatten.doorbellus.sip

import android.annotation.SuppressLint
import android.net.DnsResolver
import android.os.Build
import android.os.CancellationSignal
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.log.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/*
 * Where a SIP domain really takes its requests. Public SIP providers publish it in DNS SRV
 * (`_sip._udp.example.com` -> `proxy.example.net:5060`) and answer nothing on the domain's
 * own address. PJSIP only looks SRV up with a DNS resolver of its own, which would not
 * follow Android's network changes, VPN or private DNS, so the app asks Android.
 */

/** One SRV record: [target]:[port], tried by lowest [priority] first, then highest [weight]. */
internal data class SrvRecord(val priority: Int, val weight: Int, val port: Int, val target: String)

/** The record to use from [records]: lowest priority, then highest weight. Null when none. */
internal fun bestSrv(records: List<SrvRecord>): SrvRecord? =
    records.filter { it.target.isNotEmpty() && it.port > 0 }
        .sortedWith(compareBy<SrvRecord> { it.priority }.thenByDescending { it.weight })
        .firstOrNull()

/** True when [host] is an IP address (IPv4, or IPv6 in brackets), which has no SRV. */
internal fun isIpAddress(host: String): Boolean =
    host.startsWith("[") || host.matches(Regex("""\d{1,3}(\.\d{1,3}){3}"""))

/**
 * The SRV records in a DNS answer [message], as Android's DnsResolver returns it. Records
 * of other types are skipped; a malformed message gives what was read before the fault.
 */
internal fun parseSrvAnswer(message: ByteArray): List<SrvRecord> {
    val reader = DnsReader(message)
    val records = mutableListOf<SrvRecord>()
    runCatching {
        reader.position = DNS_HEADER_BYTES
        val questions = reader.u16At(DNS_QDCOUNT_OFFSET)
        val answers = reader.u16At(DNS_ANCOUNT_OFFSET)
        repeat(questions) {
            reader.skipName()
            reader.position += DNS_QUESTION_TAIL_BYTES
        }
        repeat(answers) {
            reader.skipName()
            val type = reader.u16()
            reader.position += DNS_CLASS_TTL_BYTES
            val length = reader.u16()
            val end = reader.position + length
            if (type == DNS_TYPE_SRV) {
                val priority = reader.u16()
                val weight = reader.u16()
                val port = reader.u16()
                val target = reader.name().trimEnd('.')
                records += SrvRecord(priority, weight, port, target)
            }
            reader.position = end
        }
    }
    return records
}

/**
 * Looks up where [domain] takes SIP over UDP. Blocks for up to [SRV_TIMEOUT_MS]: call it off
 * the main thread. Null when there is no SRV record, on a DNS error, or before Android 10
 * (DnsResolver).
 */
// rawQuery takes any DNS record type; its annotation only lists A, AAAA and HTTPS.
@SuppressLint("WrongConstant")
internal fun lookUpSipSrv(domain: String): SrvRecord? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    val name = "_sip._udp.$domain"
    val answer = AtomicReference<ByteArray?>()
    val done = CountDownLatch(1)
    val cancel = CancellationSignal()
    DnsResolver.getInstance().rawQuery(
        null, // the app's default network, as Android routes it (VPN included)
        name,
        DnsResolver.CLASS_IN,
        DNS_TYPE_SRV,
        DnsResolver.FLAG_EMPTY,
        Runnable::run,
        cancel,
        object : DnsResolver.Callback<ByteArray> {
            override fun onAnswer(message: ByteArray, rcode: Int) {
                if (rcode == DNS_RCODE_OK) answer.set(message)
                done.countDown()
            }

            override fun onError(e: DnsResolver.DnsException) {
                Log.w(TAG, "SIP SRV lookup failed", e)
                done.countDown()
            }
        },
    )
    if (!done.await(SRV_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
        cancel.cancel()
        Log.w(TAG, "SIP SRV lookup timed out")
        return null
    }
    return answer.get()?.let { bestSrv(parseSrvAnswer(it)) }
}

/** Reads a DNS message: big-endian numbers and names with compression pointers. */
private class DnsReader(private val bytes: ByteArray) {
    var position = 0

    fun u16At(offset: Int): Int = ((bytes[offset].toInt() and BYTE_MASK) shl Byte.SIZE_BITS) or
        (bytes[offset + 1].toInt() and BYTE_MASK)

    fun u16(): Int = u16At(position).also { position += 2 }

    /** Moves past a name at [position], compressed or not. */
    fun skipName() {
        while (true) {
            val length = bytes[position].toInt() and BYTE_MASK
            when {
                length == 0 -> {
                    position += 1
                    return
                }
                length and DNS_POINTER_FLAGS == DNS_POINTER_FLAGS -> {
                    position += 2
                    return
                }
                else -> position += 1 + length
            }
        }
    }

    /** Reads a name at [position], following compression pointers, and moves past it. */
    fun name(): String {
        val labels = mutableListOf<String>()
        var at = position
        var jumped = false
        var jumps = 0
        while (true) {
            val length = bytes[at].toInt() and BYTE_MASK
            when {
                length == 0 -> {
                    if (!jumped) position = at + 1
                    return labels.joinToString(".")
                }
                length and DNS_POINTER_FLAGS == DNS_POINTER_FLAGS -> {
                    check(++jumps <= DNS_MAX_POINTER_JUMPS) { "DNS name pointer loop" }
                    if (!jumped) position = at + 2
                    jumped = true
                    at = u16At(at) and DNS_POINTER_OFFSET_MASK
                }
                else -> {
                    labels += String(bytes, at + 1, length, Charsets.US_ASCII)
                    at += 1 + length
                }
            }
        }
    }
}

private const val SRV_TIMEOUT_MS = 3_000L
private const val DNS_TYPE_SRV = 33
private const val DNS_RCODE_OK = 0
private const val DNS_HEADER_BYTES = 12
private const val DNS_QDCOUNT_OFFSET = 4
private const val DNS_ANCOUNT_OFFSET = 6
private const val DNS_QUESTION_TAIL_BYTES = 4 // type and class
private const val DNS_CLASS_TTL_BYTES = 6 // class and TTL
private const val DNS_POINTER_FLAGS = 0xC0
private const val DNS_POINTER_OFFSET_MASK = 0x3FFF
private const val DNS_MAX_POINTER_JUMPS = 16
private const val BYTE_MASK = 0xFF
