package io.github.isatten.doorbellus.sip

import android.content.Context
import android.util.Log
import android.view.Surface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.pjsip.pjsua2.Account
import org.pjsip.pjsua2.AccountConfig
import org.pjsip.pjsua2.AuthCredInfo
import org.pjsip.pjsua2.Call
import org.pjsip.pjsua2.CallOpParam
import org.pjsip.pjsua2.CallSendRequestParam
import org.pjsip.pjsua2.Endpoint
import org.pjsip.pjsua2.EpConfig
import org.pjsip.pjsua2.IpChangeParam
import org.pjsip.pjsua2.LogEntry
import org.pjsip.pjsua2.LogWriter
import org.pjsip.pjsua2.OnCallMediaEventParam
import org.pjsip.pjsua2.OnCallMediaStateParam
import org.pjsip.pjsua2.OnCallStateParam
import org.pjsip.pjsua2.OnIncomingCallParam
import org.pjsip.pjsua2.OnRegStateParam
import org.pjsip.pjsua2.SipTxOption
import org.pjsip.pjsua2.TransportConfig
import org.pjsip.pjsua2.VideoWindow
import org.pjsip.pjsua2.VideoWindowHandle
import org.pjsip.pjsua2.pjmedia_dir
import org.pjsip.pjsua2.pjmedia_event_type
import org.pjsip.pjsua2.pjmedia_type
import org.pjsip.pjsua2.pjsip_inv_state
import org.pjsip.pjsua2.pjsip_status_code
import org.pjsip.pjsua2.pjsip_transport_type_e
import org.pjsip.pjsua2.pjsua_call_media_status
import java.lang.ref.Reference
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * [SipEngine] on PJSIP (pjsua2).
 *
 * Threading: every PJSIP call, and every PJSIP callback, runs on one private
 * thread ("pjsip") that also polls the library (threadCnt = 0). That is the
 * simplest safe way to use pjsua2 from Java. Public methods only enqueue work.
 *
 * Privacy: when the doorbell rings we answer "180 Ringing" without SDP, so no
 * audio is ever sent before the user answers.
 */
class PjsipEngine(context: Context) : SipEngine {
    private val _registration = MutableStateFlow<RegistrationState>(RegistrationState.Unregistered)
    override val registration: StateFlow<RegistrationState> = _registration.asStateFlow()
    private val _call = MutableStateFlow<CallState>(CallState.Idle)
    override val call: StateFlow<CallState> = _call.asStateFlow()
    private val _videoSize = MutableStateFlow<VideoSize?>(null)
    override val videoSize: StateFlow<VideoSize?> = _videoSize.asStateFlow()

    private val audio = AudioRoute(context)
    private val ringer = Ringer(context)
    private val jobs = LinkedBlockingQueue<() -> Unit>()
    private val delayer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "pjsip-delay").apply { isDaemon = true } }
    private var thread: Thread? = null

    // Only touched on the pjsip thread.
    private var endpoint: Endpoint? = null
    private var logWriter: LogWriter? = null // keep a reference: PJSIP calls into it
    private var account: DoorAccount? = null
    private var current: DoorCall? = null
    private var videoWindow: VideoWindow? = null // the incoming SIP video's renderer
    private var surface: Surface? = null // where the UI wants it drawn
    private var fillerDevice = -1 // colour bars we send so the server learns our video address

    override fun start(account: SipAccount) = post {
        val ep = endpoint ?: createEndpoint()
        register(ep, account)
    }

    override fun stop() = post { unregister() }

    override fun refresh(networkChanged: Boolean) = post {
        val ep = endpoint ?: return@post
        val acc = account ?: return@post
        if (networkChanged) {
            Log.i(TAG, "Network changed: rebuilding transport and registering again")
            ep.handleIpChange(IpChangeParam())
        } else if (needsReRegister(_registration.value)) {
            Log.i(TAG, "Not registered (${_registration.value}): registering again")
            _registration.value = RegistrationState.Registering
            acc.setRegistration(true)
        }
    }

    // STUB(step 3): renew the REGISTER now (keep-alive alarm); also ask for
    // REGISTRATION_EXPIRES_SEC in register() and log the expiry the PBX grants.
    override fun renewRegistration() {
        Log.i(TAG, "STUB: renewRegistration")
    }

    // STUB(step 4): answer only if callId is the current call's id.
    override fun answer(callId: Long) = post {
        val call = current ?: return@post
        if (_call.value !is CallState.Incoming) return@post
        ringer.stop()
        audio.begin()
        call.answer(CallOpParam(true).apply {
            statusCode = pjsip_status_code.PJSIP_SC_OK
            opt.audioCount = 1
            opt.videoCount = 1 // we send only colour bars (setUpFillerVideo), never the camera
        })
    }

    // STUB(step 4): hang up only if callId is the current call's id.
    override fun hangUp(callId: Long) = post {
        val call = current ?: return@post
        call.hangup(CallOpParam(true).apply {
            if (_call.value is CallState.Incoming) statusCode = pjsip_status_code.PJSIP_SC_DECLINE
        })
    }

    /**
     * Sends the door code. A comma is a pause, as in Wadophone: "1,2,3" sends 1, waits
     * [DTMF_PAUSE_MS], sends 2, and so on. Some door stations miss digits sent back to back.
     * Digits still pending when the call that started the code is no longer the current
     * one are dropped, never sent to a newer call (#13).
     */
    // STUB(step 4): send only to call callId.
    override fun sendDtmf(callId: Long, digits: String) = post {
        val startedOn = current ?: return@post
        dtmfGroups(digits).forEachIndexed { i, group ->
            val send = {
                if (shouldSendPendingDtmf(startedOn, current, _call.value)) startedOn.dialDtmf(group)
            }
            if (i == 0) send() else delayer.schedule({ post(send) }, i * DTMF_PAUSE_MS, TimeUnit.MILLISECONDS)
        }
    }

    override fun setVideoSurface(surface: Surface?, onDetached: () -> Unit) = post {
        val old = this.surface
        this.surface = surface
        if (surface == null) {
            setWindow(null)
            old?.release()
            onDetached()
        } else {
            attachVideo()
        }
    }

    override fun videoRendered() = post {
        if (_videoSize.value != null) return@post
        val size = videoWindow?.info?.size
        val w = size?.w?.toInt() ?: 0
        val h = size?.h?.toInt() ?: 0
        Log.i(TAG, "First SIP picture on screen (${w}x$h)")
        _videoSize.value = firstVideoSize(w, h)
    }

    override fun acknowledgeEnded(callId: Long) = _call.acknowledgeEnded(callId)

    // ---- pjsip thread -------------------------------------------------------

    private fun post(job: () -> Unit) {
        ensureThread()
        jobs.add(job)
    }

    @Synchronized
    private fun ensureThread() {
        if (thread != null) return
        thread = Thread({ loop() }, "pjsip").apply {
            isDaemon = true
            start()
        }
    }

    private fun loop() {
        while (true) {
            while (true) {
                val job = jobs.poll() ?: break
                try {
                    job()
                } catch (e: Exception) {
                    Log.e(TAG, "PJSIP operation failed", e)
                }
            }
            endpoint?.libHandleEvents(20) ?: Thread.sleep(20)
        }
    }

    private fun createEndpoint(): Endpoint {
        System.loadLibrary("c++_shared")
        System.loadLibrary("pjsua2")
        val ep = Endpoint()
        ep.libCreate()
        val writer = object : LogWriter() {
            override fun write(entry: LogEntry) {
                Log.d("PJSIP", entry.msg.trimEnd())
            }
        }
        logWriter = writer
        val cfg = EpConfig().apply {
            uaConfig.threadCnt = 0
            uaConfig.mainThreadOnly = false
            uaConfig.userAgent = "DoorBellus"
            logConfig.writer = writer
            logConfig.level = 4
            logConfig.consoleLevel = 4
        }
        ep.libInit(cfg)
        ep.transportCreate(
            pjsip_transport_type_e.PJSIP_TRANSPORT_UDP,
            TransportConfig().apply { port = 0 }, // any free port
        )
        ep.libStart()
        setUpFillerVideo(ep)
        endpoint = ep
        Log.i(TAG, "PJSIP ${ep.libVersion().full} started")
        return ep
    }

    private fun register(ep: Endpoint, sip: SipAccount) {
        unregister()
        val cfg = AccountConfig().apply {
            idUri = "sip:${sip.username}@${sip.server}"
            regConfig.registrarUri = "sip:${sip.server}:${sip.port}"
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
        _registration.value = RegistrationState.Registering
        account = DoorAccount(ep).apply { create(cfg) }
    }

    private fun unregister() {
        current?.let { it.hangup(CallOpParam(true)) }
        account?.let {
            it.shutdown()
            it.delete()
        }
        account = null
        _registration.value = RegistrationState.Unregistered
    }

    /**
     * Picks PJSIP's colour-bar generator as the only video source (never the camera),
     * makes the H.264 we send tiny (176x144 at 10 fps of a still picture) and lets the decoder
     * take up to 1080p.
     */
    private fun setUpFillerVideo(ep: Endpoint) {
        val devices = ep.vidDevManager().enumDev2()
        val bars = devices.firstOrNull {
            it.name.contains("Colorbar", ignoreCase = true) &&
                (it.dir and pjmedia_dir.PJMEDIA_DIR_CAPTURE) != 0
        }
        if (bars == null) {
            Log.w(TAG, "No colour-bar source: SIP video may not reach us behind NAT/VPN")
            return
        }
        fillerDevice = bars.id
        for (codec in ep.videoCodecEnum2()) {
            if (!codec.codecId.startsWith("H264", ignoreCase = true)) continue
            val prm = ep.getVideoCodecParam(codec.codecId)
            prm.encFmt = prm.encFmt.apply {
                // The size we send. With the door station's offer (H.264 with no fmtp,
                // so level 1.0) PJSIP caps it at 176x144 anyway. The receive-side
                // packet limit no longer depends on it: see build-android.sh (#10).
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

    /** Draws the incoming SIP video into the UI's surface, once both exist. */
    private fun attachVideo() {
        if (videoWindow == null || surface == null) return
        setWindow(surface)
        Log.i(TAG, "SIP video attached to the screen")
    }

    private fun setWindow(target: Surface?) {
        val window = videoWindow ?: return
        window.setWindow(VideoWindowHandle().apply { handle.setWindow(target) })
    }

    /**
     * Forget the call's video window. Never touch it here: PJSIP has already destroyed
     * it with the call's media, and using it aborts the app (vid_port.c assertion).
     */
    private fun endVideo() {
        videoWindow = null
        _videoSize.value = null
    }

    private inner class DoorAccount(private val ep: Endpoint) : Account() {
        override fun onRegState(prm: OnRegStateParam) {
            val info = info
            _registration.value = registrationState(info.regIsActive, prm.code, prm.reason)
        }

        // STUB(step 4): give each call its own id (CallState.Incoming/Active/Ended), take the
        // CPU and Wi-Fi locks first thing, leave a busy second call out of shared state,
        // roll back a failed setup, and ring through the notification instead of Ringer.
        override fun onIncomingCall(prm: OnIncomingCallParam) {
            val call = DoorCall(this, ep, prm.callId)
            if (current != null) {
                call.hangup(CallOpParam(true).apply { statusCode = pjsip_status_code.PJSIP_SC_BUSY_HERE })
                return
            }
            current = call
            _call.value = CallState.Incoming(displayName(call.info.remoteUri))
            // 180 without SDP: ringing, no media yet.
            call.answer(CallOpParam(true).apply { statusCode = pjsip_status_code.PJSIP_SC_RINGING })
            ringer.start()
        }
    }

    private inner class DoorCall(acc: Account, private val ep: Endpoint, callId: Int) : Call(acc, callId) {
        override fun onCallState(prm: OnCallStateParam) {
            val info = info
            when (info.state) {
                pjsip_inv_state.PJSIP_INV_STATE_CONFIRMED ->
                    _call.value = CallState.Active(displayName(info.remoteUri))

                pjsip_inv_state.PJSIP_INV_STATE_DISCONNECTED -> {
                    Log.i(TAG, "Call ended: ${info.lastStatusCode} ${info.lastReason}")
                    ringer.stop()
                    audio.end()
                    endVideo()
                    val wasRinging = _call.value is CallState.Incoming
                    _call.value = CallState.Ended(endReason(wasRinging, info.lastReason))
                    if (current === this) current = null
                    post { delete() } // never delete inside its own callback
                }
            }
        }

        /**
         * Media ready. Video first, and each part guarded: an exception thrown out of this
         * PJSIP callback is swallowed silently and used to skip the video (no SIP picture
         * on 2 of 4 calls).
         */
        override fun onCallMediaState(prm: OnCallMediaStateParam) {
            try {
                startVideo()
            } catch (e: Exception) {
                Log.e(TAG, "Starting SIP video failed", e)
            }
            try {
                // Keep the CallInfo in a variable: the media vector lives inside it, and if
                // the GC frees it mid-loop the vector reads garbage ("index out of range").
                val ci = info
                val media = ci.media
                val devices = ep.audDevManager()
                for (i in 0 until media.size) {
                    val m = media[i]
                    if (m.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                        m.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE
                    ) {
                        val callAudio = getAudioMedia(i)
                        devices.captureDevMedia.startTransmit(callAudio)
                        callAudio.startTransmit(devices.playbackDevMedia)
                    }
                }
                Reference.reachabilityFence(ci)
            } catch (e: Exception) {
                Log.e(TAG, "Starting call audio failed", e)
            }
        }

        /**
         * Hooks the incoming SIP video to the screen once (also called from video events,
         * in case the media-state callback missed it).
         */
        fun startVideo() {
            if (videoWindow != null || current !== this) return
            val ci = info // keep alive while its media vector is read (see onCallMediaState)
            // Read the id while ci is alive: vector items may point into its memory.
            val windowId = ci.media.firstOrNull {
                it.type == pjmedia_type.PJMEDIA_TYPE_VIDEO &&
                    it.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE &&
                    it.videoIncomingWindowId >= 0
            }?.videoIncomingWindowId
            Reference.reachabilityFence(ci)
            if (windowId == null) return
            Log.i(TAG, "SIP video stream active (window $windowId)")
            videoWindow = VideoWindow(windowId)
            attachVideo()
            // Like Wadophone: ask for a key frame right away instead of waiting for the
            // next scheduled one, and again while there is still no picture.
            requestKeyFrame()
            for (sec in 1L..2L) {
                delayer.schedule({ post { if (current === this && _videoSize.value == null) requestKeyFrame() } },
                    sec, TimeUnit.SECONDS)
            }
        }

        /** SIP INFO picture_fast_update: the door station sends a key frame at once. */
        fun requestKeyFrame() {
            try {
                sendRequest(CallSendRequestParam().apply {
                    method = "INFO"
                    txOption = SipTxOption().apply {
                        contentType = "application/media_control+xml"
                        msgBody = "<?xml version=\"1.0\" encoding=\"utf-8\" ?>" +
                            "<media_control><vc_primitive><to_encoder><picture_fast_update/>" +
                            "</to_encoder></vc_primitive></media_control>"
                    }
                })
                Log.i(TAG, "Key frame requested (SIP INFO)")
            } catch (e: Exception) {
                Log.w(TAG, "Key frame request failed", e)
            }
        }

        override fun onCallMediaEvent(prm: OnCallMediaEventParam) {
            try {
                startVideo()
            } catch (e: Exception) {
                Log.e(TAG, "Starting SIP video failed", e)
            }
            val ev = prm.ev
            when (ev.type) {
                // The decoder found the picture size: the first frame is decoded.
                pjmedia_event_type.PJMEDIA_EVENT_FMT_CHANGED -> {
                    val fmt = ev.data.fmtChanged
                    Log.i(TAG, "SIP video ${fmt.newWidth}x${fmt.newHeight}")
                    // Only a size change once the picture is shown: the hand-over waits for
                    // a picture actually drawn (videoRendered).
                    if (_videoSize.value != null && fmt.newWidth > 0 && fmt.newHeight > 0) {
                        _videoSize.value = VideoSize(fmt.newWidth.toInt(), fmt.newHeight.toInt())
                    }
                }
                // PJSIP asks the door station for a key frame itself (SIP INFO / RTCP PLI).
                pjmedia_event_type.PJMEDIA_EVENT_KEYFRAME_MISSING -> Log.i(TAG, "SIP video: waiting for a key frame")
            }
        }
    }

    private companion object {
        const val TAG = "DoorBellus"
    }
}
