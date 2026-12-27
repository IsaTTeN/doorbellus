package io.github.isatten.doorbellus.background

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import io.github.isatten.doorbellus.DoorBellusApp
import io.github.isatten.doorbellus.TAG
import io.github.isatten.doorbellus.log.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** After a restart or an app update: start waiting for the doorbell again, if configured. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        Log.i(TAG, "${intent.action}: starting the background service if configured")
        val app = context.applicationContext as DoorBellusApp
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                CallService.startIfConfigured(app, shouldRunService(app.settings.config.first()))
            } finally {
                pending.finish()
            }
        }
    }
}

/**
 * Keep-alive alarm: renews the registration (PJSIP's refresh timer does not run while the
 * phone sleeps) and schedules the next one. A short wake lock lets the REGISTER complete.
 */
class KeepAliveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!CallService.running) {
            // A leftover alarm from a process that was killed: the app no longer listens. A
            // restarted service (START_STICKY) sets its own alarm and clears this warning.
            restartOrWarn(context)
            return
        }
        context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DoorBellus:keepalive")
            .acquire(REGISTER_WAIT_MS)
        (context.applicationContext as DoorBellusApp).engine.renewRegistration()
        CallService.scheduleKeepAlive(context)
    }

    /**
     * With a SIP account set, start listening again: Android allows it from an alarm when the
     * app is exempt from battery optimization. Otherwise tell the user the doorbell cannot
     * ring until the app is opened.
     */
    private fun restartOrWarn(context: Context) {
        val app = context.applicationContext as DoorBellusApp
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val shouldRun = shouldRunService(app.settings.config.first())
                if (warnStopped(CallService.running, shouldRun)) {
                    Log.w(TAG, "Keep-alive alarm with no service: starting it again")
                    if (!CallService.startIfConfigured(app, true)) {
                        Log.w(TAG, "Android refused: the app stopped listening")
                        CallNotifications(app).apply { createChannels() }.showStopped()
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val REGISTER_WAIT_MS = 10_000L // released by its timeout
    }
}

/** "Decline" or "Hang up" on a call notification: only for the call it was shown for. */
class HangUpReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val callId = intent.getLongExtra(EXTRA_CALL_ID, -1)
        if (callId >= 0) (context.applicationContext as DoorBellusApp).engine.hangUp(callId)
    }

    companion object {
        const val EXTRA_CALL_ID = "call_id"
    }
}
