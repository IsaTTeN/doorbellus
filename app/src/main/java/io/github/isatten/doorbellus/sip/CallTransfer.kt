package io.github.isatten.doorbellus.sip

import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.log.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.pjsip.pjsua2.Account
import org.pjsip.pjsua2.AudioMedia
import org.pjsip.pjsua2.Call
import org.pjsip.pjsua2.CallOpParam
import org.pjsip.pjsua2.CallVidSetStreamParam
import org.pjsip.pjsua2.Endpoint
import org.pjsip.pjsua2.OnCallMediaStateParam
import org.pjsip.pjsua2.OnCallStateParam
import org.pjsip.pjsua2.OnCallTransferStatusParam
import org.pjsip.pjsua2.SipHeader
import org.pjsip.pjsua2.SipHeaderVector
import org.pjsip.pjsua2.SipTxOption
import org.pjsip.pjsua2.pjmedia_type
import org.pjsip.pjsua2.pjsip_inv_state
import org.pjsip.pjsua2.pjsua_call_flag
import org.pjsip.pjsua2.pjsua_call_media_status
import org.pjsip.pjsua2.pjsua_call_vid_strm_op
import java.lang.ref.Reference

/** The doorbell's call, as [CallTransfer] needs it. */
internal abstract class DoorLeg(
    acc: Account,
    pjsipCallId: Int,
    /** Ours, never reused (PJSIP reuses its call ids). */
    val id: Long,
) : Call(acc, pjsipCallId) {
    /** On hold for a transfer: our voice goes to the extension instead. */
    var held = false

    /** The extension's name once the PBX confirmed the transfer. */
    var transferredTo: String? = null

    /** Connects our microphone to the door, or takes it out, as [held] and the mutes say. */
    abstract fun wireMicrophone()
}

/**
 * The SIP side of a transfer (Transfer.kt has the rules): the door's hold, the call to the
 * extension, and the REFER that joins them. Everything here runs on the [pjsip] thread, as
 * the rest of [PjsipEngine], which owns the door's call and tells of its changes.
 */
internal class CallTransfer(
    private val pjsip: PjsipThread,
    private val endpoint: () -> Endpoint?,
    /** The door's call in progress, if any. */
    private val currentDoor: () -> DoorLeg?,
    /** Whether our microphone may be connected in call [DoorLeg.id]. */
    private val microphoneOn: (callId: Long) -> Boolean,
    /** Who gets our voice changed: wire the microphone again. */
    private val microphoneChanged: () -> Unit,
) {
    private val _transfer = MutableStateFlow<Transfer?>(null)
    val transfer: StateFlow<Transfer?> = _transfer.asStateFlow()

    /** The door is on hold for a transfer. */
    val inProgress: Boolean get() = _transfer.value?.inProgress == true

    /** The call to an extension while the door call waits on hold for a transfer. */
    private var consult: ConsultCall? = null

    /** Puts answered [door] on hold and calls extension [number], shown as [name]. */
    fun start(door: DoorLeg, acc: Account, sipAccount: SipAccount?, name: String, number: String) {
        if (consult != null || inProgress) return
        val uri = transferUri(number, sipAccount) ?: return
        // Neither the extension nor its name go to the log: they are the user's.
        Log.i(TAG, "Transfer: door on hold, calling the extension")
        _transfer.value = Transfer(door.id, name, number.trim(), TransferStep.CALLING)
        door.held = true
        door.wireMicrophone() // our voice no longer reaches the door, nor its recording
        try {
            door.setHold(CallOpParam(true))
        } catch (e: Exception) {
            Log.e(TAG, "Transfer: could not put the door on hold", e)
            backToDoor(door, TransferFailure.REFUSED)
            return
        }
        // As the door station, so the extension's phone shows that doorbell (see doorIdentity).
        val doorUri = door.info.remoteUri
        val identity = doorIdentity(sipUser(doorUri), displayName(doorUri), sipAccount)
        if (identity == null) {
            Log.w(TAG, "Transfer: the door's caller is no extension, calling as us")
        }
        val call = ConsultCall(acc, door)
        try {
            call.makeCall(
                uri,
                CallOpParam(true).apply {
                    opt.audioCount = 1
                    // Video, so the door's picture has a way to the extension once the PBX
                    // joins them. We never send any: see ConsultCall.stopSendingVideo.
                    opt.videoCount = 1
                    opt.textCount = 0 // no real-time text (T.140), which pjsua offers by default
                    if (identity != null) {
                        txOption = SipTxOption().apply {
                            headers = SipHeaderVector().apply {
                                add(
                                    SipHeader().apply {
                                        hName = DOOR_IDENTITY_HEADER
                                        hValue = identity
                                    },
                                )
                            }
                        }
                    }
                },
            )
        } catch (e: Exception) {
            Log.e(TAG, "Transfer: could not call the extension", e)
            call.delete() // never placed: no callback will come for it
            backToDoor(door, TransferFailure.REFUSED)
            return
        }
        consult = call
    }

    /** Asks the PBX to join the door of call [callId] with the extension. */
    fun complete(callId: Long) {
        val door = currentDoor()?.takeIf { it.id == callId } ?: return
        val call = consult ?: return
        val talking = _transfer.value
            ?.takeIf { it.callId == callId && it.step == TransferStep.TALKING } ?: return
        val completing = talking.copy(step = TransferStep.COMPLETING)
        _transfer.value = completing
        Log.i(TAG, "Transfer: passing the door to the extension (REFER with Replaces)")
        try {
            door.xferReplaces(call, CallOpParam(true))
        } catch (e: Exception) {
            Log.e(TAG, "Transfer: REFER failed", e)
            failTransfer(door)
            return
        }
        pjsip.postDelayed(TRANSFER_COMPLETE_TIMEOUT_MS) {
            if (currentDoor() === door && _transfer.value === completing) {
                Log.w(TAG, "Transfer: no answer from the PBX, taking the door back")
                failTransfer(door)
            }
        }
    }

    /** Back to the door, or dismisses the failure shown. */
    fun cancel(callId: Long) {
        val transfer = _transfer.value?.takeIf { it.callId == callId } ?: return
        val call = consult
        if (call == null || transfer.step == TransferStep.COMPLETING) {
            if (!transfer.inProgress) _transfer.value = null // the failure shown: dismissed
            return
        }
        Log.i(TAG, "Transfer cancelled: hanging up on the extension")
        call.cancelled = true
        call.hangup(CallOpParam(true)) // its end takes the door off hold
    }

    /**
     * The transfer did not go through: hang up on the extension, whose end takes the door
     * back, or take the door back now if that call is gone already.
     */
    private fun failTransfer(door: DoorLeg) {
        val call = consult
        if (call == null) {
            backToDoor(door, TransferFailure.REFUSED)
            return
        }
        call.failure = TransferFailure.REFUSED
        runCatching { call.hangup(CallOpParam(true)) }
            .onFailure {
                Log.e(TAG, "Transfer: could not hang up on the extension", it)
                consult = null
                backToDoor(door, TransferFailure.REFUSED)
            }
    }

    /**
     * Takes [door] off hold and gives it our voice again. With a [failure], the screen says
     * why for [TRANSFER_FAILED_SHOWN_MS]; without one (cancelled) the transfer just ends.
     */
    private fun backToDoor(door: DoorLeg, failure: TransferFailure?) {
        door.held = false
        try {
            door.reinvite(
                CallOpParam(true).apply {
                    opt.flag = pjsua_call_flag.PJSUA_CALL_UNHOLD.toLong()
                    opt.textCount = 0 // the re-offer would add pjsua's default text stream
                },
            )
        } catch (e: Exception) {
            Log.e(TAG, "Transfer: could not take the door off hold", e)
        }
        microphoneChanged()
        val transfer = _transfer.value?.takeIf { it.callId == door.id } ?: return
        if (failure == null) {
            Log.i(TAG, "Transfer: back with the door")
            _transfer.value = null
            return
        }
        Log.i(TAG, "Transfer failed ($failure): back with the door")
        val failed = transfer.copy(step = TransferStep.FAILED, failure = failure)
        _transfer.value = failed
        pjsip.postDelayed(TRANSFER_FAILED_SHOWN_MS) {
            if (_transfer.value === failed) _transfer.value = null
        }
    }

    /** The call to the extension ended: unless the PBX is joining it with the door, the door comes back. */
    private fun consultEnded(call: ConsultCall) {
        val door = call.door
        val transfer = _transfer.value?.takeIf { it.callId == door.id }
        if (currentDoor() !== door || transfer == null) return // the door call is over already
        when {
            // The PBX ends our leg as it joins the calls: the door's NOTIFY or end tells.
            transfer.step == TransferStep.COMPLETING && call.failure == null -> Unit
            call.cancelled -> backToDoor(door, null)
            else -> backToDoor(door, call.failure ?: consultationFailure(call.answered))
        }
    }

    /**
     * What the PBX tells about [door]'s REFER. Once it joined the door with the extension we
     * leave both calls; if it refused, the door comes back.
     */
    fun onStatus(door: DoorLeg, prm: OnCallTransferStatusParam) {
        val code = prm.statusCode
        val result = transferResult(code, prm.finalNotify) ?: return
        prm.cont = false // nothing more to hear about it
        val transfer = _transfer.value
            ?.takeIf { it.callId == door.id && it.step == TransferStep.COMPLETING } ?: return
        if (result) {
            Log.i(TAG, "Transfer done ($code): leaving the call")
            door.transferredTo = transfer.name
            pjsip.post { if (currentDoor() === door) door.hangup(CallOpParam(true)) }
        } else {
            Log.w(TAG, "Transfer refused by the PBX ($code ${prm.reason})")
            failTransfer(door)
        }
    }

    /**
     * [door]'s call ended, and with it its transfer. The extension's name if the door was
     * transferred to it, else null.
     */
    fun doorEnded(door: DoorLeg): String? {
        // Ended by the PBX while joining us with the extension: transferred,
        // also if its final NOTIFY never came.
        val transfer = _transfer.value?.takeIf { it.callId == door.id }
        val transferred = door.transferredTo
            ?: transfer?.takeIf { it.step == TransferStep.COMPLETING }?.name
        if (transfer != null) _transfer.value = null
        if (consult?.door === door) hangUpExtension()
        return transferred
    }

    /** Hangs up on the extension, if a call to it is there. */
    fun hangUpExtension() {
        consult?.let { call -> runCatching { call.hangup(CallOpParam(true)) } }
    }

    /** Our microphone to the extension, if there is a call to it. */
    fun wireMicrophone() {
        consult?.wireMicrophone()
    }

    /**
     * The call to an extension for a transfer, while [door] waits on hold. Our microphone and
     * loudspeaker go to it; the door's recording does not get it. It has video, which we
     * never send ([stopSendingVideo]) and never show.
     */
    private inner class ConsultCall(acc: Account, val door: DoorLeg) : Call(acc) {
        /** The extension answered. */
        var answered = false

        /** The user tapped Cancel: back to the door, nothing to tell. */
        var cancelled = false

        /** Why it was hung up by us, if the transfer failed. */
        var failure: TransferFailure? = null

        private var port: AudioMedia? = null
        private var micConnected = false

        override fun onCallState(prm: OnCallStateParam) {
            val info = info
            if (consult !== this) {
                if (info.state ==
                    pjsip_inv_state.PJSIP_INV_STATE_DISCONNECTED
                ) {
                    pjsip.post { delete() }
                }
                return
            }
            when (info.state) {
                pjsip_inv_state.PJSIP_INV_STATE_CONFIRMED -> {
                    answered = true
                    Log.i(TAG, "Transfer: the extension answered")
                    val calling = _transfer.value
                    if (calling?.callId == door.id && calling.step == TransferStep.CALLING) {
                        _transfer.value = calling.copy(step = TransferStep.TALKING)
                    }
                }

                pjsip_inv_state.PJSIP_INV_STATE_DISCONNECTED -> {
                    Log.i(TAG, "Transfer: call to the extension ended: ${info.lastStatusCode}")
                    consult = null
                    port = null
                    pjsip.post { delete() } // never delete inside its own callback
                    consultEnded(this)
                }
            }
        }

        override fun onCallMediaState(prm: OnCallMediaStateParam) {
            if (consult !== this) return
            try {
                val ci = info // keep alive while its media vector is read (see DoorCall)
                val media = ci.media
                for (i in 0 until media.size) {
                    val m = media[i]
                    if (m.status != pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) continue
                    when (m.type) {
                        pjmedia_type.PJMEDIA_TYPE_VIDEO -> stopSendingVideo(i)
                        pjmedia_type.PJMEDIA_TYPE_AUDIO -> {
                            val callAudio = getAudioMedia(i)
                            endpoint()?.audDevManager()?.playbackDevMedia
                                ?.let(callAudio::startTransmit)
                            port = callAudio
                            micConnected = false
                            wireMicrophone()
                        }
                    }
                }
                Reference.reachabilityFence(ci)
            } catch (e: Exception) {
                Log.e(TAG, "Transfer: starting the extension's audio failed", e)
            }
        }

        /**
         * Keeps our colour bars from the extension, each time the media starts (a re-INVITE may
         * renew it). Its phone shows the door's live view until the first SIP picture arrives:
         * that must be the door's, once the PBX joins them, not our bars.
         *
         * In time: PJSIP starts a new stream with its sending paused and only resumes it from
         * a timer, after this callback; stopping here takes the bars off the stream first, so
         * the resumed stream has nothing to send. The SDP stays sendrecv on purpose: Asterisk
         * may copy a recvonly to the extension's leg, which would then get no video at all.
         */
        private fun stopSendingVideo(index: Int) {
            try {
                vidSetStream(
                    pjsua_call_vid_strm_op.PJSUA_CALL_VID_STRM_STOP_TRANSMIT,
                    CallVidSetStreamParam().apply { medIdx = index },
                )
                Log.i(TAG, "Transfer: video to the extension set up, sending none")
            } catch (e: Exception) {
                Log.e(TAG, "Transfer: could not stop our video to the extension", e)
            }
        }

        /** Our microphone to the extension, unless the call's microphone is off (mute). */
        fun wireMicrophone() {
            val target = port ?: return
            val want = microphoneOn(door.id)
            if (want == micConnected) return
            try {
                val mic = endpoint()?.audDevManager()?.captureDevMedia ?: return
                if (want) mic.startTransmit(target) else mic.stopTransmit(target)
                micConnected = want
            } catch (e: Exception) {
                Log.e(TAG, "Transfer: could not wire the microphone", e)
            }
        }
    }
}
