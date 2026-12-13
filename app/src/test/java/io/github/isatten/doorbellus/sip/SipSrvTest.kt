package io.github.isatten.doorbellus.sip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class SipSrvTest {
    private val question = "_sip._udp.example.com"

    @Test fun `reads every SRV record of an answer`() = assertEquals(
        listOf(
            SrvRecord(10, 60, 5060, "proxy-a.example.net"),
            SrvRecord(20, 0, 5080, "proxy-b.example.net"),
        ),
        parseSrvAnswer(
            dnsAnswer(
                srv(10, 60, 5060, "proxy-a.example.net"),
                srv(20, 0, 5080, "proxy-b.example.net"),
            ),
        ),
    )

    @Test fun `follows compressed names in answers and targets`() = assertEquals(
        listOf(SrvRecord(0, 5, 5060, "sip.example.com")),
        parseSrvAnswer(compressedAnswer()),
    )

    @Test fun `skips records that are not SRV`() = assertEquals(
        listOf(SrvRecord(1, 1, 5060, "proxy.example.net")),
        parseSrvAnswer(dnsAnswer(cname("alias.example.net"), srv(1, 1, 5060, "proxy.example.net"))),
    )

    @Test fun `an answer with no records gives none`() =
        assertEquals(emptyList<SrvRecord>(), parseSrvAnswer(dnsAnswer()))

    @Test fun `a cut message gives what was read before the cut`() {
        val full = dnsAnswer(srv(1, 1, 5060, "a.example.net"), srv(2, 1, 5060, "b.example.net"))
        assertEquals(
            listOf(SrvRecord(1, 1, 5060, "a.example.net")),
            parseSrvAnswer(full.copyOf(full.size - 5)),
        )
    }

    @Test fun `garbage gives no records`() =
        assertEquals(emptyList<SrvRecord>(), parseSrvAnswer(byteArrayOf(1, 2, 3)))

    @Test fun `best record has the lowest priority, then the highest weight`() = assertEquals(
        SrvRecord(10, 90, 5060, "b"),
        bestSrv(
            listOf(
                SrvRecord(20, 100, 5060, "c"),
                SrvRecord(10, 10, 5060, "a"),
                SrvRecord(10, 90, 5060, "b"),
            ),
        ),
    )

    @Test fun `a record with no target means no service`() =
        assertNull(bestSrv(listOf(SrvRecord(0, 0, 0, ""))))

    @Test fun `IP addresses have no SRV`() {
        assertTrue(isIpAddress("192.0.2.10"))
        assertTrue(isIpAddress("[2001:db8::1]"))
        assertFalse(isIpAddress("sip.example.com"))
        assertFalse(isIpAddress("pbx"))
    }

    // ---- building DNS messages -----------------------------------------------

    /** A record of an answer, written after the answer's own (uncompressed) name. */
    private class Record(val type: Int, val data: ByteArray)

    private fun srv(priority: Int, weight: Int, port: Int, target: String) = Record(
        33,
        ByteArrayOutputStream().apply {
            u16(priority)
            u16(weight)
            u16(port)
            write(name(target))
        }.toByteArray(),
    )

    private fun cname(target: String) = Record(5, name(target))

    private fun dnsAnswer(vararg records: Record): ByteArray = ByteArrayOutputStream().apply {
        header(answers = records.size)
        write(name(question))
        u16(33)
        u16(1)
        for (record in records) {
            write(name(question))
            u16(record.type)
            u16(1)
            write(byteArrayOf(0, 0, 0, 60)) // TTL
            u16(record.data.size)
            write(record.data)
        }
    }.toByteArray()

    /** One SRV answer whose owner points at the question, and whose target reuses its domain. */
    private fun compressedAnswer(): ByteArray = ByteArrayOutputStream().apply {
        header(answers = 1)
        write(name(question)) // at offset 12; "example.com" starts at 12 + 5 + 5 = 22
        u16(33)
        u16(1)
        write(byteArrayOf(0xC0.toByte(), 12)) // owner: pointer to the question
        u16(33)
        u16(1)
        write(byteArrayOf(0, 0, 0, 60))
        val target = byteArrayOf(3) + "sip".toByteArray() + byteArrayOf(0xC0.toByte(), 22)
        u16(6 + target.size)
        u16(0)
        u16(5)
        u16(5060)
        write(target)
    }.toByteArray()

    private fun ByteArrayOutputStream.header(answers: Int) {
        u16(0x1234) // id
        u16(0x8180) // a response, no error
        u16(1) // questions
        u16(answers)
        u16(0)
        u16(0)
    }

    private fun ByteArrayOutputStream.u16(value: Int) {
        write(value shr 8 and 0xFF)
        write(value and 0xFF)
    }

    private fun name(text: String): ByteArray = ByteArrayOutputStream().apply {
        for (label in text.split('.')) {
            write(label.length)
            write(label.toByteArray())
        }
        write(0)
    }.toByteArray()
}
