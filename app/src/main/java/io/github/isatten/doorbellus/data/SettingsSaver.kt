package io.github.isatten.doorbellus.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * Settings are stored as the user edits them, with no Save button (#37): leaving Settings
 * with Back never loses a change.
 */

/** Text is stored once typing pauses this long, so a half-typed value is not applied. */
internal const val SETTINGS_TYPING_PAUSE_MS = 1_000L

/**
 * What to store from [edited]: [stored]'s value for any field that is not valid as typed,
 * so an address being typed (or mistyped) never replaces a working one. A cleared address
 * is valid and stored; a doorbell name must not be blank nor another doorbell's (#17).
 */
internal fun storable(edited: DoorbellConfig, stored: DoorbellConfig): DoorbellConfig = edited.copy(
    doorbells = edited.doorbells.map { d ->
        if (nameProblem(d, edited.doorbells) == null) {
            d
        } else {
            d.copy(name = stored.doorbells.firstOrNull { it.id == d.id }?.name ?: d.name)
        }
    },
    sipServer = if (edited.isSipServerInvalid) stored.sipServer else edited.sipServer,
    logServer = if (edited.isLogServerInvalid) stored.logServer else edited.logServer,
)

/**
 * Stores the settings screen's edits: switches and choices at once, text after a pause in
 * typing ([SETTINGS_TYPING_PAUSE_MS]), and whatever is still waiting on [flush] (leaving
 * Settings, the app going to the background). Each edit is the whole config as shown, so a
 * newer one replaces a waiting one.
 *
 * Not thread safe: call it from one thread (the main one), with a [scope] on that thread
 * that outlives the screen, so a flush on leaving still completes.
 */
class SettingsSaver(
    private val scope: CoroutineScope,
    private val store: suspend (DoorbellConfig) -> Unit,
) {
    private var pending: DoorbellConfig? = null
    private var job: Job? = null

    /** [immediate]: a switch or a choice; false for text, stored once typing pauses. */
    fun edit(config: DoorbellConfig, immediate: Boolean) {
        pending = config
        job?.cancel() // a store in progress is cancelled too: this edit holds all of it
        job = scope.launch {
            if (!immediate) delay(SETTINGS_TYPING_PAUSE_MS)
            storePending()
        }
    }

    /** Stores a waiting edit now. */
    fun flush() {
        if (pending == null) return // nothing waiting; never cancel a store in progress
        job?.cancel()
        job = scope.launch { storePending() }
    }

    /** Stores a waiting edit and waits until it is stored: before a backup reads the store. */
    suspend fun settle() {
        flush()
        job?.join()
    }

    /** Forgets a waiting edit: a restored backup replaces everything. */
    fun discard() {
        pending = null
        job?.cancel()
    }

    private suspend fun storePending() {
        val config = pending ?: return
        pending = null
        store(config)
    }
}
