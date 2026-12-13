package io.github.isatten.doorbellus.sip

import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.log.Log
import org.pjsip.pjsua2.AccountConfig
import org.pjsip.pjsua2.AuthCredInfo
import org.pjsip.pjsua2.CallSendRequestParam
import org.pjsip.pjsua2.Endpoint
import org.pjsip.pjsua2.EpConfig
import org.pjsip.pjsua2.LogEntry
import org.pjsip.pjsua2.LogWriter
import org.pjsip.pjsua2.SipTxOption
import org.pjsip.pjsua2.TransportConfig
import org.pjsip.pjsua2.pjmedia_dir
import org.pjsip.pjsua2.pjsip_transport_type_e

/** Sends PJSIP's log to ours. */
private fun pjsipLogWriter(): LogWriter = object : LogWriter() {
    override fun write(entry: LogEntry) {
        Log.d("PJSIP", entry.msg.trimEnd())
    }
}

/**
 * Loads and starts PJSIP, polled from our own thread (threadCnt = 0, see [PjsipThread]),
 * on UDP from any free port. PJSIP calls into its log writer: [keepWriter] must keep a
 * reference to it.
 */
internal fun startPjsip(keepWriter: (LogWriter) -> Unit): Endpoint {
    System.loadLibrary("c++_shared")
    System.loadLibrary("pjsua2")
    val ep = Endpoint()
    ep.libCreate()
    val writer = pjsipLogWriter()
    keepWriter(writer)
    val epConfig = EpConfig().apply {
        uaConfig.threadCnt = 0
        uaConfig.mainThreadOnly = false
        uaConfig.userAgent = "DoorBellus"
        logConfig.writer = writer
        logConfig.level = 4
        logConfig.consoleLevel = 4
    }
    ep.libInit(epConfig)
    ep.transportCreate(
        pjsip_transport_type_e.PJSIP_TRANSPORT_UDP,
        TransportConfig().apply { port = 0 }, // any free port
    )
    ep.libStart()
    return ep
}

/**
 * Picks PJSIP's colour-bar generator as the only video source (never the camera),
 * makes the H.264 we send tiny (176x144 at 10 fps of a still picture) and lets the decoder
 * take up to 1080p. [onBars] gets the colour bars' device as soon as it is found.
 */
internal fun setUpFillerVideo(ep: Endpoint, onBars: (Int) -> Unit) {
    val devices = ep.vidDevManager().enumDev2()
    val bars = devices.firstOrNull {
        it.name.contains("Colorbar", ignoreCase = true) &&
            (it.dir and pjmedia_dir.PJMEDIA_DIR_CAPTURE) != 0
    }
    if (bars == null) {
        Log.w(TAG, "No colour-bar source: SIP video may not reach us behind NAT/VPN")
        return
    }
    onBars(bars.id)
    for (codec in ep.videoCodecEnum2()) {
        if (!codec.codecId.startsWith("H264", ignoreCase = true)) continue
        val prm = ep.getVideoCodecParam(codec.codecId)
        prm.encFmt = prm.encFmt.apply {
            // The size we send. With the door station's offer (H.264 with no fmtp,
            // so level 1.0) PJSIP caps it at 176x144 anyway. The receive-side
            // packet limit does not depend on it: see build-android.sh.
            width = 176
            height = 144
            // Asterisk switches its RTP target only after a few packets in a row from
            // the new address (strictrtp probation): at 2 fps that took ~2 s and the
            // key frame we asked for on answer was sent nowhere. 10 fps of a still
            // picture is still only a few kbps.
            fpsNum = 10
            fpsDenum = 1
            avgBps = 32_000
            maxBps = 48_000
        }
        // PJSIP sizes its decoded-picture buffer from decFmt (default 352x288): a
        // 720p door station then fails ~9 of 10 frames ("frame too short").
        prm.decFmt = prm.decFmt.apply {
            width = 1920
            height = 1080
        }
        ep.setVideoCodecParam(codec.codecId, prm)
    }
    Log.i(TAG, "Filler video: ${bars.name} (device ${bars.id})")
}

/**
 * The account for [sip]. It sends the colour bars of [fillerDevice] as its video, if there
 * are any (see [setUpFillerVideo]).
 */
internal fun accountConfig(sip: SipAccount, fillerDevice: Int): AccountConfig {
    // A domain with no port may take its SIP elsewhere (DNS SRV), as public providers do.
    val srv = if (sip.portGiven || isIpAddress(sip.server)) null else lookUpSipSrv(sip.server)
    if (srv != null) Log.i(TAG, "SIP server found through DNS SRV")
    return AccountConfig().apply {
        idUri = "sip:${sip.username}@${sip.server}"
        if (srv == null) {
            regConfig.registrarUri = "sip:${sip.server}:${sip.port}"
        } else {
            // The account stays on the domain; requests go through the server SRV named.
            regConfig.registrarUri = "sip:${sip.server}"
            sipConfig.proxies.add("sip:${srv.target}:${srv.port};lr")
        }
        regConfig.timeoutSec = REGISTRATION_EXPIRES_SEC.toLong()
        // PJSIP waits 300 s after a failed REGISTER by default: far too long for a doorbell.
        regConfig.firstRetryIntervalSec = 5
        regConfig.retryIntervalSec = 30
        sipConfig.authCreds.add(AuthCredInfo("digest", "*", sip.username, 0, sip.password))
        // We send no camera, ever. But a phone behind NAT/VPN must send *some* video
        // RTP or the server (rtp_symmetric) never learns where to send the door's
        // video: colour bars, tiny and slow (see setUpFillerVideo).
        videoConfig.autoTransmitOutgoing = fillerDevice >= 0
        if (fillerDevice >= 0) videoConfig.defaultCaptureDevice = fillerDevice
        videoConfig.autoShowIncoming = true // shown only once the UI hands us a surface
    }
}

/** SIP INFO picture_fast_update: the door station sends a key frame at once. */
internal fun keyFrameRequest() = CallSendRequestParam().apply {
    method = "INFO"
    txOption = SipTxOption().apply {
        contentType = "application/media_control+xml"
        msgBody = "<?xml version=\"1.0\" encoding=\"utf-8\" ?>" +
            "<media_control><vc_primitive><to_encoder><picture_fast_update/>" +
            "</to_encoder></vc_primitive></media_control>"
    }
}
