package io.github.isatten.doorbellus.data

/*
 * The house extensions a doorbell call can be transferred to (#119). Only these are ever
 * dialled: on a PBX, a number that is not an extension may go out to the phone line.
 */

/** An extension name fits the transfer button's list and the call screen without being cut. */
const val EXTENSION_NAME_MAX = 20

/** The most house extensions Settings lets the user add. */
const val EXTENSIONS_MAX = 20

/** Another phone in the house, on the same PBX: its name ("Mom") and its SIP user (7001). */
data class HouseExtension(val name: String = "", val number: String = "") {
    /** Can be dialled: a name to show, and a number made only of a SIP user's characters. */
    val isComplete: Boolean get() = name.isNotBlank() && isExtensionNumber(number)
}

/**
 * Whether [number] can be an extension's SIP user: letters, digits, `.`, `_` and `-`, at
 * most 32. No `+`, spaces or `@`: never an international number, nor an address elsewhere.
 */
fun isExtensionNumber(number: String): Boolean = EXTENSION_NUMBER.matches(number.trim())

private val EXTENSION_NUMBER = Regex("[0-9A-Za-z._-]{1,32}")

/**
 * The extensions as one stored text: a line each, `number<TAB>name`. Tabs and line breaks
 * are taken out of both, and an extension with neither name nor number is dropped.
 */
internal fun encodeExtensions(extensions: List<HouseExtension>): String = extensions
    .map { HouseExtension(it.name.clean().take(EXTENSION_NAME_MAX), it.number.clean()) }
    .filter { it.name.isNotEmpty() || it.number.isNotEmpty() }
    .joinToString("\n") { "${it.number}\t${it.name}" }

/** What [encodeExtensions] stored, in the same order. */
internal fun decodeExtensions(text: String): List<HouseExtension> = text.lines()
    .filter { it.isNotBlank() }
    .map { HouseExtension(name = it.substringAfter('\t', ""), number = it.substringBefore('\t')) }

private fun String.clean() = replace(Regex("[\\t\\r\\n]"), " ").trim()
