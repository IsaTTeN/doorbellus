package io.github.isatten.doorbellus.background

import io.github.isatten.doorbellus.sip.AudioOutput
import io.github.isatten.doorbellus.sip.SpeakerRequest
import io.github.isatten.doorbellus.sip.chooseOutput
import io.github.isatten.doorbellus.sip.startOnSpeaker

/**
 * Telecom alone moves a call's audio (#91): this decides when to ask it to. Endpoints [E]
 * are told apart by identity ([idOf]), so two Bluetooth devices or a pick between personal
 * outputs in the system's call UI are never mixed up; we never move the audio away from what
 * the system picked, only to carry out a press of our loudspeaker button (or the call's
 * first output).
 *
 * A request is kept until Telecom's endpoint agrees with it: if its target is not listed yet
 * it waits for it, and if Telecom refuses it, it is tried again when the outputs listed
 * change, never twice on the same list (no loop). Once the system moved the audio elsewhere
 * after our try, the system's choice wins and the request is dropped.
 */
internal class TelecomRoute<E>(
    private val outputOf: (E) -> AudioOutput?,
    private val idOf: (E) -> Any?,
) {
    /** The loudspeaker wanted, until Telecom's endpoint agrees; null when nothing is asked. */
    private var wanted: Boolean? = null
    private var seq = 0
    private var started = false

    /** The target and the endpoints listed when last asked; the endpoint in use then. */
    private var tried: Pair<Any?, List<Any?>>? = null
    private var currentWhenTried: Any? = null

    /** The endpoint to ask Telecom for now, if any. */
    fun next(request: SpeakerRequest?, available: List<E>, current: E?): E? {
        if (current == null) return null
        if (!started) {
            // The first output: headphones (a car, a watch...) if connected, else the
            // loudspeaker. An answer from the car is already there: nothing to ask then.
            started = true
            if (request == null) wanted = startOnSpeaker(available.mapNotNull(outputOf))
        }
        if (request != null && request.seq != seq) {
            seq = request.seq
            wanted = request.on
            tried = null
        }
        val want = wanted ?: return null
        if ((outputOf(current) == AudioOutput.SPEAKER) == want) return done()
        if (tried != null && idOf(current) != currentWhenTried) return done() // the system's choice
        val kind = chooseOutput(want, available.mapNotNull(outputOf))
        // Not listed yet (a headset still connecting): wait for it.
        if (kind == null || (kind == AudioOutput.SPEAKER) != want) return null
        val target = available.first { outputOf(it) == kind }
        val key = idOf(target) to available.map(idOf)
        if (key == tried) return null
        tried = key
        currentWhenTried = idOf(current)
        return target
    }

    private fun done(): E? {
        wanted = null
        tried = null
        return null
    }
}
