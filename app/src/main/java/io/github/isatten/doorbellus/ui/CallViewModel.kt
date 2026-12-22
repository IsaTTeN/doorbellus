package io.github.isatten.doorbellus.ui

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.isatten.doorbellus.data.Doorbell
import io.github.isatten.doorbellus.data.DoorbellConfig
import io.github.isatten.doorbellus.data.HouseExtension
import io.github.isatten.doorbellus.data.callDoorbell
import io.github.isatten.doorbellus.home.DoorState
import io.github.isatten.doorbellus.home.doorSensor
import io.github.isatten.doorbellus.sip.CallAudio
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.EndReason
import io.github.isatten.doorbellus.sip.SipEngine
import io.github.isatten.doorbellus.sip.Transfer
import io.github.isatten.doorbellus.sip.VideoSize
import io.github.isatten.doorbellus.sip.callId
import io.github.isatten.doorbellus.sip.caller
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

/** What the call screen shows of a call that rings, goes on or has just ended. */
internal data class CallUi(
    val call: CallState,
    /** The calling doorbell; null for an unknown caller: no preview, no door button. */
    val doorbell: Doorbell? = null,
    /** The SIP video's size once its first picture is on screen; null while there is none. */
    val sipVideoSize: VideoSize? = null,
    /** From answering to the first SIP picture; null until it is drawn. */
    val sipFirstImageMs: Long? = null,
    /** Show the small line under the video with its source, format, size and first image time (Settings). */
    val showVideoInfo: Boolean = false,
    /** The door's sensor, once answered; null when the doorbell has none. */
    val doorState: DoorState? = null,
    /** This answered call's loudspeaker and microphone; null until the engine has them. */
    val audio: CallAudio? = null,
    /** This call's transfer, going on or one that just failed. */
    val transfer: Transfer? = null,
    /** The extensions Transfer offers. */
    val transferTargets: List<HouseExtension> = emptyList(),
    val doorButton: DoorButtonPhase = DoorButtonPhase.NO_CODE,
    /**
     * The call has ended, and the screen stays a while with Call again and Close: whoever was
     * at the door may still be there (#143). See [offersCallAgain].
     */
    val callAgain: Boolean = false,
) {
    /** A transfer has the door on hold: its buttons take the place of the door's. */
    val transferring: Boolean get() = transfer?.inProgress == true
}

/**
 * What the user does on the call screen, always to the call that was on screen: the engine
 * ignores it if that call is no longer the current one.
 */
internal interface CallActions {
    fun answer(callId: Long)
    fun hangUp(callId: Long)
    fun openDoor(callId: Long)
    fun setSpeaker(callId: Long, on: Boolean)
    fun mute(callId: Long, muted: Boolean)
    fun transfer(callId: Long, target: HouseExtension)
    fun completeTransfer(callId: Long)
    fun cancelTransfer(callId: Long)

    /** The SIP video view drew its first picture. */
    fun videoRendered(callId: Long)

    /** Calls the doorbell of the call that just ended ([CallUi.callAgain]). */
    fun callAgain()

    /** Closes the screen of a call that ended, without calling again. */
    fun close()
}

/**
 * Whether the screen of a call that ended with [reason] offers Call again: whoever was at the
 * door may still be there, after a missed call, one that dropped or that the door station
 * hung up, or our own call that did not get through. Not when the user ended it here
 * ([endedHere]: hung up, declined, cancelled), nor when another phone took it.
 */
internal fun offersCallAgain(reason: EndReason, endedHere: Boolean): Boolean = !endedHere &&
    when (reason) {
        EndReason.MISSED,
        EndReason.HUNG_UP,
        EndReason.BUSY,
        EndReason.NO_ANSWER,
        EndReason.UNREACHABLE,
        -> true
        EndReason.ANSWERED_ELSEWHERE,
        EndReason.DECLINED,
        EndReason.TRANSFERRED,
        EndReason.CANCELLED,
        -> false
    }

/**
 * The call screen: what it shows, put together from the engine, the settings and the door's
 * sensor, and what the user does on it. What has to outlive a turn of the phone is kept here:
 * when the door code was sent (so the button still rests) and when the call was answered.
 *
 * The settings and the sensor are read only while the screen is visible, and a little after,
 * so a turn of the phone does not read them anew. [elapsedMs] is a clock that never goes back.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class CallViewModel(
    settings: Flow<DoorbellConfig>,
    private val engine: SipEngine,
    private val sensor: (server: String, token: String, entity: String) -> Flow<DoorState?> =
        ::doorSensor,
    private val elapsedMs: () -> Long = SystemClock::elapsedRealtime,
) : ViewModel(),
    CallActions {
    /** Answer tapped on the notification: done once the screen is visible. */
    private var pendingAnswer: Long? = null

    /** What is timed in answered call [callId]. */
    private data class Times(
        val callId: Long? = null,
        val answeredAt: Long = 0,
        /** Since when the door button is on screen; null while a transfer hides it. */
        val doorShownAt: Long? = null,
        val firstImageMs: Long? = null,
        val codeSentAt: Long? = null,
    )

    private val times = MutableStateFlow(Times())

    /**
     * The call that just ended, kept on screen with Call again ([CallUi.callAgain]) once the
     * engine is idle, for [CALL_AGAIN_SHOWN_MS] or until Close; null otherwise.
     */
    private val ended = MutableStateFlow<CallUi?>(null)

    /** The call the user ended on this screen: hung up, declined or cancelled. */
    private var endedHere: Long? = null

    /** The doorbell of the last call that rang, was placed or went on: its end names no caller. */
    private var lastDoorbell: Pair<Long, Doorbell?>? = null

    /** Call again was tapped: once only, while the engine places it. */
    private var callingAgain = false

    private val config =
        settings.stateIn(viewModelScope, WHILE_VISIBLE, null).filterNotNull()

    /** The door's sensor in answered call [callId]; [entity] is blank when there is none to read. */
    private data class Sensor(
        val callId: Long?,
        val server: String,
        val token: String,
        val entity: String,
    )

    private fun sensorOf(config: DoorbellConfig, call: CallState): Sensor {
        val active = call as? CallState.Active
        return Sensor(
            active?.id,
            config.haServer,
            config.haToken,
            active?.let { config.doorbellFor(it.caller)?.doorSensor }.orEmpty(),
        )
    }

    /** Each reading with its sensor: one may still come after the call changed. */
    private val doorState: Flow<Pair<Sensor, DoorState?>> =
        combine(config, engine.call, ::sensorOf)
            .distinctUntilChanged()
            .flatMapLatest { from ->
                sensor(from.server, from.token, from.entity).map { from to it }
            }

    private val engineUi: Flow<Pair<CallUi, Sensor>> = combine(
        config,
        engine.call,
        engine.videoSize,
        engine.callAudio,
        engine.transfer,
    ) { config, call, videoSize, audio, transfer ->
        val doorbell = if (call is CallState.Ended) {
            lastDoorbell?.takeIf { it.first == call.id }?.second
        } else {
            config.doorbellFor(call.caller).also { d ->
                call.callId?.let { lastDoorbell = it to d }
            }
        }
        CallUi(
            call = call,
            doorbell = doorbell,
            callAgain = call is CallState.Ended &&
                offersCallAgain(call.reason, endedHere = endedHere == call.id) &&
                config.canCall(doorbell),
            sipVideoSize = videoSize,
            showVideoInfo = config.videoInfo,
            audio = audio.takeIf { call is CallState.Active && it.callId == call.id },
            transfer = transfer?.takeIf { call is CallState.Active && it.callId == call.id },
            transferTargets = config.transferTargets,
        ) to sensorOf(config, call)
    }

    /** The engine's call as shown; null while the engine is idle. */
    private val live: Flow<CallUi?> = combine(engineUi, doorState, times) {
            (ui, sensor),
            (from, door),
            _,
        ->
        ui.copy(doorState = door.takeIf { from == sensor })
    }
        .transformLatest { ui ->
            if (ui.call == CallState.Idle) {
                emit(null)
                return@transformLatest
            }
            if (ui.call is CallState.Ended) {
                // Kept past the engine's idle, for Call again.
                if (ui.callAgain) keepEnded(ui)
            } else {
                ended.value = null // a new call takes the screen
                callingAgain = false
            }
            // The door button depends on the time only while guarding or resting.
            while (true) {
                val now = elapsedMs()
                val times = timesOf(ui, now)
                val hasCode = ui.doorbell?.dtmfCode?.isNotBlank() == true
                val shownMs = times?.doorShownAt?.let { now - it }
                val sentMs = times?.codeSentAt?.let { now - it }
                val phase = if (shownMs == null) {
                    DoorButtonPhase.NO_CODE
                } else {
                    doorButtonPhase(hasCode, shownMs, sentMs)
                }
                emit(ui.copy(sipFirstImageMs = times?.firstImageMs, doorButton = phase))
                delay(doorButtonWaitMs(phase, shownMs, sentMs) ?: break)
            }
        }

    /**
     * Null until the settings are read, and once the call is over: the engine idle, and no
     * ended call kept for Call again.
     */
    val ui: StateFlow<CallUi?> = combine(live, ended) { now, kept -> now ?: kept }
        .stateIn(viewModelScope, WHILE_VISIBLE, null)

    /**
     * The screen may close: the call is over and no ended call is kept for Call again. Also
     * followed while the screen is hidden, where nothing is kept.
     */
    val done: Flow<Boolean> =
        combine(engine.call, ended) { call, kept -> call == CallState.Idle && kept == null }

    /** Keeps [shown], an ended call that offers Call again, for [CALL_AGAIN_SHOWN_MS]. */
    private fun keepEnded(shown: CallUi) {
        if (ended.value?.call == shown.call) return
        ended.value = shown
        viewModelScope.launch {
            delay(CALL_AGAIN_SHOWN_MS)
            ended.compareAndSet(shown, null)
        }
    }

    override fun callAgain() {
        val doorbell = ended.value?.doorbell ?: return
        if (callingAgain) return
        callingAgain = true
        // The screen stays until the engine shows the new call, which then takes its place.
        engine.callDoorbell(doorbell)
    }

    override fun close() {
        ended.value = null
    }

    init {
        // How the call ended shows for a moment, then the engine is idle and the screen closes.
        viewModelScope.launch {
            engine.call.collectLatest {
                if (it is CallState.Ended) {
                    delay(ENDED_SHOWN_MS)
                    engine.acknowledgeEnded(it.id)
                }
            }
        }
    }

    /** The times of [ui]'s call, brought up to date; null unless it is answered. */
    private fun timesOf(ui: CallUi, now: Long): Times? {
        val id = (ui.call as? CallState.Active)?.id ?: return null
        val known = times.value.takeIf { it.callId == id } ?: Times(id, answeredAt = now)
        val updated = known.copy(
            doorShownAt = if (ui.transferring) null else known.doorShownAt ?: now,
        )
        times.value = updated
        return updated
    }

    /** Answers call [callId] in [onVisible], or never if that does not come. */
    fun answerOnceVisible(callId: Long) {
        pendingAnswer = callId
    }

    /**
     * The screen is in front. Answers only now: visible, the app may use the microphone
     * (Android 17 silences a call answered from the background, e.g. right after a restart).
     */
    fun onVisible() {
        pendingAnswer?.let(engine::answer) // ignored if that call is over
        pendingAnswer = null
    }

    override fun answer(callId: Long) = engine.answer(callId)

    override fun hangUp(callId: Long) {
        endedHere = callId // no Call again for a call ended on purpose
        engine.hangUp(callId)
    }

    /** Sends the calling doorbell's own code, never another's, and only with the button ready. */
    override fun openDoor(callId: Long) {
        val shown = ui.value ?: return
        if (shown.call.callId != callId || shown.doorButton != DoorButtonPhase.READY) return
        val now = elapsedMs()
        // Just sent, and the screen does not show it yet.
        if (times.value.codeSentAt?.let { now - it < DOOR_SENT_REST_MS } == true) return
        val code = shown.doorbell?.dtmfCode.orEmpty()
        times.value = times.value.copy(codeSentAt = now)
        engine.sendDtmf(callId, code)
    }

    override fun setSpeaker(callId: Long, on: Boolean) = engine.setSpeaker(callId, on)

    override fun mute(callId: Long, muted: Boolean) = engine.setMicrophoneMuted(callId, muted)

    override fun transfer(callId: Long, target: HouseExtension) =
        engine.startTransfer(callId, target.name, target.number)

    override fun completeTransfer(callId: Long) = engine.completeTransfer(callId)

    override fun cancelTransfer(callId: Long) = engine.cancelTransfer(callId)

    override fun videoRendered(callId: Long) {
        val known = times.value
        // The first one only: a turn of the phone makes a new view, which draws its own.
        if (known.callId == callId && known.firstImageMs == null) {
            times.value = known.copy(firstImageMs = elapsedMs() - known.answeredAt)
        }
        engine.videoRendered(callId)
    }

    private companion object {
        /** How long the screen shows that the call ended before it closes. */
        const val ENDED_SHOWN_MS = 2_000L

        /** How long the screen of an ended call offers Call again before it closes. */
        const val CALL_AGAIN_SHOWN_MS = 15_000L

        /** A turn of the phone takes less: nothing is read again for it. */
        val WHILE_VISIBLE = SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000)
    }
}
