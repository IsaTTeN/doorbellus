package io.github.isatten.doorbellus.sip

/*
 * Attended transfer of an answered doorbell call to another extension of the same PBX (#119).
 *
 * The door call goes on hold and the phone calls the extension, audio only (the
 * consultation call). Once it answers and the user taps Complete, the door call is passed
 * to it with a REFER carrying Replaces: the PBX joins the door with the extension and our
 * two calls end. If the extension does not answer, hangs up, or the PBX refuses, the door
 * comes back off hold: the visitor is never lost.
 *
 * The pure rules are here, unit tested on the JVM; PjsipEngine does the SIP.
 */

/** Where a transfer stands. */
enum class TransferStep {
    /** The door is on hold and the extension rings. */
    CALLING,

    /** The extension answered: the user talks to it, the door still on hold. */
    TALKING,

    /** Complete was tapped: the PBX is joining the door with the extension. */
    COMPLETING,

    /** It did not go through and the door is back ([Transfer.failure] says why). */
    FAILED,
}

/** Why a transfer did not go through. */
enum class TransferFailure {
    /** The extension did not answer, was busy, or declined. */
    NO_ANSWER,

    /** The extension answered, then hung up before Complete. */
    HUNG_UP,

    /** The PBX did not join the calls (or the hold or the call could not be made). */
    REFUSED,
}

/**
 * A transfer of answered call [callId] to extension [number], shown as [name]. Null when no
 * transfer is going on.
 */
data class Transfer(
    val callId: Long,
    val name: String,
    val number: String,
    val step: TransferStep,
    val failure: TransferFailure? = null,
) {
    /** The door is on hold for it: the door's own buttons wait. */
    val inProgress: Boolean get() = step != TransferStep.FAILED
}

/** How long the screen tells a transfer failed, the door already back. */
internal const val TRANSFER_FAILED_SHOWN_MS = 4_000L

/** How long Complete waits for the PBX's answer before it gives up and takes the door back. */
internal const val TRANSFER_COMPLETE_TIMEOUT_MS = 10_000L

/**
 * Whether [number] can be dialled for a transfer: a SIP user's characters only (letters,
 * digits, `.`, `_`, `-`), at most 32. No `+`, spaces, `@` or `;`: never a number abroad,
 * an address elsewhere, nor URI parameters.
 */
fun isExtensionNumber(number: String): Boolean = EXTENSION_NUMBER.matches(number.trim())

private val EXTENSION_NUMBER = Regex("[0-9A-Za-z._-]{1,32}")

/**
 * The SIP address of extension [number] on our PBX; null when [number] is not one
 * ([isExtensionNumber]) or there is no PBX. With a port in the server field it is kept,
 * as the registration keeps it; without one, the account's own route (DNS SRV included) applies.
 */
internal fun transferUri(number: String, account: SipAccount?): String? {
    if (account == null || account.server.isBlank() || !isExtensionNumber(number)) return null
    val host = if (account.portGiven) "${account.server}:${account.port}" else account.server
    return "sip:${number.trim()}@$host"
}

/** Why the consultation call ended before Complete: unanswered, or hung up once answered. */
internal fun consultationFailure(answered: Boolean): TransferFailure =
    if (answered) TransferFailure.HUNG_UP else TransferFailure.NO_ANSWER

/** What a NOTIFY about our REFER tells: null while it is still going on, else whether it worked. */
internal fun transferResult(statusCode: Int, finalNotify: Boolean): Boolean? = when {
    statusCode in 200..299 -> true
    statusCode >= 300 || finalNotify -> false // refused, or ended with no success
    else -> null // 100 Trying, 180 Ringing
}
