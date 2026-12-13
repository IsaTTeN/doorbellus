package io.github.isatten.doorbellus.log

import android.content.Context
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Log as Media3Log

/**
 * The app's log: Android's, unless the user turned the logs off in Settings. Every log line of
 * the app, PJSIP's included, goes through here; a test checks that no other file uses
 * `android.util.Log`. The video player (Media3) logs by itself: it is turned off with them.
 */
internal object Log {
    /** Whether the app writes logs. */
    @Volatile
    var enabled = true
        private set

    /**
     * Starts with the user's last choice, kept apart from the settings so it applies from the
     * first line, before they are read.
     */
    fun start(context: Context) {
        turn(stored(context).getBoolean(KEY_ENABLED, true))
    }

    /** Applies the user's choice now, and from the next start (written at once: off the main thread). */
    fun follow(context: Context, on: Boolean) {
        turn(on)
        val choice = stored(context)
        if (choice.getBoolean(KEY_ENABLED, true) !=
            on
        ) {
            choice.edit(commit = true) { putBoolean(KEY_ENABLED, on) }
        }
    }

    fun d(tag: String, message: String) {
        if (enabled) android.util.Log.d(tag, message)
    }

    fun i(tag: String, message: String) {
        if (enabled) android.util.Log.i(tag, message)
    }

    fun w(tag: String, message: String, e: Throwable? = null) {
        if (!enabled) return
        if (e == null) android.util.Log.w(tag, message) else android.util.Log.w(tag, message, e)
    }

    fun e(tag: String, message: String, e: Throwable? = null) {
        if (!enabled) return
        if (e == null) android.util.Log.e(tag, message) else android.util.Log.e(tag, message, e)
    }

    @OptIn(UnstableApi::class)
    private fun turn(on: Boolean) {
        enabled = on
        Media3Log.setLogLevel(if (on) Media3Log.LOG_LEVEL_ALL else Media3Log.LOG_LEVEL_OFF)
    }

    private fun stored(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private const val FILE = "logs"
    private const val KEY_ENABLED = "enabled"
}
