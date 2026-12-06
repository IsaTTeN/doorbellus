package io.github.isatten.doorbellus.background

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.isatten.doorbellus.DoorBellusApp
import io.github.isatten.doorbellus.sip.CallState
import io.github.isatten.doorbellus.sip.RegistrationState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the app alive with the SIP account registered while the app is closed, and turns
 * the engine's call state into what the phone shows: the call notification, full screen
 * over the lock screen, and a wake lock while a call rings or goes on.
 *
 * It does not own the engine: DoorBellusApp does, and registers whenever the SIP settings
 * change. This service only keeps the process (and so the registration) running, renews
 * the registration from a keep-alive alarm and shows the calls. A future push gateway
 * (Phase 5) only needs to start this service when a push arrives; the rest stays the same.
 */
class CallService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var notifications: CallNotifications
    private var wakeLock: PowerManager.WakeLock? = null
    private var types = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        val app = application as DoorBellusApp
        notifications = CallNotifications(this).apply { createChannels() }
        setForeground(app.engine.registration.value, CallAlert.Quiet)
        Log.i(TAG, "Background service started")

        scope.launch {
            // Stop when the SIP account is removed; DoorBellusApp unregisters on its own.
            app.settings.config.map(::shouldRunService).first { !it }
            Log.i(TAG, "No SIP account: stopping the background service")
            stopSelf()
        }
        scope.launch {
            app.engine.call.map(::callAlert).distinctUntilChanged().collect(::onAlert)
        }
        scope.launch {
            // The call screen shows how a call ended, then clears it. If nobody saw it (a
            // missed call with the screen elsewhere), clear it here so the next one starts clean.
            app.engine.call.collectLatest {
                if (it is CallState.Ended) {
                    delay(ENDED_SHOWN_MS)
                    app.engine.acknowledgeEnded()
                }
            }
        }
        scope.launch {
            combine(app.engine.registration, app.engine.call.map(::callAlert), ::Pair)
                .distinctUntilChanged()
                .collect { (registration, alert) -> setForeground(registration, alert) }
        }
        scheduleKeepAlive(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        running = false
        scope.cancel()
        cancelKeepAlive(this)
        notifications.cancelIncoming()
        releaseWakeLock()
        Log.i(TAG, "Background service stopped")
        super.onDestroy()
    }

    private fun onAlert(alert: CallAlert) {
        Log.i(TAG, "Call alert: $alert")
        if (alert is CallAlert.Ring) notifications.showIncoming(alert.from) else notifications.cancelIncoming()
        if (alert.keepsCpuAwake) acquireWakeLock() else releaseWakeLock()
    }

    /** (Re)posts the service notification, adding or dropping the microphone type. */
    private fun setForeground(registration: RegistrationState, alert: CallAlert) {
        val micGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val wanted = serviceTypes(alert, micGranted)
        val notification = notifications.waiting(registration, alert)
        try {
            ServiceCompat.startForeground(this, CallNotifications.ID_SERVICE, notification, wanted)
            types = wanted
        } catch (e: Exception) {
            // Android refuses the microphone type unless the app is visible: keep waiting-only.
            Log.w(TAG, "Foreground service type $wanted refused, keeping $types", e)
            ServiceCompat.startForeground(this, CallNotifications.ID_SERVICE, notification, serviceTypes(CallAlert.Quiet, false))
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DoorBellus:call")
            .apply { acquire(MAX_CALL_MS) }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    companion object {
        private const val TAG = "DoorBellus"
        private const val MAX_CALL_MS = 60 * 60 * 1000L // safety net if a call never ends
        private const val ENDED_SHOWN_MS = 5_000L // the call screen clears it after 2 s

        /** Whether the service is running in this process (the keep-alive alarm stops otherwise). */
        @Volatile
        internal var running = false
            private set

        /**
         * Starts the service if a SIP account is configured. Call it only where Android allows
         * starting a foreground service: from a visible activity, at boot, after an update.
         */
        fun startIfConfigured(context: Context, configured: Boolean) {
            if (!configured) return
            try {
                ContextCompat.startForegroundService(context, Intent(context, CallService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Could not start the background service", e)
            }
        }

        private fun keepAliveIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, KeepAliveReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /**
         * Next keep-alive. A one-shot while-idle alarm (no exact-alarm permission needed) that
         * reschedules itself: repeating alarms do not fire in Doze.
         */
        internal fun scheduleKeepAlive(context: Context) {
            context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + KEEP_ALIVE_INTERVAL_MS,
                keepAliveIntent(context),
            )
        }

        private fun cancelKeepAlive(context: Context) =
            context.getSystemService(AlarmManager::class.java).cancel(keepAliveIntent(context))
    }
}
