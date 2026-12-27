package io.github.isatten.doorbellus.sip

import android.content.Context
import android.view.Surface
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.log.Log
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.pjsip.pjsua2.Account
import org.pjsip.pjsua2.AudioMedia
import org.pjsip.pjsua2.AudioMediaRecorder
import org.pjsip.pjsua2.Call
import org.pjsip.pjsua2.CallOpParam
import org.pjsip.pjsua2.Endpoint
import org.pjsip.pjsua2.IpChangeParam
import org.pjsip.pjsua2.LogWriter
import org.pjsip.pjsua2.OnCallMediaEventParam
import org.pjsip.pjsua2.OnCallMediaStateParam
import org.pjsip.pjsua2.OnCallSdpCreatedParam
import org.pjsip.pjsua2.OnCallStateParam
import org.pjsip.pjsua2.OnCallTransferStatusParam
import org.pjsip.pjsua2.OnIncomingCallParam
import org.pjsip.pjsua2.OnRegStateParam
import org.pjsip.pjsua2.ToneGenerator
import org.pjsip.pjsua2.VideoWindow
import org.pjsip.pjsua2.VideoWindowHandle
import org.pjsip.pjsua2.pjmedia_event_type
import org.pjsip.pjsua2.pjmedia_type
import org.pjsip.pjsua2.pjsip_inv_state
import org.pjsip.pjsua2.pjsip_status_code
import org.pjsip.pjsua2.pjsua_call_media_status
import java.io.File
import java.lang.ref.Reference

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

    @Volatile override var recordingDir: File? = null
    private val _recordings = MutableSharedFlow<CallRecording>(extraBufferCapacity = 8)
    override val recordings: Flow<CallRecording> = _recordings.asSharedFlow()
    private val _recording = MutableStateFlow<ActiveRecording?>(null)
    override val recording: StateFlow<ActiveRecording?> = _recording.asStateFlow()

    private val pjsip = PjsipThread { endpoint }

    // Its routing runs on the pjsip thread too, device changes included: never mid-teardown.
    private val audio: AudioRoute = AudioRoute(context, run = ::post) { output, personal ->
        audioControl.routed(audioControl.state.value.callId, output, personal)
    }
    private val audioControl: CallAudioControl = CallAudioControl(
        gain = { off -> setMicrophoneLevel(off) },
        platform = { audio.clearSystemMute() },
    )
    override val callAudio: StateFlow<CallAudio> = audioControl.state

    private val transfers: CallTransfer = CallTransfer(
        pjsip = pjsip,
        endpoint = { endpoint },
        currentDoor = { current },
        microphoneOn = { id ->
            audioControl.state.value.let { it.callId == id && it.microphoneConnected }
        },
        microphoneChanged = ::microphoneChanged,
    )
    override val transfer: StateFlow<Transfer?> = transfers.transfer

    /** The call Telecom knows of: it routes its audio and owns its mute (TelecomCalls). */
    private var telecomCall = 0L

    /** The call a microphone retry is scheduled for, so only one is. */
    private var retrying = 0L
    private val awake = CallLocks(context)

    // Only touched on the pjsip thread.
    private var endpoint: Endpoint? = null
    private var logWriter: LogWriter? = null // keep a reference: PJSIP calls into it
    private var account: DoorAccount? = null
    private var current: DoorCall? = null
    private var sipAccount: SipAccount? = null // the registered line, for the extensions' address

    // Starts from the clock so ids never repeat across process restarts either: a call
    // notification left over from a killed process must not match a new call.
    private var lastCallId = System.currentTimeMillis()
    private var videoWindow: VideoWindow? = null // the incoming SIP video's renderer
    private var videoWindowId: Int? = null // its PJSIP id (VideoWindow does not tell)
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

    override fun renewRegistration() = post {
        val acc = account ?: return@post
        if (_registration.value == RegistrationState.Registering) return@post // in flight already
        Log.i(TAG, "Keep-alive: renewing the registration")
        acc.setRegistration(true)
    }

    override fun answer(callId: Long) = post {
        val call = current?.takeIf { it.id == callId } ?: return@post
        if (_call.value !is CallState.Incoming) return@post
        if (!beginAudio(callId)) return@post
        call.answer(
            CallOpParam(true).apply {
                statusCode = pjsip_status_code.PJSIP_SC_OK
                opt.audioCount = 1
                opt.videoCount = 1 // we send only colour bars (setUpFillerVideo), never the camera
            },
        )
    }

    /**
     * Call [callId]'s audio, as it is answered or placed: the microphone on (unless the
     * system muted it already), on the loudspeaker or on headphones if connected. Once only:
     * an answer from the app and one from a watch at once must not reset the first one's
     * state; false then.
     */
    private fun beginAudio(callId: Long): Boolean {
        val telecom = telecomCall == callId
        if (!audioControl.answer(callId, telecom)) return false
        audio.begin(routing = !telecom)
        if (telecom && !audioControl.state.value.systemMuteKnown) {
            // Telecom tells its mute right away; never keep our microphone out for good.
            pjsip.postDelayed(MUTE_WAIT_MS) {
                audioControl.systemMuteUnknown(callId)
                microphoneChanged()
            }
        }
        microphoneChanged()
        return true
    }

    override fun callDoorbell(number: String, name: String) = post {
        if (current != null) return@post // one call at a time
        val ep = endpoint ?: return@post
        val acc = account ?: return@post
        val uri = transferUri(number, sipAccount) ?: return@post
        val call = DoorCall(acc, ep, NEW_CALL, ++lastCallId, outgoing = true)
        // The doorbell's extension stays out of the log: it is the user's.
        Log.i(TAG, "Calling the doorbell")
        awake.acquire()
        current = call
        _call.value = CallState.Outgoing(name, call.id, number.trim())
        // The user placed it, on screen: its audio starts now, as on answering. No voice
        // goes out before the door station's media is there.
        beginAudio(call.id)
        try {
            call.makeCall(
                uri,
                CallOpParam(true).apply {
                    opt.audioCount = 1
                    // Only colour bars go out (setUpFillerVideo), never the camera.
                    opt.videoCount = 1
                    opt.textCount = 0 // no real-time text (T.140), which pjsua offers by default
                },
            )
        } catch (e: Exception) {
            Log.e(TAG, "Could not call the doorbell", e)
            current = null
            runCatching { audio.end() }.onFailure { Log.e(TAG, "Audio teardown failed", it) }
            awake.release()
            call.delete() // never placed: no callback will come for it
            _call.value = CallState.Ended(EndReason.UNREACHABLE, call.id)
            return@post
        }
        pjsip.postDelayed(OUTGOING_TIMEOUT_MS) {
            if (current === call && _call.value is CallState.Outgoing) {
                Log.i(TAG, "The doorbell did not answer: hanging up")
                call.timedOut = true
                runCatching { call.hangup(CallOpParam(true)) }
                    .onFailure { Log.e(TAG, "Could not stop calling the doorbell", it) }
            }
        }
    }

    override fun hangUp(callId: Long) = post {
        val call = current?.takeIf { it.id == callId } ?: return@post
        if (_call.value is CallState.Incoming) call.declined = true
        if (_call.value is CallState.Outgoing) call.cancelled = true
        call.hangup(
            CallOpParam(true).apply {
                if (call.declined) statusCode = pjsip_status_code.PJSIP_SC_DECLINE
            },
        )
    }

    /**
     * Sends the door code. A comma is a pause, as in Wadophone: "1,2,3" sends 1, waits
     * [DTMF_PAUSE_MS], sends 2, and so on. Some door stations miss digits sent back to back.
     * Digits still pending when the call that started the code is no longer the current
     * one are dropped, never sent to a newer call.
     */
    override fun sendDtmf(callId: Long, digits: String) {
        dtmfGroups(digits).forEachIndexed { i, group ->
            val send = {
                val call = current?.takeIf { it.id == callId }
                // Never to a door on hold for a transfer: the extension might get it.
                if (call != null && _call.value is CallState.Active && !transfers.inProgress) {
                    call.dialDtmf(group)
                }
            }
            if (i == 0) {
                post(send)
            } else {
                pjsip.postDelayed(i * DTMF_PAUSE_MS, send)
            }
        }
    }

    override fun setSpeaker(callId: Long, on: Boolean) = post {
        if (!isAnswered(callId)) return@post
        Log.i(TAG, if (on) "Loudspeaker on" else "Loudspeaker off")
        // Shown once the system confirms it.
        if (telecomCall == callId) audioControl.requestSpeaker(callId, on) else audio.setSpeaker(on)
    }

    override fun useTelecomAudio(callId: Long) = post {
        if (current?.id != callId) return@post
        telecomCall = callId
        // Answered before Telecom had it.
        if (audioControl.state.value.callId == callId) audio.handOver()
    }

    override fun setSystemOutput(callId: Long, output: AudioOutput?, personal: AudioOutput?) =
        post {
            if (!isAnswered(callId)) return@post
            val before = audioControl.state.value
            audioControl.routed(callId, output, personal)
            if (before.output != output || before.personal != personal) {
                Log.i(TAG, "Call audio on $output (Telecom; loudspeaker off would be $personal)")
            }
        }

    override fun setMicrophoneMuted(callId: Long, muted: Boolean) = post {
        if (!isAnswered(callId)) return@post
        audioControl.mute(callId, muted)
        logMicrophone(if (muted) "muted here" else "unmuted here")
        microphoneChanged()
    }

    override fun setSystemMuted(callId: Long, muted: Boolean) = post {
        if (current?.id != callId) return@post
        val before = audioControl.state.value
        audioControl.systemMute(callId, muted)
        if (audioControl.state.value != before) {
            logMicrophone(if (muted) "muted by the system" else "unmuted by the system")
        }
        microphoneChanged()
    }

    private fun logMicrophone(why: String) {
        val a = audioControl.state.value
        Log.i(
            TAG,
            "Microphone $why: ${if (a.microphoneOff) "off" else "on"} " +
                "(ours: ${a.muted}, system: ${a.systemMuted}, " +
                "level ${if (a.gainOff) 0 else 1}${if (a.microphonePending) ", pending" else ""}" +
                "${if (a.microphoneConnected) "" else ", not connected"})",
        )
    }

    /**
     * After any change to the microphone: connect or disconnect it as [CallAudio.microphoneConnected]
     * says, and while a level could not be set, try again every [MIC_RETRY_MS] for as long as
     * that call lasts.
     */
    private fun microphoneChanged() {
        transfers.wireMicrophone()
        val call = current ?: return
        call.wireMicrophone()
        val state = audioControl.state.value
        if (state.callId != call.id || !state.microphonePending || retrying == call.id) return
        retrying = call.id
        pjsip.postDelayed(MIC_RETRY_MS) {
            retrying = 0
            if (current?.id != call.id) return@postDelayed
            audioControl.retry(call.id)
            microphoneChanged()
        }
    }

    /** Call [callId] is the current one and was answered here. */
    private fun isAnswered(callId: Long): Boolean =
        current?.id == callId && audioControl.state.value.callId == callId

    /**
     * Mutes our side inside PJSIP, not the phone's microphone: the capture port's level
     * on the conference bridge, so neither the call nor the recording gets our voice while
     * the door station's audio keeps flowing to both. Not the system-wide
     * AudioManager.setMicrophoneMute(), which would reach other apps too.
     */
    private fun setMicrophoneLevel(muted: Boolean): Boolean {
        val ep = endpoint ?: return false
        return runCatching {
            ep.audDevManager().captureDevMedia.adjustTxLevel(if (muted) 0f else 1f)
        }
            .onFailure { Log.e(TAG, "Could not set the microphone level", it) }
            .isSuccess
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

    override fun videoRendered(callId: Long) = post {
        // Not once that call is over: the next one would start without its RTSP picture.
        if ((_call.value as? CallState.Active)?.id != callId) return@post
        if (_videoSize.value != null) return@post
        current?.dropGoneVideoWindow()
        val size = videoWindow?.info?.size
        val w = size?.w?.toInt() ?: 0
        val h = size?.h?.toInt() ?: 0
        Log.i(TAG, "First SIP picture on screen (${w}x$h)")
        _videoSize.value = firstVideoSize(w, h)
    }

    override fun startTransfer(callId: Long, name: String, number: String) = post {
        val door = current?.takeIf { it.id == callId } ?: return@post
        if (_call.value !is CallState.Active || !isAnswered(callId)) return@post
        val acc = account ?: return@post
        transfers.start(door, acc, sipAccount, name, number)
    }

    override fun completeTransfer(callId: Long) = post { transfers.complete(callId) }

    override fun cancelTransfer(callId: Long) = post { transfers.cancel(callId) }

    override fun acknowledgeEnded(callId: Long) = _call.acknowledgeEnded(callId)

    private fun post(job: () -> Unit) = pjsip.post(job)

    private fun createEndpoint(): Endpoint {
        val ep = startPjsip { logWriter = it }
        setUpFillerVideo(ep) { fillerDevice = it }
        endpoint = ep
        Log.i(TAG, "PJSIP ${ep.libVersion().full} started")
        return ep
    }

    private fun register(ep: Endpoint, sip: SipAccount) {
        unregister()
        sipAccount = sip
        val accountConfig = accountConfig(sip, fillerDevice)
        _registration.value = RegistrationState.Registering
        account = DoorAccount(ep).apply { create(accountConfig) }
    }

    private fun unregister() {
        transfers.hangUpExtension()
        current?.let { it.hangup(CallOpParam(true)) }
        sipAccount = null
        account?.let {
            it.shutdown()
            it.delete()
        }
        account = null
        _registration.value = RegistrationState.Unregistered
    }

    /** Draws the incoming SIP video into the UI's surface, once both exist. */
    private fun attachVideo() {
        if (videoWindow == null || surface == null) return
        setWindow(surface)
        Log.i(TAG, "SIP video attached to the screen")
    }

    private fun setWindow(target: Surface?) {
        current?.dropGoneVideoWindow() // never hand a surface to a destroyed window
        val window = videoWindow ?: return
        window.setWindow(VideoWindowHandle().apply { handle.setWindow(target) })
    }

    /**
     * Forget the call's video window. Never touch it here: PJSIP has already destroyed
     * it with the call's media, and using it aborts the app (vid_port.c assertion).
     */
    private fun endVideo() {
        videoWindow = null
        videoWindowId = null
        _videoSize.value = null
    }

    private inner class DoorAccount(private val ep: Endpoint) : Account() {
        override fun onRegState(prm: OnRegStateParam) {
            val info = info
            _registration.value = registrationState(info.regIsActive, prm.code, prm.reason)
            // The PBX may grant less than we ask (REGISTRATION_EXPIRES_SEC): the keep-alive
            // alarm must stay well within it.
            if (info.regIsActive) Log.i(TAG, "Registered for ${info.regExpiresSec} s")
        }

        override fun onIncomingCall(prm: OnIncomingCallParam) {
            if (current != null) {
                // Busy: never touches the call in progress (see onCallState).
                DoorCall(this, ep, prm.callId, ++lastCallId)
                    .hangup(
                        CallOpParam(true).apply {
                            statusCode = pjsip_status_code.PJSIP_SC_BUSY_HERE
                        },
                    )
                return
            }
            // First thing: the phone may have woken up just for this INVITE and would fall
            // asleep again before it rings. The ringtone is the notification's (CallService).
            var call: DoorCall? = null
            try {
                awake.acquire()
                call = DoorCall(this, ep, prm.callId, ++lastCallId)
                current = call
                // 180 without SDP: ringing, no media yet. Sent before telling the app, so a
                // failure here never shows a call.
                call.answer(
                    CallOpParam(true).apply { statusCode = pjsip_status_code.PJSIP_SC_RINGING },
                )
                val remote = call.info.remoteUri
                _call.value = CallState.Incoming(displayName(remote), call.id, sipUser(remote))
            } catch (e: Exception) {
                Log.e(TAG, "Incoming call setup failed", e)
                current = null
                awake.release()
                // End the half-set-up call now; its DISCONNECTED is ignored (not current).
                try {
                    call?.hangup(
                        CallOpParam(true).apply {
                            statusCode = pjsip_status_code.PJSIP_SC_INTERNAL_SERVER_ERROR
                        },
                    )
                } catch (hangupError: Exception) {
                    Log.w(TAG, "Could not end the failed call", hangupError)
                }
            }
        }
    }

    private inner class DoorCall(
        acc: Account,
        private val ep: Endpoint,
        pjsipCallId: Int,
        id: Long,
        /** We called the doorbell ([callDoorbell]); else it called us. */
        val outgoing: Boolean = false,
    ) : DoorLeg(acc, pjsipCallId, id) {
        /** The user declined it while it rang. */
        var declined = false

        /** Ours: the user cancelled it before the door station answered. */
        var cancelled = false

        /** Ours: the door station did not answer within [OUTGOING_TIMEOUT_MS]. */
        var timedOut = false

        /** This call's recorder and its WAV, while it records. */
        private var recorder: AudioMediaRecorder? = null
        private var recording: File? = null

        /** Silence into the recorder, so the WAV keeps time while no voice reaches it. */
        private var silence: ToneGenerator? = null

        /** The call's audio port our microphone goes to, and whether it is connected. */
        var micPort: AudioMedia? = null
        var micConnected = false

        override fun onCallState(prm: OnCallStateParam) {
            val info = info
            if (current !== this) {
                // A call we turned away as busy: it owns no media, state or locks.
                if (info.state == pjsip_inv_state.PJSIP_INV_STATE_DISCONNECTED) post { delete() }
                return
            }
            when (info.state) {
                pjsip_inv_state.PJSIP_INV_STATE_CONFIRMED -> {
                    if (_call.value is CallState.Outgoing) Log.i(TAG, "The doorbell answered")
                    _call.value =
                        CallState.Active(displayName(info.remoteUri), id, sipUser(info.remoteUri))
                }

                pjsip_inv_state.PJSIP_INV_STATE_DISCONNECTED -> {
                    Log.i(TAG, "Call ended: ${info.lastStatusCode} ${info.lastReason}")
                    current = null
                    post { delete() } // never delete inside its own callback
                    val transferred = transfers.doorEnded(this)
                    val wasRinging = _call.value is CallState.Incoming
                    val wasCalling = _call.value is CallState.Outgoing
                    // Each step on its own: a failing one must not skip the rest.
                    runCatching { stopRecording() }
                        .onFailure { Log.e(TAG, "Recording teardown failed", it) }
                    runCatching { audio.end() }
                        .onFailure { Log.e(TAG, "Audio teardown failed", it) }
                    setMicrophoneLevel(muted = false) // never leave the next call muted
                    runCatching { endVideo() }.onFailure { Log.e(TAG, "Video teardown failed", it) }
                    awake.release()
                    _call.value = if (transferred != null) {
                        Log.i(TAG, "Call transferred")
                        CallState.Ended(EndReason.TRANSFERRED, id, transferred)
                    } else if (outgoing) {
                        val reason = outgoingEndReason(
                            answered = !wasCalling,
                            code = info.lastStatusCode,
                            cancelled = cancelled,
                            timedOut = timedOut,
                        )
                        CallState.Ended(reason, id)
                    } else {
                        CallState.Ended(endReason(wasRinging, info.lastReason, declined), id)
                    }
                }
            }
        }

        /**
         * Media ready. Video first, and each part guarded: an exception thrown out of this
         * PJSIP callback is swallowed silently, and would leave the call without its SIP
         * picture.
         */
        override fun onCallMediaState(prm: OnCallMediaStateParam) {
            if (current !== this) return // a call turned away as busy has no media of ours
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
                        m.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_LOCAL_HOLD
                    ) {
                        // On hold the call's audio port goes: forget it, so taking the door
                        // back wires the microphone to the renewed port, not the gone one.
                        micPort = null
                        micConnected = false
                    }
                    if (m.type == pjmedia_type.PJMEDIA_TYPE_AUDIO &&
                        m.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE
                    ) {
                        val callAudio = getAudioMedia(i)
                        callAudio.startTransmit(devices.playbackDevMedia)
                        // Each time: renewed media brings a new call audio port.
                        startRecording(callAudio)
                        // Our microphone last, and only if its level is right: the level is
                        // set again first (also after a re-INVITE), so a muted microphone
                        // never reaches the call or the recording, even for a moment.
                        micPort = callAudio
                        micConnected = false
                        audioControl.retry(id)
                        microphoneChanged()
                    }
                }
                Reference.reachabilityFence(ci)
            } catch (e: Exception) {
                Log.e(TAG, "Starting call audio failed", e)
            }
        }

        /**
         * Records both voices: the door's (the call's audio) and ours (the microphone,
         * connected by [wireMicrophone]), which PJSIP's conference bridge mixes into one WAV. One recorder per call, only if
         * recording is on; a failure only logs, the call goes on. When PJSIP renews the call's
         * media (network change) the call audio is a new port: connect it to the same
         * recorder (connecting a pair twice only logs "already exists").
         */
        private fun startRecording(callAudio: AudioMedia) {
            recorder?.let { rec ->
                try {
                    callAudio.startTransmit(rec)
                } catch (e: Exception) {
                    Log.e(TAG, "Could not keep recording the door", e)
                }
                return
            }
            val dir = recordingDir ?: return
            var rec: AudioMediaRecorder? = null
            try {
                dir.mkdirs()
                val file = File(dir, "$id.wav")
                rec = AudioMediaRecorder().apply { createRecorder(file.path) }
                callAudio.startTransmit(rec)
                recorder = rec
                recording = file
                _recording.value = ActiveRecording(id, System.nanoTime())
                Log.i(TAG, "Recording the call")
                keepTime(rec)
            } catch (e: Exception) {
                Log.e(TAG, "Could not start recording", e)
                // Free it here, on the pjsip thread: left to the GC, its finalizer would
                // delete it from a thread PJSIP does not know.
                if (recorder == null) runCatching { rec?.delete() }
            }
        }

        /**
         * Keeps [rec] writing while no voice reaches it: PJSIP's bridge writes nothing to a
         * port no one transmits to, so with the door on hold and our microphone out the WAV
         * would stop growing while the video goes on, and all after it would play too early.
         * A tone generator playing nothing is a source that is always there: the bridge then
         * writes silence. A failure only logs, the call and its recording go on.
         */
        private fun keepTime(rec: AudioMediaRecorder) {
            var tone: ToneGenerator? = null
            try {
                tone = ToneGenerator().apply { createToneGenerator() }
                tone.startTransmit(rec)
                silence = tone
            } catch (e: Exception) {
                Log.e(TAG, "Could not keep the recording in time", e)
                runCatching { tone?.delete() } // here, on the pjsip thread, not by the GC
            }
        }

        /**
         * Connects our microphone to the call and the recording, or takes it out of both, as
         * [CallAudio.microphoneConnected] says: out while a mute could not be applied, or
         * while Telecom's mute is not known yet. The door's audio and its recording go on.
         */
        override fun wireMicrophone() {
            val port = micPort ?: return
            val want = !held &&
                audioControl.state.value.let { it.callId == id && it.microphoneConnected }
            if (want == micConnected) return
            try {
                val mic = ep.audDevManager().captureDevMedia
                if (want) {
                    mic.startTransmit(port)
                    recorder?.let { mic.startTransmit(it) }
                } else {
                    mic.stopTransmit(port)
                    recorder?.let { mic.stopTransmit(it) }
                    if (held) {
                        Log.i(TAG, "Microphone out of the door call while it is on hold")
                    } else {
                        Log.w(TAG, "Microphone kept out of the call until its mute is applied")
                    }
                }
                micConnected = want
            } catch (e: Exception) {
                Log.e(TAG, "Could not ${if (want) "connect" else "disconnect"} the microphone", e)
            }
        }

        /** Closes the WAV (PJSIP writes its sizes on close) and tells the app it is complete. */
        fun stopRecording() {
            val rec = recorder ?: return
            recorder = null
            _recording.value = null // the video recording stops now too
            silence?.let { tone -> runCatching { tone.delete() } }
            silence = null
            try {
                rec.delete()
                recording?.let { _recordings.tryEmit(CallRecording(id, it)) }
            } catch (e: Exception) {
                Log.e(TAG, "Could not close the recording", e)
            }
            recording = null
        }

        /**
         * Hooks the incoming SIP video to the screen, once per video window (also called from
         * video events, in case the media-state callback missed it). After a network change
         * PJSIP renews the media with a new window: hook that one too.
         */
        fun startVideo() {
            if (current !== this) return
            dropGoneVideoWindow()
            if (videoWindow != null) return
            val windowId = incomingWindowId() ?: return
            // A picture was already shown: this is renewed media, not the first window.
            val renewed = _videoSize.value != null
            Log.i(
                TAG,
                "SIP video stream active (window $windowId${if (renewed) ", renewed media" else ""})",
            )
            videoWindow = VideoWindow(windowId)
            videoWindowId = windowId
            try {
                attachVideo()
            } catch (e: Exception) {
                // Not hooked: let the next media callback try again.
                videoWindow = null
                videoWindowId = null
                throw e
            }
            // Like Wadophone: ask for a key frame right away instead of waiting for the
            // next scheduled one, and again while there is still no picture. Renewed media
            // keeps the last picture's size, so then ask again regardless.
            requestKeyFrame()
            for (delaySec in 1L..2L) {
                pjsip.postDelayed(delaySec * 1000) {
                    if (current === this && videoWindowId == windowId &&
                        (renewed || _videoSize.value == null)
                    ) {
                        requestKeyFrame()
                    }
                }
            }
        }

        /** PJSIP's id of the call's active incoming video window, if any. */
        private fun incomingWindowId(): Int? {
            val ci = info // keep alive while its media vector is read (see onCallMediaState)
            // Read the id while ci is alive: vector items may point into its memory.
            val windowId = ci.media.firstOrNull {
                it.type == pjmedia_type.PJMEDIA_TYPE_VIDEO &&
                    it.status == pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE &&
                    it.videoIncomingWindowId >= 0
            }?.videoIncomingWindowId
            Reference.reachabilityFence(ci)
            return windowId
        }

        /**
         * Forgets our video window, without touching it, once it is no longer the call's:
         * PJSIP destroyed it with the old media (see [endVideo] for why touching it aborts).
         */
        fun dropGoneVideoWindow() {
            if (current !== this || !videoWindowGone(videoWindowId, incomingWindowId())) return
            Log.i(TAG, "SIP video window $videoWindowId gone with the old media: dropped")
            videoWindow = null
            videoWindowId = null
        }

        /**
         * Our SDP offer or answer is ready. On a network change PJSIP's re-INVITE
         * (REINIT_MEDIA) has just destroyed the call's streams and video window, and the new
         * window may get the same id: drop the old one now, before any queued job touches it.
         */
        override fun onCallSdpCreated(prm: OnCallSdpCreatedParam) {
            if (current !== this) return
            try {
                dropGoneVideoWindow()
            } catch (e: Exception) {
                Log.e(TAG, "Checking the SIP video window failed", e)
            }
        }

        /**
         * The PBX tells how our REFER goes. Once it joined the door with the extension we
         * leave both calls; if it refused, the door comes back.
         */
        override fun onCallTransferStatus(prm: OnCallTransferStatusParam) {
            if (current === this) transfers.onStatus(this, prm)
        }

        /** SIP INFO picture_fast_update: the door station sends a key frame at once. */
        fun requestKeyFrame() {
            try {
                sendRequest(keyFrameRequest())
                Log.i(TAG, "Key frame requested (SIP INFO)")
            } catch (e: Exception) {
                Log.w(TAG, "Key frame request failed", e)
            }
        }

        /**
         * PJSIP may call this from its media event thread, not the pjsip one (mainThreadOnly
         * is off): copy what the event says while [prm] is valid, then act on the pjsip
         * thread, where the call, its video window and [current] may be touched.
         */
        override fun onCallMediaEvent(prm: OnCallMediaEventParam) {
            val ev = prm.ev
            val type = ev.type
            val fmt = if (type == pjmedia_event_type.PJMEDIA_EVENT_FMT_CHANGED) {
                ev.data.fmtChanged
            } else {
                null
            }
            val width = fmt?.newWidth?.toInt() ?: 0
            val height = fmt?.newHeight?.toInt() ?: 0
            post {
                if (current !== this) return@post
                try {
                    startVideo()
                } catch (e: Exception) {
                    Log.e(TAG, "Starting SIP video failed", e)
                }
                when (type) {
                    // The decoder found the picture size: the first frame is decoded.
                    pjmedia_event_type.PJMEDIA_EVENT_FMT_CHANGED -> {
                        Log.i(TAG, "SIP video ${width}x$height")
                        // Only a size change once the picture is shown: the hand-over waits for
                        // a picture actually drawn (videoRendered).
                        if (_videoSize.value != null && width > 0 && height > 0) {
                            _videoSize.value = VideoSize(width, height)
                        }
                    }
                    // PJSIP asks the door station for a key frame itself (SIP INFO / RTCP PLI).
                    pjmedia_event_type.PJMEDIA_EVENT_KEYFRAME_MISSING ->
                        Log.i(TAG, "SIP video: waiting for a key frame")
                }
            }
        }
    }

    private companion object {
        /** Retry of a microphone level that could not be set. */
        const val MIC_RETRY_MS = 1000L

        /** How long our microphone waits for Telecom's mute before going on without it. */
        const val MUTE_WAIT_MS = 2000L

        /** PJSUA_INVALID_ID: a call we are about to place, which PJSIP has no id for yet. */
        const val NEW_CALL = -1
    }
}
