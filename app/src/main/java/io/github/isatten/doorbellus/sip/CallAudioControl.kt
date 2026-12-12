package io.github.isatten.doorbellus.sip

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Sets PJSIP's microphone level: muted (0) or not (1). False if it failed. */
fun interface MicrophoneGain {
    fun set(off: Boolean): Boolean
}

/** Lifts Android's phone-wide microphone mute (Telecom's mute). True if the microphone is no longer muted. */
fun interface PlatformMute {
    fun clear(): Boolean
}

/**
 * The answered call's audio state (#91): our mute and the system's, the PJSIP level really
 * applied, and the confirmed output. All on the engine's thread; the engine connects the
 * microphone only while [CallAudio.microphoneConnected], and tries [retry] while
 * [CallAudio.microphonePending].
 */
class CallAudioControl(private val gain: MicrophoneGain, private val platform: PlatformMute) {
    private val _state = MutableStateFlow(CallAudio())
    val state: StateFlow<CallAudio> = _state.asStateFlow()

    /** A system mute of call [first] that came before it was answered: applied on answer. */
    private var earlySystemMute: Pair<Long, Boolean>? = null

    /**
     * Call [callId] answered, through Telecom ([telecom]) or not. False if it already was
     * (answered from the app and a watch at once): nothing is reset then.
     */
    fun answer(callId: Long, telecom: Boolean): Boolean {
        if (_state.value.callId == callId) return false
        val early = earlySystemMute?.takeIf { it.first == callId }
        earlySystemMute = null
        _state.value = CallAudio(
            callId = callId,
            systemMuted = early?.second ?: false,
            systemMuteKnown = !telecom || early != null,
            // The engine leaves the level at 1 after each call; set it again anyway.
            gainOff = false,
        )
        apply(force = true)
        return true
    }

    /** Our screen's mute button. Unmuting also lifts the system's mute, without waiting for it to say so. */
    fun mute(callId: Long, on: Boolean) {
        val now = _state.value
        if (now.callId != callId) return
        if (on) {
            _state.update { it.copy(muted = true) }
        } else {
            val cleared = !now.systemMuted || runCatching { platform.clear() }.getOrDefault(false)
            // Still muted by the system: kept, the button stays off; a new press tries again.
            _state.update { it.copy(muted = false, systemMuted = it.systemMuted && !cleared) }
        }
        apply()
    }

    /** The system muted or unmuted call [callId] (Telecom); kept for later if not answered yet. */
    fun systemMute(callId: Long, on: Boolean) {
        val now = _state.value
        if (now.callId != callId) {
            earlySystemMute = callId to on
            return
        }
        if (now.systemMuted == on && now.systemMuteKnown) return
        _state.update { it.copy(systemMuted = on, systemMuteKnown = true) }
        apply()
    }

    /** Telecom never told its mute: go on without it (its mute, if any, is still the phone's own). */
    fun systemMuteUnknown(callId: Long) {
        if (_state.value.callId != callId || _state.value.systemMuteKnown) return
        _state.update { it.copy(systemMuteKnown = true) }
    }

    /** Sets the level again (the call's audio restarted, or a retry). */
    fun retry(callId: Long) {
        if (_state.value.callId == callId) apply(force = true)
    }

    /** Loudspeaker button on a call through Telecom: asked for, shown once Telecom confirms it. */
    fun requestSpeaker(callId: Long, on: Boolean) {
        if (_state.value.callId != callId) return
        _state.update {
            it.copy(speakerRequest = SpeakerRequest(on, (it.speakerRequest?.seq ?: 0) + 1))
        }
    }

    /** The output confirmed by the system, and where the audio would go with the loudspeaker off. */
    fun routed(callId: Long, output: AudioOutput?, personal: AudioOutput?) {
        if (_state.value.callId != callId) return
        _state.update { it.copy(output = output, personal = personal) }
    }

    private fun apply(force: Boolean = false) {
        val now = _state.value
        if (!force && !now.microphonePending) return
        val off = now.wantsMicrophoneOff
        if (gain.set(off)) _state.update { it.copy(gainOff = off) }
    }
}
