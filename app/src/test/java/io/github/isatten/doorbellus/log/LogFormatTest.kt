package io.github.isatten.doorbellus.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogcatLineTest {
    @Test fun `parses a logcat epoch line`() {
        val r = parseLogcatLine("1796734556.123  1234  1240 I DoorBellus: Registered for 300 s")!!
        assertEquals(
            LogRecord(1796734556123, 1234, 1240, 'I', "DoorBellus", "Registered for 300 s"),
            r,
        )
    }

    @Test fun `parses microseconds`() {
        val r = parseLogcatLine("1796734556.123456  1234  1240 I DoorBellus: x")!!
        assertEquals(1796734556123, r.timeMs)
        assertEquals(456, r.micros)
    }

    @Test fun `keeps colons inside the message and trims the padded tag`() {
        val r = parseLogcatLine(
            "1796734556.5 10 11 D PJSIP   : 12:00:01.000 pjsua_call.c  Call 0: state=CONFIRMED",
        )!!
        assertEquals("PJSIP", r.tag)
        assertEquals(1796734556500, r.timeMs)
        assertEquals("12:00:01.000 pjsua_call.c  Call 0: state=CONFIRMED", r.message)
    }

    @Test fun `an empty message is still a line`() =
        assertEquals("", parseLogcatLine("1796734556.000  1  2 D PJSIP: ")!!.message)

    @Test fun `ignores logcat banners`() = assertNull(
        parseLogcatLine("--------- beginning of main"),
    )
}

class LineMergerTest {
    private fun rec(ms: Long, message: String, tid: Int = 2, tag: String = "PJSIP") =
        LogRecord(ms, 1, tid, 'D', tag, message)

    @Test fun `joins the lines of one multi-line entry`() {
        val m = LineMerger()
        assertNull(m.add(rec(1000, "INVITE sip:8001@pbx SIP/2.0")))
        assertNull(m.add(rec(1000, "Via: SIP/2.0/UDP x")))
        val done = m.add(rec(1001, "next"))!!
        assertEquals("INVITE sip:8001@pbx SIP/2.0\nVia: SIP/2.0/UDP x", done.message)
        assertEquals("next", m.flush()!!.message)
        assertNull(m.flush())
    }

    @Test fun `does not join two entries of the same millisecond`() {
        val m = LineMerger()
        m.add(LogRecord(1000, 1, 2, 'I', "DoorBellus", "Filler video", micros = 100))
        assertEquals(
            "Filler video",
            m.add(
                LogRecord(1000, 1, 2, 'I', "DoorBellus", "PJSIP started", micros = 350),
            )!!.message,
        )
    }

    @Test fun `does not join lines of another thread or tag at the same time`() {
        val m = LineMerger()
        m.add(rec(1000, "a"))
        assertEquals("a", m.add(rec(1000, "b", tid = 3))!!.message)
        assertEquals("b", m.add(rec(1000, "c", tag = "DoorBellus"))!!.message)
    }
}

class RedactorTest {
    private val r = Redactor()

    @Test fun `blanks SIP authorization headers`() {
        val sip =
            "REGISTER sip:pbx SIP/2.0\n" +
                "Authorization: Digest username=\"8001\", response=\"abc\"\n" +
                "Proxy-Authorization: Digest x\nCall-ID: 42"
        assertEquals(
            "REGISTER sip:pbx SIP/2.0\nAuthorization: <redacted>\nProxy-Authorization: <redacted>\nCall-ID: 42",
            r.redact(sip),
        )
    }

    @Test fun `keeps the challenge, which has no secret`() {
        val s = "WWW-Authenticate: Digest realm=\"asterisk\",nonce=\"1\""
        assertEquals(s, r.redact(s))
    }

    @Test fun `blanks credentials in URLs`() = assertEquals(
        "Opening rtsp://<redacted>@10.0.0.5:554/cam/realmonitor?channel=1",
        r.redact("Opening rtsp://viewer:p%40ss:w0rd@10.0.0.5:554/cam/realmonitor?channel=1"),
    )

    @Test fun `blanks password parameters`() = assertEquals(
        "GET /x?user=a&password=<redacted>&b=1",
        r.redact("GET /x?user=a&password=s3cret&b=1"),
    )

    @Test fun `blanks DTMF digits`() {
        assertEquals("Call 0 dialing DTMF <redacted>", r.redact("Call 0 dialing DTMF 1,2,3#"))
        assertEquals(
            "DTMF end passthrough '<redacted>' on PJSIP/8001-0000001b",
            r.redact("DTMF end passthrough '5' on PJSIP/8001-0000001b"),
        )
        assertEquals("Signal=<redacted>\nDuration=160", r.redact("Signal=5\nDuration=160"))
    }

    @Test fun `does not blank words after DTMF`() {
        val s = "DTMF Begin event on RTP, telephone-event/8000"
        assertEquals(s, r.redact(s))
    }

    @Test fun `blanks folded authorization headers`() = assertEquals(
        "Authorization: <redacted>\nCSeq: 2",
        r.redact("Authorization: Digest username=\"8001\",\n response=\"abc\"\nCSeq: 2"),
    )

    @Test fun `blanks SIP URI passwords but keeps plain SIP URIs`() {
        assertEquals(
            "Contact: <sip:<redacted>@10.0.0.1>",
            r.redact("Contact: <sip:8001:pw@10.0.0.1>"),
        )
        val plain = "Contact: <sip:8001@10.0.0.1:5060;ob>"
        assertEquals(plain, r.redact(plain))
    }

    @Test fun `blanks SDP keys`() {
        assertEquals(
            "a=ice-pwd:<redacted>\na=ice-ufrag:x",
            r.redact("a=ice-pwd:asd88fgpdd777uzjYhagZg\na=ice-ufrag:x"),
        )
        assertEquals(
            "a=crypto:1 AES_CM_128_HMAC_SHA1_80 inline:<redacted>|2^20|1:32",
            r.redact(
                "a=crypto:1 AES_CM_128_HMAC_SHA1_80 inline:PS1uQCVeeCFCanVmcjkpPywjNWhcYD0mXXtxaVBR|2^20|1:32",
            ),
        )
    }

    @Test fun `blanks DTMF bodies of SIP INFO`() {
        val info = "INFO sip:8000@pbx SIP/2.0\r\nContent-Type: application/dtmf-relay\r\n" +
            "Content-Length: 24\r\n\r\nSignal=5\r\nDuration=160"
        val out = r.redact(info)
        assertTrue(out.endsWith("\r\n\r\n<redacted>"))
        assertFalse(out.contains("Signal=5"))
    }

    @Test fun `blanks lowercase and labelled DTMF digits`() {
        assertEquals("DTMF begin '<redacted>'", r.redact("DTMF begin 'a'"))
        assertEquals("sending digits=<redacted>", r.redact("sending digits=1234#"))
    }

    @Test fun `blanks the user's own secrets anywhere`() {
        val withSecrets = Redactor(listOf("hunter22", "1234", "12"))
        assertEquals(
            "pw <redacted> code <redacted> 12",
            withSecrets.redact("pw hunter22 code 1234 12"),
        )
    }
}

class JsonLineTest {
    private val context = LogContext(
        app = "io.github.isatten.doorbellus.debug",
        device = "Google Pixel",
        version = "0.1.0-debug",
    )

    @Test fun `encodes a record with its context`() {
        val r = LogRecord(1796734556123, 10, 11, 'W', "DoorBellus", "line \"1\"\nline\t2")
        val net = NetworkSnapshot(
            "vpn,wifi",
            vpn = true,
            validated = true,
            wifiRssi = -61,
            wifiMhz = 5180,
            wifiLinkMbps = 864,
        )
        assertEquals(
            """{"_time":"2026-12-08T12:55:56.123000Z",""" +
                """"_msg":"line \"1\"\nline\t2","level":"warn","tag":"DoorBellus",""" +
                """"pid":10,"tid":11,"app":"io.github.isatten.doorbellus.debug",""" +
                """"device":"Google Pixel","version":"0.1.0-debug","call":"call-1",""" +
                """"net":"vpn,wifi","vpn":true,"validated":true,""" +
                """"wifi_rssi":-61,"wifi_mhz":5180,"wifi_mbps":864}""",
            toJsonLine(r, context.copy(call = "call-1", network = net)),
        )
    }

    @Test fun `leaves out unknown fields`() {
        val line = toJsonLine(LogRecord(0, 1, 1, 'I', "t", "m"), context)
        assertFalse(line.contains("call"))
        assertFalse(line.contains("net"))
    }

    @Test fun `adds the SIP Call-ID of SIP messages`() {
        val sip = "TX 512 bytes Request msg INVITE\nINVITE sip:8001@pbx SIP/2.0\n" +
            "Call-ID: fc1abcaa-570d\nCSeq: 1 INVITE"
        assertEquals("fc1abcaa-570d", sipCallId(sip))
        assertEquals("abc@host", sipCallId("i: abc@host"))
        assertNull(sipCallId("Registered for 300 s"))
        assertTrue(
            toJsonLine(
                LogRecord(0, 1, 1, 'D', "PJSIP", sip),
                context,
            ).contains(""""sip_call_id":"fc1abcaa-570d""""),
        )
    }

    @Test fun `escapes control characters`() = assertEquals("\"a\\u0001b\"", jsonString("a\u0001b"))
}

class IngestUrlTest {
    private val tail = "/insert/jsonline?_stream_fields=app,device"

    @Test fun `bare host gets http and the default port`() =
        assertEquals("http://10.1.2.3:9428$tail", ingestUrl(" 10.1.2.3 "))

    @Test fun `host and port`() = assertEquals(
        "http://logs.lan:9000$tail",
        ingestUrl("logs.lan:9000"),
    )

    @Test fun `the web UI address pasted from the browser`() =
        assertEquals("http://10.1.2.3:9428$tail", ingestUrl("http://10.1.2.3:9428/select/vmui/"))

    @Test fun `https behind a proxy with a path`() =
        assertEquals("https://example.org/logs$tail", ingestUrl("https://example.org/logs/"))

    @Test fun `IPv6`() = assertEquals("http://[fd00::5]:9428$tail", ingestUrl("[fd00::5]"))

    @Test fun `nothing usable`() {
        assertNull(ingestUrl("  "))
        assertNull(ingestUrl("http://"))
        assertNull(ingestUrl("my server"))
        assertNull(ingestUrl("http://user:pw@host"))
    }

    @Test fun `scheme is case insensitive`() =
        assertTrue(ingestUrl("HTTP://h:1")!!.startsWith("http://h:1/"))
}
